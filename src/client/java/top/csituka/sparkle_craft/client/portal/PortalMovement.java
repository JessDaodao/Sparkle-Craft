package top.csituka.sparkle_craft.client.portal;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import top.csituka.sparkle_craft.portal.PortalPassage;
import top.csituka.sparkle_craft.portal.PortalTransform;

public final class PortalMovement {
    private static Pending pending;
    private static boolean switching;
    private static Motion beforeCorrection;

    private record Pending(ClientPlayerEntity player, PortalPassage passage, int expires, boolean changedWorld) {}

    private record Motion(Vec3d position, Vec3d previous, Vec3d render, Vec3d velocity,
                          float yaw, float pitch, float previousYaw, float previousPitch) {
        Motion(ClientPlayerEntity player) {
            this(player.getPos(), player.getLerpedPos(0), new Vec3d(player.lastRenderX, player.lastRenderY, player.lastRenderZ),
                    player.getVelocity(), player.getYaw(), player.getPitch(), player.prevYaw, player.prevPitch);
        }

        void apply(ClientPlayerEntity player, Vec3d target, float turn, float yawOffset) {
            Vec3d prev = PortalTransform.map(previous, position, target, turn);
            Vec3d last = PortalTransform.map(render, position, target, turn);
            player.setPosition(target);
            player.prevX = prev.x;
            player.prevY = prev.y;
            player.prevZ = prev.z;
            player.lastRenderX = last.x;
            player.lastRenderY = last.y;
            player.lastRenderZ = last.z;
            player.setVelocity(PortalTransform.rotate(velocity, turn));
            player.setYaw(yaw + yawOffset);
            player.setPitch(pitch);
            player.prevYaw = previousYaw + yawOffset;
            player.prevPitch = previousPitch;
        }
    }

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(PortalPassage.CROSS, (client, handler, buf, sender) -> {
            PortalPassage passage = PortalPassage.read(buf);
            client.execute(() -> {
                if (client.getNetworkHandler() == handler && client.player != null) {
                    PortalWindows.revealPair(passage.source(), passage.destination());
                    pending = new Pending(client.player, passage, PortalWindows.ticks + 20, false);
                }
            });
        });
    }

    static void expire(ClientPlayerEntity player) {
        if (player == null) {
            switching = false;
            beforeCorrection = null;
        }
        if (pending != null && (pending.player != player || PortalWindows.ticks >= pending.expires)) {
            pending = null;
        }
    }

    public static void beginRespawn(PlayerRespawnS2CPacket packet) {
        MinecraftClient client = MinecraftClient.getInstance();
        switching = pending != null && pending.player == client.player && !pending.changedWorld
                && pending.passage.dimension() == packet.getDimension() && packet.hasFlag(PlayerRespawnS2CPacket.KEEP_ALL)
                && client.world.getRegistryKey() != packet.getDimension();
        if (!switching) {
            PortalWindows.clear(false);
        }
    }

    public static boolean switchingWorld() {
        return switching;
    }

    public static void finishRespawn() {
        if (!switching) {
            return;
        }
        switching = false;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity old = pending.player;
        ClientPlayerEntity player = client.player;
        PortalPassage passage = pending.passage;
        pending = new Pending(player, passage, PortalWindows.ticks + 80, true);
        PortalWindows.switchWorld(client.world, passage.source(), passage.destination());
        float turn = passage.turn();
        Vec3d residual = PortalTransform.rotate(old.getPos().add(passage.offset()).subtract(passage.target()), turn);
        Vec3d next = passage.aligned() && residual.lengthSquared() <= 16 ? passage.target().add(residual) : passage.target();
        new Motion(old).apply(player, next, turn, turn);
        transferPose(old, player, old.getPos(), next, turn);
        player.setPose(old.getPose());
        player.input = old.input;
        player.setOnGround(old.isOnGround());
        player.age = old.age;
        player.horizontalSpeed = old.horizontalSpeed;
        player.prevHorizontalSpeed = old.prevHorizontalSpeed;
        player.strideDistance = old.strideDistance;
        player.prevStrideDistance = old.prevStrideDistance;
        player.limbAnimator.updateLimbs(old.limbAnimator.getPos() - old.limbAnimator.getSpeed(), 1);
        player.limbAnimator.setSpeed(old.limbAnimator.getSpeed(0));
        player.limbAnimator.updateLimbs(old.limbAnimator.getSpeed(), 1);
        player.handSwinging = old.handSwinging;
        player.handSwingTicks = old.handSwingTicks;
        player.handSwingProgress = old.handSwingProgress;
        player.lastHandSwingProgress = old.lastHandSwingProgress;
        player.preferredHand = old.preferredHand;
        client.worldRenderer.scheduleTerrainUpdate();
        PortalWindows.arrive(passage.source(), passage.destination());
    }

    public static void beforePosition(PlayerPositionLookS2CPacket packet) {
        beforeCorrection = null;
        if (pending != null && pending.changedWorld && pending.player == MinecraftClient.getInstance().player
                && packet.getFlags().isEmpty() && pending.passage.dimension() == pending.player.getWorld().getRegistryKey()) {
            Vec3d target = pending.passage.target();
            if (target.x == packet.getX() && target.y == packet.getY() && target.z == packet.getZ()) {
                beforeCorrection = new Motion(pending.player);
            }
        }
    }

    public static void onPosition(PlayerPositionLookS2CPacket packet) {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        Pending message = pending;
        pending = null;
        if (beforeCorrection != null && message != null) {
            Motion motion = beforeCorrection;
            beforeCorrection = null;
            Vec3d target = message.passage.target();
            boolean keep = message.passage.aligned() && canContinue(player, target, motion.position.subtract(target));
            motion.apply(player, keep ? motion.position : target, 0, 0);
            return;
        }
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
        Vec3d origin = current.subtract(passage.offset());
        new Motion(player).apply(player, next, turn, 0);
        transferPose(player, player, origin, next, turn);
    }

    private static void transferPose(ClientPlayerEntity old, ClientPlayerEntity player, Vec3d origin, Vec3d next, float turn) {
        Vec3d cape = PortalTransform.map(new Vec3d(old.capeX, old.capeY, old.capeZ), origin, next, turn);
        Vec3d prevCape = PortalTransform.map(new Vec3d(old.prevCapeX, old.prevCapeY, old.prevCapeZ), origin, next, turn);
        player.capeX = cape.x;
        player.capeY = cape.y;
        player.capeZ = cape.z;
        player.prevCapeX = prevCape.x;
        player.prevCapeY = prevCape.y;
        player.prevCapeZ = prevCape.z;
        player.bodyYaw = old.bodyYaw + turn;
        player.prevBodyYaw = old.prevBodyYaw + turn;
        player.headYaw = old.headYaw + turn;
        player.prevHeadYaw = old.prevHeadYaw + turn;
        player.renderYaw = old.renderYaw + turn;
        player.lastRenderYaw = old.lastRenderYaw + turn;
        player.renderPitch = old.renderPitch;
        player.lastRenderPitch = old.lastRenderPitch;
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
