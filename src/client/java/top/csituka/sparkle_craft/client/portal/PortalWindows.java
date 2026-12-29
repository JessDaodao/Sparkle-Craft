package top.csituka.sparkle_craft.client.portal;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import top.csituka.sparkle_craft.portal.PendantPortalEntity;
import top.csituka.sparkle_craft.portal.PortalEntityStream;
import top.csituka.sparkle_craft.portal.PortalViewStream;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PortalWindows {
    private static final int MELT_TICKS = 24;
    private static final int UNFINISHED_VIEW_TIMEOUT = 80;
    private static final int DETACHED_VIEW_TIMEOUT = 600;
    private static final int PREPARE_RETURN_DISTANCE = 12;
    private static final Map<UUID, View> VIEWS = new HashMap<>();
    private static final Set<UUID> REVEALED = new HashSet<>();
    private static final List<Surface> VISIBLE = new ArrayList<>();
    private static PortalHandoff passage;
    private static boolean collecting;
    private static int nextToken;
    static int ticks;

    record Surface(PendantPortalEntity portal, Matrix4f pose, float size, double distance) {}

    public static void register() {
        PortalScene.register();
        PortalMovement.register();
        ClientPlayNetworking.registerGlobalReceiver(PortalViewStream.COLUMN, (client, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            BlockPos exit = buf.readBlockPos();
            BlockPos home = buf.readBlockPos();
            Vec3d tip = new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble());
            float yaw = buf.readFloat();
            int index = buf.readUnsignedByte();
            byte[] bytes = buf.readByteArray(PortalViewStream.MAX_COLUMN_BYTES);
            client.execute(() -> {
                View view = VIEWS.get(id);
                if (client.getNetworkHandler() == handler && view != null && view.watching && view.token == token
                        && view.world == client.world && index < PortalViewStream.COLUMN_COUNT) {
                    view.home = home;
                    view.receive(client, exit, tip, yaw, index, bytes);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(PortalEntityStream.ENTITIES, (client, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            byte[] bytes = buf.readByteArray(PortalEntityStream.MAX_BYTES);
            client.execute(() -> {
                View view = VIEWS.get(id);
                if (client.getNetworkHandler() == handler && view != null && view.watching && view.token == token
                        && !view.failed && view.world == client.world && view.portal != null && view.portal.closingAge() < 0) {
                    view.entities.receive(client, bytes);
                }
            });
        });
        WorldRenderEvents.BEFORE_ENTITIES.register(context -> {
            VISIBLE.clear();
            collecting = PortalScene.available();
        });
        WorldRenderEvents.AFTER_ENTITIES.register(PortalWindows::render);
        WorldRenderEvents.LAST.register(context -> {
            if (passage != null && !passage.draw(context)) {
                endPassage();
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(PortalWindows::tick);
        ClientEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof PendantPortalEntity portal) {
                View view = VIEWS.get(portal.getUuid());
                if (view != null && view.world == world) {
                    view.portal = portal;
                    view.lastSeen = ticks;
                }
            }
        });
        ClientEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof PendantPortalEntity portal) {
                if (portal.closingAge() >= 0) {
                    REVEALED.remove(portal.getUuid());
                    View reverse = VIEWS.get(portal.partner());
                    if (reverse != null && reverse.portal == null) {
                        VIEWS.remove(reverse.id);
                        reverse.retire();
                    }
                }
                View removed = VIEWS.get(entity.getUuid());
                if (removed != null && removed.portal == entity) {
                    if (portal.closingAge() < 0 && removed.ready()) {
                        removed.suspend();
                        removed.portal = null;
                        removed.lastSeen = ticks;
                    } else {
                        VIEWS.remove(entity.getUuid());
                        removed.retire();
                    }
                }
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> clear(false)));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> clear(false));
    }

    public static boolean needsMask(PendantPortalEntity portal) {
        return portal.partner() != null && !portal.revealed() && !REVEALED.contains(portal.getUuid());
    }

    public static boolean submit(PendantPortalEntity portal, Matrix4f pose, float size) {
        if (!collecting || portal.partner() == null) {
            return false;
        }
        var player = MinecraftClient.getInstance().player;
        if (player == null) {
            return false;
        }
        VISIBLE.add(new Surface(portal, new Matrix4f(pose), size, player.squaredDistanceTo(portal)));
        return true;
    }

    private static void render(WorldRenderContext context) {
        collecting = false;
        if (VISIBLE.isEmpty()) {
            return;
        }
        VISIBLE.sort(Comparator.comparingDouble(Surface::distance));
        try (PortalRenderState state = new PortalRenderState()) {
            if (ClientPlayNetworking.canSend(PortalViewStream.WATCH)) {
                select();
            }
            for (Surface surface : VISIBLE) {
                View view = VIEWS.get(surface.portal().getUuid());
                if (view != null && view.portal == null && view.world == surface.portal().getWorld()) {
                    view.portal = surface.portal();
                    view.lastSeen = ticks;
                }
                if (view != null && view.portal == surface.portal()) {
                    view.prepare();
                } else {
                    view = null;
                }
                if (surface.size() > 0) {
                    PortalScene.draw(context, surface, view, ticks, state);
                }
            }
        } finally {
            VISIBLE.clear();
        }
    }

    private static void select() {
        var selected = VISIBLE.stream().filter(s -> s.portal().closingAge() < 0
                        && s.distance() <= MathHelper.square(PortalViewStream.VIEW_DISTANCE))
                .limit(PortalViewStream.MAX_VIEWS).map(Surface::portal).toList();
        for (PendantPortalEntity portal : selected) {
            View view = VIEWS.get(portal.getUuid());
            if (view == null) {
                if (VIEWS.size() >= PortalViewStream.MAX_VIEWS) {
                    View oldest = VIEWS.values().stream().filter(v -> (v.portal == null || v.portal.closingAge() < 0)
                                    && selected.stream().noneMatch(p -> p.getUuid().equals(v.id)))
                            .min(Comparator.comparingInt(v -> v.portal == null ? Integer.MIN_VALUE : v.lastSeen)).orElse(null);
                    if (oldest == null) {
                        continue;
                    }
                    VIEWS.remove(oldest.id);
                    oldest.retire();
                }
                view = new View(portal.getUuid(), (ClientWorld) portal.getWorld());
                VIEWS.put(portal.getUuid(), view);
            }
            if (view.world != portal.getWorld()) {
                continue;
            }
            view.portal = portal;
            if (!view.watching && !view.failed) {
                view.watch(true);
            }
            view.lastSeen = ticks;
        }
        if (VIEWS.size() < PortalViewStream.MAX_VIEWS && !selected.isEmpty()) {
            View view = VIEWS.get(selected.get(0).getUuid());
            if (view != null && view.portal == selected.get(0) && view.home != null && view.portal.partner() != null && !view.failed
                    && MinecraftClient.getInstance().player.squaredDistanceTo(view.portal) <= MathHelper.square(PREPARE_RETURN_DISTANCE)) {
                View reverse = new View(view.portal.partner(), view.world);
                reverse.region = new PortalRegion(view.world, view.home, view.portal.getPos(), view.portal.facing());
                VIEWS.putIfAbsent(reverse.id, reverse);
            }
        }
    }

    private static void tick(MinecraftClient client) {
        if (client.isPaused()) {
            return;
        }
        ticks++;
        PortalMovement.expire(client.player);
        if (passage != null && !passage.valid(client)) {
            endPassage();
        }
        VIEWS.values().removeIf(view -> {
            if (view.world != client.world || client.player == null || (view.failed && ticks - view.failedAt >= 120)) {
                view.retire();
                return true;
            }
            view.entities.tick();
            if (view.portal == null) {
                if (ticks - view.lastSeen > DETACHED_VIEW_TIMEOUT || view.failed) {
                    view.retire();
                    return true;
                }
                view.capture(client);
                return false;
            }
            double distance = client.player.squaredDistanceTo(view.portal);
            boolean distant = distance > MathHelper.square(PortalViewStream.VIEW_DISTANCE);
            if (view.portal.isRemoved() || (!view.ready() && (distant || ticks - view.lastSeen > UNFINISHED_VIEW_TIMEOUT))) {
                view.retire();
                return true;
            }
            if (distant) {
                view.suspend();
                return false;
            }
            if (distance <= MathHelper.square(PREPARE_RETURN_DISTANCE) && view.portal.closingAge() < 0) {
                View reverse = VIEWS.get(view.portal.partner());
                if (reverse != null && reverse.portal == null) {
                    reverse.lastSeen = ticks;
                }
                if (!view.ready()) {
                    view.prepare();
                }
            }
            if (!view.failed && view.portal.closingAge() < 0 && (!view.watching || ticks - view.lastRequest >= 20)) {
                view.watch(true);
            }
            return false;
        });
        if (passage == null) {
            passage = PortalHandoff.predict(client, VIEWS.values());
        }
        if (VIEWS.isEmpty() && passage == null) {
            PortalScene.release();
        }
    }

    static void revealPair(UUID source, UUID destination) {
        for (UUID id : List.of(source, destination)) {
            REVEALED.add(id);
            View view = VIEWS.get(id);
            if (view != null) {
                view.firstFrame = -1;
            }
        }
    }

    static void arrive(UUID source) {
        endPassage();
        View view = VIEWS.get(source);
        if (view != null && view.exposed()) {
            passage = new PortalHandoff(view, true, false);
        }
    }

    static void endPassage() {
        if (passage != null) {
            View view = passage.view;
            passage = null;
            if (VIEWS.get(view.id) != view) {
                view.close(false);
            }
        }
    }

    static void clear(boolean unsubscribe) {
        collecting = false;
        VISIBLE.clear();
        endPassage();
        VIEWS.values().forEach(view -> view.close(unsubscribe));
        VIEWS.clear();
        if (!unsubscribe) {
            PortalMovement.expire(null);
            REVEALED.clear();
        }
        PortalScene.release();
    }

    static final class View {
        private final UUID id;
        private final ClientWorld world;
        PendantPortalEntity portal;
        private int token;
        private boolean watching;
        private BlockPos home;
        private int cursor;
        private final BitSet received = new BitSet(PortalViewStream.COLUMN_COUNT);
        private final BitSet streamed = new BitSet(PortalViewStream.COLUMN_COUNT);
        private boolean acknowledged;
        final PortalTerrain terrain = new PortalTerrain();
        final PortalEntities entities = new PortalEntities();
        final PortalObjects objects = new PortalObjects();
        PortalRegion region;
        private int lastRequest;
        private int lastSeen = ticks;
        private int firstFrame = -1;
        private int failedAt;
        private boolean failed;

        View(UUID id, ClientWorld world) {
            this.id = id;
            this.world = world;
        }

        private void watch(boolean watching) {
            if (MinecraftClient.getInstance().getNetworkHandler() == null || !ClientPlayNetworking.canSend(PortalViewStream.WATCH)) {
                return;
            }
            if (!this.watching && watching) {
                token = ++nextToken;
                streamed.clear();
                acknowledged = false;
            }
            this.watching = watching;
            var buf = PacketByteBufs.create();
            buf.writeUuid(id);
            buf.writeInt(token);
            buf.writeBoolean(watching);
            ClientPlayNetworking.send(PortalViewStream.WATCH, buf);
            lastRequest = ticks;
        }

        private void suspend() {
            if (watching) {
                watch(false);
            }
            firstFrame = -1;
        }

        private void capture(MinecraftClient client) {
            if (region == null || ready()) {
                return;
            }
            try {
                if (client.player.squaredDistanceTo(region.center) <= 16 * 16) {
                    int budget = 4;
                    for (int i = 0; i < PortalViewStream.COLUMN_COUNT && budget > 0; i++) {
                        int index = cursor;
                        cursor = (cursor + 1) % PortalViewStream.COLUMN_COUNT;
                        if (received.get(index)) {
                            continue;
                        }
                        var chunk = world.getChunkManager().getWorldChunk(region.minX + index % PortalViewStream.SIDE,
                                region.minZ + index / PortalViewStream.SIDE);
                        if (chunk != null) {
                            accept(index, PortalViewStream.encode(chunk, region.minY, region.minY + region.height));
                            budget--;
                        }
                    }
                }
                if (terrain.failed()) {
                    close(false);
                } else {
                    terrain.advance(region);
                }
            } catch (RuntimeException error) {
                fail(error);
            }
        }

        private void accept(int index, byte[] bytes) {
            int changes = region.read(index, bytes);
            received.set(index);
            terrain.changed(region, index, changes);
        }

        private void receive(MinecraftClient client, BlockPos exit, Vec3d tip, float yaw, int index, byte[] bytes) {
            if (failed || portal == null || portal.isRemoved() || portal.closingAge() >= 0) {
                return;
            }
            try {
                if (region == null) {
                    region = new PortalRegion(client.world, exit, tip, yaw);
                }
                accept(index, bytes);
                streamed.set(index);
                acknowledgeReveal();
            } catch (RuntimeException e) {
                fail(e);
            }
        }

        private void prepare() {
            if (failed || portal.closingAge() >= 0 || region == null) {
                return;
            }
            if (terrain.failed()) {
                close(true);
            } else {
                terrain.advance(region);
            }
        }

        boolean ready() {
            return received.cardinality() == PortalViewStream.COLUMN_COUNT && terrain.ready();
        }

        boolean exposed() {
            return portal != null && portal.partner() != null && !needsMask(portal)
                    && (firstFrame < 0 || ticks - firstFrame >= MELT_TICKS)
                    && portal.closingAge() < 0 && ready();
        }

        private void acknowledgeReveal() {
            if (acknowledged || !watching || portal.revealed() || !REVEALED.contains(id)
                    || streamed.cardinality() != PortalViewStream.COLUMN_COUNT
                    || !ClientPlayNetworking.canSend(PortalViewStream.REVEAL)) {
                return;
            }
            var buf = PacketByteBufs.create();
            buf.writeUuid(id);
            buf.writeInt(token);
            ClientPlayNetworking.send(PortalViewStream.REVEAL, buf);
            acknowledged = true;
        }

        float reveal(float delta) {
            if (firstFrame < 0) {
                if (!needsMask(portal)) {
                    return 1;
                }
                if (portal.openingAge() < PendantPortalEntity.EXPAND_TICKS || portal.closingAge() >= 0) {
                    return 0;
                }
                revealPair(id, portal.partner());
                acknowledgeReveal();
                firstFrame = ticks;
                return 0;
            }
            float progress = MathHelper.clamp((ticks - firstFrame + delta) / MELT_TICKS, 0, 1);
            if (progress >= 1) {
                firstFrame = -1;
            }
            return progress;
        }

        void fail(RuntimeException error) {
            sparkle_craft.LOGGER.error("Could not display the view through portal {}", id, error);
            close(true);
        }

        private void retire() {
            if (passage != null && passage.view == this && passage.confirmed && !failed) {
                suspend();
            } else {
                close(true);
            }
        }

        private void close(boolean unsubscribe) {
            if (failed) {
                return;
            }
            if (unsubscribe && watching) {
                watch(false);
            }
            failed = true;
            failedAt = ticks;
            terrain.close();
            region = null;
        }
    }
}
