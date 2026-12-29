package top.csituka.sparkle_craft.client.portal;

import io.netty.buffer.Unpooled;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.AbstractDecorationEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import top.csituka.sparkle_craft.portal.PortalEntityStream;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

final class PortalEntities {
    private Map<Integer, Actor> actors = Map.of();

    void receive(MinecraftClient client, byte[] bytes) {
        PacketByteBuf buf = new PacketByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            Map<Integer, Actor> next = new HashMap<>();
            while (buf.isReadable()) {
                EntitySpawnS2CPacket spawn = new EntitySpawnS2CPacket(buf);
                float bodyYaw = buf.readFloat();
                byte[] appearance = new byte[buf.readUnsignedShort()];
                buf.readBytes(appearance);
                Actor actor = actors.get(spawn.getId());
                if (actor == null || !Arrays.equals(actor.appearance, appearance)
                        || !actor.entity.getUuid().equals(spawn.getUuid())) {
                    Entity entity = create(client, spawn, appearance);
                    if (entity == null) {
                        continue;
                    }
                    actor = new Actor(entity, appearance);
                }
                actor.move(spawn, bodyYaw);
                next.put(spawn.getId(), actor);
            }
            actors = next;
        } catch (RuntimeException error) {
            sparkle_craft.LOGGER.warn("Invalid portal entity snapshot", error);
        } finally {
            buf.release();
        }
    }

    private static Entity create(MinecraftClient client, EntitySpawnS2CPacket spawn, byte[] appearance) {
        PacketByteBuf data = new PacketByteBuf(Unpooled.wrappedBuffer(appearance));
        try {
            Entity entity;
            if (spawn.getEntityType() == EntityType.PLAYER) {
                var entry = client.getNetworkHandler().getPlayerListEntry(spawn.getUuid());
                if (entry == null) {
                    return null;
                }
                entity = new OtherClientPlayerEntity(client.world, entry.getProfile());
            } else {
                entity = spawn.getEntityType().create(client.world);
            }
            if (entity == null) {
                return null;
            }
            entity.onSpawnPacket(spawn);
            entity.getDataTracker().writeUpdatedEntries(new EntityTrackerUpdateS2CPacket(data).trackedValues());
            if (entity instanceof LivingEntity living) {
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    living.equipStack(slot, data.readItemStack());
                }
            }
            entity.prevX = entity.lastRenderX = entity.getX();
            entity.prevY = entity.lastRenderY = entity.getY();
            entity.prevZ = entity.lastRenderZ = entity.getZ();
            entity.prevPitch = entity.getPitch();
            entity.prevYaw = entity.getYaw();
            return entity;
        } catch (RuntimeException error) {
            sparkle_craft.LOGGER.warn("Could not display {} through portal", spawn.getEntityType(), error);
            return null;
        } finally {
            data.release();
        }
    }

    void tick() {
        actors.values().forEach(Actor::tick);
    }

    void render(Consumer<Entity> draw) {
        actors.values().forEach(actor -> draw.accept(actor.entity));
    }

    private static final class Actor {
        private final Entity entity;
        private final byte[] appearance;
        private EntitySpawnS2CPacket target;
        private float bodyYaw;
        private int steps;

        Actor(Entity entity, byte[] appearance) {
            this.entity = entity;
            this.appearance = appearance;
        }

        private void move(EntitySpawnS2CPacket target, float bodyYaw) {
            if (this.target == null && entity instanceof LivingEntity living) {
                living.prevBodyYaw = living.bodyYaw = bodyYaw;
            }
            this.target = target;
            this.bodyYaw = bodyYaw;
            steps = entity.squaredDistanceTo(target.getX(), target.getY(), target.getZ()) > 64
                    ? 1 : PortalEntityStream.UPDATE_INTERVAL;
        }

        private void tick() {
            entity.age++;
            entity.prevX = entity.lastRenderX = entity.getX();
            entity.prevY = entity.lastRenderY = entity.getY();
            entity.prevZ = entity.lastRenderZ = entity.getZ();
            entity.prevYaw = entity.getYaw();
            entity.prevPitch = entity.getPitch();
            if (entity instanceof AbstractDecorationEntity) {
                return;
            }
            float t = steps > 0 ? 1f / steps-- : 0;
            if (t > 0) {
                entity.setPosition(entity.getPos().lerp(new Vec3d(target.getX(), target.getY(), target.getZ()), t));
                entity.setYaw(MathHelper.lerpAngleDegrees(t, entity.prevYaw, target.getYaw()));
                entity.setPitch(MathHelper.lerp(t, entity.prevPitch, target.getPitch()));
                entity.setVelocity(target.getVelocityX(), target.getVelocityY(), target.getVelocityZ());
            }
            if (entity instanceof LivingEntity living) {
                living.prevBodyYaw = living.bodyYaw;
                living.prevHeadYaw = living.headYaw;
                living.bodyYaw = MathHelper.lerpAngleDegrees(t, living.bodyYaw, bodyYaw);
                living.headYaw = MathHelper.lerpAngleDegrees(t, living.headYaw, target.getHeadYaw());
                living.updateLimbs(false);
            }
        }
    }
}
