package top.csituka.sparkle_craft.portal;

import net.minecraft.SharedConstants;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;

public record PendantWaypoint(String label, BlockPos pos) implements PendantTravel.Destination {
    public static final int MAX_COUNT = 32;
    public static final int MAX_NAME = 24;
    private static final String KEY = "SparkleWaypoints";

    public PendantWaypoint {
        label = SharedConstants.stripInvalidChars(label).strip();
        pos = pos.toImmutable();
    }

    @Override
    public Text name() {
        return Text.literal(label);
    }

    static int maxFeetY(World world) {
        int top = world.getDimension().hasCeiling()
                ? world.getBottomY() + world.getDimension().logicalHeight() : world.getTopY();
        return top - 2;
    }

    public boolean inBounds(World world) {
        return world.isInBuildLimit(pos) && world.getWorldBorder().contains(pos)
                && pos.getY() > world.getBottomY() && pos.getY() <= maxFeetY(world);
    }

    public boolean hasUniqueName(List<PendantWaypoint> points, int editing) {
        for (int i = 0; i < points.size(); i++) {
            if (i != editing && points.get(i).label.equalsIgnoreCase(label)) {
                return false;
            }
        }
        return true;
    }

    static List<PendantWaypoint> load(ItemStack stack, World world) {
        List<PendantWaypoint> points = new ArrayList<>();
        NbtCompound root = stack.getSubNbt(KEY);
        if (root != null) {
            NbtList list = root.getList(world.getRegistryKey().getValue().toString(), NbtElement.COMPOUND_TYPE);
            for (int i = 0; i < Math.min(list.size(), MAX_COUNT); i++) {
                NbtCompound entry = list.getCompound(i);
                String label = entry.getString("Name");
                if (label.length() <= MAX_NAME && entry.contains("Pos", NbtElement.LONG_TYPE)) {
                    PendantWaypoint point = new PendantWaypoint(label, BlockPos.fromLong(entry.getLong("Pos")));
                    if (!point.label.isEmpty()) {
                        points.add(point);
                    }
                }
            }
        }
        return points;
    }

    static void save(ItemStack stack, World world, List<PendantWaypoint> points) {
        NbtCompound root = stack.getOrCreateSubNbt(KEY);
        String dimension = world.getRegistryKey().getValue().toString();
        if (points.isEmpty()) {
            root.remove(dimension);
            if (root.isEmpty()) {
                stack.removeSubNbt(KEY);
            }
            return;
        }
        NbtList list = new NbtList();
        for (PendantWaypoint point : points) {
            NbtCompound entry = new NbtCompound();
            entry.putString("Name", point.label);
            entry.putLong("Pos", point.pos.asLong());
            list.add(entry);
        }
        root.put(dimension, list);
    }

    public static void write(PacketByteBuf buf, PendantWaypoint point) {
        buf.writeString(point.label, MAX_NAME);
        buf.writeInt(point.pos.getX());
        buf.writeInt(point.pos.getY());
        buf.writeInt(point.pos.getZ());
    }

    public static PendantWaypoint read(PacketByteBuf buf) {
        return new PendantWaypoint(buf.readString(MAX_NAME), new BlockPos(buf.readInt(), buf.readInt(), buf.readInt()));
    }

    public static List<PendantWaypoint> readList(PacketByteBuf buf) {
        return buf.readCollection(PacketByteBuf.getMaxValidator(ArrayList::new, MAX_COUNT), PendantWaypoint::read);
    }
}
