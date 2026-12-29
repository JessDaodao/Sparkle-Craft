package top.csituka.sparkle_craft.portal;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BundleS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkDataS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkRenderDistanceCenterS2CPacket;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record PortalPassage(UUID source, UUID destination, RegistryKey<World> dimension,
                            Vec3d target, Vec3d offset, float turn, boolean aligned) {
    public static final Identifier CROSS = new Identifier(sparkle_craft.MOD_ID, "portal_cross");
    private static final double MIN_DEPTH = 1e-4;
    private static final Set<ServerPlayerEntity> ARRIVING = new HashSet<>();

    static boolean travel(ServerWorld world, ServerPlayerEntity player, PendantPortalEntity from,
                          PendantPortalEntity to, float exitYaw) {
        float turn = to == null ? MathHelper.wrapDegrees(exitYaw - from.facing())
                : PortalTransform.turn(from.facing(), to.facing());
        Vec3d target = to == null ? null : exitPosition(player.getPos(), from, to, turn);
        boolean aligned = target != null && canArrive(world, player, target)
                && DestinationSearch.safePassage(world, BlockPos.ofFloored(target));
        if (!aligned) {
            target = Vec3d.ofBottomCenter(from.exit());
            if (!DestinationSearch.safe(world, from.exit()) || !canArrive(world, player, target)) {
                return false;
            }
        }

        from.reveal(world);
        float yaw = player.getYaw() + turn;
        Vec3d velocity = PortalTransform.rotate(player.getVelocity(), turn);
        boolean notify = ServerPlayNetworking.canSend(player, CROSS);
        boolean changingWorld = world != player.getServerWorld();
        if (notify) {
            if (aligned && !changingWorld) {
                sendLandingChunks(world, player, target, false);
            }
            new PortalPassage(from.getUuid(), from.partner(), world.getRegistryKey(), target, target.subtract(player.getPos()),
                    yaw - player.getYaw(), aligned).send(player);
        }
        if (notify && changingWorld) {
            ARRIVING.add(player);
        }
        try {
            player.teleport(world, target.x, target.y, target.z, aligned && notify ? PositionFlag.VALUES : PositionFlag.ROT,
                    yaw, player.getPitch());
        } finally {
            ARRIVING.remove(player);
        }
        player.networkHandler.syncWithPlayerPosition();
        player.setVelocity(velocity);
        player.fallDistance = 0;
        world.getChunkManager().updatePosition(player);
        return true;
    }

    private static Vec3d exitPosition(Vec3d feet, PendantPortalEntity from, PendantPortalEntity to, float turn) {
        Vec3d target = PortalTransform.map(feet, from.getPos(), to.getPos(), turn);
        double side = from.signedDistance(feet) < 0 ? 1 : -1;
        double depth = side * to.signedDistance(target);
        if (depth < MIN_DEPTH) {
            target = target.add(Vec3d.fromPolar(0, to.facing()).multiply(side * (MIN_DEPTH - depth)));
        }
        return target;
    }

    private static boolean canArrive(ServerWorld world, ServerPlayerEntity player, Vec3d target) {
        Box box = player.getBoundingBox().offset(target.subtract(player.getPos()));
        return box.minY >= world.getBottomY() && box.maxY <= world.getTopY()
                && world.getWorldBorder().contains(box.minX, box.minZ)
                && world.getWorldBorder().contains(box.maxX, box.maxZ)
                && world.isSpaceEmpty(player, box);
    }

    public static void prepareArrival(ServerWorld world, ServerPlayerEntity player) {
        if (ARRIVING.remove(player)) {
            sendLandingChunks(world, player, player.getPos(), true);
        }
    }

    private static void sendLandingChunks(ServerWorld world, ServerPlayerEntity player, Vec3d target, boolean changingWorld) {
        ChunkPos center = new ChunkPos(BlockPos.ofFloored(target));
        ChunkPos old = player.getWatchedSection().toChunkPos();
        int distance = world.getServer().getPlayerManager().getViewDistance();
        List<Packet<ClientPlayPacketListener>> packets = new ArrayList<>();
        for (int x = MathHelper.floor(target.x - 2) >> 4; x <= MathHelper.floor(target.x + 2) >> 4; x++) {
            for (int z = MathHelper.floor(target.z - 2) >> 4; z <= MathHelper.floor(target.z + 2) >> 4; z++) {
                if (!changingWorld && ThreadedAnvilChunkStorage.isWithinDistance(x, z, old.x, old.z, distance)) {
                    continue;
                }
                var chunk = world.getChunkManager().getWorldChunk(x, z);
                if (chunk != null && chunk.isLightOn()) {
                    if (packets.isEmpty()) {
                        packets.add(new ChunkRenderDistanceCenterS2CPacket(center.x, center.z));
                    }
                    packets.add(new ChunkDataS2CPacket(chunk, world.getLightingProvider(), null, null));
                }
            }
        }
        if (!packets.isEmpty()) {
            player.networkHandler.sendPacket(new BundleS2CPacket(packets));
        }
    }

    private void send(ServerPlayerEntity player) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(source);
        buf.writeUuid(destination);
        buf.writeRegistryKey(dimension);
        buf.writeDouble(target.x);
        buf.writeDouble(target.y);
        buf.writeDouble(target.z);
        buf.writeDouble(offset.x);
        buf.writeDouble(offset.y);
        buf.writeDouble(offset.z);
        buf.writeFloat(turn);
        buf.writeBoolean(aligned);
        ServerPlayNetworking.send(player, CROSS, buf);
    }

    public static PortalPassage read(PacketByteBuf buf) {
        return new PortalPassage(buf.readUuid(), buf.readUuid(), buf.readRegistryKey(RegistryKeys.WORLD),
                new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readFloat(), buf.readBoolean());
    }
}
