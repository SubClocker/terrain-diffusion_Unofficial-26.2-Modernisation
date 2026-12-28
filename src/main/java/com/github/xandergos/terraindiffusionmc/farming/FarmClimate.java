package com.github.xandergos.terraindiffusionmc.farming;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.indoor.IndoorClimate;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomScanner;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.WorldFarming;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Gathers the inputs of {@link FarmModel} at a block: the climate (seasonal temperature, humidity, rain), the soil (the
 * biome, geology, slope, fresh water, permafrost, bone meal) and the shelter (greenhouse or shed), with caches, so a
 * random tick costs a few hash lookups.
 *
 * <p>Server thread of a Terrain Diffusion overworld only; everything else (another thread, another dimension, another
 * generator, farming off) gets null, meaning vanilla growth. It reads only loaded chunks, never loads or generates one
 * and never runs a terrain model: the climate comes from {@link WeatherService}'s caches and the solved climate cells,
 * and where those are not ready yet the answer is null (vanilla) and nothing is cached.
 */
public final class FarmClimate {
    private FarmClimate() {
    }

    /** How long the climate at a 16-block section is reused (ticks). */
    private static final int CLIMATE_TTL = 100;
    /** How long a soil score is reused (ticks): soil hardly changes. */
    private static final int SOIL_TTL = 12000;
    /**
     * How long a greenhouse check is reused (ticks): a new greenhouse counts within five minutes ({@code /td-farming}
     * checks at once). Longer than the mean time between random ticks of one block (about 1365 at randomTickSpeed 3), so
     * most growth ticks hit the cache.
     */
    private static final int SHELTER_TTL = 6000;
    /** How far a greenhouse's walls may be from a crop (blocks): a greenhouse up to about 49 blocks across. */
    private static final int WALL_REACH = 24;

    private record ClimateAt(long tick, float tMean, float tAir, float rh, float recentRain, float hi) {
    }

    /** A place's soil: its score (0..1, without the bone-meal bonus) and {@code FarmModel.FLAG_*} flags. */
    public record Soil(float score, int flags) {
    }

    private record SoilAt(long tick, Soil soil) {
    }

    private record ShelterAt(long tick, FarmModel.Shelter shelter) {
    }

    private static final Map<Long, ClimateAt> CLIMATE = new HashMap<>();
    private static final Map<Long, SoilAt> SOIL = lru(8192);
    private static final Map<Long, ShelterAt> SHELTER = lru(16384);
    /** Since when the crops of a chunk wait for soil or climate to be known, and when one asked last ({@link #waits}). */
    private static final Map<Long, long[]> WAITING = lru(4096);
    /** Ticks after which a crop waits no longer (half a day): whatever is not known by then may never be. */
    private static final int PATIENCE = 12000;
    /** The log says once in a world that crops have waited in vain. */
    private static boolean told;
    private static final Map<Biome, TDBiome> TD_BIOMES = new IdentityHashMap<>();
    private static final Map<Biome, Boolean> NOT_TD = new IdentityHashMap<>();
    private static final Map<String, TDBiome> BY_PATH = new HashMap<>();
    private static volatile Map<Block, FarmModel.Crop> crops;

    static {
        for (TDBiome b : TDBiome.values()) BY_PATH.put(b.path, b);
    }

    private static <V> Map<Long, V> lru(int max) {
        return new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, V> e) {
                return size() > max;
            }
        };
    }

    /** Forgets every cache (server stop, on the server thread). */
    public static void clear() {
        CLIMATE.clear();
        SOIL.clear();
        SHELTER.clear();
        WAITING.clear();
        told = false;
        TD_BIOMES.clear();
        NOT_TD.clear();
    }

    // ------------------------------------------------------------------
    // Where farming applies
    // ------------------------------------------------------------------

    /**
     * Whether soil and climate apply to crops in this level now: farming not off, the overworld of a Terrain Diffusion
     * world, on the server thread.
     */
    public static boolean applies(ServerLevel level) {
        if (WorldFarming.current() == WorldFarming.OFF || level.dimension() != Level.OVERWORLD) return false;
        if (!RiverWater.isActive()) return false;   // not a Terrain Diffusion world
        MinecraftServer server = level.getServer();
        return server != null && server.isSameThread();
    }

    /** Whether the climate part applies (regional weather runs here, on its thread, and no seasons mod owns crops). */
    public static boolean climateApplies() {
        return !FarmCompat.climateOff() && WeatherService.onServerThread();
    }

    /** The crop a block is, or null when it is not one this handles. */
    public static FarmModel.Crop cropOf(Block block) {
        Map<Block, FarmModel.Crop> m = crops;
        if (m == null) {
            m = new IdentityHashMap<>();
            m.put(Blocks.WHEAT, FarmModel.Crop.WHEAT);
            m.put(Blocks.POTATOES, FarmModel.Crop.POTATO);
            m.put(Blocks.CARROTS, FarmModel.Crop.CARROT);
            m.put(Blocks.BEETROOTS, FarmModel.Crop.BEETROOT);
            m.put(Blocks.MELON_STEM, FarmModel.Crop.MELON);
            m.put(Blocks.PUMPKIN_STEM, FarmModel.Crop.PUMPKIN);
            m.put(Blocks.COCOA, FarmModel.Crop.COCOA);
            m.put(Blocks.SWEET_BERRY_BUSH, FarmModel.Crop.SWEET_BERRY);
            m.put(Blocks.TORCHFLOWER_CROP, FarmModel.Crop.TORCHFLOWER);
            m.put(Blocks.PITCHER_CROP, FarmModel.Crop.PITCHER);
            crops = m;
        }
        FarmModel.Crop c = m.get(block);
        if (c != null) return c;
        if (block instanceof CropBlock || block instanceof StemBlock) return FarmModel.Crop.GENERIC;
        if (block instanceof SweetBerryBushBlock) return FarmModel.Crop.SWEET_BERRY;
        if (block instanceof CocoaBlock) return FarmModel.Crop.COCOA;
        if (block instanceof PitcherCropBlock) return FarmModel.Crop.PITCHER;
        return null;
    }

    // ------------------------------------------------------------------
    // The verdict at a crop
    // ------------------------------------------------------------------

    /**
     * Everything about a crop (or bare farmland: {@code crop} null).
     *
     * @param result  the model's verdict; null for bare farmland
     * @param soil    soil score with the bone-meal bonus; NaN where soil does not matter (cocoa, on a log)
     * @param flags   soil flags
     * @param worked  the farmland's bone-meal level (0..3)
     * @param shelter the shelter over it
     * @param climate whether the climate part applied
     */
    public record Eval(FarmModel.Crop crop, FarmModel.Result result, float soil, int flags, int worked,
                       FarmModel.Shelter shelter, boolean climate, float tMean, float tAir, boolean glazed) {
    }

    /**
     * The verdict on the crop at {@code pos} (state {@code state}); null where farming does not apply (vanilla growth) or
     * where soil and climate are not known yet ({@link #waits}). Never waits for either.
     *
     * @param fresh bypass the shelter cache (commands)
     */
    public static Eval evaluate(ServerLevel level, BlockPos pos, BlockState state, boolean fresh) {
        FarmModel.Crop crop = cropOf(state.getBlock());
        if (crop == null || !applies(level)) return null;
        BlockPos below = pos.below();
        BlockState ground = level.getBlockState(below);
        boolean onFarmland = ground.is(Blocks.FARMLAND);
        boolean hydrated = onFarmland && ground.getValue(FarmlandBlock.MOISTURE) > 0;
        // cocoa hangs on a log: no soil (and no soil scan up the trunk)
        float score = Float.NaN;
        int flags = 0, worked = 0;
        if (crop != FarmModel.Crop.COCOA) {
            Soil soil = soilAt(level, below);
            if (soil == null) return null;
            worked = onFarmland ? FarmCare.level(level, below) : 0;
            score = Math.min(1f, soil.score() + worked * FarmCare.PER_LEVEL);
            flags = soil.flags();
        }
        boolean realistic = WorldFarming.current() == WorldFarming.REALISTIC;
        boolean climateOn = climateApplies();
        // in a room the indoor temperature knows: the room's own air; else the roof-and-walls check, except that a place
        // whose air reaches the open sky or that is too big to be a room is never a greenhouse (its roof makes a shed)
        IndoorClimate.Reading room = climateOn ? IndoorClimate.readingAt(level, pos, false) : null;
        FarmModel.Shelter shelter;
        if (room != null) {
            shelter = FarmModel.Shelter.INDOOR;
        } else if (climateOn) {
            // open to the sky, or an enclosed space too big to measure: never better than a measured room
            RoomScanner.Outdoors why = IndoorClimate.lastOutdoors();
            boolean noGreenhouse = why == RoomScanner.Outdoors.SKY || why == RoomScanner.Outdoors.TOO_BIG;
            shelter = shelterAt(level, pos, fresh);
            if (noGreenhouse && shelter == FarmModel.Shelter.GREENHOUSE) shelter = FarmModel.Shelter.SHED;
        } else {
            shelter = FarmModel.Shelter.OPEN;
        }
        FarmModel.Conditions k;
        float tMean = Float.NaN, tAir = Float.NaN;
        if (climateOn) {
            ClimateAt c = climateAt(level, pos);
            if (c == null) return null;   // the climate here is not solved yet
            tMean = room != null ? room.dayMeanC() : c.tMean();
            tAir = room != null ? room.tempC() : c.tAir();
            float rh = room != null ? Math.max(c.rh(), 0.6f) : c.rh();
            k = new FarmModel.Conditions(tMean, tAir, rh, onFarmland, hydrated, c.hi(), c.recentRain(), shelter);
        } else {
            k = new FarmModel.Conditions(15f, 15f, 0.6f, onFarmland, hydrated, 1f, 0f, shelter);
        }
        FarmModel.Result r = FarmModel.evaluate(realistic, climateOn, crop, Float.isNaN(score) ? 0.5f : score, k);
        if (r.damage() && !FarmGrowth.canSetBack(state)) {
            // a ripe (or first-stage) crop sits out the frost: paused, not set back
            r = new FarmModel.Result(r.m(), FarmModel.Verdict.FROST, r.pause(), false, r.climate(), r.thermal(),
                    r.water(), r.heat());
        }
        return new Eval(crop, r, score, flags, worked, shelter, climateOn, tMean, tAir, room != null && room.glass());
    }

    /**
     * Whether a crop {@link #evaluate} knows nothing about is to stay as it is for now: soil and climate count here and are
     * being worked out, which takes a while after a world is opened. Growing by the game's own rule meanwhile, a melon would
     * ripen in January. After half a day of it the crop goes by the game's rule all the same.
     */
    public static boolean waits(ServerLevel level, BlockPos pos, BlockState state) {
        if (cropOf(state.getBlock()) == null || !applies(level)) return false;
        return patient(BlockPos.asLong(pos.getX() >> 4, 0, pos.getZ() >> 4), level.getGameTime());
    }

    /** Whether half a day has not passed yet since crops of the chunk began to ask in vain; nobody asked for as long: it begins anew. */
    static boolean patient(long chunk, long tick) {
        long[] w = WAITING.get(chunk);
        if (w == null || tick < w[1] || tick - w[1] > PATIENCE) WAITING.put(chunk, w = new long[]{tick, tick});
        w[1] = tick;
        if (tick - w[0] < PATIENCE) return true;
        if (!told) {
            told = true;
            org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc").warn("Farming: soil or climate in chunk {} {} is still not known after {} s; crops there grow by the game's own rule",
                    BlockPos.getX(chunk), BlockPos.getZ(chunk), (tick - w[0]) / 20);
        }
        return false;
    }

    /** The soil of farmland at {@code farmland} (with its bone-meal bonus), for the HUD; null where farming does not apply. */
    public static Eval evaluateFarmland(ServerLevel level, BlockPos farmland) {
        if (!applies(level)) return null;
        Soil soil = soilAt(level, farmland);
        if (soil == null) return null;
        int worked = FarmCare.level(level, farmland);
        float score = Math.min(1f, soil.score() + worked * FarmCare.PER_LEVEL);
        return new Eval(null, null, score, soil.flags(), worked, FarmModel.Shelter.OPEN, false, Float.NaN, Float.NaN, false);
    }

    // ------------------------------------------------------------------
    // Climate
    // ------------------------------------------------------------------

    private static ClimateAt climateAt(ServerLevel level, BlockPos pos) {
        long key = BlockPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        long tick = level.getGameTime();
        ClimateAt c = CLIMATE.get(key);
        if (c != null && tick - c.tick() < CLIMATE_TTL && tick >= c.tick()) return c;
        float tMean = WeatherService.dayMeanTemperatureAt(pos);
        float tAir = WeatherService.temperatureAt(pos);
        if (Float.isNaN(tMean) || Float.isNaN(tAir)) return null;
        float rh = WeatherService.airLite(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5).humidity();
        if (Float.isNaN(rh)) rh = 0.6f;
        float rain = WeatherService.recentRain(level, pos.getX() + 0.5, pos.getZ() + 0.5);
        float[] n = WeatherService.normalsAt(pos);
        float hi = n != null ? n[3] : Float.NaN;
        c = new ClimateAt(tick, tMean, tAir, rh, rain, hi);
        if (CLIMATE.size() > 4096) CLIMATE.clear();
        CLIMATE.put(key, c);
        return c;
    }

    // ------------------------------------------------------------------
    // Soil
    // ------------------------------------------------------------------

    /**
     * The soil at a ground block (farmland or the block a crop stands in), cached per 8x8 patch and 16-block height band;
     * null where the chunk is not loaded, or where the climate there is not solved or the terrain not at hand yet.
     */
    public static Soil soilAt(ServerLevel level, BlockPos ground) {
        long key = BlockPos.asLong(ground.getX() >> 3, ground.getY() >> 4, ground.getZ() >> 3);
        long tick = level.getGameTime();
        SoilAt s = SOIL.get(key);
        if (s != null && tick - s.tick() < SOIL_TTL && tick >= s.tick()) return s.soil();
        LevelChunk chunk = level.getChunkSource().getChunkNow(ground.getX() >> 4, ground.getZ() >> 4);
        if (chunk == null) return null;
        // the climate here not solved yet (a region just loaded): nothing kept until it is
        float[] normals = WeatherService.normalsAt(ground);
        if (normals == null) return null;
        // the patch's centre (same chunk), so every block of the patch gets the same soil whichever ticks first
        BlockPos centre = new BlockPos((ground.getX() & ~7) + 4, ground.getY(), (ground.getZ() & ~7) + 4);
        Soil soil = computeSoil(level, chunk, centre, normals);
        if (soil == null) return s != null ? s.soil() : null;   // (what it was a while ago does as well)
        SOIL.put(key, new SoilAt(tick, soil));
        return soil;
    }

    /** Null while the terrain there is not at hand: it is asked for, but the server does not stand still until it is made. */
    private static Soil computeSoil(ServerLevel level, LevelChunk chunk, BlockPos ground, float[] normals) {
        int x = ground.getX(), y = ground.getY(), z = ground.getZ();
        TDBiome td = tdBiome(chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2));
        float tAnn = normals[0], hi = normals[3];
        String path = td != null ? td.path : null, group = td != null ? td.group.name() : null;
        float base = td != null ? FarmModel.soilBase(td.path, group, td.ocean) : FarmModel.soilBaseFromClimate(tAnn, hi);
        // --- soils (feat-soils): the soil order drawn in the ground, in soil-version worlds only ---
        if (td != null && com.github.xandergos.terraindiffusionmc.world.WorldSoils.profiles()) {
            if (!com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilColumn.known(x, z)) return null;
            var se = com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilCatalogue.of(td);
            var so = com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilColumn.at(x, z, se).order();
            if (so != com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilOrder.NONE) base = 0.5f * base + 0.5f * so.fertility;
        }
        // --- end soils ---
        double mpb = WeatherService.metresPerBlock();
        String province = RockCountry.around(x * mpb, z * mpb).name();
        float volcanic = BiomeClassifier.volcanicIntensity(x * mpb, z * mpb);
        boolean waterNear = freshWaterNear(level, x, y, z);
        boolean lowland = y <= level.getSeaLevel() + 4;
        FarmModel.Water water = FarmModel.water(waterNear, lowland, path, group, base, hi);
        float slope = slope(level, x, y, z);
        boolean permafrost = !Float.isNaN(tAnn) && tAnn <= -2f;
        boolean saline = path != null && FarmModel.SALINE.contains(path);
        float score = FarmModel.soilScore(base, province, volcanic, water, slope, permafrost, saline, 0f);
        int flags = switch (water) {
            case FLOODPLAIN -> FarmModel.FLAG_FLOODPLAIN;
            case DELTA -> FarmModel.FLAG_DELTA;
            case OASIS -> FarmModel.FLAG_OASIS;
            case NONE -> 0;
        };
        if (permafrost) flags |= FarmModel.FLAG_PERMAFROST;
        if (saline) flags |= FarmModel.FLAG_SALINE;
        return new Soil(score, flags);
    }

    /** The mod's biome of a biome holder, or null for vanilla's and other mods' biomes. */
    private static TDBiome tdBiome(Holder<Biome> holder) {
        Biome b = holder.value();
        TDBiome td = TD_BIOMES.get(b);
        if (td != null) return td;
        if (NOT_TD.containsKey(b)) return null;
        td = holder.unwrapKey().map(k -> {
            Identifier id = k.identifier();
            return TerrainDiffusionMc.MOD_ID.equals(id.getNamespace()) ? BY_PATH.get(id.getPath()) : null;
        }).orElse(null);
        if (td != null) TD_BIOMES.put(b, td); else NOT_TD.put(b, Boolean.TRUE);
        return td;
    }

    /** Ring offsets (radius 4, 8, 12; 8 points each) of the fresh-water scan. */
    private static final int[][] RING = new int[24][];

    static {
        int i = 0;
        for (int r : new int[]{4, 8, 12}) {
            int d = Math.round(r * 0.7071f);
            int[][] pts = {{r, 0}, {-r, 0}, {0, r}, {0, -r}, {d, d}, {d, -d}, {-d, d}, {-d, -d}};
            for (int[] p : pts) RING[i++] = p;
        }
    }

    /**
     * Whether a natural river or lake lies within 12 blocks of a field and at most 3 blocks below it (a floodplain): a
     * water source in a loaded column from 4 below to 1 above the ground, not in a sea, beach or sea-cliff biome, that
     * the terrain's own hydrology put there. A farm's irrigation ditches and water holes do not count: where the
     * terrain tile is in memory its river and lake map decides; where it is not (or an older world without one), the
     * water must be at least 2 deep at two points of the ring, which a field's ditches are not.
     */
    private static boolean freshWaterNear(ServerLevel level, int x, int y, int z) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int deep = 0;
        for (int[] o : RING) {
            int wx = x + o[0], wz = z + o[1];
            LevelChunk c = level.getChunkSource().getChunkNow(wx >> 4, wz >> 4);
            if (c == null) continue;
            for (int wy = y + 1; wy >= y - 4; wy--) {
                if (!c.getFluidState(p.set(wx, wy, wz)).isSourceOfType(Fluids.WATER)) continue;
                TDBiome b = tdBiome(c.getNoiseBiome(wx >> 2, wy >> 2, wz >> 2));
                if (b != null && (b.ocean || b.path.endsWith("_beach") || b.path.endsWith("_cliffs"))) break;
                int known = naturalWater(wx, wz);
                if (known > 0) return true;
                if (known == 0) break;   // the terrain has no river or lake here: a player's water
                if (c.getFluidState(p.set(wx, wy - 1, wz)).isSourceOfType(Fluids.WATER) && ++deep >= 2) return true;
                break;
            }
        }
        return false;
    }

    /**
     * Whether the terrain's hydrology has a river or lake in column (x, z): 1 yes, 0 no, -1 unknown (its tile is not in
     * memory, or the world has no river map). Never generates a tile.
     */
    private static int naturalWater(int x, int z) {
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.peekTile(x, z);
        if (d == null || d.water == null) return -1;
        int size = TerrainDiffusionConfig.tileSize();
        int lx = x & (size - 1), lz = z & (size - 1);
        if (lz >= d.water.length || lx >= d.water[lz].length) return -1;
        // a channel's bank may be a block or two off the carved map: look at the neighbours too
        for (int dz = -2; dz <= 2; dz += 2) {
            for (int dx = -2; dx <= 2; dx += 2) {
                int ax = lx + dx, az = lz + dz;
                if (az < 0 || ax < 0 || az >= d.water.length || ax >= d.water[az].length) continue;
                if (d.water[az][ax] != LocalTerrainProvider.HeightmapData.NO_WATER) return 1;
            }
        }
        return 0;
    }

    private static final int SLOPE_REACH = 3;

    /**
     * Rise over run of the natural ground around a field (central differences at 3 blocks), or NaN where nothing is
     * known. Natural ground is soil, sand, gravel and the overworld's stone, searched from 6 above the field down to 8
     * below, so walls, roofs and glass of a greenhouse are not taken for a slope; terraces flatten it, as they should.
     */
    private static float slope(ServerLevel level, int x, int y, int z) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int e = natural(level, x + SLOPE_REACH, y, z, p), w = natural(level, x - SLOPE_REACH, y, z, p);
        int s = natural(level, x, y, z + SLOPE_REACH, p), n = natural(level, x, y, z - SLOPE_REACH, p);
        float gx = axis(y, e, w), gz = axis(y, s, n);
        if (Float.isNaN(gx) && Float.isNaN(gz)) return Float.NaN;
        if (Float.isNaN(gx)) gx = 0f;
        if (Float.isNaN(gz)) gz = 0f;
        return (float) Math.sqrt(gx * gx + gz * gz);
    }

    private static float axis(int c, int plus, int minus) {
        boolean hp = plus != Integer.MIN_VALUE, hm = minus != Integer.MIN_VALUE;
        if (hp && hm) return (plus - minus) / (2f * SLOPE_REACH);
        if (hp) return (plus - c) / (float) SLOPE_REACH;
        if (hm) return (c - minus) / (float) SLOPE_REACH;
        return Float.NaN;
    }

    private static int natural(ServerLevel level, int x, int y, int z, BlockPos.MutableBlockPos p) {
        LevelChunk c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (c == null) return Integer.MIN_VALUE;
        for (int yy = y + 6; yy >= y - 8; yy--) {
            BlockState s = c.getBlockState(p.set(x, yy, z));
            if (s.isAir()) continue;
            if (s.is(BlockTags.SUBSTRATE_OVERWORLD) || s.is(Blocks.FARMLAND) || s.is(BlockTags.SAND) || s.is(Blocks.GRAVEL)
                    || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.TERRACOTTA)) return yy;
        }
        return Integer.MIN_VALUE;
    }

    // ------------------------------------------------------------------
    // Shelter
    // ------------------------------------------------------------------

    /**
     * The shelter over a crop: a greenhouse (a roof within 16 blocks, closed on at least 3 of 4 sides within
     * {@value #WALL_REACH} blocks, lit) holds the air at the crop's ideal temperature; a roof alone (a shed) softens frost.
     * Cached per block for five minutes.
     */
    public static FarmModel.Shelter shelterAt(ServerLevel level, BlockPos pos, boolean fresh) {
        long key = pos.asLong(), tick = level.getGameTime();
        if (!fresh) {
            ShelterAt s = SHELTER.get(key);
            if (s != null && tick - s.tick() < SHELTER_TTL && tick >= s.tick()) return s.shelter();
        }
        FarmModel.Shelter sh = computeShelter(level, pos);
        SHELTER.put(key, new ShelterAt(tick, sh));
        return sh;
    }

    private static FarmModel.Shelter computeShelter(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return FarmModel.Shelter.OPEN;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        // a crop two blocks high (pitcher) or a block on top: start above what grows here
        int y0 = pos.getY() + 1;
        if (cropOf(chunk.getBlockState(p.set(pos.getX(), y0, pos.getZ())).getBlock()) != null) y0++;
        boolean roofed = false;
        for (int y = y0; y <= y0 + 16 && y < level.getMaxY(); y++) {
            BlockState s = chunk.getBlockState(p.set(pos.getX(), y, pos.getZ()));
            if (s.isAir() || s.is(BlockTags.LEAVES)) continue;
            roofed = true;
            break;
        }
        if (!roofed) return FarmModel.Shelter.OPEN;
        int closed = 0, open = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (closedSide(level, pos, d, p)) closed++;
            else if (++open > 1) break;   // 3 closed sides out of reach
        }
        boolean lit = level.getRawBrightness(pos, 0) >= 9;
        return closed >= 3 && lit ? FarmModel.Shelter.GREENHOUSE : FarmModel.Shelter.SHED;
    }

    private static boolean closedSide(ServerLevel level, BlockPos pos, Direction d, BlockPos.MutableBlockPos p) {
        for (int i = 1; i <= WALL_REACH; i++) {
            int x = pos.getX() + d.getStepX() * i, z = pos.getZ() + d.getStepZ() * i;
            LevelChunk c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (c == null) return false;
            for (int dy = 0; dy <= 1; dy++) {
                p.set(x, pos.getY() + dy, z);
                if (!c.getBlockState(p).getCollisionShape(c, p).isEmpty()) return true;   // the chunk: no loads
            }
        }
        return false;
    }
}
