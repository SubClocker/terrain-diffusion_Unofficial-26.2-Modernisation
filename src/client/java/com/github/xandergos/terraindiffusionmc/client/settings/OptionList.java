package com.github.xandergos.terraindiffusionmc.client.settings;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** The scrolling part of a page: options, headings, notes and rows of buttons. */
class OptionList extends ContainerObjectSelectionList<OptionList.Row> {
    abstract static class Row extends ContainerObjectSelectionList.Entry<Row> {
        List<AbstractWidget> widgets() {
            return List.of();
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return widgets();
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return widgets();
        }
    }

    private final int rowWidth;

    OptionList(Minecraft mc, int width, int height, int y) {
        super(mc, width, height, y, 24);
        rowWidth = rowWidth(width);
        centerListVertically = false;
    }

    static int rowWidth(int width) {
        return Math.min(width - 24, 440);
    }

    @Override
    public int getRowWidth() {
        return rowWidth;
    }

    @Override
    protected int scrollBarX() {
        return Math.min(getRowRight() + 4, getRight() - scrollbarWidth() - 1);
    }

    void add(OptionRow row) {
        addEntry(row, row.height());
    }

    /** A line of its own across the list: a heading (with some room over it) or a note. */
    void addText(Component text, boolean heading, boolean first) {
        List<FormattedCharSequence> lines = minecraft.font.split(text, rowWidth - 8);
        int over = heading ? first ? 3 : 9 : 3;
        addEntry(new Row() {
            @Override
            public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float a) {
                int y = getY() + over;
                for (FormattedCharSequence line : lines) {
                    g.text(minecraft.font, line, heading ? getX() + 4 : getX() + (getWidth() - minecraft.font.width(line)) / 2, y, OptionRow.WHITE);
                    y += 10;
                }
                if (heading) g.fill(getX() + 4, y - 1, getX() + getWidth() - 4, y, 0x60FFFFFF);
            }
        }, over + 10 * lines.size() + (heading ? 3 : 4));
    }

    /** Buttons side by side, each as wide as the others. */
    void addButtons(List<? extends AbstractWidget> buttons, int columns) {
        int w = (rowWidth - 8 - 4 * (columns - 1)) / columns;
        for (AbstractWidget b : buttons) b.setWidth(w);
        addEntry(new Row() {
            @Override
            List<AbstractWidget> widgets() {
                return List.copyOf(buttons);
            }

            @Override
            public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float a) {
                int x = getX() + 4;
                for (AbstractWidget b : buttons) {
                    b.setPosition(x, getY() + 2);
                    b.extractRenderState(g, mouseX, mouseY, a);
                    x += w + 4;
                }
            }
        }, 24);
    }

    /** The option under the mouse, or the one the keyboard is at. */
    OptionRow pointed(int mouseX, int mouseY) {
        if (minecraft.getLastInputType().isKeyboard()) return getFocused() instanceof OptionRow r ? r : null;
        return isMouseOver(mouseX, mouseY) && getEntryAtPosition(mouseX, mouseY) instanceof OptionRow r && r.explains(mouseX, mouseY) ? r : null;
    }
}
