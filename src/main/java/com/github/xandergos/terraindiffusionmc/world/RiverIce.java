package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ServerLevelAccessor;

/**
 * Where a river runs too fast for ice, when the world is made and in play.
 *
 * <p>A sheet of ice grows on water that stands still or creeps. Where the surface runs faster than about 0.6 m/s the
 * turbulence keeps mixing the skim ice under and carries the crystals off (frazil), so rapids, riffles and brisk
 * streams stay open through the hardest winter while pools, slow brooks and lakes beside them freeze. The speeds are
 * those of the river's hydraulics at its mean flow, the same that push swimmers ({@link RiverWater}). The water at the
 * banks of a brisk river is slow, but its ice would close in on the open middle block by block: within
 * {@link #REACH} blocks of fast water a river stays open altogether.
 */
public final class RiverIce {
    /** Speed (m/s) from which water stays open. */
    public static final float OPEN_SPEED = 0.6f;
    /** A river's own water stays open this many blocks from fast water; a lake's, and water beside the channel, {@link #STILL_REACH}. */
    static final int REACH = 12, STILL_REACH = 2;

    /** What is known of the ice at a place. UNKNOWN: the river's data are not at hand (in play only; they were asked for). */
    public enum State { MAY_FREEZE, STAYS_OPEN, UNKNOWN }

    /** The speed (m/s) of the river in a column: 0 where none runs, NaN where it is not known. */
    interface Speeds {
        float at(int x, int z);
    }

    private RiverIce() {
    }

    private static final ThreadLocal<RiverWater.Flow> FLOW = ThreadLocal.withInitial(RiverWater.Flow::new);

    /**
     * Whether the water surface at {@code pos} is kept open by fast water. While the world is made the terrain's tiles
     * are at hand; in play they are only looked at, and a missing one is asked for in the background.
     */
    public static State at(LevelReader level, BlockPos pos) {
        if (!RiverWater.isActive() || !(level instanceof ServerLevelAccessor a) || a.getLevel().dimension() != Level.OVERWORLD) {
            return State.MAY_FREEZE;
        }
        boolean generate = !(level instanceof ServerLevel);
        int x = pos.getX(), z = pos.getZ();
        // a pool on a bridge or in a cave under the river is not the river's water
        RiverWater.Flow f = FLOW.get();
        if (RiverWater.lookAt(x, z, f, generate) > 0f && (pos.getY() > f.level + 1 || pos.getY() < f.ground - 3)) return State.MAY_FREEZE;
        State s = around((cx, cz) -> RiverWater.lookAt(cx, cz, null, generate), x, z);
        // (nothing can be asked for without the terrain models: vanilla's rule stands)
        if (s == State.UNKNOWN && !LocalTerrainProvider.requestTiles(x - REACH, z - REACH, x + REACH, z + REACH)) return State.MAY_FREEZE;
        return s;
    }

    /** The rule itself, for the water of column (x, z). */
    static State around(Speeds speeds, int x, int z) {
        float own = speeds.at(x, z);
        if (Float.isNaN(own)) return State.UNKNOWN;
        if (own >= OPEN_SPEED) return State.STAYS_OPEN;
        int reach = own > 0f ? REACH : STILL_REACH;
        boolean unknown = false;
        for (int r = 1; r <= reach; r++) {   // ring by ring: fast water is mostly close
            for (int d = -r; d <= r; d++) {
                for (int k = 0; k < 4; k++) {
                    int dx = k == 0 ? d : k == 1 ? -d : k == 2 ? r : -r, dz = k == 0 ? -r : k == 1 ? r : k == 2 ? d : -d;
                    if (d == r || dx * dx + dz * dz > reach * reach + 1) continue;   // (each corner once)
                    float v = speeds.at(x + dx, z + dz);
                    if (v >= OPEN_SPEED) return State.STAYS_OPEN;
                    unknown |= Float.isNaN(v);
                }
            }
        }
        return unknown ? State.UNKNOWN : State.MAY_FREEZE;
    }
}
