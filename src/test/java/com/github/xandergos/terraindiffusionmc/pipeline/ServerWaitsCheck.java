package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.farming.FarmClimate;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.WorldCoast;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldSoils;
import com.github.xandergos.terraindiffusionmc.world.WorldTerrain;
import com.github.xandergos.terraindiffusionmc.worldgen.CoastShore;
import com.github.xandergos.terraindiffusionmc.worldgen.CoastVeto;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.TDSurfaceRules;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceHooks;
import com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilCatalogue;
import com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilColumn;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What the server's thread asks of the terrain while the game runs must not wait for a tile that is not at hand: in a world
 * opened again none is, and the game stood still until the terrain models had made it anew. The provider here can make no
 * tile and throws where it would have to; only the tiles laid ready are there. Asks for the soil of a field and for the
 * places of trees with every choice of tiles missing, at several scales: a question that says it is known must need none of
 * the missing ones.
 */
public final class ServerWaitsCheck {
    private static final int SIZE = 256;
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failed++;
    }

    private interface Question {
        void ask(int x, int z) throws Exception;
    }

    private interface Known {
        boolean at(int x, int z);
    }

    private static Field field(Class<?> c, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @SuppressWarnings("unchecked")
    private static <T> T bare(Class<T> c) throws Exception {
        Field f = field(Class.forName("sun.misc.Unsafe"), "theUnsafe");
        return (T) f.getType().getMethod("allocateInstance", Class.class).invoke(f.get(null), c);
    }

    /** Hills with a river and a beach through every tile, so that nothing is skipped for want of water. */
    private static LocalTerrainProvider.HeightmapData land(int bx, int bz) {
        short[][] h = new short[SIZE][SIZE], b = new short[SIZE][SIZE], r = new short[SIZE][SIZE], w = new short[SIZE][SIZE], f = new short[SIZE][SIZE];
        for (int j = 0; j < SIZE; j++)
            for (int i = 0; i < SIZE; i++) {
                h[j][i] = (short) (300 + 60 * Math.sin((bx + i) / 70.0) + 40 * Math.cos((bz + j) / 50.0));
                b[j][i] = (short) TDBiome.TEMPERATE_DECIDUOUS_FOREST.id();
                r[j][i] = 300;
                w[j][i] = Math.abs(i - 128) < 4 ? h[j][i] : LocalTerrainProvider.HeightmapData.NO_WATER;
            }
        LocalTerrainProvider.HeightmapData d = new LocalTerrainProvider.HeightmapData(h, b, r, w, f, SIZE, SIZE);
        d.shore = new short[SIZE * SIZE];
        return d;
    }

    /** Empties everything that is kept and lays the tiles round the corner (0, 0) ready whose bit is set, row by row. */
    @SuppressWarnings("unchecked")
    private static void tiles(int which) throws Exception {
        WorldCaches.empty();
        Map<Object, Object> cache = (Map<Object, Object>) field(LocalTerrainProvider.class, "CACHE").get(null);
        cache.clear();
        Method options = LocalTerrainProvider.class.getDeclaredMethod("worldOptions");
        options.setAccessible(true);
        Constructor<?> key = null, entry = Class.forName(LocalTerrainProvider.class.getName() + "$CacheEntry").getDeclaredConstructors()[0];
        for (Constructor<?> c : Class.forName(LocalTerrainProvider.class.getName() + "$CacheKey").getDeclaredConstructors()) if (c.getParameterCount() == 7) key = c;
        key.setAccessible(true);
        entry.setAccessible(true);
        long seed = field(LocalTerrainProvider.class, "instanceSeed").getLong(null);
        for (int k = 0; k < 16; k++) {
            int bx = ((k & 3) - 2) * SIZE, bz = ((k >> 2) - 2) * SIZE;
            if ((which >> k & 1) != 0) cache.put(key.newInstance(bz, bx, bz + SIZE, bx + SIZE, WorldScaleManager.getCurrentScale(), seed, options.invoke(null)),
                    entry.newInstance(land(bx, bz), new AtomicLong()));
        }
    }

    /** Asks on a thread of its own, which remembers no tile; what it threw, or null. */
    private static Throwable ask(Question q, int x, int z) throws Exception {
        Throwable[] t = new Throwable[1];
        Thread s = new Thread(() -> {
            try {
                q.ask(x, z);
            } catch (Throwable e) {
                t[0] = e instanceof InvocationTargetException ? e.getCause() : e;
            }
        });
        s.start();
        s.join();
        return t[0];
    }

    /** Every place where {@code known} says yes must be answered with the tiles at hand. */
    private static void holds(String what, Known known, Question q) throws Exception {
        Field scale = field(WorldScaleManager.class, "currentScale");
        Random random = new Random(5);
        for (int s : new int[]{1, 4, 8, 10}) {
            scale.set(null, s);
            int yes = 0, no = 0, waited = 0, over = 0;
            Throwable first = null;
            for (int n = 0; n < 16; n++) {
                tiles(n == 0 ? 0xffff : n == 1 ? 0 : 0xffff & ~(1 << random.nextInt(16)) & ~(random.nextInt(4) << 4 + random.nextInt(8)));
                for (int k = 0; k < 20; k++) {
                    int x = random.nextInt(2 * SIZE) - SIZE, z = random.nextInt(2 * SIZE) - SIZE;
                    boolean is = known.at(x, z);
                    Throwable t = ask(q, x, z);
                    if (is) yes++;
                    else no++;
                    if (is && t != null) {
                        waited++;
                        if (first == null) first = t;
                    }
                    if (!is && t == null) over++;
                }
            }
            check(waited == 0 && yes > 40 && no > 40, what + ", scale " + s + ": known at " + yes + " places, of which " + waited + " would have waited; unknown at " + no + " (" + over
                    + " of them would have been answered)");
            if (first != null) first.printStackTrace(System.out);
        }
        scale.set(null, 8);
    }

    /** A chunk that knows only its biome. */
    private static final class OneBiome extends LevelChunk {
        private Holder<Biome> biome;

        private OneBiome() {
            super(null, new ChunkPos(0, 0));
        }

        @Override
        public Holder<Biome> getNoiseBiome(int x, int y, int z) {
            return biome;
        }
    }

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();
        // a provider whose pipeline is empty: every tile it should make fails
        LocalTerrainProvider none = bare(LocalTerrainProvider.class);
        WorldPipeline empty = bare(WorldPipeline.class);
        Field conditioning = field(WorldPipeline.class, "conditioning");
        conditioning.set(empty, bare(conditioning.getType()));
        field(LocalTerrainProvider.class, "pipeline").set(none, empty);
        field(LocalTerrainProvider.class, "INSTANCE").set(null, none);
        WorldSoils.set(WorldSoils.CURRENT);
        WorldCoast.set(WorldCoast.CURRENT);
        check(WorldSoils.profiles() && WorldCoast.beaches() && WorldTerrain.riverHierarchy() && TerrainDiffusionConfig.tileSize() == SIZE,
                "a world with soils, beaches and rivers, tiles of " + SIZE + " blocks");

        SoilCatalogue.Entry soil = SoilCatalogue.of(TDBiome.TEMPERATE_DECIDUOUS_FOREST);
        tiles(0);
        check(ask((x, z) -> SoilColumn.at(x, z, soil), 20, 20) != null, "the provider throws where a tile would have to be made");
        long t0 = System.nanoTime();
        Field from = field(LocalTerrainProvider.class, "tileRequestsFrom");
        from.setLong(null, System.nanoTime());
        long before = from.getLong(null);
        check(!SoilColumn.known(20, 20) && System.nanoTime() - t0 < 1_000_000_000L, "asked whether the soil is known: no, at once");
        for (int k = 0; k < 100 && from.getLong(null) == before; k++) Thread.sleep(50);
        check(from.getLong(null) != before, "the missing tiles are asked for in the background");
        from.setLong(null, System.nanoTime() + 3_600_000_000_000L);   // (no more of them: each would only fail)
        holds("soil", SoilColumn::known, (x, z) -> SoilColumn.at(x, z, soil));

        // a field: the whole question the growth of its crops asks
        Biome biome = bare(Biome.class);
        @SuppressWarnings("unchecked") Map<Biome, TDBiome> ours = (Map<Biome, TDBiome>) field(FarmClimate.class, "TD_BIOMES").get(null);
        ours.put(biome, TDBiome.TEMPERATE_DECIDUOUS_FOREST);
        OneBiome chunk = bare(OneBiome.class);
        chunk.biome = Holder.direct(biome);
        Method compute = FarmClimate.class.getDeclaredMethod("computeSoil", ServerLevel.class, LevelChunk.class, BlockPos.class, float[].class);
        compute.setAccessible(true);
        tiles(0);
        Object[] got = {"nothing yet"};
        Throwable t = ask((x, z) -> got[0] = compute.invoke(null, null, chunk, new BlockPos(x, 80, z), new float[]{9, 800, 9, 1}), 20, 20);
        check(t == null && got[0] == null, "a field whose terrain is not at hand: its soil is unknown, nobody waits" + (t == null ? "" : ", " + t));

        // crops wait for it, but not for ever
        Method patient = FarmClimate.class.getDeclaredMethod("patient", long.class, long.class);
        patient.setAccessible(true);
        boolean[] w = new boolean[7];
        long[] at = {1000, 5000, 12999, 13001, 20000, 20100, 40000};
        for (int k = 0; k < at.length; k++) w[k] = (boolean) patient.invoke(null, 7L, at[k]);
        check(w[0] && w[1] && w[2] && !w[3] && !w[4] && !w[5] && w[6], "crops wait half a day at most, and anew when nobody has asked for as long");

        // trees and plants set while the game runs
        NoiseBasedChunkGenerator generator = bare(NoiseBasedChunkGenerator.class);
        ResourceKey<NoiseGeneratorSettings> name = ResourceKey.create(Registries.NOISE_SETTINGS, Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "check"));
        field(NoiseBasedChunkGenerator.class, "settings").set(generator, Holder.Reference.createStandAlone(new HolderOwner<>() {
        }, name));
        ChunkGenerator other = bare(NoiseBasedChunkGenerator.class);
        field(NoiseBasedChunkGenerator.class, "settings").set(other, Holder.Reference.createStandAlone(new HolderOwner<>() {
        }, ResourceKey.create(Registries.NOISE_SETTINGS, Identifier.fromNamespaceAndPath("minecraft", "overworld"))));
        check(CoastVeto.known(other, new BlockPos(20, 80, 20)), "in a world of the game's own nothing is asked");
        holds("places of trees", (x, z) -> CoastVeto.known(generator, new BlockPos(x, 80, z)), (x, z) -> {
            RiverWater.inChannel(x, z);
            TDSurfaceRules.SlopeRuleSource.slopeAt(x, z);
            CoastShore.wordAt(x, z);
            CoastShore.topAt(x, z);
            DisturbanceHooks.sample(1, x, z);
        });

        System.out.println(failed == 0 ? "ALL PASS" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }
}
