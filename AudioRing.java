package com.strengthclipper;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;

/**
 * Captures one audio input device. The last ~80 seconds are kept in memory (for clips),
 * and the audio can additionally be written to a raw PCM file (for long recordings).
 */
public final class AudioRing {
    public final int rate, channels;
    private final int bytesPerSec, frame;
    private final TargetDataLine line;
    private final byte[] ring;
    private long written;      // total bytes read from the device
    private long startNs;      // System.nanoTime() of byte 0
    private OutputStream fileOut;
    private long fileStartNs;
    private volatile boolean stopped;
    private Thread thread;

    private AudioRing(TargetDataLine line, AudioFormat f) {
        this.line = line;
        this.rate = (int) f.getSampleRate();
        this.channels = f.getChannels();
        this.frame = f.getFrameSize();
        this.bytesPerSec = rate * frame;
        this.ring = new byte[bytesPerSec * 80];
    }

    /** @param nameContains device name filter; empty = default device. Returns null if no device works. */
    public static AudioRing open(String nameContains) {
        AudioFormat[] formats = {
            new AudioFormat(48000f, 16, 2, true, false),
            new AudioFormat(44100f, 16, 2, true, false),
            new AudioFormat(44100f, 16, 1, true, false)
        };
        try {
            for (AudioFormat f : formats) {
                DataLine.Info info = new DataLine.Info(TargetDataLine.class, f);
                TargetDataLine l = null;
                if (nameContains == null || nameContains.isBlank()) {
                    if (AudioSystem.isLineSupported(info)) l = (TargetDataLine) AudioSystem.getLine(info);
                } else {
                    for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
                        if (!mi.getName().toLowerCase().contains(nameContains.toLowerCase())) continue;
                        Mixer m = AudioSystem.getMixer(mi);
                        if (m.isLineSupported(info)) { l = (TargetDataLine) m.getLine(info); break; }
                    }
                }
                if (l == null) continue;
                l.open(f);
                l.start();
                AudioRing r = new AudioRing(l, f);
                r.begin();
                return r;
            }
        } catch (Exception e) { e.printStackTrace(); }
        return null;
    }

    private void begin() {
        thread = new Thread(() -> {
            byte[] buf = new byte[frame * 2048];
            while (!stopped) {
                int n = line.read(buf, 0, buf.length);
                if (n <= 0) { if (!line.isOpen()) break; continue; }
                long now = System.nanoTime();
                synchronized (this) {
                    if (written == 0) startNs = now - (long) (n * 1e9 / bytesPerSec);
                    int cap = ring.length;
                    int pos = (int) (written % cap);
                    int firstPart = Math.min(n, cap - pos);
                    System.arraycopy(buf, 0, ring, pos, firstPart);
                    if (firstPart < n) System.arraycopy(buf, firstPart, ring, 0, n - firstPart);
                    if (fileOut != null) {
                        try { fileOut.write(buf, 0, n); } catch (IOException e) { fileOut = null; }
                    }
                    written += n;
                }
            }
        }, "srs-audio");
        thread.setDaemon(true);
        thread.start();
    }

    /** Also write everything from now on into a raw PCM file (s16le). */
    public synchronized void startFile(Path p) throws IOException {
        fileOut = new BufferedOutputStream(Files.newOutputStream(p), 1 << 16);
        fileStartNs = written == 0 ? System.nanoTime() : startNs + (long) (written * 1e9 / bytesPerSec);
    }

    public synchronized long fileStartNs() { return fileStartNs; }

    /** Copies the audio between two System.nanoTime() moments into a raw PCM file. */
    public synchronized boolean slice(Path out, long t0, long t1) throws IOException {
        if (written == 0) return false;
        long b0 = (long) ((t0 - startNs) / 1e9 * bytesPerSec);
        long b1 = (long) ((t1 - startNs) / 1e9 * bytesPerSec);
        b0 -= Math.floorMod(b0, (long) frame);
        b1 -= Math.floorMod(b1, (long) frame);
        long lowest = Math.max(0, written - ring.length);
        long pad = 0;
        if (b0 < lowest) { pad = lowest - b0; b0 = lowest; }
        if (b1 > written) b1 = written;
        if (b1 <= b0) return false;
        long maxPad = (long) ((t1 - t0) / 1e9 * bytesPerSec);
        pad = Math.min(pad, maxPad);
        try (OutputStream o = new BufferedOutputStream(Files.newOutputStream(out))) {
            byte[] zeros = new byte[frame * 1024];
            long left = pad - Math.floorMod(pad, (long) frame);
            while (left > 0) {
                int k = (int) Math.min(left, zeros.length);
                o.write(zeros, 0, k);
                left -= k;
            }
            long pos = b0;
            while (pos < b1) {
                int idx = (int) (pos % ring.length);
                int k = (int) Math.min(b1 - pos, ring.length - idx);
                o.write(ring, idx, k);
                pos += k;
            }
        }
        return true;
    }

    public void stop() {
        stopped = true;
        try { line.stop(); line.close(); } catch (Exception ignored) {}
        try { thread.join(2000); } catch (InterruptedException ignored) {}
        synchronized (this) {
            if (fileOut != null) {
                try { fileOut.close(); } catch (IOException ignored) {}
                fileOut = null;
            }
        }
    }
}
