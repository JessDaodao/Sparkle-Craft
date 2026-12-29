package top.csituka.sparkle_craft.client.portal;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.particle.ParticleTextureSheet;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.OverlayVertexConsumer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexConsumers;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.model.ModelLoader;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.LightType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import top.csituka.sparkle_craft.client.mixin.PortalEntityLightInvoker;
import top.csituka.sparkle_craft.client.render.PendantPortalRenderer;
import top.csituka.sparkle_craft.portal.PortalTransform;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

final class PortalObjects {
    private static final Buffers BUFFERS = new Buffers();
    private static final BufferBuilder DUST = new BufferBuilder(65536);
    private final Set<Object> unsupported = new HashSet<>();

    void draw(WorldRenderContext context, PortalWindows.View view, PortalCamera camera, Framebuffer target,
              Vector3f fog, PortalHandoff passage) {
        MinecraftClient client = MinecraftClient.getInstance();
        var entities = client.getEntityRenderDispatcher();
        var blocks = client.getBlockEntityRenderDispatcher();
        float delta = context.tickDelta();
        PortalRegion region = view.region;
        Camera remote = new RemoteCamera(region, camera, context.camera(), delta);
        Camera oldCamera = entities.camera;
        var oldRotation = entities.getRotation();
        Entity oldTarget = entities.targetedEntity;
        Camera oldBlockCamera = blocks.camera;
        var oldHit = blocks.crosshairTarget;
        var projection = RenderSystem.getProjectionMatrix();
        var sorter = RenderSystem.getVertexSorting();
        var rotation = new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
        float start = RenderSystem.getShaderFogStart();
        float end = RenderSystem.getShaderFogEnd();
        float[] color = RenderSystem.getShaderFogColor().clone();
        MatrixStack model = RenderSystem.getModelViewStack();
        model.push();
        try {
            model.loadIdentity();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(camera.projection, VertexSorter.BY_DISTANCE);
            RenderSystem.setInverseViewRotationMatrix(new Matrix3f(camera.rotation).transpose());
            RenderSystem.setShaderFogStart(camera.eye.length() + PortalTerrain.RANGE * 0.68f);
            RenderSystem.setShaderFogEnd(camera.eye.length() + PortalTerrain.RANGE);
            Vector3f caveFog = view.sky.caveFog();
            int centerLight = WorldRenderer.getLightmapCoordinates(region, BlockPos.ofFloored(region.center));
            setFog(fog, caveFog, centerLight);
            light(region.world, new Matrix4f(camera.rotation));
            entities.configure(region.world, remote, null);
            blocks.configure(region.world, remote, null);
            if (passage != null) {
                MatrixStack frame = pose(camera, Vec3d.ZERO);
                frame.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-region.yaw));
                PendantPortalRenderer.drawOpenFrame(frame, BUFFERS);
                BUFFERS.draw(target);
            }
            Map<BlockPos, Integer> stages = new LinkedHashMap<>();
            view.breaking.values().forEach(info -> stages.merge(info.getPos(), info.getStage(), Math::max));
            for (PortalRegion.Column column : region.columns) {
                if (column == null) {
                    continue;
                }
                for (BlockEntity block : column.entities().values()) {
                    Vec3d pos = Vec3d.of(block.getPos()).subtract(region.center);
                    if (visible(camera, pos, 2) && !unsupported.contains(block.getType())) {
                        var renderer = blocks.get(block);
                        if (renderer != null) {
                            try {
                                MatrixStack matrices = pose(camera, pos);
                                Integer stage = stages.get(block.getPos());
                                VertexConsumerProvider provider = BUFFERS;
                                if (stage != null) {
                                    var overlay = overlay(matrices, stage);
                                    provider = layer -> layer.hasCrumbling()
                                            ? VertexConsumers.union(overlay, BUFFERS.getBuffer(layer)) : BUFFERS.getBuffer(layer);
                                }
                                int light = WorldRenderer.getLightmapCoordinates(region, block.getPos());
                                setFog(fog, caveFog, light);
                                renderer.render(block, delta, matrices, provider, light, OverlayTexture.DEFAULT_UV);
                                BUFFERS.draw(target);
                            } catch (RuntimeException e) {
                                skip(block.getType(), e);
                            }
                        }
                    }
                }
            }
            BiConsumer<Entity, Entity> drawActor = (entity, preview) -> {
                boolean local = entity == client.player && passage != null;
                Vec3d pos = local ? PortalTransform.rotate(entity.getLerpedPos(delta).subtract(passage.center), passage.turn)
                        : entity.getLerpedPos(delta).subtract(region.center);
                if (!visible(camera, pos, 1 + Math.max(entity.getHeight(), entity.getWidth())) || unsupported.contains(entity.getType())) {
                    return;
                }
                try {
                    var renderer = entities.getRenderer(entity);
                    if (renderer == null) {
                        return;
                    }
                    float yaw = MathHelper.lerpAngleDegrees(delta, entity.prevYaw, entity.getYaw());
                    var matrices = pose(camera, pos);
                    if (local) {
                        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-passage.turn));
                    }
                    int light = local ? playerLight(region, passage, entity, delta) : entityLight(renderer, entity, preview, delta);
                    setFog(fog, caveFog, light);
                    entities.render(entity, 0, 0, 0, yaw, delta, matrices, BUFFERS, light);
                    BUFFERS.draw(target);
                } catch (RuntimeException e) {
                    skip(entity.getType(), e);
                }
            };
            view.entities.render(drawActor);
            if (passage != null && context.camera().isThirdPerson()) {
                drawActor.accept(client.player, client.player);
            }
            setFog(fog, caveFog, centerLight);
            drawBreaking(client, region, stages, camera, target);
            if (view.entities.world != null && !view.entities.world.dust.isEmpty()) {
                model.multiplyPositionMatrix(new Matrix4f(camera.view).translate(camera.eye));
                RenderSystem.applyModelViewMatrix();
                RenderSystem.setShader(GameRenderer::getParticleProgram);
                ParticleTextureSheet.TERRAIN_SHEET.begin(DUST, client.getTextureManager());
                view.entities.world.dust.forEach(particle -> particle.buildGeometry(DUST, remote, delta));
                BufferRenderer.drawWithGlobalProgram(DUST.end());
                RenderSystem.disableBlend();
            }
        } finally {
            if (DUST.isBuilding()) {
                DUST.end().release();
            }
            BUFFERS.reset();
            blocks.configure(client.world, oldBlockCamera, oldHit);
            entities.configure(client.world, oldCamera, oldTarget);
            entities.setRotation(oldRotation);
            light(client.world, context.matrixStack().peek().getPositionMatrix());
            RenderSystem.setShaderFogStart(start);
            RenderSystem.setShaderFogEnd(end);
            RenderSystem.setShaderFogColor(color[0], color[1], color[2], color[3]);
            RenderSystem.setProjectionMatrix(projection, sorter);
            RenderSystem.setInverseViewRotationMatrix(rotation);
            model.pop();
            RenderSystem.applyModelViewMatrix();
            target.beginWrite(true);
        }
    }

    private static void setFog(Vector3f horizon, Vector3f cave, int light) {
        float sky = LightmapTextureManager.getSkyLightCoordinates(light) / 15f;
        float exposure = sky * sky * (3 - 2 * sky);
        RenderSystem.setShaderFogColor(MathHelper.lerp(exposure, cave.x, horizon.x),
                MathHelper.lerp(exposure, cave.y, horizon.y), MathHelper.lerp(exposure, cave.z, horizon.z));
    }

    private static int entityLight(EntityRenderer<Entity> renderer, Entity entity, Entity preview, float delta) {
        if (entity == preview) {
            return renderer.getLight(preview, delta);
        }
        BlockPos pos = BlockPos.ofFloored(entity.getClientCameraPosVec(delta));
        var light = (PortalEntityLightInvoker) renderer;
        return LightmapTextureManager.pack(light.sparkleCraft$getBlockLight(preview, pos), light.sparkleCraft$getSkyLight(preview, pos));
    }

    private static int playerLight(PortalRegion region, PortalHandoff passage, Entity player, float delta) {
        Vec3d eye = PortalTransform.map(player.getClientCameraPosVec(delta), passage.center, region.center, passage.turn);
        BlockPos pos = BlockPos.ofFloored(eye);
        int block = player.isOnFire() ? 15 : region.getLightLevel(LightType.BLOCK, pos);
        return LightmapTextureManager.pack(block, region.getLightLevel(LightType.SKY, pos));
    }

    private static OverlayVertexConsumer overlay(MatrixStack matrices, int stage) {
        var entry = matrices.peek();
        RenderLayer layer = ModelLoader.BLOCK_DESTRUCTION_RENDER_LAYERS.get(stage);
        return new OverlayVertexConsumer(BUFFERS.getBuffer(layer), entry.getPositionMatrix(), entry.getNormalMatrix(), 1);
    }

    private static void drawBreaking(MinecraftClient client, PortalRegion region, Map<BlockPos, Integer> stages,
                                     PortalCamera camera, Framebuffer target) {
        stages.forEach((pos, stage) -> {
            Vec3d offset = Vec3d.of(pos).subtract(region.center);
            if (!visible(camera, offset, 2)) {
                return;
            }
            MatrixStack matrices = pose(camera, offset);
            client.getBlockRenderManager().renderDamage(region.getBlockState(pos), pos, region, matrices, overlay(matrices, stage));
        });
        BUFFERS.draw(target);
    }

    private void skip(Object type, RuntimeException error) {
        BUFFERS.reset();
        unsupported.add(type);
        sparkle_craft.LOGGER.warn("Skipping unsupported portal renderer for {}", type, error);
    }

    private static void light(ClientWorld world, Matrix4f view) {
        if (world.getDimensionEffects().isDarkened()) {
            DiffuseLighting.enableForLevel(view);
        } else {
            DiffuseLighting.disableForLevel(view);
        }
    }

    private static boolean visible(PortalCamera camera, Vec3d pos, float radius) {
        return pos.lengthSquared() < PortalTerrain.RANGE * PortalTerrain.RANGE
                && camera.frustum.testSphere((float) pos.x, (float) pos.y, (float) pos.z, radius);
    }

    private static MatrixStack pose(PortalCamera camera, Vec3d pos) {
        MatrixStack stack = new MatrixStack();
        stack.peek().getPositionMatrix().set(camera.view);
        stack.peek().getNormalMatrix().set(camera.rotation);
        stack.translate(pos.x, pos.y, pos.z);
        return stack;
    }

    private static final class RemoteCamera extends Camera {
        RemoteCamera(PortalRegion region, PortalCamera camera, Camera source, float delta) {
            update(region, source.getFocusedEntity(), false, false, delta);
            setPos(region.center.add(camera.eye.x, camera.eye.y, camera.eye.z));
            Vector3f forward = new Matrix4f(camera.view).invert().transformDirection(new Vector3f(0, 0, -1)).normalize();
            setRotation((float) Math.toDegrees(Math.atan2(-forward.x, forward.z)),
                    (float) -Math.toDegrees(Math.asin(MathHelper.clamp(forward.y, -1, 1))));
        }
    }

    private static final class Buffers implements VertexConsumerProvider {
        private final ArrayDeque<BufferBuilder> free = new ArrayDeque<>();
        private final Map<RenderLayer, BufferBuilder> layers = new LinkedHashMap<>();

        @Override
        public VertexConsumer getBuffer(RenderLayer layer) {
            return layers.computeIfAbsent(layer, key -> {
                BufferBuilder builder = free.isEmpty() ? new BufferBuilder(4096) : free.removeFirst();
                builder.begin(key.getDrawMode(), key.getVertexFormat());
                return builder;
            });
        }

        void draw(Framebuffer target) {
            layers.forEach((layer, builder) -> {
                if (builder.isBatchEmpty()) {
                    return;
                }
                layer.startDrawing();
                try {
                    target.beginWrite(false);
                    BufferRenderer.drawWithGlobalProgram(builder.end());
                } finally {
                    layer.endDrawing();
                    target.beginWrite(false);
                }
            });
            reset();
        }

        void reset() {
            for (BufferBuilder builder : layers.values()) {
                if (builder.isBuilding()) {
                    builder.end().release();
                }
                free.addLast(builder);
            }
            layers.clear();
        }
    }
}
