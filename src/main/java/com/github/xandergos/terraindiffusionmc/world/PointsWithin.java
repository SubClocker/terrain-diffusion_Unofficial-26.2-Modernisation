package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.village.poi.PoiType;

import java.util.function.Predicate;

/**
 * What a search for beds, places of work or bells asks for, and between which heights it can find any.
 *
 * <p>The game asks every section of the whole height in each column around, 24 in its own world and 176 in one of this mod's, and drops what lies farther off than
 * the radius only afterwards. A villager without a bed, work or a bell looks for one every second or two, and in a town that was a quarter of the server's time.
 * With this the game itself asks only the sections within the radius above and below. It finds the same places in the same order.
 *
 * @param below the section that lies the radius below the middle, inside the world or not
 * @param above the section that lies the radius above it
 */
public record PointsWithin(Predicate<Holder<PoiType>> type, int below, int above) implements Predicate<Holder<PoiType>> {
    public static PointsWithin of(Predicate<Holder<PoiType>> type, BlockPos middle, int radius) {
        return new PointsWithin(type, (int) ((long) middle.getY() - radius >> 4), (int) ((long) middle.getY() + radius >> 4));
    }

    @Override
    public boolean test(Holder<PoiType> what) {
        return type.test(what);
    }

    /**
     * The first section to ask of a world that reaches from {@code lowest} to {@code highest}. There is always at least one, even for somebody far above or below the
     * world: the first section that is asked reads the whole column from the disk, and what the game reads stays as it was.
     */
    public int from(int lowest, int highest) {
        return Math.clamp(below, lowest, highest);
    }

    /** The last section to ask. */
    public int to(int lowest, int highest) {
        return Math.clamp(above, lowest, highest);
    }
}
