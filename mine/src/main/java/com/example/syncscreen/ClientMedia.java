package com.example.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.PacketDistributor;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

final class ClientMedia {
    static final Set<PanelEntity> PANELS = new HashSet<>();
    static final Map<PanelEntity, Session> SESSIONS = new HashMap<>();
    static float userVolume = 1f;
    private static final Set<String> requested = new HashSet<>();
    private static final Deque<Upload> uploads = new ArrayDeque<>();
    private static final Map<String, Session> thumbnails = new HashMap<>();
    private static int nextTexture;

    /** A decoder plus the texture it draws into. */
    static class Session {
        String key;
        Playback playback;
        DynamicTexture texture;
        ResourceLocation id;

        void upload() {
            byte[] frame = playback.frame.getAndSet(null);
            if (frame == null) return;
            int w = playback.width, h = playback.height;
            if (texture == null) {
                texture = new DynamicTexture(w, h, false);
                id = ResourceLocation.fromNamespaceAndPath("syncscreen", "dyn/" + nextTexture++);
                Minecraft.getInstance().getTextureManager().register(id, texture);
            }
            NativeImage image = texture.getPixels();
            ByteBuffer pixels = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) image.setPixelRGBA(x, y, pixels.getInt());
            texture.upload();
        }
        void close() {
            playback.close();
            if (id != null) Minecraft.getInstance().getTextureManager().release(id);
        }
    }

    private static class Upload {
        BlockPos pos; String id, name; byte[] data; int offset;
    }

    static void send(BlockPos pos, String op, String text, long number) {
        PacketDistributor.sendToServer(new Net.Action(pos, op, text, number));
    }

    static void message(String text) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.literal("SyncScreen: " + text), false);
    }

    private static Path cache() {
        return FMLPaths.GAMEDIR.get().resolve("syncscreen_cache");
    }

    /** Local path of an uploaded file, or null while it downloads. */
    static Path file(String id) {
        if (!id.matches(Net.FILE_ID)) return null;
        Path path = cache().resolve(id);
        if (Files.exists(path)) return path;
        if (requested.add(id)) send(BlockPos.ZERO, "download", id, 0);
        return null;
    }

    static void receive(Net.Chunk c) {
        if (!requested.contains(c.id())) return;
        try {
            Files.createDirectories(cache());
            Path part = cache().resolve(c.id() + ".part");
            if (c.offset() == 0) Files.deleteIfExists(part);
            Files.write(part, c.data(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (c.offset() + c.data().length >= c.total())
                Files.move(part, cache().resolve(c.id()), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { message("Download failed: " + e.getMessage()); }
    }

    static void uploadFile(BlockPos pos, Path path) {
        try {
            String name = path.getFileName().toString();
            String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase();
            String id = UUID.randomUUID().toString().replace("-", "") + "." + ext;
            if (!id.matches(Net.FILE_ID)) { message("Unsupported file type: " + name); return; }
            if (Files.size(path) > 50 * 1024 * 1024) { message("File is over 50 MB: " + name); return; }
            Upload u = new Upload();
            u.pos = pos; u.id = id; u.name = name; u.data = Files.readAllBytes(path);
            uploads.add(u);
            message("Uploading " + name + " (" + u.data.length / 1024 + " KB)");
        } catch (IOException e) { message("Could not read file"); }
    }

    static Session thumbnail(String url) {
        Session s = thumbnails.computeIfAbsent(url, k -> {
            Session t = new Session();
            t.playback = new Playback(url, 96, 54);
            return t;
        });
        s.upload();
        return s;
    }

    static void tick() {
        for (int i = 0; i < 2 && !uploads.isEmpty(); i++) {
            Upload u = uploads.peek();
            int length = Math.min(30000, u.data.length - u.offset);
            PacketDistributor.sendToServer(new Net.Upload(u.pos, u.id, u.name, u.data.length, u.offset,
                Arrays.copyOfRange(u.data, u.offset, u.offset + length)));
            u.offset += length;
            if (u.offset >= u.data.length) uploads.poll();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PANELS.removeIf(panel -> {
            boolean gone = panel.isRemoved() || panel.getLevel() != mc.level;
            String url = gone ? "" : panel.current();
            double distance = gone ? 0 : Math.sqrt(mc.player.blockPosition().distSqr(panel.getBlockPos()));
            Session s = SESSIONS.get(panel);
            String key = url + "|" + panel.num("serial");
            boolean wanted = !url.isEmpty() && distance <= Math.max(panel.num("range"), panel.num("max"));
            if (s != null && (!wanted || !s.key.equals(key))) {
                SESSIONS.remove(panel).close();
                s = null;
            }
            if (!wanted) return gone;
            if (s == null) {
                if (url.startsWith("file:") && file(url.split("\n")[0].substring(5)) == null) return false;
                s = new Session();
                s.key = key;
                s.playback = new Playback(panel);
                SESSIONS.put(panel, s);
            }
            int min = panel.num("min"), max = Math.max(min + 1, panel.num("max"));
            double fade = Math.max(0, Math.min(1, (max - distance) / (max - min)));
            s.playback.volume = (float) (fade * panel.num("volume") / 100 * userVolume
                * mc.options.getSoundSourceVolume(SoundSource.MASTER)
                * mc.options.getSoundSourceVolume(SoundSource.RECORDS));
            long duration = s.playback.duration;
            if (duration > 0 && panel.data.getLong("duration") == 0 && mc.player.tickCount % 20 == 0)
                send(panel.getBlockPos(), "duration", String.valueOf(panel.num("serial")), duration);
            String error = s.playback.takeError();
            if (error != null) message(error);
            return false;
        });
    }

    static void clear() {
        SESSIONS.values().forEach(Session::close);
        thumbnails.values().forEach(Session::close);
        SESSIONS.clear();
        thumbnails.clear();
        PANELS.clear();
        uploads.clear();
        requested.clear();
    }
}
