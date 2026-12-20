package com.screenrecrderstrength;

import net.fabricmc.loader.api.FabricLoader;
import java.io.*;
import java.nio.file.*;
import java.util.Properties;

public final class Config {
    /** Recording frames per second. Lower = less FPS impact. */
    public static int fps = 30;
    /** 1 = full resolution, 2 = half width/height (4x fewer pixels = much lighter), 3, 4... */
    public static int downscale = 1;
    /** libx264 (CPU), or a GPU encoder: h264_nvenc (NVIDIA), h264_amf (AMD), h264_qsv (Intel). */
    public static String videoEncoder = "libx264";
    public static String ffmpeg = "ffmpeg";
    /** Part of the device name that captures what you HEAR (game sounds + voice chat). */
    public static String gameAudioDevice = "Stereo Mix";
    /** Part of the microphone device name. Empty = system default mic. */
    public static String micDevice = "";

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("screenrecrderstrength.properties");
        Properties p = new Properties();
        try {
            if (Files.exists(file)) try (InputStream in = Files.newInputStream(file)) { p.load(in); }
            fps = Math.max(1, Integer.parseInt(p.getProperty("fps", "30").trim()));
            downscale = Math.max(1, Integer.parseInt(p.getProperty("downscale", "1").trim()));
            videoEncoder = p.getProperty("videoEncoder", "libx264").trim();
            ffmpeg = p.getProperty("ffmpegPath", "ffmpeg");
            gameAudioDevice = p.getProperty("gameAudioDevice", "Stereo Mix");
            micDevice = p.getProperty("micDevice", "");
            p.setProperty("fps", String.valueOf(fps));
            p.setProperty("downscale", String.valueOf(downscale));
            p.setProperty("videoEncoder", videoEncoder);
            p.setProperty("ffmpegPath", ffmpeg);
            p.setProperty("gameAudioDevice", gameAudioDevice);
            p.setProperty("micDevice", micDevice);
            try (OutputStream out = Files.newOutputStream(file)) { p.store(out, "screenrecrderStrength"); }
        } catch (Exception e) { e.printStackTrace(); }
    }
}
