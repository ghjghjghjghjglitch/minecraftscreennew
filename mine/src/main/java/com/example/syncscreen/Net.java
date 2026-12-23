package com.example.syncscreen;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

final class Net {
    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> kind(String name) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("syncscreen", name));
    }

    record Action(BlockPos pos, String op, String text, long number) implements CustomPacketPayload {
        static final Type<Action> TYPE = kind("action");
        static final StreamCodec<FriendlyByteBuf, Action> CODEC = StreamCodec.of(
            (b, p) -> { b.writeBlockPos(p.pos); b.writeUtf(p.op); b.writeUtf(p.text); b.writeLong(p.number); },
            b -> new Action(b.readBlockPos(), b.readUtf(), b.readUtf(), b.readLong()));
        public Type<Action> type() { return TYPE; }
    }

    record Upload(BlockPos pos, String id, String name, int total, int offset, byte[] data) implements CustomPacketPayload {
        static final Type<Upload> TYPE = kind("upload");
        static final StreamCodec<FriendlyByteBuf, Upload> CODEC = StreamCodec.of(
            (b, p) -> { b.writeBlockPos(p.pos); b.writeUtf(p.id); b.writeUtf(p.name);
                        b.writeInt(p.total); b.writeInt(p.offset); b.writeByteArray(p.data); },
            b -> new Upload(b.readBlockPos(), b.readUtf(), b.readUtf(), b.readInt(), b.readInt(), b.readByteArray(30000)));
        public Type<Upload> type() { return TYPE; }
    }

    record Chunk(String id, int total, int offset, byte[] data) implements CustomPacketPayload {
        static final Type<Chunk> TYPE = kind("chunk");
        static final StreamCodec<FriendlyByteBuf, Chunk> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUtf(p.id); b.writeInt(p.total); b.writeInt(p.offset); b.writeByteArray(p.data); },
            b -> new Chunk(b.readUtf(), b.readInt(), b.readInt(), b.readByteArray(131072)));
        public Type<Chunk> type() { return TYPE; }
    }

    static final String FILE_ID = "[0-9a-f]{32}\\.(mp4|webm|mkv|mov|gif|png|jpg|jpeg|webp|bmp|mp3|ogg|wav|flac|m4a)";
    static boolean isImage(String s) { return s.toLowerCase().matches("(?s).*\\.(png|jpg|jpeg|webp|bmp|gif)"); }
    static boolean isAudio(String s) { return s.toLowerCase().matches("(?s).*\\.(mp3|ogg|wav|flac|m4a)"); }
}
