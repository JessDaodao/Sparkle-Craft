package top.csituka.sparkle_craft.portal;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentState;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

final class PortalLinks extends PersistentState {
    record Link(UUID destination, boolean revealed) {}

    private final Map<UUID, Link> links = new HashMap<>();

    static PortalLinks get(ServerWorld world) {
        return world.getServer().getOverworld().getPersistentStateManager()
                .getOrCreate(PortalLinks::read, PortalLinks::new, "sparkle_craft_portals");
    }

    Link find(UUID id) {
        return links.get(id);
    }

    void connect(UUID id, UUID destination) {
        links.put(id, new Link(destination, false));
        markDirty();
    }

    void reveal(ServerWorld world, UUID id) {
        Link link = links.get(id);
        if (link == null || link.revealed()) {
            return;
        }
        links.put(id, new Link(link.destination(), true));
        markDirty();
        forEachEnd(world, id, link, PendantPortalEntity::hideMask);
    }

    void recall(ServerWorld world, UUID id) {
        Link link = links.remove(id);
        if (link != null) {
            markDirty();
            forEachEnd(world, id, link, PendantPortalEntity::beginClosing);
        }
    }

    private static void forEachEnd(ServerWorld world, UUID id, Link link, Consumer<PendantPortalEntity> action) {
        for (ServerWorld dimension : world.getServer().getWorlds()) {
            if (dimension.getEntity(id) instanceof PendantPortalEntity origin) {
                action.accept(origin);
            }
            if (dimension.getEntity(link.destination()) instanceof PendantPortalEntity destination) {
                action.accept(destination);
            }
        }
    }

    private static PortalLinks read(NbtCompound nbt) {
        PortalLinks state = new PortalLinks();
        for (NbtElement element : nbt.getList("Links", NbtElement.COMPOUND_TYPE)) {
            NbtCompound entry = (NbtCompound) element;
            state.links.put(entry.getUuid("Origin"), new Link(entry.getUuid("Destination"),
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
            entry.putUuid("Destination", link.destination());
            entry.putBoolean("Revealed", link.revealed());
            list.add(entry);
        });
        nbt.put("Links", list);
        return nbt;
    }
}
