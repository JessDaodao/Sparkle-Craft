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
import net.minecraft.registry.RegistryKeys;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.dimension.DimensionType;
import org.lwjgl.glfw.GLFW;
import top.csituka.sparkle_craft.client.PendantAnimation;
import top.csituka.sparkle_craft.client.render.PendantBackground;
import top.csituka.sparkle_craft.item.ModItems;
import top.csituka.sparkle_craft.portal.PendantTravel;
import top.csituka.sparkle_craft.portal.PendantTravel.Destination;
import top.csituka.sparkle_craft.portal.PendantTravel.Destinations;
import top.csituka.sparkle_craft.portal.PendantTravel.Place;
import top.csituka.sparkle_craft.portal.PendantWaypoint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

public final class PendantScreen extends Screen {
    private static final String PREFIX = "gui.sparkle-craft.pendant.";
    private static final int FADE_MS = 200;
    private static final int FLY_IN_MS = 320;
    private static final float START_SCALE = 1.35f;
    private static final int ROW_HEIGHT = 28;
    private static final int PAGE_BUTTON_WIDTH = 32;
    private static final int EDIT_WIDTH = 50;

    private enum Tab { BIOMES, STRUCTURES, WAYPOINTS }

    private final int token;
    private final List<Destinations> dimensions;
    private int dimension;
    private List<Place> choices;
    private List<PendantWaypoint> points;
    private final List<TravelButton> slots = new ArrayList<>();
    private final List<TravelButton> edits = new ArrayList<>();
    private final List<TextFieldWidget> fields = new ArrayList<>();
    private List<Integer> filtered;
    private TravelButton back;
    private TravelButton next;
    private String query = "";
    private Tab tab = Tab.BIOMES;
    private WaypointEditor editor;
    private Destination pending;
    private ItemStack pendingIcon;
    private MultilineText footerText;
    private int footerColor;
    private boolean finished;
    private int page;
    private int left;
    private int toolbarY;
    private int span;
    private int footer;
    private long openedAt = -1;
    private float menuScale;
    private DrawContext fadeContext;

    public PendantScreen(int token, List<Destinations> dimensions) {
        super(Text.translatable(PREFIX + "title"));
        this.token = token;
        this.dimensions = dimensions;
    }

    @Override
    protected void init() {
        slots.clear();
        edits.clear();
        fields.clear();
        span = Math.min(width * 3 / 4, 464);
        left = (width - span) / 2;
        if (pending != null) {
            button(width / 2 - 44, height / 2 + 24, 88, Text.translatable("gui.cancel"), b -> close());
            return;
        }
        if (editor != null) {
            editor.init();
            return;
        }

        Destinations options = dimensions.get(dimension);
        choices = options.choices();
        points = options.points();
        int rows = rowsPerPage();
        int menuHeight = (rows + 2) * ROW_HEIGHT;
        toolbarY = (height - menuHeight - (dimensions.size() > 1 ? ROW_HEIGHT : 0)) / 2;
        footer = toolbarY + menuHeight - 20;
        int maxTabWidth = Math.min(86, span / 4);
        int right = left;
        for (Tab option : Tab.values()) {
            Text label = Text.translatable(PREFIX + option.name().toLowerCase(Locale.ROOT));
            int tabWidth = Math.min(maxTabWidth, Math.max((span - 76) / 3, textRenderer.getWidth(label) + 4));
            button(right, toolbarY, tabWidth, label, b -> changeTab(option)).highlight = tab == option;
            right += tabWidth;
        }
        right += 4;
        if (tab == Tab.WAYPOINTS) {
            TravelButton add = button(right, toolbarY, left + span - right, Text.translatable(PREFIX + "new"),
                    b -> edit(points.size()));
            add.active = points.size() < PendantWaypoint.MAX_COUNT;
            if (!add.active) {
                add.setTooltip(Tooltip.of(Text.translatable(PREFIX + "limit", PendantWaypoint.MAX_COUNT)));
            }
        } else {
            Text placeholder = Text.translatable(PREFIX + "search");
            TextFieldWidget search = field(placeholder, 100);
            search.setPlaceholder(placeholder);
            search.setText(query);
            search.setChangedListener(value -> {
                query = value;
                filter(0);
            });
            addField(search, right, toolbarY, left + span - right);
        }

        int columns = tab == Tab.WAYPOINTS ? 1 : span >= 360 ? 3 : 2;
        int columnWidth = (span + 4) / columns;
        for (int i = 0; i < columns * rows; i++) {
            int slot = i;
            int y = toolbarY + (1 + i / columns) * ROW_HEIGHT;
            int slotWidth = columnWidth - 4;
            if (tab == Tab.WAYPOINTS) {
                slotWidth -= EDIT_WIDTH + 4;
                edits.add(button(left + span - EDIT_WIDTH, y + 2, EDIT_WIDTH, Text.translatable(PREFIX + "edit"),
                        b -> edit(filtered.get(page * slots.size() + slot))));
            }
            slots.add(addDrawableChild(new TravelButton(left + i % columns * columnWidth,
                    y, slotWidth, 24, Text.empty(), b -> choose(slot))));
        }
        back = button(left, footer, PAGE_BUTTON_WIDTH, Text.literal("‹"), b -> turnPage(-1));
        next = button(left + span - PAGE_BUTTON_WIDTH, footer, PAGE_BUTTON_WIDTH, Text.literal("›"), b -> turnPage(1));
        if (dimensions.size() > 1) {
            int y = footer + ROW_HEIGHT;
            int w = Math.min(204, span - 2 * PAGE_BUTTON_WIDTH);
            int x = (width - w) / 2;
            button(x - PAGE_BUTTON_WIDTH, y, PAGE_BUTTON_WIDTH, Text.literal("‹"), b -> changeDimension(-1));
            button(x, y, w, Text.translatable(PREFIX + "target_dimension", dimensionName()), b -> changeDimension(1)).highlight = true;
            button(x + w, y, PAGE_BUTTON_WIDTH, Text.literal("›"), b -> changeDimension(1));
        }
        filter(page);
    }

    private TravelButton button(int x, int y, int w, Text label, ButtonWidget.PressAction action) {
        return addDrawableChild(new TravelButton(x, y, w, 20, label, action));
    }

    private int rowsPerPage() {
        return MathHelper.clamp(height * 3 / 4 / ROW_HEIGHT - (dimensions.size() > 1 ? 3 : 2), 1, 6);
    }

    private Text dimensionName() {
        var key = dimensions.get(dimension).world().getValue();
        return Text.translatableWithFallback(PREFIX + key.toTranslationKey("dimension"), key.toString());
    }

    private void changeDimension(int step) {
        dimension = Math.floorMod(dimension + step, dimensions.size());
        query = "";
        page = 0;
        clearAndInit();
    }

    private TextFieldWidget field(Text label, int maxLength) {
        TextFieldWidget field = new TextFieldWidget(textRenderer, 0, 0, span, 10, label);
        field.setDrawsBackground(false);
        field.setMaxLength(maxLength);
        return field;
    }

    private void addField(TextFieldWidget field, int x, int y, int w) {
        field.setX(x + 6);
        field.setY(y + 6);
        field.setWidth(w - 12);
        field.setSelectionEnd(field.getCursor());
        fields.add(addDrawableChild(field));
    }

    private void changeTab(Tab tab) {
        if (this.tab != tab) {
            this.tab = tab;
            page = 0;
            clearAndInit();
        }
    }

    private void filter(int targetPage) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        filtered = tab == Tab.WAYPOINTS ? IntStream.range(0, points.size()).boxed().toList()
                : IntStream.range(0, choices.size()).boxed()
                .filter(index -> choices.get(index).structure() == (tab == Tab.STRUCTURES))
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
        int available = editor == null ? span - 2 * PAGE_BUTTON_WIDTH - 8 : span;
        footerText = MultilineText.create(textRenderer, text, available);
        footerColor = color;
    }

    private void turnPage(int direction) {
        page = MathHelper.clamp(page + direction, 0, pages() - 1);
        setFooter(Text.translatable(PREFIX + "page", page + 1, pages(), filtered.size()), 0xD8D3FF);
        back.active = page > 0;
        next.active = page + 1 < pages();
        for (int i = 0; i < slots.size(); i++) {
            int index = page * slots.size() + i;
            TravelButton slot = slots.get(i);
            slot.visible = slot.active = index < filtered.size();
            if (tab == Tab.WAYPOINTS) {
                edits.get(i).visible = edits.get(i).active = slot.visible;
            }
            if (!slot.visible) {
                continue;
            }
            int selected = filtered.get(index);
            if (tab == Tab.WAYPOINTS) {
                PendantWaypoint point = points.get(selected);
                slot.setDestination(point.name(), Items.COMPASS, point.pos().toShortString(), true);
            } else {
                Place place = choices.get(selected);
                slot.setDestination(place.name(), iconFor(place), place.id().toString(), false);
            }
        }
    }

    private void choose(int slot) {
        int index = page * slots.size() + slot;
        if (pending == null && index < filtered.size()) {
            int selected = filtered.get(index);
            pending = tab == Tab.WAYPOINTS ? points.get(selected) : choices.get(selected);
            pendingIcon = slots.get(slot).icon;
            var buf = PacketByteBufs.create();
            buf.writeInt(token);
            buf.writeVarInt(dimension);
            buf.writeVarInt(tab == Tab.WAYPOINTS ? choices.size() + selected : selected);
            ClientPlayNetworking.send(PendantTravel.SELECT, buf);
            clearAndInit();
        }
    }

    private void edit(int index) {
        editor = new WaypointEditor(index);
        clearAndInit();
    }

    public void updateWaypoints(int token, int dimension, List<PendantWaypoint> points) {
        if (token != this.token || dimension != this.dimension || finished || editor == null || !editor.saving) {
            return;
        }
        this.points.clear();
        this.points.addAll(points);
        page = editor.index / rowsPerPage();
        editor = null;
        clearAndInit();
    }

    private final class WaypointEditor {
        private final int index;
        private final TextFieldWidget name = field(Text.translatable(PREFIX + "name"), PendantWaypoint.MAX_NAME);
        private final TextFieldWidget x = coordinate("X");
        private final TextFieldWidget y = coordinate("Y");
        private final TextFieldWidget z = coordinate("Z");
        private boolean confirmDelete;
        private boolean saving;

        WaypointEditor(int index) {
            this.index = index;
            if (index < points.size()) {
                PendantWaypoint point = points.get(index);
                name.setText(point.label());
                setPosition(point.pos());
            } else {
                usePosition();
            }
        }

        private void usePosition() {
            DimensionType target = client.world.getRegistryManager().get(RegistryKeys.DIMENSION_TYPE)
                    .entryOf(dimensions.get(dimension).type()).value();
            double scale = DimensionType.getCoordinateScaleFactor(client.world.getDimension(), target);
            setPosition(BlockPos.ofFloored(client.player.getX() * scale, client.player.getY(), client.player.getZ() * scale));
        }

        private TextFieldWidget coordinate(String axis) {
            TextFieldWidget field = field(Text.literal(axis), 10);
            field.setTextPredicate(value -> value.matches("-?[0-9]*"));
            return field;
        }

        private void setPosition(BlockPos pos) {
            x.setText(Integer.toString(pos.getX()));
            y.setText(Integer.toString(pos.getY()));
            z.setText(Integer.toString(pos.getZ()));
        }

        private void init() {
            int center = height / 2;
            if (saving) {
                footer = center - 10;
                setFooter(Text.translatable(PREFIX + "saving"), 0xD8D3FF);
                return;
            }
            if (confirmDelete) {
                footer = center - 34;
                setFooter(Text.translatable(PREFIX + "confirm_delete", points.get(index).name()), 0xFFBBAA);
                button(width / 2 - 84, center + 16, 80, Text.translatable(PREFIX + "delete"), b -> send(null));
                button(width / 2 + 4, center + 16, 80, Text.translatable("gui.cancel"), b -> cancel());
                return;
            }
            int w = Math.min(span, 304);
            int start = (width - w) / 2;
            int column = (w + 6) / 3;
            addField(name, start, center - 64, w);
            addField(x, start, center - 24, column - 6);
            addField(y, start + column, center - 24, column - 6);
            addField(z, start + column * 2, center - 24, w - column * 2);
            setInitialFocus(name);
            String positionKey = dimension == 0 ? "current_position" : "scaled_position";
            button(start, center + 2, w, Text.translatable(PREFIX + positionKey), b -> usePosition());
            int actionWidth = w / (index < points.size() ? 3 : 2);
            button(start, center + 30, actionWidth, Text.translatable(PREFIX + "save"), b -> save());
            button(start + actionWidth, center + 30, actionWidth, Text.translatable("gui.cancel"), b -> cancel());
            if (index < points.size()) {
                button(start + actionWidth * 2, center + 30, actionWidth, Text.translatable(PREFIX + "delete"), b -> {
                    confirmDelete = true;
                    clearAndInit();
                });
            }
            footer = center + 60;
            setFooter(Text.translatable(PREFIX + "scope", dimensionName()), 0xD8D3FF);
        }

        private void cancel() {
            if (confirmDelete) {
                confirmDelete = false;
            } else {
                editor = null;
            }
            clearAndInit();
        }

        private void save() {
            if (name.getText().isBlank()) {
                setFooter(Text.translatable(PREFIX + "missing_name"), 0xFFBBAA);
                return;
            }
            BlockPos pos;
            try {
                pos = new BlockPos(Integer.parseInt(x.getText()), Integer.parseInt(y.getText()), Integer.parseInt(z.getText()));
            } catch (NumberFormatException e) {
                setFooter(Text.translatable(PREFIX + "invalid_position"), 0xFFBBAA);
                return;
            }
            PendantWaypoint point = new PendantWaypoint(name.getText(), pos);
            if (!point.hasUniqueName(points, index)) {
                setFooter(Text.translatable(PREFIX + "duplicate_name"), 0xFFBBAA);
            } else {
                send(point);
            }
        }

        private void send(PendantWaypoint point) {
            saving = true;
            var buf = PacketByteBufs.create();
            buf.writeInt(token);
            buf.writeVarInt(dimension);
            buf.writeVarInt(index);
            buf.writeNullable(point, PendantWaypoint::write);
            ClientPlayNetworking.send(PendantTravel.WAYPOINTS, buf);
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
            case INVALID_POSITION -> {
                if (editor != null) {
                    editor.saving = false;
                    clearAndInit();
                    setFooter(Text.translatable(PREFIX + "invalid_position"), 0xFFBBAA);
                }
            }
            case BLOCKED, NOT_FOUND, TOO_CLOSE, WAYPOINT_BLOCKED -> {
                pending = null;
                clearAndInit();
                String key = result.name().toLowerCase(Locale.ROOT);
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
        fields.forEach(TextFieldWidget::tick);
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
        if (editor != null && !editor.saving) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                editor.cancel();
                return true;
            }
            if (getFocused() instanceof TextFieldWidget && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
                editor.save();
                return true;
            }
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
        for (TextFieldWidget field : fields) {
            if (button == 0 && mouseX >= field.getX() - 6 && mouseX < field.getX() + field.getWidth() + 6
                    && mouseY >= field.getY() - 6 && mouseY < field.getY() + 14) {
                mouseX = MathHelper.clamp(mouseX, field.getX(), field.getX() + field.getWidth() - 1);
                mouseY = field.getY() + 5;
                break;
            }
        }
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        if (!children().contains(getFocused())) {
            setFocused(null);
            if (!fields.isEmpty() && editor != null) {
                setInitialFocus(editor.name);
            }
        }
        return handled;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (menuScale != 0 && pending == null && editor == null) {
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
        for (TextFieldWidget field : fields) {
            if (editor != null) {
                context.drawTextWithShadow(textRenderer, field.getMessage(), field.getX(), field.getY() - 16, 0xD8D3FF);
            }
            context.drawHorizontalLine(field.getX() - 6, field.getX() + field.getWidth() + 5, field.getY() + 13,
                    field.isFocused() ? 0xFFB6F8FF : 0xB0C2B8ED);
        }
        if (editor == null && filtered.isEmpty()) {
            String key = tab == Tab.WAYPOINTS ? "no_waypoints" : "empty";
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable(PREFIX + key),
                    width / 2, (toolbarY + ROW_HEIGHT + footer) / 2 - 6, 0xD8CFF1);
        }
        footerText.drawCenterWithShadow(context, width / 2, footer + 10 - footerText.count() * textRenderer.fontHeight / 2,
                textRenderer.fontHeight, footerColor);
        super.render(context, mouseX, mouseY, delta);
    }

    private static Item iconFor(Place destination) {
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
            }
            return super.getBuffer(layer);
        }
    }

    private final class TravelButton extends ButtonWidget {
        private boolean highlight;
        private ItemStack icon = ItemStack.EMPTY;
        private String detail;

        TravelButton(int x, int y, int w, int h, Text label, PressAction action) {
            super(x, y, w, h, label, action, DEFAULT_NARRATION_SUPPLIER);
        }

        private void setDestination(Text name, Item item, String description, boolean showDetail) {
            setMessage(name);
            icon = new ItemStack(item);
            detail = showDetail ? description : null;
            setTooltip(Tooltip.of(name.copy().append("\n").append(description)));
            setTooltipDelay(400);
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
                context.drawTextWithShadow(textRenderer, name, x + 25, y + (detail == null ? 8 : 2), color);
                if (detail != null) {
                    context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(detail, getWidth() - 30),
                            x + 25, y + 13, 0xB9B6E3);
                }
            }
        }
    }
}
