package top.csituka.sparkle_craft.client.portal;

import io.netty.buffer.Unpooled;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.BiomeColorCache;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.fluid.FluidState;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockRenderView;
import net.minecraft.world.LightType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.ColorResolver;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.chunk.ChunkNibbleArray;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.light.ChunkLightingView;
import net.minecraft.world.chunk.light.LightingProvider;
import top.csituka.sparkle_craft.portal.PendantPortalEntity;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

import static top.csituka.sparkle_craft.portal.PortalViewStream.COLUMN_COUNT;
import static top.csituka.sparkle_craft.portal.PortalViewStream.RADIUS;
import static top.csituka.sparkle_craft.portal.PortalViewStream.SIDE;

final class PortalRegion implements BlockRenderView {
    record Section(ChunkSection states, ChunkNibbleArray sky, ChunkNibbleArray block, byte[] encoded) {}
    record Column(Section[] sections, short[] top, Map<BlockPos, BlockEntity> entities) {}

    final ClientWorld world;
    final Vec3d center;
    final float yaw;
    final int minX;
    final int minY;
    final int minZ;
    final int height;
    final Column[] columns;
    private final BlockPos exit;
    private final BiomeAccess biomes;
    private final Map<ColorResolver, BiomeColorCache> colors = new IdentityHashMap<>();
    private final int blend;
    private final Light sky;
    private final Light block;

    PortalRegion(ClientWorld world, BlockPos exit, Vec3d tip, float yaw) {
        this(world, exit, tip.add(0, PendantPortalEntity.HEIGHT * 2 / 3, 0), yaw, new Column[COLUMN_COUNT],
                MinecraftClient.getInstance().options.getBiomeBlendRadius().getValue(), biomeAccess(world));
    }

    private static BiomeAccess biomeAccess(ClientWorld world) {
        ClientWorld live = MinecraftClient.getInstance().world;
        return (live != null && live.getRegistryKey() == world.getRegistryKey() ? live : world).getBiomeAccess();
    }

    private PortalRegion(ClientWorld world, BlockPos exit, Vec3d center, float yaw, Column[] columns, int blend,
                         BiomeAccess access) {
        this.world = world;
        this.exit = exit;
        this.center = center;
        this.yaw = yaw;
        minX = (exit.getX() >> 4) - RADIUS;
        minY = Math.max(world.getBottomSectionCoord(), (exit.getY() >> 4) - RADIUS);
        minZ = (exit.getZ() >> 4) - RADIUS;
        height = Math.min(world.getTopSectionCoord(), (exit.getY() >> 4) + RADIUS + 1) - minY;
        this.columns = columns;
        biomes = access.withSource(this::biomeAt);
        this.blend = blend;
        sky = new Light(LightType.SKY);
        block = new Light(LightType.BLOCK);
    }

    PortalRegion snapshot() {
        return new PortalRegion(world, exit, center, yaw, columns.clone(), blend, biomes);
    }

    boolean hasNeighbors(int x, int z) {
        for (int row = Math.max(0, z - 1); row <= Math.min(SIDE - 1, z + 1); row++) {
            for (int col = Math.max(0, x - 1); col <= Math.min(SIDE - 1, x + 1); col++) {
                if (columns[row * SIDE + col] == null) {
                    return false;
                }
            }
        }
        return true;
    }

    boolean loaded(int chunkX, int chunkZ) {
        int x = chunkX - minX;
        int z = chunkZ - minZ;
        return x >= 0 && x < SIDE && z >= 0 && z < SIDE && columns[z * SIDE + x] != null;
    }

    int read(int index, byte[] bytes) {
        PacketByteBuf buf = new PacketByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            var registry = world.getRegistryManager().get(RegistryKeys.BIOME);
            Section[] sections = new Section[height];
            int changes = 0;
            for (int i = 0; i < height; i++) {
                int length = buf.readInt();
                int start = buf.readerIndex();
                Section old = columns[index] == null ? null : columns[index].sections[i];
                if (old != null && old.encoded != null
                        && Arrays.equals(old.encoded, 0, old.encoded.length, bytes, start, start + length)) {
                    sections[i] = old;
                    buf.skipBytes(length);
                    continue;
                }
                changes |= 1 << i;
                ChunkSection states = new ChunkSection(registry);
                states.readDataPacket(buf);
                ChunkNibbleArray skyLight = readLight(buf);
                ChunkNibbleArray blockLight = readLight(buf);
                if (buf.readerIndex() - start != length) {
                    throw new IllegalArgumentException("Unexpected portal section length");
                }
                sections[i] = new Section(states, skyLight, blockLight, Arrays.copyOfRange(bytes, start, buf.readerIndex()));
            }
            short[] top = new short[256];
            for (int i = 0; i < top.length; i++) {
                top[i] = buf.readShort();
            }
            if (columns[index] != null && Arrays.equals(columns[index].top, top)) {
                top = columns[index].top;
            }
            Map<BlockPos, BlockEntity> entities = new HashMap<>();
            int count = buf.readUnsignedShort();
            for (int i = 0; i < count; i++) {
                BlockPos pos = buf.readBlockPos();
                BlockEntityType<?> type = buf.readRegistryValue(Registries.BLOCK_ENTITY_TYPE);
                var nbt = buf.readNbt();
                int y = (pos.getY() >> 4) - minY;
                if (y < 0 || y >= height || index(pos) != index || type == null) {
                    continue;
                }
                BlockState state = sections[y].states().getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
                if (type.supports(state)) {
                    try {
                        BlockEntity entity = type.instantiate(pos, state);
                        if (nbt != null) {
                            entity.readNbt(nbt);
                        }
                        entity.setWorld(world);
                        entities.put(pos, entity);
                    } catch (RuntimeException error) {
                        sparkle_craft.LOGGER.warn("Could not load portal block entity at {}", pos, error);
                    }
                }
            }
            if (buf.isReadable()) {
                throw new IllegalArgumentException("Unexpected trailing portal data");
            }
            columns[index] = new Column(sections, top, entities);
            return changes;
        } finally {
            buf.release();
        }
    }

    boolean updateBlock(BlockPos pos, BlockState state, BitSet copied) {
        Section old = section(pos);
        if (old == null || getBlockState(pos) == state) {
            return false;
        }
        int index = index(pos);
        int y = (pos.getY() >> 4) - minY;
        int key = y * COLUMN_COUNT + index;
        Column column = columns[index];
        if (!copied.get(key)) {
            Section[] sections = column.sections.clone();
            sections[y] = new Section(copyStates(old), old.sky, old.block, null);
            columns[index] = column = new Column(sections, column.top, new HashMap<>(column.entities));
            copied.set(key);
        }
        column.sections[y].states.setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, state);
        BlockEntity entity = column.entities.get(pos);
        if (entity != null && !entity.getType().supports(state)) {
            column.entities.remove(pos);
        }
        return true;
    }

    private ChunkSection copyStates(Section section) {
        PacketByteBuf buf = new PacketByteBuf(section.encoded == null
                ? Unpooled.buffer(section.states.getPacketSize()) : Unpooled.wrappedBuffer(section.encoded));
        try {
            if (section.encoded == null) {
                section.states.toPacket(buf);
            }
            ChunkSection copy = new ChunkSection(world.getRegistryManager().get(RegistryKeys.BIOME));
            copy.readDataPacket(buf);
            return copy;
        } finally {
            buf.release();
        }
    }

    private static ChunkNibbleArray readLight(PacketByteBuf buf) {
        int value = buf.readUnsignedByte();
        if (value < 16) {
            return new ChunkNibbleArray(value);
        }
        byte[] bytes = new byte[2048];
        buf.readBytes(bytes);
        return new ChunkNibbleArray(bytes);
    }

    private int index(BlockPos pos) {
        int x = (pos.getX() >> 4) - minX;
        int z = (pos.getZ() >> 4) - minZ;
        return x < 0 || x >= SIDE || z < 0 || z >= SIDE ? -1 : x + z * SIDE;
    }

    private Section section(BlockPos pos) {
        int i = index(pos);
        int y = (pos.getY() >> 4) - minY;
        return i < 0 || y < 0 || y >= height || columns[i] == null ? null : columns[i].sections()[y];
    }

    private RegistryEntry<Biome> biomeAt(int x, int y, int z) {
        int cx = MathHelper.clamp((x >> 2) - minX, 0, SIDE - 1);
        int cz = MathHelper.clamp((z >> 2) - minZ, 0, SIDE - 1);
        int cy = MathHelper.clamp((y >> 2) - minY, 0, height - 1);
        Column column = columns[cx + cz * SIDE];
        return column == null ? world.getGeneratorStoredBiome(x, y, z)
                : column.sections()[cy].states().getBiome(x & 3, y & 3, z & 3);
    }

    Biome biome(BlockPos pos) {
        return biomes.getBiome(pos).value();
    }

    int precipitationHeight(BlockPos pos) {
        int column = index(pos);
        return column < 0 || columns[column] == null ? world.getTopY()
                : columns[column].top[(pos.getZ() & 15) * 16 + (pos.getX() & 15)];
    }

    @Override
    public int getColor(BlockPos pos, ColorResolver resolver) {
        return colors.computeIfAbsent(resolver, key -> new BiomeColorCache(p -> tint(p, key))).getBiomeColor(pos);
    }

    private int tint(BlockPos pos, ColorResolver resolver) {
        if (blend == 0) {
            return resolver.getColor(biome(pos), pos.getX(), pos.getZ());
        }
        int r = 0;
        int g = 0;
        int b = 0;
        BlockPos.Mutable sample = new BlockPos.Mutable();
        for (int z = -blend; z <= blend; z++) {
            for (int x = -blend; x <= blend; x++) {
                sample.set(pos.getX() + x, pos.getY(), pos.getZ() + z);
                int color = resolver.getColor(biome(sample), sample.getX(), sample.getZ());
                r += color >> 16 & 255;
                g += color >> 8 & 255;
                b += color & 255;
            }
        }
        int count = (2 * blend + 1) * (2 * blend + 1);
        return (r / count << 16) | (g / count << 8) | b / count;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        Section section = section(pos);
        return section == null ? Blocks.AIR.getDefaultState()
                : section.states().getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        int index = index(pos);
        return index < 0 || columns[index] == null ? null : columns[index].entities().get(pos);
    }

    @Override
    public float getBrightness(Direction side, boolean shaded) {
        return world.getBrightness(side, shaded);
    }

    @Override
    public int getHeight() {
        return world.getHeight();
    }

    @Override
    public int getBottomY() {
        return world.getBottomY();
    }

    @Override
    public LightingProvider getLightingProvider() {
        return block;
    }

    private final class Light extends LightingProvider implements ChunkLightingView {
        private final LightType type;

        Light(LightType type) {
            super(PortalRegion.this.world.getChunkManager(), false, false);
            this.type = type;
        }

        @Override
        public ChunkLightingView get(LightType type) {
            return type == LightType.SKY ? sky : block;
        }

        @Override
        public int getLight(BlockPos pos, int ambientDarkness) {
            return Math.max(block.getLightLevel(pos), sky.getLightLevel(pos) - ambientDarkness);
        }

        @Override
        public ChunkNibbleArray getLightSection(ChunkSectionPos pos) {
            return array(pos.getMinPos());
        }

        private ChunkNibbleArray array(BlockPos pos) {
            Section section = section(pos);
            return section == null ? null : type == LightType.SKY ? section.sky() : section.block();
        }

        @Override
        public int getLightLevel(BlockPos pos) {
            ChunkNibbleArray light = array(pos);
            if (light == null) {
                return type == LightType.SKY && PortalRegion.this.world.getDimension().hasSkyLight() ? 15 : 0;
            }
            return light.get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
        }
    }
}
