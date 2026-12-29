package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology.Ore;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockHistory;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockSection;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockTone;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rocks;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The blocks of a world whose rock has a history ({@link RockHistory}): the rock of {@link Rocks#history}, its blocks ({@link RockBlocks}) and
 * its ores ({@link RockOres}). Below the game's own border the deep crust is what it is in every world: deepslate with the deep ores.
 *
 * <p>Whoever lays the ground asks for nearly every block of a chunk, so its sections are worked out as a whole and kept by the thread until it goes on to
 * another chunk ({@link #laid}). Whoever only looks at a few blocks asks for them one by one ({@link #seen}): the same rock, though on a bent bed the
 * finer layers within it may lie a metre higher or lower than they are laid.
 */
final class HistoryBlocks {
    private HistoryBlocks() {
    }

    private static final int N = RockSection.N;
    private static final RockKind[] KINDS = RockKind.values();
    private static final BlockState TUFF = Blocks.TUFF.defaultBlockState(), DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y),
            RED_T = Blocks.DYED_TERRACOTTA.red().defaultBlockState();

    /** The blocks of a section, by {@link RockSection#index}, and their kinds of rock. */
    private static final class Section {
        int y;
        final BlockState[] block = new BlockState[RockSection.SIZE];
        final byte[] kind = new byte[RockSection.SIZE];
    }

    /** What a thread keeps: the sections of the chunk it is at. */
    private static final class Desk implements RockOres.Host {
        /** Of which world and which settings ({@link Geology.Column#stamp}); no more of the world, or it would stay in memory with the thread. */
        private long stamp;
        private int cx, cz, used;
        private Section[] sections = new Section[16];
        private final RockSection raw = new RockSection();
        private final Rock one = new Rock();
        // the box the ores are being put into
        private Section into;
        private int x0, y0, z0;
        // the one block that is looked at
        private int lone;
        private Ore found;

        @Override
        public int kind(int x, int y, int z) {
            return into == null ? lone : into.kind[RockSection.index(x - x0, y - y0, z - z0)];
        }

        @Override
        public void put(int x, int y, int z, Ore ore) {
            if (into == null) found = ore;
            else into.block[RockSection.index(x - x0, y - y0, z - z0)] = ore.stone;
        }

        Section section(Geology.Column c, int sy) {
            if (stamp != c.stamp || cx != c.rx >> 4 || cz != c.rz >> 4) {
                stamp = c.stamp;
                cx = c.rx >> 4;
                cz = c.rz >> 4;
                used = 0;
                if (sections.length > 64) sections = new Section[16];   // (high mountains; most chunks need fewer)
            }
            for (int i = 0; i < used; i++) if (sections[i].y == sy) {
                // (the next one asked for is most likely in the same section)
                Section s = sections[i];
                sections[i] = sections[0];
                return sections[0] = s;
            }
            if (used == sections.length) sections = java.util.Arrays.copyOf(sections, 2 * used);
            Section s = sections[used];
            if (s == null) s = new Section();
            else sections[used] = null;
            fill(s, c, sy);
            sections[used++] = sections[0];
            return sections[0] = s;
        }

        private void fill(Section s, Geology.Column c, int sy) {
            s.y = sy;
            x0 = cx << 4;
            y0 = sy << 4;
            z0 = cz << 4;
            double m = Rocks.metresPerBlock();
            RockHistory rock = Rocks.history();
            Rocks.section(rock, x0, y0, z0, RockField.BLOCKS, raw);
            int layer = Integer.MIN_VALUE;
            RockTone tone = RockTone.GREY;
            float[] much = RockOres.much(rock.plates());
            for (int j = 0; j < N; j++) {
                double y = (y0 + j - c.sea + 0.5) * m;
                for (int k = 0; k < N; k++) {
                    double z = (z0 + k + 0.5) * m;
                    int q = RockSection.index(0, j, k);
                    for (int i = 0; i < N; i++, q++) {
                        if (raw.layer[q] != layer) tone = rock.tone(layer = raw.layer[q]);
                        RockKind kind = KINDS[raw.kind[q]];
                        s.kind[q] = raw.kind[q];
                        s.block[q] = plain(c.seed, kind, layer, tone, raw.above[q], (x0 + i + 0.5) * m, y, z, m, much, x0 + i, y0 + j, z0 + k);
                    }
                }
            }
            into = s;
            RockOres.pockets(c.seed, x0, y0, z0, N, c.sea, m, much, this);
            into = null;
        }

        /** One block by itself. */
        BlockState single(Geology.Column c, int y) {
            double m = Rocks.metresPerBlock(), px = (c.rx + 0.5) * m, py = (y - c.sea + 0.5) * m, pz = (c.rz + 0.5) * m;
            RockHistory now = Rocks.history();
            now.at(px, py, pz, RockField.KIND, one);
            lone = one.kind.ordinal();
            float[] much = RockOres.much(now.plates());
            found = null;
            RockOres.pockets(c.seed, c.rx, y, c.rz, 1, c.sea, m, much, this);
            return found != null ? found.stone : plain(c.seed, one.kind, one.layer, now.tone(one.layer), one.above, px, py, pz, m, much, c.rx, y, c.rz);
        }
    }

    private static final ThreadLocal<Desk> DESK = ThreadLocal.withInitial(Desk::new);

    /** The block of a rock with what runs along its beds: seams of coal and iron, banded iron. */
    private static BlockState plain(long seed, RockKind kind, int layer, RockTone tone, float above, double x, double y, double z, double m, float[] much, int bx, int by, int bz) {
        if (RockOres.seams(kind)) {
            Ore o = RockOres.seam(seed, kind, layer, above, x, z, m, much, bx, by, bz);
            if (o != null) return o.stone;
        } else if (RockOres.banded(kind, layer)) {
            if (Geology.u01(Geology.hash(seed, bx, by, bz, 62)) < RockOres.BANDED_ORE) return Ore.IRON.stone;
            return ((long) Math.floor(above / Math.max(2.5, m)) & 1) == 0 ? RED_T : DEEPSLATE;
        }
        return RockBlocks.of(kind, layer, tone, above, x, y, z, m);
    }

    /** Whether the deep crust begins above a block of the column; its border is frayed over 8 blocks. */
    private static boolean deep(Geology.Column c, int y) {
        return y < c.deepTop || y < c.deepTop + 8 && Geology.u01(Geology.hash(c.seed, c.rx, y, c.rz, 5)) * 8f > y - c.deepTop;
    }

    private static BlockState pipe(Geology.Column c, int y, boolean deep) {
        float richer = (float) Math.max(0.3, Math.min(2.0, (c.sea - y) / 64.0 + 0.6));
        if (Geology.pocket(c.seed, c.rx, y, c.rz, 401, 0.006f * richer)) return Ore.DIAMOND.in(deep);
        return deep ? DEEPSLATE : TUFF;
    }

    /**
     * The block a rule of the ground lays at height y, or null where that rule lays none ({@link Geology.Column#blockAt(int, int)}): rock shows through scree in
     * patches, more of them the steeper it is and in rock without beds; on gentle ground now and then, and only there.
     */
    static BlockState laid(Geology.Column c, int y, int role) {
        boolean deep = deep(c, y);
        Section s = deep || c.inPipe ? null : DESK.get().section(c, y >> 4);
        int q = s == null ? 0 : RockSection.index(c.rx & 15, y & 15, c.rz & 15);
        if (role == Geology.Column.ROLE_TOR || role == Geology.Column.ROLE_OUTCROP) {
            boolean bedded = s != null && bedded(KINDS[s.kind[q]]);
            if (role == Geology.Column.ROLE_TOR) {
                if (deep || bedded || c.outcrop < 0.98f) return null;
            } else {
                float t = StrataStyle.smooth01((c.slope - 0.45f) / 0.45f);
                if (c.outcrop < 1f - (bedded ? 0.12f + 0.23f * t : 0.30f + 0.20f * t)) return null;
            }
        }
        return c.inPipe ? pipe(c, y, deep) : deep ? c.deepCrust(y) : s.block[q];
    }

    /** The same block for somebody who only looks at a few. */
    static BlockState seen(Geology.Column c, int y) {
        boolean deep = deep(c, y);
        return c.inPipe ? pipe(c, y, deep) : deep ? c.deepCrust(y) : DESK.get().single(c, y);
    }

    /** Resistance to weathering (-1 clay .. 1 massive rock) of the rock at height y, NaN in the deep crust. */
    static float resistance(Geology.Column c, int y) {
        if (y < c.deepTop + 8 || c.inPipe) return Float.NaN;
        Rock r = DESK.get().one;
        double m = Rocks.metresPerBlock();
        Rocks.history().at((c.rx + 0.5) * m, (y - c.sea + 0.5) * m, (c.rz + 0.5) * m, RockField.KIND, r);
        return r.hard;
    }

    private static boolean bedded(RockKind k) {
        return k.layered && k.group != RockKind.Group.VOLCANIC && k.group != RockKind.Group.METAMORPHIC;
    }

    /** Width (m) of the cells that hold at most one kimberlite pipe each. */
    private static final int PIPES = 1536;

    /** Whether a column lies in a kimberlite pipe (4 to 8 blocks across): they stand in the old, quiet cores of continents. */
    static boolean pipe(long seed, int rx, int rz) {
        double m = Rocks.metresPerBlock(), x = (rx + 0.5) * m, z = (rz + 0.5) * m;
        long cx = (long) Math.floor(x / PIPES), cz = (long) Math.floor(z / PIPES);
        for (long i = cx - 1; i <= cx + 1; i++) {
            for (long k = cz - 1; k <= cz + 1; k++) {
                long h = Geology.hash(seed, (int) i, 77, (int) k, 991);
                if (Geology.u01(h) >= 0.3f) continue;
                double px = (i + 0.15 + 0.7 * Geology.u01(Geology.mix(h + 1))) * PIPES, pz = (k + 0.15 + 0.7 * Geology.u01(Geology.mix(h + 2))) * PIPES;
                double r = 2 + 2 * Geology.u01(Geology.mix(h + 3)), dx = (x - px) / m, dz = (z - pz) / m;
                if (dx * dx + dz * dz < r * r) return Rocks.history().old(px, pz) > Geology.u01(Geology.mix(h + 4));
            }
        }
        return false;
    }

    /** Where a column of a planet really is: {x, z} after the ways round it and over its poles; elsewhere it is where it is. */
    static int[] home(int x, int z) {
        if (!WorldPlanet.active()) return new int[]{x, z};
        int zp = WorldPlanet.poleBlocks(), c = WorldPlanet.periodBlocks();
        return WorldPlanet.rowMirrored(z, zp) ? new int[]{(int) WorldPlanet.wrap(x + (long) c / 2, c), (int) WorldPlanet.foldRow(z, zp)} : new int[]{WorldPlanet.wrap(x, c), z};
    }
}
