package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.farming.FarmModel;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.LoggerFactory;

/**
 * Plans a settlement from its site's finished terrain (the same tiles the chunk generator makes the ground from, so the
 * plan matches the ground). The order follows Emilien, Bernhardt, Peytavie, Cani and Galin 2012 ("Procedural generation
 * of villages on arbitrary terrains", The Visual Computer 28): the settlement's kind and seed first, then roads and
 * parcels grown together out of what the ground, the water and the roads already there offer.
 *
 * <ol>
 *   <li><b>Site and form.</b> The best centre near the nominal one (flat, dry, near water, in a habitable biome); then a
 *   {@link Form} from the shore, the slope, the size and the building tradition.</li>
 *   <li><b>Core.</b> A level square or green on the flattest ground, or none; in ports a quay with a street
 *   straight down to it.</li>
 *   <li><b>Streets.</b> The roads of the network come in as least-cost paths ({@link Route}) that join what is already
 *   there; lanes branch off them a plot's depth apart and are joined at the back, so blocks form.</li>
 *   <li><b>Plots.</b> Fronts are laid along the streets from the centre outwards, close together where the tradition builds
 *   in rows and near the centre, with walls, gates and hedges in the gaps further out (street-oriented parcels, after
 *   Vanegas and others 2012, "Procedural generation of parcels in urban modeling").</li>
 *   <li><b>What stands in the streets</b>: gates and signs at the ends, fountain, trees, benches, lamps, carts, quay and
 *   boats; and the earth banks and retaining walls that join it all to the ground.</li>
 * </ol>
 */
public final class SettlementPlanner {
    private static final ConcurrentHashMap<Long, CompletableFuture<SettlementPlan>> CACHE = new ConcurrentHashMap<>();
    private static final int MAX_CACHE = 24;
    /** Blocks the site may move from the nominal centre. */
    private static final int SITE_SEARCH = 32;
    /** Planned ground beyond the core radius; the road network joins {@link RoadNetwork#JOINT} blocks beyond it. */
    private static final int MARGIN = 58;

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
            f = CACHE.putIfAbsent(s.id(), mine);
            if (f == null) {
                f = mine;
                if (CACHE.size() > MAX_CACHE) {
                    for (Long k : new ArrayList<>(CACHE.keySet())) {
                        if (CACHE.size() <= MAX_CACHE) break;
                        if (k != s.id() && CACHE.get(k) != null && CACHE.get(k).isDone()) CACHE.remove(k);
                    }
                }
                try {
                    mine.complete(new Run(s).run());
                } catch (Throwable t) {
                    LoggerFactory.getLogger(SettlementPlanner.class).warn("Planning the settlement at {}, {} failed", s.x(), s.z(), t);
                    mine.complete(new SettlementPlan(s, true, "planning failed: " + t));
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

    /** Bog and swamp by a terrain tile's biome id: roads there lie on logs. */
    static boolean marsh(short biome) {
        TDBiome b = TDBiome.byId(biome & 0x3FFF);
        if (b == null) return false;
        String q = b.base().path;
        return b.base().group == TDBiome.Group.WETLAND || q.contains("swamp") || q.contains("bog") || q.contains("marsh") || q.contains("fen") || q.contains("muskeg");
    }

    static Direction positive(Direction d) {
        return d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? d : d.getOpposite();
    }

    // =================================================================================================================

    /** A street of the plan. {@code rank} 0 main, 1 lane, 2 back lane or path. */
    private static final class Way {
        final int rank, owner;
        final Route r;
        final RoadNetwork.Link link;
        /** Arc at which the village begins when the way comes in from outside (samples run inwards), else 0. */
        double begins = 0;
        /** Junctions along it: arc and side. */
        final List<double[]> mouths = new ArrayList<>();
        /** Arc range and side of the plots along it. */
        final List<double[]> fronts = new ArrayList<>();

        Way(int rank, int owner, Route r, RoadNetwork.Link link) {
            this.rank = rank;
            this.owner = owner;
            this.r = r;
            this.link = link;
        }
    }

    /** Where the next plot along one side of a way may begin. */
    private static final class Cursor {
        /** Null for the sides of a square or quay. */
        final Way way;
        final Route line;
        /** Side of the line (1 right), and the way it walks along it. */
        final int side, step;
        final boolean square;
        int i;
        Plot last;
        /** Column after the last plot, and its front line. */
        int lastEnd, lastFront;
        Direction lastDir;

        Cursor(Way way, Route line, int side, int step, int i, boolean square) {
            this.way = way;
            this.line = line;
            this.side = side;
            this.step = step;
            this.i = i;
            this.square = square;
        }
    }

    /** Columns left between two fronts, to be closed by a wall or hedge. */
    private record Gap(int x, int z, Direction along, Direction out, int len, int y, double here, long seed) {
    }

    /** A road coming in: where, how high, its heading inwards. */
    private record Entry(double x, double z, double y, double in, RoadNetwork.Link link, int cls, double angle) {
    }

    // =================================================================================================================

    /** One planning run. */
    private static final class Run {
        final SettlementIndex.Settlement s;
        SettlementPlan p;
        Terrain t;
        Layout l;
        long rng;
        final List<Way> ways = new ArrayList<>();
        final List<Plot> plots = new ArrayList<>();
        final List<Gap> gaps = new ArrayList<>();
        final List<Entry> entries = new ArrayList<>();
        final List<BuildingType> todo = new ArrayList<>();
        /** Fronts close up into rows; streets are paved; 0 poor to 1 rich. */
        boolean closed, paved;
        double wealth, damp;
        Paving.Stones stones;
        /** The square: corner, size and level ({@code qy} = MIN_VALUE: none). */
        int qx0, qz0, qw, qh, qy = Integer.MIN_VALUE;
        /** The quay: direction to the water, level, extent along the shore, front line by offset. */
        Direction sea;
        int quayY, quayA0, quayA1, waterY, shoreDist, shoreCell;
        int[] quayFront;
        boolean[] quayOk;
        static final int QUAY_DEEP = 6;

        Run(SettlementIndex.Settlement s) {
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

        // ============================================================================================ the plan

        SettlementPlan run() {
            int half = s.coreRadius() + SITE_SEARCH + MARGIN;
            t = Terrain.box(s.x() - half, s.z() - half, 2 * half, 2 * half);
            l = new Layout(t);
            t.marsh = new boolean[t.w * t.h];
            for (int i = 0; i < t.marsh.length; i++) t.marsh[i] = marsh(t.biome[i]);
            float[] clim = SiteClimate.at(s.x() + 0.5, s.z() + 0.5, SettlementIndex.coarseBlocks());
            float tAnn = clim != null ? clim[1] : 10f, hi = clim != null ? clim[4] : 1f, warm = clim != null ? clim[1] + clim[2] : 18f;
            boolean rejected = site(hi < 0.4f);
            p.tAnn = tAnn;
            p.hi = hi;
            p.warmMonth = warm;
            damp = Math.max(0, Math.min(1, (hi - 0.4) / 0.9));
            int ci = t.i(p.centreX, p.centreZ);
            p.riverSite = t.freshDistance()[ci] < 2 * 60;
            p.coastSite = t.seaDistance()[ci] < 2 * 90;
            TDBiome biome = TDBiome.byId(t.biome[ci] & 0x3FFF);
            double m = 30.0 / SettlementIndex.scale();
            p.palette = Palette.of(biome, tAnn, warm, hi, (float) rand(), BiomeClassifier.province(p.centreX * m, p.centreZ * m), p.coastSite);
            stones = Paving.Stones.of(p.palette);
            l.sill = stones.settSlab();
            p.name = SettlementNames.of(s);
            chooseFarming();
            readEntries();
            if (rejected) {
                junction();
                return finish();
            }
            double grow = 0.8 + 0.4 * p.waterScore + (p.riverSite ? 0.15 : 0);
            int n = Math.max(3, Math.min(SettlementIndex.MAX_BUILDINGS, (int) Math.round(s.buildings() * grow)));
            p.targetBuildings = n;
            p.coreRadius = Math.min(s.coreRadius() + SITE_SEARCH, SettlementIndex.coreRadius(n));
            p.radius = (int) Math.round(p.coreRadius * Math.sqrt(5.0));
            Tradition tr = p.palette.tradition();
            wealth = Math.max(0, Math.min(1, 0.15 + n / 45.0 + 0.35 * (rand() - 0.4)));
            closed = tr == Tradition.COAST || tr == Tradition.INLAND || tr == Tradition.DESERT;
            paved = switch (tr) {
                case COAST, INLAND -> n >= 7 || rand() < 0.4;
                case STEPPE, SAVANNA, TROPICS, BOREAL -> n >= 24 && rand() < 0.4;
                default -> n >= 12 && rand() < 0.4 + 0.5 * wealth;
            };
            chooseForm(n, tr);
            core(n);
            streets(n);
            build(n, tr);
            furnish(n, tr);
            return finish();
        }

        SettlementPlan finish() {
            l.smooth(24);
            relay();
            Earthworks.run(l, p.palette, s.seed());
            l.emit();
            p.gx0 = t.x0;
            p.gz0 = t.z0;
            p.gw = t.w;
            p.gh = t.h;
            p.kind = l.kind;
            p.ground = t.g;
            p.work = l.o.bake();
            for (Plot q : plots) p.buildings.add(q.site(t, p.palette, Math.max(3, p.targetBuildings)));
            for (Way w : ways) {
                int k = Math.max(2, w.r.n / 3);
                double[] x = new double[k], z = new double[k], y = new double[k];
                for (int i = 0; i < k; i++) {
                    int j = i * (w.r.n - 1) / (k - 1);
                    x[i] = w.r.x[j];
                    z[i] = w.r.z[j];
                    y[i] = w.r.y[j];
                }
                p.streets.add(new SettlementPlan.Street(w.rank, x, z, y, w.link == null ? 0 : w.link.key));
            }
            if (!p.rejected) {
                // farmland is about four fifths of the footprint
                long built = 0;
                double far = 20;
                for (byte k : l.kind) if (k != Layout.NONE) built++;
                for (Plot q : plots) far = Math.max(far, dist(q.minX, q.minZ) + 12);
                p.radius = Math.max((int) Math.round(far * 1.15), Math.min(p.radius, (int) Math.round(Math.sqrt(8.5 * built / Math.PI))));
            }
            return p;
        }

        // ============================================================================================ site

        /** Finds the best centre; true where no village can stand. */
        boolean site(boolean dry) {
            double best = -1;
            int bx = s.x(), bz = s.z();
            float bFlat = 0, bWater = 0;
            for (int dz = -SITE_SEARCH; dz <= SITE_SEARCH; dz += 8)
                for (int dx = -SITE_SEARCH; dx <= SITE_SEARCH; dx += 8) {
                    int x = s.x() + dx, z = s.z() + dz;
                    if (t.wet(x, z)) continue;
                    float flat = flatness(x, z, 24), water = waterScore(x, z, dry), bio = biomeScore(x, z);
                    double ds = t.seaDistance()[t.i(x, z)] / 2.0;
                    double harbour = ds < 90 ? 1 + 0.35 * Math.exp(-(ds - 40) * (ds - 40) / 300) : 1;
                    double sc = flat * water * bio * harbour * (1 - 0.15 * Math.hypot(dx, dz) / SITE_SEARCH) * (0.9 + 0.1 * rand());
                    if (sc > best) {
                        best = sc;
                        bx = x;
                        bz = z;
                        bFlat = flat;
                        bWater = water;
                    }
                }
            boolean rejected = best < 0.12;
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
                case TUNDRA -> 0.4f;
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
            p.boundaryStyle = switch (p.palette.tradition()) {
                case COAST, INLAND, HIGHLAND, DESERT -> r < 0.7 ? 2 : r < 0.85 ? 1 : 0;
                case WET_HILLS -> r < 0.45 ? 2 : r < 0.75 ? 1 : 0;
                case STEPPE -> r < 0.5 ? 1 : 3;
                case BOREAL -> r < 0.7 ? 1 : 2;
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

        // ============================================================================================ form and core

        void chooseForm(int n, Tradition tr) {
            double u = rand(), sl = slope(p.centreX, p.centreZ, 42);
            if (n >= 6 && shore(n) && (t.sea[shoreCell] || rand() < 0.5)) {
                p.form = Form.PORT;
                return;
            }
            sea = null;
            if (n < 8) p.form = Form.HAMLET;
            else if (sl > 0.15) p.form = Form.HILL;
            else p.form = switch (tr) {
                case STEPPE, SAVANNA -> u < 0.6 ? Form.STREET : u < 0.85 ? Form.GREEN : Form.SQUARE;
                case BOREAL, TROPICS -> u < 0.45 ? Form.STREET : u < 0.75 ? Form.GREEN : Form.SQUARE;
                case WET_HILLS, HIGHLAND -> u < 0.4 ? Form.STREET : u < 0.55 ? Form.GREEN : Form.SQUARE;
                default -> u < (n < 14 ? 0.5 : 0.15) ? Form.STREET : Form.SQUARE;
            };
        }

        /** Looks for open water down one of the four axes, and draws the front of a quay along its shore in straight pieces. */
        boolean shore(int n) {
            shoreDist = 999;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int at = -1;
                for (int k = 6; k < 84; k++) {
                    int x = p.centreX + d.getStepX() * k, z = p.centreZ + d.getStepZ() * k;
                    if (!t.in(x + d.getStepX() * 16, z + d.getStepZ() * 16)) break;
                    if (!t.wet(x, z)) continue;
                    boolean open = true;
                    for (int q = 0; q <= 15 && open; q += 3) open = t.wet(x + d.getStepX() * q, z + d.getStepZ() * q);
                    if (open) at = k;
                    break;
                }
                if (at < 18 || at >= shoreDist) continue;
                shoreDist = at;
                sea = d;
                shoreCell = t.i(p.centreX + d.getStepX() * at, p.centreZ + d.getStepZ() * at);
            }
            if (sea == null) return false;
            waterY = t.wy[shoreCell];
            quayY = waterY + 1;
            int A = Math.min(46, 16 + n);
            int[] sh = new int[2 * A + 1];
            Arrays.fill(sh, -1);
            for (int a = -A; a <= A; a++)
                for (int k = Math.max(2, shoreDist - 26); k < shoreDist + 26; k++) {
                    if (!t.in(px(a, k + 8), pz(a, k + 8))) break;
                    if (t.wet(px(a, k), pz(a, k)) && t.wy[t.i(px(a, k), pz(a, k))] == waterY && t.wet(px(a, k + 4), pz(a, k + 4)) && t.wet(px(a, k + 8), pz(a, k + 8))) {
                        sh[a + A] = k;
                        break;
                    }
                }
            int a0 = 0, a1 = 0;
            while (a0 > -A && sh[a0 - 1 + A] > 0 && Math.abs(sh[a0 - 1 + A] - sh[a0 + A]) <= 4) a0--;
            while (a1 < A && sh[a1 + 1 + A] > 0 && Math.abs(sh[a1 + 1 + A] - sh[a1 + A]) <= 4) a1++;
            if (a1 - a0 < 14) return false;
            quayA0 = a0;
            quayA1 = a1;
            quayFront = new int[a1 - a0 + 1];
            quayOk = new boolean[a1 - a0 + 1];
            for (int a = a0; a <= a1; ) {
                int len = Math.min(a1 - a + 1, 9 + (int) (rand() * 9)), lo = 999, hi = 0;
                if (a1 - a + 1 - len < 6) len = a1 - a + 1;
                for (int k = 0; k < len; k++) {
                    lo = Math.min(lo, sh[a + k + A]);
                    hi = Math.max(hi, sh[a + k + A]);
                }
                for (int k = 0; k < len; k++) quayFront[a + k - a0] = Math.min(hi + 1, lo + 4);
                a += len;
            }
            return true;
        }

        /** World column {@code a} along the shore and {@code k} towards the water from the centre. */
        int px(int a, int k) {
            return p.centreX + sea.getStepX() * k + sea.getClockWise().getStepX() * a;
        }

        int pz(int a, int k) {
            return p.centreZ + sea.getStepZ() * k + sea.getClockWise().getStepZ() * a;
        }

        int frontAt(int a) {
            return quayFront[Math.max(0, Math.min(quayFront.length - 1, a - quayA0))];
        }

        boolean quayAt(int a) {
            return a >= quayA0 && a <= quayA1 && quayOk[a - quayA0];
        }

        /** Claims the quay: masonry in the water's edge, paved behind. */
        void quay() {
            p.hasQuay = true;
            BlockState stone = p.palette.rubble(), cope = p.palette.dressed();
            for (int a = quayA0; a <= quayA1; a++) {
                int f = frontAt(a);
                // no quay under a cliff or in deep water
                quayOk[a - quayA0] = Math.abs(t.ground(px(a, f - QUAY_DEEP), pz(a, f - QUAY_DEEP)) - quayY) <= 9 && t.ground(px(a, f), pz(a, f)) > waterY - 11;
            }
            for (int a = quayA0; a <= quayA1; a++) {
                if (!quayAt(a)) continue;
                int f = frontAt(a);
                for (int k = f - QUAY_DEEP + 1; k <= f; k++) {
                    int x = px(a, k), z = pz(a, k), i = t.i(x, z);
                    boolean edge = k == f || !quayAt(a - 1) || !quayAt(a + 1) || k > frontAt(a - 1) || k > frontAt(a + 1);
                    l.claim(x, z, edge ? Layout.QUAY_EDGE : Layout.QUAY, 2 * quayY, 0);
                    BlockState top = edge || Math.floorMod(a, 6) == 0 ? stones.flag() : Math.floorMod(a + (k & 1) * 3, 6) == 3 ? stones.other() : stones.sett();
                    if (t.wy[i] != Terrain.DRY || edge) {
                        for (int y = t.g[i] - 3; y < quayY - 1; y++) l.o.set(x, y, z, edge && y >= waterY - 1 ? cope : stone);
                        l.o.set(x, quayY - 1, z, top);
                        for (int y = quayY; y < Math.max(quayY + 4, t.g[i] + 1); y++) l.o.set(x, y, z, Overlay.AIR);
                    } else l.surface(x, z, top, null, stone);
                }
            }
        }

        /** The square or green: the flattest rectangle near the centre. */
        void core(int n) {
            if (p.form == Form.HAMLET || p.form == Form.STREET || p.form == Form.HILL && n < 14 || p.form == Form.PORT && n < 12) return;
            boolean green = p.form == Form.GREEN;
            int w = green ? 19 + n / 2 : n < 16 ? 15 : n < 28 ? 19 : 23, h = green ? 17 : p.form == Form.HILL || n < 16 ? 13 : n < 28 ? 16 : 19;
            double best = 1e9;
            for (int o = 0; o < 2; o++) {
                int sw = o == 0 ? w : h, sh = o == 0 ? h : w;
                int[] hs = new int[sw * sh];
                for (int dz = -16; dz <= 16; dz += 2)
                    next:
                    for (int dx = -16; dx <= 16; dx += 2) {
                        // in a port the street to the quay leaves from the middle of the square's side
                        if (sea != null && (sea.getAxis() == Direction.Axis.Z ? dx : dz) != 0) continue;
                        int x0 = p.centreX + dx - sw / 2, z0 = p.centreZ + dz - sh / 2, c = 0;
                        for (int z = z0 - 2; z < z0 + sh + 2; z++)
                            for (int x = x0 - 2; x < x0 + sw + 2; x++) {
                                if (!t.in(x, z) || t.wet(x, z)) continue next;
                                if (x >= x0 && z >= z0 && x < x0 + sw && z < z0 + sh) hs[c++] = t.ground(x, z);
                            }
                        Arrays.sort(hs);
                        int lo = hs[hs.length / 12], hi = hs[hs.length - 1 - hs.length / 12];
                        double cost = hi - lo + 0.06 * Math.hypot(dx, dz);
                        if (hi - lo > 7 || cost >= best) continue;
                        best = cost;
                        qx0 = x0;
                        qz0 = z0;
                        qw = sw;
                        qh = sh;
                        qy = hs[hs.length / 2];
                    }
            }
            if (!hasSquare()) {
                p.notes.add("no level ground for a square");
                return;
            }
            for (int z = qz0; z < qz0 + qh; z++)
                for (int x = qx0; x < qx0 + qw; x++) l.claim(x, z, Layout.SQUARE, 2 * qy, 0);
        }

        boolean hasSquare() {
            return qy != Integer.MIN_VALUE;
        }

        double midX() {
            return hasSquare() ? qx0 + qw / 2.0 : p.centreX + 0.5;
        }

        double midZ() {
            return hasSquare() ? qz0 + qh / 2.0 : p.centreZ + 0.5;
        }

        // ============================================================================================ streets

        Route.Params mainParams(int cls) {
            Route.Params q = new Route.Params();
            q.half = cls == RoadNetwork.PATH && !paved ? 1 : 2;
            q.grade = 0.16;
            q.gradeLimit = 0.5;
            q.offAxis = 0.35;
            q.slopeCost = 4;
            q.maxSpan = cls == RoadNetwork.TRUNK ? 72 : cls == RoadNetwork.ROAD ? 44 : 30;
            q.maxGap = 30;
            return q;
        }

        Route.Params laneParams() {
            Route.Params q = new Route.Params();
            q.half = 1;
            q.grade = 0.34;
            q.gradeLimit = 1.0;
            q.offAxis = 0.3;
            q.slopeCost = 2.5;
            q.turnCost = 3;
            q.maxSpan = 0;
            q.maxGap = 0;
            q.maxWork = 2.5;
            return q;
        }

        Paving.Style streetStyle(int rank, double half) {
            Tradition tr = p.palette.tradition();
            Paving.Kind k;
            if (paved && rank == 0) k = tr == Tradition.COAST || tr == Tradition.INLAND && (s.seed() & 1) == 0 ? Paving.Kind.ARCS
                    : closed || wealth > 0.6 ? Paving.Kind.COURSES : Paving.Kind.COBBLES;
            else if (paved) k = closed ? Paving.Kind.COURSES : wealth > 0.55 ? Paving.Kind.COBBLES : Paving.Kind.GRAVEL;
            else k = rank == 0 && half > 1 ? (wealth > 0.5 ? Paving.Kind.GRAVEL : Paving.Kind.EARTH) : Paving.Kind.TRAIL;
            boolean edging = k.ordinal() <= Paving.Kind.FLAGS.ordinal() && half >= 2;
            return new Paving.Style(k, half, edging, edging && tr != Tradition.COAST, 0.5, damp, stones, p.palette, s.seed());
        }

        /** The country road's own surface, as the road network has it at the joint. */
        Paving.Style roadStyle(RoadNetwork.Link k, double half) {
            return new Paving.Style(RoadWorks.kind(k, s.id() == k.a.id() ? 0 : k.length()), half, false, false, 0.6, damp, stones, p.palette, k.key);
        }

        float streetCost(int x, int z) {
            byte k = l.at(x, z);
            return k == Layout.NONE ? 0.25f : Layout.walk(k) ? 0f : Float.POSITIVE_INFINITY;
        }

        /**
         * Lays a street from a to b. {@code join}: it ends where it first meets a street (looked for from sample
         * {@code skip} on). Null if there is no way.
         */
        Way street(int rank, Route.Params q, double ax, double az, double ay, double adir, double bx, double bz, double by, double bdir,
                   boolean join, int skip, RoadNetwork.Link link, int cls) {
            Route r = Route.find(t, q, ax, az, adir, bx, bz, bdir, this::streetCost);
            if (r == null) return null;
            if (join)
                for (int i = skip; i < r.n - 1; i++) {
                    int x = (int) Math.floor(r.x[i]), z = (int) Math.floor(r.z[i]);
                    if (!l.walkable(x, z) || r.spanAt(i) != null) continue;
                    if (i < 4) return null;
                    by = l.lv[t.i(x, z)] / 2.0;
                    r = r.part(0, i + 1);
                    break;
                }
            r.grade(t, ay, by);
            int own = ways.size() + 1;
            for (Route.Span sp : r.spans) {
                Bridges.Job job = new Bridges.Job(p.palette, q.half >= 2 ? 5 : 3, cls == RoadNetwork.PATH && q.half < 2, cls == RoadNetwork.TRUNK, wealth,
                        SettlementIndex.mix(s.seed(), sp.cross(), sp.from()));
                p.bridges.add(Bridges.build(l, r, sp, job) + " " + sp.length());
            }
            Paving.way(l, r, streetStyle(rank, q.half), 0, r.n - 1, Layout.STREET, own);
            Way w = new Way(rank, own, r, link);
            ways.add(w);
            return w;
        }

        /** The point on the square's edge where a street from (x, z) arrives, and its heading there. */
        double[] mouth(double fromX, double fromZ) {
            double cx = midX(), cz = midZ(), dx = fromX - cx, dz = fromZ - cz;
            boolean ax = Math.abs(dx) * qh >= Math.abs(dz) * qw;
            double along = ax ? cz + Math.max(-qh / 2.0 + 3.5, Math.min(qh / 2.0 - 3.5, dz * 0.25 + (rand() - 0.5) * 4)) : cx + Math.max(-qw / 2.0 + 3.5, Math.min(qw / 2.0 - 3.5, dx * 0.25 + (rand() - 0.5) * 4));
            along = Math.floor(along) + 0.5;
            if (ax) return new double[]{dx > 0 ? qx0 + qw - 0.5 : qx0 + 0.5, along, dx > 0 ? Math.PI : 0};
            return new double[]{along, dz > 0 ? qz0 + qh - 0.5 : qz0 + 0.5, dz > 0 ? -Math.PI / 2 : Math.PI / 2};
        }

        double levelAt(double x, double z) {
            int i = t.near((int) Math.floor(x), (int) Math.floor(z));
            return Layout.walk(l.kind[i]) ? l.lv[i] / 2.0 : t.g[i];
        }

        void streets(int n) {
            double cx = midX(), cz = midZ();
            // ---- down to the water ----
            if (p.form == Form.PORT) {
                quay();
                double dir = Math.atan2(sea.getStepZ(), sea.getStepX()), gx = px(0, frontAt(0) - QUAY_DEEP + 1) + 0.5, gz = pz(0, frontAt(0) - QUAY_DEEP + 1) + 0.5;
                Route.Params q = mainParams(RoadNetwork.ROAD);
                q.half = 2;
                q.maxSpan = q.maxGap = 0;
                boolean ax = sea.getAxis() == Direction.Axis.X;
                double sx = !hasSquare() || !ax ? p.centreX + 0.5 : sea == Direction.EAST ? qx0 + qw - 0.5 : qx0 + 0.5;
                double sz = !hasSquare() || ax ? p.centreZ + 0.5 : sea == Direction.SOUTH ? qz0 + qh - 0.5 : qz0 + 0.5;
                if (street(0, q, sx, sz, hasSquare() ? qy : Double.NaN, dir, gx, gz, quayY, dir, false, 0, null, RoadNetwork.ROAD) == null) p.notes.add("no street to the quay");
            }
            // ---- the roads in ----
            List<Double> used = new ArrayList<>();
            for (Entry e : entries) {
                Route.Params q = mainParams(e.cls);
                double[] m = hasSquare() ? mouth(e.x, e.z) : new double[]{cx, cz, Double.NaN};
                Way w = street(0, q, e.x, e.z, e.y, e.in, m[0], m[1], hasSquare() ? qy : Double.NaN, m[2], hasSquare() || !ways.isEmpty(), 6, e.link, e.cls);
                if (w == null) p.notes.add("no way in from " + Math.round(e.x - cx) + "," + Math.round(e.z - cz));
                else used.add(e.angle);
            }
            // ---- a street through the place even where only one road or none comes in ----
            int want = p.form == Form.HAMLET ? 1 : 2;
            for (int k = 0; k < 5 && used.size() < want; k++) {
                double a = easiest(cx, cz, used);
                if (Double.isNaN(a)) break;
                used.add(a);
                double len = Math.min(p.coreRadius * 0.95 + 8, 62), ex = cx + Math.cos(a) * len, ez = cz + Math.sin(a) * len;
                Route.Params q = mainParams(RoadNetwork.PATH);
                q.maxSpan = n >= 14 ? 40 : 0;
                double[] m = hasSquare() ? mouth(ex, ez) : new double[]{cx, cz, Double.NaN};
                street(0, q, m[0], m[1], hasSquare() ? qy : ways.isEmpty() ? Double.NaN : levelAt(cx, cz), m[2] + Math.PI, ex, ez, Double.NaN, Double.NaN, false, 0, null, RoadNetwork.PATH);
            }
            lanes(n);
        }

        /** The easiest direction for a street out of the centre, well away from those in use. */
        double easiest(double cx, double cz, List<Double> used) {
            double best = 90, ba = Double.NaN;
            next:
            for (int k = 0; k < 16; k++) {
                double a = Route.ANGLE[k];
                for (double u : used) if (Math.abs(Math.IEEEremainder(a - u, 2 * Math.PI)) < 1.9) continue next;
                double c = ((k & 3) == 0 ? 0 : 3) + rand() * 3;
                int prev = p.centreY;
                for (int d = 8; d <= 56; d += 8) {
                    int x = (int) (cx + Math.cos(a) * d), z = (int) (cz + Math.sin(a) * d);
                    if (!t.in(x, z)) continue next;
                    if (t.wet(x, z)) c += t.sea[t.i(x, z)] ? 60 : 12;
                    else {
                        c += Math.abs(t.ground(x, z) - prev);
                        prev = t.ground(x, z);
                    }
                }
                if (c < best) {
                    best = c;
                    ba = a;
                }
            }
            return ba;
        }

        /** Lanes off the main streets, a plot's depth apart, joined at the back. */
        void lanes(int n) {
            double need = n * (closed ? 11 : 16), have = hasSquare() ? qw + qh : 0;
            for (Way w : ways) for (int i = 0; i < w.r.n; i++) if (dist(w.r.x[i], w.r.z[i]) < p.coreRadius * 0.9) have += 1.4;
            double deep = closed ? 34 : 40;
            List<double[]> ends = new ArrayList<>();   // x, z, level
            for (int round = 0; round < 40 && have < need; round++) {
                // the free stretch of street nearest to the centre
                Way bw = null;
                int bi = 0, bs = 0;
                double bd = p.coreRadius * 0.9;
                for (Way w : ways) {
                    if (w.rank > (round > 12 ? 1 : 0)) continue;
                    for (int i = 9; i < w.r.n - 9; i += 2) {
                        double d = dist(w.r.x[i], w.r.z[i]) + 7 * w.rank;
                        if (d >= bd || w.r.spanAt(i) != null) continue;
                        for (int sd = -1; sd <= 1; sd += 2) {
                            boolean near = false;
                            for (double[] m : w.mouths) if (Math.abs(m[0] - w.r.s[i]) < (m[1] == sd ? deep * 0.85 : 6)) near = true;
                            double h = w.r.heading(i) + sd * Math.PI / 2;
                            for (int k = 6; k <= 20 && !near; k += 2) near = !l.free((int) Math.floor(w.r.x[i] + Math.cos(h) * k), (int) Math.floor(w.r.z[i] + Math.sin(h) * k));
                            if (near) continue;
                            bd = d;
                            bw = w;
                            bi = i;
                            bs = sd;
                        }
                    }
                }
                if (bw == null) break;
                bw.mouths.add(new double[]{bw.r.s[bi], bs});
                double h = Math.round((bw.r.heading(bi) + bs * Math.PI / 2) / (Math.PI / 2)) * Math.PI / 2;   // square to the block grid
                double len = deep * (0.9 + 0.35 * rand()), a = h + (rand() - 0.5) * 0.5;
                double ex = bw.r.x[bi] + Math.cos(a) * len, ez = bw.r.z[bi] + Math.sin(a) * len;
                int xi = (int) Math.floor(ex), zi = (int) Math.floor(ez);
                if (!l.free(xi, zi) || t.waterDistance()[t.i(xi, zi)] < 8) continue;
                Way w = street(1, laneParams(), bw.r.x[bi], bw.r.z[bi], levelAt(bw.r.x[bi], bw.r.z[bi]), h, ex, ez, Double.NaN, Double.NaN, true, 7, null, RoadNetwork.PATH);
                if (w == null || w.r.length() < 14) continue;
                have += w.r.length() * 1.4;
                int e = w.r.n - 1;
                double[] me = {w.r.x[e], w.r.z[e], w.r.y[e]}, nb = null;
                double nd = 80;
                for (double[] o : ends) {
                    double d = Math.hypot(o[0] - me[0], o[1] - me[1]);
                    if (d > 16 && d < nd) {
                        nd = d;
                        nb = o;
                    }
                }
                if (nb != null && !l.walkable((int) Math.floor(me[0] + Math.cos(h) * 3), (int) Math.floor(me[1] + Math.sin(h) * 3))) {
                    Route.Params q = laneParams();
                    q.grade = 0.22;
                    Way back = street(2, q, me[0], me[1], me[2], Double.NaN, nb[0], nb[1], nb[2], Double.NaN, true, 5, null, RoadNetwork.PATH);
                    if (back != null) have += back.r.length() * 1.3;
                }
                ends.add(me);
            }
        }

        // ============================================================================================ buildings

        void build(int n, Tradition tr) {
            // ---- what the place has besides houses, in the order it gets its plots ----
            if (n >= 14) todo.add(BuildingType.CHURCH);
            else if (n >= 6) todo.add(BuildingType.CHAPEL);
            if (n >= 20) todo.add(BuildingType.VILLAGE_HALL);
            if (n >= 8) todo.add(BuildingType.TAVERN);
            if (n >= 7) todo.add(BuildingType.SMITHY);
            if (n >= 11) todo.add(BuildingType.BAKEHOUSE);
            int shops = closed ? (n - 9) / 4 : (n - 16) / 8;
            for (int i = 0; i < Math.min(7, shops); i++) todo.add(BuildingType.SHOP_HOUSE);
            if (n >= 26) todo.add(BuildingType.TAVERN);
            int farms = tr == Tradition.COAST && p.form == Form.PORT ? n / 16 : 1 + n / 9;
            BuildingType[] farm = {BuildingType.BARN, BuildingType.STABLE, BuildingType.GRANARY, BuildingType.HAY_BARN, BuildingType.CROFT, BuildingType.COOP, BuildingType.FARMHOUSE};
            int off = (int) (rand() * farm.length);
            for (int i = 0; i < farms; i++) todo.add(farm[(i + off) % farm.length]);
            if (n >= 16) todo.add(rand() < 0.5 ? BuildingType.KILN : BuildingType.WOODCUTTER_YARD);
            if (n >= 12 && p.palette.cold()) todo.add(BuildingType.SMOKEHOUSE);
            if (n >= 10 && rand() < 0.6) todo.add(BuildingType.WINDMILL);

            if (hasSquare() && n >= 18 && p.form != Form.GREEN) marketHall();
            if (p.form == Form.PORT) boatSheds(1 + n / 14);
            if (p.riverSite && n >= 6) {
                bankPlot(BuildingType.WATERMILL);
                if (n >= 9) bankPlot(BuildingType.WASH_HOUSE);
                if (n >= 20) bankPlot(BuildingType.TANNERY);
            }
            List<Cursor> cs = new ArrayList<>();
            if (hasSquare()) squareSides(cs);
            if (p.form == Form.PORT) quaySide(cs);
            for (Way w : ways) {
                int m = 0;
                for (int i = 1; i < w.r.n; i++) if (dist(w.r.x[i], w.r.z[i]) < dist(w.r.x[m], w.r.z[m])) m = i;
                for (int side = -1; side <= 1; side += 2) {
                    cs.add(new Cursor(w, w.r, side, 1, m, false));
                    if (m > 6) cs.add(new Cursor(w, w.r, side, -1, m - 1, false));
                }
            }
            double reach = p.coreRadius * 1.12;
            int placed = count();
            for (int tries = 0; placed < n && tries < 6000; tries++) {
                Cursor bc = null;
                double bk = reach;
                for (Cursor c : cs) {
                    if (c.i < 0 || c.i >= c.line.n) continue;
                    double k = dist(c.line.x[c.i], c.line.z[c.i]) + (c.way == null ? -14 : c.way.rank * 6);
                    if (k < bk) {
                        bk = k;
                        bc = c;
                    }
                }
                if (bc == null) break;
                if (front(bc, n, tr)) placed = count();
            }
            p.placedBuildings = placed;
            if (!todo.isEmpty()) p.notes.add("no place for " + todo);
        }

        int count() {
            int c = 0;
            for (Plot q : plots) if (q.type.counts()) c++;
            return c;
        }

        /** Enters a plot in the layout. */
        int add(Plot q) {
            q.seed = SettlementIndex.mix(s.seed(), q.minX, q.minZ);
            int id = plots.size();
            plots.add(q);
            for (int lz = 0; lz < q.d; lz++)
                for (int lx = 0; lx < q.w; lx++) l.claim(q.wx(lx, lz), q.wz(lx, lz), Layout.PLOT, 2 * q.gy, 1000 + id);
            return id;
        }

        /** Lines just inside the square along its sides, clockwise: outside is to the left. */
        void squareSides(List<Cursor> cs) {
            double x0 = qx0 + 1.5, x1 = qx0 + qw - 1.5, z0 = qz0 + 1.5, z1 = qz0 + qh - 1.5;
            double[][][] sides = {{{x0 - 1, z0}, {x1 + 1, z0}}, {{x1, z0 - 1}, {x1, z1 + 1}}, {{x1 + 1, z1}, {x0 - 1, z1}}, {{x0, z1 + 1}, {x0, z0 - 1}}};
            for (double[][] e : sides) {
                Route r = Route.through(t, laneParams(), e[0], e[1]);
                Arrays.fill(r.y, qy);
                cs.add(new Cursor(null, r, -1, 1, 0, true));
            }
        }

        /** Lines along the back of the quay, the land to their right. */
        void quaySide(List<Cursor> cs) {
            for (int a = quayA0; a <= quayA1; a++) {
                if (!quayAt(a)) continue;
                int e = a;
                while (quayAt(e + 1) && frontAt(e + 1) == frontAt(a)) e++;
                if (e - a >= 6) {
                    int f = frontAt(a) - QUAY_DEEP + 2;
                    Route r = Route.through(t, laneParams(), new double[]{px(a, f) + 0.5, pz(a, f) + 0.5}, new double[]{px(e, f) + 0.5, pz(e, f) + 0.5});
                    Arrays.fill(r.y, quayY);
                    cs.add(new Cursor(null, r, 1, 1, 0, false));
                }
                a = e;
            }
        }

        /** Tries to put a building at the cursor and moves it on. */
        boolean front(Cursor c, int n, Tradition tr) {
            double here = dist(c.line.x[c.i], c.line.z[c.i]) / p.coreRadius;
            boolean main = c.way == null || c.way.rank == 0;
            // what goes here: a public building that belongs here, else a house
            List<int[]> opts = new ArrayList<>();
            for (int k = 0; k < todo.size() && opts.size() < 3; k++) {
                BuildingType b = todo.get(k);
                boolean fits = switch (b.siting) {
                    case CENTRE, SQUARE -> hasSquare() ? c.square : here < 0.6 && main;
                    case MAIN_STREET -> main && here < 0.85;
                    case NEAR_CENTRE -> here < 0.6;
                    case EDGE, EDGE_WOODLAND, HIGH_EDGE, SLOPE -> here > 0.55 && c.way != null;
                    default -> c.way != null;
                };
                if (!fits) continue;
                int v = b == BuildingType.CHURCH ? (n >= 32 ? 1 : 0) : b == BuildingType.TAVERN ? (n >= 24 ? 1 : 0) : (int) (rand() * b.variants());
                opts.add(new int[]{b.ordinal(), v, k});
            }
            opts.add(house(here, n, tr));
            opts.add(new int[]{(closed ? BuildingType.ROW_HOUSE : BuildingType.COTTAGE).ordinal(), 0, -1});
            // how far from the last front: rows in the middle, room between houses further out
            double row = closed ? 1.15 - here : tr == Tradition.STEPPE || tr == Tradition.BOREAL ? 0.25 - 0.3 * here : 0.35 - 0.4 * here;
            int gap = c.last == null ? (c.way == null ? 0 : 1) : rand() < row ? 0 : closed ? 3 + (int) (rand() * 5) : 4 + (int) (rand() * (5 + 7 * here));
            for (int[] o : opts) {
                BuildingType b = BuildingType.values()[o[0]];
                int g = gap == 0 && c.last != null && !(b.joinable && c.last.type.joinable) ? 2 : gap, set = setback(b, here, tr);
                for (int slide = 0; slide < (o[2] >= 0 ? 3 : 1); slide++) {
                    if (!plot(c, b, o[1], g + slide * 2, set)) continue;
                    if (o[2] >= 0) todo.remove(o[2]);
                    return true;
                }
            }
            c.i += 2 * c.step;
            return false;
        }

        int setback(BuildingType b, double here, Tradition tr) {
            if (closed && here < 0.7 || b == BuildingType.SHOP_HOUSE || b == BuildingType.COURTYARD_HOUSE) return 0;
            if (b.farm() || !b.dwelling()) return 1;
            return (tr == Tradition.STEPPE ? 3 : 1) + (int) (rand() * 3);
        }

        /** A dwelling for this distance from the centre: {type, variant, -1}. */
        int[] house(double here, int n, Tradition tr) {
            double u = rand(), q = rand();
            BuildingType b = switch (tr) {
                case COAST -> here < 0.5 ? (u < 0.6 ? BuildingType.ROW_HOUSE : u < 0.75 ? BuildingType.HOUSE : u < 0.87 && n > 14 ? BuildingType.HOUSE_TALL : BuildingType.ROW_HOUSE)
                        : here < 0.8 ? (u < 0.4 ? BuildingType.HOUSE : u < 0.6 ? BuildingType.COURTYARD_HOUSE : u < 0.85 ? BuildingType.ROW_HOUSE : BuildingType.COTTAGE)
                        : u < 0.5 ? BuildingType.HOUSE : u < 0.85 ? BuildingType.COTTAGE : BuildingType.CROFT;
                case INLAND -> here < 0.5 ? (u < 0.42 ? BuildingType.ROW_HOUSE : u < 0.62 ? BuildingType.HOUSE : u < 0.82 && n > 12 ? BuildingType.HOUSE_TALL : BuildingType.COURTYARD_HOUSE)
                        : here < 0.8 ? (u < 0.45 ? BuildingType.HOUSE : u < 0.75 ? BuildingType.COURTYARD_HOUSE : BuildingType.ROW_HOUSE)
                        : u < 0.55 ? BuildingType.HOUSE : u < 0.8 ? BuildingType.COTTAGE : BuildingType.CROFT;
                case DESERT, SAVANNA -> here < 0.6 ? (u < 0.45 ? BuildingType.COURTYARD_HOUSE : u < 0.75 && tr == Tradition.DESERT ? BuildingType.ROW_HOUSE : BuildingType.HOUSE)
                        : u < 0.5 ? BuildingType.HOUSE : u < 0.75 ? BuildingType.COURTYARD_HOUSE : BuildingType.COTTAGE;
                case HIGHLAND -> u < 0.14 && n >= 6 ? BuildingType.TOWER_HOUSE : u < 0.62 ? BuildingType.HOUSE : u < 0.75 && here < 0.4 ? BuildingType.HOUSE_TALL : BuildingType.COTTAGE;
                case STEPPE -> u < 0.55 ? BuildingType.HOUSE : u < 0.8 ? BuildingType.COTTAGE : here > 0.5 ? BuildingType.CROFT : BuildingType.HOUSE;
                default -> here < 0.35 && u < 0.2 && n > 14 ? BuildingType.HOUSE_TALL : u < 0.62 ? BuildingType.HOUSE : u < 0.9 ? BuildingType.COTTAGE : BuildingType.CROFT;
            };
            int v = switch (b) {
                case HOUSE -> q < 0.4 ? 0 : q < 0.75 ? 1 : q < 0.93 || wealth < 0.4 ? 2 : 3;
                case ROW_HOUSE -> q < 0.45 ? 0 : q < 0.8 ? 1 : 2;
                case COURTYARD_HOUSE, HOUSE_TALL -> q < 0.7 - 0.3 * wealth ? 0 : 1;
                default -> (int) (q * b.variants());
            };
            return new int[]{b.ordinal(), v, -1};
        }

        /** One plot at the cursor, {@code gap} columns after the last one and {@code set} rows behind the street's edge. */
        boolean plot(Cursor c, BuildingType b, int v, int gap, int set) {
            Route r = c.line;
            Direction tv = Things.dir(r.heading(c.i)), out = c.side > 0 ? tv.getClockWise() : tv.getCounterClockWise();
            if (c.step < 0) tv = tv.getOpposite();
            boolean ax = tv.getAxis() == Direction.Axis.X;
            int sg = tv.getAxisDirection().getStep(), os = out.getAxisDirection().getStep(), w = b.width(v), d = b.depth(v);
            int at = (int) Math.floor(ax ? r.x[c.i] : r.z[c.i]);
            int p0 = c.last != null && c.lastDir == tv ? c.lastEnd + sg * gap : at + sg * gap;
            if ((p0 - at) * sg < 0) p0 = at;
            // the street's edge before each column of the front
            int j = c.i, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            int[] edge = new int[w], lev = new int[w];
            for (int k = 0; k < w; k++) {
                int q = p0 + sg * k;
                while (j >= 0 && j < r.n && (q - (int) Math.floor(ax ? r.x[j] : r.z[j])) * sg > 0) j += c.step;
                if (j < 0 || j >= r.n || Math.abs((int) Math.floor(ax ? r.x[j] : r.z[j]) - q) > 1) return false;   // the street ends or turns away
                int e = (int) Math.floor(ax ? r.z[j] : r.x[j]), m = 0;
                while (m < 9 && l.walkable(ax ? q : e, ax ? e : q)) {
                    e += os;
                    m++;
                }
                if (m == 0 || m == 9) return false;
                edge[k] = e;
                lev[k] = l.lv[t.near(ax ? q : e - os, ax ? e - os : q)];
                lo = Math.min(lo, e * os);
                hi = Math.max(hi, e * os);
            }
            if (hi - lo > 4) return false;
            int front = (hi + set) * os;
            // the floor stands at the street's level before the door
            int lv = Integer.MIN_VALUE;
            for (int k = w / 3; k < w - w / 3; k++) lv = Math.max(lv, lev[k]);
            Plot q = Plot.of(b, v, out.getOpposite(), (lv + 1) >> 1);
            int pa = Math.min(p0, p0 + sg * (w - 1)), fa = os > 0 ? front : front - d + 1;
            q.minX = ax ? pa : fa;
            q.minZ = ax ? fa : pa;
            for (int lz = -set; lz < d; lz++)
                for (int lx = b.joinable || lz < 0 ? 0 : -1; lx < w + (b.joinable || lz < 0 ? 0 : 1); lx++) {
                    int x = q.wx(lx, lz), z = q.wz(lx, lz);
                    if (lx < 0 || lx >= w) {   // room to walk round what stands alone
                        if (l.at(x, z) == Layout.PLOT) return false;
                        continue;
                    }
                    if (lz < 0 ? !l.free(x, z) && !l.walkable(x, z) : !l.free(x, z)) return false;
                    if (lz >= 0 && Math.abs(t.ground(x, z) - q.gy) > 6) return false;
                }
            int id = add(q);
            double here = dist(q.minX, q.minZ) / p.coreRadius;
            garden(q, id, here);
            forecourt(c, q, id, edge, lev, front, p0, sg, os, ax, paved && (here < 0.75 || set == 0));
            if (c.last != null && c.lastDir == tv) {
                int len = (p0 - c.lastEnd) * sg;
                if (len == 0 && Math.abs(front - c.lastFront) <= 5) {
                    if (c.last.covers(q.wx(-1, d / 2), q.wz(-1, d / 2))) q.joinLeft = c.last.joinRight = true;
                    else if (c.last.covers(q.wx(w, d / 2), q.wz(w, d / 2))) q.joinRight = c.last.joinLeft = true;
                } else if (len > 0 && len < 26) {
                    int line = os > 0 ? Math.max(front, c.lastFront) : Math.min(front, c.lastFront), from = Math.min(c.lastEnd, p0 - sg);
                    gaps.add(new Gap(ax ? from : line, ax ? line : from, ax ? Direction.EAST : Direction.SOUTH, out.getOpposite(), len, q.gy, here, q.seed));
                }
            }
            c.last = q;
            c.lastDir = tv;
            c.lastEnd = p0 + sg * w;
            c.lastFront = front;
            int i0 = c.i;
            while (c.i >= 0 && c.i < r.n && (c.lastEnd - (int) Math.floor(ax ? r.x[c.i] : r.z[c.i])) * sg > 0) c.i += c.step;
            if (c.way != null) {
                double a0 = r.s[i0], a1 = r.s[Math.max(0, Math.min(r.n - 1, c.i))];
                c.way.fronts.add(new double[]{Math.min(a0, a1), Math.max(a0, a1), c.side});
            }
            return true;
        }

        /** The strip between the street and a front: flagstones, or grass and flowers with a path to the door. */
        void forecourt(Cursor c, Plot q, int id, int[] edge, int[] lev, int front, int p0, int sg, int os, boolean ax, boolean stone) {
            for (int k = 0; k < q.w; k++)
                for (int e = edge[k]; (front - e) * os > 0; e += os) {
                    int pc = p0 + sg * k, x = ax ? pc : e, z = ax ? e : pc;
                    if (l.at(x, z) != Layout.NONE) continue;
                    if (stone || Math.abs(k - (q.w - 1) / 2.0) <= 1.2) {
                        l.claim(x, z, Layout.KERB, lev[k], c.way == null ? 0 : c.way.owner);
                        if (paved) l.surface(x, z, stones.flag(), stones.flagSlab(), Things.s(Blocks.DIRT));
                        else l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
                    } else {
                        int y = lev[k] >> 1;
                        l.claim(x, z, Layout.YARD, 2 * y, 1000 + id);
                        l.surface(x, z, Things.s(Blocks.GRASS_BLOCK), null, Things.s(Blocks.DIRT));
                        double f = SettlementIndex.unit(SettlementIndex.mix(q.seed, x, z));
                        if (f < 0.3) l.o.set(x, y, z, f < 0.14 ? Things.s(Blocks.SHORT_GRASS) : Things.flower(SettlementIndex.mix(q.seed, k, e)));
                    }
                }
            // under the eaves
            if (paved && q.type != BuildingType.WINDMILL) for (int lz = 0; lz < q.type.frontWall; lz++)
                for (int lx = 0; lx < q.w; lx++) l.o.set(q.wx(lx, lz), q.gy - 1, q.wz(lx, lz), stones.flag());
        }

        /** Gives a plot as many rows of garden as there is room for. */
        void garden(Plot q, int id, double here) {
            int want = Math.min(q.type.gardenMax, closed && here < 0.5 ? 4 + (int) (rand() * 5) : 6 + (int) (rand() * 8)), g = 0;
            Direction back = q.facing.getOpposite();
            rows:
            for (; g < want; g++)
                for (int lx = 0; lx < q.w; lx++) {
                    int x = q.wx(lx, q.d - 1) + back.getStepX() * (g + 1), z = q.wz(lx, q.d - 1) + back.getStepZ() * (g + 1);
                    if (!l.free(x, z) || Math.abs(t.ground(x, z) - q.gy) > 5) break rows;
                }
            if (g < 3) return;
            for (int k = 1; k <= g; k++)
                for (int lx = 0; lx < q.w; lx++) {
                    int x = q.wx(lx, q.d - 1) + back.getStepX() * k, z = q.wz(lx, q.d - 1) + back.getStepZ() * k;
                    l.claim(x, z, Layout.GARDEN, 2 * t.ground(x, z), 1000 + id);
                }
            if (q.facing == Direction.SOUTH) q.minZ -= g;
            if (q.facing == Direction.EAST) q.minX -= g;
            q.garden = g;
        }

        /** The market hall stands free on the square, at one end of it. */
        void marketHall() {
            boolean wide = qw >= qh;
            Plot q = Plot.of(BuildingType.MARKET_HALL, 0, wide ? Direction.EAST : Direction.SOUTH, qy);
            if (qw < q.sizeX() + 6 || qh < q.sizeZ() + 6) return;
            q.minX = wide ? qx0 + 2 : qx0 + (qw - q.sizeX()) / 2;
            q.minZ = wide ? qz0 + (qh - q.sizeZ()) / 2 : qz0 + 2;
            add(q);
        }

        /** Boat sheds past the ends of the quay: their backs, with the slip, in the water. */
        void boatSheds(int want) {
            for (int e = 0; e < 2; e++)
                for (int k = 1; k < 26 && want > 0; k++)
                    if (shed(e == 0 ? quayA1 + 2 + k : quayA0 - 9 - k)) {
                        want--;
                        k += 8;
                    }
        }

        boolean shed(int a) {
            Plot q = Plot.of(BuildingType.BOAT_SHED, 0, sea.getOpposite(), waterY + 1);
            q.water = 'B';
            int lo = 999, hi = -1;
            for (int k = 0; k < q.w; k++) {
                int f = 4;
                while (f < 100 && t.in(px(a + k, f), pz(a + k, f)) && !t.wet(px(a + k, f), pz(a + k, f))) f++;
                if (f == 100 || !t.in(px(a + k, f), pz(a + k, f)) || t.wy[t.i(px(a + k, f), pz(a + k, f))] != waterY) return false;
                lo = Math.min(lo, f);
                hi = Math.max(hi, f);
            }
            if (hi - lo > 3) return false;
            q.minX = Math.min(px(a, lo - q.d), px(a + q.w - 1, lo - 1));
            q.minZ = Math.min(pz(a, lo - q.d), pz(a + q.w - 1, lo - 1));
            if (!level(q, 3)) return false;
            add(q);
            connect(q);
            return true;
        }

        /** Whether a plot's ground is free, dry and within {@code most} of its floor. */
        boolean level(Plot q, int most) {
            for (int lz = 0; lz < q.d; lz++)
                for (int lx = 0; lx < q.w; lx++) if (!l.free(q.wx(lx, lz), q.wz(lx, lz)) || Math.abs(t.ground(q.wx(lx, lz), q.wz(lx, lz)) - q.gy) > most) return false;
            return true;
        }

        /** Watermill, wash-house or tannery with its back on a river bank, where there is one. */
        void bankPlot(BuildingType b) {
            short[] df = t.freshDistance();
            Plot best = null;
            double bk = p.coreRadius * 1.1 + 10;
            for (int z = t.z0 + 24; z < t.z0 + t.h - 24; z += 3)
                for (int x = t.x0 + 24; x < t.x0 + t.w - 24; x += 3) {
                    int f = df[t.i(x, z)];
                    double k = dist(x, z) + SettlementIndex.unit(SettlementIndex.mix(s.seed() + b.ordinal(), x, z)) * 24;
                    if (f < 2 || f > 7 || k > bk || !l.free(x, z)) continue;
                    for (Direction w : Direction.Plane.HORIZONTAL) {
                        int e = 1;   // blocks to the water that way
                        while (e < 5 && !t.wet(x + w.getStepX() * e, z + w.getStepZ() * e)) e++;
                        if (e == 5) continue;
                        int wl = t.wy[t.i(x + w.getStepX() * e, z + w.getStepZ() * e)], bx = x + w.getStepX() * (e - 1), bz = z + w.getStepZ() * (e - 1);
                        Plot q = Plot.of(b, 0, w.getOpposite(), wl + 1);
                        q.water = 'B';
                        boolean al = w.getAxis() == Direction.Axis.Z;
                        q.minX = al ? bx - q.w / 2 : w.getStepX() > 0 ? bx - q.d + 1 : bx;
                        q.minZ = !al ? bz - q.w / 2 : w.getStepZ() > 0 ? bz - q.d + 1 : bz;
                        int back = 0;
                        for (int lx = 0; lx < q.w; lx++) if (t.wet(q.wx(lx, q.d), q.wz(lx, q.d))) back++;
                        if (back < q.w / 2 || !level(q, 3)) continue;
                        bk = k;
                        best = q;
                    }
                }
            if (best == null) return;
            add(best);
            connect(best);
        }

        /** A path from a building's front to the nearest street or quay. */
        void connect(Plot q) {
            double fx = q.wx(q.w / 2, -2) + 0.5, fz = q.wz(q.w / 2, -2) + 0.5, h = Math.atan2(q.facing.getStepZ(), q.facing.getStepX());
            if (l.walkable((int) Math.floor(fx), (int) Math.floor(fz))) return;
            double bd = 110, bx = 0, bz = 0;
            for (Way w : ways)
                for (int i = 0; i < w.r.n; i += 3) {
                    double d = Math.hypot(w.r.x[i] - fx, w.r.z[i] - fz);
                    if (d < bd) {
                        bd = d;
                        bx = w.r.x[i];
                        bz = w.r.z[i];
                    }
                }
            if (p.hasQuay) for (int a = quayA0 + 2; a < quayA1 - 1; a += 3) {
                if (!quayAt(a)) continue;
                double x = px(a, frontAt(a) - 4) + 0.5, z = pz(a, frontAt(a) - 4) + 0.5, d = Math.hypot(x - fx, z - fz);
                if (d < bd) {
                    bd = d;
                    bx = x;
                    bz = z;
                }
            }
            if (bd == 110) return;
            for (int lz = -2; lz < 0; lz++)
                for (int lx = q.w / 2 - 1; lx <= q.w / 2 + 1; lx++) {
                    int x = q.wx(lx, lz), z = q.wz(lx, lz);
                    if (!l.free(x, z)) continue;
                    l.claim(x, z, Layout.KERB, 2 * q.gy, 999);
                    l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
                }
            if (street(2, laneParams(), fx, fz, q.gy, h, bx, bz, Double.NaN, Double.NaN, true, 4, null, RoadNetwork.PATH) == null) p.notes.add("no path to the " + q.type);
        }

        // ============================================================================================ surfaces

        /** Roads keep their country surface up to the first houses; the square gets its paving. */
        void relay() {
            for (Way w : ways) {
                if (w.link == null || w.begins <= 0) continue;
                Paving.Style st = roadStyle(w.link, w.r.p.half);
                for (int i = 0; i < l.kind.length; i++)
                    if (l.owner[i] == w.owner && l.kind[i] == Layout.STREET && l.stair[i] == 0 && l.along[i] < w.begins && !t.marsh[i])
                        Paving.lay(l, t.x0 + i % t.w, t.z0 + i / t.w, st, l.along[i], l.off[i], 0.2);
            }
            if (!hasSquare()) return;
            for (int z = qz0; z < qz0 + qh; z++)
                for (int x = qx0; x < qx0 + qw; x++) {
                    if (l.at(x, z) != Layout.SQUARE) continue;
                    int ex = Math.min(x - qx0, qx0 + qw - 1 - x), ez = Math.min(z - qz0, qz0 + qh - 1 - z), e = Math.min(ex, ez);
                    if (p.form == Form.GREEN) {
                        if (e >= 3) l.surface(x, z, Things.s(Blocks.GRASS_BLOCK), null, Things.s(Blocks.DIRT));
                        else Paving.lay(l, x, z, streetStyle(0, 1.4), ex < ez ? z : x, e - 1, 0.1);
                        continue;
                    }
                    if (!paved) {
                        Paving.lay(l, x, z, new Paving.Style(Paving.Kind.GRAVEL, 40, false, false, 0.5, damp, stones, p.palette, s.seed()), x, 0, 0);
                        continue;
                    }
                    // a frame of flags, bands of flags every six blocks, setts in rings between them
                    int gx = Math.floorMod(x - qx0 - 3, 6), gz = Math.floorMod(z - qz0 - 3, 6);
                    if (e == 0 || e > 1 && (gx == 0 || gz == 0)) {
                        l.surface(x, z, stones.flag(), stones.flagSlab(), Things.s(Blocks.DIRT));
                        continue;
                    }
                    boolean two = (Math.max(Math.abs(gx - 3), Math.abs(gz - 3)) & 1) == 0;
                    BlockState top = SettlementIndex.unit(SettlementIndex.mix(s.seed(), x, z)) < 0.12 * damp ? stones.mossy() : two ? stones.other() : stones.sett();
                    l.surface(x, z, top, two ? stones.otherSlab() : stones.settSlab(), Things.s(Blocks.DIRT));
                }
        }

        // ============================================================================================ furniture

        void furnish(int n, Tradition tr) {
            doors();
            ends(n);
            for (Gap g : gaps) close(g, tr);
            if (hasSquare()) squareThings(n);
            else middle();
            if (p.hasQuay) quayThings(n);
            houseThings();
            lamps();
            if (tr == Tradition.STEPPE || tr == Tradition.BOREAL || tr == Tradition.INLAND) avenues(tr);
            signpost();
        }

        /** Keeps the ways to doors free. */
        void doors() {
            for (Plot q : plots) {
                if (q.type == BuildingType.MARKET_HALL) continue;
                BuildingSite b = q.site(t, p.palette, p.targetBuildings);
                for (int[] d : BuildingCatalogue.doors(b))
                    for (int k = 0; k < 4; k++)
                        for (int a = k > 1 ? 0 : -1; a <= (k > 1 ? 0 : 1); a++) l.take(b.worldX(d[0] + a, d[1] - k), b.worldZ(d[0] + a, d[1] - k));
            }
        }

        /** Gates, gateposts and name boards where the roads come in. */
        void ends(int n) {
            for (Way w : ways) {
                if (w.link == null) continue;
                double first = w.r.length() - 12;
                for (double[] f : w.fronts) first = Math.min(first, f[0]);
                for (double[] m : w.mouths) first = Math.min(first, m[0] - 4);
                // the straightest level place before the first house
                int best = -1;
                double bc = 1e9;
                for (int i = 3; i < w.r.n - 3; i++) {
                    if (w.r.s[i] < first - 18 || w.r.s[i] > first - 3 || w.r.spanAt(i) != null) continue;
                    int x = (int) Math.floor(w.r.x[i]), z = (int) Math.floor(w.r.z[i]);
                    if (l.at(x, z) != Layout.STREET || l.owner[t.i(x, z)] != w.owner) continue;
                    double c = Math.abs(Math.sin(2 * w.r.heading(i))) * 3 + Math.abs(w.r.y[i + 2] - w.r.y[i - 2]) * 2 + (first - w.r.s[i]) * 0.05;
                    if (c < bc) {
                        bc = c;
                        best = i;
                    }
                }
                if (best < 0) {
                    w.begins = Math.max(0, first - 4);
                    continue;
                }
                w.begins = w.r.s[best];
                int x = (int) Math.floor(w.r.x[best]), z = (int) Math.floor(w.r.z[best]), y = (l.lv[t.i(x, z)] + 1) >> 1, half = (int) Math.round(w.r.p.half);
                Direction in = Things.dir(w.r.heading(best));
                if (n >= 13 && w.link.cls != RoadNetwork.PATH && bc < 2.6) Things.gate(l, x, z, y, in, half, p.name, p.palette, paved || p.palette.tradition() == Tradition.HIGHLAND, s.seed() + best);
                else if (n >= 7 && bc < 2.6) Things.gateposts(l, x, z, y, in, half, p.name, p.palette);
                else for (int k = half + 1; k < half + 4; k++) {
                    int bx = x + in.getClockWise().getStepX() * k, bz = z + in.getClockWise().getStepZ() * k;
                    if (!l.free(bx, bz) || Math.abs(t.ground(bx, bz) - y) > 1) continue;
                    Things.nameBoard(l, bx, bz, t.ground(bx, bz), in.getOpposite(), p.name, p.palette);
                    break;
                }
            }
        }

        /** Closes the gap between two fronts: a courtyard wall with a roofed gate, or a fence or hedge. */
        void close(Gap g, Tradition tr) {
            int ax = g.along.getStepX(), az = g.along.getStepZ(), ox = g.out.getStepX(), oz = g.out.getStepZ();
            if (g.len < 2) return;
            for (int k = 0; k < g.len; k++) if (!l.free(g.x + ax * k, g.z + az * k)) return;
            boolean wall = closed || tr == Tradition.SAVANNA || tr == Tradition.HIGHLAND && g.here < 0.6;
            if (wall) {
                Things.courtWall(l, g.x, g.z, g.y, g.along, g.out, g.len, p.palette, g.len >= 5, g.seed);
                for (int k = 0; k < g.len; k++)   // paved up to the wall
                    for (int e = 1; e < 6; e++) {
                        int x = g.x + ax * k + ox * e, z = g.z + az * k + oz * e;
                        if (!l.free(x, z)) break;
                        l.claim(x, z, Layout.KERB, 2 * g.y, 0);
                        l.surface(x, z, paved ? stones.flag() : Things.s(Blocks.COARSE_DIRT), paved ? stones.flagSlab() : null, Things.s(Blocks.DIRT));
                    }
                // a tree looks over the wall
                int x = g.x + ax * (g.len / 2) - ox * 4, z = g.z + az * (g.len / 2) - oz * 4;
                if (g.len >= 6 && SettlementIndex.unit(g.seed) < 0.7 && l.free(x, z)) Things.tree(l, x, z, t.ground(x, z), Things.treeOf(p.palette, false, SettlementIndex.unit(g.seed >> 3)), false, g.seed);
                return;
            }
            boolean hedge = (g.seed & 3) == 0 && tr != Tradition.STEPPE;
            for (int k = 0; k < g.len; k++) {
                int x = g.x + ax * k, z = g.z + az * k, y = t.ground(x, z);
                l.o.set(x, y, z, k == g.len / 2 ? p.palette.fenceGate().setValue(FenceGateBlock.FACING, g.out) : hedge ? Things.leaves("oak_leaves") : p.palette.fence());
                l.claim(x, z, Layout.FENCE, 2 * y, 0);
                l.take(x, z);
            }
        }

        /** Whether a street column can carry something and still leave {@code clear} columns to pass. */
        boolean room(int x, int z, int clear) {
            if (!l.walkable(x, z) || l.taken(x, z) || (l.lv[t.i(x, z)] & 1) != 0 || l.stair[t.i(x, z)] != 0) return false;
            int most = 0;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int k = 1;
                while (k <= clear && l.walkable(x + d.getStepX() * k, z + d.getStepZ() * k) && !l.taken(x + d.getStepX() * k, z + d.getStepZ() * k)) k++;
                most = Math.max(most, k - 1);
            }
            return most >= clear;
        }

        boolean roomRow(int x, int z, Direction al, int from, int to, int clear) {
            for (int k = from; k <= to; k++) if (!room(x + al.getStepX() * k, z + al.getStepZ() * k, clear) || l.lv[t.i(x + al.getStepX() * k, z + al.getStepZ() * k)] != l.lv[t.i(x, z)]) return false;
            return true;
        }

        void squareThings(int n) {
            boolean hall = false, wide = qw >= qh, green = p.form == Form.GREEN;
            for (Plot q : plots) if (q.type == BuildingType.MARKET_HALL) hall = true;
            // fountain or well, and an old tree with a stone bench round it, share the open part
            int x0 = qx0 + (hall && wide ? 16 : 0), z0 = qz0 + (hall && !wide ? 16 : 0), w = qx0 + qw - x0, h = qz0 + qh - z0;
            int tx = wide && !hall ? qx0 + qw * 3 / 4 : x0 + w / 2 - 1, tz = wide || hall ? z0 + h / 2 - 1 : qz0 + qh * 3 / 4;
            if (hall) {
                if (wide) tz = qz0 + 4;
                else tx = qx0 + 4;
            }
            int fx = hall ? (wide ? x0 + w / 2 : qx0 + qw - 5) : wide ? qx0 + qw / 4 + 1 : qx0 + qw / 2, fz = hall ? (wide ? qz0 + qh - 5 : z0 + h / 2) : wide ? qz0 + qh / 2 : qz0 + qh / 4 + 1;
            if (paved && n >= 14 && Math.min(w, h) >= 7) Things.fountain(l, fx, fz, qy, n >= 30 && !hall ? 3 : 2, p.palette);
            else well(fx, fz, qy);
            if (!l.taken(tx, tz) && !l.taken(tx + 1, tz + 1)) {
                for (int dz = -1; dz <= 2; dz++)
                    for (int dx = -1; dx <= 2; dx++) {
                        boolean in = dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1, corner = (dx == -1 || dx == 2) && (dz == -1 || dz == 2);
                        if (in) l.o.set(tx + dx, qy - 1, tz + dz, Things.s(Blocks.ROOTED_DIRT));
                        else if (paved && !corner) l.o.set(tx + dx, qy, tz + dz, p.palette.dressedSlab());
                        l.take(tx + dx, tz + dz);
                    }
                Things.tree(l, tx, tz, qy, Things.treeOf(p.palette, true, rand()), true, s.seed());
            }
            if (green) for (int a = 0; a < 3 + n / 8; a++) {
                int x = qx0 + 4 + (int) (rand() * (qw - 8)), z = qz0 + 4 + (int) (rand() * (qh - 8));
                boolean ok = true;
                for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) if (l.taken(x + dx, z + dz)) ok = false;
                if (ok) Things.tree(l, x, z, qy, Things.treeOf(p.palette, false, rand()), rand() < 0.4, SettlementIndex.mix(s.seed(), a, 5));
            }
            Direction side = wide ? Direction.SOUTH : Direction.EAST;   // from the first long side into the square
            Direction al = positive(side.getClockWise());
            for (int a = 3; a < Math.max(qw, qh) - 3; a++) {
                int x = wide ? qx0 + a : qx0 + 1, z = wide ? qz0 + 1 : qz0 + a;
                if (!roomRow(x, z, al, -1, 1, 3)) continue;
                Things.noticeBoard(l, x, z, qy, side, p.palette, p.name);
                break;
            }
            for (int a = Math.max(qw, qh) - 4; a > 3; a--) {
                int x = wide ? qx0 + a : qx0 + qw - 2, z = wide ? qz0 + qh - 2 : qz0 + a;
                if (!roomRow(x, z, al, -1, 1, 3)) continue;
                Things.bell(l, x, z, qy, side.getOpposite(), p.palette);
                break;
            }
            // benches, lamps and barrels round the edge
            for (int d = 0; d < 4; d++) {
                Direction in = Direction.from2DDataValue(d), pos = positive(in.getClockWise());
                int len = in.getAxis() == Direction.Axis.X ? qh : qw;
                for (int a = 1; a < len - 2; a += 4 + (int) (rand() * 3)) {
                    int x = in == Direction.EAST ? qx0 : in == Direction.WEST ? qx0 + qw - 1 : qx0 + a, z = in == Direction.SOUTH ? qz0 : in == Direction.NORTH ? qz0 + qh - 1 : qz0 + a;
                    if (l.at(x - in.getStepX(), z - in.getStepZ()) == Layout.STREET || !room(x, z, 4)) continue;
                    double u = rand();
                    if (u < 0.4) Things.lamp(l, x, z, qy, in, p.palette, wealth > 0.5 ? 2 : 1);
                    else if (u < 0.7 && roomRow(x, z, pos, 0, 1, 4)) Things.bench(l, x, z, qy, pos, in, 2, p.palette, false);
                    else if (u < 0.85 && roomRow(x, z, pos, 0, 1, 4)) Things.barrels(l, x, z, qy, pos, SettlementIndex.mix(s.seed(), x, z));
                }
            }
            if (n >= 16 && !green) stalls(Math.min(5, 1 + n / 10));
        }

        /** Whether nothing stands on a rectangle and it is all of one kind. */
        boolean clear(int x0, int z0, int w, int h, byte kind) {
            for (int z = z0; z < z0 + h; z++)
                for (int x = x0; x < x0 + w; x++) if (l.at(x, z) != kind || l.taken(x, z)) return false;
            return true;
        }

        boolean well(int x, int z, int y) {
            Plot q = Plot.of(BuildingType.WELL, 0, Direction.SOUTH, y);
            q.minX = x - 1;
            q.minZ = z - 1;
            byte k = l.at(x, z);
            if (!clear(q.minX, q.minZ, q.w, q.d, k) || t.wet(x, z)) return false;
            add(q);
            for (int lz = 0; lz < q.d; lz++) for (int lx = 0; lx < q.w; lx++) l.take(q.minX + lx, q.minZ + lz);
            return true;
        }

        void stalls(int want) {
            for (int k = 0; k < 40 && want > 0; k++) {
                Plot q = Plot.of(BuildingType.MARKET_STALL, (int) (rand() * 2), Direction.from2DDataValue((int) (rand() * 4)), qy);
                q.minX = qx0 + 2 + (int) (rand() * (qw - 7));
                q.minZ = qz0 + 2 + (int) (rand() * (qh - 7));
                if (!clear(q.minX - 2, q.minZ - 2, q.sizeX() + 4, q.sizeZ() + 4, Layout.SQUARE)) continue;
                add(q);
                for (int z = 0; z < q.sizeZ(); z++) for (int x = 0; x < q.sizeX(); x++) l.take(q.minX + x, q.minZ + z);
                want--;
            }
        }

        /** Places without a square: a well and an old tree beside the way near the centre. */
        void middle() {
            for (int r = 3; r < 26; r++)
                for (int a = 0; a < 12; a++) {
                    double g = a * Math.PI / 6 + (s.seed() & 7);
                    int x = (int) Math.floor(p.centreX + Math.cos(g) * r), z = (int) Math.floor(p.centreZ + Math.sin(g) * r), y = t.ground(x, z);
                    boolean ok = clear(x - 1, z - 1, 3, 3, Layout.NONE), beside = false;
                    for (int dz = -2; dz <= 2; dz++)
                        for (int dx = -2; dx <= 2; dx++) {
                            if (l.walkable(x + dx, z + dz)) beside = true;
                            else if (Math.abs(t.ground(x + dx, z + dz) - y) > 1) ok = false;
                        }
                    if (!ok || !beside || !well(x, z, y)) continue;
                    for (int q = 4; q < 8; q++)
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            int ux = x + d.getStepX() * q, uz = z + d.getStepZ() * q;
                            if (!clear(ux - 1, uz - 1, 4, 4, Layout.NONE)) continue;
                            Things.tree(l, ux, uz, t.ground(ux, uz), Things.treeOf(p.palette, true, rand()), true, s.seed());
                            return;
                        }
                    return;
                }
        }

        // ---- the quay ------------------------------------------------------------------------------------------------

        void quayThings(int n) {
            Direction along = positive(sea.getClockWise());
            for (int a = quayA0 + 1; a < quayA1; a++)
                if (quayAt(a) && Math.floorMod(a, 5) == 0) Things.bollard(l, px(a, frontAt(a)), pz(a, frontAt(a)), quayY, p.palette);
            int span = Math.max(1, quayA1 - quayA0 - 10);
            for (int k = 0, done = 0; k < 30 && done < 1 + n / 22; k++) {
                int a = quayA0 + 5 + (int) (rand() * span);
                if (Math.abs(a) >= 6 && jetty(a, 9 + (int) (rand() * 7), k)) done++;
            }
            for (int k = 0; k < 4 + n / 8; k++) {
                int a = quayA0 + 4 + (int) (rand() * span);
                boat(a, frontAt(a) + 2 + (int) (rand() * 2), along, k);
            }
            for (int a = quayA0 + 2; a < quayA1 - 2; a += 5 + (int) (rand() * 4)) {
                if (!quayAt(a)) continue;
                int f = frontAt(a) - (rand() < 0.5 ? 1 : QUAY_DEEP - 1), x = px(a, f), z = pz(a, f);
                double u = rand();
                if (!room(x, z, 3)) continue;
                if (u < 0.4 && roomRow(x, z, along, 0, 1, 2)) Things.barrels(l, x, z, quayY, along, SettlementIndex.mix(s.seed(), x, z));
                else if (u < 0.7) Things.lamp(l, x, z, quayY, sea, p.palette, 1);
                else if (roomRow(x, z, along, 0, 1, 2)) Things.bench(l, x, z, quayY, along, sea, 2, p.palette, false);
            }
        }

        void boat(int a, int f, Direction along, int k) {
            int x = px(a, f), z = pz(a, f);
            Direction r = along.getClockWise();
            for (int u = -3; u <= 3; u++)
                for (int v = -1; v <= 1; v++) {
                    int cx = x + along.getStepX() * u + r.getStepX() * v, cz = z + along.getStepZ() * u + r.getStepZ() * v;
                    if (!t.in(cx, cz) || !t.wet(cx, cz) || l.at(cx, cz) != Layout.NONE || l.taken(cx, cz)) return;
                }
            Things.boat(l, x, z, waterY - 1, (k & 1) == 0 ? along : along.getOpposite(), p.palette, SettlementIndex.mix(s.seed(), a, k));
        }

        /** A landing stage of planks on posts, two wide, out from the quay at offset {@code a}. */
        boolean jetty(int a, int len, int k) {
            if (!quayAt(a) || !quayAt(a + 1) || frontAt(a) != frontAt(a + 1)) return false;
            int f = frontAt(a) + 1;
            for (int q = f; q < f + len + 2; q++)
                for (int b = -3; b <= 4; b++) {
                    int x = px(a + b, q), z = pz(a + b, q);
                    if (!t.in(x, z) || !t.wet(x, z) || l.taken(x, z) || l.at(x, z) != Layout.NONE) return false;
                }
            for (int q = f; q < f + len; q++)
                for (int b = 0; b < 2; b++) {
                    int x = px(a + b, q), z = pz(a + b, q);
                    boolean head = q == f + len - 1;
                    l.claim(x, z, Layout.JETTY, 2 * quayY - 1, 0);
                    l.o.set(x, quayY - 1, z, p.palette.woodSlab());
                    if ((q - f) % 4 == 2 || head) for (int y = quayY - 2; y >= t.ground(x, z) - 2; y--) l.o.set(x, y, z, p.palette.log());
                    if (head) {
                        l.o.set(x, quayY - 1, z, p.palette.log());
                        if (b == 0) {
                            l.o.set(x, quayY, z, p.palette.fence());
                            l.o.set(x, quayY + 1, z, Things.s(Blocks.LANTERN));
                        }
                    }
                    l.take(x, z);
                }
            boat(a + 4, f + len / 2 + 1, sea, k);
            boat(a - 3, f + len / 2, sea, k + 1);
            return true;
        }

        // ---- streets -------------------------------------------------------------------------------------------------

        /** What stands before the houses: benches, pots, barrels, hitching rails, troughs. */
        void houseThings() {
            for (Plot q : plots) {
                if (!q.type.counts() || q.type == BuildingType.MARKET_HALL) continue;
                Direction pos = positive(q.facing.getClockWise());
                for (int k = 0, put = 0; k < 5 && put < 2; k++) {
                    int lx = 1 + (int) (rand() * (q.w - 2)), x = q.wx(lx, -1), z = q.wz(lx, -1), y = l.y(x, z);
                    double u = rand();
                    long h = SettlementIndex.mix(q.seed, k, 9);
                    if (!room(x, z, 3)) continue;
                    boolean two = roomRow(x, z, pos, 0, 1, 3);
                    put++;
                    switch (q.type) {
                        case SHOP_HOUSE, BAKEHOUSE -> {
                            if (u < 0.5) Things.barrels(l, x, z, y, pos, h | 1);
                            else Things.pot(l, x, z, y, h);
                        }
                        case TAVERN, INN -> {
                            if (two && u < 0.45) Things.bench(l, x, z, y, pos, q.facing, 2, p.palette, false);
                            else if (two && u < 0.7) Things.hitching(l, x, z, y, pos, 2, p.palette);
                            else Things.barrels(l, x, z, y, pos, h | 1);
                        }
                        case SMITHY, BARN, STABLE, HAY_BARN, GRANARY -> {
                            if (two && u < 0.35) Things.trough(l, x, z, y, pos, 2, p.palette);
                            else if (two && u < 0.6) Things.hitching(l, x, z, y, pos, 2, p.palette);
                        }
                        default -> {
                            if (!q.type.dwelling()) break;
                            if (two && u < 0.28) Things.bench(l, x, z, y, pos, q.facing, 2, p.palette, false);
                            else if (u < 0.65) Things.pot(l, x, z, y, h);
                        }
                    }
                }
            }
        }

        /** Lamps along the streets, now on one side and now on the other. */
        void lamps() {
            for (Way w : ways) {
                if (w.rank > 1) continue;
                double next = w.begins + 8;
                int side = 1;
                for (int i = 4; i < w.r.n - 3; i++) {
                    if (w.r.s[i] < next || w.r.spanAt(i) != null) continue;
                    boolean done = lamp(w, i, side) || lamp(w, i, -side);
                    side = -side;
                    next = w.r.s[i] + (done ? 15 + rand() * 7 : 3);
                }
            }
        }

        boolean lamp(Way w, int i, int side) {
            double h = w.r.heading(i), nx = -Math.sin(h) * side, nz = Math.cos(h) * side;
            Direction to = Things.dir(Math.atan2(-nz, -nx));
            int mid = l.y((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]));
            for (double q = w.r.p.half; q < w.r.p.half + 5; q += 0.5) {
                int x = (int) Math.floor(w.r.x[i] + nx * q), z = (int) Math.floor(w.r.z[i] + nz * q);
                if (l.free(x, z) && !l.taken(x, z)) {
                    if (Math.abs(t.ground(x, z) - mid) > 1) return false;
                    Things.lamp(l, x, z, t.ground(x, z), to, p.palette, 0);
                    return true;
                }
                if (!l.walkable(x + to.getOpposite().getStepX(), z + to.getOpposite().getStepZ()) && room(x, z, w.r.p.half >= 2 ? 3 : 2)) {
                    Things.lamp(l, x, z, l.y(x, z), to, p.palette, 1);
                    return true;
                }
            }
            return false;
        }

        /** Rows of trees along the wide streets of the plains. */
        void avenues(Tradition tr) {
            for (Way w : ways) {
                if (w.rank != 0) continue;
                Things.Tree k = Things.treeOf(p.palette, false, SettlementIndex.unit(SettlementIndex.mix(s.seed(), w.owner, 3)) * 0.5);
                for (int i = 6; i < w.r.n - 6; i += tr == Tradition.STEPPE ? 7 : 13) {
                    if (w.r.spanAt(i) != null) continue;
                    double h = w.r.heading(i);
                    for (int sd = -1; sd <= 1; sd += 2) {
                        int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * sd * (w.r.p.half + 2)), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * sd * (w.r.p.half + 2));
                        if (l.free(x, z) && !l.taken(x, z)) Things.tree(l, x, z, t.ground(x, z), k, false, SettlementIndex.mix(s.seed(), x, z));
                    }
                }
            }
        }

        /** Where the roads part: names, distances and arrows. */
        void signpost() {
            if (entries.isEmpty()) return;
            double cx = midX(), cz = midZ();
            List<Things.Way> all = new ArrayList<>();
            for (Entry e : entries) all.add(new Things.Way(SettlementNames.of(e.link.other(s)), e.link.length() + Math.hypot(e.x - cx, e.z - cz) + e.link.other(s).coreRadius() + RoadNetwork.JOINT, Math.atan2(e.z - cz, e.x - cx)));
            int mid = l.y((int) Math.floor(cx), (int) Math.floor(cz));
            for (int r = 2; r < 24; r++)
                for (int a = 0; a < 16; a++) {
                    double g = a * Math.PI / 8 + 0.2;
                    int x = (int) Math.floor(cx + Math.cos(g) * r), z = (int) Math.floor(cz + Math.sin(g) * r), y = l.y(x, z);
                    Direction f = null;   // the boards face the way
                    for (Direction d : Direction.Plane.HORIZONTAL) if (l.walkable(x + d.getStepX(), z + d.getStepZ())) f = d;
                    if (f == null || Math.abs(y - mid) > 3 || !(l.free(x, z) && !l.taken(x, z) || room(x, z, 4))) continue;
                    Things.signpost(l, x, z, y, f, all, p.palette);
                    return;
                }
        }

        // ============================================================================================ no village here

        /** A site that holds no village: the roads meet at a signpost by an inn or chapel, or end at a lone farm. */
        void junction() {
            p.coreRadius = 60;
            p.radius = 0;
            p.targetBuildings = 3;
            double cx = p.centreX + 0.5, cz = p.centreZ + 0.5;
            if (entries.isEmpty() || t.wet(p.centreX, p.centreZ)) return;
            for (Entry e : entries) {
                Route.Params q = mainParams(e.cls);
                q.offAxis = 0.05;
                Way w = street(0, q, e.x, e.z, e.y, e.in, cx, cz, Double.NaN, Double.NaN, !ways.isEmpty(), 6, e.link, e.cls);
                if (w == null) p.notes.add("no way in from " + Math.round(e.x - cx) + "," + Math.round(e.z - cz));
                else w.begins = 1e9;
            }
            boolean busy = entries.get(0).cls == RoadNetwork.TRUNK || entries.size() > 2;
            BuildingType[] lone = entries.size() == 1 ? new BuildingType[]{BuildingType.FARMHOUSE, BuildingType.BARN}
                    : busy ? new BuildingType[]{BuildingType.INN, BuildingType.WAYSIDE_CHAPEL}
                    : new BuildingType[]{rand() < 0.5 ? BuildingType.COTTAGE : BuildingType.WAYSIDE_CHAPEL};
            for (BuildingType b : lone) lone(b);
            doors();
            signpost();
        }

        boolean lone(BuildingType b) {
            for (Way w : ways)
                for (int sd = -1; sd <= 1; sd += 2)
                    for (int i = w.r.n - 8; i > 8 && i > w.r.n - 70; i -= 4) if (plot(new Cursor(w, w.r, sd, 1, i, false), b, 0, 0, 2)) return true;
            return false;
        }
    }
}
