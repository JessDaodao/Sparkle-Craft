package top.csituka.sparkle_craft.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.font.MultilineText;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.TexturedRenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import top.csituka.sparkle_craft.client.PendantAnimation;
import top.csituka.sparkle_craft.client.render.PendantBackground;
import top.csituka.sparkle_craft.item.ModItems;
import top.csituka.sparkle_craft.portal.PendantTravel;
import top.csituka.sparkle_craft.portal.PendantTravel.Destination;
import top.csituka.sparkle_craft.sparkle_craft;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

public final class PendantScreen extends Screen {
    private static final Identifier PENDANT = new Identifier(sparkle_craft.MOD_ID, "textures/item/triangle_pendant.png");
    private static final String PREFIX = "gui.sparkle-craft.pendant.";
    private static final int FADE_MS = 200;
    private static final int FLY_IN_MS = 320;
    private static final float START_SCALE = 1.35f;
    private static final int HEADER_HEIGHT = 24;
    private static final int ROW_HEIGHT = 28;
    private static final int PAGE_BUTTON_WIDTH = 32;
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
    private Destination pending;
    private ItemStack pendingIcon;
    private MultilineText footerText;
    private int footerColor;
    private boolean finished;
    private String dimension;
    private boolean structure;
    private int page;
    private int left;
    private int top;
    private int toolbarY;
    private int span;
    private int footer;
    private long openedAt = -1;
    private float menuScale;
    private DrawContext fadeContext;

    public PendantScreen(int token, List<Destination> choices) {
        super(Text.translatable(PREFIX + "title"));
        this.token = token;
        this.choices = choices;
    }

    @Override
    protected void init() {
        String query = search == null ? "" : search.getText();
        slots.clear();
        span = Math.min(width * 3 / 4, 464);
        left = (width - span) / 2;
        Identifier world = client.world.getRegistryKey().getValue();
        String name = Text.translatableWithFallback(PREFIX + world.toTranslationKey("dimension"), world.toString()).getString();
        dimension = textRenderer.trimToWidth(name, Math.max(0, span - 52));
        int columns = span >= 360 ? 3 : 2;
        int fixedHeight = HEADER_HEIGHT + 2 * ROW_HEIGHT;
        int rows = MathHelper.clamp((height * 3 / 4 - fixedHeight) / ROW_HEIGHT, 1, 6);
        int menuHeight = fixedHeight + rows * ROW_HEIGHT;
        top = (height - menuHeight) / 2;
        toolbarY = top + HEADER_HEIGHT;
        footer = top + menuHeight - 20;
        button(left + span - 19, top, 19, Text.literal("×"), b -> close()).setTooltip(Tooltip.of(Text.translatable("gui.cancel")));
        if (pending != null) {
            button(width / 2 - 44, height / 2 + 24, 88, Text.translatable("gui.cancel"), b -> close());
            return;
        }

        int tab = Math.min(94, span / 4);
        biomes = button(left, toolbarY, tab, Text.translatable(PREFIX + "biomes"), b -> changeTab(false));
        structures = button(left + tab + 4, toolbarY, tab, Text.translatable(PREFIX + "structures"), b -> changeTab(true));

        int searchX = left + tab * 2 + 20;
        Text placeholder = Text.translatable(PREFIX + "search");
        search = addDrawableChild(new TextFieldWidget(textRenderer, searchX + 6, toolbarY + 6,
                left + span - searchX - 12, 10, placeholder));
        search.setDrawsBackground(false);
        search.setMaxLength(100);
        search.setPlaceholder(placeholder);
        search.setText(query);
        search.setChangedListener(value -> filter(0));

        int columnWidth = (span + 4) / columns;
        for (int i = 0; i < columns * rows; i++) {
            int slot = i;
            slots.add(addDrawableChild(new TravelButton(left + i % columns * columnWidth,
                    toolbarY + (1 + i / columns) * ROW_HEIGHT, columnWidth - 4, 24, Text.empty(), b -> choose(slot))));
        }
        back = button(left, footer, PAGE_BUTTON_WIDTH, Text.literal("‹"), b -> turnPage(-1));
        next = button(left + span - PAGE_BUTTON_WIDTH, footer, PAGE_BUTTON_WIDTH, Text.literal("›"), b -> turnPage(1));
        filter(page);
    }

    private TravelButton button(int x, int y, int w, Text label, ButtonWidget.PressAction action) {
        return addDrawableChild(new TravelButton(x, y, w, 20, label, action));
    }

    private void changeTab(boolean structure) {
        this.structure = structure;
        filter(0);
    }

    private void filter(int targetPage) {
        String needle = search.getText().strip().toLowerCase(Locale.ROOT);
        filtered = IntStream.range(0, choices.size()).boxed()
                .filter(index -> choices.get(index).structure() == structure)
                .filter(index -> choices.get(index).id().toString().contains(needle)
                        || choices.get(index).name().getString().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(Comparator.comparing(index -> choices.get(index).name().getString()))
                .toList();
        page = targetPage;
        turnPage(0);
    }

    private int pages() {
        return Math.max(1, (filtered.size() + slots.size() - 1) / slots.size());
    }

    private void setFooter(Text text, int color) {
        footerText = MultilineText.create(textRenderer, text, span - 2 * PAGE_BUTTON_WIDTH - 8);
        footerColor = color;
    }

    private void turnPage(int direction) {
        page = MathHelper.clamp(page + direction, 0, pages() - 1);
        setFooter(Text.translatable(PREFIX + "page", page + 1, pages(), filtered.size()), 0xD8D3FF);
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
        if (pending == null && index < filtered.size()) {
            int selected = filtered.get(index);
            pending = choices.get(selected);
            pendingIcon = slots.get(slot).icon;
            var buf = PacketByteBufs.create();
            buf.writeInt(token);
            buf.writeVarInt(selected);
            ClientPlayNetworking.send(PendantTravel.SELECT, buf);
            clearAndInit();
        }
    }

    public void handleResult(int token, PendantTravel.Result result) {
        if (token != this.token || finished) {
            return;
        }
        switch (result) {
            case FOUND -> {
                if (pending != null) {
                    finishSearch(true);
                }
            }
            case LAUNCHED, INVALID -> {
                finished = true;
                close();
            }
            case BLOCKED, NOT_FOUND -> {
                pending = null;
                clearAndInit();
                String key = result == PendantTravel.Result.BLOCKED ? "blocked" : "not_found";
                setFooter(Text.translatable(PREFIX + key), 0xFFBBAA);
            }
        }
    }

    private void finishSearch(boolean launch) {
        var buf = PacketByteBufs.create();
        buf.writeInt(token);
        buf.writeBoolean(launch);
        ClientPlayNetworking.send(PendantTravel.FINISH, buf);
    }

    @Override
    public void removed() {
        if (!finished && client.getNetworkHandler() != null && ClientPlayNetworking.canSend(PendantTravel.FINISH)) {
            finishSearch(false);
        }
        super.removed();
    }

    @Override
    public void tick() {
        if (pending == null) {
            search.tick();
        }
        if (client.player == null || !client.player.isAlive() || !client.player.isHolding(ModItems.TRIANGLE_PENDANT)) {
            close();
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    private double menuCoordinate(double coordinate, int size) {
        double center = size * 0.5;
        return center + (coordinate - center) / menuScale;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (menuScale == 0 && keyCode != GLFW.GLFW_KEY_ESCAPE) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (menuScale == 0) {
            return true;
        }
        mouseX = menuCoordinate(mouseX, width);
        mouseY = menuCoordinate(mouseY, height);
        if (pending == null && button == 0 && mouseX >= search.getX() - 6 && mouseX < left + span
                && mouseY >= toolbarY && mouseY < toolbarY + 20) {
            mouseX = MathHelper.clamp(mouseX, search.getX(), search.getX() + search.getWidth() - 1);
            mouseY = search.getY() + 5;
        }
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        if (pending != null && !children().contains(getFocused())) {
            setFocused(null);
        }
        return handled;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (menuScale != 0 && pending == null) {
            turnPage(amount < 0 ? 1 : -1);
        }
        return true;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        if (openedAt == -1) {
            openedAt = now;
        }
        long elapsed = now - openedAt;
        PendantBackground.draw(context, elapsed, PendantAnimation.smooth((float) elapsed / FADE_MS));
        if (elapsed <= FADE_MS) {
            return;
        }

        float progress = PendantAnimation.easeOut((float) (elapsed - FADE_MS) / FLY_IN_MS);
        menuScale = MathHelper.lerp(progress, START_SCALE, 1f);
        if (progress < 1) {
            if (fadeContext == null) {
                fadeContext = new DrawContext(client, new FadeBuffers());
            }
            context = fadeContext;
        }
        var matrices = context.getMatrices();
        matrices.push();
        matrices.translate(width * 0.5f, height * 0.5f, 0);
        matrices.scale(menuScale, menuScale, 1);
        matrices.translate(-width * 0.5f, -height * 0.5f, 0);
        context.setShaderColor(1, 1, 1, progress);
        try {
            renderMenu(context, MathHelper.floor(menuCoordinate(mouseX, width)),
                    MathHelper.floor(menuCoordinate(mouseY, height)), delta);
            context.draw();
        } finally {
            matrices.pop();
            context.setShaderColor(1, 1, 1, 1);
        }
    }

    private void renderMenu(DrawContext context, int mouseX, int mouseY, float delta) {
        context.drawItem(pendant, left, top + 2);
        context.drawTextWithShadow(textRenderer, dimension, left + 22, top + 6, 0xB8DAFF);
        if (pending != null) {
            context.drawItem(pendingIcon, width / 2 - 8, height / 2 - 28);
            String name = textRenderer.trimToWidth(pending.name().getString(), span - 110);
            Text status = Text.translatable(PREFIX + "locating", name);
            context.drawCenteredTextWithShadow(textRenderer, status, width / 2, height / 2, 0xF1F0FF);
            int dots = Math.floorMod(Util.getMeasuringTimeMs() / 300, 4);
            context.drawTextWithShadow(textRenderer, ".".repeat(dots),
                    (width + textRenderer.getWidth(status)) / 2 + 1, height / 2, 0xB6F8FF);
            super.render(context, mouseX, mouseY, delta);
            return;
        }
        context.drawHorizontalLine(search.getX() - 6, left + span - 1, toolbarY + 19,
                search.isFocused() ? 0xFFB6F8FF : 0xB0C2B8ED);
        if (filtered.isEmpty()) {
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable(PREFIX + "empty"),
                    width / 2, (toolbarY + ROW_HEIGHT + footer) / 2 - 6, 0xD8CFF1);
        }
        footerText.drawCenterWithShadow(context, width / 2, footer + 10 - footerText.count() * textRenderer.fontHeight / 2,
                textRenderer.fontHeight, footerColor);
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

    private static final class FadeBuffers extends VertexConsumerProvider.Immediate {
        private FadeBuffers() {
            super(new BufferBuilder(4096), Map.of());
        }

        @Override
        public VertexConsumer getBuffer(RenderLayer layer) {
            if (layer == TexturedRenderLayers.getEntityCutout()) {
                layer = TexturedRenderLayers.getEntityTranslucentCull();
            } else if (layer == RenderLayer.getEntityCutoutNoCull(PENDANT)) {
                layer = RenderLayer.getEntityTranslucent(PENDANT);
            }
            return super.getBuffer(layer);
        }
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
            int color = !active ? 0x9B97B8 : focus ? 0xB6F8FF : highlight ? 0xFFE3A8 : 0xF1F0FF;
            if (icon.isEmpty()) {
                drawScrollableText(context, textRenderer, 2, color);
                if (highlight || focus) {
                    context.drawHorizontalLine(x + 4, x + getWidth() - 5, y + getHeight() - 1, 0xFF000000 | color);
                }
            } else {
                if (focus) {
                    context.drawVerticalLine(x, y + 3, y + getHeight() - 4, 0xFFB6F8FF);
                }
                context.drawItem(icon, x + 5, y + 4);
                String name = textRenderer.trimToWidth(getMessage().getString(), getWidth() - 30);
                context.drawTextWithShadow(textRenderer, name, x + 25, y + 8, color);
            }
        }
    }
}
