package top.csituka.sparkle_craft.portal;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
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
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.world.World;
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
    private static final Identifier PORTAL_ID = new Identifier(sparkle_craft.MOD_ID, "pendant_portal");
    public static final EntityType<PendantPortalEntity> PORTAL = EntityType.Builder
            .create(PendantPortalEntity::new, SpawnGroup.MISC)
            .setDimensions(PendantPortalEntity.WIDTH, PendantPortalEntity.HEIGHT)
            .disableSummon().disableSaving().makeFireImmune().maxTrackingRange(6).build(PORTAL_ID.toString());

    private static final Map<UUID, Menu> MENUS = new HashMap<>();

    public record Destination(boolean structure, Identifier id) {
        public Text name() {
            String key = id.toTranslationKey(structure ? "structure" : "biome");
            return Text.translatableWithFallback(key, id.getPath().replace('_', ' '));
        }
    }

    private record Menu(int token, Hand hand, RegistryKey<World> world, int expires, List<Destination> choices) {}

    public static void register() {
        Registry.register(Registries.ENTITY_TYPE, PORTAL_ID, PORTAL);
        ServerPlayNetworking.registerGlobalReceiver(SELECT, (server, player, handler, buf, sender) -> {
            int token = buf.readInt();
            int index = buf.readVarInt();
            server.execute(() -> select(player, token, index));
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> MENUS.remove(handler.player.getUuid()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> MENUS.clear());
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof PendantPortalEntity portal) {
                portal.returnCore();
            }
        });
    }

    public static void use(ServerPlayerEntity player, Hand hand) {
        ServerWorld world = player.getServerWorld();
        ItemStack stack = player.getStackInHand(hand);
        UUID portalId = TrianglePendantItem.portalId(stack);
        if (portalId != null) {
            if (world.getEntity(portalId) instanceof PendantPortalEntity portal && portal.belongsTo(player)) {
                portal.discard();
                return;
            }
            TrianglePendantItem.restoreCore(stack);
        }

        List<Destination> choices = new ArrayList<>();
        var manager = world.getChunkManager();
        for (var biome : manager.getChunkGenerator().getBiomeSource().getBiomes()) {
            biome.getKey().ifPresent(key -> choices.add(new Destination(false, key.getValue())));
        }
        if (world.getServer().getSaveProperties().getGeneratorOptions().shouldGenerateStructures()) {
            var placements = manager.getStructurePlacementCalculator();
            world.getRegistryManager().get(RegistryKeys.STRUCTURE).streamEntries()
                    .filter(entry -> !placements.getPlacements(entry).isEmpty())
                    .forEach(entry -> choices.add(new Destination(true, entry.registryKey().getValue())));
        }
        int token = player.getRandom().nextInt();
        MENUS.put(player.getUuid(), new Menu(token, hand, world.getRegistryKey(),
                world.getServer().getTicks() + 2400, choices));
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(token);
        buf.writeCollection(choices, (packet, target) -> {
            packet.writeBoolean(target.structure());
            packet.writeIdentifier(target.id());
        });
        ServerPlayNetworking.send(player, OPEN, buf);
    }

    private static void select(ServerPlayerEntity player, int token, int index) {
        Menu menu = MENUS.get(player.getUuid());
        if (menu == null || menu.token() != token) {
            return;
        }
        MENUS.remove(player.getUuid());
        ServerWorld world = player.getServerWorld();
        ItemStack stack = player.getStackInHand(menu.hand());
        if (index < 0 || index >= menu.choices().size() || player.isDisconnected()
                || !player.isAlive() || player.isSpectator() || player.hasVehicle()
                || world.getRegistryKey() != menu.world() || world.getServer().getTicks() > menu.expires()
                || !stack.isOf(ModItems.TRIANGLE_PENDANT) || TrianglePendantItem.portalId(stack) != null
                || player.getItemCooldownManager().isCoolingDown(stack.getItem())) {
            player.sendMessage(Text.translatable("message.sparkle-craft.pendant.invalid"), true);
            return;
        }
        PendantPortalEntity.launch(player, menu.hand(), menu.choices().get(index));
    }
}
