package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a place lives by besides its fields, and who guards it. A trade is there because the ground feeds it: a mine where
 * the rock under the houses really holds ore, a quarry on a slope of hard rock, a brickworks in the soft ground beside a
 * river, a sawmill where a stream runs out of a wood, salt pans on a dry warm shore, racks of fish on a cold one. How many
 * a place has follows from its size; what smells or burns stands at its edge.
 */
public final class Trades {
    /** A trade or a camp as it was built. {@code size}: side of its ground in blocks; {@code worth}: 0 to 1, how well the place suits it. */
    public record Mark(BuildingType what, int x, int y, int z, int size, double worth) {
    }

    /** A guard's post: at a gate, a bridge, a quay or in the square, looking along {@code heading}. */
    public record Post(String at, double x, double y, double z, double heading) {
    }

    /** All that the plan says about trades and guards. {@code patrol}: a round over the main streets, {x, y, z} each. */
    public record Marks(List<Mark> marks, List<Post> posts, List<double[]> patrol) {
        static final Marks NONE = new Marks(List.of(), List.of(), List.of());
    }

    /** The rock under a column, replaceable for tools. */
    interface Rock {
        java.util.function.IntFunction<BlockState> column(int x, int z);
    }

    static volatile Rock rock = (x, z) -> new Geology.Column(x, z)::blockAt;

    /** What the ground may feed, in no order. */
    private static final BuildingType[] LAND = {BuildingType.QUARRY, BuildingType.MINE_ADIT, BuildingType.MINE_SHAFT, BuildingType.BRICKWORKS, BuildingType.POTTERY,
            BuildingType.CHARCOAL_BURNERS, BuildingType.SAWMILL, BuildingType.PEAT_CUTTING, BuildingType.SALT_PANS, BuildingType.FISH_RACKS};

    /** Whether a building stands out on the ground that feeds it instead of at a street. */
    static boolean outlying(BuildingType b) {
        return switch (b) {
            case QUARRY, MINE_ADIT, MINE_SHAFT, SMELTER, BRICKWORKS, POTTERY, CHARCOAL_BURNERS, SAWMILL, PEAT_CUTTING, SALT_PANS, FISH_RACKS, NET_SHED, WATCHTOWER, ARMY_CAMP -> true;
            default -> false;
        };
    }

    /** Whether its back stands in the water. */
    static boolean wet(BuildingType b) {
        return b == BuildingType.SAWMILL || b == BuildingType.SALT_PANS || b == BuildingType.FISH_RACKS || b == BuildingType.NET_SHED;
    }

    /** Whether it lives from the sea. */
    static boolean salt(BuildingType b) {
        return b == BuildingType.SALT_PANS || b == BuildingType.FISH_RACKS || b == BuildingType.NET_SHED;
    }

    private final SettlementPlan p;
    private final Terrain t;
    /** The way from the middle to where the houses of the founding size end. */
    private final double edge, m = 30.0 / SettlementIndex.scale();
    private final double[] wood;
    /** Where a mine stands, for its smelting house. */
    Plot mine;
    boolean metal;

    Trades(SettlementPlan p, Terrain t, double edge) {
        this.p = p;
        this.t = t;
        this.edge = edge;
        wood = woods(t);
    }

    /** The same on wider ground. */
    Trades on(Terrain wider) {
        Trades q = new Trades(p, wider, edge);
        q.mine = mine;
        q.metal = metal;
        return q;
    }

    interface WayTo {
        double at(double x, double z);
    }

    /** The trades this ground feeds, the best suited first. */
    List<BuildingType> choose(WayTo way) {
        double[] best = new double[LAND.length];
        int[] at = new int[2 * LAND.length];
        for (int z = t.z0 + 24; z < t.z0 + t.h - 24; z += 8)
            for (int x = t.x0 + 24; x < t.x0 + t.w - 24; x += 8) {
                double go = way.at(x + 0.5, z + 0.5);
                if (go > reach()) continue;
                for (int k = 0; k < LAND.length; k++) {
                    double v = worth(LAND[k], x, z, go);
                    if (v > best[k]) {
                        best[k] = v;
                        at[2 * k] = x;
                        at[2 * k + 1] = z;
                    }
                }
            }
        // whether there is ore is looked at once, where the mine would best be
        for (int k = 1; k <= 2; k++) if (best[k] > 0.3) best[k] *= Math.min(1, 1.6 * ore(at[2 * k], at[2 * k + 1]));
        if (best[1] > 0.3) best[2] = 0;   // a gallery is easier dug than a shaft
        if (best[3] >= best[4]) best[4] *= 0.8;
        List<Integer> order = new ArrayList<>();
        for (int k = 0; k < LAND.length; k++) if (best[k] > 0.3) order.add(k);
        order.sort(Comparator.<Integer>comparingDouble(k -> -best[k]).thenComparing(k -> k));
        List<BuildingType> out = new ArrayList<>();
        for (int k : order) out.add(LAND[k]);
        return out;
    }

    /** No trade stands further from the middle, along the way. */
    double reach() {
        return edge * 1.9 + 60;
    }

    /** 0 to 1: how well a spot suits a trade or a post; {@code go}: the way there from the middle. */
    double worth(BuildingType b, int x, int z, double go) {
        if (t.wet(x, z) || go > reach()) return 0;
        int i = t.i(x, z), r = 6, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int dz = -r; dz <= r; dz += r)
            for (int dx = -r; dx <= r; dx += r) {
                if (t.wet(x + dx, z + dz) && !wet(b)) return 0;
                // what stands in the water stands at its surface, however deep the bed lies
                int g = t.wet(x + dx, z + dz) ? t.wy[t.near(x + dx, z + dz)] : t.ground(x + dx, z + dz);
                lo = Math.min(lo, g);
                hi = Math.max(hi, g);
            }
        double slope = (hi - lo) / (2.0 * r), flat = Math.max(0, 1 - slope / 0.35), out = go < edge ? Math.max(0, 1 - (edge - go) / 12) : Math.max(0, 1 - (go - edge * 1.15) / (edge * 0.8 + 60));
        // (these count half blocks)
        double fresh = t.freshDistance()[i], sea = t.seaDistance()[i], stream = fresh > 80 ? 0 : 1 - fresh / 80.0;
        boolean soft = switch (b) {
            case QUARRY, MINE_ADIT, BRICKWORKS, POTTERY -> soft(x, z);
            default -> false;   // does not ask
        };
        TDBiome o = TDBiome.byId(t.biome[i] & 0x3FFF);
        String path = o == null ? "" : o.base().path;
        double w = wood[(z - t.z0) / 16 * ((t.w + 15) / 16) + (x - t.x0) / 16];
        return switch (b) {
            case QUARRY -> soft || slope < 0.2 ? 0 : out * Math.min(1, 0.35 + slope);
            case MINE_ADIT -> soft || slope < 0.25 ? 0 : out * Math.min(1, 0.4 + slope);
            case MINE_SHAFT -> 0.8 * out * flat;
            case SMELTER -> mine == null ? 0 : out * flat * Math.max(0, 1 - Math.abs(Math.hypot(x - mine.midX(), z - mine.midZ()) - 24) / 60);
            case BRICKWORKS -> soft || path.contains("floodplain") || path.contains("bottomland") ? out * flat * (0.4 + 0.6 * stream) : 0;
            case POTTERY -> soft || path.contains("floodplain") || path.contains("bottomland") ? out * flat * (0.5 + 0.4 * stream) : 0;
            case CHARCOAL_BURNERS -> w * flat * out;
            case SAWMILL -> fresh > 12 ? 0 : Math.min(1, 1.5 * w) * flat * (go < edge * 0.6 ? 0.3 : 1);
            case PEAT_CUTTING -> t.marsh != null && t.marsh[i] && p.tAnn < 13 ? flat * out : 0;
            case SALT_PANS -> sea < 16 && p.hi < 0.6 && p.warmMonth > 20 ? flat * (1 - 0.8 * p.hi) * (go < edge * 0.6 ? 0.3 : 1) : 0;
            case FISH_RACKS, NET_SHED -> sea < 16 ? flat * (b == BuildingType.NET_SHED || p.tAnn < 6 ? 1 : p.tAnn < 11 ? 0.6 : 0.25) : 0;
            case WATCHTOWER -> commanding(t, x, z) * Math.max(0, 1 - go / (edge * 2.2 + 50));
            case ARMY_CAMP -> go < edge * 0.7 ? 0 : flat * (0.4 + 0.6 * commanding(t, x, z)) * Math.max(0, 1 - go / (edge * 2.4 + 60));
            default -> 0;
        };
    }

    private int softX = Integer.MIN_VALUE, softZ;
    private boolean soft;

    /** Whether the rock is a soft sediment; kept for the last spot, where one trade after the other asks. */
    private boolean soft(int x, int z) {
        if (x != softX || z != softZ) {
            soft = RockCountry.around(x * m, z * m) == BiomeClassifier.Province.SOFT_SEDIMENT;
            softX = x;
            softZ = z;
        }
        return soft;
    }

    /**
     * 0 to 1: how much ore the rock holds within forty blocks below a spot, counted in sixteen of its columns. One block in
     * thirty is a rich place: the coal measures have more, scattered iron and copper a tenth of that.
     */
    double ore(int x, int z) {
        int n = 0, found = 0, metals = 0;
        for (int dz = -12; dz <= 12; dz += 8)
            for (int dx = -12; dx <= 12; dx += 8) {
                if (!t.in(x + dx, z + dz)) continue;
                java.util.function.IntFunction<BlockState> c = rock.column(x + dx, z + dz);
                for (int y = t.ground(x + dx, z + dz) - 5, k = 0; k < 40; k++, n++) {
                    BlockState q = c.apply(y - k);
                    if (q == null) continue;
                    if (q.is(Blocks.COAL_ORE) || q.is(Blocks.DEEPSLATE_COAL_ORE)) found++;
                    else if (q.is(Blocks.IRON_ORE) || q.is(Blocks.COPPER_ORE) || q.is(Blocks.GOLD_ORE) || q.is(Blocks.LAPIS_ORE) || q.is(Blocks.REDSTONE_ORE) || q.is(Blocks.EMERALD_ORE)
                            || q.is(Blocks.DEEPSLATE_IRON_ORE) || q.is(Blocks.DEEPSLATE_COPPER_ORE) || q.is(Blocks.DEEPSLATE_GOLD_ORE)) metals++;
                }
            }
        metal = metals * 3 > found;
        return n == 0 ? 0 : Math.min(1, 30.0 * (found + 2.0 * metals) / n);
    }

    /** Where guards stand and the round they walk, for places large enough to pay some. */
    static Marks guards(SettlementPlan p, List<Way> ways, Layout l, List<Mark> marks, int n, List<Post> quays) {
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
        // who watches a bridge by the landing watches the landing too
        for (Post q : quays) if (posts.stream().noneMatch(o -> Math.hypot(o.x - q.x, o.z - q.z) < 10)) posts.add(q);
        posts.replaceAll(q -> beside(q, l));
        return new Marks(marks, posts, round);
    }

    /** A post on the nearest column where somebody can stand: a gate's pillar or a fountain may be in the way. */
    private static Post beside(Post q, Layout l) {
        Terrain t = l.t;
        int x = (int) Math.floor(q.x), z = (int) Math.floor(q.z);
        double least = 1e9;
        Post best = q;
        for (int b = -4; b <= 4; b++)
            for (int a = -4; a <= 4; a++) {
                int nx = x + a, nz = z + b;
                double d = Math.hypot(a, b);
                if (d >= least || !t.in(nx, nz) || l.taken(nx, nz) || t.wet(nx, nz) && !l.walkable(nx, nz)) continue;
                byte k = l.at(nx, nz);
                if (!l.walkable(nx, nz) && k != Layout.NONE && k != Layout.VERGE) continue;
                double y = l.walkable(nx, nz) ? l.lv[t.i(nx, nz)] / 2.0 : t.ground(nx, nz);
                if (Math.abs(y - q.y) > 1.6) continue;
                least = d;
                best = d == 0 ? q : new Post(q.at, nx + 0.5, y, nz + 0.5, q.heading);
            }
        return best;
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
    static double commanding(Terrain t, int x, int z) {
        double sum = 0;
        for (int a = 0; a < 8; a++) sum += Math.max(-6, Math.min(12, t.ground(x, z) - t.ground((int) (x + Math.cos(a * Math.PI / 4) * 40), (int) (z + Math.sin(a * Math.PI / 4) * 40))));
        return Math.max(0, Math.min(1, sum / 8 / 7));
    }
}
