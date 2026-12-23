package com.github.xandergos.terraindiffusionmc.client.settings;

import com.github.xandergos.terraindiffusionmc.client.shader.ShaderPackSetup;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Page;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Vector2i;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The middle of the settings screen: a page of options, the overview of all pages, or what a search has found. */
public final class PageView extends OptionList {
    /** How long the mouse rests on an option before it is explained, so that one can move along the list. */
    private static final long REST_MS = 250;

    private final OptionValues values;
    private final Consumer<Page> open;
    private Page page;
    private String search = "";
    /** What is said over the page. */
    private List<Component> notes = List.of();
    private OptionRow over;
    private long since;

    public PageView(Minecraft mc, int width, int height, int y, OptionValues values, Consumer<Page> open) {
        super(mc, width, height, y);
        this.values = values;
        this.open = open;
    }

    /** Shows a page (null: the overview), or what a search finds. */
    public void fill(Page page, String search) {
        commit();
        this.page = page;
        this.search = search;
        clearEntries();
        if (!search.isBlank()) {
            List<ConfigOption> found = OptionTexts.search(search, values);
            if (found.isEmpty()) addText(OptionTexts.grey("search.none"), false, true);
            Page last = null;
            for (ConfigOption o : found) {
                if (o.page != last) addText(OptionTexts.page(o.page).copy().withStyle(ChatFormatting.GRAY), true, last == null);
                last = o.page;
                add(new OptionRow(o, values, getRowWidth()));
            }
        } else if (page == null) {
            overview();
        } else {
            notes = values.notes(page);
            for (Component note : notes) addText(note, false, true);
            String section = "";
            for (ConfigOption o : values.of(page)) {
                if (!o.section().equals(section)) addText(Component.translatable(OptionTexts.K + "section." + o.section()), true, children().isEmpty());
                section = o.section();
                add(new OptionRow(o, values, getRowWidth()));
            }
            if (page == Page.CLOUDS) addButtons(List.of(Button.builder(Component.translatable(OptionTexts.K + "install_packs"), b -> ShaderPackSetup.runInBackground(true))
                    .tooltip(Tooltip.create(Component.translatable(OptionTexts.K + "install_packs.tooltip"))).build()), 1);
        }
        setScrollAmount(scrollAmount());   // (not past the end of a shorter list)
    }

    private void overview() {
        int columns = getRowWidth() >= 400 ? 3 : 2;
        List<AbstractWidget> row = new ArrayList<>();
        for (Page p : Page.values()) {
            int n = values.changedOn(p);
            MutableComponent name = OptionTexts.page(p).copy();
            if (n > 0) name.append(Component.literal(" (" + n + ")").withStyle(ChatFormatting.GOLD));
            MutableComponent tip = Component.translatable(OptionTexts.K + "page." + p.id() + ".tooltip");
            if (n > 0) tip.append("\n").append((n == 1 ? Component.translatable(OptionTexts.K + "changed.one") : Component.translatable(OptionTexts.K + "changed.many", n)).withStyle(ChatFormatting.GOLD));
            row.add(Button.builder(name, b -> open.accept(p)).tooltip(Tooltip.create(tip)).build());
            if (row.size() == columns) {
                addButtons(row, columns);
                row = new ArrayList<>();
            }
        }
        if (!row.isEmpty()) addButtons(row, columns);
    }

    /** Other values hold than before. */
    public void refresh() {
        boolean anew = page == null && search.isBlank() || page == Page.WORLD;
        for (Row r : children()) if (r instanceof OptionRow o) anew |= o.outdated();
        if (page != null && search.isBlank()) anew |= !values.notes(page).equals(notes);
        if (anew) {
            fill(page, search);
        } else {
            for (Row r : children()) if (r instanceof OptionRow o) o.show();
        }
    }

    /** Takes what is typed in a field and not confirmed yet. */
    public void commit() {
        for (Row r : children()) if (r instanceof OptionRow o && o.typing()) o.commit();
    }

    public boolean typing() {
        for (Row r : children()) if (r instanceof OptionRow o && o.typing()) return true;
        return false;
    }

    /** Explains the option the mouse rests on, under its row or over it, as wide as it must be to fit there. */
    public void tooltip(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        OptionRow row = pointed(mouseX, mouseY);
        if (row != over) {
            over = row;
            since = System.currentTimeMillis();
        }
        if (row == null || isDragging() || System.currentTimeMillis() - since < REST_MS) return;
        List<Component> text = OptionTexts.tooltip(row.option, values);
        if (row.wrong() != null) text.addFirst(row.wrong().copy().withStyle(ChatFormatting.RED));
        int top = Math.max(row.getY(), getY()), bottom = Math.min(row.getY() + row.getHeight(), getBottom());
        int room = Math.max(top, g.guiHeight() - bottom) - 14, most = g.guiWidth() - 24;
        List<FormattedCharSequence> lines = List.of();
        for (int w = 220; ; w += 40) {
            lines = new ArrayList<>();
            for (Component c : text) lines.addAll(minecraft.font.split(c, Math.min(w, most)));
            if (lines.size() * 10 <= room || w >= most) break;
        }
        g.setTooltipForNextFrame(minecraft.font, lines, (screenWidth, screenHeight, x, y, w, h) -> {
            int left = Math.clamp(row.getX() + 6, 6, Math.max(6, screenWidth - w - 6));
            int under = bottom + 6, above = top - h - 6;
            return new Vector2i(left, under + h + 6 <= screenHeight ? under : above >= 6 ? above : Math.max(6, screenHeight - h - 6));
        }, mouseX, mouseY, false);
    }
}
