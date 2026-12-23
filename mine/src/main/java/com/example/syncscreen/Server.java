package com.example.syncscreen;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.network.PacketDistributor;
import java.io.*;
import java.nio.file.*;
import java.util.*;

final class Server {
    private static final int MAX_FILE = 50 * 1024 * 1024;
    private static final long MAX_TOTAL = 1024L * 1024 * 1024;
    private static final Map<UUID, Deque<Download>> DOWNLOADS = new HashMap<>();
    private static class Download { String id; int offset; Download(String id) { this.id = id; } }

    private static Path folder(MinecraftServer s) throws IOException {
        return Files.createDirectories(s.getWorldPath(LevelResource.ROOT).resolve("syncscreen_uploads"));
    }

    private static boolean canEdit(ServerPlayer p, PanelEntity panel) {
        return p.blockPosition().distSqr(panel.getBlockPos()) <= 100
            && (p.hasPermissions(2) || panel.flag("public")
                || panel.data.hasUUID("owner") && panel.data.getUUID("owner").equals(p.getUUID()));
    }

    static void action(Net.Action a, Player player) {
        ServerPlayer p = (ServerPlayer) player;
        if (a.op().equals("download")) {
            if (a.text().matches(Net.FILE_ID))
                DOWNLOADS.computeIfAbsent(p.getUUID(), k -> new ArrayDeque<>()).add(new Download(a.text()));
            return;
        }
        if (!p.level().isLoaded(a.pos()) || !(p.level().getBlockEntity(a.pos()) instanceof PanelEntity panel)) return;
        long n = a.number();
        int i = (int) n;
        // Any nearby viewer may report the length of the current track
        if (a.op().equals("duration")) {
            if (p.blockPosition().distSqr(a.pos()) <= 128 * 128 && panel.data.getLong("duration") == 0
                    && a.text().equals(String.valueOf(panel.num("serial")))) {
                panel.data.putLong("duration", n);
                panel.sync();
            }
            return;
        }
        if (!canEdit(p, panel)) {
            p.displayClientMessage(Component.literal("Only the owner or an operator can change this panel"), true);
            return;
        }
        switch (a.op()) {
            case "add" -> add(panel, a.text());
            case "remove", "removeImage" -> {
                String key = a.op().equals("remove") ? "playlist" : "images";
                List<String> l = panel.list(key);
                if (i < 0 || i >= l.size()) return;
                String removed = l.remove(i);
                panel.setList(key, l);
                if (key.equals("images")) {
                    if (removed.equals(panel.data.getString("image"))) panel.data.putString("image", "");
                } else if (i < panel.num("index")) panel.data.putInt("index", panel.num("index") - 1);
                else if (i == panel.num("index")) {
                    panel.data.putBoolean("active", false);
                    panel.restart(0);
                }
            }
            case "play" -> { if (i >= 0 && i < panel.list("playlist").size()) panel.play(i); }
            case "show" -> {
                List<String> l = panel.list("images");
                if (i < 0 || i >= l.size()) return;
                // Keep the video where it is while an image covers it
                panel.setPosition(panel.position());
                panel.data.putBoolean("paused", true);
                panel.data.putString("image", l.get(i));
                panel.restart(panel.position());
            }
            case "hideImage" -> { panel.data.putString("image", ""); panel.restart(panel.position()); }
            case "next" -> panel.advance(1);
            case "prev" -> panel.advance(-1);
            case "pause" -> {
                if (!panel.flag("active")) { panel.advance(0); break; }
                panel.setPosition(panel.position());
                panel.data.putBoolean("paused", !panel.flag("paused"));
                panel.data.putString("image", "");
                panel.restart(panel.position());
            }
            case "seekto" -> {
                long end = panel.data.getLong("duration");
                if (end <= 0) return;
                panel.restart(Math.max(0, Math.min(n, end - 1000)));
            }
            case "toggle" -> {
                if (List.of("repeat", "shuffle", "public").contains(a.text()))
                    panel.data.putBoolean(a.text(), !panel.flag(a.text()));
            }
            case "set" -> set(panel, a.text(), i);
            default -> { return; }
        }
        panel.sync();
    }

    private static void set(PanelEntity panel, String key, int v) {
        int[] r = switch (key) {
            case "width" -> new int[]{1, 32};
            case "height" -> new int[]{1, 18};
            case "halign", "valign", "glow" -> new int[]{0, 2};
            case "fit" -> new int[]{0, 4};
            case "sides" -> new int[]{0, 1};
            case "bright" -> new int[]{10, 100};
            case "range" -> new int[]{16, 128};
            case "speed" -> new int[]{50, 200};
            case "volume" -> new int[]{0, 100};
            case "min" -> new int[]{0, 64};
            case "max" -> new int[]{1, 96};
            case "slideshow" -> new int[]{0, 60};
            default -> null;
        };
        if (r == null) return;
        long position = panel.position();
        panel.data.putInt(key, Math.max(r[0], Math.min(r[1], v)));
        if (List.of("width", "height", "fit", "speed").contains(key)) panel.restart(position);
        if (key.equals("glow") && panel.getLevel() != null)
            panel.getLevel().setBlock(panel.getBlockPos(),
                panel.getBlockState().setValue(PanelBlock.GLOW, panel.num("glow")), 3);
    }

    private static void add(PanelEntity panel, String entry) {
        String url = entry.split("\n")[0];
        boolean web = url.startsWith("http://") || url.startsWith("https://");
        boolean file = url.startsWith("file:") && url.substring(5).matches(Net.FILE_ID);
        if (!(web || file) || entry.length() > 1500) return;
        String path = url.split("[?#]")[0];
        String key = Net.isImage(path) ? "images" : "playlist";
        List<String> l = panel.list(key);
        if (l.size() >= 100) return;
        l.add(entry);
        panel.setList(key, l);
        if (key.equals("playlist") && !panel.flag("active") && panel.data.getString("image").isEmpty())
            panel.play(l.size() - 1);
    }

    static void upload(Net.Upload u, Player player) {
        ServerPlayer p = (ServerPlayer) player;
        if (!(p.level().getBlockEntity(u.pos()) instanceof PanelEntity panel) || !canEdit(p, panel)) return;
        if (!u.id().matches(Net.FILE_ID) || u.total() <= 0 || u.total() > MAX_FILE) return;
        try {
            Path done = folder(p.server).resolve(u.id()), part = folder(p.server).resolve(u.id() + ".part");
            if (Files.exists(done)) return;
            if (u.offset() == 0) {
                long used = 0;
                try (var files = Files.list(folder(p.server))) { used = files.mapToLong(f -> f.toFile().length()).sum(); }
                if (used + u.total() > MAX_TOTAL) {
                    p.displayClientMessage(Component.literal("The server's upload space is full"), false);
                    return;
                }
                Files.deleteIfExists(part);
            }
            long size = Files.exists(part) ? Files.size(part) : 0;
            if (size != u.offset() || size + u.data().length > u.total()) return;
            Files.write(part, u.data(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (size + u.data().length == u.total()) {
                Files.move(part, done);
                String name = u.name().replace('\n', ' ');
                add(panel, "file:" + u.id() + "\n" + name.substring(0, Math.min(80, name.length())));
                panel.sync();
                p.displayClientMessage(Component.literal("Upload finished"), false);
            }
        } catch (IOException e) {
            p.displayClientMessage(Component.literal("Upload failed: " + e.getMessage()), false);
        }
    }

    static void sendDownloads(MinecraftServer server) {
        DOWNLOADS.entrySet().removeIf(entry -> {
            ServerPlayer p = server.getPlayerList().getPlayer(entry.getKey());
            Download d = entry.getValue().peek();
            if (p == null || d == null) return true;
            try (RandomAccessFile f = new RandomAccessFile(folder(server).resolve(d.id).toFile(), "r")) {
                int total = (int) f.length();
                byte[] data = new byte[Math.min(131072, total - d.offset)];
                f.seek(d.offset);
                f.readFully(data);
                PacketDistributor.sendToPlayer(p, new Net.Chunk(d.id, total, d.offset, data));
                d.offset += data.length;
                if (d.offset >= total) entry.getValue().poll();
            } catch (IOException e) {
                entry.getValue().poll();
            }
            return false;
        });
    }
}
