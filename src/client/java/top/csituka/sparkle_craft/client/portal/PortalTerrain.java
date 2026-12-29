package top.csituka.sparkle_craft.client.portal;

import com.mojang.blaze3d.systems.VertexSorter;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.block.BlockModelRenderer;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;
import org.joml.FrustumIntersection;
import org.joml.Vector3f;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static top.csituka.sparkle_craft.portal.PortalViewStream.COLUMN_COUNT;
import static top.csituka.sparkle_craft.portal.PortalViewStream.MAX_VIEWS;
import static top.csituka.sparkle_craft.portal.PortalViewStream.RADIUS;
import static top.csituka.sparkle_craft.portal.PortalViewStream.SIDE;

final class PortalTerrain implements AutoCloseable {
    static final float RANGE = RADIUS * 16 - 5;
    private static final int BATCH_SIZE = 32;
    private static final ArrayDeque<Builder> FREE = new ArrayDeque<>();
    private static final BufferBuilder INDICES = new BufferBuilder(8192);
    private static int allocated;

    enum Layer { SOLID, CUTOUT, TRANSLUCENT }
    record Mesh(Layer layer, Vector3f offset, VertexBuffer vertices, BufferBuilder.TransparentSortingData sorting,
                Vector3f sortedAt) {
        boolean sort(Vector3f eye) {
            if (sorting == null || sortedAt.distanceSquared(eye) < 1) {
                return false;
            }
            INDICES.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR_TEXTURE_LIGHT_NORMAL);
            INDICES.beginSortedIndexBuffer(sorting);
            INDICES.setSorter(VertexSorter.byDistance(eye.x - offset.x, eye.y - offset.y, eye.z - offset.z));
            vertices.bind();
            vertices.upload(INDICES.end());
            sortedAt.set(eye);
            return true;
        }
    }

    private final Map<Integer, List<Mesh>> sections = new HashMap<>();
    private final BitSet dirty = new BitSet();
    private int total;
    private boolean building;
    private int cursor;
    private volatile boolean closed;
    private boolean failed;

    void changed(PortalRegion region, int index, int changes) {
        total = COLUMN_COUNT * region.height;
        int x = index % SIDE;
        int z = index / SIDE;
        int adjacent = changes | changes << 1 | changes >> 1;
        for (int row = Math.max(0, z - 1); row <= Math.min(SIDE - 1, z + 1); row++) {
            for (int col = Math.max(0, x - 1); col <= Math.min(SIDE - 1, x + 1); col++) {
                if (!region.hasNeighbors(col, row)) {
                    continue;
                }
                for (int y = 0; y < region.height; y++) {
                    if ((adjacent & 1 << y) != 0) {
                        dirty.set(y * COLUMN_COUNT + row * SIDE + col);
                    }
                }
            }
        }
    }

    boolean ready() {
        return !closed && !failed && total > 0 && sections.size() == total;
    }

    boolean failed() {
        return failed;
    }

    void advance(PortalRegion region) {
        if (closed || failed || building || dirty.isEmpty()) {
            return;
        }
        if (FREE.isEmpty()) {
            if (allocated >= MAX_VIEWS) {
                return;
            }
            FREE.add(new Builder());
            allocated++;
        }
        Builder builder = FREE.removeFirst();
        int[] batch = IntStream.range(0, total).map(i -> (i + cursor) % total)
                .filter(dirty::get).limit(BATCH_SIZE).toArray();
        cursor = (batch[batch.length - 1] + 1) % total;
        for (int index : batch) {
            dirty.clear(index);
        }
        building = true;
        MinecraftClient client = MinecraftClient.getInstance();
        PortalRegion snapshot = region.snapshot();
        BlockRenderManager manager = client.getBlockRenderManager();
        CompletableFuture.runAsync(() -> {
            BlockModelRenderer.enableBrightnessCache();
            try {
                for (int index : batch) {
                    if (closed) {
                        return;
                    }
                    builder.build(snapshot, manager, index);
                }
            } finally {
                BlockModelRenderer.disableBrightnessCache();
            }
        }, Util.getMainWorkerExecutor()).whenCompleteAsync((unused, error) -> {
            try {
                if (!closed) {
                    if (error != null) {
                        failed = true;
                        sparkle_craft.LOGGER.error("Could not build portal terrain", error);
                    } else {
                        upload(builder, batch);
                    }
                }
            } catch (RuntimeException e) {
                failed = true;
                sparkle_craft.LOGGER.error("Could not upload portal terrain", e);
            } finally {
                builder.reset();
                FREE.addLast(builder);
                building = false;
            }
        }, client);
    }

    private void upload(Builder builder, int[] batch) {
        try {
            for (int index : batch) {
                List<Mesh> old = sections.put(index, new ArrayList<>());
                if (old != null) {
                    release(old);
                }
            }
            while (!builder.buffers.isEmpty()) {
                Pending pending = builder.buffers.removeFirst();
                VertexBuffer buffer;
                try {
                    buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                    sections.get(pending.index).add(new Mesh(pending.layer, pending.offset, buffer, pending.sorting,
                            pending.sorting == null ? null : new Vector3f()));
                    buffer.bind();
                } catch (RuntimeException error) {
                    pending.data.release();
                    throw error;
                }
                buffer.upload(pending.data);
            }
        } finally {
            VertexBuffer.unbind();
        }
    }

    List<Mesh> visible(FrustumIntersection frustum, Vector3f eye) {
        List<Mesh> result = new ArrayList<>();
        for (List<Mesh> section : sections.values()) {
            for (Mesh mesh : section) {
                Vector3f p = mesh.offset();
                if (frustum.testAab(p.x, p.y, p.z, p.x + 16, p.y + 16, p.z + 16)) {
                    result.add(mesh);
                }
            }
        }
        result.sort(Comparator.comparing(Mesh::layer).thenComparingDouble(mesh -> {
            Vector3f p = mesh.offset();
            float distance = eye.distanceSquared(p.x + 8, p.y + 8, p.z + 8);
            return mesh.layer == Layer.TRANSLUCENT ? -distance : distance;
        }));
        int budget = 6;
        for (int i = result.size() - 1; i >= 0 && budget > 0; i--) {
            Mesh mesh = result.get(i);
            if (mesh.layer != Layer.TRANSLUCENT) {
                break;
            }
            if (mesh.sort(eye)) {
                budget--;
            }
        }
        return result;
    }

    private static void release(List<Mesh> meshes) {
        for (Mesh mesh : meshes) {
            mesh.vertices.close();
        }
    }

    @Override
    public void close() {
        closed = true;
        sections.values().forEach(PortalTerrain::release);
        sections.clear();
    }

    private record Pending(int index, Layer layer, Vector3f offset, BufferBuilder.BuiltBuffer data,
                           BufferBuilder.TransparentSortingData sorting) {}

    private static final class Builder {
        private static final Direction[] SIDES = Direction.values();
        private final BufferBuilder[] layers = {new BufferBuilder(131072), new BufferBuilder(32768), new BufferBuilder(32768)};
        private final ArrayDeque<Pending> buffers = new ArrayDeque<>();
        private final Random random = Random.create();
        private final BlockPos.Mutable neighbor = new BlockPos.Mutable();

        private BufferBuilder buffer(RenderLayer renderLayer) {
            Layer layer = renderLayer == RenderLayer.getTranslucent() || renderLayer == RenderLayer.getTripwire()
                    ? Layer.TRANSLUCENT : renderLayer == RenderLayer.getCutout() ? Layer.CUTOUT : Layer.SOLID;
            BufferBuilder builder = layers[layer.ordinal()];
            if (!builder.isBuilding()) {
                builder.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR_TEXTURE_LIGHT_NORMAL);
            }
            return builder;
        }

        private void build(PortalRegion region, BlockRenderManager manager, int index) {
            int column = index % COLUMN_COUNT;
            int row = index / COLUMN_COUNT;
            var section = region.columns[column].sections()[row].states();
            if (section.isEmpty()) {
                return;
            }
            int x = (region.minX + column % SIDE) << 4;
            int y = (region.minY + row) << 4;
            int z = (region.minZ + column / SIDE) << 4;
            Vector3f offset = new Vector3f((float) (x - region.center.x), (float) (y - region.center.y),
                    (float) (z - region.center.z));
            if (offset.distanceSquared(-8, -8, -8) > (RANGE + 14) * (RANGE + 14)) {
                return;
            }
            MatrixStack matrices = new MatrixStack();
            for (BlockPos pos : BlockPos.iterate(x, y, z, x + 15, y + 15, z + 15)) {
                BlockState state = section.getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
                if (state.isAir() || enclosed(region, pos, state)) {
                    continue;
                }
                var fluid = state.getFluidState();
                if (!fluid.isEmpty()) {
                    manager.renderFluid(pos, region, buffer(RenderLayers.getFluidLayer(fluid)), state, fluid);
                }
                if (state.getRenderType() == BlockRenderType.MODEL) {
                    matrices.push();
                    matrices.translate(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
                    manager.renderBlock(state, pos, region, matrices, buffer(RenderLayers.getBlockLayer(state)), true, random);
                    matrices.pop();
                }
            }
            for (Layer layer : Layer.values()) {
                BufferBuilder builder = layers[layer.ordinal()];
                if (!builder.isBuilding()) {
                    continue;
                }
                BufferBuilder.TransparentSortingData sorting = null;
                if (layer == Layer.TRANSLUCENT && !builder.isBatchEmpty()) {
                    builder.setSorter(VertexSorter.byDistance(-offset.x, -offset.y, -offset.z));
                    sorting = builder.getSortingData();
                }
                BufferBuilder.BuiltBuffer data = builder.endNullable();
                if (data != null) {
                    buffers.addLast(new Pending(index, layer, offset, data, sorting));
                }
            }
        }

        private boolean enclosed(PortalRegion region, BlockPos pos, BlockState state) {
            if (!state.isOpaqueFullCube(region, pos)) {
                return false;
            }
            for (Direction side : SIDES) {
                neighbor.set(pos, side);
                if (!region.getBlockState(neighbor).isOpaqueFullCube(region, neighbor)) {
                    return false;
                }
            }
            return true;
        }

        private void reset() {
            for (Pending buffer : buffers) {
                buffer.data.release();
            }
            buffers.clear();
            for (BufferBuilder builder : layers) {
                if (builder.isBuilding()) {
                    builder.end().release();
                }
            }
        }
    }
}
