package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LevelLightEngine;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * The game's own light engine without a game: random buildings on hilly ground, lit and changed, must be lit the same with the
 * game's packing at y = 0 and with the wide one at every height and at the corners of the planet. Then the time of both.
 * Run with -Dtd.check=light it uses the game's classes as all hooks leave them, so tall columns share their sections.
 */
public final class LightCheck {
    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final int N = 5;
    private static final Block[] KINDS = {Blocks.STONE, Blocks.STONE, Blocks.GLASS, Blocks.GLOWSTONE, Blocks.OAK_LEAVES, Blocks.ICE, Blocks.SMOOTH_STONE_SLAB, Blocks.SHROOMLIGHT, Blocks.OAK_STAIRS, Blocks.WATER};
    /** Three biomes without content; what they are does not matter here. */
    static final List<Holder<Biome>> BIOMES = java.util.stream.Stream.of("a", "b", "c").<Holder<Biome>>map(n -> Holder.Reference.createStandAlone(new net.minecraft.core.HolderOwner<>() {
    }, net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace(n)))).toList();
    public static final PalettedContainerFactory FACTORY = factory();

    private static PalettedContainerFactory factory() {
        IdMap<Holder<Biome>> one = new IdMap<>() {
            @Override
            public int getId(Holder<Biome> h) {
                for (int i = 0; i < 3; i++) if (BIOMES.get(i) == h) return i;
                return -1;
            }

            @Override
            public Holder<Biome> byId(int i) {
                return BIOMES.get(i);
            }

            @Override
            public int size() {
                return 3;
            }

            @Override
            public java.util.Iterator<Holder<Biome>> iterator() {
                return BIOMES.iterator();
            }
        };
        return new PalettedContainerFactory(Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY), Blocks.AIR.defaultBlockState(), null, Strategy.createForBiomes(one), BIOMES.getFirst(), null);
    }

    /** Tells the light which sections of a new column count, as the game does or, in a tall world with our hooks, as they do. */
    static void report(LevelLightEngine light, ProtoChunk c) {
        if (c.getSectionsCount() > SharedSection.GAME_MOST && light instanceof BuriedRock.Known) {
            for (SectionPos p : BuriedRock.column(light, c)) light.updateSectionStatus(p, false);
            return;
        }
        LevelChunkSection[] s = c.getSections();
        for (int i = 0; i < s.length; i++) if (!s[i].hasOnlyAir()) light.updateSectionStatus(SectionPos.of(c.getPos(), c.getSectionYFromSectionIndex(i)), false);
    }

    /** 5 x 5 chunks around a place, with ground, and their light engine. */
    static final class Scene implements LightChunkGetter {
        final LevelHeightAccessor height;
        final int cx, cz, base;
        final ProtoChunk[] chunks = new ProtoChunk[N * N];
        final LevelLightEngine light;

        Scene(boolean tall, int x, int base, int z) {
            WidePos.on = tall;
            height = tall ? LevelHeightAccessor.create(WidePos.MIN_Y, WidePos.HEIGHT) : LevelHeightAccessor.create(-784, 2816);
            cx = x >> 4;
            cz = z >> 4;
            this.base = base;
            for (int i = 0; i < N * N; i++) {
                ProtoChunk c = chunks[i] = new ProtoChunk(new ChunkPos(cx + i % N - 2, cz + i / N - 2), UpgradeData.EMPTY, height, FACTORY, null);
                BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
                for (int k = 0; k < 256; k++) {
                    int bx = c.getPos().getMinBlockX() + (k & 15), bz = c.getPos().getMinBlockZ() + (k >> 4), f = base + ground(bx - x, bz - z);
                    for (int y = f - 6; y < f; y++) c.setBlockState(p.set(bx, y, bz), Blocks.STONE.defaultBlockState(), 0);
                }
            }
            light = new LevelLightEngine(this, true, true);
        }

        static int ground(int dx, int dz) {
            return (int) Math.round(6 * (Math.sin(dx / 9.0) + Math.cos(dz / 11.0)));
        }

        ProtoChunk at(int x, int z) {
            int a = (x >> 4) - cx + 2, b = (z >> 4) - cz + 2;
            return a < 0 || b < 0 || a >= N || b >= N ? null : chunks[b * N + a];
        }

        void set(BlockPos p, BlockState s) {
            at(p.getX(), p.getZ()).setBlockState(p, s, 0);
        }

        /** As the game lights new chunks: say which sections hold blocks, switch on, let the sources spread. */
        void first() {
            for (ProtoChunk c : chunks) {
                c.initializeLightSources();
                report(light, c);
                c.setLightEngine(light);
                c.setPersistedStatus(ChunkStatus.LIGHT);
            }
            for (ProtoChunk c : chunks) {
                light.setLightEnabled(c.getPos(), true);
                light.propagateLightSources(c.getPos());
            }
            light.runLightUpdates();
        }

        byte[] picture(int x, int z, int lo, int hi) {
            byte[] a = new byte[(hi - lo) * 49 * 49 * 2];
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            int k = 0;
            for (int y = lo; y < hi; y++) for (int dz = -24; dz <= 24; dz++) for (int dx = -24; dx <= 24; dx++) {
                p.set(x + dx, base + y, z + dz);
                a[k++] = (byte) light.getLayerListener(LightLayer.SKY).getLightValue(p);
                a[k++] = (byte) light.getLayerListener(LightLayer.BLOCK).getLightValue(p);
            }
            return a;
        }

        @Override
        public LightChunk getChunkForLighting(int x, int z) {
            return at(x << 4, z << 4);
        }

        @Override
        public BlockGetter getLevel() {
            return chunks[0];
        }
    }

    /** The story of one building: random blocks, light, changes, light, a plate high above and away again; the light after each. */
    static List<byte[]> story(long seed, boolean tall, int x, int base, int z, int plate) {
        SplittableRandom r = new SplittableRandom(seed);
        Scene s = new Scene(tall, x, base, z);
        List<byte[]> out = new ArrayList<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < 1500; i++) s.set(p.set(x + r.nextInt(-16, 17), base + r.nextInt(-14, 26), z + r.nextInt(-16, 17)), KINDS[r.nextInt(KINDS.length)].defaultBlockState());
        s.first();
        out.add(s.picture(x, z, -24, 44));
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 400; i++)
                s.set(p.set(x + r.nextInt(-16, 17), base + r.nextInt(-14, 26), z + r.nextInt(-16, 17)), (r.nextInt(2) == 0 ? Blocks.AIR : KINDS[r.nextInt(KINDS.length)]).defaultBlockState());
            s.light.runLightUpdates();
            out.add(s.picture(x, z, -24, 44));
        }
        for (Block b : new Block[]{Blocks.STONE, Blocks.AIR}) {
            for (int dx = -20; dx < 20; dx++) for (int dz = -20; dz < 20; dz++) s.set(p.set(x + dx, plate, z + dz), b.defaultBlockState());
            s.light.runLightUpdates();
            out.add(s.picture(x, z, -24, 44));
        }
        return out;
    }

    public static void main(String[] a) {
        int n = Integer.getInteger("n", 12), first = Integer.getInteger("seed", 0), bad = 0, all = 0;
        int[][] at = {{0, 0, 0, 1_900}, {0, 0, 0, 11_900}, {0, 8_000, 0, 9_000}, {0, -10_000, 0, 11_983}, {WidePos.NX / 2 - 60, 11_930, WidePos.NZ / 2 - 60, 11_983}, {-WidePos.NX / 2 + 60, -11_070, -WidePos.NZ / 2 + 60, 0}};
        for (int seed = first; seed < first + n; seed++) {
            List<byte[]> want = story(seed, false, 0, 0, 0, 1_900);
            if (seed == first) { // is there anything to see in them?
                int[] n1 = new int[16], n2 = new int[16];
                byte[] w = want.get(1);
                for (int i = 0; i < w.length; i += 2) {
                    n1[w[i]]++;
                    n2[w[i + 1]]++;
                }
                System.out.println("light values 0 to 15 in one picture: sky " + Arrays.toString(n1) + ", lamps " + Arrays.toString(n2));
                System.out.println("another building looks different: " + !Arrays.equals(w, story(-1, false, 0, 0, 0, 1_900).get(1)) + "; the plate changes the light: " + !Arrays.equals(want.get(3), want.get(4)) + "; and it comes back: " + Arrays.equals(want.get(3), want.get(5)));
            }
            for (int[] q : at) {
                List<byte[]> got = story(seed, true, q[0], q[1], q[2], q[3]);
                for (int i = 0; i < want.size(); i++) {
                    all++;
                    if (!Arrays.equals(want.get(i), got.get(i))) {
                        bad++;
                        if (bad < 10) System.out.println("different: seed " + seed + ", place " + Arrays.toString(q) + ", picture " + i);
                    }
                }
            }
            System.out.println("building " + seed + " done, " + bad + " of " + all + " pictures different so far");
        }
        System.out.printf("%d buildings at %d places of the tall world, %d pictures of 326,536 light values against the game's own packing: %d different%n", n, at.length, all, bad);
        cost();
    }

    private static double ms(Runnable r) {
        var cpu = ManagementFactory.getThreadMXBean();
        long t = cpu.getCurrentThreadCpuTime();
        r.run();
        return (cpu.getCurrentThreadCpuTime() - t) / 1e6;
    }

    /** The same ordinary world, both packings in turn. */
    private static void cost() {
        String[] what = {"first light of 25 chunks", "1,000 changed blocks", "a plate of 40 x 40 at y 300 put and taken"};
        double[][][] t = new double[3][2][Integer.getInteger("rounds", 40)];
        for (int i = -10; i < t[0][0].length; i++) for (int k = 0; k < 2; k++) {
            boolean wide = (k ^ i & 1) == 1;
            Scene s = new Scene(false, 0, 0, 0);
            WidePos.on = wide;
            double x = ms(s::first);
            SplittableRandom r = new SplittableRandom(i);
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            double y = ms(() -> {
                for (int j = 0; j < 1000; j++) {
                    s.set(p.set(r.nextInt(-32, 33), r.nextInt(-10, 30), r.nextInt(-32, 33)), KINDS[r.nextInt(KINDS.length)].defaultBlockState());
                    if (j % 50 == 49) s.light.runLightUpdates();
                }
            });
            double z = ms(() -> {
                for (Block b : new Block[]{Blocks.STONE, Blocks.AIR}) {
                    for (int dx = -20; dx < 20; dx++) for (int dz = -20; dz < 20; dz++) s.set(p.set(dx, 300, dz), b.defaultBlockState());
                    s.light.runLightUpdates();
                }
            });
            if (i < 0) continue;
            int w = wide ? 1 : 0;
            t[0][w][i] = x;
            t[1][w][i] = y;
            t[2][w][i] = z;
            if (k == 1) System.out.printf("round %d: first light %.2f / %.2f, blocks %.2f / %.2f, plate %.2f / %.2f ms (usual / wide)%n", i, t[0][0][i], t[0][1][i], t[1][0][i], t[1][1][i], t[2][0][i], t[2][1][i]);
        }
        for (int k = 0; k < 3; k++) {
            for (double[] v : t[k]) Arrays.sort(v);
            int m = t[k][0].length;
            System.out.printf("%s: usual %.2f ms (quarter %.2f, three quarters %.2f), wide %.2f ms (%.2f, %.2f): %+.1f %%%n", what[k], t[k][0][m / 2], t[k][0][m / 4], t[k][0][3 * m / 4], t[k][1][m / 2], t[k][1][m / 4], t[k][1][3 * m / 4], 100 * (t[k][1][m / 2] / t[k][0][m / 2] - 1));
        }
        WidePos.on = false;
    }
}
