package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.client.far.FarView;
import com.github.xandergos.terraindiffusionmc.cubic.TallSwitch;
import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.AzonalBiomeToggles;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.world.WorldCalendar;
import com.github.xandergos.terraindiffusionmc.world.WorldBiomes;
import com.github.xandergos.terraindiffusionmc.world.WorldFarming;
import com.github.xandergos.terraindiffusionmc.world.WorldDeadwood;
import com.github.xandergos.terraindiffusionmc.world.WorldSprings;
import com.github.xandergos.terraindiffusionmc.world.WorldStructures;
import com.github.xandergos.terraindiffusionmc.world.WorldFlora;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleSelectionState;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * World creation settings for Terrain Diffusion: the terrain scale, rivers on or off, farming, the
 * continent size, the start month of the calendar, natural or classic biome borders and switches for
 * the azonal and geological biomes.
 *
 * <p>Scales 1 to 6 only swap the overworld dimension type (its height). Scales 7 and 8 lower
 * the sea level to fit 10 km of relief under the Y 2031 limit, so they also swap the
 * generator's noise settings ({@code terrain_diffusion_scale_7/8}). The world of 1:1 is a switch of its own beside
 * the scale and has both under the name {@code metre}; only the planets fit it.
 *
 * <p>26.2 API: {@code CreateWorldScreen.getUiState().updateDimensions(...)} edits the
 * {@code WorldDimensions}; {@code LevelStem(type, generator)}; {@code Minecraft.gui.setScreen}.
 */
public final class WorldScaleSettingsScreen extends Screen {
    private static final String MOD_ID = "terrain-diffusion-mc";
    private static final int TEXT_FIELD_WIDTH = 30;
    private static final int ROW_HEIGHT = 20;
    private static final int ROW_STEP = 22;
    private static final int TOGGLE_WIDTH = 150;
    private static final int BUTTON_WIDTH = 100;

    private static final int RIVERS_GAP = 4;
    /** As wide as the line about the scale gets, with the planet's size behind it. */
    private static final int ONE_LINE_WIDTH = 650;
    private static final java.util.List<Integer> MONTHS =
            java.util.stream.IntStream.range(0, 12).boxed().toList();

    private static final Component SCALE_HELP = Component.literal("World scale: 1-6, or 7 and 8 (taller, experimental)");
    private static final Component LABEL_TEXT = Component.literal("World Scale");
    private static final Component RIVERS_LABEL = Component.literal("Rivers & lakes");
    private static final Component RIVERS_HELP = Component.literal(
            "Rivers carved along the valleys down to the sea, lakes in closed hollows, flowing water and "
                    + "riverside forest. Off: no rivers or lakes, only the sea.");
    private static final Component BIOMES_HEADER = Component.literal("Azonal & geological biomes");
    private static final Component ERROR_TEXT = Component.literal("Scale must be an integer between 1 and "
            + WorldScaleManager.MAX_SCALE).withStyle(ChatFormatting.RED);

    private final Screen parentScreen;
    private final Set<TDBiome> disabled;
    private boolean rivers;
    private ContinentSize continents;
    /** For the Supercontinent and Earth presets: a planet of Earth's size (true) or the endless plane. */
    private boolean planet;

    /** One choice of the continents button: a preset, and for the planet presets the planet or the endless plane. */
    private record ContinentChoice(ContinentSize size, boolean planet) {
        String key() {
            return size.id + (WorldPlanet.supports(size) ? (planet ? ".planet" : ".endless") : "");
        }
    }
    private int startMonth;
    private WorldFarming farming;
    /** Biome border version: {@link WorldBiomes#ECOTONES} (natural) or {@link WorldBiomes#CLASSIC}. */
    private int biomeBorders;
    /** Vegetation version: {@link WorldFlora#LIVING_TREES}, {@link WorldFlora#SPECIES_V1} (by climate) or {@link WorldFlora#CLASSIC}. */
    private int flora;
    /** Dead trees and fallen stems: {@link WorldDeadwood#NONE}, {@link WorldDeadwood#FEW} or {@link WorldDeadwood#STANDS}. */
    private int deadwood;
    /** Hot springs: {@link WorldSprings#EARTH}, {@link WorldSprings#MORE} or {@link WorldSprings#NONE}. */
    private int springs;
    /** The game's own structures: {@link WorldStructures#REALISTIC} or {@link WorldStructures#ALL}. */
    private int structures;
    /** One block is one metre: a scale of its own, not one of the numbers. */
    private boolean trueSize;
    private EditBox scaleTextField;
    private CycleButton<Boolean> trueSizeButton;
    /** The scale as it was typed: the box says 1:1 while that is chosen, and has this again after it. */
    private String typedScale;
    private StringWidget scaleHelpWidget;
    private StringWidget infoTextWidget;
    /** The planet's size, under the line about the scale where both do not fit into one; else null. */
    private StringWidget planetTextWidget;

    public WorldScaleSettingsScreen(Screen parentScreen) {
        super(Component.translatable("terrain-diffusion-mc.world_settings.title"));
        this.parentScreen = parentScreen;
        this.trueSize = WorldScaleSelectionState.getPendingScaleOrDefault() == WorldScaleManager.METRE;
        this.disabled = EnumSet.noneOf(TDBiome.class);
        this.disabled.addAll(AzonalBiomeToggles.getPendingOrEmpty());
        this.rivers = WorldRivers.pendingOrDefault();
        this.continents = ContinentSize.pendingOrDefault();
        Integer pendingPlanet = WorldPlanet.peekPending();
        this.planet = pendingPlanet == null || pendingPlanet != WorldPlanet.ENDLESS;
        this.startMonth = WorldCalendar.pendingStartMonthOrDefault();
        this.farming = WorldFarming.pendingOrDefault();
        this.biomeBorders = WorldBiomes.pendingOrDefault();
        this.flora = WorldFlora.pendingOrDefault();
        this.deadwood = WorldDeadwood.pendingOrDefault();
        this.springs = WorldSprings.pendingOrDefault();
        this.structures = WorldStructures.pendingOrDefault();
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        // fits a 240-pixel-high screen (GUI scale 3 at 720p, or the window the game opens with), with a second line about the scale where the window is too narrow for one
        boolean twoLines = this.width < ONE_LINE_WIDTH;
        int top = Math.max(twoLines ? 18 : 24, this.height / 2 - 114), more = twoLines ? 4 : 0;

        addCenteredText(this.title, centerX, Math.max(6, top - 18), 0xFFFFFF);
        scaleHelpWidget = new StringWidget(0, top, this.width, 9, Component.empty(), this.font);
        this.addRenderableWidget(scaleHelpWidget);

        // the scale, the switch for 1:1, the rivers switch and farming share a row; the continent size and the start month the next one.
        // A very narrow window shrinks the three switches.
        int rowRoom = Math.max(180, Math.min(3 * TOGGLE_WIDTH + 8, this.width - 8) - TEXT_FIELD_WIDTH - 3 * RIVERS_GAP);
        int trueWidth = rowRoom * 2 / 5, rowToggle = (rowRoom - trueWidth) / 2;
        int rowLeft = centerX - (TEXT_FIELD_WIDTH + 3 * RIVERS_GAP + trueWidth + 2 * rowToggle) / 2;
        int rowRivers = rowLeft + TEXT_FIELD_WIDTH + 2 * RIVERS_GAP + trueWidth;
        scaleTextField = new EditBox(this.font, rowLeft, top + 12, TEXT_FIELD_WIDTH, ROW_HEIGHT, LABEL_TEXT);
        int pendingScale = WorldScaleSelectionState.getPendingScaleOrDefault();
        typedScale = String.valueOf(pendingScale == WorldScaleManager.METRE ? WorldScaleManager.DEFAULT_SCALE : pendingScale);
        scaleTextField.setValue(typedScale);
        this.addRenderableWidget(scaleTextField);
        this.setInitialFocus(scaleTextField);

        infoTextWidget = new StringWidget(0, top + (twoLines ? 78 : 80), this.width, 9, Component.empty(), this.font);
        this.addRenderableWidget(infoTextWidget);
        planetTextWidget = twoLines ? new StringWidget(0, top + 87, this.width, 9, Component.empty(), this.font) : null;
        if (twoLines) this.addRenderableWidget(planetTextWidget);
        scaleTextField.setResponder(text -> {
            if (!trueSize) typedScale = text;
            updateInfo(text);
        });

        trueSizeButton = CycleButton.onOffBuilder(trueSize)
                .create(rowLeft + TEXT_FIELD_WIDTH + RIVERS_GAP, top + 12, trueWidth, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.true_size"),
                        (button, on) -> {
                            trueSize = on;
                            refreshTrueSize();
                        });
        this.addRenderableWidget(trueSizeButton);

        CycleButton<Boolean> riversToggle = CycleButton.onOffBuilder(rivers)
                .create(rowRivers, top + 12, rowToggle, ROW_HEIGHT, RIVERS_LABEL,
                        (button, on) -> rivers = on);
        riversToggle.setTooltip(Tooltip.create(RIVERS_HELP));
        this.addRenderableWidget(riversToggle);

        CycleButton<WorldFarming> farmingButton = CycleButton
                .builder((WorldFarming f) -> Component.translatable(MOD_ID + ".world_settings.farming." + f.id), farming)
                .withValues(WorldFarming.values())
                .withTooltip(f -> Tooltip.create(
                        Component.translatable(MOD_ID + ".world_settings.farming." + f.id + ".tooltip")))
                .create(rowRivers + rowToggle + RIVERS_GAP, top + 12, rowToggle, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.farming"),
                        (button, f) -> farming = f);
        this.addRenderableWidget(farmingButton);

        int row2Width = Math.min(TOGGLE_WIDTH, (this.width - 16) / 3);
        int row2Left = centerX - (3 * row2Width + 8) / 2;

        // what grows, what of it is dead, which of the game's structures stand there, and the hot springs have the third row
        int row3Width = Math.min(TOGGLE_WIDTH, (this.width - 20) / 4), row3Left = centerX - (4 * row3Width + 12) / 2;
        CycleButton<Integer> floraButton = CycleButton
                .builder((Integer v) -> Component.translatable(MOD_ID + ".world_settings.flora."
                        + floraName(v)), flora)
                .withValues(java.util.List.of(WorldFlora.LIVING_TREES, WorldFlora.SPECIES_V1, WorldFlora.CLASSIC))
                .withTooltip(v -> Tooltip.create(Component.translatable(MOD_ID + ".world_settings.flora."
                        + floraName(v) + ".tooltip")))
                .create(row3Left, top + 56, row3Width, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.flora"),
                        (button, v) -> flora = v);
        this.addRenderableWidget(floraButton);

        CycleButton<Integer> deadwoodButton = CycleButton
                .builder((Integer v) -> Component.translatable(MOD_ID + ".world_settings.dead_wood." + deadwoodName(v)), deadwood)
                .withValues(java.util.List.of(WorldDeadwood.FEW, WorldDeadwood.STANDS, WorldDeadwood.NONE))
                .withTooltip(v -> Tooltip.create(Component.translatable(MOD_ID + ".world_settings.dead_wood."
                        + deadwoodName(v) + ".tooltip")))
                .create(row3Left + row3Width + 4, top + 56, row3Width, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.dead_wood"),
                        (button, v) -> deadwood = v);
        this.addRenderableWidget(deadwoodButton);

        CycleButton<Integer> structuresButton = CycleButton
                .builder((Integer v) -> Component.translatable(MOD_ID + ".world_settings.structures." + structuresName(v)), structures)
                .withValues(java.util.List.of(WorldStructures.REALISTIC, WorldStructures.ALL))
                .withTooltip(v -> Tooltip.create(Component.translatable(MOD_ID + ".world_settings.structures."
                        + structuresName(v) + ".tooltip")))
                .create(row3Left + 2 * (row3Width + 4), top + 56, row3Width, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.structures"),
                        (button, v) -> structures = v);
        this.addRenderableWidget(structuresButton);

        CycleButton<Integer> springsButton = CycleButton
                .builder((Integer v) -> Component.translatable(MOD_ID + ".world_settings.hot_springs." + springsName(v)), springs)
                .withValues(java.util.List.of(WorldSprings.EARTH, WorldSprings.MORE, WorldSprings.NONE))
                .withTooltip(v -> Tooltip.create(Component.translatable(MOD_ID + ".world_settings.hot_springs."
                        + springsName(v) + ".tooltip")))
                .create(row3Left + 3 * (row3Width + 4), top + 56, row3Width, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.hot_springs"),
                        (button, v) -> springs = v);
        this.addRenderableWidget(springsButton);

        // the continent size, the start month and the biome borders share the second row
        java.util.List<ContinentChoice> choices = new java.util.ArrayList<>();
        for (ContinentSize c : ContinentSize.values()) {
            if (WorldPlanet.supports(c)) {
                choices.add(new ContinentChoice(c, true));
                choices.add(new ContinentChoice(c, false));
            } else {
                choices.add(new ContinentChoice(c, false));
            }
        }
        ContinentChoice initial = new ContinentChoice(continents, WorldPlanet.supports(continents) && planet);
        CycleButton<ContinentChoice> continentsButton = CycleButton
                .builder((ContinentChoice c) -> WorldPlanet.supports(c.size())
                                ? Component.translatable(MOD_ID + ".world_settings.continents." + c.size().id)
                                        .append(Component.translatable(MOD_ID + ".world_settings.shape." + (c.planet() ? "planet" : "endless")))
                                : Component.translatable(MOD_ID + ".world_settings.continents." + c.size().id),
                        initial)
                .withValues(choices)
                .withTooltip(c -> Tooltip.create(Component.translatable(
                                MOD_ID + ".world_settings.continents." + c.size().id + ".tooltip")
                        .append(c.planet() ? Component.translatable(MOD_ID + ".world_settings.shape.planet.tooltip")
                                : WorldPlanet.supports(c.size())
                                ? Component.translatable(MOD_ID + ".world_settings.shape.endless.tooltip")
                                : Component.empty())))
                .create(row2Left, top + 34, row2Width, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.continents"),
                        (button, c) -> {
                            continents = c.size();
                            planet = c.planet();
                            refreshTrueSize();
                        });
        this.addRenderableWidget(continentsButton);

        CycleButton<Integer> monthButton = CycleButton
                .builder((Integer m) -> Component.translatable(MOD_ID + ".month." + Season.monthName(m)), startMonth)
                .withValues(MONTHS)
                .withTooltip(m -> Tooltip.create(Component.translatable(MOD_ID + ".world_settings.start_month.tooltip")))
                .create(row2Left + row2Width + 4, top + 34, row2Width, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.start_month"),
                        (button, m) -> startMonth = m);
        this.addRenderableWidget(monthButton);

        CycleButton<Integer> bordersButton = CycleButton
                .builder((Integer v) -> Component.translatable(MOD_ID + ".world_settings.biome_borders."
                        + (v >= WorldBiomes.ECOTONES ? "natural" : "classic")), biomeBorders)
                .withValues(java.util.List.of(WorldBiomes.ECOTONES, WorldBiomes.CLASSIC))
                .withTooltip(v -> Tooltip.create(Component.translatable(MOD_ID + ".world_settings.biome_borders."
                        + (v >= WorldBiomes.ECOTONES ? "natural" : "classic") + ".tooltip")))
                .create(row2Left + 2 * (row2Width + 4), top + 34, row2Width, ROW_HEIGHT,
                        Component.translatable(MOD_ID + ".world_settings.biome_borders"),
                        (button, v) -> biomeBorders = v);
        this.addRenderableWidget(bordersButton);

        addCenteredText(BIOMES_HEADER, centerX, top + 92 + more, 0xFFFFFF);
        int rowY = top + 104 + more;
        // two columns, or three where the window is too low for five rows and the buttons under them
        int count = AzonalBiomeToggles.TOGGLEABLE.size();
        int columns = rowY + (count + 1) / 2 * ROW_STEP + ROW_HEIGHT + 4 <= this.height ? 2 : 3;
        int gap = columns == 2 ? 8 : 4;
        int cellWidth = Math.min(TOGGLE_WIDTH, (this.width - 8 - (columns - 1) * gap) / columns);
        int leftX = centerX - (columns * cellWidth + (columns - 1) * gap) / 2;
        for (int i = 0; i < AzonalBiomeToggles.TOGGLEABLE.size(); i++) {
            TDBiome biome = AzonalBiomeToggles.TOGGLEABLE.get(i);
            int x = leftX + (i % columns) * (cellWidth + gap);
            int y = rowY + (i / columns) * ROW_STEP;
            CycleButton<Boolean> toggle = CycleButton.onOffBuilder(!disabled.contains(biome))
                    .create(x, y, cellWidth, ROW_HEIGHT, Component.literal(this.font.width(biome.displayName + ": OFF") <= cellWidth - 4 ? biome.displayName
                                    : biome.displayName.replaceFirst(" \\(.*", "")),   // the whole name stands beside it
                            (button, on) -> {
                                if (on) disabled.remove(biome); else disabled.add(biome);
                            });
            toggle.setTooltip(Tooltip.create(Component.literal(
                    "Off: land that would be " + biome.displayName
                            + " gets the surrounding climate biome instead.")));
            this.addRenderableWidget(toggle);
        }
        int afterToggles = rowY + (count + columns - 1) / columns * ROW_STEP;

        int buttonY = Math.min(this.height - ROW_HEIGHT - 4, afterToggles + 4);
        this.addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onDonePressed())
                .bounds(centerX - BUTTON_WIDTH - 4, buttonY, BUTTON_WIDTH, ROW_HEIGHT)
                .build());
        this.addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(centerX + 4, buttonY, BUTTON_WIDTH, ROW_HEIGHT)
                .build());

        refreshTrueSize();
    }

    /** 1:1 can be chosen for a planet only, and only if the game was made ready for it when it started; else the switch says why not. */
    private void refreshTrueSize() {
        boolean planets = planet && WorldPlanet.supports(continents) && WorldPlanet.fits(WorldScaleManager.METRE), can = TrueSize.obstacle() == null && planets;
        if (!can && trueSize) {
            trueSize = false;
            trueSizeButton.setValue(false);
        }
        trueSizeButton.active = can;
        // (another mod that draws far land: it stays the player's choice, but is said)
        String other = can ? FarView.inTheWay() : null;
        var tooltip = !can && TallSwitch.ON && TrueSize.obstacle() != null ? TrueSize.obstacle().copy()   // a mod that 1:1 worlds do not open with
                : Component.translatable(MOD_ID + ".world_settings.true_size." + (can ? "tooltip" : TallSwitch.ON ? "planets_only" : "switched_off"));
        trueSizeButton.setTooltip(Tooltip.create(other == null ? tooltip
                : Component.translatable(MOD_ID + ".world_settings.true_size.in_the_way", other).append("\n\n").append(tooltip)));
        setCentered(scaleHelpWidget, trueSize && other != null ? Component.translatable(MOD_ID + ".world_settings.true_size.in_the_way.help", other).withStyle(ChatFormatting.YELLOW)
                : (trueSize ? Component.translatable(MOD_ID + ".world_settings.true_size.help") : SCALE_HELP).copy().withStyle(ChatFormatting.GRAY));
        scaleTextField.setValue(trueSize ? "1:1" : typedScale);
        scaleTextField.setEditable(!trueSize);
        scaleTextField.active = !trueSize;
        updateInfo(scaleTextField.getValue());
    }

    private static String springsName(int version) {
        return version >= WorldSprings.MORE ? "more" : version == WorldSprings.EARTH ? "earth" : "none";
    }

    private static String deadwoodName(int version) {
        return version >= WorldDeadwood.STANDS ? "stands" : version == WorldDeadwood.FEW ? "few" : "none";
    }

    private static String structuresName(int version) {
        return version == WorldStructures.ALL ? "all" : "realistic";
    }

    private static String floraName(int version) {
        return version >= WorldFlora.LIVING_TREES ? "living" : version >= WorldFlora.SPECIES_V1 ? "species" : "classic";
    }

    /** One line describing the chosen scale (metres per block and the build range), or what is wrong with it. */
    private void updateInfo(String raw) {
        Component info, planetInfo = Component.empty();
        try {
            int scale = trueSize ? WorldScaleManager.METRE : Integer.parseInt(raw.trim());
            if (!trueSize && (scale < 1 || scale > WorldScaleManager.MAX_SCALE)) {
                info = Component.empty();
            } else {
                float mPerBlock = WorldPipelineModelConfig.nativeResolution() / scale;
                int sea = HeightConverter.defaultSeaLevelForScale(scale);
                int minY = trueSize ? WorldScaleManager.METRE_MIN_Y : scale > WorldScaleManager.MAX_STANDARD_SCALE ? sea - 128 : -64;
                // (1:1: short enough for the narrowest window, the switch says how large a block is)
                String text = trueSize ? String.format("Sea level Y %d, world Y %d to %d", sea, minY, HeightConverter.defaultMaxYForScale(scale))
                        : String.format("%.2f m per block, sea level Y %d, world Y %d to %d", mPerBlock, sea, minY, HeightConverter.defaultMaxYForScale(scale));
                MutableComponent c = Component.literal(text).withStyle(ChatFormatting.GRAY);
                String state = trueSize ? "  (test)" : scale == 8 ? "  (experimental)" : "";
                if (planetTextWidget == null || this.font.width(text + state) <= this.width - 4) {
                    c.append(Component.literal(state).withStyle(ChatFormatting.GOLD));
                }
                if (planet && WorldPlanet.supports(continents) && WorldPlanet.fits(scale)) {
                    long around = (long) WorldPlanet.PERIOD_PX * scale, poles = (long) WorldPlanet.POLE_PX * scale;
                    planetInfo = Component.literal(trueSize ? String.format(java.util.Locale.ROOT, "Planet: %,d km around", around / 1000)
                            : String.format(java.util.Locale.ROOT, "Planet: %,d blocks around, poles at z %,d", around, poles))
                            .withStyle(ChatFormatting.AQUA);
                    if (planetTextWidget == null) {
                        c.append("  ").append(planetInfo);
                    }
                }
                info = c;
            }
        } catch (NumberFormatException e) {
            info = Component.empty();
        }
        setCentered(infoTextWidget, info);
        if (planetTextWidget != null) {
            setCentered(planetTextWidget, planetInfo);
        }
    }

    /** StringWidget draws from its left edge, so dynamic lines are re-centred on every change. */
    private void setCentered(StringWidget widget, Component text) {
        widget.setMessage(text);
        int textWidth = this.font.width(text);
        widget.setWidth(Math.max(1, textWidth));
        widget.setX(this.width / 2 - textWidth / 2);
    }

    private void addCenteredText(Component text, int centerX, int y, int color) {
        int textWidth = this.font.width(text);
        MutableComponent coloredText = text.copy().withStyle(style -> style.withColor(color));
        StringWidget widget = new StringWidget(centerX - textWidth / 2, y, textWidth, 9, coloredText, this.font);
        this.addRenderableWidget(widget);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(parentScreen);
        }
    }

    private void onDonePressed() {
        String rawScaleValue = scaleTextField.getValue().trim();
        int selectedScale;
        try {
            selectedScale = trueSize ? WorldScaleManager.METRE : Integer.parseInt(rawScaleValue);
        } catch (NumberFormatException exception) {
            setCentered(infoTextWidget, ERROR_TEXT);
            return;
        }
        if (!trueSize && (selectedScale < 1 || selectedScale > WorldScaleManager.MAX_SCALE)) {
            setCentered(infoTextWidget, ERROR_TEXT);
            return;
        }
        applyWorldHeightForScale(selectedScale);
        WorldScaleSelectionState.setPendingScale(selectedScale);
        AzonalBiomeToggles.setPending(disabled);
        WorldRivers.setPending(rivers);
        ContinentSize.setPending(continents);
        WorldPlanet.setPending(WorldPlanet.supports(continents) && planet && WorldPlanet.fits(selectedScale)
                ? WorldPlanet.CURRENT : WorldPlanet.ENDLESS);
        WorldCalendar.setPendingStartMonth(startMonth);
        WorldFarming.setPending(farming);
        WorldBiomes.setPending(biomeBorders);
        WorldFlora.setPending(flora);
        WorldDeadwood.setPending(deadwood);
        WorldSprings.setPending(springs);
        WorldStructures.setPending(structures);
        onClose();
    }

    /**
     * Applies the dimension type (and, for scales 7 and 8 and for 1:1, the noise settings) of the chosen scale.
     */
    private void applyWorldHeightForScale(int selectedScale) {
        if (!(parentScreen instanceof CreateWorldScreen createWorldScreen)) {
            return;
        }

        createWorldScreen.getUiState().updateDimensions((registryAccess, selectedDimensions) -> {
            WorldDimensions updatedDimensions = updateOverworld(
                    registryAccess.lookup(Registries.DIMENSION_TYPE).orElseThrow(),
                    registryAccess.lookup(Registries.NOISE_SETTINGS).orElseThrow(),
                    selectedDimensions, selectedScale);
            return updatedDimensions == null ? selectedDimensions : updatedDimensions;
        });
    }

    /**
     * Replaces the overworld's dimension type with the scale's, and its generator settings with
     * the scale's (shared settings for 1-6, lowered sea level for 7 and 8).
     */
    private WorldDimensions updateOverworld(
            HolderGetter<DimensionType> dimensionTypeLookup,
            HolderGetter<NoiseGeneratorSettings> noiseSettingsLookup,
            WorldDimensions selectedDimensions,
            int selectedScale
    ) {
        LevelStem overworldOptions = selectedDimensions.get(LevelStem.OVERWORLD).orElse(null);
        if (overworldOptions == null) {
            return null;
        }

        ResourceKey<DimensionType> dimensionTypeKey = ResourceKey.create(
                Registries.DIMENSION_TYPE,
                Identifier.fromNamespaceAndPath(MOD_ID, selectedScale == WorldScaleManager.METRE ? "metre" : "terrain_diffusion_scale_" + selectedScale));
        Holder<DimensionType> selectedDimensionTypeEntry = dimensionTypeLookup.get(dimensionTypeKey).orElse(null);
        if (selectedDimensionTypeEntry == null) {
            return null;
        }

        ChunkGenerator generator = overworldOptions.generator();
        if (generator instanceof NoiseBasedChunkGenerator noiseGenerator) {
            String settingsPath = selectedScale == WorldScaleManager.METRE ? "metre" : selectedScale > WorldScaleManager.MAX_STANDARD_SCALE
                    ? "terrain_diffusion_scale_" + selectedScale : "terrain_diffusion";
            ResourceKey<NoiseGeneratorSettings> settingsKey = ResourceKey.create(
                    Registries.NOISE_SETTINGS, Identifier.fromNamespaceAndPath(MOD_ID, settingsPath));
            Holder<NoiseGeneratorSettings> settings = noiseSettingsLookup.get(settingsKey).orElse(null);
            if (settings == null) {
                return null;
            }
            if (!noiseGenerator.generatorSettings().is(settingsKey)) {
                generator = new NoiseBasedChunkGenerator(noiseGenerator.getBiomeSource(), settings);
            }
        }

        LevelStem updatedOverworldOptions = new LevelStem(selectedDimensionTypeEntry, generator);

        Map<ResourceKey<LevelStem>, LevelStem> updatedDimensionMap =
                new HashMap<>(selectedDimensions.dimensions());
        updatedDimensionMap.put(LevelStem.OVERWORLD, updatedOverworldOptions);
        return new WorldDimensions(updatedDimensionMap);
    }
}
