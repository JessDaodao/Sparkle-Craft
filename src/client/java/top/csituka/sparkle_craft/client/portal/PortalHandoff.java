package top.csituka.sparkle_craft.client.portal;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import top.csituka.sparkle_craft.portal.PendantPortalEntity;
import top.csituka.sparkle_craft.portal.PortalTransform;

import java.util.Collection;

final class PortalHandoff {
    private static final int PREDICTION_TICKS = 12;
    private static final int MAX_WAIT_TICKS = 40;
    private static final int BLEND_TICKS = 4;
    final PortalWindows.View view;
    final PortalWindows.View reverse;
    final boolean confirmed;
    final Vec3d center;
    final float turn;
    private final boolean fromNegative;
    private final int start = PortalWindows.ticks;
    private final ClientPlayerEntity player = MinecraftClient.getInstance().player;
    private float blendAt = -1;

    PortalHandoff(PortalWindows.View view, boolean confirmed, boolean fromNegative) {
        this.view = view;
        reverse = PortalWindows.reverse(view);
        this.confirmed = confirmed;
        this.fromNegative = fromNegative;
        center = confirmed ? view.region.center : view.portal.getPos().add(0, PendantPortalEntity.HEIGHT * 2 / 3, 0);
        turn = confirmed ? 0 : PortalTransform.turn(view.portal.facing(), view.region.yaw);
    }

    static PortalHandoff predict(MinecraftClient client, Collection<PortalWindows.View> views) {
        if (views.isEmpty() || !eligible(client)) {
            return null;
        }
        Vec3d current = client.player.getBoundingBox().getCenter();
        Vec3d previous = current.add(client.player.getLerpedPos(0).subtract(client.player.getPos()));
        for (PortalWindows.View view : views) {
            if (view.exposed() && view.portal.crosses(previous, current)) {
                return new PortalHandoff(view, false, view.portal.signedDistance(previous) < 0);
            }
        }
        return null;
    }

    private static boolean eligible(MinecraftClient client) {
        var player = client.player;
        return player != null && player.isAlive() && !player.isSpectator() && !player.hasVehicle() && !player.isSleeping()
                && client.getCameraEntity() == player;
    }

    boolean valid(MinecraftClient client) {
        if (client.player != player || !eligible(client) || !view.displayable()
                || confirmed && view.region.world.getRegistryKey() != client.world.getRegistryKey()
                || (reverse != null && reverse.portal != null && reverse.portal.closingAge() >= 0)) {
            return false;
        }
        int elapsed = PortalWindows.ticks - start;
        if (confirmed) {
            return elapsed < MAX_WAIT_TICKS + BLEND_TICKS && player.squaredDistanceTo(view.region.center) < 32 * 32;
        }
        return elapsed < PREDICTION_TICKS && view.portal != null && !view.portal.isRemoved() && view.portal.closingAge() < 0
                && (view.portal.signedDistance(player.getPos()) < 0) != fromNegative;
    }

    boolean draw(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!valid(client) || !PortalScene.available()) {
            return false;
        }
        Vec3d eye = context.camera().getPos();
        float opacity = 1;
        if (confirmed) {
            float age = PortalWindows.ticks - start + context.tickDelta();
            if (blendAt < 0 && age >= 1 && age < MAX_WAIT_TICKS && terrainReady(client, eye, context.camera().getYaw())) {
                blendAt = age;
            }
            float fade = blendAt < 0 ? MAX_WAIT_TICKS : blendAt;
            float progress = MathHelper.clamp((age - fade) / BLEND_TICKS, 0, 1);
            opacity = 1 - progress * progress * (3 - 2 * progress);
            if (opacity <= 0) {
                return false;
            }
        } else if ((view.portal.signedDistance(player.getLerpedPos(context.tickDelta())) < 0) == fromNegative) {
            return true;
        }
        Vec3d offset = center.subtract(eye);
        Matrix4f pose = new Matrix4f(context.matrixStack().peek().getPositionMatrix())
                .translate((float) offset.x, (float) offset.y, (float) offset.z)
                .rotateY((float) Math.toRadians(turn));
        try (PortalRenderState state = new PortalRenderState()) {
            PortalScene.drawPassage(context, this, pose, opacity, state);
            return true;
        } catch (RuntimeException error) {
            view.fail(error);
            return false;
        }
    }

    private boolean terrainReady(MinecraftClient client, Vec3d eye, float yaw) {
        Vec3d forward = Vec3d.fromPolar(0, yaw);
        Vec3d ahead = eye.add(forward.multiply(12));
        return reverse != null && reverse.displayable() && reverse.portal != null && !reverse.portal.isRemoved()
                && reverse.portal.partner() != null && reverse.portal.openingAge() >= PendantPortalEntity.EXPAND_TICKS
                && client.worldRenderer.isRenderingReady(reverse.portal.getBlockPos())
                && columnReady(client, player.getPos().add(0, -0.01, 0)) && columnReady(client, ahead)
                && columnReady(client, ahead.add(-forward.z * 6, 0, forward.x * 6))
                && columnReady(client, ahead.add(forward.z * 6, 0, -forward.x * 6));
    }

    private static boolean columnReady(MinecraftClient client, Vec3d position) {
        BlockPos pos = BlockPos.ofFloored(position);
        var chunk = client.world.getChunkManager().getWorldChunk(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            return false;
        }
        int section = MathHelper.clamp(client.world.getSectionIndex(pos.getY()), 0, chunk.getSectionArray().length - 1);
        if (section > 0 && chunk.getSection(section).isEmpty()) {
            section--;
        }
        return chunk.getSection(section).isEmpty()
                || client.worldRenderer.isRenderingReady(pos.withY(client.world.sectionIndexToCoord(section) << 4));
    }
}
