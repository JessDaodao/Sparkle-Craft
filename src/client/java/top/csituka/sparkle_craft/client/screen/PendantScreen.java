package top.csituka.sparkle_craft.client.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import top.csituka.sparkle_craft.item.ModItems;
import top.csituka.sparkle_craft.portal.PendantTravel;
import top.csituka.sparkle_craft.portal.PendantTravel.Destination;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

public final class PendantScreen extends Screen {
    private static final Identifier NEBULA = new Identifier(sparkle_craft.MOD_ID, "textures/gui/pendant_nebula.png");
    private static final String PREFIX = "gui.sparkle-craft.pendant.";
    private final ItemStack pendant = new ItemStack(ModItems.TRIANGLE_PENDANT);
    private final int token;
    private final List<Destination> choices;
    private final List<TravelButton> slots = new ArrayList<>();
    private List<Integer> filtered;
    private TravelButton biomes;
    private TravelButton structures;
    private TravelButton back;
    private TravelButton next;
    private TextFieldWidget search;
    private String dimension;
    private boolean structure;
    private int page;
    private int left;
    private int top;
    private int span;
    private int footer;

    public PendantScreen(int token, List<Destination> choices) {
        super(Text.translatable(PREFIX + "title"));
        this.token = token;
        this.choices = choices;
    }

    @Override
    protected void init() {
        String query = search == null ? "" : search.getText();
        slots.clear();
        span = Math.min(width - 32, 520);
        left = (width - span) / 2;
        Identifier world = client.world.getRegistryKey().getValue();
        String name = Text.translatableWithFallback(PREFIX + world.toTranslationKey("dimension"), world.toString()).getString();
        dimension = textRenderer.trimToWidth(name, Math.max(0, span - textRenderer.getWidth(title) - 62));
        int columns = span >= 404 ? 3 : 2;
        int rows = MathHelper.clamp((height - 112) / 28, 1, 7);
        top = (height - (rows * 28 + 90)) / 2;
        footer = top + 70 + rows * 28;
        int tab = Math.min(94, span / 4);
        biomes = button(left, top + 34, tab, Text.translatable(PREFIX + "biomes"), b -> changeTab(false));
        structures = button(left + tab + 4, top + 34, tab, Text.translatable(PREFIX + "structures"), b -> changeTab(true));
        button(left + span - 19, top, 19, Text.literal("×"), b -> close()).setTooltip(Tooltip.of(Text.translatable("gui.cancel")));

        int searchX = left + tab * 2 + 20;
        Text placeholder = Text.translatable(PREFIX + "search");
        search = addDrawableChild(new TextFieldWidget(textRenderer, searchX + 6, top + 40,
                left + span - searchX - 12, 10, placeholder));
        search.setDrawsBackground(false);
        search.setMaxLength(100);
        search.setPlaceholder(placeholder);
        search.setText(query);
        search.setChangedListener(value -> filter());

        int columnWidth = (span + 4) / columns;
        for (int i = 0; i < columns * rows; i++) {
            int slot = i;
            slots.add(addDrawableChild(new TravelButton(left + i % columns * columnWidth,
                    top + 62 + i / columns * 28, columnWidth - 4, 24, Text.empty(), b -> choose(slot))));
        }
        back = button(left, footer, 32, Text.literal("‹"), b -> turnPage(-1));
        next = button(left + span - 32, footer, 32, Text.literal("›"), b -> turnPage(1));
        filter();
    }

    private TravelButton button(int x, int y, int w, Text label, ButtonWidget.PressAction action) {
        return addDrawableChild(new TravelButton(x, y, w, 20, label, action));
    }

    private void changeTab(boolean structure) {
        this.structure = structure;
        filter();
    }

    private void filter() {
        String needle = search.getText().strip().toLowerCase(Locale.ROOT);
        filtered = IntStream.range(0, choices.size()).boxed()
                .filter(index -> choices.get(index).structure() == structure)
                .filter(index -> choices.get(index).id().toString().contains(needle)
                        || choices.get(index).name().getString().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(Comparator.comparing(index -> choices.get(index).name().getString()))
                .toList();
        page = 0;
        turnPage(0);
    }

    private int pages() {
        return Math.max(1, (filtered.size() + slots.size() - 1) / slots.size());
    }

    private void turnPage(int direction) {
        page = MathHelper.clamp(page + direction, 0, pages() - 1);
        biomes.highlight = !structure;
        structures.highlight = structure;
        back.active = page > 0;
        next.active = page + 1 < pages();
        for (int i = 0; i < slots.size(); i++) {
            int index = page * slots.size() + i;
            TravelButton slot = slots.get(i);
            slot.visible = slot.active = index < filtered.size();
            if (slot.visible) {
                Destination target = choices.get(filtered.get(index));
                slot.setMessage(target.name());
                slot.icon = new ItemStack(iconFor(target));
                slot.setTooltip(Tooltip.of(target.name().copy().append("\n").append(target.id().toString())));
                slot.setTooltipDelay(400);
            }
        }
    }

    private void choose(int slot) {
        int index = page * slots.size() + slot;
        if (index < filtered.size()) {
            var buf = PacketByteBufs.create();
            buf.writeInt(token);
            buf.writeVarInt(filtered.get(index));
            ClientPlayNetworking.send(PendantTravel.SELECT, buf);
            close();
        }
    }

    @Override
    public void tick() {
        search.tick();
        if (client.player == null || !client.player.isAlive() || !client.player.isHolding(ModItems.TRIANGLE_PENDANT)) {
            close();
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= search.getX() - 6 && mouseX < left + span
                && mouseY >= top + 34 && mouseY < top + 54) {
            mouseX = MathHelper.clamp(mouseX, search.getX(), search.getX() + search.getWidth() - 1);
            mouseY = search.getY() + 5;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        turnPage(amount < 0 ? 1 : -1);
        return true;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        context.drawTexture(NEBULA, 0, 0, width, height, 0, 0, 512, 288, 512, 288);
        RenderSystem.disableBlend();
        context.fill(left - 8, top - 7, left + span + 8, footer + 27, 0x66100D29);
        context.drawItem(pendant, left, top + 2);
        context.drawTextWithShadow(textRenderer, title, left + 22, top + 6, 0xFFF1CC);
        context.drawTextWithShadow(textRenderer, dimension, left + span - 30 - textRenderer.getWidth(dimension),
                top + 6, 0xB8DAFF);
        context.fill(left, top + 25, left + span, top + 26, 0x708D85DA);
        context.fill(search.getX() - 6, top + 34, left + span, top + 54, 0xBF0E0D2E);
        context.drawBorder(search.getX() - 6, top + 34, search.getWidth() + 12, 20,
                search.isFocused() ? 0xFFB6F8FF : 0xA38D85DA);
        if (filtered.isEmpty()) {
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable(PREFIX + "empty"),
                    width / 2, (top + 62 + footer) / 2 - 6, 0xD8CFF1);
        }
        context.drawCenteredTextWithShadow(textRenderer, Text.translatable(PREFIX + "page", page + 1, pages(),
                filtered.size()), width / 2, footer + 6, 0xD8D3FF);
        super.render(context, mouseX, mouseY, delta);
    }

    private static Item iconFor(Destination destination) {
        String path = destination.id().getPath();
        if (path.startsWith("village")) return Items.EMERALD;
        if (path.startsWith("ruined_portal")) return Items.OBSIDIAN;
        if (path.startsWith("shipwreck")) return Items.OAK_BOAT;
        if (path.startsWith("mineshaft")) return Items.IRON_PICKAXE;
        if (path.contains("ocean") || path.contains("river")) return Items.WATER_BUCKET;
        if (path.contains("snow") || path.contains("frozen") || path.equals("igloo")) return Items.SNOW_BLOCK;
        if (path.contains("forest") || path.contains("taiga")) return Items.OAK_SAPLING;
        if (path.contains("desert") || path.contains("beach")) return Items.SAND;
        if (path.contains("badlands")) return Items.RED_SAND;
        if (path.contains("jungle")) return Items.JUNGLE_SAPLING;
        if (path.contains("swamp")) return Items.LILY_PAD;
        if (path.contains("end_") || path.equals("the_end")) return Items.END_STONE;
        return switch (path) {
            case "stronghold" -> Items.ENDER_EYE;
            case "monument" -> Items.SEA_LANTERN;
            case "fortress" -> Items.NETHER_BRICKS;
            case "bastion_remnant" -> Items.GOLD_BLOCK;
            case "buried_treasure" -> Items.CHEST;
            case "cherry_grove" -> Items.CHERRY_SAPLING;
            case "deep_dark", "ancient_city" -> Items.SCULK;
            case "lush_caves" -> Items.GLOW_BERRIES;
            case "mushroom_fields" -> Items.RED_MUSHROOM;
            default -> destination.structure() ? Items.STONE_BRICKS : Items.GRASS_BLOCK;
        };
    }

    private final class TravelButton extends ButtonWidget {
        private boolean highlight;
        private ItemStack icon = ItemStack.EMPTY;

        TravelButton(int x, int y, int w, int h, Text label, PressAction action) {
            super(x, y, w, h, label, action, DEFAULT_NARRATION_SUPPLIER);
        }

        @Override
        protected void renderButton(DrawContext context, int mouseX, int mouseY, float delta) {
            int x = getX();
            int y = getY();
            boolean focus = active && isSelected();
            int tint = highlight ? 0xDC524184 : focus ? 0xE23D386E : 0xB0151535;
            context.fill(x, y, x + getWidth(), y + getHeight(), tint);
            context.drawBorder(x, y, getWidth(), getHeight(), focus ? 0xFFB6F8FF : highlight ? 0xFFE1B5FF : 0x7068659B);
            int color = !active ? 0x797691 : highlight ? 0xFFE3A8 : 0xF1F0FF;
            if (icon.isEmpty()) {
                drawScrollableText(context, textRenderer, 2, color);
            } else {
                context.drawItem(icon, x + 5, y + 4);
                String name = textRenderer.trimToWidth(getMessage().getString(), getWidth() - 30);
                context.drawTextWithShadow(textRenderer, name, x + 25, y + 8, color);
            }
        }
    }
}
