package top.csituka.sparkle_craft.client.portal;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import top.csituka.sparkle_craft.portal.PortalPassage;
import top.csituka.sparkle_craft.portal.PortalTransform;

public final class PortalMovement {
    private static Pending pending;

    private record Pending(ClientPlayerEntity player, PortalPassage passage, int expires) {}

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(PortalPassage.CROSS, (client, handler, buf, sender) -> {
            PortalPassage passage = PortalPassage.read(buf);
            client.execute(() -> {
                if (client.getNetworkHandler() == handler && client.player != null) {
                    PortalWindows.revealPair(passage.source(), passage.destination());
                    pending = new Pending(client.player, passage, PortalWindows.ticks + 5);
                }
            });
        });
    }

    static void expire(ClientPlayerEntity player) {
        if (pending != null && (pending.player != player || PortalWindows.ticks >= pending.expires)) {
            pending = null;
        }
    }

    public static void onPosition(PlayerPositionLookS2CPacket packet) {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        Pending message = pending;
        pending = null;
        if (message == null || message.player != player || !matches(packet, message.passage)) {
            PortalWindows.endPassage();
            return;
        }

        PortalPassage passage = message.passage;
        if (packet.getFlags().equals(PositionFlag.VALUES)) {
            continueMovement(player, passage);
        }
        MinecraftClient.getInstance().worldRenderer.scheduleTerrainUpdate();
        PortalWindows.arrive(passage.source(), passage.destination());
    }

    private static void continueMovement(ClientPlayerEntity player, PortalPassage passage) {
        float turn = passage.turn();
        Vec3d current = player.getPos();
        Vec3d target = passage.target();
        Vec3d residual = PortalTransform.rotate(current.subtract(target), turn);
        Vec3d next = canContinue(player, target, residual) ? target.add(residual) : target;
        Vec3d previous = PortalTransform.map(new Vec3d(player.prevX, player.prevY, player.prevZ), current, next, turn);
        Vec3d render = PortalTransform.map(new Vec3d(player.lastRenderX, player.lastRenderY, player.lastRenderZ), current, next, turn);
        Vec3d origin = current.subtract(passage.offset());
        Vec3d cape = PortalTransform.map(new Vec3d(player.capeX, player.capeY, player.capeZ), origin, next, turn);
        Vec3d prevCape = PortalTransform.map(new Vec3d(player.prevCapeX, player.prevCapeY, player.prevCapeZ), origin, next, turn);
        player.setPosition(next);
        player.prevX = previous.x;
        player.prevY = previous.y;
        player.prevZ = previous.z;
        player.lastRenderX = render.x;
        player.lastRenderY = render.y;
        player.lastRenderZ = render.z;
        player.capeX = cape.x;
        player.capeY = cape.y;
        player.capeZ = cape.z;
        player.prevCapeX = prevCape.x;
        player.prevCapeY = prevCape.y;
        player.prevCapeZ = prevCape.z;
        player.setVelocity(PortalTransform.rotate(player.getVelocity(), turn));
        player.bodyYaw += turn;
        player.prevBodyYaw += turn;
        player.headYaw += turn;
        player.prevHeadYaw += turn;
        player.renderYaw += turn;
        player.lastRenderYaw += turn;
    }

    private static boolean matches(PlayerPositionLookS2CPacket packet, PortalPassage passage) {
        boolean relative = packet.getFlags().equals(PositionFlag.VALUES);
        Vec3d position = relative ? passage.offset() : passage.target();
        return (relative || packet.getFlags().equals(PositionFlag.ROT)) && packet.getYaw() == passage.turn() && packet.getPitch() == 0
                && packet.getX() == position.x && packet.getY() == position.y && packet.getZ() == position.z;
    }

    private static boolean canContinue(ClientPlayerEntity player, Vec3d target, Vec3d movement) {
        if (movement.lengthSquared() > 16) {
            return false;
        }
        Box swept = player.getBoundingBox().offset(target.subtract(player.getPos())).stretch(movement).contract(1e-5);
        var world = player.getWorld();
        var manager = world.getChunkManager();
        for (int x = MathHelper.floor(swept.minX) >> 4; x <= MathHelper.floor(swept.maxX) >> 4; x++) {
            for (int z = MathHelper.floor(swept.minZ) >> 4; z <= MathHelper.floor(swept.maxZ) >> 4; z++) {
                if (!manager.isChunkLoaded(x, z)) {
                    return false;
                }
            }
        }
        return world.getWorldBorder().contains(swept.minX, swept.minZ)
                && world.getWorldBorder().contains(swept.maxX, swept.maxZ) && world.isSpaceEmpty(player, swept);
    }
}
