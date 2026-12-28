package com.github.xandergos.terraindiffusionmc.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PaletteResize;
import net.minecraft.world.level.chunk.PalettedContainerRO;

/**
 * The step of saving a chunk that numbers the blocks (or biomes) of a section anew, in the order in which they come. The
 * game goes through the 4096 blocks of every section, also of plain air or rock, of which a world 2816 blocks high has
 * about 160 in every chunk; and it looks a block up in both palettes wherever it differs from the one before, which in
 * layered rock is nearly everywhere. Here a section of one block is that block, and in the others each number is looked up
 * once. The result is the same.
 */
public final class SectionIds {
    private SectionIds() {}

    /** A section that holds {@code value} throughout: a palette of one, and no numbers. */
    public static <T> PalettedContainerRO.PackedData<T> one(T value) {
        List<T> palette = new ArrayList<>(1);
        palette.add(value);
        return new PalettedContainerRO.PackedData<>(palette, Optional.empty(), 0);
    }

    /** The ids of a section's entries in palette {@code to}, which takes in what it does not have yet. */
    public static <T> int[] renumber(BitStorage section, Palette<T> from, Palette<T> to) {
        PaletteResize<T> fits = PaletteResize.noResizeExpected();
        int[] ids = new int[section.getSize()];
        section.unpack(ids);
        int[] known = new int[1 << section.getBits()];   // new id + 1 by old id, 0: not met yet
        for (int k = 0; k < ids.length; k++) {
            int old = ids[k], id = known[old];
            if (id == 0) known[old] = id = to.idFor(from.valueFor(old), fits) + 1;
            ids[k] = id - 1;
        }
        return ids;
    }
}
