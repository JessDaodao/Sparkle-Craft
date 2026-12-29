package top.csituka.sparkle_craft.portal;

import io.netty.buffer.ByteBufUtil;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.MarkerEntity;
import net.minecraft.entity.boss.dragon.EnderDragonPart;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntityAnimationS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityAttachS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityEquipmentUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class PortalEntityStream {
    public static final Identifier ENTITIES = new Identifier(sparkle_craft.MOD_ID, "portal_entity_updates");
    public static final int MAX_BYTES = 128 * 1024;
    private static final int LIMIT = 96;
    private static final int MAX_UPDATES = 64;
    private static final int RADIUS = 48;
    private Map<Integer, Tracked> tracked = Map.of();
    private boolean initial = true;

    public enum Change {
        SPAWN, MOTION, TRACKER, EQUIPMENT, STATUS, ANIMATION, DAMAGE, LEASH
    }

    private record Update(Change change, Packet<?> packet) {}

    private static final class Tracked {
        final Entity entity;
        final List<Update> updates = new ArrayList<>();
        Motion motion;

        Tracked(Entity entity) {
            this.entity = entity;
        }
    }

    public record Motion(Vec3d pos, float yaw, float pitch, float headYaw, Vec3d velocity, boolean grounded, int vehicle) {
        private Motion(Entity entity) {
            this(entity.getPos(), entity.getYaw(), entity.getPitch(), entity.getHeadYaw(), entity.getVelocity(),
                    entity.isOnGround(), entity.hasVehicle() ? entity.getVehicle().getId() : 0);
        }

        private void write(PacketByteBuf buf) {
            buf.writeDouble(pos.x).writeDouble(pos.y).writeDouble(pos.z);
            buf.writeFloat(yaw).writeFloat(pitch).writeFloat(headYaw);
            buf.writeFloat((float) velocity.x).writeFloat((float) velocity.y).writeFloat((float) velocity.z);
            buf.writeBoolean(grounded);
            buf.writeVarInt(vehicle);
        }

        public static Motion read(PacketByteBuf buf) {
            return new Motion(new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    new Vec3d(buf.readFloat(), buf.readFloat(), buf.readFloat()), buf.readBoolean(), buf.readVarInt());
        }
    }

    static Change change(Packet<?> packet) {
        if (packet instanceof EntityTrackerUpdateS2CPacket) return Change.TRACKER;
        if (packet instanceof EntityEquipmentUpdateS2CPacket) return Change.EQUIPMENT;
        if (packet instanceof EntityStatusS2CPacket) return Change.STATUS;
        if (packet instanceof EntityAnimationS2CPacket) return Change.ANIMATION;
        if (packet instanceof EntityDamageS2CPacket) return Change.DAMAGE;
        if (packet instanceof EntityAttachS2CPacket) return Change.LEASH;
        return null;
    }

    void record(Entity entity, Change change, Packet<?> packet) {
        Tracked actor = tracked.get(entity.getId());
        if (actor != null && actor.entity == entity && actor.updates.size() < MAX_UPDATES) {
            actor.updates.add(new Update(change, packet));
        }
    }

    void send(ServerPlayerEntity viewer, UUID source, int token, PendantPortalEntity destination) {
        if (!ServerPlayNetworking.canSend(viewer, ENTITIES)) {
            return;
        }
        Vec3d center = destination.getPos();
        var entities = viewer.getServerWorld().getOtherEntities(viewer, new Box(center, center).expand(RADIUS),
                entity -> !(entity instanceof PendantPortalEntity || entity instanceof EnderDragonPart || entity instanceof MarkerEntity)
                        && !entity.isRemoved() && !entity.isSpectator() && entity.squaredDistanceTo(center) <= RADIUS * RADIUS
                        && entity.canBeSpectated(viewer) && !entity.isInvisibleTo(viewer));
        entities.sort(Comparator.comparing((Entity entity) -> !(entity instanceof ServerPlayerEntity))
                .thenComparingDouble(entity -> entity.squaredDistanceTo(center)));
        PacketByteBuf buf = PacketByteBufs.create();
        try {
            Map<Integer, Tracked> next = new HashMap<>();
            boolean changed = initial;
            for (int i = 0; i < Math.min(LIMIT, entities.size()); i++) {
                Entity entity = entities.get(i);
                int id = entity.getId();
                Tracked actor = tracked.get(id);
                int start = buf.writerIndex();
                buf.writeVarInt(id);
                int length = buf.writerIndex();
                buf.writeShort(0);
                if (actor == null || actor.entity != entity || actor.updates.size() == MAX_UPDATES) {
                    actor = new Tracked(entity);
                    writeSpawn(buf, entity);
                }
                Motion motion = new Motion(entity);
                if (!motion.equals(actor.motion)) {
                    buf.writeEnumConstant(Change.MOTION);
                    motion.write(buf);
                    actor.motion = motion;
                }
                for (Update update : actor.updates) {
                    buf.writeEnumConstant(update.change);
                    update.packet.write(buf);
                }
                actor.updates.clear();
                int size = buf.writerIndex() - length - 2;
                if (size > 65535 || buf.writerIndex() > MAX_BYTES) {
                    buf.writerIndex(start);
                    continue;
                }
                changed |= size > 0;
                buf.setShort(length, size);
                next.put(id, actor);
            }
            if (changed || next.size() != tracked.size()) {
                PacketByteBuf packet = PacketByteBufs.create();
                packet.writeUuid(source);
                packet.writeInt(token);
                packet.writeByteArray(ByteBufUtil.getBytes(buf));
                ServerPlayNetworking.send(viewer, ENTITIES, packet);
                initial = false;
            }
            tracked = next;
        } finally {
            buf.release();
        }
    }

    private static void writeSpawn(PacketByteBuf buf, Entity entity) {
        buf.writeEnumConstant(Change.SPAWN);
        EntitySpawnS2CPacket spawn = entity instanceof ExperienceOrbEntity orb
                ? new EntitySpawnS2CPacket(entity, orb.getExperienceAmount())
                : entity.createSpawnPacket() instanceof EntitySpawnS2CPacket packet ? packet : new EntitySpawnS2CPacket(entity);
        spawn.write(buf);
        if (entity instanceof PlayerEntity player) {
            buf.writeString(player.getGameProfile().getName());
        }
        buf.writeFloat(entity.getBodyYaw());
        if (entity instanceof LivingEntity living) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                buf.writeItemStack(living.getEquippedStack(slot));
            }
        }
        if (entity instanceof MobEntity mob) {
            buf.writeVarInt(mob.getHoldingEntity() == null ? 0 : mob.getHoldingEntity().getId());
        }
        var entries = entity.getDataTracker().getChangedEntries();
        new EntityTrackerUpdateS2CPacket(entity.getId(), entries == null ? List.of() : entries).write(buf);
    }
}
