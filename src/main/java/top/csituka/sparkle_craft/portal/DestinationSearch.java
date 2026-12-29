package top.csituka.sparkle_craft.portal;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.StructurePresence;
import net.minecraft.world.biome.source.BiomeCoords;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.gen.chunk.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.gen.chunk.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.gen.chunk.placement.StructurePlacement;
import net.minecraft.world.gen.structure.Structure;
import top.csituka.sparkle_craft.portal.PendantTravel.Destination;
import top.csituka.sparkle_craft.portal.PendantTravel.Place;

import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

final class DestinationSearch {
    record Landing(BlockPos feet, Direction towardPortal) {
        boolean hasPassage(ServerWorld world) {
            BlockPos tip = portalTip();
            return safe(world, feet.offset(towardPortal)) && safe(world, tip)
                    && safe(world, feet.offset(towardPortal, 3)) && portalAnchor(world, tip);
        }

        BlockPos portalTip() {
            return feet.offset(towardPortal, 2);
        }
    }

    private static final ChunkTicketType<Integer> TICKET =
            ChunkTicketType.create("sparkle_craft_pendant", Integer::compare, 1200);
    private final ServerWorld world;
    private final boolean crossDimension;
    private final Vec3d originTip;
    private final Direction preferredDirection;
    private final Destination destination;
    private final int ticketId;
    private final Iterator<ChunkPos> candidates;
    private final Structure structure;
    private final List<StructurePlacement> placements;
    private final int[] sampleHeights;
    private final int ceiling;
    private ChunkPos loading;
    private Iterator<BlockPos> columns;
    private Landing fallback;
    private BlockBox bounds;
    private int attempts;

    DestinationSearch(ServerPlayerEntity player, ServerWorld world, Destination destination) {
        this.world = world;
        crossDimension = world != player.getServerWorld();
        double scale = DimensionType.getCoordinateScaleFactor(player.getWorld().getDimension(), world.getDimension());
        BlockPos origin = crossDimension
                ? world.getWorldBorder().clamp(player.getX() * scale, player.getY(), player.getZ() * scale)
                : player.getBlockPos();
        originTip = PendantPortalEntity.tipFor(player);
        preferredDirection = Direction.fromRotation(player.getYaw()).getOpposite();
        this.destination = destination;
        ticketId = player.getId();
        ceiling = PendantWaypoint.maxFeetY(world);
        sampleHeights = MathHelper.stream(MathHelper.clamp(origin.getY(), world.getBottomY(), ceiling),
                world.getBottomY(), ceiling, 40).toArray();
        ChunkPos center = new ChunkPos(origin);
        if (destination instanceof PendantWaypoint point) {
            structure = null;
            placements = List.of();
            candidates = List.of(new ChunkPos(point.pos())).iterator();
        } else if (destination instanceof Place place && place.structure()) {
            var registry = world.getRegistryManager().get(RegistryKeys.STRUCTURE);
            structure = registry.getOrEmpty(place.id()).orElseThrow();
            var calculator = world.getChunkManager().getStructurePlacementCalculator();
            placements = calculator.getPlacements(registry.getEntry(structure));
            Stream<ChunkPos> positions = Stream.empty();
            for (var placement : placements) {
                if (placement instanceof ConcentricRingsStructurePlacement rings) {
                    var starts = calculator.getPlacementPositions(rings);
                    if (starts != null) {
                        positions = Stream.concat(positions, starts.stream()
                                .sorted(Comparator.comparingInt(center::getChebyshevDistance)));
                    }
                } else if (placement instanceof RandomSpreadStructurePlacement spread) {
                    positions = Stream.concat(positions, spiral(64).map(offset ->
                            spread.getStartChunk(calculator.getStructureSeed(),
                                    center.x + offset.getX() * spread.getSpacing(),
                                    center.z + offset.getZ() * spread.getSpacing())));
                } else {
                    positions = Stream.concat(positions, spiral(128).map(offset ->
                            new ChunkPos(center.x + offset.getX(), center.z + offset.getZ())));
                }
            }
            candidates = positions.iterator();
        } else {
            structure = null;
            placements = List.of();
            candidates = spiral(128).map(offset -> new ChunkPos(center.x + offset.getX() * 3,
                    center.z + offset.getZ() * 3)).iterator();
        }
    }

    ServerWorld world() {
        return world;
    }

    private static Stream<BlockPos.Mutable> spiral(int radius) {
        return StreamSupport.stream(BlockPos.iterateInSquare(BlockPos.ORIGIN, radius,
                Direction.EAST, Direction.SOUTH).spliterator(), false);
    }

    boolean exhausted() {
        return loading == null && (attempts >= 8 || !candidates.hasNext());
    }

    boolean isWaypoint() {
        return destination instanceof PendantWaypoint;
    }

    private int ticketRadius() {
        return isWaypoint() ? 2 : 1;
    }

    private boolean chunksReady() {
        int radius = ticketRadius() - 1;
        for (int x = loading.x - radius; x <= loading.x + radius; x++) {
            for (int z = loading.z - radius; z <= loading.z + radius; z++) {
                if (world.getChunkManager().getWorldChunk(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    Landing tick() {
        if (loading != null) {
            if (!chunksReady()) {
                return null;
            }
            if (destination instanceof PendantWaypoint point) {
                Landing landing = checkLanding(point.pos());
                if (landing == null) {
                    release();
                }
                return landing;
            }
            return findLanding();
        }

        long deadline = System.nanoTime() + 1_500_000L;
        while (!exhausted() && System.nanoTime() < deadline) {
            ChunkPos candidate = candidates.next();
            if (!world.getWorldBorder().contains(candidate)) {
                continue;
            }
            if (structure == null) {
                if (destination instanceof Place place && !hasBiome(candidate, place)) {
                    continue;
                }
            } else {
                var calculator = world.getChunkManager().getStructurePlacementCalculator();
                int x = candidate.x;
                int z = candidate.z;
                if (placements.stream().noneMatch(placement -> placement.shouldGenerate(calculator, x, z))) {
                    continue;
                }
                var presence = world.getStructureAccessor().getStructurePresence(candidate, structure, false);
                if (presence == StructurePresence.START_NOT_PRESENT) {
                    continue;
                }
                var start = world.getChunk(candidate.x, candidate.z, ChunkStatus.STRUCTURE_STARTS)
                        .getStructureStart(structure);
                if (start == null || !start.hasChildren()) {
                    return null;
                }
                bounds = start.getBoundingBox();
                candidate = new ChunkPos(bounds.getCenter());
            }

            attempts++;
            loading = candidate;
            fallback = null;
            if (!isWaypoint()) {
                BlockPos center = bounds == null ? loading.getCenterAtY(0) : bounds.getCenter();
                columns = BlockPos.iterateOutwards(center, 15, 0, 15).iterator();
            }
            world.getChunkManager().addTicket(TICKET, loading, ticketRadius(), ticketId);
            break;
        }
        return null;
    }

    private boolean hasBiome(ChunkPos chunk, Place place) {
        int x = BiomeCoords.fromBlock(chunk.getCenterX());
        int z = BiomeCoords.fromBlock(chunk.getCenterZ());
        for (int y : sampleHeights) {
            if (world.getGeneratorStoredBiome(x, BiomeCoords.fromBlock(y), z).matchesId(place.id())) {
                return true;
            }
        }
        return false;
    }

    private Landing findLanding() {
        int bottom = world.getBottomY() + 1;
        int top = ceiling;
        if (bounds != null) {
            bottom = Math.max(bottom, bounds.getMinY() - 3);
            top = Math.min(top, bounds.getMaxY() + 4);
        }
        BlockPos.Mutable feet = new BlockPos.Mutable();
        long deadline = System.nanoTime() + 1_500_000L;
        while (columns.hasNext()) {
            if (System.nanoTime() >= deadline) {
                return null;
            }
            BlockPos column = columns.next();
            int x = column.getX();
            int z = column.getZ();
            if (x < loading.getStartX() || x > loading.getEndX() || z < loading.getStartZ() || z > loading.getEndZ()) {
                continue;
            }
            int surface = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (bounds != null && surface > top && surface <= ceiling && surface - top <= 40
                    && world.getBlockState(feet.set(x, surface - 1, z)).isOf(Blocks.WATER)) {
                Landing landing = checkLanding(feet.setY(surface));
                if (landing != null) {
                    return landing;
                }
            }
            for (int y = Math.min(surface, top); y >= bottom; y--) {
                Landing landing = checkLanding(feet.set(x, y, z));
                if (landing != null) {
                    return landing;
                }
            }
        }
        if (fallback == null) {
            release();
        }
        return fallback;
    }

    static boolean tooClose(BlockPos feet, Vec3d tip) {
        return tip.squaredDistanceTo(Vec3d.ofBottomCenter(feet)) < 12 * 12;
    }

    private boolean validExit(BlockPos feet, Vec3d tip) {
        return (crossDimension || !tooClose(feet, tip)) && safe(world, feet) && (!(destination instanceof Place place)
                || place.structure() || world.getBiome(feet).matchesId(place.id()));
    }

    boolean stillValid(Landing landing, Vec3d tip) {
        return validExit(landing.feet(), tip) && landing.hasPassage(world) && (!isWaypoint() || fitsTriangle(landing));
    }

    private Landing checkLanding(BlockPos feet) {
        if (!validExit(feet, originTip)) {
            return null;
        }
        Direction direction = preferredDirection;
        for (int i = 0; i < 4; i++, direction = direction.rotateYClockwise()) {
            BlockPos farSide = feet.offset(direction, 3);
            Landing landing = new Landing(feet.toImmutable(), direction);
            if ((!isWaypoint() && !loading.equals(new ChunkPos(farSide))) || !landing.hasPassage(world)) {
                continue;
            }
            if (fitsTriangle(landing)) {
                return landing;
            }
            if (!isWaypoint() && fallback == null) {
                fallback = landing;
            }
        }
        return null;
    }

    private boolean fitsTriangle(Landing landing) {
        BlockPos tip = landing.portalTip();
        return (isWaypoint() || loading.equals(new ChunkPos(tip))) && portalAnchor(world, tip)
                && portalFits(world, Vec3d.ofBottomCenter(tip), landing.towardPortal().asRotation(), isWaypoint() ? null : loading);
    }

    static boolean portalFits(ServerWorld world, Vec3d tip, float yaw, ChunkPos only) {
        double halfWidth = PendantPortalEntity.WIDTH / 2.0;
        double height = PendantPortalEntity.HEIGHT;
        double angle = Math.toRadians(yaw);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double spread = (Math.abs(cos) + Math.abs(sin)) * 0.5;
        double margin = halfWidth + 1.5;
        int minX = MathHelper.floor(tip.x - margin);
        int maxX = MathHelper.floor(tip.x + margin);
        int minZ = MathHelper.floor(tip.z - margin);
        int maxZ = MathHelper.floor(tip.z + margin);
        int minY = MathHelper.floor(tip.y);
        int maxY = MathHelper.floor(tip.y + height - 1e-6);
        for (int y = minY; y <= maxY; y++) {
            double top = Math.min(y + 1 - tip.y, height);
            if (top <= 0) {
                continue;
            }
            double reach = top * halfWidth / height;
            for (int x = minX; x <= maxX; x++) {
                double dx = x + 0.5 - tip.x;
                for (int z = minZ; z <= maxZ; z++) {
                    double dz = z + 0.5 - tip.z;
                    double side = dx * cos + dz * sin;
                    double depth = -dx * sin + dz * cos;
                    if (Math.abs(depth) >= spread || Math.abs(side) >= reach + spread) {
                        continue;
                    }
                    BlockPos pos = new BlockPos(x, y, z);
                    if (only != null && !only.equals(new ChunkPos(pos))) {
                        return false;
                    }
                    if (!world.isInBuildLimit(pos) || !world.getWorldBorder().contains(pos) || !clear(world, pos)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    static boolean portalAnchor(ServerWorld world, BlockPos tip) {
        return clear(world, tip) && solidFloor(world, tip.down());
    }

    static boolean solidFloor(ServerWorld world, BlockPos floor) {
        BlockState ground = world.getBlockState(floor);
        return ground.isSideSolidFullSquare(world, floor, Direction.UP)
                && ground.getFluidState().isEmpty() && !ground.isOf(Blocks.MAGMA_BLOCK)
                && !ground.isOf(Blocks.POWDER_SNOW) && !ground.isOf(Blocks.CACTUS)
                && !ground.isOf(Blocks.CAMPFIRE) && !ground.isOf(Blocks.SOUL_CAMPFIRE);
    }

    static boolean clear(ServerWorld world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        return state.isAir() || state.isOf(Blocks.GRASS) || state.isOf(Blocks.TALL_GRASS)
                || state.isOf(Blocks.SNOW) && state.getCollisionShape(world, pos).isEmpty();
    }

    static boolean safePassage(ServerWorld world, BlockPos feet) {
        if (world.getBlockState(feet).isOf(Blocks.WATER)) {
            return safe(world, feet.up());
        }
        if (!clear(world, feet) || !clear(world, feet.up())) {
            return false;
        }
        for (int drop = 0; drop < 3 && clear(world, feet.down()); drop++) {
            feet = feet.down();
        }
        return safe(world, feet);
    }

    static boolean safe(ServerWorld world, BlockPos feet) {
        if (!world.getWorldBorder().contains(feet) || !clear(world, feet) || !clear(world, feet.up())) {
            return false;
        }
        BlockPos floor = feet.down();
        BlockState ground = world.getBlockState(floor);
        return ground.isOf(Blocks.WATER) || ground.isOf(Blocks.SOUL_SAND) || solidFloor(world, floor);
    }

    void release() {
        if (loading != null) {
            world.getChunkManager().removeTicket(TICKET, loading, ticketRadius(), ticketId);
            loading = null;
        }
    }
}
