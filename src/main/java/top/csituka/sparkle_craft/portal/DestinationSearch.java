package top.csituka.sparkle_craft.portal;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Heightmap;
import net.minecraft.world.StructurePresence;
import net.minecraft.world.biome.source.BiomeCoords;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.gen.chunk.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.gen.chunk.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.gen.chunk.placement.StructurePlacement;
import net.minecraft.world.gen.structure.Structure;
import top.csituka.sparkle_craft.portal.PendantTravel.Destination;

import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

final class DestinationSearch {
    private static final ChunkTicketType<Integer> TICKET =
            ChunkTicketType.create("sparkle_craft_pendant", Integer::compare, 1200);
    private final ServerWorld world;
    private final Destination destination;
    private final int ticketId;
    private final Iterator<ChunkPos> candidates;
    private final Structure structure;
    private final List<StructurePlacement> placements;
    private final int[] sampleHeights;
    private final int ceiling;
    private ChunkPos loading;
    private Iterator<BlockPos> columns;
    private BlockBox bounds;
    private int attempts;

    DestinationSearch(ServerWorld world, BlockPos origin, Destination destination, int ticketId) {
        this.world = world;
        this.destination = destination;
        this.ticketId = ticketId;
        ceiling = world.getDimension().hasCeiling()
                ? world.getBottomY() + world.getLogicalHeight() - 2 : world.getTopY() - 2;
        sampleHeights = MathHelper.stream(MathHelper.clamp(origin.getY(), world.getBottomY(), ceiling),
                world.getBottomY(), ceiling, 40).toArray();
        ChunkPos center = new ChunkPos(origin);
        if (destination.structure()) {
            var registry = world.getRegistryManager().get(RegistryKeys.STRUCTURE);
            structure = registry.getOrEmpty(destination.id()).orElseThrow();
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

    private static Stream<BlockPos.Mutable> spiral(int radius) {
        return StreamSupport.stream(BlockPos.iterateInSquare(BlockPos.ORIGIN, radius,
                Direction.EAST, Direction.SOUTH).spliterator(), false);
    }

    boolean exhausted() {
        return loading == null && (attempts >= 8 || !candidates.hasNext());
    }

    BlockPos tick() {
        if (loading != null) {
            if (world.getChunkManager().getWorldChunk(loading.x, loading.z) == null) {
                return null;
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
                if (!hasBiome(candidate)) {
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
            BlockPos center = bounds == null ? loading.getCenterAtY(0) : bounds.getCenter();
            columns = BlockPos.iterateOutwards(center, 15, 0, 15).iterator();
            world.getChunkManager().addTicket(TICKET, loading, 1, ticketId);
            break;
        }
        return null;
    }

    private boolean hasBiome(ChunkPos chunk) {
        int x = BiomeCoords.fromBlock(chunk.getCenterX());
        int z = BiomeCoords.fromBlock(chunk.getCenterZ());
        for (int y : sampleHeights) {
            if (world.getGeneratorStoredBiome(x, BiomeCoords.fromBlock(y), z).matchesId(destination.id())) {
                return true;
            }
        }
        return false;
    }

    private BlockPos findLanding() {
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
                    && world.getBlockState(feet.set(x, surface - 1, z)).isOf(Blocks.WATER)
                    && safe(feet.setY(surface))) {
                return feet.toImmutable();
            }
            for (int y = Math.min(surface, top); y >= bottom; y--) {
                feet.set(x, y, z);
                if (safe(feet)) {
                    return feet.toImmutable();
                }
            }
        }
        release();
        return null;
    }

    private boolean clear(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        return state.isAir() || state.isOf(Blocks.GRASS) || state.isOf(Blocks.TALL_GRASS)
                || state.isOf(Blocks.SNOW) && state.getCollisionShape(world, pos).isEmpty();
    }

    boolean safe(BlockPos feet) {
        if (!clear(feet) || !clear(feet.up()) || !world.getWorldBorder().contains(feet)) {
            return false;
        }
        BlockPos floor = feet.down();
        BlockState ground = world.getBlockState(floor);
        if (!ground.isOf(Blocks.WATER) && !ground.isOf(Blocks.SOUL_SAND)
                && (!ground.isSideSolidFullSquare(world, floor, Direction.UP)
                || !ground.getFluidState().isEmpty() || ground.isOf(Blocks.MAGMA_BLOCK)
                || ground.isOf(Blocks.POWDER_SNOW) || ground.isOf(Blocks.CACTUS)
                || ground.isOf(Blocks.CAMPFIRE) || ground.isOf(Blocks.SOUL_CAMPFIRE))) {
            return false;
        }
        return structure != null || world.getBiome(feet).matchesId(destination.id());
    }

    void release() {
        if (loading != null) {
            world.getChunkManager().removeTicket(TICKET, loading, 1, ticketId);
            loading = null;
        }
    }
}
