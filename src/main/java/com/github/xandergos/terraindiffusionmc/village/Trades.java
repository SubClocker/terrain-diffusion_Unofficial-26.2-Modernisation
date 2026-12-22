package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What a place lives by besides its fields, and who guards it: marks in the plan for the workshops, pits, camps and posts
 * that others draw and man. A trade is there because the ground feeds it: a quarry where a slope of hard rock lies close
 * to a road, a clay pit in the soft ground beside a river, a sawmill where a stream runs out of a wood. How many a place
 * has follows from its size; the ones that smell or burn stand at its edge.
 *
 * <p>Nothing here changes a block. The ground of the marks is free when they are chosen.
 */
public final class Trades {
    public enum Kind {
        QUARRY, LIME_KILN, CLAY_PIT, SAWMILL, CHARCOAL, PEAT, SALT_PANS, FISHERY, GLASSWORKS,
        /** A house for travellers of rank, in the greatest places only. */
        HOTEL,
        /** Where soldiers may camp or a small fort may stand: over a bridge, a harbour or the road up a valley. */
        CAMP,
        /** A lookout. */
        WATCH
    }

    /**
     * @param size  side of the free ground around it, in blocks
     * @param worth 0 to 1, how well the place suits it
     */
    public record Mark(Kind kind, int x, int y, int z, int size, double worth) {
    }

    /** A guard's post: at a gate, a bridge, a quay or in the square, looking along {@code heading}. */
    public record Post(String at, double x, double y, double z, double heading) {
    }

    /** All that the plan says about trades and guards. {@code patrol}: a round over the main streets, {x, y, z} each. */
    public record Marks(List<Mark> marks, List<Post> posts, List<double[]> patrol) {
        static final Marks NONE = new Marks(List.of(), List.of(), List.of());
    }

    interface WayTo {
        double at(double x, double z);
    }

    private Trades() {
    }

    static List<Mark> choose(SettlementPlan p, Terrain t, int n, WayTo way) {
        int step = 8, r = 5;
        double m = 30.0 / SettlementIndex.scale(), edge = p.coreRadius * 0.9;
        // (these count half blocks)
        short[] fresh = t.freshDistance(), sea = t.seaDistance(), any = t.waterDistance();
        Mark[] best = new Mark[Kind.values().length];
        double[] wood = woods(t);
        for (int z = t.z0 + 12; z < t.z0 + t.h - 12; z += step)
            for (int x = t.x0 + 12; x < t.x0 + t.w - 12; x += step) {
                double go = way.at(x + 0.5, z + 0.5);
                if (go > edge * 2.4 + 60 || !free(p, t, x, z, r)) continue;
                int i = t.i(x, z), lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                for (int dz = -r; dz <= r; dz += r)
                    for (int dx = -r; dx <= r; dx += r) {
                        lo = Math.min(lo, t.ground(x + dx, z + dz));
                        hi = Math.max(hi, t.ground(x + dx, z + dz));
                    }
                double slope = (hi - lo) / (2.0 * r), flat = Math.max(0, 1 - slope / 0.35), out = go < edge ? 0 : Math.max(0, 1 - Math.abs(go - edge * 1.35) / (edge + 30));
                BiomeClassifier.Province rock = BiomeClassifier.province(x * m, z * m);
                boolean soft = rock == BiomeClassifier.Province.SOFT_SEDIMENT;
                TDBiome b = TDBiome.byId(t.biome[i] & 0x3FFF);
                String path = b == null ? "" : b.base().path;
                double w = wood[(z - t.z0) / 16 * ((t.w + 15) / 16) + (x - t.x0) / 16];
                double stream = fresh[i] < 8 || fresh[i] > 80 ? 0 : 1 - fresh[i] / 80.0;
                if (!soft && slope > 0.5) {
                    double v = out * Math.min(1, slope / 0.9);
                    take(best, Kind.QUARRY, x, z, t, 14, v);
                    if (rock == BiomeClassifier.Province.LIMESTONE) take(best, Kind.LIME_KILN, x, z, t, 9, v * 0.9);
                }
                if (soft || path.contains("floodplain") || path.contains("bottomland")) take(best, Kind.CLAY_PIT, x, z, t, 12, out * flat * (0.4 + 0.6 * stream));
                take(best, Kind.SAWMILL, x, z, t, 13, w * flat * stream * (go < edge * 0.6 ? 0 : 1));
                take(best, Kind.CHARCOAL, x, z, t, 11, w * w * flat * out);
                if (t.marsh != null && t.marsh[i] && p.tAnn < 13) take(best, Kind.PEAT, x, z, t, 14, flat * out);
                if (sea[i] < 120 && p.hi < 0.6 && p.warmMonth > 20 && lo <= t.wy[t.near(x, z)] + 6) take(best, Kind.SALT_PANS, x, z, t, 20, flat * flat * (1 - sea[i] / 120.0) * (1 - p.hi));
                if (p.hasQuay && sea[i] < 80) take(best, Kind.FISHERY, x, z, t, 11, flat * (1 - sea[i] / 80.0) * (go < edge * 1.3 ? 1 : 0.3));
                if (path.contains("beach") || path.contains("dune")) take(best, Kind.GLASSWORKS, x, z, t, 13, flat * out * w);
                if (n >= 45) take(best, Kind.HOTEL, x, z, t, 21, flat * Math.max(0, 1 - go / edge) * (any[i] < 120 ? 1 : 0.7));
                double high = commanding(t, x, z);
                take(best, Kind.WATCH, x, z, t, 9, high * Math.max(0, 1 - go / (edge * 2.2 + 50)));
                if (go > edge * 0.7) take(best, Kind.CAMP, x, z, t, 21, flat * (0.4 + 0.6 * high) * Math.max(0, 1 - go / (edge * 2.4 + 60)));
            }
        // how many trades a place of this size keeps, the best suited first
        List<Mark> out = new ArrayList<>();
        int most = n < 9 ? 1 : n < 16 ? 2 : n < 30 ? 3 : 5;
        List<Mark> all = new ArrayList<>();
        for (Mark q : best) if (q != null && q.kind.ordinal() < Kind.HOTEL.ordinal() && q.worth > 0.3) all.add(q);
        all.sort(Comparator.<Mark>comparingDouble(q -> -q.worth).thenComparing(Mark::kind));
        for (Mark q : all) if (out.size() < most && clear(out, q)) out.add(q);
        Mark h = best[Kind.HOTEL.ordinal()];
        if (h != null && h.worth > 0.2) out.add(h);
        // soldiers: rare, and only where there is something to hold
        double u = SettlementIndex.unit(SettlementIndex.mix(p.settlement.seed(), 0xCA3, 1));
        boolean hold = p.form == SettlementPlan.Form.BRIDGE || p.form == SettlementPlan.Form.PORT || p.form == SettlementPlan.Form.HILL;
        Mark c = best[Kind.CAMP.ordinal()], v = best[Kind.WATCH.ordinal()];
        if (c != null && c.worth > 0.35 && n >= 14 && u < (hold ? 0.3 : 0.08) && clear(out, c)) out.add(c);
        if (v != null && v.worth > 0.25 && n >= 12 && u < (hold ? 0.6 : 0.2) && clear(out, v)) out.add(v);
        return out;
    }

    /** Where guards stand and the round they walk, for places large enough to pay some. */
    static Marks guards(SettlementPlan p, List<Way> ways, Layout l, List<Mark> marks, int n) {
        List<Post> posts = new ArrayList<>();
        List<double[]> round = new ArrayList<>();
        if (n >= 9) for (Way w : ways) {
            if (w.rank != 0) continue;
            Route r = w.r;
            int first = w.link == null ? 0 : w.gate >= 0 && w.gate < r.n ? w.gate : w.begins > 0 && w.begins < r.length() ? r.nearestArc(w.begins) : 0;
            if (w.link != null && n >= 13) {
                double h = r.heading(first), off = r.halfAt(first) + 0.9;
                posts.add(new Post("gate", r.x[first] - Math.sin(h) * off, r.y[first], r.z[first] + Math.cos(h) * off, h + Math.PI));
            }
            for (Route.Span q : r.spans) if (q.length() > 8) posts.add(new Post("bridge", r.x[q.i0()], r.y[q.i0()], r.z[q.i0()], r.heading(q.i0())));
            List<double[]> way = new ArrayList<>();
            for (int i = first; i < r.n; i += 6) way.add(new double[]{r.x[i], r.y[i], r.z[i]});
            for (int i = way.size() - 1; i >= 0; i--) round.add(way.get(i));
            for (int i = 1; i < way.size(); i++) round.add(way.get(i));
        }
        if (n >= 20) posts.add(new Post("square", p.centreX + 0.5, l.y(p.centreX, p.centreZ), p.centreZ + 0.5, 0));
        return new Marks(marks, posts, round);
    }

    private static boolean clear(List<Mark> out, Mark q) {
        for (Mark o : out) if (Math.hypot(o.x - q.x, o.z - q.z) < (o.size + q.size) / 2.0 + 4) return false;
        return true;
    }

    private static void take(Mark[] best, Kind k, int x, int z, Terrain t, int size, double worth) {
        Mark o = best[k.ordinal()];
        if (worth > 0 && (o == null || worth > o.worth + 1e-9)) best[k.ordinal()] = new Mark(k, x, t.ground(x, z), z, size, worth);
    }

    private static boolean free(SettlementPlan p, Terrain t, int x, int z, int r) {
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) if (p.kindAt(x + dx, z + dz) != Layout.NONE || t.wet(x + dx, z + dz)) return false;
        return p.land.at(x, z) == null;
    }

    /** Share of woodland within about 60 blocks, per square of 16 blocks. */
    private static double[] woods(Terrain t) {
        int w = (t.w + 15) / 16, h = (t.h + 15) / 16;
        double[] a = new double[w * h];
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                TDBiome b = TDBiome.byId(t.biome[Math.min(t.h - 1, z * 16 + 8) * t.w + Math.min(t.w - 1, x * 16 + 8)] & 0x3FFF);
                String q = b == null ? "" : b.base().path;
                a[z * w + x] = b != null && (b.base().group == TDBiome.Group.FOREST || b.base().group == TDBiome.Group.TEMPERATE_RAINFOREST || q.contains("forest") || q.contains("taiga") || q.contains("woodland")) ? 1 : 0;
            }
        double[] s = new double[w * h];
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                double sum = 0;
                int c = 0;
                for (int dz = -4; dz <= 4; dz++)
                    for (int dx = -4; dx <= 4; dx++) if (x + dx >= 0 && z + dz >= 0 && x + dx < w && z + dz < h) {
                        sum += a[(z + dz) * w + x + dx];
                        c++;
                    }
                s[z * w + x] = sum / c;
            }
        return s;
    }

    /** 0 to 1: how far a place looks over the ground around. */
    private static double commanding(Terrain t, int x, int z) {
        double sum = 0;
        for (int a = 0; a < 8; a++) sum += Math.max(-6, Math.min(12, t.ground(x, z) - t.ground((int) (x + Math.cos(a * Math.PI / 4) * 40), (int) (z + Math.sin(a * Math.PI / 4) * 40))));
        return Math.max(0, Math.min(1, sum / 8 / 7));
    }
}
