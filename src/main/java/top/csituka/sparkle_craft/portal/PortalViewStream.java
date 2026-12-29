package top.csituka.sparkle_craft.portal;

import io.netty.buffer.ByteBufUtil;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockBreakingProgressS2CPacket;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import net.minecraft.world.Heightmap;
import net.minecraft.world.LightType;
import net.minecraft.world.World;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.chunk.ChunkNibbleArray;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.chunk.light.ChunkLightingView;
import net.minecraft.world.chunk.light.LightingProvider;
import net.minecraft.world.dimension.DimensionType;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

public final class PortalViewStream {
    public static final Identifier WATCH = new Identifier(sparkle_craft.MOD_ID, "portal_watch");
    public static final Identifier REVEAL = new Identifier(sparkle_craft.MOD_ID, "portal_reveal");
    public static final Identifier ENVIRONMENT = new Identifier(sparkle_craft.MOD_ID, "portal_environment");
    public static final Identifier COLUMN = new Identifier(sparkle_craft.MOD_ID, "portal_column");
    public static final Identifier BLOCKS = new Identifier(sparkle_craft.MOD_ID, "portal_blocks");
    public static final int MAX_BLOCK_CHANGES = 2048;
    public static final int MAX_BREAKERS = 128;
    public static final int MAX_BREAK_EFFECTS = 32;
    public static final int RADIUS = 4;
    public static final int SIDE = 2 * RADIUS + 1;
    public static final int COLUMN_COUNT = SIDE * SIDE;
    public static final int MAX_COLUMN_BYTES = 512 * 1024;
    public static final int VIEW_DISTANCE = 48;
    public static final int PREPARE_RETURN_DISTANCE = 16;
    public static final int MAX_VIEWS = 2;
    private static final int[] COLUMN_ORDER = IntStream.range(0, COLUMN_COUNT).boxed()
            .sorted(Comparator.comparingInt(i -> Math.max(Math.abs(i % SIDE - RADIUS), Math.abs(i / SIDE - RADIUS))))
            .mapToInt(Integer::intValue).toArray();
    private static final int SEND_LIMIT = 5;
    private static final int TICKET_RADIUS = RADIUS + 2;
    private static final ChunkTicketType<UUID> TICKET = ChunkTicketType.create("sparkle_craft_portal_view", UUID::compareTo, 140);
    private static final Map<UUID, PortalViewStream> STREAMS = new HashMap<>();
    private static final Map<UUID, Requests> REQUESTS = new HashMap<>();

    private final ServerWorld world;
    private final PendantPortalEntity source;
    private final UUID destination;
    private final Map<ServerPlayerEntity, Viewer> viewers = new HashMap<>();
    private final ChunkPos[] columns = new ChunkPos[COLUMN_COUNT];
    private final byte[][] data = new byte[COLUMN_COUNT][];
    private final int[] versions = new int[COLUMN_COUNT];
    private final BitSet changed = new BitSet(COLUMN_COUNT);
    private final Set<BlockPos> blocks = new HashSet<>();
    private final Map<Integer, BlockBreakingProgressS2CPacket> breaking = new HashMap<>();
    private final Map<BlockPos, Integer> broken = new HashMap<>();
    private final int bottom;
    private final int top;
    private int cursor;
    private int changedCursor;
    private int missing = COLUMN_COUNT;
    private int refreshAt;

    public record Environment(RegistryKey<World> dimension, RegistryKey<DimensionType> type, long biomeSeed,
                              BlockPos exit, BlockPos home, Vec3d tip, float yaw, long time, long day,
                              boolean daylightCycle, float rain, float thunder) {
        private static void write(PacketByteBuf buf, ServerWorld world, PendantPortalEntity source, PendantPortalEntity other) {
            buf.writeRegistryKey(world.getRegistryKey());
            buf.writeRegistryKey(world.getDimensionKey());
            buf.writeLong(BiomeAccess.hashSeed(world.getSeed()));
            buf.writeBlockPos(source.exit());
            buf.writeBlockPos(other.exit());
            buf.writeDouble(other.getX());
            buf.writeDouble(other.getY());
            buf.writeDouble(other.getZ());
            buf.writeFloat(other.facing());
            buf.writeLong(world.getTime());
            buf.writeLong(world.getTimeOfDay());
            buf.writeBoolean(world.getGameRules().getBoolean(GameRules.DO_DAYLIGHT_CYCLE));
            buf.writeFloat(world.getRainGradient(1));
            buf.writeFloat(world.getThunderGradient(1));
        }

        public static Environment read(PacketByteBuf buf) {
            return new Environment(buf.readRegistryKey(RegistryKeys.WORLD), buf.readRegistryKey(RegistryKeys.DIMENSION_TYPE),
                    buf.readLong(), buf.readBlockPos(), buf.readBlockPos(), new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                    buf.readFloat(), buf.readLong(), buf.readLong(), buf.readBoolean(), buf.readFloat(), buf.readFloat());
        }
    }

    static void register() {
        ServerPlayNetworking.registerGlobalReceiver(WATCH, (server, player, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            UUID partner = buf.readUuid();
            int token = buf.readInt();
            boolean watching = buf.readBoolean();
            server.execute(() -> watch(player, id, partner, token, watching));
        });
        ServerPlayNetworking.registerGlobalReceiver(REVEAL, (server, player, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            server.execute(() -> {
                PortalViewStream stream = STREAMS.get(id);
                Viewer viewer = stream == null ? null : stream.viewers.get(player);
                if (viewer != null && viewer.token == token && !stream.source.revealed()
                        && stream.source.getWorld() == player.getServerWorld() && stream.source.closingAge() < 0
                        && nearbyEntrance(player, stream.source) == stream.source
                        && Arrays.stream(viewer.sent).allMatch(version -> version > 0)) {
                    stream.source.reveal(stream.world);
                }
            });
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> STREAMS.values().removeIf(view -> {
            try {
                if (view.tick(server.getTicks())) {
                    return false;
                }
            } catch (RuntimeException e) {
                sparkle_craft.LOGGER.error("Stopping portal preview for {}", view.source.getUuid(), e);
            }
            view.release();
            return true;
        }));
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof PendantPortalEntity) {
                stop(entity.getUuid());
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            STREAMS.values().forEach(view -> view.viewers.remove(handler.player));
            REQUESTS.remove(handler.player.getUuid());
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            STREAMS.values().forEach(PortalViewStream::release);
            STREAMS.clear();
            REQUESTS.clear();
        });
    }

    static void stop(UUID id) {
        PortalViewStream stream = STREAMS.remove(id);
        if (stream != null) {
            stream.release();
        }
    }

    public static void entityChanged(Entity entity, Packet<?> packet) {
        if (STREAMS.isEmpty() || !(entity.getWorld() instanceof ServerWorld world) || !world.getServer().isOnThread()) {
            return;
        }
        PortalEntityStream.Change change = PortalEntityStream.change(packet);
        if (change == null) {
            return;
        }
        for (PortalViewStream view : STREAMS.values()) {
            if (view.world == world && view.column(entity.getBlockPos()) >= 0) {
                for (Viewer viewer : view.viewers.values()) {
                    viewer.entities.record(entity, change, packet);
                }
            }
        }
    }

    private int column(BlockPos pos) {
        int y = pos.getY() >> 4;
        return y >= bottom && y < top ? column(pos.getX() >> 4, pos.getZ() >> 4) : -1;
    }

    private int column(int chunkX, int chunkZ) {
        int x = chunkX - columns[0].x;
        int z = chunkZ - columns[0].z;
        return x >= 0 && x < SIDE && z >= 0 && z < SIDE ? z * SIDE + x : -1;
    }

    public static void blockChanged(ServerWorld world, BlockPos pos) {
        if (!world.getServer().isOnThread() || STREAMS.isEmpty()) {
            return;
        }
        for (PortalViewStream view : STREAMS.values()) {
            int index = view.world == world ? view.column(pos) : -1;
            if (index >= 0 && view.data[index] != null) {
                view.changed.set(index);
                if (view.blocks.size() < MAX_BLOCK_CHANGES) {
                    view.blocks.add(pos.toImmutable());
                }
            }
        }
    }

    public static void lightChanged(ServerWorld world, ChunkPos chunk, LightType type, int sectionY) {
        if (!world.getServer().isOnThread() || STREAMS.isEmpty()) {
            return;
        }
        for (PortalViewStream view : STREAMS.values()) {
            if (view.world != world || sectionY < view.bottom || (sectionY >= view.top && type != LightType.SKY)) {
                continue;
            }
            int index = view.column(chunk.x, chunk.z);
            if (index >= 0 && view.data[index] != null) {
                view.changed.set(index);
            }
        }
    }

    public static void breaking(ServerWorld world, int entityId, BlockPos pos, int stage) {
        if (STREAMS.isEmpty() || !world.getServer().isOnThread()) {
            return;
        }
        for (PortalViewStream view : STREAMS.values()) {
            if (view.world == world && view.column(pos) >= 0 && view.breaking.size() < MAX_BREAKERS) {
                view.breaking.put(entityId, new BlockBreakingProgressS2CPacket(entityId, pos.toImmutable(), stage));
            }
        }
    }

    public static void broken(ServerWorld world, BlockPos pos, int stateId) {
        if (STREAMS.isEmpty() || !world.getServer().isOnThread()) {
            return;
        }
        for (PortalViewStream view : STREAMS.values()) {
            if (view.world == world && view.column(pos) >= 0 && view.broken.size() < MAX_BREAK_EFFECTS) {
                view.broken.put(pos.toImmutable(), stateId);
            }
        }
    }

    private static void watch(ServerPlayerEntity player, UUID id, UUID partner, int token, boolean watching) {
        PortalViewStream stream = STREAMS.get(id);
        Viewer viewer = stream == null ? null : stream.viewers.get(player);
        if (!watching) {
            if (viewer != null && viewer.token == token) {
                stream.viewers.remove(player);
            }
            return;
        }
        ServerWorld world = player.getServerWorld();
        Entity requested = world.getEntity(id);
        if (requested == null && world.getEntity(partner) instanceof PendantPortalEntity local
                && id.equals(local.partner()) && local.exitWorld() != null) {
            requested = local.exitWorld().getEntity(id);
        }
        if (!(requested instanceof PendantPortalEntity portal) || portal.closingAge() >= 0
                || !partner.equals(portal.partner()) || !ServerPlayNetworking.canSend(player, ENVIRONMENT)
                || !ServerPlayNetworking.canSend(player, COLUMN)) {
            return;
        }
        PendantPortalEntity entrance = nearbyEntrance(player, portal);
        if (entrance == null || !PlayerLookup.tracking(entrance).contains(player)) {
            return;
        }
        if (viewer == null && STREAMS.values().stream().filter(v -> v.viewers.containsKey(player)).count() >= MAX_VIEWS) {
            return;
        }
        int now = world.getServer().getTicks();
        if ((viewer == null || viewer.token != token) && !REQUESTS.computeIfAbsent(player.getUuid(), key -> new Requests()).allow(now)) {
            return;
        }
        if (stream == null) {
            ServerWorld target = portal.exitWorld();
            if (target == null || !partner.equals(portal.partnerId(world)) || portal.exit() == null) {
                return;
            }
            stream = new PortalViewStream(target, portal, partner);
            STREAMS.put(id, stream);
        }
        if (viewer == null || viewer.token != token) {
            viewer = new Viewer(token);
            stream.viewers.put(player, viewer);
        }
        viewer.expires = now + 60;
    }

    private static PendantPortalEntity nearbyEntrance(ServerPlayerEntity player, PendantPortalEntity portal) {
        if (!player.isAlive() || player.isDisconnected()) {
            return null;
        }
        if (player.getWorld() == portal.getWorld() && player.squaredDistanceTo(portal) <= VIEW_DISTANCE * VIEW_DISTANCE) {
            return portal;
        }
        if (portal.exitWorld() == player.getServerWorld() && portal.partner() != null
                && player.getServerWorld().getEntity(portal.partner()) instanceof PendantPortalEntity other
                && portal.getUuid().equals(other.partner()) && other.closingAge() < 0
                && player.squaredDistanceTo(other) <= PREPARE_RETURN_DISTANCE * PREPARE_RETURN_DISTANCE) {
            return other;
        }
        return null;
    }

    public static int columnAt(int step) {
        return COLUMN_ORDER[step];
    }

    private PortalViewStream(ServerWorld world, PendantPortalEntity source, UUID destination) {
        this.world = world;
        this.source = source;
        this.destination = destination;
        BlockPos exit = source.exit();
        int y = exit.getY() >> 4;
        bottom = Math.max(world.getBottomSectionCoord(), y - RADIUS);
        top = Math.min(world.getTopSectionCoord(), y + RADIUS + 1);
        for (int i = 0; i < COLUMN_COUNT; i++) {
            columns[i] = new ChunkPos((exit.getX() >> 4) + i % SIDE - RADIUS, (exit.getZ() >> 4) + i / SIDE - RADIUS);
        }
    }

    private boolean tick(int now) {
        viewers.entrySet().removeIf(e -> now >= e.getValue().expires || nearbyEntrance(e.getKey(), source) == null);
        if (viewers.isEmpty() || source.isRemoved() || !destination.equals(source.partnerId(world))) {
            return false;
        }
        var manager = world.getChunkManager();
        if (now >= refreshAt) {
            manager.addTicket(TICKET, columns[COLUMN_COUNT / 2], TICKET_RADIUS, source.getUuid());
            refreshAt = now + 60;
        }
        if (!(world.getEntity(destination) instanceof PendantPortalEntity other) || other.isRemoved()) {
            return true;
        }
        int budget = missing == 0 ? 1 : SEND_LIMIT;
        if (missing == 0 && !changed.isEmpty()) {
            int priority = 2;
            for (int checked = 0; checked < COLUMN_COUNT && priority > 0; checked++) {
                int index = changedCursor;
                changedCursor = (changedCursor + 1) % COLUMN_COUNT;
                if (changed.get(index) && refresh(manager, index)) {
                    priority--;
                }
            }
        }
        for (int checked = 0; checked < COLUMN_COUNT && budget > 0; checked++) {
            int index = columnAt(cursor);
            cursor = (cursor + 1) % COLUMN_COUNT;
            if (missing > 0 && data[index] != null) {
                continue;
            }
            if (refresh(manager, index)) {
                budget--;
            }
        }
        viewers.forEach((player, viewer) -> {
            if (now >= viewer.nextEnvironment) {
                PacketByteBuf buf = PacketByteBufs.create();
                buf.writeUuid(source.getUuid());
                buf.writeInt(viewer.token);
                Environment.write(buf, world, source, other);
                ServerPlayNetworking.send(player, ENVIRONMENT, buf);
                viewer.nextEnvironment = now + 20;
            }
            send(player, viewer);
            if (viewer.started) {
                viewer.entities.send(player, source.getUuid(), viewer.token, other);
            }
        });
        sendBlockChanges();
        return true;
    }

    private void sendBlockChanges() {
        if (blocks.isEmpty() && breaking.isEmpty() && broken.isEmpty()) {
            return;
        }
        PacketByteBuf changes = PacketByteBufs.create();
        try {
            changes.writeVarInt(blocks.size());
            for (BlockPos pos : blocks) {
                new BlockUpdateS2CPacket(world, pos).write(changes);
            }
            changes.writeVarInt(breaking.size());
            for (BlockBreakingProgressS2CPacket progress : breaking.values()) {
                progress.write(changes);
            }
            changes.writeVarInt(broken.size());
            broken.forEach((pos, id) -> new BlockUpdateS2CPacket(pos, Block.getStateFromRawId(id)).write(changes));
            viewers.forEach((player, viewer) -> {
                if (ServerPlayNetworking.canSend(player, BLOCKS)) {
                    PacketByteBuf packet = PacketByteBufs.create();
                    packet.writeUuid(source.getUuid());
                    packet.writeInt(viewer.token);
                    packet.writeBytes(changes, 0, changes.readableBytes());
                    ServerPlayNetworking.send(player, BLOCKS, packet);
                }
            });
        } finally {
            changes.release();
            blocks.clear();
            breaking.clear();
            broken.clear();
        }
    }

    private boolean refresh(ServerChunkManager manager, int index) {
        ChunkPos pos = columns[index];
        WorldChunk chunk = manager.getWorldChunk(pos.x, pos.z);
        if (chunk == null || !chunk.isLightOn()) {
            return false;
        }
        changed.clear(index);
        byte[] bytes = encode(chunk, bottom, top);
        if (data[index] == null) {
            missing--;
        }
        if (!Arrays.equals(data[index], bytes)) {
            data[index] = bytes;
            versions[index]++;
        }
        return true;
    }

    public static byte[] encode(WorldChunk chunk, int bottom, int top) {
        var world = chunk.getWorld();
        PacketByteBuf buf = PacketByteBufs.create();
        var lighting = world.getLightingProvider();
        try {
            for (int y = bottom; y < top; y++) {
                ChunkSectionPos pos = ChunkSectionPos.from(chunk.getPos(), y);
                int length = buf.writerIndex();
                buf.writeInt(0);
                chunk.getSection(world.sectionCoordToIndex(y)).toPacket(buf);
                writeLight(buf, lighting, LightType.SKY, pos);
                writeLight(buf, lighting, LightType.BLOCK, pos);
                buf.setInt(length, buf.writerIndex() - length - 4);
            }
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    buf.writeShort(chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x, z) + 1);
                }
            }
            int countIndex = buf.writerIndex();
            buf.writeShort(0);
            int count = 0;
            for (BlockPos pos : chunk.getBlockEntityPositions()) {
                int y = pos.getY() >> 4;
                if (y < bottom || y >= top) {
                    continue;
                }
                BlockEntity entity = chunk.getBlockEntity(pos);
                if (entity == null || entity.isRemoved()) {
                    continue;
                }
                int start = buf.writerIndex();
                buf.writeBlockPos(pos);
                buf.writeRegistryValue(Registries.BLOCK_ENTITY_TYPE, entity.getType());
                var nbt = entity.toInitialChunkDataNbt();
                buf.writeNbt(nbt.isEmpty() ? null : nbt);
                if (buf.writerIndex() > MAX_COLUMN_BYTES) {
                    buf.writerIndex(start);
                    break;
                }
                count++;
            }
            buf.setShort(countIndex, count);
            return ByteBufUtil.getBytes(buf);
        } finally {
            buf.release();
        }
    }

    private static void writeLight(PacketByteBuf buf, LightingProvider lighting, LightType type, ChunkSectionPos pos) {
        var light = lighting.get(type);
        if (light == ChunkLightingView.Empty.INSTANCE) {
            buf.writeByte(0);
            return;
        }
        ChunkNibbleArray array = light.getLightSection(pos);
        boolean inherited = type == LightType.SKY && array == null;
        if (inherited) {
            for (int y = pos.getSectionY() + 1; array == null && y < lighting.getTopY(); y++) {
                array = light.getLightSection(ChunkSectionPos.from(pos.getSectionX(), y, pos.getSectionZ()));
            }
        }
        if (array == null) {
            buf.writeByte(light.getLightLevel(pos.getMinPos()));
        } else if (array.isArrayUninitialized()) {
            buf.writeByte(array.get(0, 0, 0));
        } else if (inherited) {
            buf.writeByte(16);
            byte[] bytes = array.asByteArray();
            for (int i = 0; i < ChunkNibbleArray.COPY_TIMES; i++) {
                buf.writeBytes(bytes, 0, ChunkNibbleArray.COPY_BLOCK_SIZE);
            }
        } else {
            buf.writeByte(16);
            buf.writeBytes(array.asByteArray());
        }
    }

    private void send(ServerPlayerEntity player, Viewer viewer) {
        int sent = 0;
        int bytes = 0;
        for (int i : COLUMN_ORDER) {
            if (viewer.sent[i] == versions[i] || changed.get(i)) {
                continue;
            }
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeUuid(source.getUuid());
            buf.writeInt(viewer.token);
            buf.writeByte(i);
            buf.writeByteArray(data[i]);
            ServerPlayNetworking.send(player, COLUMN, buf);
            viewer.started = true;
            viewer.sent[i] = versions[i];
            bytes += data[i].length;
            if (++sent == SEND_LIMIT || bytes >= 256 * 1024) {
                break;
            }
        }
    }

    private void release() {
        world.getChunkManager().removeTicket(TICKET, columns[COLUMN_COUNT / 2], TICKET_RADIUS, source.getUuid());
    }

    private static final class Requests {
        private int reset;
        private int count;

        private boolean allow(int now) {
            if (now >= reset) {
                reset = now + 20;
                count = 0;
            }
            return ++count <= MAX_VIEWS * 2;
        }
    }

    private static final class Viewer {
        private final int token;
        private final int[] sent = new int[COLUMN_COUNT];
        private final PortalEntityStream entities = new PortalEntityStream();
        private boolean started;
        private int expires;
        private int nextEnvironment;

        private Viewer(int token) {
            this.token = token;
        }
    }
}
