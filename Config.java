package com.strengthclipper;

import net.fabricmc.loader.api.FabricLoader;
import java.io.*;
import java.nio.file.*;
import java.util.Properties;

public final class Config {
    public static final int[] FPS_OPTIONS = {30, 60, 80, 100};
    /** Recording frames per second. */
    public static volatile int fps = 30;
    /** 1 = full resolution, 2 = half width/height (4x fewer pixels = much lighter). */
    public static int downscale = 1;
    /** libx264 (CPU), or h264_nvenc (NVIDIA), h264_amf (AMD), h264_qsv (Intel). */
    public static String videoEncoder = "libx264";
    public static String ffmpeg = "ffmpeg";
    /** Part of the device name that captures what you HEAR (game sounds + voice chat). */
    public static String gameAudioDevice = "Stereo Mix";
    /** Part of the microphone device name. Empty = system default mic. */
    public static String micDevice = "";
    /** Clipper = always keeps the last 60 seconds so you can save a clip. */
    public static volatile boolean clipperEnabled = false;

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("strengthclipper.properties");
    }

    public static synchronized void load() {
        Properties p = new Properties();
        try {
            if (Files.exists(file())) try (InputStream in = Files.newInputStream(file())) { p.load(in); }
            fps = Math.max(1, Integer.parseInt(p.getProperty("fps", "30").trim()));
            downscale = Math.max(1, Integer.parseInt(p.getProperty("downscale", "1").trim()));
            videoEncoder = p.getProperty("videoEncoder", "libx264").trim();
            ffmpeg = p.getProperty("ffmpegPath", "ffmpeg");
            gameAudioDevice = p.getProperty("gameAudioDevice", "Stereo Mix");
            micDevice = p.getProperty("micDevice", "");
            clipperEnabled = Boolean.parseBoolean(p.getProperty("clipperEnabled", "false").trim());
        } catch (Exception e) { e.printStackTrace(); }
        save();
    }

    public static synchronized void save() {
        Properties p = new Properties();
        p.setProperty("fps", String.valueOf(fps));
        p.setProperty("downscale", String.valueOf(downscale));
        p.setProperty("videoEncoder", videoEncoder);
        p.setProperty("ffmpegPath", ffmpeg);
        p.setProperty("gameAudioDevice", gameAudioDevice);
        p.setProperty("micDevice", micDevice);
        p.setProperty("clipperEnabled", String.valueOf(clipperEnabled));
        try (OutputStream out = Files.newOutputStream(file())) { p.store(out, "StrengthClipper"); }
        catch (IOException e) { e.printStackTrace(); }
    }
}
