package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.client.settings.OptionTexts;
import com.github.xandergos.terraindiffusionmc.client.settings.OptionValues;
import com.github.xandergos.terraindiffusionmc.client.settings.PageView;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Page;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Every option of Terrain Diffusion, on pages: the first gives an overview, the others hold the player's own options,
 * the rules of the worlds (which on a server its operators change), those of the open world, and what is for testing. A
 * row of tabs and the buttons at the bottom turn the pages; the field at the top searches all of them. What is on which
 * page, and every text, comes from the options' descriptions ({@code ServerOptions}, {@code ClientOptions}, {@code
 * WorldOptions}). Opened from Mod Menu (when installed) or with its key (Options, Controls, Key Binds, Terrain
 * Diffusion).
 */
public final class TerrainDiffusionSettingsScreen extends Screen {
    private static final String K = OptionTexts.K;
    private static final int TAB = 15, FOOTER = 28, SURE_TICKS = 60;
    /** Turns to the page last looked at when the screen is opened again. */
    private static Page last;

    private final Screen parent;
    private OptionValues values;
    /** Null: the overview. */
    private Page page;
    private String search = "";
    private PageView view;
    private EditBox searchField;
    private Button reset;
    /** The first tab shown when they do not all fit; -1: around the page's own. */
    private int firstTab = -1;
    private int sure;
    private boolean stale;

    public TerrainDiffusionSettingsScreen(Screen parent) {
        this(parent, last);
    }

    public TerrainDiffusionSettingsScreen(Screen parent, Page page) {
        super(Component.translatable(K + "title"));
        this.parent = parent;
        this.page = page;
    }

    @Override
    protected void init() {
        if (values == null) values = new OptionValues(() -> stale = true);
        double scrolled = view == null ? 0 : view.scrollAmount();
        boolean searching = searchField != null && searchField.isFocused();
        if (view != null) view.commit();

        int fieldWidth = Math.min(150, width / 3);
        searchField = new EditBox(font, width - fieldWidth - 8, 3, fieldWidth, 16, Component.translatable(K + "search"));
        searchField.setHint(Component.translatable(K + "search").withStyle(EditBox.SEARCH_HINT_STYLE));
        searchField.setMaxLength(60);
        searchField.setValue(search);
        searchField.setResponder(s -> {
            if (s.equals(search)) return;
            search = s;
            show();
        });
        addRenderableWidget(searchField);

        int top = tabs(22) + 3;
        view = new PageView(minecraft, width, height - FOOTER - top, top, values, this::turnTo);
        addRenderableWidget(view);

        int w = Math.min(90, (width - 16 - 44 - 4 * 4) / 4), y = height - 24;
        int x = (width - 4 * w - 44 - 4 * 4) / 2;
        reset = addRenderableWidget(Button.builder(Component.empty(), b -> {
            if (sure > 0) {
                values.reset(page);
                sure = 0;
            } else {
                sure = SURE_TICKS;
            }
            footer();
        }).bounds(x, y, w, 20).build());
        Button previous = addRenderableWidget(Button.builder(Component.translatable(K + "previous"), b -> turn(-1)).bounds(x + w + 4, y, w, 20).build());
        Button next = addRenderableWidget(Button.builder(Component.translatable(K + "next"), b -> turn(1)).bounds(x + 2 * w + 44 + 12, y, w, 20).build());
        previous.active = number() > 0;
        next.active = number() < Page.values().length;
        numberX = x + 2 * w + 8 + 22;
        addRenderableWidget(Button.builder(net.minecraft.network.chat.CommonComponents.GUI_DONE, b -> onClose()).bounds(x + 3 * w + 44 + 16, y, w, 20).build());
        show();
        view.setScrollAmount(scrolled);
        if (searching) setFocused(searchField);
    }

    private int numberX;

    /** Lays the tabs out from {@code y} on, in up to three rows as the window has room, or in one that shows a part of them. Gives where they end. */
    private int tabs(int y) {
        List<Tab> all = new ArrayList<>();
        all.add(new Tab(null));
        for (Page p : Page.values()) all.add(new Tab(p));
        int most = height >= 330 ? 3 : height >= 250 ? 2 : 1, room = width - 12;
        List<List<Tab>> rows = new ArrayList<>(List.of(new ArrayList<>()));
        int x = 0;
        for (Tab t : all) {
            if (x + t.getWidth() > room) {
                rows.add(new ArrayList<>());
                x = 0;
            }
            rows.getLast().add(t);
            x += t.getWidth() + 2;
        }
        if (rows.size() > most) return strip(all, y, room);
        for (List<Tab> row : rows) {
            place(row, y, 0);
            y += TAB + 1;
        }
        return y;
    }

    /** One row with the page's own tab and as many others as fit, between two buttons that move it along. */
    private int strip(List<Tab> all, int y, int room) {
        room -= 2 * 16;
        int from, to;
        if (firstTab >= 0) {
            from = to = Math.min(firstTab, all.size() - 1);
            int used = all.get(from).getWidth();
            while (to + 1 < all.size() && used + 2 + all.get(to + 1).getWidth() <= room) used += 2 + all.get(++to).getWidth();
            while (from > 0 && used + 2 + all.get(from - 1).getWidth() <= room) used += 2 + all.get(--from).getWidth();
        } else {
            from = to = number();
            int used = all.get(from).getWidth();
            for (boolean more = true; more; ) {
                more = false;
                if (to + 1 < all.size() && used + 2 + all.get(to + 1).getWidth() <= room) {
                    used += 2 + all.get(++to).getWidth();
                    more = true;
                }
                if (from > 0 && used + 2 + all.get(from - 1).getWidth() <= room) {
                    used += 2 + all.get(--from).getWidth();
                    more = true;
                }
            }
        }
        place(all.subList(from, to + 1), y, 16);
        int first = from, after = to + 1, n = all.size();
        // back by about as many tabs as are shown, on to the first that is not
        Button back = addRenderableWidget(Button.builder(Component.literal("«"), b -> move(Math.max(0, first - (after - first)))).bounds(4, y, 14, TAB).build());
        Button on = addRenderableWidget(Button.builder(Component.literal("»"), b -> move(Math.min(n - 1, after))).bounds(width - 18, y, 14, TAB).build());
        back.active = from > 0;
        on.active = to + 1 < n;
        return y + TAB + 1;
    }

    private void move(int first) {
        firstTab = first;
        rebuildWidgets();
    }

    private void place(List<Tab> row, int y, int margin) {
        int used = -2;
        for (Tab t : row) used += t.getWidth() + 2;
        int x = Math.max(6 + margin, (width - used) / 2);
        for (Tab t : row) {
            t.setPosition(x, y);
            addRenderableWidget(t);
            x += t.getWidth() + 2;
        }
    }

    private int number() {
        return page == null ? 0 : page.ordinal() + 1;
    }

    private void turn(int by) {
        int n = number() + by;
        if (n >= 0 && n <= Page.values().length) turnTo(n == 0 ? null : Page.values()[n - 1]);
    }

    private void turnTo(Page p) {
        view.commit();
        page = last = p;
        search = "";
        firstTab = -1;
        sure = 0;
        view.setScrollAmount(0);
        rebuildWidgets();
    }

    /** Fills the page for what holds now. */
    private void show() {
        view.fill(page, search);
        footer();
    }

    private void footer() {
        boolean some = page != null && search.isBlank() && values.resettable(page);
        reset.active = some;
        if (!some) sure = 0;
        reset.setMessage(Component.translatable(K + (sure > 0 ? "reset_page.sure" : "reset_page")));
        reset.setTooltip(Tooltip.create(Component.translatable(K + (some || page == null ? "reset_page.tooltip" : "reset_page.none"))));
    }

    @Override
    public void tick() {
        values.tick();
        if (sure > 0 && --sure == 0) footer();
        if (!stale) return;
        // (a list made anew would take the field away that is being typed in)
        if (view.typing()) return;
        stale = false;
        view.refresh();
        footer();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        Component title = !search.isBlank() ? Component.translatable(K + "search.results", search) : page == null ? getTitle() : OptionTexts.page(page);
        g.text(font, font.plainSubstrByWidth(title.getString(), searchField.getX() - 16), 8, 7, 0xFFFFFFFF);
        String n = number() + 1 + " / " + (Page.values().length + 1);
        g.text(font, n, numberX - font.width(n) / 2, height - 18, 0xFFFFFFFF);
        view.tooltip(g, mouseX, mouseY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP) {
            turn(event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN ? 1 : -1);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void removed() {
        if (view != null) view.commit();
        if (values != null) values.close();
    }

    /** One of the tabs under the title. */
    private final class Tab extends AbstractButton {
        private final Page of;

        Tab(Page of) {
            super(0, 0, 0, TAB, Component.translatable(K + "page." + (of == null ? "overview" : of.id()) + ".tab"));
            this.of = of;
            setWidth(font.width(getMessage()) + 8);
            if (of != null) setTooltip(Tooltip.create(OptionTexts.page(of)));
        }

        @Override
        public void onPress(InputWithModifiers input) {
            turnTo(of);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
            boolean here = of == page && search.isBlank();
            g.fill(getX(), getY(), getRight(), getBottom(), here ? 0xC0405878 : isHoveredOrFocused() ? 0xA0404040 : 0x80000000);
            if (here) g.fill(getX(), getBottom() - 1, getRight(), getBottom(), 0xFFFFFFFF);
            boolean changed = of != null && values.changedOn(of) > 0;
            g.text(font, getMessage(), getX() + 4, getY() + 3, changed ? 0xFFFFC84A : here || isHoveredOrFocused() ? 0xFFFFFFFF : 0xFFC0C0C0);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}
