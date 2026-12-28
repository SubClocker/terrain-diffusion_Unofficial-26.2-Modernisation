package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;

/**
 * Self-checking test (run its main; the argument is an empty folder that stands for the game's) of snow round something built after it fell, on the blocks of one chunk: a hut in thin
 * and in deep snow, a shovelled path, the same path in a world opened again, the thaw.
 */
public class SnowBuiltCheck {
    /** The row that is shovelled free. */
    private static final int PATH = 12;
    private static int fails;

    private static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    /** Ground of gentle bumps: the highest block of a column. */
    private static int hill(int x, int z) {
        return (int) Math.floor(70 + 1.6 * Math.sin(x / 4.0) + 1.3 * Math.sin(z / 3.0 + x / 9.0));
    }

    private static BlockState land(int x, int y, int z) {
        int h = hill(x, z);
        return y > h ? Blocks.AIR.defaultBlockState() : y == h ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.STONE.defaultBlockState();
    }

    /** One chunk with its snow, in the middle of land that goes on as it is. */
    private static final class Place {
        final ProtoChunk chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(0, 128), blocks(), null);
        final LevelAccessor level;
        SnowChunk snow = new SnowChunk();
        SnowField lies;

        Place() {
            chunk.setPersistedStatus(ChunkStatus.FEATURES);
            for (int c = 0; c < 256; c++) for (int y = 40; y <= hill(c & 15, c >> 4); y++) put(c & 15, y, c >> 4, land(c & 15, y, c >> 4));
            snow.lie = SnowLie.of((x, z) -> hill(x, z), 0, 0, false);
            InvocationHandler h = (p, m, a) -> switch (m.getName()) {
                case "getBlockState" -> at((BlockPos) a[0]);
                case "setBlock" -> {
                    chunk.setBlockState((BlockPos) a[0], (BlockState) a[1], 0);
                    yield true;
                }
                case "getMinY" -> 0;
                case "getHeight" -> 128;
                default -> {
                    if (m.isDefault()) yield InvocationHandler.invokeDefault(p, m, a);
                    throw new UnsupportedOperationException(m.toString());
                }
            };
            level = (LevelAccessor) Proxy.newProxyInstance(Place.class.getClassLoader(), new Class<?>[]{LevelAccessor.class}, h);
        }

        BlockState at(BlockPos p) {
            return p.getX() >> 4 == 0 && p.getZ() >> 4 == 0 ? chunk.getBlockState(p) : land(p.getX(), p.getY(), p.getZ());
        }

        void put(int x, int y, int z, BlockState s) {
            chunk.setBlockState(new BlockPos(x, y, z), s, 0);
        }

        SnowShape shape() {
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            return SnowShape.of((x, z) -> x >> 4 == 0 && z >> 4 == 0 ? SnowRules.ground(chunk, x, z, p) : hill(x, z) << 2 | SnowShape.LAND, 0, 0, 0);
        }

        /** The weather brings the snow to this depth (m). */
        void to(double depth) {
            to(depth, -1, 0);
        }

        /** The same, with what fell since the end of last summer (mm of water, -1: not told) in a winter of this number. */
        void to(double depth, double fallen, int winter) {
            SnowField f = even(depth, fallen, winter);
            SnowBlocks.Column c = new SnowBlocks.Column(level, chunk, snow, shape(), lies, f, true, false);
            for (int k = 0; k < 256; k++) c.lay(k & 15, k >> 4, Math.round(255 * snow.lie.rank(k & 15, k >> 4, k & 15, k >> 4)) / 255f);
            lies = f;
        }

        /** To this depth and count in steps of a millimetre. */
        void on(double from, double depth, double fell, double fallen) {
            int n = (int) Math.ceil(Math.max(Math.abs(depth - from) / 0.03, fallen - fell));
            for (int k = 1; k <= n; k++) to(from + (depth - from) * k / n, fell + (fallen - fell) * k / n, 1);
        }

        /** The hut's roof and the shovelled row: {layers on the roof, its bare columns, layers in the row, those of the land there}. */
        int[] fresh(Place land) {
            int[] n = new int[4];
            for (int k = 0; k < 256; k++) {
                int x = k & 15, z = k >> 4;
                if (SnowBuiltCheck.hut(x, z)) {
                    n[0] += layers(x, z);
                    if (layers(x, z) == 0) n[1]++;
                }
                if (z == PATH) {
                    n[2] += layers(x, z);
                    n[3] += land.layers(x, z);
                }
            }
            return n;
        }

        /** To this depth in steps of a quarter of a layer, as the world follows the weather. */
        void on(double from, double depth) {
            int n = (int) Math.ceil(Math.abs(depth - from) / 0.03);
            for (int k = 1; k <= n; k++) to(from + (depth - from) * k / n);
        }

        int layers(int x, int z) {
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            int y = SnowRules.foot(chunk, x, z, p), n = SnowRules.layers(chunk.getBlockState(p.set(x, y, z)));
            return n < 8 ? n : n + SnowRules.layers(chunk.getBlockState(p.set(x, y + 1, z)));
        }

        /** How high somebody stands on a column. */
        double stand(int x, int z) {
            return hill(x, z) + 1 + Math.max(0, layers(x, z) - 1) / 8.0;
        }

        /** Planks from x and z 5 to 10, three blocks above its highest ground, set into the snow as people do. */
        void hut() {
            int top = 0;
            for (int x = 5; x <= 10; x++) for (int z = 5; z <= 10; z++) top = Math.max(top, hill(x, z) + 3);
            for (int x = 5; x <= 10; x++) for (int z = 5; z <= 10; z++) for (int y = hill(x, z) + 1; y <= top; y++) put(x, y, z, Blocks.SPRUCE_PLANKS.defaultBlockState());
        }

        void shovel(int z) {
            for (int x = 0; x < 16; x++) for (int y = hill(x, z) + 1; y < hill(x, z) + 3; y++) put(x, y, z, Blocks.AIR.defaultBlockState());
        }

        /** Saved and read again. */
        void again() {
            snow = SnowChunk.CODEC.parse(NbtOps.INSTANCE, SnowChunk.CODEC.encodeStart(NbtOps.INSTANCE, snow).getOrThrow()).getOrThrow();
        }
    }

    private static boolean hut(int x, int z) {
        return x >= 5 && x <= 10 && z >= 5 && z <= 10;
    }

    /** Snow of one depth (m) at every height, on open ground without bare spots. */
    private static SnowField even(double depth, double fallen, int winter) {
        int[] a = SnowField.flat(0, 12).pack();
        int stride = 2 * SnowBand.KINDS + 2, fell = fallen < 0 ? 0 : 8000 * (1 + winter % 3) + (int) Math.round(fallen);
        for (int q = 0; q < 12 * stride; q++) {
            int v = q % stride < SnowBand.KINDS ? (int) Math.round(1000 * depth) : q % stride < 2 * SnowBand.KINDS ? 1000 : q % stride == stride - 1 ? fell : 0;
            a[1 + q / 2] = q % 2 == 0 ? a[1 + q / 2] & 0xffff0000 | v : a[1 + q / 2] & 0xffff | v << 16;
        }
        return SnowField.unpack(a);
    }

    /** Columns whose snow is not that of the same place with the hut from the start; {less, more, largest difference}. */
    private static int[] unlike(Place a, Place b) {
        int[] n = new int[3];
        for (int k = 0; k < 256; k++) {
            int d = a.layers(k & 15, k >> 4) - b.layers(k & 15, k >> 4);
            if (d < 0) n[0]++;
            if (d > 0) n[1]++;
            n[2] = Math.max(n[2], Math.abs(d));
        }
        return n;
    }

    private static void built(String when, double first, double last) {
        Place a = new Place(), b = new Place();
        a.on(0, first);
        a.hut();
        b.hut();
        int[] was = unlike(a, step(b, first));
        a.on(first, last);
        b = new Place();
        b.hut();
        b.to(last);
        int[] n = unlike(a, b);
        ok(n[0] + n[1] == 0, "a hut built in " + when + " (" + first + " m), then " + last + " m: " + n[0] + " columns too low, " + n[1] + " too high, at most by "
                + n[2] + " (when it was built " + was[0] + " and " + was[1] + ", by " + was[2] + ")");
        ok(a.layers(4, 7) == 1 && a.layers(7, 11) == 1, "one layer lies against its walls: " + a.layers(4, 7) + ", " + a.layers(7, 11));
        a.on(last, 0);
        int left = 0;
        for (int k = 0; k < 256; k++) left += a.layers(k & 15, k >> 4);
        ok(left == 0, "and none after the thaw: " + left);
    }

    private static Place step(Place p, double depth) {
        p.to(depth);
        return p;
    }

    /** A hut built at any depth of snow, which then falls in small steps or all at once (the clock put forward): columns left wrong. */
    private static void anyDepth() {
        int[] slow = new int[3], fast = new int[3];
        for (double first = 0.02; first < 0.62; first += 0.04) {
            for (double last : new double[]{first + 0.25, first + 0.4}) {
                Place a = new Place(), q = new Place(), b = new Place();
                b.hut();
                b.to(last);
                a.on(0, first);
                q.on(0, first);
                a.hut();
                q.hut();
                a.on(first, last);
                q.to(last - 0.12);
                q.on(last - 0.12, last);
                int[] n = unlike(a, b), m = unlike(q, b);
                for (int k = 0; k < 3; k++) {
                    slow[k] = k == 2 ? Math.max(slow[k], n[k]) : slow[k] + n[k];
                    fast[k] = k == 2 ? Math.max(fast[k], m[k]) : fast[k] + m[k];
                }
            }
        }
        ok(slow[0] + slow[1] == 0, "a hut built in snow of 2 to 58 cm, a quarter of a metre or more falls after: " + slow[0] + " columns too low, " + slow[1] + " too high in 30 places, at most by " + slow[2]);
        ok(fast[0] + fast[1] == 0, "the same when all but the last 12 cm fall at once: " + fast[0] + " too low, " + fast[1] + " too high, at most by " + fast[2]);
    }

    /** New ground laid where a little snow was, as deep under snow later as the land. */
    private static void newGround() {
        int low = 0, n = 0;
        for (double first = 0.04; first < 0.17; first += 0.04) {
            Place a = new Place(), b = new Place();
            a.on(0, first);
            for (int x = 3; x < 13; x++) for (int z = 3; z < 13; z++) {
                for (int y = hill(x, z) + 1; y < hill(x, z) + 3; y++) a.put(x, y, z, Blocks.AIR.defaultBlockState());
                a.put(x, hill(x, z), z, Blocks.STONE.defaultBlockState());
            }
            a.on(first, 0.8);
            b.to(0.8);
            int[] d = unlike(a, b);
            low += d[0] + d[1];
            n += 100;
        }
        ok(low == 0, "new ground laid where one layer of snow was: " + low + " of " + n + " columns are not as the land beside later");
    }

    private static void path(boolean reopened) {
        Place a = new Place(), b = new Place();
        a.on(0, 0.55);
        b.on(0, 0.55);
        a.shovel(PATH);
        if (reopened) a.again();
        a.on(0.55, 0.552);
        int early = 0, off = 0, high = 0, deep = 0;
        int[] then = new int[16];
        for (int x = 0; x < 16; x++) {
            early += a.layers(x, PATH);
            then[x] = b.layers(x, PATH);
        }
        if (reopened) a.again();
        a.on(0.552, 0.81);
        b.on(0.55, 0.81);
        for (int k = 0; k < 256; k++) {
            int x = k & 15, z = k >> 4, d = b.layers(x, z) - a.layers(x, z);
            if (z == PATH) {
                if (then[x] < 6) continue;
                deep++;
                if (a.layers(x, z) > 4 || d < 4) high++;
            } else if (d != 0) off++;
        }
        String w = reopened ? "a shovelled path in a world opened again" : "a shovelled path";
        ok(early <= 2, w + " stays bare without new snow (" + early + " layers in 16 columns)");
        ok(high == 0 && deep >= 5 && off == 0, w + " fills with what falls: after two layers " + high + " of the " + deep + " columns that had six and more hold more than four, "
                + off + " columns beside it changed");
        a.on(0.81, 0);
        int left = 0;
        for (int k = 0; k < 256; k++) left += a.layers(k & 15, k >> 4);
        ok(left == 0, "and none after the thaw: " + left);
    }

    /**
     * On something new lies the lesser of what lies on the land and what fell since it was built: when the land's snow went
     * and came again unseen, when it only thawed, when it was built while snow fell, and in the winter after.
     */
    private static void sinceBuilt() {
        double t = 0.1;   // a layer of snow, 12 mm fallen: a hut, then two months away
        Place a = new Place(), b = new Place();
        a.to(t, 12, 1);
        a.hut();
        a.to(t, 60, 1);
        b.to(t, 60, 1);
        int[] n = a.fresh(b);
        ok(n[1] == 0, "snow that went and came again, as deep as before, lies on a roof built between: " + n[1] + " of 36 columns bare");
        ok(even(t, 12, 1).differs(even(t, 60, 1)) >= 0.25f && even(t, 12, 1).differs(even(t, 13, 1)) < 0.25f && even(0, 12, 1).differs(even(0, 60, 1)) == 0f,
                "and a chunk is looked at for it, not for a millimetre and not where none lies");

        a = new Place();
        b = new Place();
        a.to(0.6, 80, 1);
        b.to(0.6, 80, 1);
        a.hut();
        a.shovel(PATH);
        a.on(0.6, 0.35, 80, 80);
        b.on(0.6, 0.35, 80, 80);
        n = a.fresh(b);
        ok(n[0] == 0 && n[2] == 0 && n[3] > 20, "where it only thaws a new roof and a shovelled path stay bare: " + n[0] + " and " + n[2] + " layers (land " + n[3] + ")");

        for (int fell : new int[]{4, 16, 32}) {   // built while it snows: this much falls after
            a = new Place();
            b = new Place();
            a.on(0, 0.5, 0, 50);
            b.on(0, 0.5, 0, 50);
            a.hut();
            a.shovel(PATH);
            a.on(0.5, 0.5 + 0.008 * fell, 50, 50 + fell);
            b.on(0.5, 0.5 + 0.008 * fell, 50, 50 + fell);
            n = a.fresh(b);
            double want = fell * 0.008 / 0.125;
            ok(n[0] == (fell < 8 ? 0 : 36) && Math.abs(n[2] / 16.0 - want) <= 0.7 && n[2] < n[3] - 30,
                    "built while it snows, " + fell + " mm more fall: " + n[0] + " of 36 columns of the roof white, " + n[2] / 16.0 + " layers in the shovelled path for "
                            + want + " fallen (land " + n[3] / 16.0 + ")");
        }

        for (double[] next : new double[][]{{0.3, 45}, {0.6, 80}, {0.8, 200}}) {   // left in one winter, seen again in the next
            a = new Place();
            b = new Place();
            a.to(0.6, 80, 1);
            a.hut();
            a.shovel(PATH);
            b.hut();
            a.to(next[0], next[1], 2);
            b.to(next[0], next[1], 2);
            for (int k = 0; k < 8; k++) {
                a.to(next[0], next[1] + 0.01 * k, 2);
                b.to(next[0], next[1] + 0.01 * k, 2);
            }
            int[] d = unlike(a, b);
            n = a.fresh(b);
            int least = 0;   // what the wind drifted up higher than all that fell is not laid at once
            for (int x = 0; x < 16; x++) least += Math.min(b.layers(x, PATH), (int) Math.round(next[1] * 0.008 / 0.125));
            ok(n[1] == 0 && n[2] >= least && n[2] <= n[3], "a year later with " + next[0] + " m, " + next[1] + " mm fallen that winter: " + n[1] + " columns of the roof bare, " + n[2] + " layers in last winter's path of the land's " + n[3]
                    + " (" + (d[0] + d[1]) + " columns unlike in all)");
        }

        a = new Place();   // the count without a gap: what is built in autumn has the winter's snow like the land's roofs
        b = new Place();
        a.hut();
        b.hut();
        a.on(0, 0.6, 0, 90);
        b.to(0.6, 90, 1);
        n = unlike(a, b);
        ok(n[0] + n[1] == 0, "a hut from before the winter is as white as one that always stood: " + (n[0] + n[1]) + " columns differ");
    }

    /** Berry bushes and mushrooms that grew on the land: the snow beside them is as deep as without them, and can be walked. */
    private static void bushes() {
        Block[] grown = {Blocks.SWEET_BERRY_BUSH, Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM, Blocks.SUGAR_CANE};
        Place a = new Place(), b = new Place();
        java.util.BitSet at = new java.util.BitSet();
        for (int k = 0; k < 256; k++) {
            int x = k & 15, z = k >> 4;
            if ((x * 7 + z * 11) % 19 != 0) continue;
            a.put(x, hill(x, z) + 1, z, grown[at.cardinality() % grown.length].defaultBlockState());
            at.set(k);
        }
        a.on(0, 0.75);
        b.on(0, 0.75);
        int less = 0, low = 0, all = 0, shut = 0, was = 0;
        for (int k = 0; k < 256; k++) {
            int x = k & 15, z = k >> 4;
            boolean up = false;   // a step up from a plant, where no snow lies, is kept low enough to be walked
            for (int q = 0; q < 4; q++) {
                int i = x + (q == 0 ? 1 : q == 1 ? -1 : 0), j = z + (q == 2 ? 1 : q == 3 ? -1 : 0);
                up |= i >= 0 && i < 16 && j >= 0 && j < 16 && at.get(i | j << 4) && hill(i, j) < hill(x, z);
            }
            if (at.get(k)) continue;
            int gone = b.layers(x, z) - a.layers(x, z);
            if (up) low = Math.max(low, gone); else less = Math.max(less, gone);
            all += gone;
            for (int q = 0; q < 2; q++) {
                int i = x + 1 - q, j = z + q;
                if (i > 15 || j > 15 || Math.abs(hill(x, z) - hill(i, j)) > 1) continue;
                shut += Math.abs(a.stand(x, z) - a.stand(i, j)) > 1.25 ? 1 : 0;
                was += Math.abs(b.stand(x, z) - b.stand(i, j)) > 1.25 ? 1 : 0;
            }
        }
        // (nothing slips onto a plant's column or off it, so that a layer more or less is right)
        ok(less <= 1 && all < 0.25 * (256 - at.cardinality()), at.cardinality() + " bushes, mushrooms and canes in deep snow take " + less + " layers at most from a column beside them ("
                + low + " a step up from one), " + all + " in all");
        ok(shut == 0, "and " + shut + " steps between them that can no longer be walked (" + was + " without them)");
    }

    /** Land with a hollow close under it here and there (a cellar, the roof of a cave), where one layer lies: the snow beside it can be walked. */
    private static void hollows() {
        Place a = new Place();
        java.util.BitSet at = new java.util.BitSet();
        for (int k = 0; k < 256; k++) {
            int x = k & 15, z = k >> 4;
            if (z % 5 != 2 && (x * 7 + z * 11) % 19 != 0) continue;
            a.put(x, hill(x, z) - 1, z, Blocks.AIR.defaultBlockState());
            at.set(k);
        }
        a.on(0, 0.75);
        int most = 0, shut = 0;
        for (int k = 0; k < 256; k++) {
            int x = k & 15, z = k >> 4;
            if (at.get(k)) most = Math.max(most, a.layers(x, z));
            for (int q = 0; q < 2; q++) {
                int i = x + 1 - q, j = z + q;
                if (i > 15 || j > 15 || Math.abs(hill(x, z) - hill(i, j)) > 1) continue;
                shut += Math.abs(a.stand(x, z) - a.stand(i, j)) > 1.25 ? 1 : 0;
            }
        }
        ok(most == 1 && shut == 0, "over " + at.cardinality() + " hollows lies " + most + " layer, and " + shut + " steps beside them can no longer be walked");
    }

    /** Leaves that grew into the snow on the ground: the ground under them loses its white side with the next snow, or when it thaws. */
    private static void boughs() {
        int[] white = new int[2], powder = new int[2];
        for (int k = 0; k < 2; k++) {
            Place a = new Place();
            a.on(0, 0.5);
            for (int x = 3; x < 13; x++) {   // (powder snow that somebody poured out: it lies on the ground like snow and does not thaw)
                a.put(x, hill(x, 2) + 1, 2, Blocks.POWDER_SNOW.defaultBlockState());
                a.put(x, hill(x, 2) + 2, 2, Blocks.AIR.defaultBlockState());
            }
            for (int x = 3; x < 13; x++) {
                a.put(x, hill(x, 6) + 1, 6, Blocks.SPRUCE_LEAVES.defaultBlockState());
                for (int y = 1; y < 3; y++) a.put(x, hill(x, 11) + y, 11, Blocks.AIR.defaultBlockState());   // (a leaf that has gone again)
            }
            if (k == 1) a.on(0.5, 0.75);
            else a.on(0.5, 0);
            for (int c = 0; c < 256; c++) {
                int x = c & 15, z = c >> 4, y = hill(x, z);
                BlockState on = a.at(new BlockPos(x, y + 1, z));
                boolean side = a.at(new BlockPos(x, y, z)).getValue(net.minecraft.world.level.block.SnowyBlock.SNOWY);
                if (on.is(Blocks.POWDER_SNOW)) powder[k] += side ? 1 : 0;
                else if (side != on.is(Blocks.SNOW)) white[k]++;
            }
        }
        ok(white[0] + white[1] == 0, "leaves grew into deep snow over 10 columns, and into 10 more and went again: " + white[0] + " of them have a white side after the thaw, " + white[1] + " after two more layers of snow");
        ok(powder[0] == 10 && powder[1] == 10, "under 10 blocks of powder snow the ground keeps its white side: " + powder[0] + " after the thaw, " + powder[1] + " after more snow");
    }

    /** Plants under snow that was taken away where none settles any more (a lamp): they stand there again when a winter thaws, step by step or at once. */
    private static void waiting() {
        int[] gone = new int[2], white = new int[2];
        int hidden = 0;
        for (int k = 0; k < 2; k++) {
            Place a = new Place();
            BlockState moss = Blocks.MOSS_CARPET.defaultBlockState();
            for (int x = 0; x < 16; x++) a.put(x, hill(x, 7) + 1, 7, moss);
            a.on(0, 0.5);
            hidden += a.snow.under.size();
            for (int x = 0; x < 16; x++) {
                for (int y = 1; y < 3; y++) a.put(x, hill(x, 7) + y, 7, Blocks.AIR.defaultBlockState());
                a.snow.leave(x, 7, hill(x, 7) + 1, 0);
            }
            if (k == 0) a.on(0.5, 0);
            else a.to(0);
            for (int x = 0; x < 16; x++) {
                if (a.at(new BlockPos(x, hill(x, 7) + 1, 7)) != moss) gone[k]++;
                if (a.at(new BlockPos(x, hill(x, 7), 7)).getValue(net.minecraft.world.level.block.SnowyBlock.SNOWY)) white[k]++;
            }
        }
        ok(hidden == 32 && gone[0] + gone[1] + white[0] + white[1] == 0, "of 16 plants under snow taken away " + gone[0] + " are missing after a slow thaw, " + gone[1] + " after one at once; "
                + white[0] + " and " + white[1] + " blocks have a white side");
    }

    /** A tree that grew over the snow on its leaves, and one that put leaves under the upper of two blocks of snow: nothing of it is left after the thaw. */
    private static void inside() {
        Place a = new Place();
        BlockState leaves = Blocks.SPRUCE_LEAVES.defaultBlockState();
        a.on(0, 1.2);
        for (int x = 0; x < 16; x++) {
            int y = hill(x, 4);
            a.put(x, y + 3, 4, leaves);
            a.put(x, y + 4, 4, SnowRules.snow(1));
            if (x % 2 == 0) a.put(x, y + 6, 4, leaves);
            a.put(x, hill(x, 9) + 1, 9, leaves);
            a.put(x, hill(x, 9) + 2, 9, SnowRules.snow(1 + x % 8));
        }
        // (not the snow's: powder snow and whole blocks of snow that somebody put into a tree)
        BlockPos powder = new BlockPos(5, hill(5, 13) + 4, 13), whole = new BlockPos(9, hill(9, 13) + 4, 13);
        for (BlockPos b : List.of(powder, whole)) {
            for (int k = 1; k < 3; k++) a.put(b.getX(), b.getY() - 4 + k, b.getZ(), Blocks.AIR.defaultBlockState());   // (a block of snow is a roof: what lies under it stays)
            a.put(b.getX(), b.getY() - 1, b.getZ(), leaves);
            a.put(b.getX(), b.getY(), b.getZ(), (b == powder ? Blocks.POWDER_SNOW : Blocks.SNOW_BLOCK).defaultBlockState());
            a.put(b.getX(), b.getY() + 3, b.getZ(), leaves);
        }
        a.on(1.2, 0);
        int left = 0;
        for (int c = 0; c < 256; c++) for (int y = 40; y < 90; y++) {
            if (a.at(new BlockPos(c & 15, y, c >> 4)).is(Blocks.SNOW)) left++;
        }
        ok(left == 0, "snow under and over leaves that have grown since is gone after the thaw: " + left + " blocks left of 32");
        ok(a.at(powder).is(Blocks.POWDER_SNOW) && a.at(whole).is(Blocks.SNOW_BLOCK), "powder snow and a block of snow in a tree stay");
    }

    private static void saved() {
        Place a = new Place();
        a.on(0, 0.5);
        a.shovel(PATH);
        byte[] was = a.snow.left.clone();
        a.again();
        ok(java.util.Arrays.equals(was, a.snow.left), "what each column was left with is saved with the chunk");
        a.on(0.5, 0);
        ok(!SnowChunk.CODEC.encodeStart(NbtOps.INSTANCE, a.snow).getOrThrow().toString().contains("left:"), "and nothing of it once no snow lies");
    }

    /** What a pass over a chunk costs, snow falling and thawing by a quarter of a layer a pass (with "cost" as second argument). */
    private static void cost() {
        for (int k = 0; k < 6; k++) {
            Place a = new Place();
            a.hut();
            a.on(0, 0.2);
            long t = threads.getCurrentThreadCpuTime();
            for (int q = 0; q < 10; q++) {
                a.on(0.2, 0.9);
                a.on(0.9, 0.2);
            }
            System.out.printf("PASS a pass over a chunk takes %.0f us, its shape included%n", (threads.getCurrentThreadCpuTime() - t) / 1e3 / 480);
        }
    }

    private static final java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();

    private static PalettedContainerFactory blocks() {
        Strategy<BlockState> s = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
        net.minecraft.core.IdMapper<Holder<net.minecraft.world.level.biome.Biome>> one = new net.minecraft.core.IdMapper<>();
        Holder<net.minecraft.world.level.biome.Biome> none = new Holder.Direct<>(null, null);
        one.add(none);
        return new PalettedContainerFactory(s, Blocks.AIR.defaultBlockState(), null, Strategy.createForBiomes(one), none, null);
    }

    /** The mod's tag of what belongs to the land, with the blocks its file names and the ground of this test, and that of leaves; every other tag is empty. */
    private static void tags() throws Exception {
        String file;
        try (java.io.InputStream in = SnowRules.class.getResourceAsStream("/data/" + TerrainDiffusionMc.MOD_ID + "/tags/block/snow_ground.json")) {
            file = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        TagKey<Block> ground = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "snow_ground"));
        TagKey<Block> covers = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "snow_covers"));   // (moss alone)
        Method bind = Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
        bind.setAccessible(true);
        for (Block b : BuiltInRegistries.BLOCK) {
            boolean own = b == Blocks.GRASS_BLOCK || b == Blocks.STONE || file.contains("\"" + BuiltInRegistries.BLOCK.getKey(b) + "\"");
            boolean leaves = b instanceof net.minecraft.world.level.block.LeavesBlock;
            bind.invoke(b.builtInRegistryHolder(), leaves ? List.of(net.minecraft.tags.BlockTags.LEAVES) : b == Blocks.POWDER_SNOW || b == Blocks.SNOW_BLOCK || b == Blocks.SNOW ? List.of(net.minecraft.tags.BlockTags.SNOW) : b == Blocks.MOSS_CARPET ? List.of(covers) : own ? List.of(ground) : List.of());
        }
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]).toAbsolutePath();
        Class<?> loader = net.fabricmc.loader.impl.FabricLoaderImpl.class;
        Object it = loader.getField("INSTANCE").get(null);
        Method game = loader.getDeclaredMethod("setGameDir", Path.class);
        game.setAccessible(true);
        game.invoke(it, dir);
        java.lang.reflect.Field config = loader.getDeclaredField("configDir");
        config.setAccessible(true);
        config.set(it, dir.resolve("config"));
        java.io.PrintStream out = System.out;
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.setOut(out);
        tags();
        if (args.length > 1) {
            cost();
            return;
        }
        built("thin snow", 0.10, 0.80);
        built("deep snow", 0.60, 0.95);
        anyDepth();
        newGround();
        path(false);
        path(true);
        sinceBuilt();
        bushes();
        hollows();
        boughs();
        inside();
        waiting();
        saved();
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }
}
