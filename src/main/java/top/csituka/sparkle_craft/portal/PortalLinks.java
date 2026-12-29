package top.csituka.sparkle_craft.portal;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentState;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class PortalLinks extends PersistentState {
    record Link(UUID owner, UUID destination, boolean revealed) {}

    private final Map<UUID, Link> links = new HashMap<>();

    static PortalLinks get(ServerWorld world) {
        return world.getServer().getOverworld().getPersistentStateManager()
                .getOrCreate(PortalLinks::read, PortalLinks::new, "sparkle_craft_portals");
    }

    Link find(UUID id) {
        return links.get(id);
    }

    void connect(UUID id, UUID owner, UUID destination) {
        links.put(id, new Link(owner, destination, false));
        markDirty();
    }

    void reveal(ServerWorld world, UUID id) {
        Link link = links.get(id);
        if (link == null || link.revealed()) {
            return;
        }
        links.put(id, new Link(link.owner(), link.destination(), true));
        markDirty();
        if (world.getEntity(id) instanceof PendantPortalEntity origin) {
            origin.hideMask();
        }
        if (world.getEntity(link.destination()) instanceof PendantPortalEntity destination) {
            destination.hideMask();
        }
    }

    boolean recall(ServerPlayerEntity player, UUID id) {
        Link link = links.get(id);
        if (link == null) {
            return true;
        }
        if (!link.owner().equals(player.getUuid())) {
            return false;
        }
        links.remove(id);
        markDirty();
        for (ServerWorld world : player.getServerWorld().getServer().getWorlds()) {
            close(world, id);
            close(world, link.destination());
        }
        return true;
    }

    private static void close(ServerWorld world, UUID id) {
        if (world.getEntity(id) instanceof PendantPortalEntity portal) {
            portal.beginClosing();
        }
    }

    private static PortalLinks read(NbtCompound nbt) {
        PortalLinks state = new PortalLinks();
        for (NbtElement element : nbt.getList("Links", NbtElement.COMPOUND_TYPE)) {
            NbtCompound entry = (NbtCompound) element;
            state.links.put(entry.getUuid("Origin"), new Link(entry.getUuid("Owner"), entry.getUuid("Destination"),
                    entry.getBoolean("Revealed")));
        }
        return state;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList list = new NbtList();
        links.forEach((id, link) -> {
            NbtCompound entry = new NbtCompound();
            entry.putUuid("Origin", id);
            entry.putUuid("Owner", link.owner());
            entry.putUuid("Destination", link.destination());
            entry.putBoolean("Revealed", link.revealed());
            list.add(entry);
        });
        nbt.put("Links", list);
        return nbt;
    }
}
