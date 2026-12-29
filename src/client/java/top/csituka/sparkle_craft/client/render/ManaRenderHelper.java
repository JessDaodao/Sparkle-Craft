package top.csituka.sparkle_craft.client.render;

import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import top.csituka.sparkle_craft.sparkle_craft;

record ManaRenderHelper(VertexConsumer vertices, MatrixStack.Entry entry, int overlay,
                        @Nullable BlockPos pipePos, float phase) {

    private static final Direction[] SIDES = Direction.values();
    private static final Identifier MANA_TEXTURE = new Identifier(sparkle_craft.MOD_ID,
            "textures/block/mana.png");
    private static final Identifier PIPE_TEXTURE = new Identifier(sparkle_craft.MOD_ID,
            "textures/block/mana_pipe_flow.png");
    private static final int FLOW_PERIOD = 32;
    private static final float STILL_V = 8.0f / 16.0f;
    private static final float CAP_U = 17.0f / 32.0f;
    private static final float LIT_CAP_U = 25.0f / 32.0f;
    private static final float PIPE_MIN = 5.0f / 16.0f;
    private static final float PIPE_MAX = 11.0f / 16.0f;

    static ManaRenderHelper tank(VertexConsumerProvider consumers, MatrixStack.Entry entry, int overlay) {
        return new ManaRenderHelper(consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(MANA_TEXTURE)),
                entry, overlay, null, 0.0f);
    }

    static ManaRenderHelper pipe(VertexConsumerProvider consumers, MatrixStack.Entry entry, int overlay,
                                 BlockPos pos, long time, float tickDelta) {
        float phase = (time % FLOW_PERIOD + tickDelta) / FLOW_PERIOD;
        return new ManaRenderHelper(consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(PIPE_TEXTURE)),
                entry, overlay, pos, phase);
    }

    void renderCoreFace(Direction face, @Nullable Direction.Axis axis, @Nullable Direction flow) {
        renderFace(face, PIPE_MIN, PIPE_MIN, PIPE_MIN, PIPE_MAX, PIPE_MAX, PIPE_MAX, axis, flow);
    }

    void renderArm(Direction direction, boolean renderEnd, @Nullable Direction flow) {
        float minX = PIPE_MIN;
        float minY = PIPE_MIN;
        float minZ = PIPE_MIN;
        float maxX = PIPE_MAX;
        float maxY = PIPE_MAX;
        float maxZ = PIPE_MAX;

        switch (direction) {
            case NORTH -> {
                minZ = 0.0f;
                maxZ = PIPE_MIN;
            }
            case EAST -> {
                minX = PIPE_MAX;
                maxX = 1.0f;
            }
            case SOUTH -> {
                minZ = PIPE_MAX;
                maxZ = 1.0f;
            }
            case WEST -> {
                minX = 0.0f;
                maxX = PIPE_MIN;
            }
            case UP -> {
                minY = PIPE_MAX;
                maxY = 1.0f;
            }
            case DOWN -> {
                minY = 0.0f;
                maxY = PIPE_MIN;
            }
        }

        for (Direction face : SIDES) {
            if (face.getAxis() != direction.getAxis()) {
                renderFace(face, minX, minY, minZ, maxX, maxY, maxZ, direction.getAxis(), flow);
            }
        }
        if (renderEnd) {
            renderFace(direction, minX, minY, minZ, maxX, maxY, maxZ, null, flow);
        }
    }

    void renderTank(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        for (Direction face : SIDES) {
            renderFace(face, minX, minY, minZ, maxX, maxY, maxZ, null, null);
        }
    }

    private void renderFace(Direction face, float minX, float minY, float minZ,
                            float maxX, float maxY, float maxZ,
                            @Nullable Direction.Axis axis, @Nullable Direction flow) {
        switch (face) {
            case DOWN -> {
                vertex(face, minX, minY, minZ, axis, flow);
                vertex(face, maxX, minY, minZ, axis, flow);
                vertex(face, maxX, minY, maxZ, axis, flow);
                vertex(face, minX, minY, maxZ, axis, flow);
            }
            case UP -> {
                vertex(face, minX, maxY, minZ, axis, flow);
                vertex(face, minX, maxY, maxZ, axis, flow);
                vertex(face, maxX, maxY, maxZ, axis, flow);
                vertex(face, maxX, maxY, minZ, axis, flow);
            }
            case NORTH -> {
                vertex(face, minX, minY, minZ, axis, flow);
                vertex(face, minX, maxY, minZ, axis, flow);
                vertex(face, maxX, maxY, minZ, axis, flow);
                vertex(face, maxX, minY, minZ, axis, flow);
            }
            case SOUTH -> {
                vertex(face, minX, minY, maxZ, axis, flow);
                vertex(face, maxX, minY, maxZ, axis, flow);
                vertex(face, maxX, maxY, maxZ, axis, flow);
                vertex(face, minX, maxY, maxZ, axis, flow);
            }
            case WEST -> {
                vertex(face, minX, minY, minZ, axis, flow);
                vertex(face, minX, minY, maxZ, axis, flow);
                vertex(face, minX, maxY, maxZ, axis, flow);
                vertex(face, minX, maxY, minZ, axis, flow);
            }
            case EAST -> {
                vertex(face, maxX, minY, minZ, axis, flow);
                vertex(face, maxX, maxY, minZ, axis, flow);
                vertex(face, maxX, maxY, maxZ, axis, flow);
                vertex(face, maxX, minY, maxZ, axis, flow);
            }
        }
    }

    private void vertex(Direction face, float x, float y, float z,
                        @Nullable Direction.Axis axis, @Nullable Direction flow) {
        float u = getU(face, x, z);
        float v = getV(face, y, z);
        if (pipePos != null && axis != null && axis != face.getAxis()) {
            float along = (float) axis.choose(x, y, z);
            float across = switch (axis) {
                case X -> v;
                case Y -> u;
                case Z -> face.getAxis().isVertical() ? x : v;
            };
            if (flow == null) {
                u = along * 0.5f;
                v = STILL_V + across - PIPE_MIN;
            } else {
                int block = pipePos.getComponentAlongAxis(axis);
                u = ((block & 1) + along * flow.getDirection().offset()) * 0.5f - phase;
                v = across - PIPE_MIN;
            }
        } else if (pipePos != null) {
            u = (flow == null ? CAP_U : LIT_CAP_U) + (u - PIPE_MIN) * 0.5f;
            v = STILL_V + v - PIPE_MIN;
        }
        Matrix4f positionMatrix = entry.getPositionMatrix();
        Matrix3f normalMatrix = entry.getNormalMatrix();
        vertices.vertex(positionMatrix, x, y, z)
                .color(255, 255, 255, 255)
                .texture(u, v)
                .overlay(overlay)
                .light(LightmapTextureManager.MAX_LIGHT_COORDINATE)
                .normal(normalMatrix, 0.0f, 1.0f, 0.0f)
                .next();
    }

    private static float getU(Direction face, float x, float z) {
        return switch (face) {
            case DOWN, UP, SOUTH -> x;
            case NORTH -> 1.0f - x;
            case WEST -> z;
            case EAST -> 1.0f - z;
        };
    }

    private static float getV(Direction face, float y, float z) {
        return switch (face) {
            case DOWN -> 1.0f - z;
            case UP -> z;
            case NORTH, SOUTH, WEST, EAST -> 1.0f - y;
        };
    }
}
