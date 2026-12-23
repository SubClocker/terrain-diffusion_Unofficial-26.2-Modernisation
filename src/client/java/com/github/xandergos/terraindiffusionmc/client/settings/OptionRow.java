package com.github.xandergos.terraindiffusionmc.client.settings;

import com.github.xandergos.terraindiffusionmc.config.ConfigOption;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * One option in the list of a page: its name (gold when it is not at its default), under it when a change counts if that
 * is not at once (or what counts until then), its control and, when it was changed, a button that puts it back.
 */
final class OptionRow extends OptionList.Row {
    static final int GOLD = 0xFFFFC84A, WHITE = 0xFFFFFFFF, GREY = 0xFFA0A0A0, SHADOW = 0xFF3F3F3F;
    private static final int RESET = 20, GAP = 4;

    final ConfigOption option;
    private final OptionValues values;
    private final Font font = Minecraft.getInstance().font;
    private final List<FormattedCharSequence> name, when;
    private final AbstractWidget control;
    private final Button reset;
    /** What the row was laid out for: with other things to say it is made anew. */
    private final String state;

    OptionRow(ConfigOption option, OptionValues values, int width) {
        this.option = option;
        this.values = values;
        int controlWidth = width >= 400 ? 170 : width >= 330 ? 150 : 130, text = width - controlWidth - RESET - 3 * GAP;
        name = font.split(OptionTexts.name(option), text);
        String behind = values.waitsBehind(option);
        boolean onServer = values.where == OptionValues.Where.SERVER;
        Component counts = behind != null ? OptionTexts.waits(option, behind, onServer) : OptionTexts.countsLater(option, onServer);
        when = counts == null ? List.of() : font.split(counts, text);
        control = control(controlWidth);
        control.active = values.locked(option) == null;
        reset = new Back();
        state = state();
        show();
    }

    private String state() {
        return values.waitsBehind(option) + "|" + (values.locked(option) == null) + "|" + values.known(option);
    }

    /** Whether the row must be made anew for what holds now. */
    boolean outdated() {
        return !state.equals(state());
    }

    int height() {
        return Math.max(24, 9 * (name.size() + when.size()) + 6);
    }

    /** Puts the present value into the control. */
    void show() {
        if (control instanceof Showing s) s.show(values.get(option));
        reset.visible = values.locked(option) == null && !values.isDefault(option);
    }

    /** Back to the default. A field that is being typed in shows it too: it would save the typed value again as soon as it is left. */
    private void putBack() {
        values.set(option, option.def);
        if (control instanceof Field f) f.put(values.get(option));
        show();
    }

    /** Takes what is typed, if it is a value. */
    void commit() {
        if (control instanceof Field f) f.commit();
    }

    boolean typing() {
        return control instanceof Field f && f.isFocused();
    }

    @Override
    List<AbstractWidget> widgets() {
        return List.of(control, reset);
    }

    @Override
    public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float a) {
        int x = getContentX(), y = getContentY(), h = getContentHeight();
        boolean locked = values.locked(option) != null, changed = !values.isDefault(option);
        reset.visible = !locked && changed;
        int ty = y + (h - 9 * (name.size() + when.size())) / 2 + 1;
        for (FormattedCharSequence line : name) {
            g.text(font, line, x + GAP, ty, locked ? GREY : changed ? GOLD : WHITE);
            ty += 9;
        }
        for (FormattedCharSequence line : when) {
            g.text(font, line, x + GAP, ty, WHITE);
            ty += 9;
        }
        if (changed && !locked) g.fill(x - 1, y + 2, x + 1, y + h - 2, GOLD);
        int right = x + getContentWidth();
        reset.setPosition(right - RESET, y + (h - 20) / 2);
        control.setPosition(right - RESET - GAP - control.getWidth(), y + (h - 20) / 2);
        control.extractRenderState(g, mouseX, mouseY, a);
        reset.extractRenderState(g, mouseX, mouseY, a);
    }

    /** Whether the row's tooltip is wanted here: everywhere but on the button that puts it back. */
    boolean explains(int mouseX, int mouseY) {
        return !(reset.visible && reset.isMouseOver(mouseX, mouseY));
    }

    /** What is wrong with what is typed, or null. */
    Component wrong() {
        return control instanceof Field f && f.wrong
                ? Component.translatable(OptionTexts.K + "invalid", OptionTexts.value(option, option.write(option.lo)), OptionTexts.value(option, option.write(option.hi))) : null;
    }

    // ---- controls ----

    private interface Showing {
        void show(String value);
    }

    private AbstractWidget control(int w) {
        if (option.kind == ConfigOption.Kind.TEXT || option.isNumber() && option.step == 0) return new Field(w);
        if (option.isNumber() || option.choices.size() > 6) return new Slider(w);
        return new Choice(w);
    }

    /** The button that puts the option back to its default. Its sign is drawn, as the one of the font is too small to see. */
    private final class Back extends Button {
        private static final String[] SIGN = {
                "...#......",
                "..##......",
                ".######...",
                "..##...#..",
                "...#....#.",
                "........#.",
                ".#......#.",
                ".#......#.",
                "..#....#..",
                "...####..."};

        Back() {
            super(0, 0, RESET, 20, Component.translatable(OptionTexts.K + "reset_option", OptionTexts.value(option, option.def)), b -> putBack(), DEFAULT_NARRATION);
            setTooltip(Tooltip.create(getMessage()));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
            extractDefaultSprite(g);
            sign(g, 1, SHADOW);
            sign(g, 0, WHITE);
        }

        private void sign(GuiGraphicsExtractor g, int shift, int colour) {
            int x = getX() + (getWidth() - SIGN[0].length()) / 2 + shift, y = getY() + (getHeight() - SIGN.length) / 2 + shift;
            for (int i = 0; i < SIGN.length; i++) for (int from = SIGN[i].indexOf('#'), to; from >= 0; from = SIGN[i].indexOf('#', to)) {
                for (to = from; to < SIGN[i].length() && SIGN[i].charAt(to) == '#'; ) to++;
                g.fill(x + from, y + i, x + to, y + i + 1, colour);
            }
        }
    }

    /** A button that goes on to the next value; back with Shift held. */
    private final class Choice extends Button implements Showing {
        Choice(int w) {
            super(0, 0, w, 20, Component.empty(), b -> {
            }, DEFAULT_NARRATION);
        }

        @Override
        public void onPress(InputWithModifiers input) {
            List<String> all = option.choices;
            int i = all.indexOf(values.get(option));
            values.set(option, all.get(Math.floorMod(input.hasShiftDown() ? Math.max(i, 0) - 1 : i + 1, all.size())));
            OptionRow.this.show();
        }

        @Override
        public void show(String value) {
            setMessage(OptionTexts.value(option, value));
        }

        @Override
        protected net.minecraft.network.chat.MutableComponent createNarrationMessage() {
            return OptionTexts.name(option).copy().append(": ").append(super.createNarrationMessage());
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
            extractDefaultSprite(g);
            extractDefaultLabel(g.textRendererForWidget(this, GuiGraphicsExtractor.HoveredTextEffects.NONE));
        }
    }

    /** A slider over a number's steps or a long list of choices. It counts when it is let go. */
    private final class Slider extends AbstractSliderButton implements Showing {
        private final int steps = option.isNumber() ? (int) Math.round((option.hi - option.lo) / option.step) : option.choices.size() - 1;
        private String at = "";

        Slider(int w) {
            super(0, 0, w, 20, Component.empty(), 0);
        }

        @Override
        public void show(String v) {
            at = v;
            value = option.isNumber() ? (ConfigOption.parse(v) - option.lo) / (option.hi - option.lo) : Math.max(0, option.choices.indexOf(v)) / (double) steps;
            updateMessage();
        }

        /** To one of the steps (the ends of the range are steps even if it is no whole number of them long). */
        private void to(int step) {
            int s = Math.clamp(step, 0, steps);
            at = !option.isNumber() ? option.choices.get(s) : option.write(s == steps ? option.hi : option.lo + s * option.step);
            value = option.isNumber() ? (ConfigOption.parse(at) - option.lo) / (option.hi - option.lo) : s / (double) steps;
            updateMessage();
        }

        @Override
        protected void applyValue() {
            to((int) Math.round(value * steps));
        }

        @Override
        protected void updateMessage() {
            setMessage(OptionTexts.value(option, at));
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (!canChangeValue || !event.isLeft() && !event.isRight()) return super.keyPressed(event);
            double here = value * steps;   // (a value from the file may lie between two steps)
            to(event.isLeft() ? (int) Math.ceil(here - 1e-6) - 1 : (int) Math.floor(here + 1e-6) + 1);
            commit();
            return true;
        }

        @Override
        public void onRelease(MouseButtonEvent event) {
            super.onRelease(event);
            commit();
        }

        private void commit() {
            values.set(option, at);
            OptionRow.this.show();
        }
    }

    /** A field to type a number or a text into. It counts with Enter or when the field is left. */
    private final class Field extends EditBox implements Showing {
        private boolean wrong;

        Field(int w) {
            super(OptionRow.this.font, 0, 0, w, 20, OptionTexts.name(option));
            setMaxLength(option.isNumber() ? 12 : 200);
            setResponder(s -> {
                wrong = option.check(s) == null;
                setTextColor(wrong ? 0xFFFF6060 : DEFAULT_TEXT_COLOR);
            });
        }

        @Override
        public void show(String v) {
            setEditable(values.locked(option) == null);
            if (!isFocused()) put(v);
        }

        private void put(String v) {
            setValue(option.isNumber() ? option.write(ConfigOption.parse(v)) : v);
            moveCursorToStart(false);
        }

        void commit() {
            if (!wrong && values.locked(option) == null) values.set(option, getValue());
        }

        @Override
        public void setFocused(boolean focused) {
            boolean left = isFocused() && !focused;
            super.setFocused(focused);
            if (!left) return;
            commit();
            show(values.get(option));
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (!event.isConfirmation()) return super.keyPressed(event);
            commit();
            return true;
        }

        @Override
        public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
            super.extractWidgetRenderState(g, mouseX, mouseY, a);
            String unit = option.unit.trim();
            if (!unit.isEmpty() && !isFocused()) g.text(OptionRow.this.font, unit, getRight() - 5 - OptionRow.this.font.width(unit), getY() + 6, GREY);
        }
    }
}
