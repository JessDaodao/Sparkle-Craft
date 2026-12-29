package top.csituka.sparkle_craft.portal;

import io.netty.buffer.ByteBufUtil;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.AbstractDecorationEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class PortalEntityStream {
    public static final Identifier ENTITIES = new Identifier(sparkle_craft.MOD_ID, "portal_entities");
    public static final int UPDATE_INTERVAL = 3;
    public static final int MAX_BYTES = 128 * 1024;
    private static final int LIMIT = 48;
    private static final int RADIUS = 48;
    private byte[] previous;
    private int nextUpdate;

    void send(ServerPlayerEntity viewer, UUID source, int token, PendantPortalEntity destination, int tick) {
        if (tick < nextUpdate || !ServerPlayNetworking.canSend(viewer, ENTITIES)) {
            return;
        }
        nextUpdate = tick + UPDATE_INTERVAL;
        var center = destination.getPos();
        var entities = viewer.getServerWorld().getOtherEntities(viewer, new Box(center, center).expand(RADIUS),
                entity -> supported(entity) && !entity.isRemoved() && !entity.isSpectator()
                        && entity.squaredDistanceTo(center) <= RADIUS * RADIUS
                        && entity.canBeSpectated(viewer) && !entity.isInvisibleTo(viewer));
        entities.sort(Comparator.comparingDouble(entity -> entity.squaredDistanceTo(center)));
        byte[] bytes = encode(entities);
        if (!Arrays.equals(bytes, previous)) {
            PacketByteBuf packet = PacketByteBufs.create();
            packet.writeUuid(source);
            packet.writeInt(token);
            packet.writeByteArray(bytes);
            ServerPlayNetworking.send(viewer, ENTITIES, packet);
            previous = bytes;
        }
    }

    private static boolean supported(Entity entity) {
        return entity instanceof LivingEntity || entity instanceof ItemEntity || entity instanceof BoatEntity
                || entity instanceof AbstractMinecartEntity || entity instanceof AbstractDecorationEntity;
    }

    private static byte[] encode(List<Entity> entities) {
        PacketByteBuf buf = PacketByteBufs.create();
        try {
            for (int i = 0; i < Math.min(LIMIT, entities.size()); i++) {
                Entity entity = entities.get(i);
                int start = buf.writerIndex();
                EntitySpawnS2CPacket spawn = entity instanceof AbstractDecorationEntity
                        && entity.createSpawnPacket() instanceof EntitySpawnS2CPacket packet
                        ? packet : new EntitySpawnS2CPacket(entity);
                spawn.write(buf);
                buf.writeFloat(entity.getBodyYaw());
                int length = buf.writerIndex();
                buf.writeShort(0);
                var entries = entity.getDataTracker().getChangedEntries();
                new EntityTrackerUpdateS2CPacket(entity.getId(), entries == null ? List.of() : entries).write(buf);
                if (entity instanceof LivingEntity living) {
                    for (EquipmentSlot slot : EquipmentSlot.values()) {
                        buf.writeItemStack(living.getEquippedStack(slot));
                    }
                }
                int size = buf.writerIndex() - length - 2;
                if (size > 65535 || buf.writerIndex() > MAX_BYTES) {
                    buf.writerIndex(start);
                    continue;
                }
                buf.setShort(length, size);
            }
            return ByteBufUtil.getBytes(buf);
        } finally {
            buf.release();
        }
    }
}
