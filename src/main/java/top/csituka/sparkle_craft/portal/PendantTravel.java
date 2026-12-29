package top.csituka.sparkle_craft.portal;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.world.World;
import net.minecraft.world.dimension.DimensionType;
import top.csituka.sparkle_craft.item.ModItems;
import top.csituka.sparkle_craft.item.TrianglePendantItem;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class PendantTravel {
    public static final Identifier OPEN = new Identifier(sparkle_craft.MOD_ID, "pendant_open");
    public static final Identifier SELECT = new Identifier(sparkle_craft.MOD_ID, "pendant_select");
    public static final Identifier WAYPOINTS = new Identifier(sparkle_craft.MOD_ID, "pendant_waypoints");
    public static final Identifier RESULT = new Identifier(sparkle_craft.MOD_ID, "pendant_result");
    public static final Identifier FINISH = new Identifier(sparkle_craft.MOD_ID, "pendant_finish");
    static final SoundEvent PORTAL_OPEN = SoundEvent.of(new Identifier(sparkle_craft.MOD_ID, "entity.pendant_portal.open"));
    private static final Identifier PORTAL_ID = new Identifier(sparkle_craft.MOD_ID, "pendant_portal");
    public static final EntityType<PendantPortalEntity> PORTAL = EntityType.Builder
            .create(PendantPortalEntity::new, SpawnGroup.MISC)
            .setDimensions(PendantPortalEntity.WIDTH, PendantPortalEntity.HEIGHT)
            .disableSummon().makeFireImmune().maxTrackingRange(6).build(PORTAL_ID.toString());

    private static final Map<UUID, Menu> MENUS = new HashMap<>();

    public sealed interface Destination permits Place, PendantWaypoint {
        Text name();
    }

    public record Place(boolean structure, Identifier id) implements Destination {
        @Override
        public Text name() {
            String key = id.toTranslationKey(structure ? "structure" : "biome");
            return Text.translatableWithFallback(key, id.getPath().replace('_', ' '));
        }
    }

    public record Destinations(RegistryKey<World> world, RegistryKey<DimensionType> type,
                               List<Place> choices, List<PendantWaypoint> points) {
        private static void write(PacketByteBuf buf, Destinations options) {
            buf.writeRegistryKey(options.world);
            buf.writeRegistryKey(options.type);
            buf.writeCollection(options.choices, (packet, target) -> {
                packet.writeBoolean(target.structure());
                packet.writeIdentifier(target.id());
            });
            buf.writeCollection(options.points, PendantWaypoint::write);
        }

        public static Destinations read(PacketByteBuf buf) {
            return new Destinations(buf.readRegistryKey(RegistryKeys.WORLD), buf.readRegistryKey(RegistryKeys.DIMENSION_TYPE),
                    buf.readList(packet -> new Place(packet.readBoolean(), packet.readIdentifier())), PendantWaypoint.readList(buf));
        }
    }

    public enum Result { FOUND, LAUNCHED, BLOCKED, NOT_FOUND, INVALID, TOO_CLOSE, WAYPOINT_BLOCKED, INVALID_POSITION }

    public static void register() {
        Registry.register(Registries.ENTITY_TYPE, PORTAL_ID, PORTAL);
        Registry.register(Registries.SOUND_EVENT, PORTAL_OPEN.getId(), PORTAL_OPEN);
        PortalViewStream.register();
        ServerPlayNetworking.registerGlobalReceiver(SELECT, (server, player, handler, buf, sender) -> {
            int token = buf.readInt();
            int dimension = buf.readVarInt();
            int index = buf.readVarInt();
            server.execute(() -> {
                Menu menu = MENUS.get(player.getUuid());
                if (menu != null && menu.token == token) {
                    menu.select(dimension, index);
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(WAYPOINTS, (server, player, handler, buf, sender) -> {
            int token = buf.readInt();
            int dimension = buf.readVarInt();
            int index = buf.readVarInt();
            PendantWaypoint point = buf.readNullable(PendantWaypoint::read);
            server.execute(() -> {
                Menu menu = MENUS.get(player.getUuid());
                if (menu != null && menu.token == token) {
                    menu.edit(dimension, index, point);
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(FINISH, (server, player, handler, buf, sender) -> {
            int token = buf.readInt();
            boolean launch = buf.readBoolean();
            server.execute(() -> {
                Menu menu = MENUS.get(player.getUuid());
                if (menu != null && menu.token == token) {
                    if (launch) {
                        menu.launch();
                    } else {
                        removeMenu(player);
                    }
                }
            });
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> MENUS.values().removeIf(Menu::tick));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> removeMenu(handler.player));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            MENUS.values().forEach(Menu::release);
            MENUS.clear();
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof PendantPortalEntity portal) {
                portal.onLoad(world);
            }
        });
    }

    private static void removeMenu(ServerPlayerEntity player) {
        Menu menu = MENUS.remove(player.getUuid());
        if (menu != null) {
            menu.release();
        }
    }

    public static boolean isActive(ServerWorld world, UUID id) {
        return PortalLinks.get(world).find(id) != null;
    }

    public static void use(ServerPlayerEntity player, Hand hand) {
        removeMenu(player);
        ServerWorld world = player.getServerWorld();
        ItemStack stack = player.getStackInHand(hand);
        UUID portalId = TrianglePendantItem.portalId(stack);
        if (portalId != null) {
            PortalLinks.get(world).recall(world, portalId);
            TrianglePendantItem.restoreCore(stack);
            return;
        }

        List<Destinations> dimensions = new ArrayList<>();
        dimensions.add(destinations(world, stack));
        for (ServerWorld target : world.getServer().getWorlds()) {
            if (target != world && (target.getRegistryKey() != World.NETHER || world.getServer().isNetherAllowed())) {
                dimensions.add(destinations(target, stack));
            }
        }
        int token = player.getRandom().nextInt();
        MENUS.put(player.getUuid(), new Menu(token, player, hand, dimensions));
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(token);
        buf.writeCollection(dimensions, Destinations::write);
        ServerPlayNetworking.send(player, OPEN, buf);
    }

    private static Destinations destinations(ServerWorld world, ItemStack stack) {
        List<Place> choices = new ArrayList<>();
        var manager = world.getChunkManager();
        for (var biome : manager.getChunkGenerator().getBiomeSource().getBiomes()) {
            biome.getKey().ifPresent(key -> choices.add(new Place(false, key.getValue())));
        }
        if (world.getServer().getSaveProperties().getGeneratorOptions().shouldGenerateStructures()) {
            var placements = manager.getStructurePlacementCalculator();
            world.getRegistryManager().get(RegistryKeys.STRUCTURE).streamEntries()
                    .filter(entry -> !placements.getPlacements(entry).isEmpty())
                    .forEach(entry -> choices.add(new Place(true, entry.registryKey().getValue())));
        }
        return new Destinations(world.getRegistryKey(), world.getDimensionKey(), choices, PendantWaypoint.load(stack, world));
    }

    private static final class Menu {
        private static final int MENU_TICKS = 2400;
        private static final int SEARCH_TICKS = 500;
        private final int token;
        private final ServerPlayerEntity player;
        private final ServerWorld world;
        private final Hand hand;
        private final ItemStack pendant;
        private final List<Destinations> dimensions;
        private DestinationSearch search;
        private DestinationSearch.Landing landing;
        private int expires;

        private Menu(int token, ServerPlayerEntity player, Hand hand, List<Destinations> dimensions) {
            this.token = token;
            this.player = player;
            this.world = player.getServerWorld();
            this.hand = hand;
            this.pendant = player.getStackInHand(hand);
            this.dimensions = dimensions;
            expires = world.getServer().getTicks() + MENU_TICKS;
        }

        private boolean valid() {
            return !player.isDisconnected() && player.isAlive() && !player.isSpectator() && !player.hasVehicle()
                    && player.getServerWorld() == world && player.getStackInHand(hand) == pendant
                    && pendant.isOf(ModItems.TRIANGLE_PENDANT) && TrianglePendantItem.portalId(pendant) == null
                    && !player.getItemCooldownManager().isCoolingDown(pendant.getItem());
        }

        private ServerWorld targetWorld(int dimension) {
            ServerWorld target = dimension >= 0 && dimension < dimensions.size()
                    ? world.getServer().getWorld(dimensions.get(dimension).world()) : null;
            if (target == null || !valid() || world.getServer().getTicks() >= expires) {
                send(Result.INVALID);
                removeMenu(player);
                return null;
            }
            return search == null ? target : null;
        }

        private void edit(int dimension, int index, PendantWaypoint point) {
            ServerWorld target = targetWorld(dimension);
            if (target == null) {
                return;
            }
            List<PendantWaypoint> points = dimensions.get(dimension).points();
            boolean adding = index == points.size() && point != null && points.size() < PendantWaypoint.MAX_COUNT;
            boolean existing = index >= 0 && index < points.size();
            boolean validPoint = point == null || (!point.label().isEmpty() && point.hasUniqueName(points, index));
            if ((!adding && !existing) || !validPoint) {
                send(Result.INVALID);
                removeMenu(player);
                return;
            }
            if (point != null && !point.inBounds(target)) {
                send(Result.INVALID_POSITION);
                return;
            }
            if (point == null) {
                points.remove(index);
            } else if (adding) {
                points.add(point);
            } else {
                points.set(index, point);
            }
            PendantWaypoint.save(pendant, target, points);
            player.getInventory().markDirty();
            expires = world.getServer().getTicks() + MENU_TICKS;
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeInt(token);
            buf.writeVarInt(dimension);
            buf.writeCollection(points, PendantWaypoint::write);
            ServerPlayNetworking.send(player, WAYPOINTS, buf);
        }

        private void select(int dimension, int index) {
            ServerWorld target = targetWorld(dimension);
            if (target == null) {
                return;
            }
            List<Place> choices = dimensions.get(dimension).choices();
            List<PendantWaypoint> points = dimensions.get(dimension).points();
            if (index < 0 || index >= choices.size() + points.size()) {
                send(Result.INVALID);
                removeMenu(player);
                return;
            }
            Destination destination = index < choices.size() ? choices.get(index) : points.get(index - choices.size());
            if (destination instanceof PendantWaypoint point) {
                if (!point.inBounds(target)) {
                    fail(Result.WAYPOINT_BLOCKED);
                    return;
                }
                if (target == world && DestinationSearch.tooClose(point.pos(), PendantPortalEntity.tipFor(player))) {
                    fail(Result.TOO_CLOSE);
                    return;
                }
            }
            try {
                search = new DestinationSearch(player, target, destination);
                expires = world.getServer().getTicks() + SEARCH_TICKS;
            } catch (RuntimeException error) {
                sparkle_craft.LOGGER.error("Failed to prepare pendant search for {}", destination, error);
                fail(Result.NOT_FOUND);
            }
        }

        private boolean tick() {
            boolean expired = world.getServer().getTicks() >= expires;
            if (!valid() || (search == null && expired)) {
                release();
                send(Result.INVALID);
                return true;
            }
            if (search == null) {
                return false;
            }
            if (expired) {
                fail(Result.NOT_FOUND);
            } else if (landing == null) {
                try {
                    landing = search.tick();
                    if (landing != null) {
                        expires = world.getServer().getTicks() + 100;
                        send(Result.FOUND);
                    } else if (search.exhausted()) {
                        fail(Result.NOT_FOUND);
                    }
                } catch (RuntimeException error) {
                    sparkle_craft.LOGGER.error("Failed to locate pendant destination", error);
                    fail(Result.NOT_FOUND);
                }
            }
            return false;
        }

        private void launch() {
            if (landing == null) {
                return;
            }
            if (!valid()) {
                send(Result.INVALID);
                removeMenu(player);
            } else if (!search.stillValid(landing, PendantPortalEntity.tipFor(player))) {
                fail(Result.NOT_FOUND);
            } else if (!PendantPortalEntity.launch(player, hand, search.world(), landing)) {
                fail(Result.BLOCKED);
            } else {
                removeMenu(player);
                send(Result.LAUNCHED);
            }
        }

        private void fail(Result result) {
            if (result == Result.NOT_FOUND && search != null && search.isWaypoint()) {
                result = Result.WAYPOINT_BLOCKED;
            }
            release();
            expires = world.getServer().getTicks() + MENU_TICKS;
            send(result);
        }

        private void release() {
            if (search != null) {
                search.release();
                search = null;
                landing = null;
            }
        }

        private void send(Result result) {
            if (!player.isDisconnected()) {
                PacketByteBuf buf = PacketByteBufs.create();
                buf.writeInt(token);
                buf.writeEnumConstant(result);
                ServerPlayNetworking.send(player, RESULT, buf);
            }
        }
    }
}
