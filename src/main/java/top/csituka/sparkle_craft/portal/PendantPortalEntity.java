package top.csituka.sparkle_craft.portal;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.ServerTask;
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
import top.csituka.sparkle_craft.item.TrianglePendantItem;

import java.util.Set;
import java.util.UUID;

public final class PendantPortalEntity extends Entity {
    public static final float WIDTH = 4;
    public static final float HEIGHT = (float) (WIDTH * Math.sqrt(3) / 2);
    public static final float INNER_SCALE = 0.965f;
    public static final int FLIGHT_TICKS = 20;
    public static final int EXPAND_TICKS = 12;
    public static final int CLOSE_TICKS = 10;
    private static final TrackedData<Long> CLOSING = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.LONG);
    private static final TrackedData<Long> OPENING = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.LONG);
    private static final TrackedData<Vector3f> ORIGIN = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.VECTOR3F);

    private UUID linkId;
    private BlockPos exit;
    private float exitYaw;
    private Vec3d previous;
    private Vec3d normal;

    public PendantPortalEntity(EntityType<? extends PendantPortalEntity> type, World world) {
        super(type, world);
        noClip = true;
        setNoGravity(true);
        setInvulnerable(true);
    }

    static Vec3d tipFor(ServerPlayerEntity player) {
        return player.getPos().add(Vec3d.fromPolar(0, player.getYaw()).multiply(3.5));
    }

    static boolean launch(ServerPlayerEntity player, Hand hand, DestinationSearch.Landing landing) {
        ServerWorld world = player.getServerWorld();
        Vec3d forward = Vec3d.fromPolar(0, player.getYaw());
        Vec3d tip = tipFor(player);
        Vec3d center = tip.add(0, HEIGHT / 2, 0);
        BlockPos home = findHome(world, player.getPos(), forward);
        var ray = new RaycastContext(player.getEyePos(), center, RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE, player);
        if (home == null || world.raycast(ray).getType() != HitResult.Type.MISS
                || !world.getWorldBorder().contains(center.x, center.z)
                || !world.isSpaceEmpty(player, Box.of(tip.add(0, 0.95, 0), 0.85, 1.86, 0.85))) {
            return false;
        }

        float returnYaw = landing.towardPortal().asRotation();
        PendantPortalEntity portal = new PendantPortalEntity(world, tip, player.getYaw(), landing.feet(), returnYaw);
        PendantPortalEntity other = new PendantPortalEntity(world, Vec3d.ofBottomCenter(landing.portalTip(world)),
                returnYaw, home, player.getYaw());
        portal.linkId = other.linkId = portal.getUuid();
        double side = (hand == Hand.MAIN_HAND) == (player.getMainArm() == Arm.RIGHT) ? 0.36 : -0.36;
        Vec3d origin = player.getEyePos().add(forward.multiply(0.65)).add(-forward.z * side, -0.33, forward.x * side);
        portal.dataTracker.set(ORIGIN, origin.subtract(tip).toVector3f());

        if (!world.spawnEntity(portal)) {
            return false;
        }
        if (!world.spawnEntity(other)) {
            portal.discard();
            return false;
        }
        PortalLinks.get(world).connect(portal.linkId, player.getUuid(), other.getUuid());
        TrianglePendantItem.releaseCore(player.getStackInHand(hand), portal.linkId);
        portal.playSound(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.3f, 1.1f);
        return true;
    }

    private PendantPortalEntity(ServerWorld world, Vec3d tip, float yaw, BlockPos exit, float otherYaw) {
        this(PendantTravel.PORTAL, world);
        setPosition(tip);
        setYaw(yaw);
        normal = Vec3d.fromPolar(0, yaw);
        this.exit = exit;
        exitYaw = otherYaw + 180;
        dataTracker.set(OPENING, world.getTime() + FLIGHT_TICKS);
    }

    private static BlockPos findHome(ServerWorld world, Vec3d origin, Vec3d forward) {
        for (int step = 0; step <= 2; step++) {
            BlockPos feet = BlockPos.ofFloored(origin.add(forward.multiply(step)));
            for (BlockPos pos : BlockPos.iterateOutwards(feet, 0, 1, 0)) {
                if (DestinationSearch.safe(world, pos)) {
                    return pos.toImmutable();
                }
            }
        }
        return null;
    }

    @Override
    protected void initDataTracker() {
        dataTracker.startTracking(CLOSING, -1L);
        dataTracker.startTracking(OPENING, 0L);
        dataTracker.startTracking(ORIGIN, new Vector3f());
    }

    public Vector3f origin() {
        return dataTracker.get(ORIGIN);
    }

    public long openingAge() {
        return getWorld().getTime() - dataTracker.get(OPENING);
    }

    public long closingAge() {
        long start = dataTracker.get(CLOSING);
        return start < 0 ? -1 : getWorld().getTime() - start;
    }

    void beginClosing() {
        dataTracker.set(CLOSING, getWorld().getTime());
        playSound(SoundEvents.BLOCK_BEACON_DEACTIVATE, 0.7f, 1.5f);
    }

    void onLoad(ServerWorld world) {
        previous = null;
        if (PortalLinks.get(world).find(linkId) == null) {
            var server = world.getServer();
            server.send(new ServerTask(server.getTicks(), () -> {
                if (!isRemoved() && closingAge() < 0 && PortalLinks.get(world).find(linkId) == null) {
                    discard();
                }
            }));
        }
    }

    @Override
    public void tick() {
        if (!(getWorld() instanceof ServerWorld world)) {
            return;
        }
        long closing = closingAge();
        if (closing >= 0) {
            if (closing >= CLOSE_TICKS) {
                discard();
            }
            return;
        }
        PortalLinks.Link link = PortalLinks.get(world).find(linkId);
        boolean origin = getUuid().equals(linkId);
        if (link == null || (!origin && !getUuid().equals(link.destination()))) {
            discard();
            return;
        }
        long open = openingAge();
        if (open == 0) {
            playSound(SoundEvents.BLOCK_BEACON_ACTIVATE, 0.8f, 1.5f);
        }
        ServerPlayerEntity player = world.getServer().getPlayerManager().getPlayer(link.owner());
        if (player == null || player.getServerWorld() != world || !player.isAlive()
                || player.isDisconnected() || player.isSpectator() || player.squaredDistanceTo(this) > 64) {
            previous = null;
            return;
        }

        Vec3d current = player.getBoundingBox().getCenter();
        if (open >= EXPAND_TICKS && previous != null && crosses(previous, current)) {
            if (DestinationSearch.safe(world, exit)) {
                teleport(world, player, origin ? link.destination() : linkId);
                return;
            }
            player.sendMessage(Text.translatable("message.sparkle-craft.pendant.unsafe"), true);
        }
        previous = current;
    }

    private void teleport(ServerWorld world, ServerPlayerEntity player, UUID otherId) {
        previous = null;
        if (world.getEntity(otherId) instanceof PendantPortalEntity other) {
            other.previous = null;
        }
        playSound(SoundEvents.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.2f);
        player.stopFallFlying();
        player.teleport(world, exit.getX() + 0.5, exit.getY(), exit.getZ() + 0.5, Set.of(), exitYaw, player.getPitch());
        player.setVelocity(Vec3d.ZERO);
        player.velocityModified = true;
        player.fallDistance = 0;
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

    @Override
    public boolean saveSelfNbt(NbtCompound nbt) {
        return exit != null && closingAge() < 0 && super.saveSelfNbt(nbt);
    }

    @Override
    protected void readCustomDataFromNbt(NbtCompound nbt) {
        if (nbt.containsUuid("Link")) {
            linkId = nbt.getUuid("Link");
            exit = BlockPos.fromLong(nbt.getLong("Exit"));
            exitYaw = nbt.getFloat("ExitYaw");
            normal = Vec3d.fromPolar(0, getYaw());
            dataTracker.set(OPENING, nbt.getLong("Opened"));
        }
    }

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
        if (exit != null) {
            nbt.putUuid("Link", linkId);
            nbt.putLong("Exit", exit.asLong());
            nbt.putFloat("ExitYaw", exitYaw);
            nbt.putLong("Opened", dataTracker.get(OPENING));
        }
    }
}
