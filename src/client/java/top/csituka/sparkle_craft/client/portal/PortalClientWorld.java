package top.csituka.sparkle_craft.client.portal;

import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.particle.BlockDustParticle;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.packet.Packet;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.profiler.DummyProfiler;
import net.minecraft.world.BlockView;
import net.minecraft.world.biome.ColorResolver;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.chunk.light.LightingProvider;
import top.csituka.sparkle_craft.portal.PortalViewStream;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

final class PortalClientWorld extends ClientWorld {
    private static final int MAX_DUST = 512;
    final List<BlockDustParticle> dust = new ArrayList<>();
    final PortalRegion region;
    private final IntFunction<Entity> entities;
    private final WorldChunk[] chunks = new WorldChunk[PortalViewStream.COLUMN_COUNT];
    private boolean daylightCycle;

    PortalClientWorld(MinecraftClient client, PortalViewStream.Environment environment, IntFunction<Entity> entities) {
        super(client.getNetworkHandler(),
                new Properties(client.world.getDifficulty(), client.world.getLevelProperties().isHardcore(), false),
                environment.dimension(), client.world.getRegistryManager().get(RegistryKeys.DIMENSION_TYPE).entryOf(environment.type()),
                2, 2, () -> DummyProfiler.INSTANCE, client.worldRenderer, false, environment.biomeSeed());
        region = new PortalRegion(this, environment.exit(), environment.tip(), environment.yaw());
        this.entities = entities;
        setScoreboard(client.world.getScoreboard());
        synchronize(environment);
    }

    void synchronize(PortalViewStream.Environment environment) {
        daylightCycle = environment.daylightCycle();
        setTime(environment.time());
        getLevelProperties().setTimeOfDay(environment.day());
        setRainGradient(environment.rain());
        setThunderGradient(environment.rain() == 0 ? 0 : environment.thunder() / environment.rain());
        calculateAmbientDarkness();
    }

    void seedWorld(ClientWorld world) {
        world.setTime(getTime());
        world.getLevelProperties().setTimeOfDay(getTimeOfDay());
        float rain = getRainGradient(1);
        world.setRainGradient(rain);
        world.setThunderGradient(rain == 0 ? 0 : getThunderGradient(1) / rain);
        world.calculateAmbientDarkness();
    }

    void tickPreview() {
        ClientWorld live = MinecraftClient.getInstance().world;
        if (live.getRegistryKey() == getRegistryKey()) {
            setTime(live.getTime());
            getLevelProperties().setTimeOfDay(live.getTimeOfDay());
            setLightningTicksLeft(live.getLightningTicksLeft());
        } else {
            setTime(getTime() + 1);
            if (daylightCycle) {
                getLevelProperties().setTimeOfDay(getTimeOfDay() + 1);
            }
            setLightningTicksLeft(0);
        }
        calculateAmbientDarkness();
        dust.removeIf(particle -> {
            particle.tick();
            return !particle.isAlive();
        });
    }

    @Override
    public void addBlockBreakParticles(BlockPos pos, BlockState state) {
        if (state.isAir() || !state.hasBlockBreakParticles() || dust.size() >= MAX_DUST) {
            return;
        }
        state.getOutlineShape(region, pos).forEachBox((x0, y0, z0, x1, y1, z1) -> {
            double width = Math.min(1, x1 - x0);
            double height = Math.min(1, y1 - y0);
            double depth = Math.min(1, z1 - z0);
            int nx = Math.max(2, MathHelper.ceil(width * 4));
            int ny = Math.max(2, MathHelper.ceil(height * 4));
            int nz = Math.max(2, MathHelper.ceil(depth * 4));
            for (int i = 0; i < nx * ny * nz && dust.size() < MAX_DUST; i++) {
                double x = (i % nx + 0.5) / nx;
                double y = (i / nx % ny + 0.5) / ny;
                double z = (i / (nx * ny) + 0.5) / nz;
                dust.add(new BlockDustParticle(this, pos.getX() + x0 + x * width, pos.getY() + y0 + y * height,
                        pos.getZ() + z0 + z * depth, x - 0.5, y - 0.5, z - 0.5, state, pos));
            }
        });
    }

    @Override
    public BlockView getChunkAsView(int x, int z) {
        return isChunkLoaded(x, z) ? region : null;
    }

    @Override
    public Chunk getChunk(int x, int z, ChunkStatus status, boolean create) {
        if (!isChunkLoaded(x, z)) {
            return super.getChunk(x, z, status, create);
        }
        int index = (z - region.minZ) * PortalViewStream.SIDE + x - region.minX;
        if (chunks[index] == null) {
            chunks[index] = new WorldChunk(this, new ChunkPos(x, z));
        }
        WorldChunk chunk = chunks[index];
        var sections = region.columns[index].sections();
        for (int i = 0; i < sections.length; i++) {
            chunk.getSectionArray()[sectionCoordToIndex(region.minY + i)] = sections[i].states();
        }
        return chunk;
    }

    @Override
    public boolean isChunkLoaded(int x, int z) {
        return region.loaded(x, z);
    }

    @Override
    public int getColor(BlockPos pos, ColorResolver resolver) {
        return region.getColor(pos, resolver);
    }

    @Override
    public Entity getEntityById(int id) {
        return entities.apply(id);
    }

    @Override
    public boolean shouldUpdatePostDeath(Entity entity) {
        return region.loaded(entity.getChunkPos().x, entity.getChunkPos().z);
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        return region.getBlockState(pos);
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return region.getFluidState(pos);
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        return region.getBlockEntity(pos);
    }

    @Override
    public LightingProvider getLightingProvider() {
        return region.getLightingProvider();
    }

    @Override
    public boolean setBlockState(BlockPos pos, BlockState state, int flags, int depth) {
        return false;
    }

    @Override
    public void sendPacket(Packet<?> packet) {
    }

    @Override
    public void syncWorldEvent(PlayerEntity player, int event, BlockPos pos, int data) {
    }

    @Override
    public void syncGlobalEvent(int event, BlockPos pos, int data) {
    }

    @Override
    public void setBlockBreakingInfo(int entityId, BlockPos pos, int stage) {
    }

    @Override
    public void addFireworkParticle(double x, double y, double z, double vx, double vy, double vz, NbtCompound nbt) {
    }

    @Override
    public void playSound(double x, double y, double z, SoundEvent sound, SoundCategory category,
                          float volume, float pitch, boolean delay) {
    }

    @Override
    public void addParticle(ParticleEffect effect, double x, double y, double z, double dx, double dy, double dz) {
    }

    @Override
    public void addParticle(ParticleEffect effect, boolean force, double x, double y, double z, double dx, double dy, double dz) {
    }

    @Override
    public void addImportantParticle(ParticleEffect effect, double x, double y, double z, double dx, double dy, double dz) {
    }

    @Override
    public void addImportantParticle(ParticleEffect effect, boolean force, double x, double y, double z,
                                     double dx, double dy, double dz) {
    }
}
