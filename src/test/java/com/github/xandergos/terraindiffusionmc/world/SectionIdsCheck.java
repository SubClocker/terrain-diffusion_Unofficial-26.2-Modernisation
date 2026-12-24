package com.github.xandergos.terraindiffusionmc.world;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import net.minecraft.core.IdMapper;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.chunk.HashMapPalette;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;

/**
 * What {@link SectionIds} makes of a section must be what the game makes of it: palette, numbers and bits, for blocks and
 * for biomes, from one kind to more than fit a palette, also where a kind is in the palette and no longer in the section.
 * (The game's own code runs here: no mixin is applied in this program.)
 */
public final class SectionIdsCheck {
    private static int checked;
    private static int one;

    public static void main(String[] args) throws Exception {
        IdMapper<Object> all = new IdMapper<>();
        Object[] kinds = new Object[30_000];
        for (int i = 0; i < kinds.length; i++) all.add(kinds[i] = "kind " + i);
        Random random = new Random(11);
        for (Strategy<Object> strategy : List.of(Strategy.createForBlockStates(all), Strategy.createForBiomes(all))) {
            int side = strategy.entryCount() == 4096 ? 16 : 4;
            for (int most : new int[]{1, 2, 3, 4, 5, 9, 17, 40, 200, 300, 3000}) {
                for (int n = 0; n < 40; n++) compare(strategy, filled(strategy, side, most, n, kinds, random));
            }
        }
        if (one < 80) throw new AssertionError("only " + one + " sections of one kind were looked at");
        System.out.println("section ids: " + checked + " sections as the game numbers them, " + one + " of one kind");
    }

    private static PalettedContainer<Object> filled(Strategy<Object> strategy, int side, int most, int n, Object[] kinds, Random random) {
        PalettedContainer<Object> c = new PalettedContainer<>(kinds[random.nextInt(kinds.length)], strategy);
        if (most == 1) return c;
        int first = random.nextInt(kinds.length - most);
        for (int y = 0; y < side; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
            // single blocks, few common and many rare ones, layers
            int k = n % 3 == 0 ? random.nextInt(most) : n % 3 == 1 ? (int) (most * Math.pow(random.nextDouble(), 4)) : y * most / side;
            c.getAndSetUnchecked(x, y, z, kinds[first + k]);
        }
        // one kind again, with the palette of many
        if (n % 10 == 9) for (int y = 0; y < side; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) c.getAndSetUnchecked(x, y, z, kinds[first]);
        return c;
    }

    private static void compare(Strategy<Object> strategy, PalettedContainer<Object> section) throws Exception {
        checked++;
        PalettedContainerRO.PackedData<Object> game = section.pack(strategy);
        if (section.bitsPerEntry() == 0) {
            one++;
            PalettedContainerRO.PackedData<Object> here = SectionIds.one(section.get(0, 0, 0));
            if (!here.paletteEntries().equals(game.paletteEntries()) || here.bitsPerEntry() != game.bitsPerEntry() || here.storage().isPresent() || game.storage().isPresent()) {
                throw new AssertionError("a section of one kind: the game " + game + ", here " + here);
            }
            return;
        }
        Object data = field(section);
        BitStorage storage = (BitStorage) part(data, "storage");
        @SuppressWarnings("unchecked") Palette<Object> palette = (Palette<Object>) part(data, "palette");
        HashMapPalette<Object> mine = new HashMapPalette<>(storage.getBits()), theirs = new HashMapPalette<>(storage.getBits());
        Method m = PalettedContainer.class.getDeclaredMethod("reencodeContents", BitStorage.class, Palette.class, Palette.class);
        m.setAccessible(true);
        if (!Arrays.equals((int[]) m.invoke(null, storage, palette, theirs), SectionIds.renumber(storage, palette, mine)) || !mine.getEntries().equals(theirs.getEntries())
                || !mine.getEntries().equals(game.paletteEntries())) {
            throw new AssertionError("a section of " + theirs.getSize() + " kinds is numbered in another way than by the game");
        }
    }

    private static Object field(PalettedContainer<?> section) throws ReflectiveOperationException {
        var f = PalettedContainer.class.getDeclaredField("data");
        f.setAccessible(true);
        return f.get(section);
    }

    private static Object part(Object data, String name) throws ReflectiveOperationException {
        Method m = data.getClass().getDeclaredMethod(name);
        m.setAccessible(true);
        return m.invoke(data);
    }
}
