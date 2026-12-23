package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.farming.FarmModel;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.PropKind;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Street;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import net.minecraft.core.Direction;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plans a settlement from its site's finished terrain: the heights, water and biomes of the terrain tiles under its
 * built-up core (the same tiles the chunk generator makes the ground from, so the plan matches the ground).
 *
 * <ol>
 *   <li><b>Site.</b> The best centre within 32 blocks of the nominal one: flat (mean slope over 24 blocks), dry, near
 *   fresh water (river or lake; the coast counts for less; dry climates must have it), in a biome that is not ice,
 *   desert, wetland or rock. Sites that score too low are rejected (nothing is built). Fresh water and a river
 *   crossing make the settlement up to 35 % larger (at most 50 buildings).</li>
 *   <li><b>Main street.</b> Of 16 directions through the centre, the gentlest (least climb, no sea, at most one
 *   short river crossing, a bonus for running along a river bank 6-30 blocks from it), then grown both ways in
 *   4-block steps that turn up to 20 degrees towards the least climb: it follows contours and valley floors, crosses a
 *   river once on a bridge, and stops at water or steep ground. Graded to at most 1 block per 4.</li>
 *   <li><b>Square</b> (12+ buildings) where the main street passes the centre; <b>arteries</b> (3-4 wide) branch off it
 *   and <b>lanes</b> (2-3 wide) off those, each grown the same way, ending in dead ends or joining another street
 *   (loops).</li>
 *   <li><b>Quay</b> (some riverside and coastal settlements): the land cells along the water's edge inside the core,
 *   walled on the water side and paved at 2 blocks above the water, with steps, mooring posts, jetties and a
 *   waterfront lane behind it.</li>
 *   <li><b>Buildings.</b> Special buildings first, each at its best plot by its siting rule (church, hall, market and
 *   well on the square; tavern and smithy on the main street; farm buildings, kilns and the woodcutter at the edge;
 *   mills and tanneries at the water; root cellars into a bank), then houses from the centre outwards along every
 *   street with irregular gaps. A plot faces its street, stands at the street's level and is rejected over water, or
 *   where it would need more than 4 blocks of foundation or cut more than 3 into a slope.</li>
 *   <li><b>Gardens and yards</b> behind houses, street furniture, road exits, outlying farmsteads and farm tracks.</li>
 * </ol>
 */
public final class SettlementPlanner {
    private static final ConcurrentHashMap<Long, CompletableFuture<SettlementPlan>> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final int MAX_CACHE = 24;
    /** Blocks the site may move from the nominal centre. */
    private static final int SITE_SEARCH = 32;
    /** Grid margin beyond the core radius. */
    private static final int MARGIN = 40;
    private static final int STEP = 4;

    private SettlementPlanner() {
    }

    public static void clearCache() {
        CACHE.clear();
    }

    /** The plan of a settlement (made once; concurrent callers wait for the same plan). */
    public static SettlementPlan plan(SettlementIndex.Settlement s) {
        CompletableFuture<SettlementPlan> f = CACHE.get(s.id());
        if (f == null) {
            CompletableFuture<SettlementPlan> mine = new CompletableFuture<>();
            synchronized (CACHE) {
                if (!s.current()) return new SettlementPlan(s, true, "its world is closed");
                f = CACHE.putIfAbsent(s.id(), mine);
            }
            if (f == null) {
                f = mine;
                if (CACHE.size() > MAX_CACHE) {
                    for (Long k : new ArrayList<>(CACHE.keySet())) {
                        if (CACHE.size() <= MAX_CACHE) break;
                        if (k != s.id() && CACHE.get(k) != null && CACHE.get(k).isDone()) CACHE.remove(k);
                    }
                }
                try {
                    mine.complete(new SettlementPlanner.Run(s).run());
                } catch (Throwable t) {
                    mine.complete(new SettlementPlan(s, true, "planning failed: " + t));
                    CACHE.remove(s.id(), mine);
                }
            }
        }
        return f.join();
    }

    /** A plan already made, else null (never plans). */
    public static SettlementPlan peek(long id) {
        CompletableFuture<SettlementPlan> f = CACHE.get(id);
        return f != null && f.isDone() ? f.getNow(null) : null;
    }

    // =================================================================================================================

    /** One planning run. */
    private static final class Run {
        final SettlementIndex.Settlement s;
        final SettlementPlan p;
        long rng;
        int seaLevel;
        short[] distW;     // distance (cells, chamfer x2) to any water
        short[] distFresh; // distance to fresh water

        Run(SettlementIndex.Settlement s) {
            this.s = s;
            this.p = new SettlementPlan(s, false, null);
            this.rng = s.seed() ^ 0x3C6EF372FE94F82BL;
        }

        double rand() {
            rng = SettlementIndex.mix(rng, 17, 31);
            return SettlementIndex.unit(rng);
        }

        SettlementPlan reject(String why) {
            SettlementPlan r = new SettlementPlan(s, true, why);
            r.centreX = s.x();
            r.centreZ = s.z();
            return r;
        }

        SettlementPlan run() {
            seaLevel = HeightConverter.seaLevel();
            int half = s.coreRadius() + SITE_SEARCH + MARGIN;
            loadGrid(s.x() - half, s.z() - half, 2 * half, 2 * half);
            computeWaterDistances();
            // ---- climate -------------------------------------------------------------------------------------------
            float[] clim = SiteClimate.at(s.x() + 0.5, s.z() + 0.5, SettlementIndex.coarseBlocks());
            p.tAnn = clim != null ? clim[1] : 10f;
            p.hi = clim != null ? clim[4] : 1f;
            p.warmMonth = clim != null ? clim[1] + clim[2] : 18f;
            boolean dry = p.hi < 0.4f;
            // ---- site ------------------------------------------------------------------------------------------------
            double best = -1;
            int bx = s.x(), bz = s.z();
            float bFlat = 0, bWater = 0;
            for (int dz = -SITE_SEARCH; dz <= SITE_SEARCH; dz += 8)
                for (int dx = -SITE_SEARCH; dx <= SITE_SEARCH; dx += 8) {
                    int x = s.x() + dx, z = s.z() + dz;
                    int i = p.idx(x, z);
                    if (p.waterY[i] != SettlementPlan.NO_WATER) continue;
                    float flat = flatness(x, z, 24);
                    float water = waterScore(x, z, dry);
                    float bio = biomeScore(x, z);
                    double sc = flat * water * bio * (1 - 0.15 * Math.hypot(dx, dz) / SITE_SEARCH) * (0.9 + 0.1 * rand());
                    if (sc > best) {
                        best = sc;
                        bx = x;
                        bz = z;
                        bFlat = flat;
                        bWater = water;
                    }
                }
            if (best < 0.12) return reject(String.format(java.util.Locale.ROOT, "site score %.2f (flat %.2f water %.2f)", Math.max(0, best), bFlat, bWater));
            p.centreX = bx;
            p.centreZ = bz;
            p.centreY = groundAvg(bx, bz, 2);
            p.flatScore = bFlat;
            p.waterScore = bWater;
            p.siteScore = (float) best;
            int ci = p.idx(bx, bz);
            p.riverSite = distFresh[ci] < 2 * 60;
            p.coastSite = distW[ci] < 2 * 80 && !p.riverSite;
            // ---- size --------------------------------------------------------------------------------------------------
            double grow = 0.8 + 0.4 * bWater + (p.riverSite ? 0.15 : 0);
            int n = (int) Math.round(s.buildings() * grow);
            n = Math.max(3, Math.min(SettlementIndex.MAX_BUILDINGS, n));
            p.targetBuildings = n;
            p.coreRadius = Math.min(s.coreRadius() + SITE_SEARCH, SettlementIndex.coreRadius(n));
            p.radius = (int) Math.round(p.coreRadius * Math.sqrt(5.0));
            TDBiome cb = TDBiome.byId(p.biome[ci] & 0x3FFF);
            p.palette = Palette.of(cb, p.tAnn, p.hi, (float) rand());
            chooseFarming(cb);
            // ---- streets ---------------------------------------------------------------------------------------------
            boolean paved = rand() < 0.12 + 0.75 * (n - 3) / 47.0;
            Street main = mainStreet(n, paved);
            if (main == null) return reject("no main street (steep or water all round)");
            if (n >= 12) square(main, n, paved);
            arteries(main, n, paved);
            lanes(n);
            // ---- quay ---------------------------------------------------------------------------------------------------
            quay(n);
            // ---- buildings ----------------------------------------------------------------------------------------------
            buildings(n);
            gardens();
            fitFootprint();
            props();
            exits();
            farmsteadsAndTracks(n);
            return p;
        }

        /**
         * Sizes the farmland so it is about 80 % of the footprint: the village proper is every cell within
         * {@link SettlementPlan#VILLAGE_PAD} of something built (streets, plots, yards, gardens...), and the footprint
         * disc is five times that area (never larger than the listed footprint, never inside the core).
         */
        void fitFootprint() {
            int w = p.gw, h = p.gh, r = SettlementPlan.VILLAGE_PAD;
            boolean[] rowDil = new boolean[w * h];
            for (int z = 0; z < h; z++) {
                int last = Integer.MIN_VALUE / 2;
                for (int x = 0; x < w; x++) { if (p.kind[z * w + x] != SettlementPlan.NONE) last = x; if (x - last <= r) rowDil[z * w + x] = true; }
                last = Integer.MAX_VALUE / 2;
                for (int x = w - 1; x >= 0; x--) { if (p.kind[z * w + x] != SettlementPlan.NONE) last = x; if (last - x <= r) rowDil[z * w + x] = true; }
            }
            long area = 0;
            for (int x = 0; x < w; x++) {
                int last = Integer.MIN_VALUE / 2;
                boolean[] col = new boolean[h];
                for (int z = 0; z < h; z++) { if (rowDil[z * w + x]) last = z; if (z - last <= r) col[z] = true; }
                last = Integer.MAX_VALUE / 2;
                for (int z = h - 1; z >= 0; z--) { if (rowDil[z * w + x]) last = z; if (last - z <= r) col[z] = true; }
                for (int z = 0; z < h; z++) if (col[z]) area++;
            }
            p.villageArea = area;
            int fit = (int) Math.round(Math.sqrt(5.6 * area / Math.PI));   // 5.6, not 5: the wobbly rim and fields past it
            p.radius = Math.max((int) Math.round(p.coreRadius * 1.1), Math.min(p.radius, fit));
        }

        // ============================================================================================ terrain grid

        void loadGrid(int x0, int z0, int w, int h) {
            p.gx0 = x0;
            p.gz0 = z0;
            p.gw = w;
            p.gh = h;
            int n = w * h;
            p.ground = new short[n];
            p.waterY = new short[n];
            p.biome = new short[n];
            p.streetY = new short[n];
            p.owner = new short[n];
            p.kind = new byte[n];
            p.material = new byte[n];
            p.width = new byte[n];
            java.util.Arrays.fill(p.owner, (short) -1);
            int T = TerrainDiffusionConfig.tileSize();
            LocalTerrainProvider prov = LocalTerrainProvider.getInstance();
            for (int tz = Math.floorDiv(z0, T) * T; tz < z0 + h; tz += T)
                for (int tx = Math.floorDiv(x0, T) * T; tx < x0 + w; tx += T) {
                    LocalTerrainProvider.HeightmapData d = prov.fetchHeightmap(tz, tx, tz + T, tx + T);
                    for (int z = Math.max(z0, tz); z < Math.min(z0 + h, tz + T); z++)
                        for (int x = Math.max(x0, tx); x < Math.min(x0 + w, tx + T); x++) {
                            int lx = Math.min(d.width - 1, x - tx), lz = Math.min(d.height - 1, z - tz);
                            int i = (z - z0) * w + (x - x0);
                            int g = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]);
                            p.ground[i] = (short) g;
                            p.biome[i] = d.biomeIds[lz][lx];
                            short wv = d.water != null ? d.water[lz][lx] : LocalTerrainProvider.HeightmapData.NO_WATER;
                            if (wv != LocalTerrainProvider.HeightmapData.NO_WATER) {
                                int wy = HeightConverter.convertToMinecraftHeight(wv);
                                p.waterY[i] = wy > g ? (short) wy : SettlementPlan.NO_WATER;
                                if (wy > g) p.biome[i] = (short) (p.biome[i] | 0x4000);   // fresh-water flag
                            } else if (g < seaLevel) {
                                p.waterY[i] = (short) seaLevel;
                            } else {
                                p.waterY[i] = SettlementPlan.NO_WATER;
                            }
                        }
                }
        }

        boolean water(int x, int z) {
            return !p.inGrid(x, z) || p.waterY[p.idx(x, z)] != SettlementPlan.NO_WATER;
        }

        boolean fresh(int i) {
            return (p.biome[i] & 0x4000) != 0;
        }

        int ground(int x, int z) {
            x = Math.max(p.gx0, Math.min(p.gx0 + p.gw - 1, x));
            z = Math.max(p.gz0, Math.min(p.gz0 + p.gh - 1, z));
            return p.ground[p.idx(x, z)];
        }

        int groundAvg(double x, double z, int r) {
            int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
            int sum = 0, c = 0;
            for (int dz = -r; dz <= r; dz++)
                for (int dx = -r; dx <= r; dx++) {
                    sum += ground(xi + dx, zi + dz);
                    c++;
                }
            return Math.round((float) sum / c);
        }

        /** Two-pass chamfer distance (x2) to water and to fresh water. */
        void computeWaterDistances() {
            int n = p.gw * p.gh;
            distW = new short[n];
            distFresh = new short[n];
            for (int i = 0; i < n; i++) {
                boolean w = p.waterY[i] != SettlementPlan.NO_WATER;
                distW[i] = w ? 0 : Short.MAX_VALUE;
                distFresh[i] = w && fresh(i) ? 0 : Short.MAX_VALUE;
            }
            chamfer(distW);
            chamfer(distFresh);
        }

        void chamfer(short[] d) {
            int w = p.gw, h = p.gh;
            for (int z = 0; z < h; z++)
                for (int x = 0; x < w; x++) {
                    int i = z * w + x, v = d[i];
                    if (x > 0) v = Math.min(v, d[i - 1] + 2);
                    if (z > 0) {
                        v = Math.min(v, d[i - w] + 2);
                        if (x > 0) v = Math.min(v, d[i - w - 1] + 3);
                        if (x < w - 1) v = Math.min(v, d[i - w + 1] + 3);
                    }
                    d[i] = (short) Math.min(Short.MAX_VALUE, v);
                }
            for (int z = h - 1; z >= 0; z--)
                for (int x = w - 1; x >= 0; x--) {
                    int i = z * w + x, v = d[i];
                    if (x < w - 1) v = Math.min(v, d[i + 1] + 2);
                    if (z < h - 1) {
                        v = Math.min(v, d[i + w] + 2);
                        if (x < w - 1) v = Math.min(v, d[i + w + 1] + 3);
                        if (x > 0) v = Math.min(v, d[i + w - 1] + 3);
                    }
                    d[i] = (short) Math.min(Short.MAX_VALUE, v);
                }
        }

        double distWater(int x, int z) {
            return p.inGrid(x, z) ? distW[p.idx(x, z)] / 2.0 : 0;
        }

        /** 1 on flat ground, falling to 0 at a mean slope of 0.35 (rise over run) within r blocks. */
        float flatness(int x, int z, int r) {
            double sum = 0;
            int c = 0;
            for (int dz = -r; dz <= r; dz += 4)
                for (int dx = -r; dx <= r; dx += 4) {
                    if (dx * dx + dz * dz > r * r) continue;
                    int a = ground(x + dx, z + dz), b = ground(x + dx + 4, z + dz), d = ground(x + dx, z + dz + 4);
                    sum += Math.hypot(b - a, d - a) / 4.0;
                    if (water(x + dx, z + dz)) sum += 0.15;
                    c++;
                }
            double m = c == 0 ? 1 : sum / c;
            return 1f - SiteClimate.smooth((float) m, 0.06f, 0.35f);
        }

        /** Access to water: fresh water within 40-250 blocks, the coast for less; wells (0.3) only in humid country. */
        float waterScore(int x, int z, boolean dry) {
            int i = p.idx(x, z);
            double df = distFresh[i] / 2.0, dw = distW[i] / 2.0;
            // beyond the grid: what the grid shows is all we know (the core is what matters)
            float fresh = 1f - SiteClimate.smooth((float) df, 40f, 250f);
            float coast = 0.7f * (1f - SiteClimate.smooth((float) dw, 30f, 200f));
            float wells = dry ? 0.04f : 0.3f;
            float near = dw < 4 ? 0.6f : 1f;   // right at the water's edge: floods, banks
            return Math.max(wells, Math.max(fresh, coast)) * near;
        }

        float biomeScore(int x, int z) {
            int i = p.idx(x, z);
            TDBiome b = TDBiome.byId(p.biome[i] & 0x3FFF);
            if (b == null) return 0.5f;
            if (b.ocean) return 0f;
            TDBiome base = b.base();
            String path = base.path;
            if (path.contains("glacier") || path.contains("ice") || path.contains("scree") || path.contains("nunatak")
                    || path.contains("lava") || path.contains("dune") || path.contains("salt_flat") || path.contains("badlands")
                    || path.contains("beach") || path.contains("cliff") || path.contains("mudflat") || path.contains("slot_canyon"))
                return 0f;
            return switch (base.group) {
                case POLAR -> 0f;
                case DESERT -> fresh(i) || distFresh[i] < 2 * 80 ? 0.45f : 0.05f;
                case WETLAND -> distW[i] > 2 * 6 ? 0.35f : 0.1f;
                case TUNDRA -> 0.4f;
                case AZONAL -> 0.6f;
                case FOREST, TEMPERATE_RAINFOREST -> 0.8f;
                default -> 1f;
            };
        }

        void chooseFarming(TDBiome b) {
            float tw = p.warmMonth;
            FarmModel.Crop[] cs = {FarmModel.Crop.WHEAT, FarmModel.Crop.POTATO, FarmModel.Crop.CARROT,
                    FarmModel.Crop.BEETROOT, FarmModel.Crop.PUMPKIN, FarmModel.Crop.MELON};
            String[] keys = new String[cs.length];
            float[] w = new float[cs.length];
            for (int k = 0; k < cs.length; k++) {
                keys[k] = cs[k].key;
                float th = cs[k].thermal(tw - 2f);
                float wet = Math.min(1f, p.hi / Math.max(0.1f, cs[k].need));
                w[k] = th * (0.4f + 0.6f * wet) * (k >= 4 ? 0.35f : 1f) * (k == 0 ? 1.6f : 1f);
            }
            p.crops = keys;
            p.cropWeights = w;
            p.irrigate = p.hi < 0.6f;
            TDBiome.Group g = b == null ? TDBiome.Group.PLAINS : b.base().group;
            double r = rand();
            if (p.hi < 0.5f) p.boundaryStyle = r < 0.6 ? 2 : 3;                     // dry: walls and ditches
            else if (g == TDBiome.Group.FOREST || g == TDBiome.Group.TEMPERATE_RAINFOREST) p.boundaryStyle = r < 0.6 ? 1 : 0;
            else if (p.tAnn < 7f) p.boundaryStyle = r < 0.55 ? 2 : 1;               // cold uplands: dry-stone walls
            else p.boundaryStyle = r < 0.55 ? 0 : (r < 0.8 ? 1 : 3);                // lowland: hedges
        }

        // ============================================================================================ streets

        byte streetMaterial(boolean paved, int kind, int n) {
            boolean aridHot = p.hi < 0.45f && p.tAnn > 15f;
            boolean cold = p.tAnn < 6f;
            if (!paved) {
                if (aridHot) return SettlementPlan.COARSE;
                if (cold) return rand() < 0.5 ? SettlementPlan.GRAVEL : SettlementPlan.DIRT_PATH;
                return kind == SettlementPlan.LANE && rand() < 0.4 ? SettlementPlan.COARSE : SettlementPlan.DIRT_PATH;
            }
            if (aridHot) return p.palette.stone().equals("sandstone") ? SettlementPlan.SANDSTONE : SettlementPlan.PACKED_MUD;
            if (kind == SettlementPlan.MAIN && n >= 30 && rand() < 0.5) return SettlementPlan.STONE_BRICK;
            return rand() < 0.7 ? SettlementPlan.COBBLE : SettlementPlan.GRAVEL;
        }

        Street mainStreet(int n, boolean paved) {
            int cx = p.centreX, cz = p.centreZ;
            double best = Double.MAX_VALUE, bestH = 0;
            int L = p.coreRadius;
            double offset = rand() * Math.PI / 8;
            for (int k = 0; k < 16; k++) {
                double h = offset + k * Math.PI / 16;   // a line: h and h + pi
                double cost = 0;
                int crossings = 0;
                boolean inWater = false;
                int prev = ground(cx, cz);
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    prev = ground(cx, cz);
                    inWater = false;
                    for (int t = STEP; t <= L; t += STEP) {
                        int x = (int) Math.round(cx + sgn * t * Math.cos(h)), z = (int) Math.round(cz + sgn * t * Math.sin(h));
                        if (!p.inGrid(x, z)) { cost += 5; continue; }
                        int i = p.idx(x, z);
                        if (p.waterY[i] != SettlementPlan.NO_WATER) {
                            if (!fresh(i)) cost += 30;
                            else if (!inWater) { crossings++; cost += 12; }
                            inWater = true;
                            continue;
                        }
                        inWater = false;
                        int g = ground(x, z);
                        cost += Math.abs(g - prev) * 1.5 + Math.max(0, Math.abs(g - prev) - 1) * 4;
                        prev = g;
                        double dw = distW[i] / 2.0;
                        if (dw > 6 && dw < 30) cost -= 0.4;
                    }
                }
                if (crossings > 1) cost += 60 * (crossings - 1);
                cost *= 0.9 + 0.2 * rand();
                if (cost < best) { best = cost; bestH = h; }
            }
            float width = n >= 30 ? 7 : n >= 12 ? 6 : n >= 6 ? 5 : 4;
            byte mat = streetMaterial(paved, SettlementPlan.MAIN, n);
            double len = L * 1.05;
            Grown a = grow(cx, cz, bestH, len, 20, 1, true, -1), b = grow(cx, cz, bestH + Math.PI, len, 20, 1, true, -1);
            // join: b reversed, then a (without its first point)
            int na = a.xs.size(), nb = b.xs.size();
            if (na + nb - 1 < 3) return null;
            double[] xs = new double[na + nb - 1], zs = new double[na + nb - 1];
            boolean[] br = new boolean[na + nb - 2];
            for (int i = 0; i < nb; i++) {
                xs[i] = b.xs.get(nb - 1 - i);
                zs[i] = b.zs.get(nb - 1 - i);
            }
            for (int i = 0; i < nb - 1; i++) br[i] = b.bridge.get(nb - 2 - i);
            for (int i = 1; i < na; i++) {
                xs[nb - 1 + i] = a.xs.get(i);
                zs[nb - 1 + i] = a.zs.get(i);
                br[nb - 2 + i] = a.bridge.get(i - 1);
            }
            Street st = finish(SettlementPlan.MAIN, width, mat, paved, xs, zs, br, 1);
            if (st.length() < 16) return null;
            raster(st);
            p.streets.add(st);
            return st;
        }

        /** A street being grown. */
        final class Grown {
            final List<Double> xs = new ArrayList<>(), zs = new ArrayList<>();
            final List<Boolean> bridge = new ArrayList<>();
        }

        /**
         * Grows a street from (x, z) along {@code heading}: each 4-block step turns up to {@code maxTurn} degrees
         * towards the least climb; stops at water (a main street may bridge one river), steep ground, the core's edge
         * or another street (a junction).
         */
        Grown grow(double x, double z, double heading, double maxLen, double maxTurn, int maxRise, boolean bridges, int joinPad) {
            Grown g = new Grown();
            g.xs.add(x);
            g.zs.add(z);
            double len = 0, h = heading;
            boolean bridged = false;
            double limit = p.coreRadius * 1.1;
            while (len < maxLen) {
                double bestC = Double.MAX_VALUE, bh = 0, bx = 0, bz = 0;
                int g0 = groundAvg(x, z, 1);
                for (int k = -2; k <= 2; k++) {
                    double hh = h + Math.toRadians(maxTurn * k / 2.0);
                    double nx = x + STEP * Math.cos(hh), nz = z + STEP * Math.sin(hh);
                    int ix = (int) Math.floor(nx), iz = (int) Math.floor(nz);
                    if (!p.inGrid(ix - 4, iz - 4) || !p.inGrid(ix + 4, iz + 4)) continue;
                    if (Math.hypot(nx - p.centreX, nz - p.centreZ) > limit) continue;
                    if (water(ix, iz)) continue;
                    int rise = Math.abs(groundAvg(nx, nz, 1) - g0);
                    if (rise > maxRise + 2) continue;
                    double turn = Math.abs(hh - heading);
                    double c = rise * 3.0 + Math.abs(k) * 0.35 + turn * 1.2 + rand() * 0.4;
                    if (distWater(ix, iz) < 3) c += 2;
                    if (c < bestC) { bestC = c; bh = hh; bx = nx; bz = nz; }
                }
                if (bestC == Double.MAX_VALUE) {
                    if (bridges && !bridged) {
                        Grown span = bridge(x, z, h);
                        if (span != null) {
                            for (int i = 0; i < span.xs.size(); i++) {
                                g.xs.add(span.xs.get(i));
                                g.zs.add(span.zs.get(i));
                                g.bridge.add(true);
                            }
                            int last = span.xs.size() - 1;
                            x = span.xs.get(last);
                            z = span.zs.get(last);
                            len += STEP * span.xs.size();
                            bridged = true;
                            continue;
                        }
                    }
                    break;
                }
                g.xs.add(bx);
                g.zs.add(bz);
                g.bridge.add(false);
                len += STEP;
                x = bx;
                z = bz;
                h = bh;
                if (joinPad >= 0 && len > 8 && nearOtherStreet((int) Math.floor(x), (int) Math.floor(z), joinPad)) break;
            }
            return g;
        }

        /** A straight bridge over fresh water from (x, z) along h, landing on dry ground within 28 blocks. */
        Grown bridge(double x, double z, double h) {
            Grown g = new Grown();
            boolean wet = false;
            for (int t = STEP; t <= 28; t += STEP) {
                double nx = x + t * Math.cos(h), nz = z + t * Math.sin(h);
                int ix = (int) Math.floor(nx), iz = (int) Math.floor(nz);
                if (!p.inGrid(ix, iz)) return null;
                int i = p.idx(ix, iz);
                boolean w = p.waterY[i] != SettlementPlan.NO_WATER;
                // every column crossed must be fresh water or dry ground
                for (double u = t - STEP; u <= t; u += 1) {
                    int jx = (int) Math.floor(x + u * Math.cos(h)), jz = (int) Math.floor(z + u * Math.sin(h));
                    if (p.inGrid(jx, jz)) {
                        int j = p.idx(jx, jz);
                        if (p.waterY[j] != SettlementPlan.NO_WATER && !fresh(j)) return null;
                    }
                }
                g.xs.add(nx);
                g.zs.add(nz);
                if (w) wet = true;
                else if (wet && distWater(ix, iz) >= 2) return g;
            }
            return null;
        }

        boolean nearOtherStreet(int x, int z, int pad) {
            for (int dz = -pad; dz <= pad; dz++)
                for (int dx = -pad; dx <= pad; dx++) {
                    if (!p.inGrid(x + dx, z + dz)) continue;
                    byte k = p.kind[p.idx(x + dx, z + dz)];
                    if (k == SettlementPlan.STREET || k == SettlementPlan.SQUARE) return true;
                }
            return false;
        }

        /** Grades a polyline (walking level per vertex: smoothed ground, at most maxStep per vertex, bridges level). */
        Street finish(int kind, float width, byte mat, boolean paved, double[] xs, double[] zs, boolean[] br, int maxStep) {
            int n = xs.length;
            int[] y = new int[n];
            double[] raw = new double[n];
            for (int i = 0; i < n; i++) raw[i] = groundAvg(xs[i], zs[i], 1);
            // over water: the banks' level
            for (int i = 0; i < n; i++) {
                int ix = (int) Math.floor(xs[i]), iz = (int) Math.floor(zs[i]);
                if (water(ix, iz)) {
                    int wy = p.inGrid(ix, iz) ? p.waterY[p.idx(ix, iz)] : seaLevel;
                    raw[i] = Math.max(raw[i], wy + 2);
                }
            }
            for (int pass = 0; pass < 3; pass++) {
                double[] s2 = raw.clone();
                for (int i = 1; i < n - 1; i++) s2[i] = (raw[i - 1] + 2 * raw[i] + raw[i + 1]) / 4;
                raw = s2;
            }
            for (int i = 0; i < n; i++) y[i] = (int) Math.round(raw[i]);
            // bridge decks: level, 2 above the highest water they cross
            for (int i = 0; i < n - 1; i++) {
                if (br[i]) {
                    int ix = (int) Math.floor((xs[i] + xs[i + 1]) / 2), iz = (int) Math.floor((zs[i] + zs[i + 1]) / 2);
                    int wy = p.inGrid(ix, iz) && p.waterY[p.idx(ix, iz)] != SettlementPlan.NO_WATER ? p.waterY[p.idx(ix, iz)] : y[i] - 2;
                    y[i] = Math.max(y[i], wy + 2);
                    y[i + 1] = Math.max(y[i + 1], wy + 2);
                }
            }
            for (int i = 1; i < n; i++) y[i] = Math.max(y[i - 1] - maxStep, Math.min(y[i - 1] + maxStep, y[i]));
            for (int i = n - 2; i >= 0; i--) y[i] = Math.max(y[i + 1] - maxStep, Math.min(y[i + 1] + maxStep, y[i]));
            return new Street(kind, width, mat, paved, xs, zs, y, br);
        }

        /** Writes a street into the grid: cells within half its width of the centre line. */
        void raster(Street st) {
            double hw = st.width / 2.0;
            for (int i = 0; i < st.xs.length - 1; i++) {
                double ax = st.xs[i], az = st.zs[i], bx = st.xs[i + 1], bz = st.zs[i + 1];
                int x0 = (int) Math.floor(Math.min(ax, bx) - hw - 1), x1 = (int) Math.ceil(Math.max(ax, bx) + hw + 1);
                int z0 = (int) Math.floor(Math.min(az, bz) - hw - 1), z1 = (int) Math.ceil(Math.max(az, bz) + hw + 1);
                double dx = bx - ax, dz = bz - az, l2 = dx * dx + dz * dz;
                for (int z = z0; z <= z1; z++)
                    for (int x = x0; x <= x1; x++) {
                        if (!p.inGrid(x, z)) continue;
                        double px = x + 0.5 - ax, pz = z + 0.5 - az;
                        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, (px * dx + pz * dz) / l2));
                        double ex = px - t * dx, ez = pz - t * dz;
                        if (ex * ex + ez * ez > hw * hw) continue;
                        int k = p.idx(x, z);
                        boolean w = p.waterY[k] != SettlementPlan.NO_WATER;
                        if (w && !st.bridge[i]) continue;   // streets never fill water
                        byte cur = p.kind[k];
                        if (cur == SettlementPlan.SQUARE || cur == SettlementPlan.QUAY || cur == SettlementPlan.QUAY_EDGE) continue;
                        if (cur == SettlementPlan.STREET || cur == SettlementPlan.BRIDGE) {
                            if ((p.width[k] & 0xFF) >= st.width) continue;
                        } else if (cur != SettlementPlan.NONE) continue;
                        p.kind[k] = w ? SettlementPlan.BRIDGE : SettlementPlan.STREET;
                        p.streetY[k] = (short) Math.round(st.ys[i] + t * (st.ys[i + 1] - st.ys[i]));
                        p.material[k] = st.material;
                        p.width[k] = (byte) Math.round(st.width);
                        if (w) p.waterCellsBuilt += 0;   // a deck above the water, nothing in it
                    }
            }
        }

        int nearestVertex(Street st, double x, double z) {
            int best = 0;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < st.xs.length; i++) {
                double d = Math.hypot(st.xs[i] - x, st.zs[i] - z);
                if (d < bd) { bd = d; best = i; }
            }
            return best;
        }

        double headingAt(Street st, int i) {
            int a = Math.max(0, i - 1), b = Math.min(st.xs.length - 1, i + 1);
            return Math.atan2(st.zs[b] - st.zs[a], st.xs[b] - st.xs[a]);
        }

        int squareR;
        double squareX, squareZ;
        int squareY;

        void square(Street main, int n, boolean paved) {
            int v = nearestVertex(main, p.centreX, p.centreZ);
            squareX = main.xs[v];
            squareZ = main.zs[v];
            squareY = main.ys[v];
            squareR = Math.min(11, 4 + n / 7);
            byte mat = paved ? (p.hi < 0.45f && p.tAnn > 15f ? SettlementPlan.PACKED_MUD
                    : (n >= 25 ? SettlementPlan.STONE_BRICK : SettlementPlan.COBBLE)) : main.material;
            long sd = s.seed();
            for (int dz = -squareR - 2; dz <= squareR + 2; dz++)
                for (int dx = -squareR - 2; dx <= squareR + 2; dx++) {
                    int x = (int) Math.floor(squareX) + dx, z = (int) Math.floor(squareZ) + dz;
                    if (!p.inGrid(x, z)) continue;
                    double a = Math.atan2(dz, dx);
                    double rr = squareR * (1 + 0.15 * Math.sin(a * 3 + sd % 5) + 0.08 * Math.cos(a * 5));
                    if (dx * dx + dz * dz > rr * rr) continue;
                    int k = p.idx(x, z);
                    if (p.waterY[k] != SettlementPlan.NO_WATER) continue;
                    if (Math.abs(p.ground[k] - squareY) > 3) continue;
                    p.kind[k] = SettlementPlan.SQUARE;
                    p.streetY[k] = (short) squareY;
                    p.material[k] = mat;
                    p.width[k] = 20;
                }
        }

        final List<Street> branchable = new ArrayList<>();

        void arteries(Street main, int n, boolean paved) {
            branchable.add(main);
            int count = n < 6 ? 0 : Math.min(6, 1 + n / 9);
            int m = main.xs.length;
            List<Integer> used = new ArrayList<>();
            for (int a = 0; a < count * 3 && used.size() < count; a++) {
                int v = 2 + (int) (rand() * Math.max(1, m - 4));
                boolean close = false;
                for (int u : used) if (Math.abs(u - v) < 3) close = true;
                if (close) continue;
                if (squareR > 0 && Math.hypot(main.xs[v] - squareX, main.zs[v] - squareZ) < squareR - 1 && rand() < 0.5) {
                    // arteries may leave from the square
                }
                double side = (used.size() % 2 == 0 ? 1 : -1) * (rand() < 0.85 ? 1 : -1);
                double h = headingAt(main, v) + side * Math.toRadians(70 + 40 * rand());
                double len = p.coreRadius * (0.5 + 0.45 * rand());
                float w = rand() < 0.5 ? 3 : 4;
                double hw = main.width / 2.0 + 0.5;
                Grown g = grow(main.xs[v] + Math.cos(h) * hw, main.zs[v] + Math.sin(h) * hw, h, len, 30, 1, false, 2);
                if (g.xs.size() < 4) continue;
                boolean pv = paved && rand() < 0.5;
                Street st = finishFrom(SettlementPlan.ARTERY, w, streetMaterial(pv, SettlementPlan.ARTERY, n), pv, main, v, g, 1);
                raster(st);
                p.streets.add(st);
                branchable.add(st);
                used.add(v);
            }
        }

        void lanes(int n) {
            int count = n / 7;
            for (int a = 0, made = 0; a < count * 4 && made < count; a++) {
                Street from = branchable.get((int) (rand() * branchable.size()));
                int m = from.xs.length;
                if (m < 5) continue;
                int v = 1 + (int) (rand() * (m - 2));
                double h = headingAt(from, v) + (rand() < 0.5 ? 1 : -1) * Math.toRadians(60 + 60 * rand());
                double hw = from.width / 2.0 + 0.5;
                Grown g = grow(from.xs[v] + Math.cos(h) * hw, from.zs[v] + Math.sin(h) * hw, h, 12 + 30 * rand(), 40, 2, false, 2);
                if (g.xs.size() < 3) continue;
                float w = rand() < 0.5 ? 2 : 3;
                Street st = finishFrom(SettlementPlan.LANE, w, streetMaterial(false, SettlementPlan.LANE, n), false, from, v, g, 2);
                raster(st);
                p.streets.add(st);
                made++;
            }
        }

        /** A branch: its first vertex is the parent's vertex v (so the junction meets at the parent's level). */
        Street finishFrom(int kind, float w, byte mat, boolean paved, Street parent, int v, Grown g, int maxStep) {
            int n = g.xs.size() + 1;
            double[] xs = new double[n], zs = new double[n];
            boolean[] br = new boolean[n - 1];
            xs[0] = parent.xs[v];
            zs[0] = parent.zs[v];
            for (int i = 0; i < g.xs.size(); i++) {
                xs[i + 1] = g.xs.get(i);
                zs[i + 1] = g.zs.get(i);
            }
            Street st = finish(kind, w, mat, paved, xs, zs, br, maxStep);
            // pin the junction to the parent's level, then re-limit the climb from it
            st.ys[0] = parent.ys[v];
            for (int i = 1; i < n; i++) st.ys[i] = Math.max(st.ys[i - 1] - maxStep, Math.min(st.ys[i - 1] + maxStep, st.ys[i]));
            return st;
        }

        // ============================================================================================ quay

        void quay(int n) {
            if (p.coastSite == p.riverSite && !p.riverSite) {
                // neither: no water near the centre
                if (distW[p.idx(p.centreX, p.centreZ)] > 2 * p.coreRadius) return;
            }
            double chance = 0.25 + 0.55 * (n - 3) / 47.0;
            if (rand() >= chance) return;
            double lim = p.coreRadius * 0.95;
            // edge cells: dry, next to water that is wide enough to moor at, bank not too high above the water
            List<int[]> edge = new ArrayList<>();
            for (int z = p.gz0 + 1; z < p.gz0 + p.gh - 1; z++)
                for (int x = p.gx0 + 1; x < p.gx0 + p.gw - 1; x++) {
                    if (Math.hypot(x - p.centreX, z - p.centreZ) > lim) continue;
                    int k = p.idx(x, z);
                    if (p.waterY[k] != SettlementPlan.NO_WATER || p.kind[k] != SettlementPlan.NONE && p.kind[k] != SettlementPlan.STREET) continue;
                    int wy = Integer.MIN_VALUE;
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        int j = p.idx(x + d.getStepX(), z + d.getStepZ());
                        if (p.waterY[j] != SettlementPlan.NO_WATER) wy = Math.max(wy, p.waterY[j]);
                    }
                    if (wy == Integer.MIN_VALUE) continue;
                    if (p.ground[k] > wy + 4) continue;   // a high bank needs no quay
                    if (openWater(x, z) < 6) continue;      // a brook: too narrow to moor
                    edge.add(new int[]{x, z, wy});
                }
            if (edge.size() < 16) return;
            p.hasQuay = true;
            for (int[] e : edge) {
                int k = p.idx(e[0], e[1]);
                p.kind[k] = SettlementPlan.QUAY_EDGE;
                p.streetY[k] = (short) (e[2] + 2);
                p.material[k] = p.palette.wooded() ? SettlementPlan.PLANKS : SettlementPlan.STONE_BRICK;
                p.quayEdgeCells++;
            }
            // the deck behind the wall (2 more cells inland) at the wall's level; level follows the water along the bank
            List<int[]> deck = new ArrayList<>();
            for (int[] e : edge) {
                for (int dz = -2; dz <= 2; dz++)
                    for (int dx = -2; dx <= 2; dx++) {
                        int x = e[0] + dx, z = e[1] + dz;
                        if (!p.inGrid(x, z)) continue;
                        int k = p.idx(x, z);
                        if (p.waterY[k] != SettlementPlan.NO_WATER) continue;
                        if (p.kind[k] != SettlementPlan.NONE && p.kind[k] != SettlementPlan.STREET) continue;
                        if (distW[k] > 2 * 3) continue;
                        if (p.ground[k] > e[2] + 4) continue;
                        deck.add(new int[]{x, z, e[2] + 2});
                    }
            }
            for (int[] d : deck) {
                int k = p.idx(d[0], d[1]);
                if (p.kind[k] == SettlementPlan.QUAY_EDGE) continue;
                if (p.kind[k] == SettlementPlan.QUAY) { p.streetY[k] = (short) Math.max(p.streetY[k], d[2]); continue; }
                p.kind[k] = SettlementPlan.QUAY;
                p.streetY[k] = (short) Math.max(d[2], p.ground[k]);
                p.material[k] = p.palette.wooded() ? SettlementPlan.PLANKS : SettlementPlan.COBBLE;
            }
            // waterfront lane behind the deck
            byte wmat = p.palette.wooded() ? SettlementPlan.GRAVEL : SettlementPlan.COBBLE;
            for (int[] d : deck) {
                for (int dz = -2; dz <= 2; dz++)
                    for (int dx = -2; dx <= 2; dx++) {
                        int x = d[0] + dx, z = d[1] + dz;
                        if (!p.inGrid(x, z)) continue;
                        int k = p.idx(x, z);
                        if (p.kind[k] != SettlementPlan.NONE || p.waterY[k] != SettlementPlan.NO_WATER) continue;
                        double dw = distW[k] / 2.0;
                        if (dw < 3.5 || dw > 5.5) continue;
                        if (Math.abs(p.ground[k] - d[2]) > 3) continue;
                        p.kind[k] = SettlementPlan.STREET;
                        p.streetY[k] = (short) Math.max(p.ground[k], d[2]);
                        p.material[k] = wmat;
                        p.width[k] = 3;
                    }
            }
            // steps and mooring posts along the edge, jetties into the water
            int count = 0, jetties = 0, maxJ = 1 + n / 15;
            edge.sort(Comparator.comparingDouble(e -> Math.atan2(e[1] - p.centreZ, e[0] - p.centreX)));
            for (int[] e : edge) {
                count++;
                if (count % 8 == 3) p.props.add(new SettlementPlan.Prop(PropKind.MOORING_POST, e[0], e[1], e[2] + 2, 0));
                if (count % 21 == 10) p.props.add(new SettlementPlan.Prop(PropKind.STEPS, e[0], e[1], e[2] + 2, waterDir(e[0], e[1])));
                if (count % 29 == 17 && jetties < maxJ) {
                    int dir = waterDir(e[0], e[1]);
                    Direction d = Direction.from2DDataValue(dir);
                    int across = openWater(e[0], e[1]);
                    int len = Math.min(7, Math.max(0, across / 3));
                    if (len < 3) continue;
                    jetties++;
                    for (int t = 1; t <= len; t++) {
                        int x = e[0] + d.getStepX() * t, z = e[1] + d.getStepZ() * t;
                        if (!p.inGrid(x, z)) break;
                        int k = p.idx(x, z);
                        if (p.waterY[k] == SettlementPlan.NO_WATER) break;
                        p.kind[k] = SettlementPlan.JETTY;
                        p.streetY[k] = (short) (e[2] + 1);
                        p.material[k] = SettlementPlan.PLANKS;
                        p.jettyCells++;
                        if (t % 3 == 0) p.waterCellsBuilt++;   // the post standing in the water
                    }
                }
            }
        }

        /** Horizontal direction (2D data value) from a bank cell towards its water. */
        int waterDir(int x, int z) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int j = p.idx(x + d.getStepX(), z + d.getStepZ());
                if (p.inGrid(x + d.getStepX(), z + d.getStepZ()) && p.waterY[j] != SettlementPlan.NO_WATER) return d.get2DDataValue();
            }
            return 0;
        }

        /** Width of the water in front of a bank cell (blocks, up to 40). */
        int openWater(int x, int z) {
            Direction d = Direction.from2DDataValue(waterDir(x, z));
            int t = 1;
            for (; t <= 40; t++) {
                int xx = x + d.getStepX() * t, zz = z + d.getStepZ() * t;
                if (!p.inGrid(xx, zz)) break;
                if (p.waterY[p.idx(xx, zz)] == SettlementPlan.NO_WATER) break;
            }
            return t - 1;
        }

        // ============================================================================================ buildings

        /** A frontage slot: a point on a street edge with the outward normal. */
        record Slot(double x, double z, double nx, double nz, int y, int street, double dist) {
        }

        List<Slot> slots;

        void buildings(int n) {
            slots = new ArrayList<>();
            for (int si = 0; si < p.streets.size(); si++) {
                Street st = p.streets.get(si);
                double acc = 0;
                for (int i = 0; i < st.xs.length - 1; i++) {
                    if (st.bridge[i]) continue;
                    double dx = st.xs[i + 1] - st.xs[i], dz = st.zs[i + 1] - st.zs[i], l = Math.hypot(dx, dz);
                    if (l < 1e-6) continue;
                    for (double t = 0; t < l; t += 2) {
                        double x = st.xs[i] + dx * t / l, z = st.zs[i] + dz * t / l;
                        int y = (int) Math.round(st.ys[i] + (st.ys[i + 1] - st.ys[i]) * t / l);
                        double nx = -dz / l, nz = dx / l, hw = st.width / 2.0 + 0.6;
                        for (int side = -1; side <= 1; side += 2) {
                            double fx = x + side * nx * hw, fz = z + side * nz * hw;
                            slots.add(new Slot(fx, fz, side * nx, side * nz, y, si, Math.hypot(fx - p.centreX, fz - p.centreZ)));
                        }
                        acc += 2;
                    }
                }
            }
            // square frontage: the square's rim, facing in
            if (squareR > 0) {
                for (int a = 0; a < 48; a++) {
                    double ang = a * Math.PI * 2 / 48;
                    double fx = squareX + Math.cos(ang) * (squareR + 0.6), fz = squareZ + Math.sin(ang) * (squareR + 0.6);
                    slots.add(new Slot(fx, fz, Math.cos(ang), Math.sin(ang), squareY, -1, Math.hypot(fx - p.centreX, fz - p.centreZ)));
                }
            }
            // ---- the programme ------------------------------------------------------------------------------------
            List<BuildingType> special = new ArrayList<>();
            if (n >= 15) special.add(BuildingType.CHURCH); else if (n >= 7) special.add(BuildingType.CHAPEL);
            if (n >= 20) special.add(BuildingType.VILLAGE_HALL);
            if (n >= 10) special.add(BuildingType.TAVERN);
            if (n >= 8) special.add(BuildingType.SMITHY);
            if (n >= 10) special.add(nearFreshWater() ? BuildingType.WATERMILL : BuildingType.WINDMILL);
            if (n >= 14) special.add(BuildingType.BAKEHOUSE);
            if (n >= 6) special.add(BuildingType.GRANARY);
            if (n >= 9) special.add(BuildingType.BARN);
            if (n >= 12) special.add(BuildingType.STABLE);
            if (n >= 18) special.add(BuildingType.SMOKEHOUSE);
            if (n >= 22 && nearFreshWater()) special.add(BuildingType.TANNERY);
            if (n >= 16 && woodlandShare() > 0.04) special.add(BuildingType.WOODCUTTER_YARD);   // only with trees to fell
            if (n >= 25) special.add(BuildingType.KILN);
            for (int i = 0; i < n / 12; i++) special.add(BuildingType.COOP);
            for (int i = 0; i < n / 15; i++) special.add(BuildingType.ROOT_CELLAR);
            for (int i = 1; i < n / 16; i++) { special.add(BuildingType.BARN); special.add(BuildingType.GRANARY); }
            if (n >= 30) special.add(BuildingType.KILN);
            int placed = 0;
            for (BuildingType t : special) {
                if (placed >= n - 2) break;   // houses first in tiny places
                if (placeBest(t, n)) placed++;
                else if (t == BuildingType.WATERMILL && placeBest(BuildingType.WINDMILL, n)) placed++;   // no bank plot: a windmill
            }
            // street furniture on the square
            if (squareR > 0) {
                placeBest(BuildingType.WELL, n);
                int stalls = n >= 20 ? 2 + n / 12 : 0;
                for (int i = 0; i < stalls; i++) placeBest(BuildingType.MARKET_STALL, n);
            } else if (n >= 5) {
                placeBest(BuildingType.WELL, n);
            }
            // houses from the centre outwards, irregularly spaced
            List<Slot> order = new ArrayList<>(slots);
            order.sort(Comparator.comparingDouble(sl -> sl.dist * (0.85 + 0.3 * SettlementIndex.unit(SettlementIndex.mix(s.seed(), (long) (sl.x * 7), (long) (sl.z * 13))))));
            for (Slot sl : order) {
                if (placed >= n) break;
                if (sl.dist > p.coreRadius * 1.05) continue;
                double r = rand();
                BuildingType t = BuildingType.HOUSE;
                int v;
                if (n >= 15 && sl.dist < p.coreRadius * 0.45 && r < 0.35) { t = BuildingType.HOUSE_TALL; v = rand() < 0.5 ? 0 : 1; }
                else v = r < 0.4 ? 0 : r < 0.68 ? 1 : r < 0.85 ? 3 : 2;
                if (sl.dist > p.coreRadius * 0.8 && rand() < 0.15) { t = BuildingType.FARMHOUSE; v = 0; }
                boolean ok = tryPlace(t, v, sl, 1 + (int) (rand() * 3)) != null;
                while (!ok && v > 0) { v--; ok = tryPlace(t, v, sl, 1) != null; }
                if (ok) placed++;
            }
            p.placedBuildings = placed;
        }

        /** Share of the planned area in forest biomes (sampled). */
        double woodlandShare() {
            int all = 0, wood = 0;
            for (int i = 0; i < p.biome.length; i += 37) {
                TDBiome b = TDBiome.byId(p.biome[i] & 0x3FFF);
                if (b == null) continue;
                all++;
                if (b.base().group == TDBiome.Group.FOREST || b.base().group == TDBiome.Group.TEMPERATE_RAINFOREST) wood++;
            }
            return all == 0 ? 0 : wood / (double) all;
        }

        boolean nearFreshWater() {
            return distFresh[p.idx(p.centreX, p.centreZ)] < 2 * p.coreRadius;
        }

        /** Places one building of type t at its best slot by its siting rule. */
        boolean placeBest(BuildingType t, int n) {
            Slot best = null;
            double bs = -Double.MAX_VALUE;
            int bv = 0;
            int v0 = t.variants() > 1 && n >= 25 ? 1 : 0;
            for (Slot sl : slots) {
                double sc = siting(t, sl);
                if (sc == -Double.MAX_VALUE) continue;
                sc += rand() * 3;
                if (sc <= bs) continue;
                if (check(t, v0, sl) == null) continue;
                bs = sc;
                best = sl;
                bv = v0;
            }
            if (best == null && v0 > 0) {
                for (Slot sl : slots) {
                    double sc = siting(t, sl);
                    if (sc == -Double.MAX_VALUE) continue;
                    sc += rand() * 3;
                    if (sc <= bs || check(t, 0, sl) == null) continue;
                    bs = sc;
                    best = sl;
                    bv = 0;
                }
            }
            if (best == null) return false;
            return tryPlace(t, bv, best, 1 + (int) (rand() * 2)) != null;
        }

        /** Siting score of a slot for a type (higher is better), -MAX where not allowed. */
        double siting(BuildingType t, Slot sl) {
            double core = p.coreRadius, d = sl.dist;
            boolean main = sl.street == 0, square = sl.street == -1;
            switch (t.siting) {
                case SQUARE:
                    if (squareR > 0) return square ? 10 - Math.abs(d) * 0.1 : -Double.MAX_VALUE;
                    return main && d < core * 0.3 ? 5 - d * 0.2 : -Double.MAX_VALUE;
                case CENTRE:
                    if (square) return 12;
                    return d < core * 0.4 ? 8 - d * 0.15 + (main ? 2 : 0) : -Double.MAX_VALUE;
                case MAIN_STREET:
                    if (square) return 6;
                    return main ? 8 - Math.abs(d - core * 0.3) * 0.1 : (d < core * 0.6 ? 2 - d * 0.05 : -Double.MAX_VALUE);
                case NEAR_CENTRE:
                    return d < core * 0.55 ? 6 - d * 0.1 : -Double.MAX_VALUE;
                case EDGE:
                    return d > core * 0.5 ? d * 0.08 + (main ? -1 : 1) : -Double.MAX_VALUE;
                case EDGE_WOODLAND: {
                    if (d < core * 0.5) return -Double.MAX_VALUE;
                    int bx = (int) Math.floor(sl.x + sl.nx * 30), bz = (int) Math.floor(sl.z + sl.nz * 30);
                    TDBiome b = p.inGrid(bx, bz) ? TDBiome.byId(p.biome[p.idx(bx, bz)] & 0x3FFF) : null;
                    boolean wood = b != null && (b.base().group == TDBiome.Group.FOREST || b.base().group == TDBiome.Group.TEMPERATE_RAINFOREST);
                    return d * 0.08 + (wood ? 6 : 0);
                }
                case HIGH_EDGE:
                    return d > core * 0.5 ? (sl.y - p.centreY) * 0.8 + d * 0.03 : -Double.MAX_VALUE;
                case RIVER_BANK: {
                    // the back of the plot (away from the street) must reach fresh water
                    int bx = (int) Math.floor(sl.x + sl.nx * (t.depth(0) + 1)), bz = (int) Math.floor(sl.z + sl.nz * (t.depth(0) + 1));
                    if (!p.inGrid(bx, bz)) return -Double.MAX_VALUE;
                    int k = p.idx(bx, bz);
                    return distFresh[k] <= 2 * 2 ? 10 - d * 0.02 : -Double.MAX_VALUE;
                }
                case WATER_DOWNSTREAM: {
                    int bx = (int) Math.floor(sl.x + sl.nx * (t.depth(0) + 2)), bz = (int) Math.floor(sl.z + sl.nz * (t.depth(0) + 2));
                    if (!p.inGrid(bx, bz)) return -Double.MAX_VALUE;
                    int k = p.idx(bx, bz);
                    if (distFresh[k] > 2 * 10 || d < core * 0.4) return -Double.MAX_VALUE;
                    return d * 0.05 - sl.y * 0.5;   // lower = downstream
                }
                case SLOPE: {
                    int bx = (int) Math.floor(sl.x + sl.nx * (t.depth(0) + 1)), bz = (int) Math.floor(sl.z + sl.nz * (t.depth(0) + 1));
                    int rise = ground(bx, bz) - sl.y;
                    return rise >= 2 && rise <= 5 && d > core * 0.3 ? rise + d * 0.02 : -Double.MAX_VALUE;
                }
                default:
                    return d < core ? 5 - d * 0.05 : -Double.MAX_VALUE;
            }
        }

        /** Footprint of type t / variant v at a slot: {minX, minZ, sizeX, sizeZ, facing 2D value, groundY}, or null. */
        int[] check(BuildingType t, int v, Slot sl) {
            Direction facing = facingFor(-sl.nx, -sl.nz);
            int w = t.width(v), d = t.depth(v);
            int fx = (int) Math.floor(sl.x), fz = (int) Math.floor(sl.z);
            // set back from the street by 0-3 blocks until the footprint clears it (diagonal streets)
            for (int back = 0; back <= 3; back++) {
                int[] f = checkAt(t, v, sl, facing, w, d, fx, fz, back);
                if (f != null) return f;
            }
            return null;
        }

        int[] checkAt(BuildingType t, int v, Slot sl, Direction facing, int w, int d, int fx, int fz, int back) {
            int minX, minZ, sx, sz;
            switch (facing) {
                case NORTH -> { sx = w; sz = d; minX = fx - w / 2; minZ = fz + back; }
                case SOUTH -> { sx = w; sz = d; minX = fx - w / 2; minZ = fz - d + 1 - back; }
                case EAST -> { sx = d; sz = w; minX = fx - d + 1 - back; minZ = fz - w / 2; }
                default -> { sx = d; sz = w; minX = fx + back; minZ = fz - w / 2; }
            }
            if (!p.inGrid(minX - 1, minZ - 1) || !p.inGrid(minX + sx, minZ + sz)) return null;
            int gy = sl.y;
            int hi = Integer.MIN_VALUE, lo = Integer.MAX_VALUE;
            for (int z = minZ - 1; z <= minZ + sz; z++)
                for (int x = minX - 1; x <= minX + sx; x++) {
                    int k = p.idx(x, z);
                    boolean inside = x >= minX && x < minX + sx && z >= minZ && z < minZ + sz;
                    byte kd = p.kind[k];
                    if (inside) {
                        if (kd != SettlementPlan.NONE) return null;
                        if (p.waterY[k] != SettlementPlan.NO_WATER) return null;
                        if (t != BuildingType.WATERMILL && t != BuildingType.TANNERY && distW[k] < 2 * 2) return null;
                        hi = Math.max(hi, p.ground[k]);
                        lo = Math.min(lo, p.ground[k]);
                    } else if (kd == SettlementPlan.PLOT) {
                        return null;   // keep a gap between buildings
                    }
                }
            if (hi - gy > (t == BuildingType.ROOT_CELLAR ? 6 : 3)) return null;   // cut into the hill
            if (gy - lo > 4) return null;                                          // foundation too tall
            if (Math.hypot(minX + sx / 2.0 - p.centreX, minZ + sz / 2.0 - p.centreZ) > p.coreRadius * 1.15) return null;
            return new int[]{minX, minZ, sx, sz, facing.get2DDataValue(), gy};
        }

        BuildingSite tryPlace(BuildingType t, int v, Slot sl, int gap) {
            int[] f = check(t, v, sl);
            if (f == null) return null;
            Direction facing = Direction.from2DDataValue(f[4]);
            int w = t.width(v), d = t.depth(v);
            int bi = p.buildings.size();
            // terrain in the building's own frame
            BuildingSite tmp = new BuildingSite(t, v, f[0], f[1], facing, f[5], 0, p.palette, p.targetBuildings, (char) 0, new short[w * d]);
            short[] terr = new short[w * d];
            char waterSide = 0;
            for (int lz = 0; lz < d; lz++)
                for (int lx = 0; lx < w; lx++) {
                    int x = tmp.worldX(lx, lz), z = tmp.worldZ(lx, lz);
                    terr[lz * w + lx] = p.ground[p.idx(x, z)];
                }
            if (t.siting == BuildingType.Siting.RIVER_BANK || t.siting == BuildingType.Siting.WATER_DOWNSTREAM) waterSide = 'B';
            long seed = SettlementIndex.mix(s.seed(), bi, t.ordinal());
            BuildingSite site = new BuildingSite(t, v, f[0], f[1], facing, f[5], seed, p.palette, p.targetBuildings, waterSide, terr);
            p.buildings.add(site);
            for (int z = f[1]; z < f[1] + f[3]; z++)
                for (int x = f[0]; x < f[0] + f[2]; x++) {
                    int k = p.idx(x, z);
                    p.kind[k] = SettlementPlan.PLOT;
                    p.owner[k] = (short) bi;
                    p.streetY[k] = (short) f[5];
                }
            // side and front yards: a gap of 1-3 to the next plot, at the building's level
            for (int z = f[1] - gap; z < f[1] + f[3] + gap; z++)
                for (int x = f[0] - gap; x < f[0] + f[2] + gap; x++) {
                    if (!p.inGrid(x, z)) continue;
                    int k = p.idx(x, z);
                    if (p.kind[k] != SettlementPlan.NONE || p.waterY[k] != SettlementPlan.NO_WATER) continue;
                    p.kind[k] = SettlementPlan.YARD;
                    p.owner[k] = (short) bi;
                    p.streetY[k] = (short) f[5];
                }
            return site;
        }

        Direction facingFor(double dx, double dz) {
            if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? Direction.EAST : Direction.WEST;
            return dz > 0 ? Direction.SOUTH : Direction.NORTH;
        }

        // ============================================================================================ gardens, props

        void gardens() {
            for (int bi = 0; bi < p.buildings.size(); bi++) {
                BuildingSite b = p.buildings.get(bi);
                if (b.type() != BuildingType.HOUSE && b.type() != BuildingType.HOUSE_TALL && b.type() != BuildingType.FARMHOUSE
                        && b.type() != BuildingType.TAVERN) continue;
                int depth = 3 + (int) (rand() * 5);
                int w = b.width(), d = b.depth();
                List<int[]> cells = new ArrayList<>();
                for (int lz = d; lz < d + depth; lz++)
                    for (int lx = -1; lx <= w; lx++) {
                        int x = b.worldX(lx, lz), z = b.worldZ(lx, lz);
                        if (!p.inGrid(x, z)) continue;
                        int k = p.idx(x, z);
                        if (p.kind[k] != SettlementPlan.NONE && p.kind[k] != SettlementPlan.YARD) continue;
                        if (p.kind[k] == SettlementPlan.YARD && p.owner[k] != bi) continue;
                        if (p.waterY[k] != SettlementPlan.NO_WATER) continue;
                        if (Math.abs(p.ground[k] - b.groundY()) > 2) continue;
                        boolean rim = lz == d + depth - 1 || lx == -1 || lx == w;
                        cells.add(new int[]{x, z, rim ? 1 : 0});
                    }
                for (int[] c : cells) {
                    int k = p.idx(c[0], c[1]);
                    p.kind[k] = c[2] == 1 ? SettlementPlan.FENCE : SettlementPlan.GARDEN;
                    p.owner[k] = (short) bi;
                    p.streetY[k] = p.ground[k];
                }
            }
        }

        /** The world direction of a north-frame direction for a building facing {@code facing}. */
        Direction turnLocal(Direction facing, Direction local) {
            Direction d = local;
            int turns = switch (facing) { case EAST -> 1; case SOUTH -> 2; case WEST -> 3; default -> 0; };
            for (int i = 0; i < turns; i++) d = d.getClockWise();
            return d;
        }

        void props() {
            // lamps along the main street and arteries, alternating sides, every ~12-16 blocks
            for (int si = 0; si < p.streets.size(); si++) {
                Street st = p.streets.get(si);
                if (st.kind > SettlementPlan.ARTERY) continue;
                double acc = 6 * rand(), next = 8;
                int side = 1;
                for (int i = 0; i < st.xs.length - 1; i++) {
                    double l = Math.hypot(st.xs[i + 1] - st.xs[i], st.zs[i + 1] - st.zs[i]);
                    acc += l;
                    if (acc < next || st.bridge[i]) continue;
                    acc = 0;
                    next = 12 + 6 * rand();
                    double h = Math.atan2(st.zs[i + 1] - st.zs[i], st.xs[i + 1] - st.xs[i]);
                    double off = st.width / 2.0 + 0.2;
                    int x = (int) Math.floor(st.xs[i] - Math.sin(h) * off * side), z = (int) Math.floor(st.zs[i] + Math.cos(h) * off * side);
                    side = -side;
                    if (!p.inGrid(x, z)) continue;
                    int k = p.idx(x, z);
                    byte kd = p.kind[k];
                    if (kd != SettlementPlan.NONE && kd != SettlementPlan.YARD) continue;
                    if (p.waterY[k] != SettlementPlan.NO_WATER) continue;
                    p.props.add(new SettlementPlan.Prop(PropKind.LAMP, x, z, st.ys[i], 0));
                    p.kind[k] = SettlementPlan.YARD;
                    p.streetY[k] = (short) st.ys[i];
                }
            }
            // junction signposts: where a branch leaves its parent
            for (int si = 1; si < p.streets.size(); si++) {
                Street st = p.streets.get(si);
                if (st.kind > SettlementPlan.LANE || st.xs.length < 3 || rand() < 0.4) continue;
                double h = Math.atan2(st.zs[2] - st.zs[0], st.xs[2] - st.xs[0]);
                int x = (int) Math.floor(st.xs[1] + Math.cos(h + Math.PI / 2) * (st.width / 2 + 0.6));
                int z = (int) Math.floor(st.zs[1] + Math.sin(h + Math.PI / 2) * (st.width / 2 + 0.6));
                if (free(x, z)) {
                    p.props.add(new SettlementPlan.Prop(PropKind.SIGNPOST, x, z, st.ys[1], (int) Math.round(h / (Math.PI / 8)) & 15));
                    p.kind[p.idx(x, z)] = SettlementPlan.YARD;
                    p.streetY[p.idx(x, z)] = (short) st.ys[1];
                }
            }
            // the square: bell, benches, barrels, hay, carts, a trough
            if (squareR > 0) {
                int cx = (int) Math.floor(squareX), cz = (int) Math.floor(squareZ);
                p.props.add(new SettlementPlan.Prop(PropKind.BELL, cx, cz, squareY, (int) (rand() * 4)));
                int clutter = 4 + p.targetBuildings / 5;
                for (int i = 0; i < clutter; i++) {
                    double a = rand() * Math.PI * 2, r = squareR * (0.55 + 0.4 * rand());
                    int x = (int) Math.floor(squareX + Math.cos(a) * r), z = (int) Math.floor(squareZ + Math.sin(a) * r);
                    if (!p.inGrid(x, z) || p.kind[p.idx(x, z)] != SettlementPlan.SQUARE) continue;
                    PropKind[] ks = {PropKind.BARREL, PropKind.HAY, PropKind.BENCH, PropKind.CART, PropKind.TROUGH, PropKind.FLOWERS, PropKind.BARREL};
                    p.props.add(new SettlementPlan.Prop(ks[(int) (rand() * ks.length)], x, z, squareY, (int) (rand() * 4)));
                }
            } else {
                p.props.add(new SettlementPlan.Prop(PropKind.BELL, p.centreX, p.centreZ, p.centreY, (int) (rand() * 4)));
            }
            // yards: hay by barns and stables, barrels and carts by workshops, flowers and small trees by houses
            for (BuildingSite b : p.buildings) {
                int tries = 2;
                for (int i = 0; i < tries; i++) {
                    int lx = (int) (rand() * (b.width() + 2)) - 1, lz = rand() < 0.5 ? -1 : b.depth();
                    int x = b.worldX(lx, lz), z = b.worldZ(lx, lz);
                    if (!p.inGrid(x, z) || p.kind[p.idx(x, z)] != SettlementPlan.YARD) continue;
                    PropKind k = switch (b.type()) {
                        case BARN, STABLE, GRANARY -> rand() < 0.6 ? PropKind.HAY : PropKind.CART;
                        case SMITHY, TAVERN, BAKEHOUSE, SMOKEHOUSE, TANNERY, KILN -> rand() < 0.6 ? PropKind.BARREL : PropKind.CART;
                        case HOUSE, HOUSE_TALL, FARMHOUSE -> rand() < 0.55 ? PropKind.FLOWERS : rand() < 0.5 ? PropKind.SMALL_TREE : PropKind.BARREL;
                        default -> PropKind.BARREL;
                    };
                    p.props.add(new SettlementPlan.Prop(k, x, z, b.groundY(), (int) (rand() * 4)));
                }
            }
        }

        boolean free(int x, int z) {
            if (!p.inGrid(x, z)) return false;
            int k = p.idx(x, z);
            return p.kind[k] == SettlementPlan.NONE && p.waterY[k] == SettlementPlan.NO_WATER;
        }

        void exits() {
            for (Street st : p.streets) {
                if (st.kind > SettlementPlan.ARTERY) continue;
                int m = st.xs.length;
                if (m < 2) continue;
                if (st.kind == SettlementPlan.MAIN) {
                    addExit(st, 0, 1);
                    addExit(st, m - 1, m - 2);
                } else {
                    double d = Math.hypot(st.xs[m - 1] - p.centreX, st.zs[m - 1] - p.centreZ);
                    if (d > p.coreRadius * 0.7) addExit(st, m - 1, m - 2);
                }
            }
        }

        void addExit(Street st, int end, int prev) {
            double h = Math.atan2(st.zs[end] - st.zs[prev], st.xs[end] - st.xs[prev]);
            p.exits.add(new SettlementPlan.RoadExit((int) Math.floor(st.xs[end]), (int) Math.floor(st.zs[end]), st.ys[end], h,
                    st.width, st.kind));
        }

        void farmsteadsAndTracks(int n) {
            int count = n >= 12 ? 1 + n / 10 : n >= 6 ? 1 : 0;
            int T = TerrainDiffusionConfig.tileSize();
            for (int i = 0; i < count; i++) {
                double a = rand() * Math.PI * 2;
                double r = p.coreRadius * 1.25 + (p.radius * 0.85 - p.coreRadius * 1.25) * rand();
                int x = (int) Math.round(p.centreX + Math.cos(a) * r), z = (int) Math.round(p.centreZ + Math.sin(a) * r);
                // keep the cluster (~36 x 36) inside one terrain tile, so its ground comes from that tile alone
                int tx = Math.floorDiv(x, T) * T, tz = Math.floorDiv(z, T) * T;
                x = Math.max(tx + 22, Math.min(tx + T - 23, x));
                z = Math.max(tz + 22, Math.min(tz + T - 23, z));
                p.farmsteads.add(new SettlementPlan.Farmstead(x, z, i, SettlementIndex.mix(s.seed(), 101, i)));
                // a track from the nearest exit (else the centre)
                double sx = p.centreX, sz = p.centreZ, bd = Double.MAX_VALUE;
                for (SettlementPlan.RoadExit e : p.exits) {
                    double d = Math.hypot(e.x() - x, e.z() - z);
                    if (d < bd) { bd = d; sx = e.x(); sz = e.z(); }
                }
                p.tracks.add(wiggle(sx, sz, x, z, 2));
            }
            // field tracks: from each road exit outwards to the ring's edge
            for (SettlementPlan.RoadExit e : p.exits) {
                double len = p.radius - Math.hypot(e.x() - p.centreX, e.z() - p.centreZ);
                if (len < 30) continue;
                double h = e.heading() + (rand() - 0.5) * 0.6;
                p.tracks.add(wiggle(e.x(), e.z(), e.x() + Math.cos(h) * len, e.z() + Math.sin(h) * len, e.streetKind() == SettlementPlan.MAIN ? 3 : 2));
            }
        }

        SettlementPlan.Track wiggle(double x0, double z0, double x1, double z1, float w) {
            double len = Math.hypot(x1 - x0, z1 - z0);
            int m = Math.max(2, (int) (len / 12) + 1);
            double[] xs = new double[m], zs = new double[m];
            double nx = -(z1 - z0) / Math.max(1, len), nz = (x1 - x0) / Math.max(1, len);
            double off = 0;
            for (int i = 0; i < m; i++) {
                double t = i / (double) (m - 1);
                if (i > 0 && i < m - 1) off = Math.max(-10, Math.min(10, off + (rand() - 0.5) * 8));
                else off = 0;
                xs[i] = x0 + (x1 - x0) * t + nx * off;
                zs[i] = z0 + (z1 - z0) * t + nz * off;
            }
            return new SettlementPlan.Track(xs, zs, w);
        }
    }

    // ================================================================================================= farmsteads

    /** The buildings of a farmstead, from its own terrain tile (resolved once, the first time a chunk needs them). */
    static List<BuildingSite> farmstead(SettlementPlan p, SettlementPlan.Farmstead f) {
        return p.farmsteadSites.computeIfAbsent(f.index(), k -> resolveFarmstead(p, f));
    }

    private static List<BuildingSite> resolveFarmstead(SettlementPlan p, SettlementPlan.Farmstead f) {
        List<BuildingSite> out = new ArrayList<>();
        int T = TerrainDiffusionConfig.tileSize();
        int tx = Math.floorDiv(f.x(), T) * T, tz = Math.floorDiv(f.z(), T) * T;
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(tz, tx, tz + T, tx + T);
        int sea = HeightConverter.seaLevel();
        long r = f.seed();
        // farmhouse north of the yard facing south, barn east facing west, a third building west facing east
        BuildingType third = switch ((int) Math.floorMod(r, 3L)) { case 0 -> BuildingType.COOP; case 1 -> BuildingType.STABLE; default -> BuildingType.GRANARY; };
        Object[][] layout = {
                {BuildingType.FARMHOUSE, 0, -12, Direction.SOUTH},
                {BuildingType.BARN, 9, -3, Direction.WEST},
                {third, -9, -2, Direction.EAST}};
        int i = 0;
        for (Object[] l : layout) {
            BuildingType t = (BuildingType) l[0];
            int v = 0;
            Direction facing = (Direction) l[3];
            int w = t.width(v), dep = t.depth(v);
            int sx = facing.getAxis() == Direction.Axis.Z ? w : dep, sz = facing.getAxis() == Direction.Axis.Z ? dep : w;
            int minX = f.x() + (Integer) l[1] - sx / 2, minZ = f.z() + (Integer) l[2] - sz / 2;
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            boolean wet = false;
            int[] hs = new int[sx * sz];
            int c = 0;
            for (int z = minZ; z < minZ + sz; z++)
                for (int x = minX; x < minX + sx; x++) {
                    int lx = Math.max(0, Math.min(d.width - 1, x - tx)), lz = Math.max(0, Math.min(d.height - 1, z - tz));
                    int g = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]);
                    if (g < sea) wet = true;
                    if (d.water != null && d.water[lz][lx] != LocalTerrainProvider.HeightmapData.NO_WATER
                            && HeightConverter.convertToMinecraftHeight(d.water[lz][lx]) > g) wet = true;
                    lo = Math.min(lo, g);
                    hi = Math.max(hi, g);
                    hs[c++] = g;
                }
            java.util.Arrays.sort(hs);
            int gy = hs[hs.length / 2];
            i++;
            if (wet || hi - gy > 3 || gy - lo > 4) continue;
            BuildingSite tmp = new BuildingSite(t, v, minX, minZ, facing, gy, 0, p.palette, p.targetBuildings, (char) 0, new short[w * dep]);
            short[] terr = new short[w * dep];
            for (int lz = 0; lz < dep; lz++)
                for (int lx = 0; lx < w; lx++) {
                    int x = tmp.worldX(lx, lz), z = tmp.worldZ(lx, lz);
                    int ax = Math.max(0, Math.min(d.width - 1, x - tx)), az = Math.max(0, Math.min(d.height - 1, z - tz));
                    terr[lz * w + lx] = (short) HeightConverter.convertToMinecraftHeight(d.heightmap[az][ax]);
                }
            out.add(new BuildingSite(t, v, minX, minZ, facing, gy, SettlementIndex.mix(r, i, t.ordinal()), p.palette,
                    p.targetBuildings, (char) 0, terr));
        }
        return out;
    }
}
