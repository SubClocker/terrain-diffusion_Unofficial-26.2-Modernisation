package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LevelLightEngine;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Digging in rock the light engine was never told of. The same steps are done in an ordinary world, where the game reports every
 * section, and in a tall one; after every single step the light around the place must be the same, and now and then all of it:
 * a shaft and a tunnel block by block with torches, up to a column that is not there yet; that column arriving; explosions that
 * open several sections at once, connected or not; a whole section dug out and filled again; closed caves of shared air.
 * Then the same in a deep sea, with lamps, lava and magma set and taken away.
 */
final class RockCheck {
    private static final int N = 6, BOX = 17, DEEP = 170, HIGH = 60;

    static final class Scene implements LightChunkGetter {
        final boolean tall, sea;
        final LevelHeightAccessor height;
        final int x0, base, z0;
        final ProtoChunk[] chunks = new ProtoChunk[N * N];
        final LevelLightEngine light;

        /** x0, base, z0: a corner of a section, the ground's height there. */
        Scene(boolean tall, boolean sea, int x0, int base, int z0) {
            this.tall = tall;
            this.sea = sea;
            this.x0 = x0;
            this.base = base;
            this.z0 = z0;
            WidePos.on = tall;
            height = tall ? LevelHeightAccessor.create(WidePos.MIN_Y, WidePos.HEIGHT) : LevelHeightAccessor.create(-784, 2816);
            light = new LevelLightEngine(this, true, true);
        }

        /** Makes a column and lights it as the game does. */
        void arrive(int i) {
            WidePos.on = tall;
            ProtoChunk c = new ProtoChunk(new ChunkPos((x0 >> 4) + i % N, (z0 >> 4) + i / N), UpgradeData.EMPTY, height, LightCheck.FACTORY, null);
            LevelChunkSection[] s = c.getSections();
            int top = c.getSectionIndex(base);
            for (int k = 0; k < (sea ? top : top - 1); k++) {
                if (cave(i, top - k)) continue;
                // the sea is flat, water in whole sections, with a floor of rock in steps from 5 to 12 sections down
                BlockState rock = (sea && top - k < 5 + i % 8 ? Blocks.WATER : Blocks.DEEPSLATE).defaultBlockState();
                if (s[k] instanceof SharedSection h) s[k] = h.of(rock);
                else for (int q = 0; q < 4096; q++) s[k].setBlockState(q & 15, q >> 8, q >> 4 & 15, rock, false);
            }
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int q = 0; q < 256 && !sea; q++) {
                int bx = q & 15, bz = q >> 4, f = LightCheck.Scene.ground(i % N * 16 + bx, i / N * 16 + bz) - 4;
                for (int y = -16; y < f; y++) c.setBlockState(p.set(c.getPos().getMinBlockX() + bx, base + y, c.getPos().getMinBlockZ() + bz), Blocks.STONE.defaultBlockState(), 0);
            }
            c.initializeLightSources();
            chunks[i] = c;
            LightCheck.report(light, c);
            c.setLightEngine(light);
            c.setPersistedStatus(ChunkStatus.LIGHT);
            light.setLightEnabled(c.getPos(), true);
            light.propagateLightSources(c.getPos());
        }

        /** Closed caves, whole sections of air: a pair of columns that stand beside each other, the second of which comes late, and three of three sections' height: the first column of all, one amid the others, one that comes late. */
        private static boolean cave(int i, int below) {
            return below == 7 && (i == 2 * N + 4 || i == 2 * N + 5) || below >= 5 && below <= 7 && (i == 4 * N + 1 || i == 0 || i == 5 * N + 5);
        }

        ProtoChunk at(int x, int z) {
            int a = x >> 4, b = z >> 4;
            return a < 0 || b < 0 || a >= N || b >= N ? null : chunks[b * N + a];
        }

        final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();

        boolean set(int x, int y, int z, Block b) {
            WidePos.on = tall;
            ProtoChunk c = at(x, z);
            if (c == null || y < -DEEP || y >= HIGH) return false;
            c.setBlockState(p.set(x0 + x, base + y, z0 + z), b.defaultBlockState(), 0);
            return true;
        }

        Block block(int x, int y, int z) {
            WidePos.on = tall;
            return at(x, z).getBlockState(p.set(x0 + x, base + y, z0 + z)).getBlock();
        }

        void run() {
            WidePos.on = tall;
            light.runLightUpdates();
        }

        byte[] box(int xa, int xb, int ya, int yb, int za, int zb) {
            WidePos.on = tall;
            byte[] o = new byte[(xb - xa) * (yb - ya) * (zb - za) * 2];
            int k = 0;
            var sky = light.getLayerListener(LightLayer.SKY);
            var lamp = light.getLayerListener(LightLayer.BLOCK);
            for (int x = xa; x < xb; x++) for (int z = za; z < zb; z++) {
                if (at(x, z) == null) {
                    k += 2 * (yb - ya);
                    continue;
                }
                for (int y = ya; y < yb; y++) {
                    p.set(x0 + x, base + y, z0 + z);
                    o[k++] = (byte) sky.getLightValue(p);
                    o[k++] = (byte) lamp.getLightValue(p);
                }
            }
            return o;
        }

        @Override
        public LightChunk getChunkForLighting(int x, int z) {
            return at((x << 4) - x0, (z << 4) - z0);
        }

        @Override
        public BlockGetter getLevel() {
            return chunks[0] == null ? BlockGetterOf.of(height) : chunks[0];
        }
    }

    /** The engine asks its level only for the height before a column is there. */
    private record BlockGetterOf(LevelHeightAccessor h) {
        static BlockGetter of(LevelHeightAccessor h) {
            return new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, h, LightCheck.FACTORY, null);
        }
    }

    private Scene a, b;
    private int steps, wrong, values;
    private String what;

    private void set(int x, int y, int z, Block k) {
        a.set(x, y, z, k);
        b.set(x, y, z, k);
    }

    private void step(int x, int y, int z) {
        a.run();
        b.run();
        steps++;
        same(Math.max(0, x - BOX), Math.min(N * 16, x + BOX), y - BOX, y + BOX, Math.max(0, z - BOX), Math.min(N * 16, z + BOX));
        if (steps % 60 == 0) all();
    }

    private void all() {
        a.run();
        b.run();
        same(0, N * 16, -DEEP - 40, HIGH, 0, N * 16);
        records();
    }

    /** Stronger than the values: the same air sections must have a record in the light engine, and rock never more than in the game. */
    private void records() {
        int bad = 0, less = 0, kept = 0;
        String first = "";
        for (int i = 0; i < N * N; i++) {
            if (a.chunks[i] == null) continue;
            for (int k = -(DEEP >> 4) - 2; k <= HIGH >> 4; k++) for (LightLayer l : LightLayer.values()) {
                boolean[] has = new boolean[2];
                boolean air = false;
                for (Scene s : new Scene[]{a, b}) {
                    WidePos.on = s.tall;
                    ProtoChunk c = s.chunks[i];
                    int y = (s.base >> 4) + k;
                    has[s.tall ? 1 : 0] = s.light.getLayerListener(l).getDataLayerData(SectionPos.of(c.getPos(), y)) != null;
                    air = c.getSection(c.getSectionIndexFromSectionY(y)).hasOnlyAir();
                }
                if (has[1]) kept++;
                if (has[0] && !has[1]) less++;
                if (has[0] != has[1] && (air || has[1])) {
                    if (bad++ == 0) first = l + " at column " + i + ", section " + k + ": " + (has[1] ? "one too many" : "none");
                }
            }
        }
        if (bad > 0 && wrong++ < 8) System.out.println("[rock] RECORDS differ after step " + steps + " (" + what + "): " + bad + ", " + first);
        records = kept + " records kept, " + less + " of buried rock saved";
    }

    private String records;

    /** A column is let go as the game does it. */
    private void leave(int i) {
        for (Scene s : new Scene[]{a, b}) {
            WidePos.on = s.tall;
            ProtoChunk c = s.chunks[i];
            s.light.retainData(c.getPos(), false);
            s.light.setLightEnabled(c.getPos(), false);
            for (int y = s.light.getMinLightSection(); y < s.light.getMaxLightSection(); y++) {
                s.light.queueSectionData(LightLayer.BLOCK, SectionPos.of(c.getPos(), y), null);
                s.light.queueSectionData(LightLayer.SKY, SectionPos.of(c.getPos(), y), null);
            }
            for (int y = c.getMinSectionY(); y <= c.getMaxSectionY(); y++) s.light.updateSectionStatus(SectionPos.of(c.getPos(), y), true);
            s.chunks[i] = null;
        }
        a.run();
        b.run();
        steps++;
        same(0, N * 16, -DEEP - 40, HIGH, 0, N * 16);
    }

    private void same(int xa, int xb, int ya, int yb, int za, int zb) {
        byte[] p = a.box(xa, xb, ya, yb, za, zb), q = b.box(xa, xb, ya, yb, za, zb);
        values += p.length;
        int m = Arrays.mismatch(p, q);
        if (m < 0) return;
        if (wrong++ < 8) {
            int h = yb - ya, i = m / 2, y = i % h + ya, z = i / h % (zb - za) + za, x = i / h / (zb - za) + xa;
            System.out.printf("[rock] DIFFERENT after step %d (%s): %s light at %d %d %d (column %d) is %d, the game's %d%n", steps, what, m % 2 == 0 ? "sky" : "lamp", x, y, z, (z >> 4) * N + (x >> 4), q[m], p[m]);
        }
    }

    private void dig(int x, int y, int z) {
        set(x, y, z, Blocks.AIR);
        step(x, y, z);
    }

    private void story(long seed, boolean sea, int x0, int base, int z0) {
        a = new Scene(false, sea, 0, 592, 0);
        b = new Scene(true, sea, x0, base, z0);
        SplittableRandom r = new SplittableRandom(seed);
        what = "start";
        for (Scene s : new Scene[]{a, b}) {
            for (int i = 0; i < N * N; i++) if (i % N != N - 1) s.arrive(i); // the last row of columns comes later
            s.run();
        }
        all();
        int x = 40 + r.nextInt(16), z = 40 + r.nextInt(16), y = 0;
        what = "shaft";
        for (y = 8; y > -84; y--) {
            dig(x, y, z);
            if (y % 9 == 0) {
                set(x, y, z, Blocks.TORCH);
                step(x, y, z);
                if (y % 2 == 0) dig(x, y, z); // taken away again
            }
        }
        what = "tunnel to the edge of the loaded columns";
        for (int i = 0; x < (N - 1) * 16; i++) {
            if (i % 5 == 4) z = Math.clamp(z + r.nextInt(-1, 2), 1, N * 16 - 2);
            else if (i % 7 == 6) y += r.nextInt(-1, 2);
            else x++;
            dig(x, y, z);
            dig(x, y + 1, z);
            if (i % 8 == 0) {
                set(x, y, z, Blocks.TORCH);
                step(x, y, z);
            }
        }
        what = "explosion at the edge";
        blast(r, x - 2, y, z, 5);
        what = "explosion in closed rock, over a corner of eight sections";
        blast(r, 32, -112, 32, 6);
        set(33, -112, 33, Blocks.LAVA);
        step(33, -112, 33);
        what = "the missing columns arrive, one by one";
        for (int i = N - 1; i < N * N; i += N) {
            a.arrive(i);
            b.arrive(i);
            step(x, y, z);
            all();
        }
        what = "tunnel on into the new column";
        for (int i = 0; i < 14; i++) {
            x++;
            dig(x, y, z);
            dig(x, y + 1, z);
            if (i % 5 == 0) {
                set(x, y, z, Blocks.TORCH);
                step(x, y, z);
            }
        }
        what = "explosions here and there";
        for (int i = 0; i < 6; i++) blast(r, r.nextInt(8, N * 16 - 8), r.nextInt(-150, 0), r.nextInt(8, N * 16 - 8), 3 + r.nextInt(5));
        what = "tunnel into the closed cave of two columns";
        for (int i = 60; i < 76; i++) dig(i, -7 * 16 + 5, 40);
        set(70, -7 * 16, 40, Blocks.GLOWSTONE);
        step(70, -7 * 16, 40);
        dig(70, -7 * 16, 40);
        what = "a whole section dug out from inside, light from beside it";
        set(16, -9 * 16 + 8, 24, Blocks.AIR);
        for (int k = 0; k < 4096; k++) {
            set(16 + (k & 15), -9 * 16 + (k >> 8), 16 + (k >> 4 & 15), Blocks.AIR);
            if (k % 500 == 0 || k > 4090) step(16 + (k & 15), -9 * 16 + (k >> 8), 16 + (k >> 4 & 15));
        }
        for (int q = 0; q < 3; q++) {
            set(15, -9 * 16 + 3 + q, 20, Blocks.AIR);
            set(14, -9 * 16 + 3 + q, 20, Blocks.GLOWSTONE);
            step(15, -9 * 16 + 3 + q, 20);
        }
        dig(32, -9 * 16 + 9, 24);
        for (int i = 33; i < 44; i++) dig(i, -9 * 16 + 9, 24);
        what = "a quarry of whole sections, open to the sky, with a hall beside its floor";
        for (int part = 0; part < 6; part++) {
            int cx = part < 5 ? 5 * 16 : 4 * 16, cy = part < 5 ? 16 - part * 16 : -48;
            for (int k = 0; k < 4096; k++) set(cx + (k & 15), cy + 15 - (k >> 8), 64 + (k >> 4 & 15), Blocks.AIR);
            step(cx + 8, cy + 8, 72);
            all();
        }
        dig(4 * 16 - 1, -44, 72);
        what = "columns leave and come back";
        for (int i : new int[]{2 * N + 4, 4 * N + 4, 1}) {
            leave(i);
            dig(70, -7 * 16 + 4, i == 1 ? 40 : 60);
            a.arrive(i);
            b.arrive(i);
            step(72, -100, 40);
            all();
        }
        what = "lights in the deep, set and taken away";
        for (int i = 0; i < 12; i++) {
            int lx = r.nextInt(2, N * 16 - 2), ly = r.nextInt(-DEEP + 10, -20), lz = r.nextInt(2, N * 16 - 2);
            Block lamp = new Block[]{Blocks.SEA_LANTERN, Blocks.MAGMA_BLOCK, Blocks.LAVA, Blocks.TORCH}[i % 4], old = a.block(lx, ly, lz);
            set(lx, ly, lz, lamp);
            step(lx, ly, lz);
            set(lx + 1, ly, lz, Blocks.AIR);
            set(lx - 1, ly, lz, Blocks.GLASS);
            step(lx, ly, lz);
            if (i % 3 != 0) {
                set(lx, ly, lz, old);
                step(lx, ly, lz);
            }
        }
        all();
        what = "filled again";
        for (int k = 0; k < 4096; k++) {
            set(16 + (k & 15), -9 * 16 + (k >> 8), 16 + (k >> 4 & 15), sea ? Blocks.WATER : Blocks.STONE);
            if (k % 700 == 0 || k == 4095) step(16 + (k & 15), -9 * 16 + (k >> 8), 16 + (k >> 4 & 15));
        }
        all();
        WidePos.on = false;
    }

    private void blast(SplittableRandom r, int x, int y, int z, int size) {
        for (int dx = -size; dx <= size; dx++) for (int dy = -size; dy <= size; dy++) for (int dz = -size; dz <= size; dz++)
            if (dx * dx + dy * dy + dz * dz <= size * size - r.nextInt(size)) set(x + dx, y + dy, z + dz, Blocks.AIR);
        step(x, y, z);
        set(x, y, z, Blocks.TORCH);
        step(x, y, z);
    }

    static void main(String[] none) {
        int[][] at = {{0, 0, 0}, {0, 8_000, 0}, {0, -10_000, 0}, {(WidePos.NX / 2 >> 4 << 4) - N * 16, 11_904, (WidePos.NZ / 2 >> 4 << 4) - N * 16}, {-(WidePos.NX / 2 >> 4 << 4), -10_880, -(WidePos.NZ / 2 >> 4 << 4)}};
        int bad = 0, n = Integer.getInteger("n", 1), first = Integer.getInteger("seed", 0);
        long values = 0;
        at = Arrays.copyOf(at, Integer.getInteger("places", at.length));
        for (int seed = first; seed < first + n; seed++) for (int[] q : at) for (boolean sea : new boolean[]{false, true}) {
            RockCheck c = new RockCheck();
            c.story(seed, sea, q[0], q[1], q[2]);
            bad += c.wrong;
            values += c.values;
            System.out.printf("[rock] seed %d %s at %s: %d steps, %,d light values, %d comparisons different; at the end %s%n", seed, sea ? "sea" : "rock", Arrays.toString(q), c.steps, c.values, c.wrong, c.records);
        }
        Proof.compared(values, 1, "light values");
        System.out.println("[rock] RESULT " + (bad == 0 ? "pass" : bad + " different"));
    }
}
