package top.csituka.sparkle_craft.client.portal;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.AbstractDecorationEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.packet.s2c.play.EntityAnimationS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityAttachS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityEquipmentUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import top.csituka.sparkle_craft.portal.PortalEntityStream.Change;
import top.csituka.sparkle_craft.portal.PortalEntityStream.Motion;
import top.csituka.sparkle_craft.portal.PortalViewStream;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

final class PortalEntities {
    private final Map<Integer, Actor> actors = new HashMap<>();
    PortalClientWorld world;

    private Entity find(int id) {
        Actor actor = actors.get(id);
        return actor == null ? null : actor.entity;
    }

    PortalRegion initialize(MinecraftClient client, PortalViewStream.Environment environment) {
        if (world == null) {
            world = new PortalClientWorld(client, environment, this::find);
        } else {
            world.synchronize(environment);
        }
        return world.region;
    }

    void receive(MinecraftClient client, byte[] bytes) {
        PacketByteBuf buf = new PacketByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            Set<Integer> visible = new HashSet<>();
            while (buf.isReadable()) {
                int id = buf.readVarInt();
                PacketByteBuf data = new PacketByteBuf(buf.readSlice(buf.readUnsignedShort()));
                visible.add(id);
                try {
                    Actor actor = actors.get(id);
                    while (data.isReadable()) {
                        Change change = data.readEnumConstant(Change.class);
                        if (change == Change.SPAWN) {
                            if (actor != null) {
                                actor.detach();
                                actors.remove(id);
                            }
                            Entity entity = create(client, data);
                            if (entity == null || entity.getId() != id) {
                                break;
                            }
                            actor = new Actor(entity);
                            actors.put(id, actor);
                        } else if (actor != null) {
                            actor.apply(change, data);
                        } else {
                            break;
                        }
                    }
                } catch (RuntimeException error) {
                    sparkle_craft.LOGGER.warn("Could not update portal entity {}", id, error);
                }
            }
            actors.entrySet().removeIf(entry -> {
                if (visible.contains(entry.getKey())) {
                    return false;
                }
                entry.getValue().detach();
                return true;
            });
        } catch (RuntimeException error) {
            sparkle_craft.LOGGER.warn("Invalid portal entity update", error);
        } finally {
            buf.release();
        }
    }

    private Entity create(MinecraftClient client, PacketByteBuf data) {
        var spawn = new EntitySpawnS2CPacket(data);
        Entity entity;
        if (spawn.getEntityType() == EntityType.PLAYER) {
            String name = data.readString();
            var entry = client.getNetworkHandler().getPlayerListEntry(spawn.getUuid());
            GameProfile profile = entry == null ? new GameProfile(spawn.getUuid(), name) : entry.getProfile();
            entity = new OtherClientPlayerEntity(world, profile);
        } else if (spawn.getEntityType() == EntityType.EXPERIENCE_ORB) {
            entity = new ExperienceOrbEntity(world, spawn.getX(), spawn.getY(), spawn.getZ(), spawn.getEntityData());
        } else {
            entity = spawn.getEntityType().create(world);
        }
        if (entity == null) {
            return null;
        }
        entity.onSpawnPacket(spawn);
        float bodyYaw = data.readFloat();
        if (entity instanceof LivingEntity living) {
            living.prevBodyYaw = living.bodyYaw = bodyYaw;
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                living.equipStack(slot, data.readItemStack());
            }
        }
        if (entity instanceof MobEntity mob) {
            mob.setHoldingEntityId(data.readVarInt());
        }
        entity.getDataTracker().writeUpdatedEntries(new EntityTrackerUpdateS2CPacket(data).trackedValues());
        entity.resetPosition();
        return entity;
    }

    void tick() {
        if (world == null) {
            return;
        }
        world.tickPreview();
        for (Actor actor : actors.values()) {
            Entity vehicle = actor.motion == null || actor.motion.vehicle() == 0 ? null : find(actor.motion.vehicle());
            if (actor.entity.getVehicle() != vehicle) {
                actor.entity.stopRiding();
                if (vehicle != null) {
                    actor.entity.startRiding(vehicle, true);
                }
            }
        }
        for (Actor actor : actors.values()) {
            if (!actor.entity.hasVehicle()) {
                tickWithPassengers(actor);
            }
        }
    }

    private void tickWithPassengers(Actor actor) {
        actor.tick();
        for (Entity passenger : actor.entity.getPassengerList()) {
            Actor rider = actors.get(passenger.getId());
            if (rider != null && rider.entity == passenger) {
                tickWithPassengers(rider);
            }
        }
    }

    void render(BiConsumer<Entity, Entity> draw) {
        var live = MinecraftClient.getInstance().world;
        for (Actor actor : actors.values()) {
            Entity entity = actor.entity;
            Entity local = live.getRegistryKey() == world.getRegistryKey() ? live.getEntityById(entity.getId()) : null;
            draw.accept(local != null && local.getUuid().equals(entity.getUuid()) ? local : entity, entity);
        }
    }

    void clear() {
        actors.clear();
        if (world != null) {
            world.dust.clear();
        }
    }

    private static final class Actor {
        private final Entity entity;
        private Motion motion;
        private boolean failed;

        Actor(Entity entity) {
            this.entity = entity;
        }

        private void detach() {
            entity.stopRiding();
            entity.removeAllPassengers();
        }

        private void apply(Change change, PacketByteBuf buf) {
            switch (change) {
                case MOTION -> move(Motion.read(buf));
                case TRACKER -> entity.getDataTracker().writeUpdatedEntries(new EntityTrackerUpdateS2CPacket(buf).trackedValues());
                case EQUIPMENT -> new EntityEquipmentUpdateS2CPacket(buf).getEquipmentList()
                        .forEach(pair -> entity.equipStack(pair.getFirst(), pair.getSecond()));
                case STATUS -> entity.handleStatus(new EntityStatusS2CPacket(buf).getStatus());
                case DAMAGE -> entity.onDamaged(new EntityDamageS2CPacket(buf).createDamageSource(entity.getWorld()));
                case ANIMATION -> animate(new EntityAnimationS2CPacket(buf).getAnimationId());
                case LEASH -> ((MobEntity) entity).setHoldingEntityId(new EntityAttachS2CPacket(buf).getHoldingEntityId());
            }
        }

        private void animate(int animation) {
            if (entity instanceof LivingEntity living) {
                if (animation == EntityAnimationS2CPacket.SWING_MAIN_HAND) {
                    living.swingHand(Hand.MAIN_HAND);
                } else if (animation == EntityAnimationS2CPacket.SWING_OFF_HAND) {
                    living.swingHand(Hand.OFF_HAND);
                } else if (animation == EntityAnimationS2CPacket.WAKE_UP && entity instanceof PlayerEntity player) {
                    player.wakeUp(false, false);
                }
            }
        }

        private void move(Motion update) {
            motion = update;
            Vec3d pos = update.pos();
            Vec3d velocity = update.velocity();
            entity.updateTrackedPosition(pos.x, pos.y, pos.z);
            entity.setVelocityClient(velocity.x, velocity.y, velocity.z);
            entity.setOnGround(update.grounded());
            if (interpolates()) {
                boolean teleport = entity.squaredDistanceTo(pos) > 64;
                if (teleport) {
                    entity.refreshPositionAndAngles(pos.x, pos.y, pos.z, update.yaw(), update.pitch());
                    entity.resetPosition();
                }
                entity.updateTrackedPositionAndAngles(pos.x, pos.y, pos.z, update.yaw(), update.pitch(), 3, teleport);
                entity.updateTrackedHeadRotation(update.headYaw(), 3);
            }
        }

        private boolean interpolates() {
            return entity instanceof LivingEntity || entity instanceof BoatEntity || entity instanceof AbstractMinecartEntity;
        }

        private void tick() {
            entity.resetPosition();
            entity.age++;
            if (!failed) {
                try {
                    if (entity.hasVehicle()) {
                        entity.tickRiding();
                    } else {
                        entity.tick();
                    }
                } catch (RuntimeException error) {
                    failed = true;
                    sparkle_craft.LOGGER.warn("Could not animate {} in portal", entity.getType(), error);
                }
            }
            if (motion != null && (failed || !interpolates()) && !entity.hasVehicle()
                    && !(entity instanceof AbstractDecorationEntity)) {
                entity.setPosition(motion.pos());
                entity.setYaw(motion.yaw());
                entity.setPitch(motion.pitch());
                entity.setOnGround(motion.grounded());
            }
        }
    }
}
