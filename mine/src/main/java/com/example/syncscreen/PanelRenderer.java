package com.example.syncscreen;

import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

class PanelRenderer implements BlockEntityRenderer<PanelEntity> {
    @Override
    public void render(PanelEntity panel, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var session = ClientMedia.SESSIONS.get(panel);
        if (session == null) return;
        session.upload();
        if (session.id == null) return;

        Direction facing = panel.getBlockState().getValue(PanelBlock.FACING);
        Direction upDir = facing.getAxis().isHorizontal() ? Direction.UP : panel.getBlockState().getValue(PanelBlock.TOP);
        Vec3 n = Vec3.atLowerCornerOf(facing.getNormal());
        Vec3 up = Vec3.atLowerCornerOf(upDir.getNormal());
        Vec3 right = up.cross(n);
        float w = session.playback.screenW, h = session.playback.screenH;
        float left = switch (panel.num("halign")) { case 0 -> 0.5f - w; case 2 -> -0.5f; default -> -w / 2f; };
        float bottom = switch (panel.num("valign")) { case 0 -> 0.5f; case 2 -> -0.5f - h; default -> -h / 2f; };
        int c = panel.num("bright") * 255 / 100;
        boolean both = panel.num("sides") == 1;

        // Corners in the order top left, bottom left, bottom right, top right
        Vec3 origin = new Vec3(0.5, 0.5, 0.5).add(right.scale(left)).add(up.scale(bottom));
        Vec3 bl = origin.add(n.scale(-0.43));
        Vec3[] front = {bl.add(up.scale(h)), bl, bl.add(right.scale(w)), bl.add(right.scale(w)).add(up.scale(h))};
        Vec3 br = origin.add(n.scale(-0.505));
        Vec3[] back = {br.add(right.scale(w)).add(up.scale(h)), br.add(right.scale(w)), br, br.add(up.scale(h))};
        float[][] uv = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};

        VertexConsumer v = buffers.getBuffer(RenderType.text(session.id));
        for (int i = 0; i < 4; i++) vertex(v, pose, front[i], uv[i], c);
        if (both) for (int i = 0; i < 4; i++) vertex(v, pose, back[i], uv[i], c);

        // An added emissive layer that shader packs can pick up
        int glow = panel.num("glow") * 30 * panel.num("bright") / 100;
        if (glow == 0) return;
        VertexConsumer e = buffers.getBuffer(RenderType.eyes(session.id));
        for (int i = 0; i < 4; i++) emissive(e, pose, front[i].add(n.scale(0.002)), uv[i], glow, n);
        if (both) for (int i = 0; i < 4; i++) emissive(e, pose, back[i].add(n.scale(-0.002)), uv[i], glow, n.scale(-1));
    }

    private void vertex(VertexConsumer v, PoseStack pose, Vec3 p, float[] uv, int c) {
        v.addVertex(pose.last().pose(), (float) p.x, (float) p.y, (float) p.z)
            .setColor(c, c, c, 255).setUv(uv[0], uv[1]).setLight(LightTexture.FULL_BRIGHT);
    }

    private void emissive(VertexConsumer v, PoseStack pose, Vec3 p, float[] uv, int c, Vec3 n) {
        v.addVertex(pose.last().pose(), (float) p.x, (float) p.y, (float) p.z)
            .setColor(c, c, c, 255).setUv(uv[0], uv[1]).setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(LightTexture.FULL_BRIGHT).setNormal(pose.last(), (float) n.x, (float) n.y, (float) n.z);
    }

    @Override public boolean shouldRenderOffScreen(PanelEntity panel) { return true; }
    @Override public boolean shouldRender(PanelEntity panel, Vec3 camera) {
        return Vec3.atCenterOf(panel.getBlockPos()).closerThan(camera, panel.num("range"));
    }
    @Override public AABB getRenderBoundingBox(PanelEntity panel) {
        return new AABB(panel.getBlockPos()).inflate(34);
    }
}
