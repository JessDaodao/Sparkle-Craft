package top.csituka.sparkle_craft.portal;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.ServerTask;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import org.joml.Vector3f;
import top.csituka.sparkle_craft.item.TrianglePendantItem;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class PendantPortalEntity extends Entity {
    public static final float WIDTH = 4;
    public static final float HEIGHT = (float) (WIDTH * Math.sqrt(3) / 2);
    public static final float INNER_SCALE = 0.965f;
    public static final int FLIGHT_TICKS = 20;
    public static final int EXPAND_TICKS = 20;
    public static final int CLOSE_TICKS = 10;
    private static final ChunkTicketType<UUID> APPROACH = ChunkTicketType.create("sparkle_craft_portal_approach", UUID::compareTo, 40);
    private static final TrackedData<Long> CLOSING = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.LONG);
    private static final TrackedData<Long> OPENING = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.LONG);
    private static final TrackedData<Vector3f> ORIGIN = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.VECTOR3F);
    private static final TrackedData<Float> FACING = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.FLOAT);
    private static final TrackedData<Optional<UUID>> PARTNER = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.OPTIONAL_UUID);
    private static final TrackedData<Boolean> REVEALED = DataTracker.registerData(PendantPortalEntity.class, TrackedDataHandlerRegistry.BOOLEAN);

    private UUID linkId;
    private RegistryKey<World> exitDimension;
    private BlockPos exit;
    private float exitYaw;
    private final Map<UUID, Track> tracks = new HashMap<>();
    private long nextTicket;

    private record Track(Vec3d center, long tick) {}

    public PendantPortalEntity(EntityType<? extends PendantPortalEntity> type, World world) {
        super(type, world);
        exitDimension = world.getRegistryKey();
        noClip = true;
        setNoGravity(true);
        setInvulnerable(true);
    }

    static Vec3d tipFor(ServerPlayerEntity player) {
        return player.getPos().add(Vec3d.fromPolar(0, player.getYaw()).multiply(3.5));
    }

    static boolean launch(ServerPlayerEntity player, Hand hand, ServerWorld target, DestinationSearch.Landing landing) {
        ServerWorld world = player.getServerWorld();
        Vec3d forward = Vec3d.fromPolar(0, player.getYaw());
        BlockPos home = findHome(world, player.getPos(), forward);
        BlockPos spot = findOriginTip(world, player);
        if (home == null || spot == null) {
            return false;
        }
        Vec3d tip = Vec3d.ofBottomCenter(spot);

        float returnYaw = landing.towardPortal().asRotation();
        PendantPortalEntity portal = new PendantPortalEntity(world, tip, player.getYaw(), landing.feet(), returnYaw);
        PendantPortalEntity other = new PendantPortalEntity(target, Vec3d.ofBottomCenter(landing.portalTip()),
                returnYaw, home, player.getYaw());
        portal.exitDimension = target.getRegistryKey();
        other.exitDimension = world.getRegistryKey();
        portal.linkId = other.linkId = portal.getUuid();
        portal.dataTracker.set(PARTNER, Optional.of(other.getUuid()));
        other.dataTracker.set(PARTNER, Optional.of(portal.getUuid()));
        double side = (hand == Hand.MAIN_HAND) == (player.getMainArm() == Arm.RIGHT) ? 0.36 : -0.36;
        Vec3d origin = player.getEyePos().add(forward.multiply(0.65)).add(-forward.z * side, -0.33, forward.x * side);
        portal.dataTracker.set(ORIGIN, origin.subtract(tip).toVector3f());

        if (!world.spawnEntity(portal)) {
            return false;
        }
        if (!target.spawnEntity(other)) {
            portal.discard();
            return false;
        }
        PortalLinks.get(world).connect(portal.linkId, other.getUuid());
        TrianglePendantItem.releaseCore(player.getStackInHand(hand), portal.linkId);
        portal.playSound(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.3f, 1.1f);
        return true;
    }

    private PendantPortalEntity(ServerWorld world, Vec3d tip, float yaw, BlockPos exit, float otherYaw) {
        this(PendantTravel.PORTAL, world);
        setPosition(tip);
        setYaw(yaw);
        dataTracker.set(FACING, yaw);
        this.exit = exit;
        exitYaw = otherYaw + 180;
        dataTracker.set(OPENING, world.getTime() + FLIGHT_TICKS);
    }

    private static BlockPos findOriginTip(ServerWorld world, ServerPlayerEntity player) {
        Vec3d forward = Vec3d.fromPolar(0, player.getYaw());
        int baseY = groundLevel(world, player);
        BlockPos target = new BlockPos(MathHelper.floor(player.getX() + forward.x * 3.5), baseY,
                MathHelper.floor(player.getZ() + forward.z * 3.5));
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.iterateOutwards(target, 2, 0, 2)) {
            int dx = pos.getX() - target.getX();
            int dz = pos.getZ() - target.getZ();
            double distance = dx * dx + dz * dz;
            if (distance >= bestDistance) {
                continue;
            }
            BlockPos tip = pos.toImmutable();
            if (!validOriginTip(world, player, tip)) {
                continue;
            }
            best = tip;
            bestDistance = distance;
        }
        return best;
    }

    private static boolean validOriginTip(ServerWorld world, ServerPlayerEntity player, BlockPos tip) {
        Vec3d feet = Vec3d.ofBottomCenter(tip);
        Vec3d center = feet.add(0, HEIGHT / 2, 0);
        if (!world.getWorldBorder().contains(center.x, center.z)
                || !DestinationSearch.portalAnchor(world, tip)
                || !DestinationSearch.portalFits(world, feet, player.getYaw(), null)
                || !world.isSpaceEmpty(player, Box.of(feet.add(0, 0.95, 0), 0.85, 1.86, 0.85))
                || !clearPath(world, player.getPos(), tip)) {
            return false;
        }
        var ray = new RaycastContext(player.getEyePos(), center, RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE, player);
        return world.raycast(ray).getType() == HitResult.Type.MISS;
    }

    private static int groundLevel(ServerWorld world, ServerPlayerEntity player) {
        int x = MathHelper.floor(player.getX());
        int z = MathHelper.floor(player.getZ());
        int start = MathHelper.floor(player.getY());
        for (int y = start; y >= start - 3; y--) {
            if (DestinationSearch.portalAnchor(world, new BlockPos(x, y, z))) {
                return y;
            }
        }
        return start;
    }

    private static boolean clearPath(ServerWorld world, Vec3d from, BlockPos tip) {
        Vec3d to = Vec3d.ofBottomCenter(tip);
        double distance = Math.hypot(to.x - from.x, to.z - from.z);
        int steps = Math.max(1, MathHelper.ceil(distance * 2));
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            double x = i == steps ? to.x : from.x + (to.x - from.x) * t;
            double z = i == steps ? to.z : from.z + (to.z - from.z) * t;
            int bx = MathHelper.floor(x);
            int bz = MathHelper.floor(z);
            if (!DestinationSearch.clear(world, pos.set(bx, tip.getY(), bz))
                    || !DestinationSearch.clear(world, pos.set(bx, tip.getY() + 1, bz))
                    || !DestinationSearch.solidFloor(world, pos.set(bx, tip.getY() - 1, bz))) {
                return false;
            }
        }
        return true;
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
        dataTracker.startTracking(FACING, 0f);
        dataTracker.startTracking(PARTNER, Optional.empty());
        dataTracker.startTracking(REVEALED, false);
    }

    public Vector3f origin() {
        return dataTracker.get(ORIGIN);
    }

    public float facing() {
        return dataTracker.get(FACING);
    }

    public UUID partner() {
        return dataTracker.get(PARTNER).orElse(null);
    }

    public boolean revealed() {
        return dataTracker.get(REVEALED);
    }

    void hideMask() {
        dataTracker.set(REVEALED, true);
    }

    void reveal(ServerWorld world) {
        PortalLinks.get(world).reveal(world, linkId);
    }

    BlockPos exit() {
        return exit;
    }

    ServerWorld exitWorld() {
        return getWorld().getServer().getWorld(exitDimension);
    }

    UUID partnerId(ServerWorld world) {
        PortalLinks.Link link = PortalLinks.get(world).find(linkId);
        if (link == null) {
            return null;
        }
        return getUuid().equals(linkId) ? link.destination() : linkId;
    }

    public long openingAge() {
        return getWorld().getTime() - dataTracker.get(OPENING);
    }

    public long closingAge() {
        long start = dataTracker.get(CLOSING);
        return start < 0 ? -1 : getWorld().getTime() - start;
    }

    void beginClosing() {
        PortalViewStream.stop(getUuid());
        tracks.clear();
        dataTracker.set(CLOSING, getWorld().getTime());
        playSound(SoundEvents.BLOCK_BEACON_DEACTIVATE, 0.7f, 1.5f);
    }

    void onLoad(ServerWorld world) {
        tracks.clear();
        nextTicket = 0;
        PortalLinks.Link link = PortalLinks.get(world).find(linkId);
        if (link != null) {
            dataTracker.set(PARTNER, Optional.of(getUuid().equals(linkId) ? link.destination() : linkId));
            dataTracker.set(REVEALED, link.revealed());
        } else {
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
            playSound(PendantTravel.PORTAL_OPEN, 0.85f, 1.0f);
        }
        ServerWorld target = exitWorld();
        if (target == null) {
            return;
        }
        long now = world.getTime();
        List<ServerPlayerEntity> players = target == world ? world.getPlayers() : List.copyOf(world.getPlayers());
        for (ServerPlayerEntity player : players) {
            if (!player.isAlive() || player.isDisconnected() || player.isSpectator() || player.hasVehicle()
                    || player.isSleeping() || player.squaredDistanceTo(this) > 64) {
                continue;
            }
            if (now >= nextTicket) {
                target.getChunkManager().addTicket(APPROACH, new ChunkPos(exit), 2, getUuid());
                nextTicket = now + 20;
            }
            UUID id = player.getUuid();
            Vec3d current = player.getBoundingBox().getCenter();
            Track previous = tracks.put(id, new Track(current, now));
            if (open < EXPAND_TICKS || previous == null || previous.tick != now - 1 || !crosses(previous.center, current)) {
                continue;
            }
            UUID partner = origin ? link.destination() : linkId;
            PendantPortalEntity other = target.getEntity(partner) instanceof PendantPortalEntity portal ? portal : null;
            if (PortalPassage.travel(target, player, this, other, exitYaw)) {
                tracks.remove(id);
                if (other != null) {
                    other.tracks.put(id, new Track(player.getBoundingBox().getCenter(), target.getTime()));
                }
            } else {
                player.sendMessage(Text.translatable("message.sparkle-craft.pendant.unsafe"), true);
            }
        }
        tracks.values().removeIf(track -> track.tick != now);
    }

    public double signedDistance(Vec3d point) {
        double angle = Math.toRadians(facing());
        return (point.z - getZ()) * Math.cos(angle) - (point.x - getX()) * Math.sin(angle);
    }

    public boolean crosses(Vec3d from, Vec3d to) {
        double before = signedDistance(from);
        double after = signedDistance(to);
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
            if (nbt.contains("ExitDimension")) {
                exitDimension = RegistryKey.of(RegistryKeys.WORLD, new Identifier(nbt.getString("ExitDimension")));
            }
            exit = BlockPos.fromLong(nbt.getLong("Exit"));
            exitYaw = nbt.getFloat("ExitYaw");
            dataTracker.set(FACING, getYaw());
            dataTracker.set(OPENING, nbt.getLong("Opened"));
        }
    }

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
        if (exit != null) {
            nbt.putUuid("Link", linkId);
            nbt.putString("ExitDimension", exitDimension.getValue().toString());
            nbt.putLong("Exit", exit.asLong());
            nbt.putFloat("ExitYaw", exitYaw);
            nbt.putLong("Opened", dataTracker.get(OPENING));
        }
    }
}
