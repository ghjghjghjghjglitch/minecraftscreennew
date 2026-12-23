package com.example.syncscreen;

import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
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
        Direction right = facing.getCounterClockWise();
        int w = panel.num("width"), h = panel.num("height");
        float left = switch (panel.num("halign")) { case 0 -> 0.5f - w; case 2 -> -0.5f; default -> -w / 2f; };
        float bottom = switch (panel.num("valign")) { case 1 -> 0.5f - h / 2f; case 2 -> -h; default -> 1f; };
        float cx = 0.5f + facing.getStepX() * 0.51f, cz = 0.5f + facing.getStepZ() * 0.51f;
        float x1 = cx + right.getStepX() * left, z1 = cz + right.getStepZ() * left;
        float x2 = x1 + right.getStepX() * w, z2 = z1 + right.getStepZ() * w;
        int c = panel.num("bright") * 255 / 100;

        VertexConsumer v = buffers.getBuffer(RenderType.text(session.id));
        vertex(v, pose, x1, bottom + h, z1, 0, 0, c);
        vertex(v, pose, x1, bottom, z1, 0, 1, c);
        vertex(v, pose, x2, bottom, z2, 1, 1, c);
        vertex(v, pose, x2, bottom + h, z2, 1, 0, c);
    }

    private void vertex(VertexConsumer v, PoseStack pose, float x, float y, float z, float u, float t, int c) {
        v.addVertex(pose.last().pose(), x, y, z).setColor(c, c, c, 255).setUv(u, t).setLight(LightTexture.FULL_BRIGHT);
    }

    @Override public boolean shouldRenderOffScreen(PanelEntity panel) { return true; }
    @Override public boolean shouldRender(PanelEntity panel, Vec3 camera) {
        return Vec3.atCenterOf(panel.getBlockPos()).closerThan(camera, panel.num("range"));
    }
    @Override public AABB getRenderBoundingBox(PanelEntity panel) {
        return new AABB(panel.getBlockPos()).inflate(34);
    }
}
