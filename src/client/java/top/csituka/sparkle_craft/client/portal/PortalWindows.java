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
import net.minecraft.client.render.BlockBreakingInfo;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.packet.s2c.play.BlockBreakingProgressS2CPacket;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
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
    private static final Map<UUID, View> VIEWS = new HashMap<>();
    private static final Set<UUID> REVEALED = new HashSet<>();
    private static final Set<Integer> PORTAL_IDS = new HashSet<>();
    private static PortalHandoff passage;
    private static PendantPortalEntity approaching;
    private static int nextToken;
    static int ticks;

    record Surface(PendantPortalEntity portal, Matrix4f pose, float size, double distance) {}

    public static void register() {
        PortalScene.register();
        PortalMovement.register();
        ClientPlayNetworking.registerGlobalReceiver(PortalViewStream.ENVIRONMENT, (client, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            var environment = PortalViewStream.Environment.read(buf);
            client.execute(() -> {
                View view = VIEWS.get(id);
                if (client.getNetworkHandler() == handler && view != null && view.watching && view.token == token
                        && view.world == client.world && !view.failed) {
                    view.initialize(client, environment);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(PortalViewStream.COLUMN, (client, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            int index = buf.readUnsignedByte();
            byte[] bytes = buf.readByteArray(PortalViewStream.MAX_COLUMN_BYTES);
            client.execute(() -> {
                View view = VIEWS.get(id);
                if (client.getNetworkHandler() == handler && view != null && view.active(client, token)
                        && index < PortalViewStream.COLUMN_COUNT) {
                    view.receive(index, bytes);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(PortalViewStream.BLOCKS, (client, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            List<BlockUpdateS2CPacket> updates = buf.readCollection(
                    PacketByteBuf.getMaxValidator(ArrayList::new, PortalViewStream.MAX_BLOCK_CHANGES), BlockUpdateS2CPacket::new);
            List<BlockBreakingProgressS2CPacket> progress = buf.readCollection(
                    PacketByteBuf.getMaxValidator(ArrayList::new, PortalViewStream.MAX_BREAKERS), BlockBreakingProgressS2CPacket::new);
            List<BlockUpdateS2CPacket> broken = buf.readCollection(
                    PacketByteBuf.getMaxValidator(ArrayList::new, PortalViewStream.MAX_BREAK_EFFECTS), BlockUpdateS2CPacket::new);
            client.execute(() -> {
                View view = VIEWS.get(id);
                if (client.getNetworkHandler() == handler && view != null && view.active(client, token)) {
                    view.updateBlocks(updates, progress, broken);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(PortalEntityStream.ENTITIES, (client, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            int token = buf.readInt();
            byte[] bytes = buf.readByteArray(PortalEntityStream.MAX_BYTES);
            client.execute(() -> {
                View view = VIEWS.get(id);
                if (client.getNetworkHandler() == handler && view != null && view.active(client, token)) {
                    view.entities.receive(client, bytes);
                }
            });
        });
        WorldRenderEvents.BEFORE_ENTITIES.register(PortalWindows::render);
        WorldRenderEvents.LAST.register(context -> {
            if (passage != null && !passage.draw(context)) {
                endPassage();
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(PortalWindows::tick);
        ClientEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof PendantPortalEntity portal) {
                PORTAL_IDS.add(portal.getId());
                View view = VIEWS.get(portal.getUuid());
                if (view != null && view.world == world) {
                    view.portal = portal;
                    view.lastSeen = ticks;
                }
            }
        });
        ClientEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof PendantPortalEntity portal) {
                PORTAL_IDS.remove(portal.getId());
                if (portal.closingAge() >= 0) {
                    REVEALED.remove(portal.getUuid());
                    REVEALED.remove(portal.partner());
                    View reverse = VIEWS.get(portal.partner());
                    if (reverse != null && reverse.portal == null) {
                        VIEWS.remove(reverse.id);
                        reverse.retire();
                    }
                }
                View removed = VIEWS.get(entity.getUuid());
                if (removed != null && removed.portal == entity) {
                    if (portal.closingAge() < 0 && (removed.displayable() || reserved(removed))) {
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
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            clear(false);
            PortalLightmap.close();
        });
    }

    static boolean needsMask(PendantPortalEntity portal) {
        return portal.partner() != null && !portal.revealed() && !REVEALED.contains(portal.getUuid());
    }

    public static boolean needsFallback(PendantPortalEntity portal) {
        return portal.partner() != null && (!PortalScene.available() || !PORTAL_IDS.contains(portal.getId()));
    }

    private static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!PortalScene.available() || client.player == null) {
            return;
        }
        for (View view : VIEWS.values()) {
            if (reserved(view) && view.world == context.world()) {
                view.prepare();
            }
        }
        if (PORTAL_IDS.isEmpty()) {
            return;
        }
        Vec3d eye = context.camera().getPos();
        var frustum = context.frustum();
        List<Surface> visible = new ArrayList<>();
        for (int id : PORTAL_IDS) {
            if (!(context.world().getEntityById(id) instanceof PendantPortalEntity portal)
                    || portal.isRemoved() || portal.partner() == null) {
                continue;
            }
            if (frustum != null && !client.getEntityRenderDispatcher().shouldRender(portal, frustum, eye.x, eye.y, eye.z)) {
                continue;
            }
            BlockPos pos = portal.getBlockPos();
            if (!context.world().isOutOfHeightLimit(pos) && !context.worldRenderer().isRenderingReady(pos)) {
                continue;
            }
            PortalPose animation = PortalPose.of(portal, context.tickDelta());
            if (animation != null) {
                visible.add(new Surface(portal, animation.surfaceMatrix(context.matrixStack(), eye, context.tickDelta()),
                        animation.surfaceSize(), client.player.squaredDistanceTo(portal)));
            }
        }
        if (visible.isEmpty()) {
            return;
        }
        visible.sort(Comparator.comparingDouble(Surface::distance));
        try (PortalRenderState state = new PortalRenderState()) {
            if (approaching == null && passage == null && ClientPlayNetworking.canSend(PortalViewStream.WATCH)) {
                select(visible);
            }
            for (Surface surface : visible) {
                View view = VIEWS.get(surface.portal().getUuid());
                if (view != null && view.portal == null && view.world == surface.portal().getWorld()) {
                    view.portal = surface.portal();
                    view.lastSeen = ticks;
                }
                if (view != null && view.portal != surface.portal()) {
                    view = null;
                } else if (view != null && !reserved(view)) {
                    view.prepare();
                }
                if (surface.size() > 0) {
                    PortalScene.draw(context, surface, view, state);
                }
            }
        }
    }

    private static void select(List<Surface> visible) {
        var selected = visible.stream().filter(s -> s.portal().closingAge() < 0
                        && s.distance() <= MathHelper.square(PortalViewStream.VIEW_DISTANCE))
                .limit(PortalViewStream.MAX_VIEWS).map(Surface::portal).toList();
        List<UUID> ids = selected.stream().map(PendantPortalEntity::getUuid).toList();
        for (PendantPortalEntity portal : selected) {
            View view = track(portal.getUuid(), portal.partner(), (ClientWorld) portal.getWorld(), ids);
            if (view != null) {
                view.portal = portal;
            }
        }
    }

    private static View track(UUID id, UUID partner, ClientWorld world, List<UUID> selected) {
        View view = VIEWS.get(id);
        if (view == null) {
            if (VIEWS.size() >= PortalViewStream.MAX_VIEWS) {
                View oldest = VIEWS.values().stream().filter(v -> !selected.contains(v.id))
                        .min(Comparator.comparingInt(v -> v.portal == null ? Integer.MIN_VALUE : v.lastSeen)).orElse(null);
                if (oldest == null) {
                    return null;
                }
                VIEWS.remove(oldest.id);
                oldest.retire();
            }
            view = new View(id, partner, world);
            for (int entityId : PORTAL_IDS) {
                if (world.getEntityById(entityId) instanceof PendantPortalEntity portal && id.equals(portal.getUuid())) {
                    view.portal = portal;
                    break;
                }
            }
            VIEWS.put(id, view);
        }
        if (view.world != world || !view.partner.equals(partner)) {
            return null;
        }
        if (!view.watching && !view.failed) {
            view.watch(true);
        }
        view.lastSeen = ticks;
        return view;
    }

    private static PendantPortalEntity preparePair(MinecraftClient client) {
        if (PORTAL_IDS.isEmpty() || client.player == null || client.world == null || client.getNetworkHandler() == null || !PortalScene.available()
                || !ClientPlayNetworking.canSend(PortalViewStream.WATCH)) {
            return null;
        }
        PendantPortalEntity nearest = null;
        double range = MathHelper.square(PortalViewStream.PREPARE_RETURN_DISTANCE);
        for (int id : PORTAL_IDS) {
            if (client.world.getEntityById(id) instanceof PendantPortalEntity portal && !portal.isRemoved()
                    && portal.closingAge() < 0 && portal.partner() != null) {
                double distance = client.player.squaredDistanceTo(portal);
                if (distance <= range) {
                    nearest = portal;
                    range = distance;
                }
            }
        }
        if (nearest != null) {
            UUID id = nearest.getUuid();
            UUID partner = nearest.partner();
            List<UUID> pair = List.of(id, partner);
            View view = track(id, partner, client.world, pair);
            View reverse = track(partner, id, client.world, pair);
            if (view != null) {
                view.portal = nearest;
                if (reverse != null && !reverse.failed && reverse.region == null && view.home != null) {
                    ClientWorld local = client.world;
                    reverse.initialize(client, new PortalViewStream.Environment(local.getRegistryKey(), local.getDimensionKey(),
                            0, view.home, view.exit, nearest.getPos(), nearest.facing(), local.getTime(), local.getTimeOfDay(),
                            local.getGameRules().getBoolean(GameRules.DO_DAYLIGHT_CYCLE), local.getRainGradient(1), local.getThunderGradient(1)));
                }
            }
        }
        return nearest;
    }

    private static boolean reserved(View view) {
        if (passage != null) {
            return passage.view == view || passage.reverse == view;
        }
        return approaching != null && (view.id.equals(approaching.getUuid()) || view.id.equals(approaching.partner()));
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
        approaching = passage == null ? preparePair(client) : null;
        VIEWS.values().removeIf(view -> {
            if (view.world != client.world || client.player == null || (view.failed && ticks - view.failedAt >= 120)) {
                view.retire();
                return true;
            }
            if (view.watching || passage != null && passage.view == view) {
                view.entities.tick();
                view.breaking.values().removeIf(info -> ticks - info.getLastUpdateTick() > 400);
            }
            if (reserved(view) && !view.failed && (view.portal == null || view.portal.closingAge() < 0)) {
                view.lastSeen = ticks;
                view.keepWatching();
                view.capture(client);
                view.prepare();
                return false;
            }
            if (view.portal == null) {
                if (ticks - view.lastSeen > DETACHED_VIEW_TIMEOUT || view.failed) {
                    view.retire();
                    return true;
                }
                view.suspend();
                return false;
            }
            boolean distant = client.player.squaredDistanceTo(view.portal) > MathHelper.square(PortalViewStream.VIEW_DISTANCE);
            if (view.portal.isRemoved() || (!view.displayable() && (distant || ticks - view.lastSeen > UNFINISHED_VIEW_TIMEOUT))) {
                view.retire();
                return true;
            }
            if (distant) {
                view.suspend();
            } else if (!view.failed && view.portal.closingAge() < 0) {
                view.keepWatching();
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

    static View reverse(View view) {
        View reverse = VIEWS.get(view.partner);
        return reverse != null && reverse.world == view.world && reverse.partner.equals(view.id) ? reverse : null;
    }

    static void switchWorld(ClientWorld world, UUID source, UUID destination) {
        PORTAL_IDS.clear();
        approaching = null;
        View arrival = VIEWS.get(source);
        if (arrival != null && arrival.entities.world != null && arrival.entities.world.getRegistryKey() == world.getRegistryKey()) {
            arrival.entities.world.seedWorld(world);
        }
        VIEWS.values().removeIf(view -> {
            if (view.id.equals(source) || view.id.equals(destination)) {
                view.portal = null;
                view.world = world;
                view.lastSeen = ticks;
                return false;
            }
            view.close(true);
            return true;
        });
    }

    static void arrive(UUID source, UUID destination) {
        View view = VIEWS.get(source);
        if (passage != null && passage.view == view && !passage.confirmed) {
            passage = null;
        } else {
            endPassage();
        }
        if (view != null && view.partner.equals(destination) && view.displayable()
                && view.region.world.getRegistryKey() == view.world.getRegistryKey()) {
            track(destination, source, view.world, List.of(source, destination));
            passage = new PortalHandoff(view, true, false);
        } else {
            PortalScene.releasePassage();
        }
    }

    static void endPassage() {
        if (passage != null) {
            View view = passage.view;
            passage = null;
            PortalScene.releasePassage();
            if (VIEWS.get(view.id) != view) {
                view.close(false);
            }
        }
    }

    static void clear(boolean unsubscribe) {
        endPassage();
        VIEWS.values().forEach(view -> view.close(unsubscribe));
        VIEWS.clear();
        approaching = null;
        if (!unsubscribe) {
            PORTAL_IDS.clear();
            PortalMovement.expire(null);
            REVEALED.clear();
        }
        PortalScene.release();
    }

    static final class View {
        private final UUID id;
        private final UUID partner;
        private ClientWorld world;
        PendantPortalEntity portal;
        private int token;
        private boolean watching;
        private BlockPos home;
        private BlockPos exit;
        private int cursor;
        private final BitSet received = new BitSet(PortalViewStream.COLUMN_COUNT);
        private final BitSet streamed = new BitSet(PortalViewStream.COLUMN_COUNT);
        private boolean acknowledged;
        final PortalSky sky = new PortalSky();
        final PortalTerrain terrain = new PortalTerrain();
        final PortalEntities entities = new PortalEntities();
        final PortalObjects objects = new PortalObjects();
        final Map<Integer, BlockBreakingInfo> breaking = new HashMap<>();
        PortalRegion region;
        private int lastRequest;
        private int lastSeen = ticks;
        private int firstFrame = -1;
        private int failedAt;
        private boolean failed;

        View(UUID id, UUID partner, ClientWorld world) {
            this.id = id;
            this.partner = partner;
            this.world = world;
        }

        private void watch(boolean watching) {
            if (MinecraftClient.getInstance().getNetworkHandler() == null || !ClientPlayNetworking.canSend(PortalViewStream.WATCH)) {
                return;
            }
            if (!this.watching && watching) {
                token = ++nextToken;
                streamed.clear();
                entities.clear();
                breaking.clear();
                acknowledged = false;
            }
            this.watching = watching;
            var buf = PacketByteBufs.create();
            buf.writeUuid(id);
            buf.writeUuid(partner);
            buf.writeInt(token);
            buf.writeBoolean(watching);
            ClientPlayNetworking.send(PortalViewStream.WATCH, buf);
            lastRequest = ticks;
        }

        private void keepWatching() {
            if (!watching || ticks - lastRequest >= (streamed.isEmpty() ? 5 : 20)) {
                watch(true);
            }
        }

        private void suspend() {
            if (watching) {
                watch(false);
            }
            firstFrame = -1;
        }

        private void capture(MinecraftClient client) {
            if (region == null || world.getRegistryKey() != region.world.getRegistryKey()
                    || received.cardinality() == PortalViewStream.COLUMN_COUNT) {
                return;
            }
            try {
                if (client.player.squaredDistanceTo(region.center) <= MathHelper.square(PortalViewStream.PREPARE_RETURN_DISTANCE)) {
                    int budget = received.isEmpty() ? 9 : 5;
                    for (int i = 0; i < PortalViewStream.COLUMN_COUNT && budget > 0; i++) {
                        int index = PortalViewStream.columnAt(cursor);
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
            } catch (RuntimeException error) {
                fail(error);
            }
        }

        private boolean active(MinecraftClient client, int token) {
            return watching && this.token == token && !failed && world == client.world && region != null
                    && (portal == null || !portal.isRemoved() && portal.closingAge() < 0);
        }

        private void updateBlocks(List<BlockUpdateS2CPacket> updates, List<BlockBreakingProgressS2CPacket> progress,
                                  List<BlockUpdateS2CPacket> broken) {
            if (entities.world != null && displayable()) {
                broken.forEach(event -> entities.world.addBlockBreakParticles(event.getPos(), event.getState()));
            }
            BitSet copied = new BitSet();
            for (BlockUpdateS2CPacket update : updates) {
                BlockPos pos = update.getPos();
                if (region.updateBlock(pos, update.getState(), copied)) {
                    terrain.blockChanged(region, pos);
                }
            }
            for (BlockBreakingProgressS2CPacket packet : progress) {
                int id = packet.getEntityId();
                int stage = packet.getProgress();
                if (stage < 0 || stage > 9) {
                    breaking.remove(id);
                } else {
                    BlockBreakingInfo info = new BlockBreakingInfo(id, packet.getPos());
                    info.setStage(stage);
                    info.setLastUpdateTick(ticks);
                    breaking.put(id, info);
                }
            }
            breaking.values().removeIf(info -> region.getBlockState(info.getPos()).isAir());
            if (!copied.isEmpty()) {
                prepare();
            }
        }

        private void accept(int index, byte[] bytes) {
            int changes = region.read(index, bytes);
            received.set(index);
            terrain.changed(region, index, changes);
        }

        private void initialize(MinecraftClient client, PortalViewStream.Environment environment) {
            try {
                home = environment.home();
                exit = environment.exit();
                region = entities.initialize(client, environment);
            } catch (RuntimeException e) {
                fail(e);
            }
        }

        private void receive(int index, byte[] bytes) {
            try {
                accept(index, bytes);
                streamed.set(index);
                acknowledgeReveal();
            } catch (RuntimeException e) {
                fail(e);
            }
        }

        private void prepare() {
            if (failed || region == null || portal != null && portal.closingAge() >= 0) {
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

        boolean displayable() {
            return ready() || terrain.nearReady() && (REVEALED.contains(id) || portal != null && portal.revealed());
        }

        boolean exposed() {
            return portal != null && portal.partner() != null && !needsMask(portal)
                    && (firstFrame < 0 || ticks - firstFrame >= MELT_TICKS)
                    && portal.closingAge() < 0 && displayable();
        }

        private void acknowledgeReveal() {
            if (acknowledged || !watching || portal == null || portal.revealed() || !REVEALED.contains(id)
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
            sky.close();
            terrain.close();
            entities.clear();
            entities.world = null;
            breaking.clear();
            region = null;
        }
    }
}
