package com.strengthclipper;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.io.File;
import java.util.List;

/**
 * The "S" menu. Left: record, FPS, clipper, folders. Right: two sections,
 * "Videos" (long recordings) and "Medal Clips" (clips saved with the clipper).
 */
public class RecorderScreen extends Screen {
    private static boolean showClips = false; // remembers the last chosen section
    private final Screen parent;
    private int page = 0;

    public RecorderScreen(Screen parent) {
        super(Text.literal("StrengthClipper"));
        this.parent = parent;
    }

    private static Text recLabel() {
        return Text.literal(Recorder.isManualOn() ? "Recording: ON  (click to stop)" : "Recording: OFF (click to start)");
    }

    private static Text fpsLabel() { return Text.literal("Video FPS: " + Config.fps); }

    private static Text clipLabel() { return Text.literal("Medal Clipper: " + (Config.clipperEnabled ? "ON" : "OFF")); }

    private static int nextFps(int cur) {
        int[] o = Config.FPS_OPTIONS;
        for (int i = 0; i < o.length; i++) if (o[i] == cur) return o[(i + 1) % o.length];
        return o[0];
    }

    private static String label(File f) {
        String n = f.getName().replace(".mp4", "");
        try {
            String[] p = n.split("_");
            if (n.startsWith("clip_")) return p[1] + "   " + p[2].substring(5) + " " + p[3].substring(0, 5).replace('-', ':');
            if (n.startsWith("rec_")) return "Video   " + p[1].substring(5) + " " + p[2].substring(0, 5).replace('-', ':');
        } catch (Exception ignored) {}
        return n;
    }

    private void line(int x, int y, Text t) {
        addDrawableChild(new TextWidget(x, y, textRenderer.getWidth(t), 10, t, textRenderer));
    }

    @Override
    protected void init() {
        int cx = width / 2;
        int left = cx - 175, right = cx + 5;

        Text title = Text.literal("S  StrengthClipper").formatted(Formatting.RED, Formatting.BOLD);
        line(cx - textRenderer.getWidth(title) / 2, 10, title);

        // ---------- left column ----------
        int y = 34;
        addDrawableChild(ButtonWidget.builder(recLabel(), b -> {
            Recorder.toggleManual();
            b.setMessage(recLabel());
        }).dimensions(left, y, 170, 20).build());
        y += 24;
        addDrawableChild(ButtonWidget.builder(fpsLabel(), b -> {
            Config.fps = nextFps(Config.fps);
            Config.save();
            b.setMessage(fpsLabel());
        }).dimensions(left, y, 170, 20).build());
        y += 24;
        addDrawableChild(ButtonWidget.builder(clipLabel(), b -> {
            Recorder.setClipper(!Config.clipperEnabled);
            b.setMessage(clipLabel());
        }).dimensions(left, y, 170, 20).build());
        y += 28;

        line(left, y, Text.literal("Open folder:").formatted(Formatting.GRAY));
        y += 12;
        addDrawableChild(ButtonWidget.builder(Text.literal("Videos"), b -> Recorder.openVideosFolder())
            .dimensions(left, y, 83, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Medal Clips"), b -> Recorder.openClipsFolder())
            .dimensions(left + 87, y, 83, 20).build());
        y += 30;

        line(left, y, Text.literal("F9   start / stop recording").formatted(Formatting.GRAY)); y += 12;
        line(left, y, Text.literal("F6 / F7 / F8   clip last 15 / 30 / 60 s").formatted(Formatting.GRAY)); y += 12;
        line(left, y, Text.literal("(Medal Clipper must be ON)").formatted(Formatting.GRAY)); y += 12;
        line(left, y, Text.literal("Keys can be changed in Controls").formatted(Formatting.GRAY));

        // ---------- right column: two sections ----------
        int nVideos = Recorder.listVideos(false).size();
        int nClips = Recorder.listVideos(true).size();

        ButtonWidget tabVideos = addDrawableChild(ButtonWidget.builder(Text.literal("Videos (" + nVideos + ")"), b -> {
            showClips = false; page = 0; clearChildren(); init();
        }).dimensions(right, 34, 83, 20).build());
        ButtonWidget tabClips = addDrawableChild(ButtonWidget.builder(Text.literal("Medal Clips (" + nClips + ")"), b -> {
            showClips = true; page = 0; clearChildren(); init();
        }).dimensions(right + 87, 34, 83, 20).build());
        // the selected section is shown greyed out
        if (showClips) tabClips.active = false; else tabVideos.active = false;

        List<File> vids = Recorder.listVideos(showClips);
        int rows = Math.max(3, Math.min(8, (height - 130) / 22));
        int pages = Math.max(1, (vids.size() + rows - 1) / rows);
        if (page > pages - 1) page = pages - 1;

        Text head = Text.literal(showClips ? "Medal Clips - made with the clipper" : "Videos - long recordings")
            .formatted(Formatting.GRAY);
        line(right, 58, head);

        int y2 = 72;
        if (vids.isEmpty()) {
            line(right, y2, Text.literal(showClips ? "No clips yet. Turn the clipper ON and press F6/F7/F8." : "No videos yet. Press F9 to record.")
                .formatted(Formatting.GRAY));
        }
        for (int i = page * rows; i < Math.min(vids.size(), (page + 1) * rows); i++) {
            final File f = vids.get(i);
            addDrawableChild(ButtonWidget.builder(Text.literal(label(f)), b -> Recorder.openPath(f))
                .dimensions(right, y2, 170, 20).build());
            y2 += 22;
        }
        int ny = 72 + rows * 22 + 2;
        addDrawableChild(ButtonWidget.builder(Text.literal("< Prev"), b -> { if (page > 0) { page--; clearChildren(); init(); } })
            .dimensions(right, ny, 83, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Next >"), b -> { if (page < pages - 1) { page++; clearChildren(); init(); } })
            .dimensions(right + 87, ny, 83, 20).build());
        line(right, ny + 24, Text.literal("Page " + (page + 1) + " / " + pages).formatted(Formatting.GRAY));

        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
            .dimensions(cx - 60, height - 28, 120, 20).build());
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }
}
