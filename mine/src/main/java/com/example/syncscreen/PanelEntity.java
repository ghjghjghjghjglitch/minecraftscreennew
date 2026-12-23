package com.example.syncscreen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;

/** All panel state lives in one tag, which is both saved and synced. */
public class PanelEntity extends BlockEntity {
    CompoundTag data = new CompoundTag();
    private long baseTime = System.currentTimeMillis();
    int revision;
    private int ticks, imageTicks;

    public PanelEntity(BlockPos pos, BlockState state) {
        super(SyncScreen.PANEL_ENTITY.get(), pos, state);
        int[] defaults = {5, 3, 1, 1, 100, 64, 100, 80, 4, 32, 3, 0, 0};
        String[] keys = {"width", "height", "halign", "valign", "bright", "range", "speed", "volume", "min", "max", "fit", "sides", "glow"};
        for (int i = 0; i < keys.length; i++) data.putInt(keys[i], defaults[i]);
    }

    int num(String key) { return data.getInt(key); }
    boolean flag(String key) { return data.getBoolean(key); }

    List<String> list(String key) {
        List<String> out = new ArrayList<>();
        for (Tag t : data.getList(key, Tag.TAG_STRING)) out.add(t.getAsString());
        return out;
    }
    void setList(String key, List<String> values) {
        ListTag l = new ListTag();
        values.forEach(v -> l.add(StringTag.valueOf(v)));
        data.put(key, l);
    }

    /** What the panel shows now: the chosen image, else the current playlist entry, else "". */
    String current() {
        if (!data.getString("image").isEmpty()) return data.getString("image");
        List<String> l = list("playlist");
        int i = num("index");
        return flag("active") && i >= 0 && i < l.size() ? l.get(i) : "";
    }

    long position() {
        long base = data.getLong("position");
        return flag("paused") ? base : base + (System.currentTimeMillis() - baseTime) * num("speed") / 100;
    }
    void setPosition(long p) {
        data.putLong("position", Math.max(0, p));
        baseTime = System.currentTimeMillis();
    }
    /** A new serial tells every client to restart its decoder. */
    void restart(long position) {
        setPosition(position);
        data.putInt("serial", num("serial") + 1);
    }
    void play(int index) {
        data.putInt("index", index);
        data.putBoolean("active", true);
        data.putBoolean("paused", false);
        data.putString("image", "");
        data.putLong("duration", 0);
        restart(0);
    }
    void advance(int step) {
        int size = list("playlist").size();
        if (size == 0) { data.putBoolean("active", false); return; }
        int next = num("index") + step;
        if (flag("shuffle") && size > 1)
            next = (num("index") + 1 + new Random().nextInt(size - 1)) % size;
        play(Math.floorMod(next, size));
    }

    void serverTick() {
        ticks++;
        long duration = data.getLong("duration");
        if (flag("active") && !flag("paused") && data.getString("image").isEmpty()
                && duration > 0 && position() >= duration) {
            if (flag("repeat")) play(num("index")); else advance(1);
            sync();
            return;
        }
        int slide = num("slideshow");
        List<String> images = list("images");
        if (slide > 0 && !data.getString("image").isEmpty() && !images.isEmpty() && ++imageTicks >= slide * 20) {
            imageTicks = 0;
            data.putString("image", images.get((images.indexOf(data.getString("image")) + 1) % images.size()));
            restart(0);
            sync();
        } else if (ticks % 100 == 0 && !current().isEmpty()) sync();
    }

    void sync() {
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    private CompoundTag snapshot() {
        CompoundTag t = data.copy();
        t.putLong("position", position());
        return t;
    }
    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider p) {
        super.saveAdditional(tag, p);
        tag.put("panel", snapshot());
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider p) {
        super.loadAdditional(tag, p);
        if (!tag.contains("panel")) return;
        data = tag.getCompound("panel").copy();
        baseTime = System.currentTimeMillis();
        revision++;
    }
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider p) { return saveWithoutMetadata(p); }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }

    @Override public void onLoad() {
        super.onLoad();
        if (level != null && level.isClientSide) ClientMedia.PANELS.add(this);
    }
}
