package top.csituka.sparkle_craft.portal;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import org.joml.Vector3f;
import top.csituka.sparkle_craft.item.ModItems;
import top.csituka.sparkle_craft.item.TrianglePendantItem;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.UUID;

public final class PendantPortalEntity extends Entity {
    public static final float WIDTH = 4;
    public static final float HEIGHT = (float) (WIDTH * Math.sqrt(3) / 2);
    public static final float INNER_SCALE = 0.965f;
    public static final int FLIGHT_TICKS = 20;
    public static final int EXPAND_TICKS = 12;
    private static final int OPEN_TICKS = 600;
    private static final int SEARCH_TICKS = 500;
    private static final TrackedData<Long> LAUNCHED = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.LONG);
    private static final TrackedData<Long> OPENING = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.LONG);
    private static final TrackedData<Vector3f> ORIGIN = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.VECTOR3F);

    private UUID owner;
    private DestinationSearch search;
    private BlockPos landing;
    private Vec3d previous;
    private Vec3d normal;
    private ItemStack pendant = ItemStack.EMPTY;

    public PendantPortalEntity(EntityType<? extends PendantPortalEntity> type, World world) {
        super(type, world);
        noClip = true;
        setNoGravity(true);
        setInvulnerable(true);
    }

    static void launch(ServerPlayerEntity player, Hand hand, PendantTravel.Destination destination) {
        ServerWorld world = player.getServerWorld();
        Vec3d forward = Vec3d.fromPolar(0, player.getYaw());
        Vec3d tip = player.getPos().add(forward.multiply(3.5));
        Vec3d center = tip.add(0, HEIGHT / 2, 0);
        var ray = new RaycastContext(player.getEyePos(), center, RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE, player);
        if (world.raycast(ray).getType() != HitResult.Type.MISS || !world.getWorldBorder().contains(center.x, center.z)
                || !world.isSpaceEmpty(player, Box.of(tip.add(0, 0.95, 0), 0.85, 1.86, 0.85))) {
            player.sendMessage(Text.translatable("message.sparkle-craft.pendant.blocked"), true);
            return;
        }

        PendantPortalEntity portal = new PendantPortalEntity(PendantTravel.PORTAL, world);
        portal.owner = player.getUuid();
        portal.normal = forward;
        portal.setPosition(tip);
        portal.setYaw(player.getYaw());
        double side = (hand == Hand.MAIN_HAND) == (player.getMainArm() == Arm.RIGHT) ? 0.36 : -0.36;
        Vec3d origin = player.getEyePos().add(forward.multiply(0.65)).add(-forward.z * side, -0.33, forward.x * side);
        portal.dataTracker.set(ORIGIN, origin.subtract(tip).toVector3f());
        portal.dataTracker.set(LAUNCHED, world.getTime());
        try {
            portal.search = new DestinationSearch(world, player.getBlockPos(), destination, portal.getId());
        } catch (RuntimeException error) {
            sparkle_craft.LOGGER.error("Failed to prepare pendant search for {}", destination.id(), error);
            player.sendMessage(Text.translatable("message.sparkle-craft.pendant.not_found"), true);
            return;
        }
        if (world.spawnEntity(portal)) {
            portal.pendant = player.getStackInHand(hand);
            TrianglePendantItem.releaseCore(portal.pendant, portal.getUuid());
            player.getItemCooldownManager().set(ModItems.TRIANGLE_PENDANT, FLIGHT_TICKS);
            player.sendMessage(Text.translatable("message.sparkle-craft.pendant.search", destination.name()), true);
            portal.playSound(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.3f, 1.1f);
        }
    }

    @Override
    protected void initDataTracker() {
        dataTracker.startTracking(LAUNCHED, 0L);
        dataTracker.startTracking(OPENING, -1L);
        dataTracker.startTracking(ORIGIN, new Vector3f());
    }

    public Vector3f origin() {
        return dataTracker.get(ORIGIN);
    }

    public long flightAge() {
        return getWorld().getTime() - dataTracker.get(LAUNCHED);
    }

    public long openingAge() {
        long start = dataTracker.get(OPENING);
        return start < 0 ? -1 : getWorld().getTime() - start;
    }

    public boolean belongsTo(Entity entity) {
        return entity.getUuid().equals(owner) && !isRemoved();
    }

    private ItemStack findPendant(ServerPlayerEntity player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.size(); slot++) {
            ItemStack stack = inventory.getStack(slot);
            if (stack.isOf(ModItems.TRIANGLE_PENDANT) && getUuid().equals(TrianglePendantItem.portalId(stack))) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    @Override
    public void tick() {
        if (!(getWorld() instanceof ServerWorld world)) {
            return;
        }
        if (owner == null || !(world.getPlayerByUuid(owner) instanceof ServerPlayerEntity player)
                || !player.isAlive() || player.isDisconnected() || player.isSpectator()
                || player.squaredDistanceTo(this) > 48 * 48 || findPendant(player).isEmpty()) {
            discard();
            return;
        }

        if (landing == null) {
            try {
                landing = search.tick();
                if (landing == null && (search.exhausted() || flightAge() > SEARCH_TICKS)) {
                    fail(player, "not_found");
                    return;
                }
            } catch (RuntimeException error) {
                sparkle_craft.LOGGER.error("Failed to locate pendant destination", error);
                fail(player, "not_found");
                return;
            }
        }

        Vec3d current = player.getBoundingBox().getCenter();
        if (landing != null && flightAge() >= FLIGHT_TICKS && dataTracker.get(OPENING) < 0) {
            dataTracker.set(OPENING, world.getTime());
            playSound(SoundEvents.BLOCK_BEACON_ACTIVATE, 0.8f, 1.5f);
        }
        long open = openingAge();
        if (open == EXPAND_TICKS) {
            player.sendMessage(Text.translatable("message.sparkle-craft.pendant.ready"), true);
        }
        if (open >= OPEN_TICKS + EXPAND_TICKS) {
            fail(player, "expired");
        } else if (open >= EXPAND_TICKS && previous != null && crosses(previous, current)) {
            if (!search.safe(landing)) {
                fail(player, "unsafe");
                return;
            }
            playSound(SoundEvents.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.2f);
            player.stopRiding();
            player.stopFallFlying();
            player.teleport(landing.getX() + 0.5, landing.getY(), landing.getZ() + 0.5);
            player.setVelocity(Vec3d.ZERO);
            player.velocityModified = true;
            player.fallDistance = 0;
            discard();
        }
        previous = current;
    }

    private boolean crosses(Vec3d from, Vec3d to) {
        double before = from.subtract(getPos()).dotProduct(normal);
        double after = to.subtract(getPos()).dotProduct(normal);
        if ((before < 0) == (after < 0) || from.squaredDistanceTo(to) > 64) {
            return false;
        }
        Vec3d hit = from.lerp(to, before / (before - after)).subtract(getPos());
        double height = hit.y - (1 - INNER_SCALE) * HEIGHT * 2 / 3;
        return height >= 0 && height <= HEIGHT * INNER_SCALE
                && hit.horizontalLength() <= height * WIDTH / (2 * HEIGHT);
    }

    private void fail(ServerPlayerEntity player, String reason) {
        player.sendMessage(Text.translatable("message.sparkle-craft.pendant." + reason), true);
        discard();
    }

    void returnCore() {
        if (search != null) {
            search.release();
        }
        if (getUuid().equals(TrianglePendantItem.portalId(pendant))) {
            TrianglePendantItem.restoreCore(pendant);
        }
        if (owner != null && getWorld().getPlayerByUuid(owner) instanceof ServerPlayerEntity player) {
            ItemStack stack = findPendant(player);
            if (!stack.isEmpty()) {
                TrianglePendantItem.restoreCore(stack);
            }
        }
    }

    @Override
    protected void readCustomDataFromNbt(NbtCompound nbt) {
    }

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
    }
}
