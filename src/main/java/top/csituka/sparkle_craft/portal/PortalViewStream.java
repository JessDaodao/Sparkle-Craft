package top.csituka.sparkle_craft.portal;

import io.netty.buffer.ByteBufUtil;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.ChunkNibbleArray;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.chunk.light.ChunkLightingView;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class PortalViewStream {
    public static final Identifier WATCH = new Identifier(sparkle_craft.MOD_ID, "portal_watch");
    public static final Identifier REVEAL = new Identifier(sparkle_craft.MOD_ID, "portal_reveal");
    public static final Identifier COLUMN = new Identifier(sparkle_craft.MOD_ID, "portal_column");
    public static final int RADIUS = 4;
    public static final int SIDE = 2 * RADIUS + 1;
    public static final int COLUMN_COUNT = SIDE * SIDE;
    public static final int MAX_COLUMN_BYTES = 512 * 1024;
    public static final int VIEW_DISTANCE = 48;
    public static final int MAX_VIEWS = 2;
    private static final int SEND_LIMIT = 5;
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
    private final int bottom;
    private final int top;
    private int cursor;
    private int missing = COLUMN_COUNT;
    private int refreshAt;

    static void register() {
        ServerPlayNetworking.registerGlobalReceiver(WATCH, (server, player, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            boolean watching = buf.readBoolean();
            server.execute(() -> watch(player, id, token, watching));
        });
        ServerPlayNetworking.registerGlobalReceiver(REVEAL, (server, player, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            server.execute(() -> {
                PortalViewStream stream = STREAMS.get(id);
                Viewer viewer = stream == null ? null : stream.viewers.get(player);
                if (viewer != null && viewer.token == token && !stream.source.revealed()
                        && stream.world == player.getServerWorld() && stream.source.closingAge() < 0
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

    public static void blockChanged(ServerChunkManager manager, BlockPos pos) {
        if (!manager.getWorld().getServer().isOnThread() || STREAMS.isEmpty()) {
            return;
        }
        int y = pos.getY() >> 4;
        for (PortalViewStream view : STREAMS.values()) {
            if (manager == view.world.getChunkManager() && y >= view.bottom && y < view.top) {
                int x = (pos.getX() >> 4) - view.columns[0].x;
                int z = (pos.getZ() >> 4) - view.columns[0].z;
                if (x >= 0 && x < SIDE && z >= 0 && z < SIDE) {
                    view.changed.set(z * SIDE + x);
                }
            }
        }
    }

    private static void watch(ServerPlayerEntity player, UUID id, int token, boolean watching) {
        PortalViewStream stream = STREAMS.get(id);
        Viewer viewer = stream == null ? null : stream.viewers.get(player);
        if (!watching) {
            if (viewer != null && viewer.token == token) {
                stream.viewers.remove(player);
            }
            return;
        }
        ServerWorld world = player.getServerWorld();
        if (!(world.getEntity(id) instanceof PendantPortalEntity portal) || portal.closingAge() >= 0
                || !nearby(player, portal) || !PlayerLookup.tracking(portal).contains(player)
                || !ServerPlayNetworking.canSend(player, COLUMN)) {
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
            UUID partner = portal.partnerId(world);
            if (partner == null || portal.exit() == null) {
                return;
            }
            stream = new PortalViewStream(world, portal, partner);
            STREAMS.put(id, stream);
        }
        if (viewer == null || viewer.token != token) {
            viewer = new Viewer(token);
            stream.viewers.put(player, viewer);
        }
        viewer.expires = now + 60;
    }

    private static boolean nearby(ServerPlayerEntity player, PendantPortalEntity portal) {
        return player.getWorld() == portal.getWorld() && player.isAlive() && !player.isDisconnected()
                && player.squaredDistanceTo(portal) <= VIEW_DISTANCE * VIEW_DISTANCE;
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
        viewers.entrySet().removeIf(e -> now >= e.getValue().expires || !nearby(e.getKey(), source));
        if (viewers.isEmpty() || source.isRemoved() || !destination.equals(source.partnerId(world))) {
            return false;
        }
        var manager = world.getChunkManager();
        if (now >= refreshAt) {
            for (ChunkPos pos : columns) {
                manager.addTicket(TICKET, pos, 0, source.getUuid());
            }
            refreshAt = now + 60;
        }
        if (!(world.getEntity(destination) instanceof PendantPortalEntity other) || other.isRemoved()) {
            return true;
        }
        int budget = missing == 0 ? 1 : SEND_LIMIT;
        if (missing == 0) {
            int priority = 2;
            for (int index = changed.nextSetBit(0); index >= 0 && priority > 0; index = changed.nextSetBit(index + 1)) {
                if (refresh(manager, index)) {
                    priority--;
                }
            }
        }
        for (int checked = 0; checked < COLUMN_COUNT && budget > 0; checked++) {
            int index = cursor;
            cursor = (cursor + 1) % COLUMN_COUNT;
            if (missing > 0 && data[index] != null) {
                continue;
            }
            if (refresh(manager, index)) {
                budget--;
            }
        }
        viewers.forEach((player, viewer) -> {
            send(player, viewer, other);
            if (missing == 0) {
                viewer.entities.send(player, source.getUuid(), viewer.token, other, now);
            }
        });
        return true;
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
                writeLight(buf, lighting.get(LightType.SKY), pos);
                writeLight(buf, lighting.get(LightType.BLOCK), pos);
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

    private static void writeLight(PacketByteBuf buf, ChunkLightingView light, ChunkSectionPos pos) {
        ChunkNibbleArray array = light.getLightSection(pos);
        if (array == null) {
            buf.writeByte(light.getLightLevel(pos.getMinPos()));
        } else if (array.isArrayUninitialized()) {
            buf.writeByte(array.get(0, 0, 0));
        } else {
            buf.writeByte(16);
            buf.writeBytes(array.asByteArray());
        }
    }

    private void send(ServerPlayerEntity player, Viewer viewer, PendantPortalEntity other) {
        int sent = 0;
        int bytes = 0;
        for (int i = 0; i < COLUMN_COUNT; i++) {
            if (viewer.sent[i] == versions[i]) {
                continue;
            }
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeUuid(source.getUuid());
            buf.writeInt(viewer.token);
            buf.writeBlockPos(source.exit());
            buf.writeBlockPos(other.exit());
            buf.writeDouble(other.getX());
            buf.writeDouble(other.getY());
            buf.writeDouble(other.getZ());
            buf.writeFloat(other.facing());
            buf.writeByte(i);
            buf.writeByteArray(data[i]);
            ServerPlayNetworking.send(player, COLUMN, buf);
            viewer.sent[i] = versions[i];
            bytes += data[i].length;
            if (++sent == SEND_LIMIT || bytes >= 256 * 1024) {
                break;
            }
        }
    }

    private void release() {
        for (ChunkPos pos : columns) {
            world.getChunkManager().removeTicket(TICKET, pos, 0, source.getUuid());
        }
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
        private int expires;

        private Viewer(int token) {
            this.token = token;
        }
    }
}
