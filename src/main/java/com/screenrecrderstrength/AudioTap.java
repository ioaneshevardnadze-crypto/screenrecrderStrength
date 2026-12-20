package com.screenrecrderstrength;

import javax.sound.sampled.*;
import java.io.File;

/** Records one audio input device into a WAV file. */
public final class AudioTap {
    private TargetDataLine line;
    private Thread thread;
    public final File file;

    private AudioTap(File file) { this.file = file; }

    /** @param nameContains device name filter; empty = default device. Returns null if no device works. */
    public static AudioTap open(String nameContains, File out) {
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
                AudioTap tap = new AudioTap(out);
                tap.line = l;
                final TargetDataLine fl = l;
                tap.thread = new Thread(() -> {
                    try { AudioSystem.write(new AudioInputStream(fl), AudioFileFormat.Type.WAVE, out); }
                    catch (Exception ignored) {}
                }, "srs-audio-" + out.getName());
                tap.thread.start();
                return tap;
            }
        } catch (Exception e) { e.printStackTrace(); }
        return null;
    }

    public void close() {
        try { line.stop(); line.close(); thread.join(3000); } catch (Exception ignored) {}
    }
}
