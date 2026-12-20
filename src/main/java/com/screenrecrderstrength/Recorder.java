package com.screenrecrderstrength;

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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Low-impact design: the render thread only asks the GPU for an async copy of the frame (no waiting).
 * All pixel conversion and encoding happens on a low-priority background thread and in ffmpeg.
 * If the encoder falls behind, frames are dropped instead of slowing the game down.
 */
public final class Recorder {
    private static final Object POISON = new Object();
    private static volatile boolean recording;
    private static volatile Process ffmpeg;
    private static volatile OutputStream ffIn;
    private static volatile boolean failed;
    private static ArrayBlockingQueue<Object> queue;
    private static final AtomicInteger pending = new AtomicInteger();
    private static Thread writer;
    private static long lastFrameNs;
    private static Path dir;
    private static AudioTap gameAudio, mic;
    private static long startMs;

    public static boolean isRecording() { return recording; }

    public static void toggle() { if (recording) stop(); else start(); }

    private static void msg(String s) {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendMessage(Text.literal("[screenrecrderStrength] " + s), true);
        });
    }

    public static void start() {
        MinecraftClient mc = MinecraftClient.getInstance();
        try {
            String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(new Date());
            dir = mc.runDirectory.toPath().resolve("screenrecrderStrength").resolve(stamp);
            Files.createDirectories(dir);

            ffmpeg = null; ffIn = null; failed = false;
            queue = new ArrayBlockingQueue<>(4);
            pending.set(0);
            final ArrayBlockingQueue<Object> q = queue;
            final Path d = dir;
            writer = new Thread(() -> runWriter(q, d), "srs-video-writer");
            writer.setPriority(Thread.MIN_PRIORITY);
            writer.setDaemon(true);
            writer.start();

            mic = AudioTap.open(Config.micDevice, dir.resolve("mic.wav").toFile());
            gameAudio = AudioTap.open(Config.gameAudioDevice, dir.resolve("game_audio.wav").toFile());

            startMs = System.currentTimeMillis();
            lastFrameNs = 0;
            recording = true;
            mark("recording started");
            msg("REC started" + (mic == null ? " (no mic found)" : "")
                + (gameAudio == null ? " (game audio device '" + Config.gameAudioDevice + "' not found)" : ""));
        } catch (IOException e) {
            msg("Could not start: " + e.getMessage());
            recording = false;
        }
    }

    private static void launchFfmpeg(int w, int h, Path d) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(Config.ffmpeg, "-y",
            "-use_wallclock_as_timestamps", "1",
            "-f", "rawvideo", "-pixel_format", "rgba",
            "-video_size", w + "x" + h, "-framerate", String.valueOf(Config.fps), "-i", "-",
            "-vf", "crop=trunc(iw/2)*2:trunc(ih/2)*2,fps=" + Config.fps,
            "-c:v", Config.videoEncoder));
        String enc = Config.videoEncoder;
        if (enc.equals("libx264")) cmd.addAll(List.of("-preset", "ultrafast", "-crf", "23"));
        else if (enc.contains("nvenc")) cmd.addAll(List.of("-preset", "p1", "-cq", "23"));
        else cmd.addAll(List.of("-b:v", "12M"));
        cmd.addAll(List.of("-pix_fmt", "yuv420p", d.resolve("video.mp4").toString()));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.redirectOutput(d.resolve("ffmpeg-video.log").toFile());
        ffmpeg = pb.start();
        ffIn = new BufferedOutputStream(ffmpeg.getOutputStream(), 1 << 20);
    }

    /** Background thread: converts frames to raw RGBA and feeds ffmpeg. */
    private static void runWriter(ArrayBlockingQueue<Object> q, Path d) {
        ByteBuffer bb = null;
        int cw = 0, ch = 0;
        try {
            while (true) {
                Object o = q.take();
                if (o == POISON) break;
                NativeImage img = (NativeImage) o;
                try {
                    if (failed) continue;
                    if (ffIn == null) { // start ffmpeg with the real frame size
                        cw = img.getWidth(); ch = img.getHeight();
                        launchFfmpeg(cw, ch, d);
                        bb = ByteBuffer.allocate(cw * ch * 4).order(ByteOrder.LITTLE_ENDIAN);
                    }
                    if (img.getWidth() != cw || img.getHeight() != ch) continue; // window resized: skip
                    int[] px = img.copyPixelsAbgr(); // ABGR int == R,G,B,A bytes in little-endian
                    bb.clear();
                    bb.asIntBuffer().put(px);
                    ffIn.write(bb.array(), 0, cw * ch * 4);
                } catch (IOException e) {
                    failed = true;
                    recording = false;
                    msg("Video failed (is ffmpeg installed / is the encoder '" + Config.videoEncoder + "' valid?)");
                } finally {
                    img.close();
                    pending.decrementAndGet();
                }
            }
            if (ffIn != null) ffIn.flush();
        } catch (Exception ignored) {}
    }

    /** Called on the render thread after every frame. Very cheap: just requests an async GPU copy. */
    public static void captureFrame() {
        if (!recording) return;
        long now = System.nanoTime();
        if (now - lastFrameNs < 1_000_000_000L / Config.fps) return;
        if (pending.get() >= 2) return; // encoder is behind: drop frame, never stall the game
        lastFrameNs = now;
        pending.incrementAndGet();
        Framebuffer fb = MinecraftClient.getInstance().getFramebuffer();
        final ArrayBlockingQueue<Object> q = queue;
        ScreenshotRecorder.takeScreenshot(fb, Math.max(1, Config.downscale), img -> {
            if (!recording || !q.offer(img)) {
                img.close();
                pending.decrementAndGet();
            }
        });
    }

    public static void mark(String text) {
        if (dir == null || !recording) return;
        try {
            double t = (System.currentTimeMillis() - startMs) / 1000.0;
            Files.writeString(dir.resolve("markers.txt"), String.format("%.2fs  %s%n", t, text),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {}
    }

    public static void stop() {
        if (!recording) return;
        mark("recording stopped");
        recording = false;
        msg("Saving...");
        final Path d = dir; final AudioTap g = gameAudio, m = mic;
        final Thread wr = writer; final ArrayBlockingQueue<Object> q = queue;
        new Thread(() -> {
            try {
                Thread.sleep(300); // let in-flight frames arrive
                q.offer(POISON, 10, TimeUnit.SECONDS);
                wr.join();
                OutputStream in = ffIn;
                if (in != null) { in.close(); ffmpeg.waitFor(); }
                if (g != null) g.close();
                if (m != null) m.close();
                mux(d, g != null, m != null);
                msg("Saved to " + d);
            } catch (Exception e) { e.printStackTrace(); }
        }, "srs-finish").start();
    }

    /** Combines video + game audio + mic into final.mp4 (original tracks are kept as separate files). */
    private static void mux(Path d, boolean hasGame, boolean hasMic) throws Exception {
        if (!Files.exists(d.resolve("video.mp4"))) return;
        List<String> c = new ArrayList<>(List.of(Config.ffmpeg, "-y", "-i", d.resolve("video.mp4").toString()));
        if (hasGame) { c.add("-i"); c.add(d.resolve("game_audio.wav").toString()); }
        if (hasMic)  { c.add("-i"); c.add(d.resolve("mic.wav").toString()); }
        if (hasGame && hasMic) {
            c.addAll(List.of("-filter_complex", "[1:a][2:a]amix=inputs=2:duration=longest:normalize=0[a]",
                "-map", "0:v", "-map", "[a]"));
        } else if (hasGame || hasMic) {
            c.addAll(List.of("-map", "0:v", "-map", "1:a"));
        } else {
            return;
        }
        c.addAll(List.of("-c:v", "copy", "-c:a", "aac", "-b:a", "192k", d.resolve("final.mp4").toString()));
        ProcessBuilder pb = new ProcessBuilder(c);
        pb.redirectErrorStream(true);
        pb.redirectOutput(d.resolve("ffmpeg-mux.log").toFile());
        pb.start().waitFor();
    }
}
