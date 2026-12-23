package com.example.syncscreen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import java.nio.file.Path;
import java.util.*;
import java.util.function.IntFunction;

class PanelScreen extends Screen {
    private static final String[] TABS = {"Playlist", "Images", "Screen", "Audio"};
    private final BlockPos pos;
    private int tab, page, revision, x, y;
    private EditBox input;
    private String typed = "";

    private PanelScreen(BlockPos pos) {
        super(Component.literal("Panel"));
        this.pos = pos;
    }
    static void open(BlockPos pos) { Minecraft.getInstance().setScreen(new PanelScreen(pos)); }

    private PanelEntity panel() {
        return minecraft.level.getBlockEntity(pos) instanceof PanelEntity p ? p : null;
    }
    private void send(String op, String text, long n) { ClientMedia.send(pos, op, text, n); }

    private void button(String label, int bx, int by, int w, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> action.run()).bounds(bx, by, w, 20).build());
    }

    @Override protected void init() {
        PanelEntity p = panel();
        if (p == null) return;
        revision = p.revision;
        x = width / 2 - 155;
        y = Math.max(5, height / 2 - 115);
        for (int i = 0; i < TABS.length; i++) {
            int t = i;
            button(tab == i ? "[" + TABS[i] + "]" : TABS[i], x + i * 78, y, 76, () -> { tab = t; page = 0; rebuildWidgets(); });
        }
        if (tab < 2) media(p);
        else if (tab == 2) {
            slider(p, "width", "Width (blocks)", 1, 32, 0, 0, v -> "" + v);
            slider(p, "height", "Height (blocks)", 1, 18, 1, 0, v -> "" + v);
            slider(p, "bright", "Brightness %", 10, 100, 0, 1, v -> "" + v);
            slider(p, "range", "Render distance", 16, 128, 1, 1, v -> "" + v);
            cycle(p, "halign", "Horizontal: ", new String[]{"Left", "Center", "Right"}, 0, 2);
            cycle(p, "valign", "Vertical: ", new String[]{"Top", "Middle", "Bottom"}, 1, 2);
            cycle(p, "fit", "Picture: ", new String[]{"Fit", "Stretch", "Crop", "Auto shape", "Auto blocks"}, 0, 3);
            cycle(p, "sides", "Sides: ", new String[]{"Front only", "Both"}, 0, 4);
            cycle(p, "glow", "Glow: ", new String[]{"Off", "Soft", "Bright"}, 1, 4);
            button(p.flag("public") ? "Editing: Everyone" : "Editing: Owner/OP", x + 157, y + 102, 153,
                () -> send("toggle", "public", 0));
        } else {
            slider(p, "volume", "Panel volume %", 0, 100, 0, 0, v -> "" + v);
            slider(p, "speed", "Speed", 2, 8, 1, 0, v -> v / 4.0 + "x");
            slider(p, "min", "Full volume within", 0, 64, 0, 1, v -> v + " blocks");
            slider(p, "max", "Silent beyond", 1, 96, 1, 1, v -> v + " blocks");
            addRenderableWidget(new Slider(x, y + 78, "My volume %", 0, 100,
                Math.round(ClientMedia.userVolume * 100), v -> "" + v, v -> ClientMedia.userVolume = v / 100f));
        }
    }

    private void media(PanelEntity p) {
        boolean images = tab == 1;
        input = new EditBox(font, x, y + 28, 258, 20, Component.literal("Link"));
        input.setMaxLength(1000);
        input.setValue(typed);
        input.setResponder(s -> typed = s);
        input.setHint(Component.literal("Paste a link, or drag a file onto this window"));
        addRenderableWidget(input);
        button("Add", x + 260, y + 28, 50, () -> {
            if (!typed.isBlank()) send("add", typed.trim(), 0);
            typed = "";
            input.setValue("");
        });
        List<String> list = p.list(images ? "images" : "playlist");
        int perPage = images ? 6 : 5;
        page = Math.max(0, Math.min(page, (list.size() - 1) / perPage));
        for (int row = 0; row < perPage && page * perPage + row < list.size(); row++) {
            int i = page * perPage + row;
            if (images) {
                int bx = x + (row % 3) * 105, by = y + 54 + (row / 3) * 80;
                button("Show", bx, by + 56, 72, () -> send("show", "", i));
                button("X", bx + 74, by + 56, 22, () -> send("removeImage", "", i));
            } else {
                button("Play", x + 236, y + 54 + row * 22, 50, () -> send("play", "", i));
                button("X", x + 290, y + 54 + row * 22, 20, () -> send("remove", "", i));
            }
        }
        if (images) {
            button("<", x, y + 216, 20, () -> { page--; rebuildWidgets(); });
            button(">", x + 22, y + 216, 20, () -> { page++; rebuildWidgets(); });
            button("Back to video", x + 50, y + 216, 100, () -> send("hideImage", "", 0));
            slider(p, "slideshow", "Slideshow", 0, 60, 1, 7, v -> v == 0 ? "off" : v + "s");
        } else {
            addRenderableWidget(new Bar(x, y + 166));
            int cy = y + 186;
            button("|<", x, cy, 24, () -> send("prev", "", 0));
            button(p.flag("paused") || !p.flag("active") ? "Play" : "Pause", x + 26, cy, 46, () -> send("pause", "", 0));
            button(">|", x + 74, cy, 24, () -> send("next", "", 0));
            button("Repeat: " + (p.flag("repeat") ? "on" : "off"), x + 100, cy, 76, () -> send("toggle", "repeat", 0));
            button("Shuffle: " + (p.flag("shuffle") ? "on" : "off"), x + 178, cy, 86, () -> send("toggle", "shuffle", 0));
            button("<", x + 266, cy, 20, () -> { page--; rebuildWidgets(); });
            button(">", x + 290, cy, 20, () -> { page++; rebuildWidgets(); });
        }
    }

    private void slider(PanelEntity p, String key, String label, int min, int max, int column, int row, IntFunction<String> show) {
        int scale = key.equals("speed") ? 25 : 1;
        addRenderableWidget(new Slider(x + column * 157, y + 30 + row * 24 + (row == 7 ? 18 : 0), label, min, max,
            p.num(key) / scale, show, v -> send("set", key, (long) v * scale)));
    }

    private void cycle(PanelEntity p, String key, String label, String[] names, int column, int row) {
        button(label + names[p.num(key)], x + column * 157, y + 30 + row * 24, 153,
            () -> send("set", key, (p.num(key) + 1) % names.length));
    }

    private static String title(String entry) {
        String[] parts = entry.split("\n");
        return parts[parts.length - 1];
    }

    @Override public void tick() {
        PanelEntity p = panel();
        if (p == null) { onClose(); return; }
        // Rebuild when the server sends changes, but not mid-drag
        if (p.revision != revision && !isDragging()) rebuildWidgets();
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        super.render(g, mouseX, mouseY, partial);
        PanelEntity p = panel();
        if (p == null || tab > 1) return;
        List<String> list = p.list(tab == 1 ? "images" : "playlist");
        int perPage = tab == 1 ? 6 : 5;
        for (int row = 0; row < perPage && page * perPage + row < list.size(); row++) {
            int i = page * perPage + row;
            if (tab == 1) {
                int bx = x + (row % 3) * 105, by = y + 54 + (row / 3) * 80;
                var thumb = ClientMedia.thumbnail(list.get(i));
                if (thumb.id != null) g.blit(thumb.id, bx, by, 0, 0, 96, 54, 96, 54);
                else g.drawString(font, "Loading...", bx + 20, by + 24, 0xAAAAAA);
            } else {
                boolean now = p.flag("active") && i == p.num("index");
                String text = font.plainSubstrByWidth((i + 1) + ". " + title(list.get(i)), 228);
                g.drawString(font, text, x, y + 60 + row * 22, now ? 0x55FF55 : 0xFFFFFF);
            }
        }
    }

    private static String time(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
            : String.format("%d:%02d", s / 60, s % 60);
    }

    /** Click or drag anywhere on it to jump there. */
    private class Bar extends AbstractWidget {
        private double drag = -1;

        Bar(int bx, int by) { super(bx, by, 310, 16, Component.empty()); }

        private void point(double mouseX) { drag = Math.max(0, Math.min(1, (mouseX - getX()) / getWidth())); }
        @Override public void onClick(double mx, double my) { point(mx); }
        @Override public void onDrag(double mx, double my, double dx, double dy) { point(mx); }
        @Override public void onRelease(double mx, double my) {
            PanelEntity p = panel();
            if (p != null && drag >= 0 && p.data.getLong("duration") > 0)
                send("seekto", "", (long) (drag * p.data.getLong("duration")));
            drag = -1;
        }
        @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            PanelEntity p = panel();
            if (p == null) return;
            long end = p.data.getLong("duration");
            long now = !p.flag("active") ? 0 : drag >= 0 ? (long) (drag * end) : Math.min(p.position(), end);
            int filled = end > 0 ? (int) (getWidth() * now / end) : 0;
            g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), 0xFF333333);
            g.fill(getX(), getY(), getX() + filled, getY() + getHeight(), 0xFFCC0000);
            g.fill(getX() + filled - 1, getY(), getX() + filled + 2, getY() + getHeight(), 0xFFFFFFFF);
            String label = end > 0 ? time(now) + " / " + time(end) : "Length not known yet";
            if (isHovered() && end > 0 && drag < 0)
                label += "  (go to " + time((long) (end * Math.max(0, Math.min(1, (mouseX - getX()) / (double) getWidth())))) + ")";
            g.drawCenteredString(font, label, getX() + getWidth() / 2, getY() + 4, 0xFFFFFF);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) {}
    }

    @Override public void onFilesDrop(List<Path> paths) {
        paths.forEach(path -> ClientMedia.uploadFile(pos, path));
    }
    @Override public boolean isPauseScreen() { return false; }

    private static class Slider extends AbstractSliderButton {
        private final String label;
        private final int min, max;
        private final IntFunction<String> show;
        private final java.util.function.IntConsumer apply;

        Slider(int x, int y, String label, int min, int max, int now, IntFunction<String> show, java.util.function.IntConsumer apply) {
            super(x, y, 153, 20, Component.empty(), (double) (now - min) / (max - min));
            this.label = label; this.min = min; this.max = max; this.show = show; this.apply = apply;
            updateMessage();
        }
        private int current() { return (int) Math.round(min + value * (max - min)); }
        @Override protected void updateMessage() {
            if (show != null) setMessage(Component.literal(label + ": " + show.apply(current())));
        }
        @Override protected void applyValue() {}
        @Override public void onRelease(double mx, double my) {
            super.onRelease(mx, my);
            apply.accept(current());
        }
    }
}
