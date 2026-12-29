package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.AzonalBiomeToggles;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldReefs;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The atolls of a planet with plates ({@link WorldReefs}). {@link ReefRule} says which of its hotspot volcanoes carry one and how large its
 * ring is, {@link Atoll} what stands there. The map the terrain model is told and the ground use the same answer: on the map a volcano with
 * a ring lies as deep as it has sunk since its summit drowned, and the ground gets the reef on top. (A bank 30 m deep in its place would be as
 * wide as a cell of the map, 7.7 km, and the ring would stand in the middle of a second reef.) Every other drowned volcano stays the bank it was.
 *
 * <p>The ground is laid twice by one function of the place: on the 30 m ground, which rivers, biomes, the explorer and the far view
 * read, and at the end once more block by block, where the 30 m are too coarse for a beach or a groove. Inside the ring the reef's ground
 * takes the place of the terrain model's; outside the higher of the two stands. Several atolls at one place: the highest reef counts, whatever
 * their order.
 */
final class Reefs {
    private static final double PX = 30;
    private static final int CELL = WorldPlanet.CELL_PX;
    /** Out to {@link #OWN} metres outside a ring only its reef counts, from {@link #SHARED} on the ground of the terrain model as well. */
    private static final double OWN = 100, SHARED = 450;
    /** The foot of the slope runs out over the ground there: where both are less than {@link #SOFT} m apart they make one bend, up to a quarter of that above the higher one; nothing shallower than {@link #KEPT} m changes by it. */
    private static final double SOFT = 400, KEPT = 366;
    /** An islet's beach reaches up to this height (m); behind it an islet stands at least one whole block over the sea. That is a choice for the game: at 4 m a block its true 2 to 4 m would vanish. */
    private static final double BEACH = 0.75;
    /** Side of a piece of the 30 m ground that is kept, in pixels. */
    private static final int PIECE = 64;

    /** An atoll of the planet: its volcano's number, its middle in native pixels, and what it is made from ({@link Atoll.Volcano} with its middle at 0, 0). */
    record Site(int volcano, double row, double col, Atoll.Volcano shape, ReefRule.Fate fate, long seed, double waves, double strong, double tide) {
    }

    private record Piece(Site site, int i, int j) {
    }

    private static final Map<Site, Atoll> MADE = WorldCaches.kept(new LinkedHashMap<Site, Atoll>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Site, Atoll> e) {
            return size() > 64;
        }
    });
    private static final Map<Piece, float[]> PIECES = WorldCaches.kept(new LinkedHashMap<Piece, float[]>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Piece, float[]> e) {
            return size() > 256;
        }
    });

    private Reefs() {
    }

    // ------------------------------------------------------------------ which volcanoes

    /**
     * Works out a planet's atolls and lowers the volcanoes under them on the map the terrain model is told, if the world has
     * reefs; else the map is what it was. Called once for a planet, before anything is read from it.
     */
    static void prepare(PlanetMap map) {
        PlanetSeaFloor sea = map.orogeny == null ? null : map.orogeny.sea;
        map.atolls = List.of();
        if (sea == null) return;
        sea.ringed = null;
        if (!WorldReefs.atolls()) return;
        PlanetSeaFloor.Life[] lives = sea.lives();
        double[] coldest = new double[lives.length];
        Map<Integer, Integer> youngest = new HashMap<>();
        for (int i = 0; i < lives.length; i++) {
            if (lives[i] == null || lives[i].birth() <= 0) continue;
            coldest[i] = coldest(map, lives[i]);
            Integer y = youngest.get(lives[i].chain());
            if (y == null || lives[i].age() < lives[y].age()) youngest.put(lives[i].chain(), i);
        }
        float[] ringed = new float[lives.length];
        Arrays.fill(ringed, Float.NaN);
        List<Site> out = new ArrayList<>();
        for (int i = 0; i < lives.length; i++) {
            PlanetSeaFloor.Life v = lives[i];
            if (v == null || v.birth() <= 0 || v.age() < 0.05) continue;
            ReefRule.Fate f = ReefRule.of(v, coldest[youngest.get(v.chain())], coldest[i]);
            Site s = f.kind() == ReefRule.Kind.ATOLL ? site(map, i, v, f, coldest[i]) : null;
            if (s == null) continue;
            ringed[i] = (float) Math.max(30, f.under());
            out.add(s);
        }
        sea.ringed = ringed;
        map.atolls = List.copyOf(out);
    }

    private static double column(PlanetSeaFloor.Life v) {
        double c = v.lon() / 360 * PlanetMap.NC;
        return c - PlanetMap.NC * Math.floor(c / PlanetMap.NC);
    }

    /** The coldest month (degrees) of the water round a volcano: the year's mean less 1.414 standard deviations of the months. */
    private static double coldest(PlanetMap map, PlanetSeaFloor.Life v) {
        int c = (int) Math.round(column(v)), r = (int) Math.round(PlanetMap.rowOf(v.lat()));
        float[][][] e = map.sample(c, r, c + 1, r + 1);
        return e[1][0][0] - 1.414 * e[2][0][0] / 100;
    }

    /** Null where the volcano stands on a continent's slope, which the map does not show as deep sea floor. */
    private static Site site(PlanetMap map, int number, PlanetSeaFloor.Life v, ReefRule.Fate f, double coldest) {
        double col = column(v), row = PlanetMap.rowOf(v.lat());
        if (map.elevation(map.field(col, row)) > -2500) return null;
        double i = CELL * row + CELL / 2.0, j = CELL * col + CELL / 2.0;
        float[] waves = CoastEvolution.waveClimate((int) (row * CELL), true);
        double tide = 2 * BarrierIslands.tideAmplitude(BarrierIslands.noisePos((int) (row * CELL) + 0.5, (int) (col * CELL) + 0.5, true), map.seed());
        return new Site(number, i, j, new Atoll.Volcano(0, 0, 1000 * f.ring(), f.sunk(), f.sinks() / 1000, coldest, f.floor(), v.height(), 1000 * v.radius()), f,
                map.seed() * 31 + (long) Math.floor(col) * 1_000_003L + (long) Math.floor(row), waves[0], waves[1], tide);
    }

    /** The atolls that may reach into a window of native pixels, each with its middle's column on this turn round the planet. */
    private static List<Near> near(WorldPipeline p, double i1, double j1, double i2, double j2, double beyond) {
        List<Near> out = null;
        if (p.planet() == null || p.planet().atolls.isEmpty()) return List.of();
        for (Site s : p.planet().atolls) {
            double far = (3 * s.shape.ring() + beyond) / PX;   // (no ring is three times as long as it would be round)
            if (s.row < i1 - far || s.row > i2 + far) continue;
            int turn = (int) Math.ceil((j1 - far - s.col) / WorldPlanet.PERIOD_PX);
            if (s.col + (double) turn * WorldPlanet.PERIOD_PX > j2 + far) continue;
            if (out == null) out = new ArrayList<>(2);
            out.add(new Near(s, turn * WorldPlanet.PERIOD_PX));
        }
        return out == null ? List.of() : out;
    }

    private record Near(Site site, int turn) {
    }

    static Atoll atoll(Site s) {
        synchronized (MADE) {
            Atoll a = MADE.get(s);
            if (a != null) return a;
        }
        int world = WorldCaches.number();
        Atoll a = new Atoll(s.shape, s.seed, s.waves, s.strong, s.tide);
        return WorldCaches.putIfAbsent(MADE, s, a, world);
    }

    // ------------------------------------------------------------------ the 30 m ground

    /** Lays the reefs on the ground {@code flat} of native rows i1..i2 and columns j1..j2. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        List<Near> all = near(p, i1, j1, i2, j2, Atoll.REACH);
        if (all.isEmpty()) return flat;
        int W = j2 - j1, n = flat.length;
        float[] own = null, any = null, share = null;
        for (Near q : all) {
            Atoll a = null;
            for (int bi = Math.floorDiv(i1, PIECE); bi <= Math.floorDiv(i2 - 1, PIECE); bi++)
                for (int bj = Math.floorDiv(j1 - q.turn, PIECE); bj <= Math.floorDiv(j2 - 1 - q.turn, PIECE); bj++) {
                    int r0 = Math.max(i1, bi * PIECE), r1 = Math.min(i2, (bi + 1) * PIECE);
                    int c0 = Math.max(j1, bj * PIECE + q.turn), c1 = Math.min(j2, (bj + 1) * PIECE + q.turn);
                    // most of what is round an atoll lies outside its ring, and higher than its wall can be there
                    double di = Math.max(0, Math.max(bi * PIECE - q.site.row, q.site.row - (bi + 1) * PIECE));
                    double dj = Math.max(0, Math.max(bj * PIECE - q.site.col, q.site.col - (bj + 1) * PIECE)), away = Math.hypot(di, dj) * PX;
                    if (away > 3 * q.site.shape.ring() + Atoll.REACH) continue;
                    if (a == null) a = atoll(q.site);
                    double out = away - a.radius();
                    if (out > SHARED) {
                        double least = 1e9, most = a.most(out);
                        for (int r = r0; r < r1; r++) for (int c = c0; c < c1; c++) least = Math.min(least, flat[(r - i1) * W + c - j1]);
                        if (least >= most + SOFT) continue;
                    }
                    float[] piece = piece(q.site, a, bi, bj);
                    if (own == null) {
                        own = new float[n];
                        any = new float[n];
                        share = new float[n];
                        Arrays.fill(own, -1e9f);
                        Arrays.fill(any, -1e9f);
                        Arrays.fill(share, 1f);
                    }
                    for (int r = r0; r < r1; r++)
                        for (int c = c0; c < c1; c++) {
                            int k = (r - i1) * W + c - j1, o = 2 * ((r - bi * PIECE) * PIECE + c - q.turn - bj * PIECE);
                            float h = piece[o], t = piece[o + 1];
                            any[k] = Math.max(any[k], h);
                            if (t < 1f) {
                                own[k] = Math.max(own[k], h);
                                share[k] = Math.min(share[k], t);
                            }
                        }
                }
        }
        if (own != null) for (int k = 0; k < n; k++) flat[k] = ground(foot(flat[k], any[k]), own[k], any[k], share[k]);
        return flat;
    }

    /** The ground where the terrain model has {@code bed}: {@code own} the reefs that lie within {@link #SHARED} m, {@code any} all of them, {@code share} that of the model. */
    private static float ground(float bed, float own, float any, float share) {
        float both = Math.max(bed, any);
        return share >= 1f ? both : own + share * (both - own);
    }

    /** The ground there, raised where the slope runs out on it. */
    private static float foot(float bed, float any) {
        double top = Math.max(bed, any), soft = Math.min(SOFT, 2 * (-KEPT - top)), apart = Math.abs(bed - any);
        return apart >= soft ? bed : (float) (top + sq(1 - apart / soft) * soft / 4);
    }

    private static double sq(double a) {
        return a * a;
    }

    private static float share(double in) {
        return (float) Math.max(0, Math.min(1, (-in - OWN) / (SHARED - OWN)));
    }

    /** Height of the reef and the model's share, one after the other, on the pixels of a piece. */
    private static float[] piece(Site s, Atoll a, int bi, int bj) {
        Piece key = new Piece(s, bi, bj);
        synchronized (PIECES) {
            float[] v = PIECES.get(key);
            if (v != null) return v;
        }
        int world = WorldCaches.number();
        float[] v = new float[2 * PIECE * PIECE];
        for (int r = 0; r < PIECE; r++)
            for (int c = 0; c < PIECE; c++) {
                Atoll.Place at = a.place((bj * PIECE + c + 0.5 - s.col) * PX, (bi * PIECE + r + 0.5 - s.row) * PX);
                int o = 2 * (r * PIECE + c);
                v[o] = at == null ? -1e9f : (float) at.height();
                v[o + 1] = at == null ? 1f : share(at.in());
            }
        return WorldCaches.putIfAbsent(PIECES, key, v, world);
    }

    // ------------------------------------------------------------------ the blocks

    /** Whether a window of native pixels has anything of a reef near its ring. */
    static boolean touches(WorldPipeline p, double i1, double j1, double i2, double j2) {
        for (Near q : near(p, i1, j1, i2, j2, SHARED)) {
            double di = Math.max(0, Math.max(i1 - q.site.row, q.site.row - i2)), dj = Math.max(0, Math.max(j1 - q.turn - q.site.col, q.site.col + q.turn - j2));
            if (Math.hypot(di, dj) * PX < atoll(q.site).radius() + SHARED) return true;
        }
        return false;
    }

    /** Shore zones and biomes of the blocks of a tile that belong to a reef; {@code zones} is -1 where none does. */
    record Tile(short[] zones, short[] biomes) {
        /** The shore zones of the tile, with the reef's in place of the beaches'. */
        short[] over(short[] shore) {
            short[] out = shore == null ? new short[zones.length] : shore;
            for (int k = 0; k < out.length; k++) if (zones[k] != -1) out[k] = zones[k];
            return out;
        }

        void biomes(short[] ids) {
            for (int k = 0; k < ids.length; k++) if (biomes[k] != -1) ids[k] = biomes[k];
        }
    }

    /**
     * Lays the reefs once more block by block, on the tile and one block round it.
     *
     * @param ground (H + 2) x (W + 2) m over the sea, changed in place; @param climate as the biomes read it: (4, H, W)
     * @param lift whether an islet stands at least a whole block over the sea; not for the maps, which show its true height
     * @return null where there is none
     */
    static Tile blocks(WorldPipeline p, float[] ground, float[] climate, int i1, int j1, int H, int W, int scale, boolean lift) {
        double i0 = (i1 - 1.0) / scale, j0 = (j1 - 1.0) / scale;
        if (!touches(p, i0, j0, i0 + (H + 2.0) / scale, j0 + (W + 2.0) / scale)) return null;
        List<Near> all = near(p, i0, j0, i0 + (H + 2.0) / scale, j0 + (W + 2.0) / scale, SHARED);
        float block = (float) PX / scale, whole = (float) Math.ceil(block);
        short[] zones = new short[H * W], biomes = new short[H * W];
        Arrays.fill(zones, (short) -1);
        Arrays.fill(biomes, (short) -1);
        boolean found = false;
        for (int r = -1; r <= H; r++)
            for (int c = -1; c <= W; c++) {
                float own = -1e9f, share = 1f;
                Atoll.Place top = null;
                Atoll of = null;
                for (Near q : all) {
                    double z = ((i1 + r + 0.5) / scale - q.site.row) * PX, x = ((j1 + c + 0.5) / scale - q.turn - q.site.col) * PX;
                    Atoll a = atoll(q.site);
                    if (Math.hypot(x, z) > a.radius() + SHARED) continue;
                    Atoll.Place at = a.place(x, z);
                    if (at == null || at.in() <= -SHARED) continue;
                    if (top == null || at.height() > top.height()) {
                        top = at;
                        of = a;
                    }
                    own = Math.max(own, (float) at.height());
                    share = Math.min(share, share(at.in()));
                }
                if (top == null) continue;
                found = true;
                boolean land = top.part() == Atoll.Part.ISLET;
                int g = (r + 1) * (W + 2) + c + 1;
                float h = ground(ground[g], own, own, share);
                if (land && lift && h >= BEACH) h = Math.max(h, whole);
                ground[g] = h;
                if (r < 0 || c < 0 || r >= H || c >= W || share >= 1f) continue;
                int k = r * W + c;
                float t = climate[k], dry = climate[2 * H * W + k] / (20f * Math.max(t, 0f) + 140f);
                zones[k] = (short) zone(of, top, h, block, CoastStep.climateClass(t, dry));
                TDBiome b = biome(top.part(), h);
                if (b != null) biomes[k] = b.id();
            }
        return found ? new Tile(zones, biomes) : null;
    }

    /** The zone word ({@link CoastStep}) of a block of the reef: on an islet its climate and how many blocks the shore is away, under water the part of the reef, how open it is and its depth, on the flat how much of it is living coral. */
    private static int zone(Atoll a, Atoll.Place at, float h, float block, int climate) {
        if (at.part() == Atoll.Part.ISLET) {
            return CoastStep.ISLET | climate << 5 | (int) Math.max(0, Math.min(127, at.ashore() / block)) << CoastStep.DIST_SHIFT;
        }
        int zone = switch (at.part()) {
            case FRONT -> CoastStep.REEF_FRONT;
            case GROOVE -> CoastStep.REEF_GROOVE;
            case CREST -> CoastStep.REEF_CREST;
            case FLAT -> CoastStep.REEF_FLAT;
            case LEE -> CoastStep.REEF_LEE;
            case BACK -> CoastStep.REEF_BACK;
            case HEAD -> CoastStep.REEF_HEAD;
            case PASS, FLOOR -> CoastStep.REEF_FLOOR;
            default -> CoastStep.NONE;
        };
        long far = CoastStep.onFlat(zone) ? Math.round(100 * a.coral(at, block)) : (long) -h;
        return zone == CoastStep.NONE ? 0 : zone | (int) Math.min(3, 4 * at.open()) << 5 | (int) Math.max(0, Math.min(127, far)) << CoastStep.DIST_SHIFT;
    }

    private static TDBiome biome(Atoll.Part part, float h) {
        return switch (part) {
            case ISLET -> TDBiome.SANDY_BEACH;
            case FRONT, GROOVE, CREST, FLAT, LEE, BACK -> TDBiome.CORAL_REEF;
            case HEAD, PASS, FLOOR -> AzonalBiomeToggles.enabled(TDBiome.CORAL_LAGOON) ? TDBiome.CORAL_LAGOON : TDBiome.CORAL_REEF;
            case WALL -> null;
        };
    }
}
