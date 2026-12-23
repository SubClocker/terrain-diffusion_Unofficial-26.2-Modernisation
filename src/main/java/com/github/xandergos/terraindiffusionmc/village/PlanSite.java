package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.farming.FarmModel;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** First stage of a plan: the ground, the best centre on it, what is farmed there and which roads come in. */
abstract class PlanSite {
    /** Blocks the site may move from the nominal centre. */
    static final int SITE_SEARCH = 32;
    /** Planned ground beyond the core radius; the road network joins {@link RoadNetwork#JOINT} blocks beyond it. */
    static final int MARGIN = 58;

    /** A road coming in: where, how high, its heading inwards. */
    record Entry(double x, double z, double y, double in, RoadNetwork.Link link, int cls, double angle) {
    }

    final SettlementIndex.Settlement s;
    SettlementPlan p;
    Terrain t;
    Layout l;
    long rng;
    /** The ground beyond the founding plan's window, as it is when the place grows there; null: as it was generated. */
    Terrain.Source beyond;
    final List<Way> ways = new ArrayList<>();
    final List<Plot> plots = new ArrayList<>();
    final List<Entry> entries = new ArrayList<>();
    /** Fronts close up into rows; streets are paved; 0 poor to 1 rich. */
    boolean closed, paved;
    /** Whether people live round courts and yards rather than in houses along the street: on the steppe and in the savanna. */
    boolean courts;
    double wealth, damp;
    Paving.Stones stones;
    /** What streets, walls and bridges are built from. */
    Palette pal;
    /** The rectangle round the main square and its level ({@code qy} = MIN_VALUE: none); its shape is in {@link PlanMarket#plazas}. */
    int qx0, qz0, qw, qh, qy = Integer.MIN_VALUE;
    /** Waterfronts, the harbour's first. */
    final List<Quay> quays = new ArrayList<>();
    /** What the place is about, if the site choice said so. */
    Place place;

    PlanSite(SettlementIndex.Settlement s) {
        this.s = s;
        this.p = new SettlementPlan(s, false, null);
        this.rng = s.seed() ^ 0x3C6EF372FE94F82BL;
    }

    double rand() {
        rng = SettlementIndex.mix(rng, 17, 31);
        return SettlementIndex.unit(rng);
    }

    double dist(double x, double z) {
        return Math.hypot(x - p.centreX, z - p.centreZ);
    }

    // ============================================================================================ site

    /** Finds the best centre; true where no village can stand. */
    boolean site(boolean dry) {
        double best = -1;
        place = Place.source.of(s);
        int bx = s.x(), bz = s.z();
        float bFlat = 0, bWater = 0;
        for (int dz = -SITE_SEARCH; dz <= SITE_SEARCH; dz += 8)
            for (int dx = -SITE_SEARCH; dx <= SITE_SEARCH; dx += 8) {
                int x = s.x() + dx, z = s.z() + dz;
                if (t.wet(x, z)) continue;
                float flat = flatness(x, z, 24), water = waterScore(x, z, dry), bio = Math.max(frozen(x, z) ? 0f : 0.05f, biomeScore(x, z));
                double ds = t.seaDistance()[t.i(x, z)] / 2.0;
                double harbour = ds < 90 ? 1 + 0.35 * Math.exp(-(ds - 40) * (ds - 40) / 300) : 1;
                double sc = flat * water * bio * harbour * (1 - 0.15 * Math.hypot(dx, dz) / SITE_SEARCH) * (0.9 + 0.1 * rand());
                if (place != null) sc *= 1.3 / (1 + Math.pow(Math.max(0, Math.hypot(x - place.x(), z - place.z()) - 20) / 30, 2));
                if (sc > best) {
                    best = sc;
                    bx = x;
                    bz = z;
                    bFlat = flat;
                    bWater = water;
                }
            }
        // the site was found good before anything was planned; only where all of it is water, ice or lava nothing can stand
        boolean rejected = best <= 0;
        if (rejected) p = new SettlementPlan(s, true, String.format(java.util.Locale.ROOT, "site score %.2f (flat %.2f water %.2f)", Math.max(0, best), bFlat, bWater));
        p.centreX = bx;
        p.centreZ = bz;
        p.centreY = (int) Math.round(t.mean(bx, bz, 2));
        p.flatScore = bFlat;
        p.waterScore = bWater;
        p.siteScore = (float) best;
        return rejected;
    }

    float flatness(int x, int z, int r) {
        double sum = 0;
        int c = 0;
        for (int dz = -r; dz <= r; dz += 4)
            for (int dx = -r; dx <= r; dx += 4) {
                if (dx * dx + dz * dz > r * r) continue;
                int a = t.ground(x + dx, z + dz), b = t.ground(x + dx + 4, z + dz), d = t.ground(x + dx, z + dz + 4);
                sum += Math.hypot(b - a, d - a) / 4.0;
                if (t.wet(x + dx, z + dz)) sum += 0.12;
                c++;
            }
        return 1f - SiteClimate.smooth((float) (c == 0 ? 1 : sum / c), 0.1f, 0.5f);
    }

    double slope(int x, int z, int r) {
        double sum = 0;
        int c = 0;
        for (int dz = -r; dz <= r; dz += 6)
            for (int dx = -r; dx <= r; dx += 6) {
                if (t.wet(x + dx, z + dz)) continue;
                sum += Math.hypot(t.ground(x + dx + 6, z + dz) - t.ground(x + dx - 6, z + dz), t.ground(x + dx, z + dz + 6) - t.ground(x + dx, z + dz - 6)) / 12;
                c++;
            }
        return c == 0 ? 0 : sum / c;
    }

    /** Access to water: fresh water within 40-250 blocks, the coast for less; wells (0.3) only in humid country. */
    float waterScore(int x, int z, boolean dry) {
        int i = t.i(x, z);
        double df = t.freshDistance()[i] / 2.0, dw = t.waterDistance()[i] / 2.0;
        float fresh = 1f - SiteClimate.smooth((float) df, 40f, 250f);
        float coast = 0.8f * (1f - SiteClimate.smooth((float) dw, 50f, 200f));
        float wells = dry ? 0.04f : 0.3f;
        float near = dw < 8 ? 0.6f : 1f;   // right at the water's edge: floods, banks
        return Math.max(wells, Math.max(fresh, coast)) * near;
    }

    /** Ice or lava, on which nothing is ever built. */
    private boolean frozen(int x, int z) {
        TDBiome b = TDBiome.byId(t.biome[t.i(x, z)] & 0x3FFF);
        if (b == null) return false;
        String path = b.base().path;
        return b.ocean || path.contains("glacier") || path.contains("ice") || path.contains("nunatak") || path.contains("lava");
    }

    float biomeScore(int x, int z) {
        int i = t.i(x, z);
        TDBiome b = TDBiome.byId(t.biome[i] & 0x3FFF);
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
            case DESERT -> t.freshDistance()[i] < 2 * 80 ? 0.45f : 0.05f;
            case WETLAND -> t.waterDistance()[i] > 2 * 6 ? 0.35f : 0.1f;
            case TUNDRA -> s.livelihood() == Livelihood.FARMING ? 0.4f : 0.8f;
            case AZONAL -> 0.6f;
            case FOREST, TEMPERATE_RAINFOREST -> 0.8f;
            default -> 1f;
        };
    }

    void chooseFarming() {
        FarmModel.Crop[] cs = {FarmModel.Crop.WHEAT, FarmModel.Crop.POTATO, FarmModel.Crop.CARROT,
                FarmModel.Crop.BEETROOT, FarmModel.Crop.PUMPKIN, FarmModel.Crop.MELON};
        p.crops = new String[cs.length];
        p.cropWeights = new float[cs.length];
        for (int k = 0; k < cs.length; k++) {
            p.crops[k] = cs[k].key;
            float th = cs[k].thermal(p.warmMonth - 2f), wet = Math.min(1f, p.hi / Math.max(0.1f, cs[k].need));
            p.cropWeights[k] = th * (0.4f + 0.6f * wet) * (k >= 4 ? 0.35f : 1f) * (k == 0 ? 1.6f : 1f);
        }
        p.irrigate = p.hi < 0.6f;
        double r = rand();
        p.boundaryStyle = switch (pal.tradition()) {
            case COAST, INLAND, HIGHLAND, DESERT -> r < 0.7 ? 2 : r < 0.85 ? 1 : 0;
            case WET_HILLS -> r < 0.45 ? 2 : r < 0.75 ? 1 : 0;
            case STEPPE -> r < 0.5 ? 1 : 3;
            case BOREAL -> r < 0.7 ? 1 : 2;
            case NORTH_COAST -> r < 0.7 ? 2 : 3;
            default -> r < 0.5 ? 1 : r < 0.8 ? 0 : 3;
        };
    }

    void readEntries() {
        if (!RoadNetwork.enabled()) return;
        for (RoadNetwork.PlacedLink pl : RoadNetwork.linksOf(s)) {
            RoadNetwork.Joint j = RoadNetwork.joint(pl.l(), s);
            if (j == null || !t.in((int) Math.floor(j.x()), (int) Math.floor(j.z()))) continue;
            entries.add(new Entry(j.x(), j.z(), j.y(), j.heading() + Math.PI, pl.l(), pl.l().cls, Math.atan2(j.z() - p.centreZ, j.x() - p.centreX)));
        }
        entries.sort(Comparator.<Entry>comparingInt(e -> e.cls).thenComparingLong(e -> e.link.key));
    }
}
