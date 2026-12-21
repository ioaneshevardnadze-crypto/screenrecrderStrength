package com.strengthclipper;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.text.Text;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One low-impact encoder writes the game into 1-second video segments (a rolling buffer).
 *  - Manual recording (F9): keeps every segment from start to stop and joins them into one video.
 *  - Clipper (F6/F7/F8): joins the last 15/30/60 seconds of segments + audio into a clip.
 * The render thread only asks the GPU for an async copy of the frame. All encoding happens in
 * background threads / ffmpeg. If the encoder is behind, frames are dropped instead of lagging the game.
 */
public final class Recorder {
    private static final Object POISON = new Object();
    private static final long SEC = 1_000_000_000L;
    private static final ExecutorService EX = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "srs-worker");
        t.setDaemon(true);
        return t;
    });

    private static volatile boolean encoderRunning;
    private static volatile boolean manualWanted;
    private static volatile boolean manualActive;
    private static volatile boolean inWorld;
    private static volatile boolean failed;
    private static volatile int encFps = 30;
    private static volatile String prefix = "e0000_";
    private static volatile long firstFrameNs = 0;
    private static Process ffmpeg;
    private static volatile OutputStream ffIn;
    private static ArrayBlockingQueue<Object> queue;
    private static Thread writer;
    private static final AtomicInteger pending = new AtomicInteger();
    private static int encoderCounter = 0;
    private static boolean bufferCleaned;
    private static AudioRing game, mic;
    private static long lastFrameNs;
    private static int expW, expH;

    private static String manualName;
    private static long manualStartNs;
    private static Path manualGamePcm, manualMicPcm;
    private static long manualGameStart, manualMicStart;
    private static int mGameRate, mGameCh, mMicRate, mMicCh;

    private static final class AudioPart {
        final Path pcm; final int rate, ch; final double offset;
        AudioPart(Path pcm, int rate, int ch, double offset) { this.pcm = pcm; this.rate = rate; this.ch = ch; this.offset = offset; }
    }

    // ---------- paths ----------
    private static Path root() { return FabricLoader.getInstance().getGameDir().resolve("StrengthClipper"); }
    private static Path buf() { return root().resolve("_buffer"); }
    private static Path recs() { return root().resolve("Videos"); }
    private static Path clips() { return root().resolve("Medal Clips"); }
    private static String stamp() { return new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(new Date()); }

    // ---------- public api ----------
    public static void init() {
        ScheduledExecutorService s = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "srs-janitor");
            t.setDaemon(true);
            return t;
        });
        s.scheduleWithFixedDelay(Recorder::janitor, 10, 10, TimeUnit.SECONDS);
    }

    public static boolean isManualOn() { return manualWanted; }

    public static void toggleManual() {
        if (manualWanted) {
            manualWanted = false;
            EX.submit(Recorder::stopManualTask);
        } else {
            manualWanted = true;
            EX.submit(Recorder::startManualTask);
        }
    }

    public static void setClipper(boolean on) {
        Config.clipperEnabled = on;
        Config.save();
        EX.submit(Recorder::reconcile);
        msg(on ? "Clipper ON (keeps the last 60 s while you play)" : "Clipper OFF");
    }

    public static void onWorldJoin() { inWorld = true; EX.submit(Recorder::reconcile); }
    public static void onWorldLeave() { inWorld = false; EX.submit(Recorder::reconcile); }

    public static void clip(int seconds) {
        if (!Config.clipperEnabled) { msg("Clipper is OFF - turn it ON in the S menu"); return; }
        final long pressed = System.nanoTime();
        msg("Saving last " + seconds + " s...");
        EX.submit(() -> clipTask(seconds, pressed));
    }

    public static void shutdown() {
        try {
            if (manualActive) stopManualTask(); else stopEncoder();
        } catch (Exception ignored) {}
    }

    /** @param clipsOnly true = Medal Clips folder, false = Videos folder (long recordings) */
    public static List<File> listVideos(boolean clipsOnly) {
        List<File> out = new ArrayList<>();
        File[] fs = (clipsOnly ? clips() : recs()).toFile().listFiles((dir, n) -> n.endsWith(".mp4"));
        if (fs != null) out.addAll(Arrays.asList(fs));
        out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    public static void openFolder() {
        try { Files.createDirectories(root()); } catch (IOException ignored) {}
        openPath(root());
    }

    public static void openClipsFolder() {
        try { Files.createDirectories(clips()); } catch (IOException ignored) {}
        openPath(clips());
    }

    public static void openVideosFolder() {
        try { Files.createDirectories(recs()); } catch (IOException ignored) {}
        openPath(recs());
    }

    public static void openPath(Path p) { openPath(p.toFile()); }

    public static void openPath(File f) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase();
            if (os.contains("win")) new ProcessBuilder("cmd", "/c", "start", "", f.getAbsolutePath()).start();
            else if (os.contains("mac")) new ProcessBuilder("open", f.getAbsolutePath()).start();
            else new ProcessBuilder("xdg-open", f.getAbsolutePath()).start();
        } catch (IOException ignored) {}
    }

    private static void msg(String s) {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendMessage(Text.literal("[StrengthClipper] " + s), true);
        });
    }

    public static void mark(String text) {
        if (!manualActive || manualName == null) return;
        try {
            Files.writeString(recs().resolve("rec_" + manualName + ".markers.txt"),
                String.format(Locale.ROOT, "%.2fs  %s%n", (System.nanoTime() - manualStartNs) / 1e9, text),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {}
    }

    // ---------- encoder ----------
    private static void reconcile() {
        boolean need = manualActive || (Config.clipperEnabled && inWorld);
        if (need && !encoderRunning) startEncoder();
        else if (!need && encoderRunning) stopEncoder();
    }

    private static void startEncoder() {
        try {
            Path b = buf();
            Files.createDirectories(b);
            Files.createDirectories(recs());
            Files.createDirectories(clips());
            if (!bufferCleaned) {
                File[] old = b.toFile().listFiles();
                if (old != null) for (File f : old) if (f.isFile()) f.delete();
                bufferCleaned = true;
            }
            Framebuffer fb = MinecraftClient.getInstance().getFramebuffer();
            int ds = Math.max(1, Config.downscale);
            expW = Math.max(2, fb.textureWidth / ds);
            expH = Math.max(2, fb.textureHeight / ds);
            prefix = String.format("e%04d_", ++encoderCounter);
            failed = false;
            firstFrameNs = 0;
            pending.set(0);
            encFps = Math.max(1, Config.fps);
            queue = new ArrayBlockingQueue<>(4);
            launchFfmpeg(expW, expH);
            final ArrayBlockingQueue<Object> q = queue;
            writer = new Thread(() -> runWriter(q), "srs-video-writer");
            writer.setPriority(Thread.MIN_PRIORITY);
            writer.setDaemon(true);
            writer.start();
            mic = AudioRing.open(Config.micDevice);
            game = AudioRing.open(Config.gameAudioDevice);
            lastFrameNs = 0;
            encoderRunning = true;
            if (mic == null) msg("No microphone found");
            if (game == null) msg("Game audio device '" + Config.gameAudioDevice + "' not found");
        } catch (IOException e) {
            msg("Could not start (is ffmpeg installed?): " + e.getMessage());
            encoderRunning = false;
            manualWanted = false;
        }
    }

    private static void launchFfmpeg(int w, int h) throws IOException {
        int fps = encFps;
        List<String> cmd = new ArrayList<>(List.of(Config.ffmpeg, "-y",
            "-use_wallclock_as_timestamps", "1",
            "-f", "rawvideo", "-pixel_format", "rgba",
            "-video_size", w + "x" + h, "-framerate", String.valueOf(fps), "-i", "-",
            "-vf", "crop=trunc(iw/2)*2:trunc(ih/2)*2,fps=" + fps,
            "-c:v", Config.videoEncoder));
        String enc = Config.videoEncoder;
        if (enc.equals("libx264")) cmd.addAll(List.of("-preset", "ultrafast", "-crf", "23"));
        else if (enc.contains("nvenc")) cmd.addAll(List.of("-preset", "p1", "-cq", "23"));
        else cmd.addAll(List.of("-b:v", "12M"));
        cmd.addAll(List.of("-force_key_frames", "expr:gte(t,n_forced*1)", "-pix_fmt", "yuv420p",
            "-f", "segment", "-segment_time", "1", "-segment_format", "mpegts", "-reset_timestamps", "1",
            buf().resolve(prefix + "%06d.ts").toString()));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.redirectOutput(buf().resolve("ffmpeg-video.log").toFile());
        ffmpeg = pb.start();
        ffIn = new BufferedOutputStream(ffmpeg.getOutputStream(), 1 << 20);
    }

    private static void runWriter(ArrayBlockingQueue<Object> q) {
        ByteBuffer bb = null;
        int cw = expW, ch = expH;
        boolean first = true;
        try {
            while (true) {
                Object o = q.take();
                if (o == POISON) break;
                NativeImage img = (NativeImage) o;
                try {
                    if (failed) continue;
                    if (first) {
                        first = false;
                        if (img.getWidth() != cw || img.getHeight() != ch) { // real size differs: restart ffmpeg
                            cw = img.getWidth(); ch = img.getHeight();
                            try { ffIn.close(); } catch (IOException ignored) {}
                            ffmpeg.destroyForcibly();
                            launchFfmpeg(cw, ch);
                        }
                        bb = ByteBuffer.allocate(cw * ch * 4).order(ByteOrder.LITTLE_ENDIAN);
                        firstFrameNs = System.nanoTime();
                    }
                    if (img.getWidth() != cw || img.getHeight() != ch) continue; // window resized: skip
                    int[] px = img.copyPixelsAbgr(); // ABGR int == R,G,B,A bytes (little-endian)
                    bb.clear();
                    bb.asIntBuffer().put(px);
                    ffIn.write(bb.array(), 0, cw * ch * 4);
                } catch (IOException e) {
                    failed = true;
                    msg("Video failed (ffmpeg / encoder '" + Config.videoEncoder + "' problem)");
                } finally {
                    img.close();
                    pending.decrementAndGet();
                }
            }
            OutputStream out = ffIn;
            if (out != null) out.flush();
        } catch (Exception ignored) {}
    }

    private static void stopEncoder() {
        if (!encoderRunning) return;
        encoderRunning = false;
        try {
            Thread.sleep(300);
            queue.offer(POISON, 10, TimeUnit.SECONDS);
            writer.join(15000);
            OutputStream o = ffIn;
            if (o != null) o.close();
            if (ffmpeg != null && !ffmpeg.waitFor(15, TimeUnit.SECONDS)) ffmpeg.destroyForcibly();
        } catch (Exception ignored) {}
        if (game != null) { game.stop(); game = null; }
        if (mic != null) { mic.stop(); mic = null; }
    }

    /** Called on the render thread after every frame. Cheap: only requests an async GPU copy. */
    public static void captureFrame() {
        if (!encoderRunning) return;
        long now = System.nanoTime();
        if (now - lastFrameNs < SEC / encFps) return;
        if (pending.get() >= 2) return; // encoder is behind: drop frame, never stall the game
        lastFrameNs = now;
        pending.incrementAndGet();
        Framebuffer fb = MinecraftClient.getInstance().getFramebuffer();
        final ArrayBlockingQueue<Object> q = queue;
        ScreenshotRecorder.takeScreenshot(fb, Math.max(1, Config.downscale), img -> {
            if (!encoderRunning || !q.offer(img)) {
                img.close();
                pending.decrementAndGet();
            }
        });
    }

    private static void janitor() {
        if (!encoderRunning || manualActive) return;
        File[] fs = buf().toFile().listFiles();
        if (fs == null) return;
        long cut = System.currentTimeMillis() - 100_000;
        for (File f : fs) {
            String n = f.getName();
            if ((n.endsWith(".ts") || n.endsWith(".pcm") || n.endsWith(".txt")) && f.lastModified() < cut) f.delete();
        }
    }

    // ---------- manual recording ----------
    private static void startManualTask() {
        try {
            if (!encoderRunning) startEncoder();
            if (!encoderRunning) { manualWanted = false; return; }
            String st = stamp();
            manualName = st;
            manualStartNs = System.nanoTime();
            manualGamePcm = null; manualMicPcm = null;
            if (game != null) {
                manualGamePcm = buf().resolve("manual_game_" + st + ".pcm");
                game.startFile(manualGamePcm);
                manualGameStart = game.fileStartNs();
                mGameRate = game.rate; mGameCh = game.channels;
            }
            if (mic != null) {
                manualMicPcm = buf().resolve("manual_mic_" + st + ".pcm");
                mic.startFile(manualMicPcm);
                manualMicStart = mic.fileStartNs();
                mMicRate = mic.rate; mMicCh = mic.channels;
            }
            manualActive = true;
            mark("recording started");
            msg("REC started");
        } catch (IOException e) {
            manualWanted = false;
            msg("Could not start: " + e.getMessage());
        }
    }

    private static void stopManualTask() {
        if (!manualActive) return;
        mark("recording stopped");
        manualActive = false;
        msg("Saving...");
        final String pfx = prefix;
        final long first = firstFrameNs;
        final long startNs = manualStartNs;
        final String name = manualName;
        final Path gp = manualGamePcm, mp = manualMicPcm;
        final long gs = manualGameStart, ms = manualMicStart;
        stopEncoder(); // flushes the last video segment and the audio files
        List<Path> segs = new ArrayList<>();
        try {
            long iStart = first == 0 ? 0 : Math.max(0, Math.floorDiv(startNs - first, SEC));
            for (long i = iStart; ; i++) {
                Path p = buf().resolve(String.format("%s%06d.ts", pfx, i));
                if (!Files.exists(p)) break;
                segs.add(p);
            }
            if (segs.isEmpty()) {
                msg("No video frames were recorded.");
            } else {
                long t0 = first == 0 ? startNs : first + iStart * SEC;
                AudioPart g = (gp != null && Files.exists(gp)) ? new AudioPart(gp, mGameRate, mGameCh, Math.max(0, (gs - t0) / 1e9)) : null;
                AudioPart m = (mp != null && Files.exists(mp)) ? new AudioPart(mp, mMicRate, mMicCh, Math.max(0, (ms - t0) / 1e9)) : null;
                Path out = recs().resolve("rec_" + name + ".mp4");
                mux(segs, g, m, out);
                msg("Saved: " + out.getFileName());
            }
        } catch (Exception e) {
            e.printStackTrace();
            msg("Saving failed: " + e.getMessage());
        } finally {
            for (Path p : segs) try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            if (gp != null) try { Files.deleteIfExists(gp); } catch (IOException ignored) {}
            if (mp != null) try { Files.deleteIfExists(mp); } catch (IOException ignored) {}
        }
        reconcile(); // restart the clipper buffer if it is enabled
    }

    // ---------- clipper ----------
    private static void clipTask(int secs, long pressed) {
        try {
            if (!encoderRunning) { msg("Clipper is not running yet (join a world first)"); return; }
            Thread.sleep(1200); // let the segment that contains the moment finish
            final long first = firstFrameNs;
            final String pfx = prefix;
            if (first == 0) { msg("Clipper is still starting, try again in a moment"); return; }
            long iEnd = Math.max(0, Math.floorDiv(pressed - first, SEC));
            long iStart = Math.max(0, Math.floorDiv(pressed - secs * SEC - first, SEC));
            Path next = buf().resolve(String.format("%s%06d.ts", pfx, iEnd + 1));
            for (int k = 0; k < 40 && !Files.exists(next); k++) Thread.sleep(100);
            List<Path> segs = new ArrayList<>();
            for (long i = iStart; i <= iEnd; i++) {
                Path p = buf().resolve(String.format("%s%06d.ts", pfx, i));
                if (Files.exists(p)) segs.add(p);
            }
            if (segs.isEmpty()) { msg("Not enough video buffered yet"); return; }
            long t0 = first + iStart * SEC, t1 = first + (iEnd + 1) * SEC;
            String st = stamp();
            Path tg = buf().resolve("clip_game_" + st + ".pcm");
            Path tm = buf().resolve("clip_mic_" + st + ".pcm");
            AudioPart g = null, m = null;
            AudioRing gr = game, mr = mic;
            if (gr != null && gr.slice(tg, t0, t1)) g = new AudioPart(tg, gr.rate, gr.channels, 0);
            if (mr != null && mr.slice(tm, t0, t1)) m = new AudioPart(tm, mr.rate, mr.channels, 0);
            Path out = clips().resolve("clip_" + secs + "s_" + st + ".mp4");
            mux(segs, g, m, out);
            Files.deleteIfExists(tg);
            Files.deleteIfExists(tm);
            msg("Clip saved: " + out.getFileName());
        } catch (Exception e) {
            e.printStackTrace();
            msg("Clip failed: " + e.getMessage());
        }
    }

    // ---------- muxing ----------
    private static void mux(List<Path> segs, AudioPart g, AudioPart m, Path out) throws Exception {
        Files.createDirectories(out.getParent());
        Path list = buf().resolve("concat_" + System.nanoTime() + ".txt");
        StringBuilder sb = new StringBuilder();
        for (Path p : segs) {
            sb.append("file '").append(p.toAbsolutePath().toString().replace('\\', '/').replace("'", "'\\''")).append("'\n");
        }
        Files.writeString(list, sb.toString());
        List<String> c = new ArrayList<>(List.of(Config.ffmpeg, "-y", "-f", "concat", "-safe", "0", "-i", list.toString()));
        int n = 0;
        for (AudioPart a : new AudioPart[]{g, m}) {
            if (a == null) continue;
            c.addAll(List.of("-itsoffset", String.format(Locale.ROOT, "%.3f", a.offset),
                "-f", "s16le", "-ar", String.valueOf(a.rate), "-ac", String.valueOf(a.ch), "-i", a.pcm.toString()));
            n++;
        }
        c.addAll(List.of("-map", "0:v"));
        if (n == 2) c.addAll(List.of("-filter_complex", "[1:a][2:a]amix=inputs=2:duration=longest:normalize=0[a]", "-map", "[a]"));
        else if (n == 1) c.addAll(List.of("-map", "1:a"));
        c.addAll(List.of("-c:v", "copy"));
        if (n > 0) c.addAll(List.of("-c:a", "aac", "-b:a", "192k"));
        c.addAll(List.of("-movflags", "+faststart", out.toString()));
        ProcessBuilder pb = new ProcessBuilder(c);
        pb.redirectErrorStream(true);
        pb.redirectOutput(buf().resolve("ffmpeg-mux.log").toFile());
        pb.start().waitFor();
        Files.deleteIfExists(list);
    }
}
