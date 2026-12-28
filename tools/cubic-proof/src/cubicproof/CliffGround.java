package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.DensityFunction;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The finished ground against the rule it is made by, both ways round: a block that the rule puts there must not be missing, and one that a
 * cliff or a landform takes away must not stand. The rule is asked anew for each block. What decorations put into a gap (loose stones, snow,
 * plants) is counted by name and is no fault; rock of the ground itself is one.
 *
 * <p>-Dtd.check=cliffsaved -Dworld=folder: the same for a saved world, without a game, and with faults planted in what was read.
 */
final class CliffGround {
    /** What was found; {@code missing} and {@code standing} name the first places. */
    record Found(int places, int gone, int explained, int rows, int missing, int standing, int pools, int boulders, int loose, BlockPos pool, Map<String, Integer> decorations, List<String> names) {
        boolean good() {
            return missing == 0 && standing == 0;
        }

        @Override
        public String toString() {
            return String.format("%d places: %d without the top ground block of the tile, %d of them taken away by a cliff or a landform, %d left over; of %d blocks that cliffs and landforms may move %d are missing that belong there and %d stand that were taken away; %d wet hollows of a mire (one block of water on mud, dug by the plants' own step, also with a pebble or a branch in it) and %d boulders lying on a runout fan or a slide's deposit, %d loose blocks of chalk on the ground of chalk cliffs; decorations in such gaps %s%s",
                    places, gone, explained, gone - explained, rows, missing, standing, pools, boulders, loose, decorations, names.isEmpty() ? "" : "; " + String.join("; ", names));
        }
    }

    static Found judge(int cx, int cz, int r, Function<BlockPos, BlockState> world, java.util.function.Predicate<BlockState> rock) {
        return judge(cx, cz, r, world, rock, p -> false);
    }

    /**
     * @param rock  whether a block that stands in a gap is of the ground itself, not something put there afterwards
     * @param chalk whether a place is on chalk cliffs: their plants' step lays up to six single blocks of calcite a chunk on the ground
     */
    static Found judge(int cx, int cz, int r, Function<BlockPos, BlockState> world, java.util.function.Predicate<BlockState> rock, java.util.function.Predicate<BlockPos> chalk) {
        var land = new TerrainDiffusionDensityFunction();
        int[] rows = new int[3];
        int places = 0, gone = 0, explained = 0, asked = 0, missing = 0, standing = 0, pools = 0, boulders = 0, loose = 0;
        BlockPos pool = null;
        Map<Long, Integer> laid = new HashMap<>();
        Map<String, Integer> put = new TreeMap<>();
        List<String> names = new ArrayList<>();
        for (int x = (cx - r) * 16; x < (cx + r + 1) * 16; x++) for (int z = (cz - r) * 16; z < (cz + r + 1) * 16; z++) {
            TerrainDiffusionDensityFunction.column(x, z, rows);
            places++;
            int top = rows[0] - 1, lo = Math.min(top, rows[1]), hi = Math.max(top, rows[2]);
            if (hi - lo > 4_000) throw new IllegalStateException("rows " + lo + " to " + hi + " at " + x + "," + z);
            for (int y = lo; y <= hi; y++) {
                boolean solid = land.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0;
                BlockState b = world.apply(new BlockPos(x, y, z));
                boolean empty = b.isAir() || !b.getFluidState().isEmpty() && !b.canOcclude();
                if (y == top && b.isAir()) {
                    gone++;
                    if (!solid) explained++;
                }
                if (rows[1] <= rows[2]) asked++;
                if (solid && b.getFluidState().isSourceOfType(net.minecraft.world.level.material.Fluids.WATER) && world.apply(new BlockPos(x, y + 1, z)).isAir() && world.apply(new BlockPos(x, y - 1, z)).is(Blocks.MUD)
                        && land.compute(new DensityFunction.SinglePointContext(x, y + 1, z)) <= 0) {
                    pools++;
                    if (pool == null) pool = new BlockPos(x, y, z);
                } else if (solid && empty) {
                    missing++;
                    if (names.size() < NAMES) names.add("missing at " + x + " " + y + " " + z + ": " + b + ", over it " + world.apply(new BlockPos(x, y + 1, z)) + ", under it " + world.apply(new BlockPos(x, y - 1, z)) + ", ground of the tile up to " + top + (rows[1] <= rows[2] ? ", rows " + rows[1] + " to " + rows[2] : ""));
                } else if (!solid && !empty) {
                    if (b.isSolidRender() && land.compute(new DensityFunction.SinglePointContext(x, y - 1, z)) > 0 && !world.apply(new BlockPos(x, y + 1, z)).isSolidRender() && runout(x, z)) {
                        boulders++;
                    } else if (b.is(Blocks.CALCITE) && land.compute(new DensityFunction.SinglePointContext(x, y - 1, z)) > 0 && !world.apply(new BlockPos(x, y + 1, z)).isSolidRender()
                            && chalk.test(new BlockPos(x, y, z)) && laid.merge(ChunkPos.pack(x >> 4, z >> 4), 1, Integer::sum) <= 6) {
                        loose++;
                    } else if (b.isSolidRender() && rock.test(b)) {
                        standing++;
                        if (names.size() < NAMES) names.add("standing at " + x + " " + y + " " + z + ": " + b + String.format(" (the rule says %.4f)", land.compute(new DensityFunction.SinglePointContext(x, y, z))) + ", over it " + world.apply(new BlockPos(x, y + 1, z)) + ", under it " + world.apply(new BlockPos(x, y - 1, z)));
                    } else put.merge(b.getBlock().getDescriptionId().replaceAll(".*\\.", ""), 1, Integer::sum);
                }
            }
        }
        return new Found(places, gone, explained, asked, missing, standing, pools, boulders, loose, pool, put, names);
    }

    /** Whether the disturbance step puts single boulders of the local rock here: runout fans and the deposits of slides. */
    private static boolean runout(int x, int z) {
        var d = com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceHooks.sample(SEED, x, z);
        if (d == null) return false;
        byte t = d.type[d.idx(x, z)];
        return t == com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceField.FAN || t == com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceField.DEPOSIT;
    }

    private static final long SEED = Long.getLong("td.seed", 5225971578199142948L);
    private static final int NAMES = Integer.getInteger("td.names", 12);

    static void main(String[] a) throws Exception {
        BedCheck.open();
        String[] at = System.getProperty("td.places").split(",");
        int cx = Integer.parseInt(at[0]) >> 4, cz = Integer.parseInt(at[1]) >> 4, r = Integer.getInteger("r", 4);
        Map<Long, Map<Integer, int[]>> read = new HashMap<>();
        java.util.Set<String> own = new java.util.TreeSet<>();
        SavedColumns.each(Path.of(System.getProperty("world")), tag -> {
            int x = tag.getIntOr("xPos", 0), z = tag.getIntOr("zPos", 0);
            if (Math.abs(x - cx) > r || Math.abs(z - cz) > r) return;
            Map<Integer, int[]> of = new HashMap<>();
            for (Tag t : tag.getListOrEmpty("sections")) {
                CompoundTag s = (CompoundTag) t;
                int y = s.getIntOr("Y", 0);
                if (y >= -30 && y <= 60 && s.contains("block_states")) of.put(y, SavedColumns.blocks(s, b -> net.minecraft.world.level.block.state.BlockState.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE, b).result().orElseGet(() -> {
                    own.add(((CompoundTag) b).getStringOr("Name", "?")); // (the mod's own blocks are not there without a game: all of them are small things that lie or grow on the ground)
                    return Blocks.SHORT_GRASS.defaultBlockState();
                })));
            }
            read.put(ChunkPos.pack(x, z), of);
        });
        System.out.printf("[cliffs] %d columns read; read as small plants: %s%n", read.size(), own);
        int air = Block.getId(Blocks.AIR.defaultBlockState());
        // (one kind of block all through between two sections that are the same is left out in the file: below the ground that is rock)
        Function<BlockPos, BlockState> world = p -> {
            Map<Integer, int[]> c = read.get(ChunkPos.pack(p.getX() >> 4, p.getZ() >> 4));
            int[] s = c.get(p.getY() >> 4);
            return s == null ? p.getY() < -40 ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.AIR.defaultBlockState() : Block.stateById(s[(p.getY() & 15) << 8 | (p.getZ() & 15) << 4 | p.getX() & 15]);
        };
        Found f = judge(cx, cz, r, world, b -> true);
        System.out.println("[cliffs] saved world: " + f);
        if (Boolean.getBoolean("td.filled")) filled(cx, cz, r, world);
        // planted: a block of the ground taken away where the rule leaves it, and one put where the rule takes it away
        BlockPos[] at2 = plants(cx, cz, r);
        int[] was = new int[2];
        for (int k = 0; k < 2; k++) was[k] = swap(read, at2[k], k == 0 ? air : Block.getId(Blocks.STONE.defaultBlockState()));
        Found g = judge(cx, cz, r, world, b -> true);
        for (int k = 0; k < 2; k++) swap(read, at2[k], was[k]);
        boolean told = g.missing == f.missing + 1 && g.standing == f.standing + 1;
        System.out.println("[cliffs] planted, taken away at " + at2[0].toShortString() + ", put at " + at2[1].toShortString() + ": " + (told ? "both told, " : "NOT TOLD, ") + g.missing + " missing, " + g.standing + " standing");
        Proof.compared(f.rows, 1, "blocks that cliffs and landforms may move");
        System.out.println("[cliffs] RESULT " + (f.good() && told && f.gone > 0 && f.gone == f.explained ? "pass" : "FAIL"));
    }

    /**
     * The rows that cliffs and landforms may move, asked the way a chunk is filled in the game (section by section from below, in a thread
     * that knows nothing yet) and column by column, both against the saved world: which of the two made it.
     */
    private static void filled(int cx, int cz, int r, Function<BlockPos, BlockState> world) throws InterruptedException {
        int[] bad = new int[2], other = new int[3];
        for (int c = 0; c < (2 * r + 1) * (2 * r + 1); c++) {
            int x0 = (cx - r + c % (2 * r + 1)) * 16, z0 = (cz - r + c / (2 * r + 1)) * 16;
            Map<BlockPos, Double> game = new HashMap<>(), column = new HashMap<>();
            for (int way = 0; way < 2; way++) {
                boolean sections = way == 0;
                Map<BlockPos, Double> to = sections ? game : column;
                Thread t = new Thread(() -> ask(x0, z0, sections, to));
                t.start();
                t.join();
            }
            for (var e : game.entrySet()) {
                BlockPos p = e.getKey();
                double g = e.getValue(), k = column.get(p);
                boolean stands = world.apply(p).isSolidRender();
                other[0]++;
                if (g != k) other[1]++;
                if (g > 0 != k > 0) other[2]++;
                if (g > 0 != stands && (g <= 0 || world.apply(p).isAir())) bad[0]++;
                if (k > 0 != stands && (k <= 0 || world.apply(p).isAir())) bad[1]++;
                if (g > 0 != k > 0) System.out.printf("[cliffs] %s: in the game's order %.7g, column by column %.7g, the saved world has %s%n", p.toShortString(), g, k, world.apply(p));
            }
        }
        System.out.printf("[cliffs] %d blocks asked in both orders: %d with another number, %d of them rock in one and air in the other; against the saved world %d wrong in the game's order, %d wrong column by column%n", other[0], other[1], other[2], bad[0], bad[1]);
    }

    private static void ask(int x0, int z0, boolean sections, Map<BlockPos, Double> to) {
        var land = new TerrainDiffusionDensityFunction();
        int[][] rows = new int[256][3];
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int k = 0; k < 256; k++) {
            TerrainDiffusionDensityFunction.column(x0 + (k & 15), z0 + (k >> 4), rows[k]);
            if (rows[k][1] > rows[k][2]) continue;
            lo = Math.min(lo, rows[k][1]);
            hi = Math.max(hi, rows[k][2]);
        }
        if (lo > hi) return;
        int step = sections ? 16 : hi - lo + 1;
        for (int y0 = sections ? lo & ~15 : lo; y0 <= hi; y0 += step) for (int k = 0; k < 256; k++) for (int y = Math.max(y0, rows[k][1]); y < y0 + step && y <= rows[k][2]; y++)
            to.put(new BlockPos(x0 + (k & 15), y, z0 + (k >> 4)), land.compute(new DensityFunction.SinglePointContext(x0 + (k & 15), y, z0 + (k >> 4))));
    }

    /** Two blocks in columns that a cliff changes: one of the ground with nothing taken away round it, and one that was taken away, with air over it. */
    static BlockPos[] plants(int cx, int cz, int r) {
        var land = new TerrainDiffusionDensityFunction();
        int[] rows = new int[3];
        BlockPos[] out = new BlockPos[2];
        for (int x = (cx - r) * 16; x < (cx + r + 1) * 16; x++) for (int z = (cz - r) * 16; z < (cz + r + 1) * 16; z++) {
            TerrainDiffusionDensityFunction.column(x, z, rows);
            if (rows[1] > rows[2] || rows[0] < 3) continue;
            for (int y = Math.max(rows[1], 2); y < rows[0]; y++) {
                boolean solid = land.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0;
                if (solid && y < rows[0] - 1 && out[0] == null) out[0] = new BlockPos(x, y, z);
                if (!solid && out[1] == null) out[1] = new BlockPos(x, y, z);
            }
            if (out[0] != null && out[1] != null) return out;
        }
        throw new IllegalStateException("no cliff here");
    }

    private static int swap(Map<Long, Map<Integer, int[]>> read, BlockPos p, int id) {
        int[] s = read.get(ChunkPos.pack(p.getX() >> 4, p.getZ() >> 4)).computeIfAbsent(p.getY() >> 4, k -> {
            int[] n = new int[4096];
            java.util.Arrays.fill(n, Block.getId(Blocks.AIR.defaultBlockState()));
            return n;
        });
        int i = (p.getY() & 15) << 8 | (p.getZ() & 15) << 4 | p.getX() & 15, was = s[i];
        s[i] = id;
        return was;
    }

    private CliffGround() {
    }
}
