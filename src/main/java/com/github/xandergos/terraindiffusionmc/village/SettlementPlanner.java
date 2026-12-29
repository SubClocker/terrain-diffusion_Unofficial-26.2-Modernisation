package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;
import net.minecraft.core.Direction;
import org.slf4j.LoggerFactory;

/**
 * Plans a settlement from its site's finished terrain (the same tiles the chunk generator makes the ground from, so the
 * plan matches the ground), in stages that build on each other:
 *
 * <ol>
 *   <li>{@link PlanSite}: the best centre near the nominal one (flat, dry, near water, in a habitable biome), the
 *   building tradition, the crops, the roads that come in.</li>
 *   <li>{@link PlanStreets}: the {@link Form} from the shore, the river, the slope, the size and the tradition, and the
 *   skeleton that is there before the first house: quay, bridge, market place, roads.</li>
 *   <li>{@link PlanGrowth}: house by house, each with the lane that leads to it and its parcel.</li>
 *   <li>{@link PlanFurniture}: what stands on streets and squares and before the houses.</li>
 * </ol>
 *
 * <p><b>Growth.</b> The first three stages do not know how big the settlement is today: they work out its one history
 * ({@link SettlementPlan#history}) to a little beyond that, and the plan is then taken back to its present entry. So the
 * plan at entry h + 1 differs from the plan at h by exactly that entry, and {@link SettlementPlan#next} says what comes.
 *
 * <p>Plans are made ahead of time where new ground comes near a place ({@link SettlementAhead}), else on the threads that
 * generate chunks, never on the server's own ({@link #peek} is for everybody else).
 */
public final class SettlementPlanner {
    private static final ConcurrentHashMap<Long, Making> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final int MAX_CACHE = 24;

    /** A plan being made or made, for the world that is open as it is begun. */
    private static final class Making {
        final Shared<SettlementPlan> plan = new Shared<>();
        /** The entry it is made for, see {@link #size}. */
        final int entry;
        /** Whether somebody needs it. One that is only made in case ({@link LocalTerrainProvider.Behind#last}) is not told of or written down. */
        volatile boolean asked;
        /** When somebody last asked for it ({@link System#nanoTime}). */
        volatile long used = System.nanoTime();
        /** When somebody who needs it first came to wait for it while it was made ahead of time ({@link System#nanoTime}); 0: nobody. */
        volatile long waited;
        final Home home = Home.now();
        private final SettlementBook book = SettlementBook.get();
        private final Path maps = TownMap.folder();
        /** Whether it is to be written down in the world's folder, and is not yet. */
        private volatile boolean unwritten;

        Making(int entry) {
            this.entry = entry;
        }

        /** Writes it down if that is still to be done, before anybody builds anything of it. */
        void write(SettlementPlan p) {
            if (unwritten) synchronized (this) {
                if (!unwritten) return;
                if (book != null) book.note(p);
                TownMap.note(p, maps);
                RoadBook.note(home, p);
                unwritten = false;
            }
        }
    }

    /** The entry of its history a settlement has reached; null, or 0 for one of them: the first with as many buildings as it was founded for. */
    static volatile ToIntFunction<SettlementIndex.Settlement> size;
    /**
     * The ground a settlement grows into beyond its founding window, as it is in the world by then (buildings of players
     * as steep or wet ground); null: as it was generated. The founding window itself is always read as generated, or the
     * plan would not be the same twice.
     */
    static volatile Terrain.Source beyond;

    private SettlementPlanner() {
    }

    public static void clearCache() {
        CACHE.clear();
    }

    /**
     * The plan of a settlement (made once; concurrent callers wait for the same plan). It is the same whoever asks first,
     * and whenever.
     */
    public static SettlementPlan plan(SettlementIndex.Settlement s) {
        boolean needed = !LocalTerrainProvider.Behind.isLast();
        Making f = CACHE.get(s.id());
        if (f != null && needed && !f.asked && f.entry != entry(s)) {   // (it has grown since it was planned in case)
            CACHE.remove(s.id(), f);
            f = null;
        }
        if (f == null) {
            Making mine = new Making(entry(s));
            if (s.world() != mine.home.world()) return new SettlementPlan(s, true, "its world is closed");
            f = mine.home.put(CACHE, s.id(), mine);
            if (f == mine) {
                shrink(s.id());
                make(s, mine);
            }
        }
        f.used = System.nanoTime();
        if (needed) {
            if (f.waited == 0 && f.plan.early() && !f.plan.isDone()) f.waited = System.nanoTime();
            f.asked = true;
        }
        SettlementPlan p = f.plan.join();
        if (p.less && f.plan.again()) return plan(s);
        if (p.less) SettlementIndex.miss();   // whoever made it: what is worked out from it is not to be kept either
        else if (needed) f.write(p);
        return p;
    }

    /**
     * {@link #plan} for who works ahead of time. Tells in the log how long it took since {@code begun} ({@link System#nanoTime})
     * and whether somebody waited for it: the time a player would have stood before missing ground is seen nowhere else.
     */
    static SettlementPlan ahead(SettlementIndex.Settlement s, long begun) {
        SettlementPlan p = plan(s);
        Making f = CACHE.get(s.id());
        if (p.less || f == null) return p;
        long now = System.nanoTime(), since = f.waited;
        String how = !f.plan.early() ? "a chunk needed it before its turn came, and planned it itself"
                : String.format(Locale.ROOT, "%.1f s, %s", (now - begun) / 1e9, since == 0 ? "nobody waited" : String.format(Locale.ROOT, "somebody waited %.1f s for it", (now - since) / 1e9));
        LoggerFactory.getLogger(SettlementPlanner.class).info("Planned ahead of time: {} at x={} z={}{}: {}", p.name, s.x(), s.z(), p.rejected ? " (no room for it)" : "", how);
        return p;
    }

    private static int entry(SettlementIndex.Settlement s) {
        ToIntFunction<SettlementIndex.Settlement> now = size;
        return now == null ? 0 : now.applyAsInt(s);
    }

    private static void make(SettlementIndex.Settlement s, Making mine) {
        int before = RoadNetwork.misses();
        SettlementPlan p;
        boolean failed = false;
        try {
            CastleRoads.decide(s);
            p = new Run(s).run(mine.entry);
        } catch (Throwable t) {
            // (that the world was closed is no fault; who works ahead may come upon that before he is let go himself)
            if (t instanceof CancellationException && LocalTerrainProvider.worldDropped()) LoggerFactory.getLogger(SettlementPlanner.class).info("The settlement at {}, {} is not planned any further: the world is closed", s.x(), s.z());
            else if (!LocalTerrainProvider.letGo()) LoggerFactory.getLogger(SettlementPlanner.class).warn("Planning the settlement at {}, {} failed", s.x(), s.z(), t);
            p = new SettlementPlan(s, true, "planning failed: " + t);
            failed = true;
        }
        // (asked once: what others are given as whole is written down too; it is whole if the list could be read, and no part of
        // it is of a world that was opened meanwhile)
        boolean whole = RoadNetwork.misses() == before && mine.home.still();
        p.less = !whole || failed && mine.plan.early();   // (what failed ahead of time is tried again by who needs it)
        if (p.less) CACHE.remove(s.id(), mine);
        mine.unwritten = whole && !failed;
        try {
            if (!mine.plan.early()) mine.write(p);
        } finally {
            mine.plan.done(p, p.less);
        }
    }

    /** Lets go of the plans nobody has asked for the longest. */
    private static void shrink(long keep) {
        while (CACHE.size() > MAX_CACHE) {
            Long old = null;
            long now = System.nanoTime(), most = -1;
            for (var e : CACHE.entrySet()) {
                long age = now - e.getValue().used;
                if (e.getKey() == keep || !e.getValue().plan.isDone() || age <= most) continue;
                most = age;
                old = e.getKey();
            }
            if (old == null) return;
            CACHE.remove(old);
        }
    }

    /** Whether one more plan fits in beside those somebody asked for within the last minute. */
    static boolean room() {
        long now = System.nanoTime();
        int n = 0;
        for (Making m : CACHE.values()) if (now - m.used < 60_000_000_000L) n++;
        return n < MAX_CACHE - 4;
    }

    /** A plan already made and asked for, else null (never plans). */
    public static SettlementPlan peek(long id) {
        Making f = CACHE.get(id);
        return f != null && f.asked && f.plan.isDone() ? f.plan.getNow(null) : null;
    }

    /** Bog and swamp by a terrain tile's biome id: roads there lie on logs. */
    static boolean marsh(short biome) {
        int id = biome & 0x3FFF;
        return id < MARSH.length && MARSH[id];
    }

    /** By biome id: asked for every column of a place, so the names are read once. */
    private static final boolean[] MARSH = new boolean[TDBiome.count() + 1];

    static {
        for (TDBiome b : TDBiome.values()) {
            String q = b.base().path;
            MARSH[b.id()] = b.base().group == TDBiome.Group.WETLAND || q.contains("swamp") || q.contains("bog") || q.contains("marsh") || q.contains("fen") || q.contains("muskeg");
        }
    }

    static Direction positive(Direction d) {
        return d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? d : d.getOpposite();
    }

    /** One planning run. */
    private static final class Run extends PlanFurniture {
        Run(SettlementIndex.Settlement s) {
            super(s);
        }

        /** Made ahead of time: it ends when the world is closed. */
        private final boolean early = LocalTerrainProvider.Behind.isCurrent();

        private void goOn() {
            if (early && LocalTerrainProvider.letGo()) throw new CancellationException("given up, the world is closed");
        }

        /** Asked before every house. */
        @Override
        int count() {
            goOn();
            return super.count();
        }

        // (and these in the course of the furnishing, which takes the longest at a stretch)

        @Override
        void yardThings() {
            goOn();
            super.yardThings();
        }

        @Override
        void lamps() {
            goOn();
            super.lamps();
        }

        @Override
        void signpost() {
            goOn();
            super.signpost();
        }

        // ============================================================================================ the plan

        SettlementPlan run(int size) {
            int half = s.coreRadius() + SITE_SEARCH + MARGIN;
            beyond = SettlementPlanner.beyond;
            t = Terrain.box(s.x() - half, s.z() - half, 2 * half, 2 * half);
            l = new Layout(t);
            t.marsh = new boolean[t.w * t.h];
            for (int i = 0; i < t.marsh.length; i++) t.marsh[i] = marsh(t.biome[i]);
            parcel = new short[t.w * t.h];
            float[] clim = SiteClimate.at(s.x() + 0.5, s.z() + 0.5, SettlementIndex.coarseBlocks());
            float hi = clim != null ? clim[4] : 1f;
            boolean rejected = site(hi < 0.4f);
            // what the air is like at the height the place really has
            float up = (p.centreY - HeightConverter.seaLevel()) * WorldPipelineModelConfig.nativeResolution() / SettlementIndex.scale();
            float[] here = clim == null ? null : SiteClimate.atHeight(clim, up);
            float tAnn = here != null ? here[1] : 10f, warm = here != null ? here[1] + here[2] : 18f;
            p.growth = SiteClimate.growth(clim, up);
            if (here != null) hi = here[4];
            p.tAnn = tAnn;
            p.hi = hi;
            p.warmMonth = warm;
            damp = Math.max(0, Math.min(1, (hi - 0.4) / 0.9));
            int ci = t.i(p.centreX, p.centreZ);
            p.riverSite = t.freshDistance()[ci] < 2 * 60;
            p.coastSite = t.seaDistance()[ci] < 2 * 90;
            TDBiome biome = TDBiome.byId(t.biome[ci] & 0x3FFF);
            double m = 30.0 / SettlementIndex.scale();
            p.palette = Palette.of(biome, tAnn, warm, hi, (float) rand(), RockCountry.around(p.centreX * m, p.centreZ * m), p.coastSite);
            pal = p.works = Things.works(p.palette);
            stones = Paving.Stones.of(pal);
            l.sill = stones.settSlab();
            p.name = SettlementNames.of(s);
            chooseFarming();
            readEntries();
            if (rejected) {
                junction();
                leaveRoads();
                return finish(3);
            }
            double more = 0.8 + 0.4 * p.waterScore + (p.riverSite ? 0.15 : 0);
            int n = Math.max(3, Math.min(Math.max(100, SettlementIndex.MAX_BUILDINGS), (int) Math.round(s.buildings() * more)));
            p.targetBuildings = founding = n;
            p.coreRadius = Math.min(s.coreRadius() + SITE_SEARCH, SettlementIndex.coreRadius(n));
            p.radius = (int) Math.round(p.coreRadius * Math.sqrt(5.0));
            Tradition tr = pal.tradition();
            wealth = Math.max(0, Math.min(1, 0.15 + n / 45.0 + 0.35 * (rand() - 0.4)));
            closed = (tr == Tradition.COAST || tr == Tradition.INLAND || tr == Tradition.DESERT) && (s.livelihood() == Livelihood.FARMING || s.livelihood() == Livelihood.HARBOUR);
            courts = tr == Tradition.STEPPE || tr == Tradition.SAVANNA;
            paved = switch (tr) {
                case COAST, INLAND -> n >= 7 || rand() < 0.4;
                case STEPPE, SAVANNA, TROPICS, BOREAL, NORTH_COAST -> n >= 24 && rand() < (n >= 60 ? 0.9 : 0.4);
                default -> n >= 12 && rand() < 0.4 + 0.5 * wealth;
            };
            chooseForm(n, tr);
            skeleton(n);
            grow(n, size, tr);
            p.placedBuildings = count();
            if (size > 0) p.targetBuildings = p.placedBuildings;
            goOn();
            crossings.draw();
            closeGaps();
            l.smooth(24);
            l.even();
            goOn();
            gatehouse(n);
            strips();
            kerbs();
            bridgeheads();
            leaveRoads();
            terraces.guard();
            if (!terraces.told().isEmpty()) p.notes.add(terraces.told());
            goOn();
            Earthworks.run(l, pal, s.seed(), true, true);
            goOn();
            furnish(n, tr);
            goOn();
            finish(n);
            goOn();
            land(n);
            goOn();
            p.trades = Trades.guards(p, ways, l, trades(), p.placedBuildings, watch(p.placedBuildings));
            return p;
        }

        /** How well off a house is and how well kept: better by the square and the main street, poorer in the back lanes and at the edge. */
        @Override
        void standing(Plot q) {
            double here = Math.min(1.3, q.out / span(Math.max(8, founded()))), u = SettlementIndex.unit(SettlementIndex.mix(q.seed, 7, 1)), v = SettlementIndex.unit(SettlementIndex.mix(q.seed, 7, 2));
            double rich = wealth + 0.4 * (0.5 - here) + (q.rank == 0 ? 0.1 : -0.12) + 0.5 * (u - 0.5);
            q.wealth = rich < 0.3 ? 0 : rich > 0.78 ? 2 : 1;
            // a house or two in every place is let go, at the edge rather than in the middle
            q.repair = q.wealth == 2 ? v < 0.35 ? 3 : 2 : v < (q.wealth == 0 ? 0.3 : 0.12) ? (v < 0.05 * here && !q.type.counts() ? 0 : 1) : 2;
            // storeys as the land is worth them: by the size the place had when the house came, so that it keeps them
            int then = Math.max(founded(), q.age);
            if (!q.type.dwelling() || !q.type.joinable || then < 40) return;
            double near = Math.max(0, 1 - q.out / Math.max(24, heart(then) + 12));
            double want = (q.rank <= 0 ? 1.7 : 1.4) + (then >= 60 ? 1.9 : 1.1) * near + 0.25 * (wealth - 0.5) + 0.9 * (SettlementIndex.unit(SettlementIndex.mix(q.seed, 7, 3)) - 0.5) + (q.type == BuildingType.TENEMENT ? 1 : 0);
            // five only on the square of a large town, four in its closed middle
            int cap = then >= 80 && wealth > 0.5 && q.way != null && q.way.rank == -1 ? 5 : then >= 60 && q.out < heart(then) ? 4 : 3;
            q.floors = (int) Math.max(q.type == BuildingType.TENEMENT ? 3 : 1, Math.min(Math.min(cap, most(q)), Math.round(want)));
        }

        /** Storeys that are built in a region: snow and timber, or mud brick, set limits. */
        private int most(Plot q) {
            return switch (p.palette.tradition()) {
                case STEPPE, SAVANNA -> 3;
                case BOREAL -> q.way != null && q.way.rank == -1 ? 4 : 3;
                case WET_HILLS, HIGHLAND -> 4;
                default -> 5;
            };
        }

        SettlementPlan finish(int n) {
            l.smooth(24);
            l.even();
            relay();
            Earthworks.run(l, pal, s.seed(), true, false);
            l.cart = null;
            for (Way w : ways) if (w.carts()) l.carts(w.r);
            l.emit();
            for (Plot q : plots) if (!q.gone && q.type == BuildingType.GATEHOUSE)
                for (int lz = 0; lz < q.d; lz++) for (int lx = 0; lx < q.w; lx++) l.o.under(q.wx(lx, lz), q.wz(lx, lz), q.gy + 4);
            p.gx0 = t.x0;
            p.gz0 = t.z0;
            p.gw = t.w;
            p.gh = t.h;
            p.kind = l.kind;
            p.age = l.age;
            p.reserved = l.reserved;
            p.ground = t.g;
            p.work = l.o.bake();
            // a house looks the same however far the place has grown since
            plots.forEach(this::standing);
            later.forEach(this::standing);
            for (Plot q : plots) p.buildings.add(q.site(t, p.palette, n));
            if (p.light != null) p.buildings.add(p.light);
            for (Plot q : later) p.next.add(q.site(t, p.palette, n));
            for (Step e : history) p.history.add(new SettlementPlan.Entry(e.number(), e.why(), sites(e.gone(), n), sites(e.came(), n)));
            p.parcel = parcel == null ? p.parcel : parcel;
            for (Way w : ways) {
                if (buried(w)) continue;
                int k = Math.max(2, w.r.n / 3);
                double[] x = new double[k], z = new double[k], y = new double[k];
                for (int i = 0; i < k; i++) {
                    int j = i * (w.r.n - 1) / (k - 1);
                    x[i] = w.r.x[j];
                    z[i] = w.r.z[j];
                    int c = t.near((int) Math.floor(x[i]), (int) Math.floor(z[i]));
                    y[i] = Layout.walk(l.kind[c]) && w.r.spanAt(j) == null ? l.lv[c] / 2.0 : w.r.y[j];
                }
                p.streets.add(new SettlementPlan.Street(w.rank, x, z, y, w.link == null ? 0 : w.link.key, w.age));
            }
            for (Crossings.Path c : crossings.paths) p.streets.add(new SettlementPlan.Street(2, c.x(), c.z(), c.y(), 0, c.age()));
            for (Plaza q : plazas) {
                int x = (int) Math.floor(q.cx), z = (int) Math.floor(q.cz);
                p.squares.add(new SettlementPlan.Square(q.kind.name(), q.xs, q.zs, x, (q.lv(x, z) + 1) >> 1, z, q.area, q.stage, q.upkeep, q.born, List.of(q.look)));
            }
            // the streets along the water, for people to walk on
            for (Quay q : quays)
                for (int a = q.a0; a <= q.a1; a++) {
                    if (!q.at(a)) continue;
                    int e = a, age = 0;
                    while (q.at(e + 1)) e++;
                    for (int c = a; c <= e; c++) age = Math.max(age, q.built[c - q.a0] - 1);
                    if (e - a >= 5) {
                        int[] row = rows(q, a, e);
                        List<int[]> way = new ArrayList<>();
                        for (int c = 0; c < row.length; c++) {
                            // where the front springs back or forward the way turns a corner, on the side that is open, and does not cut across it
                            int shift = c == 0 ? 0 : Math.abs(row[c] - row[c - 1]);
                            if (shift > 0) {
                                int here = across(q, a + c, row[c - 1], row[c]), before = across(q, a + c - 1, row[c - 1], row[c]);
                                if (shift > 1 && Math.min(here, before) >= 60) {   // no way on: another one begins behind it
                                    along(way, age);
                                    way = new ArrayList<>();
                                } else if (shift > 1 || here != before) way.add(here <= before ? new int[]{q.px(a + c, row[c - 1]), q.pz(a + c, row[c - 1])} : new int[]{q.px(a + c - 1, row[c]), q.pz(a + c - 1, row[c])});
                            }
                            way.add(new int[]{q.px(a + c, row[c]), q.pz(a + c, row[c])});
                        }
                        along(way, age);
                    }
                    a = e;
                }
            return p;
        }

        /**
         * A way along a quay or a terrace, through the middle of its columns. Where the ramp of a bridge lies across it, it
         * goes round before the ramp; where that is not possible, one way ends there and another begins behind.
         */
        private void along(List<int[]> way, int age) {
            for (int c = 0; c + 1 < way.size(); c++) {
                if (goes(way.get(c), way.get(c + 1))) continue;
                int a = c, b = c + 1;
                while (a > 0 && l.at(way.get(a)[0], way.get(a)[1]) == Layout.BRIDGE) a--;
                while (b < way.size() - 1 && l.at(way.get(b)[0], way.get(b)[1]) == Layout.BRIDGE) b++;
                List<int[]> round = round(way.get(a), way.get(b)), rest = way.subList(b, way.size());
                if (round == null) {
                    straight(way.subList(0, a + 1), age);
                    along(new ArrayList<>(rest), age);
                    return;
                }
                List<int[]> all = new ArrayList<>(way.subList(0, a));
                all.addAll(round);
                c = all.size() - 2;
                all.addAll(rest.subList(1, rest.size()));
                way = all;
            }
            straight(way, age);
        }

        /** Whether one walks from a column into the one beside it: no more than half a block up or down, and nothing in the way. */
        private boolean goes(int[] a, int[] b) {
            return Math.abs(tread(a[0], a[1]) - tread(b[0], b[1])) <= 1;
        }

        /** The level in half blocks on which one stands in a column; far away where nobody can. */
        private int tread(int x, int z) {
            if (!t.in(x, z)) return 1 << 20;
            if (l.at(x, z) == Layout.NONE) return t.wy[t.i(x, z)] == Terrain.DRY ? 2 * t.ground(x, z) : 1 << 20;
            return l.walkable(x, z) && !stands(x, z) ? l.lv[t.i(x, z)] : 1 << 20;
        }

        /** The shortest way on foot from one column to another round what lies between them, both included; null without one of 40 steps. */
        private List<int[]> round(int[] a, int[] b) {
            final int R = 26, W = 2 * R + 1;
            int ox = (a[0] + b[0] >> 1) - R, oz = (a[1] + b[1] >> 1) - R, to = (b[1] - oz) * W + b[0] - ox;
            if (Math.abs(a[0] - b[0]) >= 2 * R - 8 || Math.abs(a[1] - b[1]) >= 2 * R - 8) return null;
            int[] from = new int[W * W], line = new int[W * W];
            java.util.Arrays.fill(from, -1);
            int n = 1, step = 0;
            line[0] = (a[1] - oz) * W + a[0] - ox;
            from[line[0]] = line[0];
            for (int e = 0, end = 1; e < n && from[to] < 0; e++) {
                if (e == end) {
                    end = n;
                    if (++step >= 40) return null;
                }
                int i = line[e], x = i % W, z = i / W, y = tread(ox + x, oz + z);
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    int nx = x + d.getStepX(), nz = z + d.getStepZ(), j = nz * W + nx;
                    if (nx < 0 || nz < 0 || nx >= W || nz >= W || from[j] >= 0 || Math.abs(tread(ox + nx, oz + nz) - y) > 1) continue;
                    from[j] = i;
                    line[n++] = j;
                }
            }
            if (from[to] < 0) return null;
            List<int[]> way = new ArrayList<>();
            for (int i = to; ; i = from[i]) {
                way.add(0, new int[]{ox + i % W, oz + i / W});
                if (from[i] == i) return way;
            }
        }

        private void straight(List<int[]> way, int age) {
            int k = way.size();
            if (k < 3) return;
            double[] x = new double[k], z = new double[k], y = new double[k];
            for (int c = 0; c < k; c++) {
                int cx = way.get(c)[0], cz = way.get(c)[1];
                x[c] = cx + 0.5;
                z[c] = cz + 0.5;
                y[c] = l.at(cx, cz) == Layout.NONE ? t.ground(cx, cz) : l.lv[t.near(cx, cz)] / 2.0;
            }
            p.streets.add(new SettlementPlan.Street(1, x, z, y, 0, age));
        }

        /** What is in the way of who crosses a quay or a terrace at {@code a} from one row to another: 60 and more where nobody gets through. */
        private int across(Quay q, int a, int from, int to) {
            int all = 0, y = Integer.MIN_VALUE;
            for (int w = from, s = Integer.signum(to - from); ; w += s) {
                int x = q.px(a, w), z = q.pz(a, w);
                if (!t.in(x, z)) return 60;
                boolean bare = l.at(x, z) == Layout.NONE && t.wy[t.i(x, z)] == Terrain.DRY, wall = !bare && stands(x, z);
                int g = 2 * t.ground(x, z), h = bare ? g : l.lv[t.i(x, z)];
                if (!bare && !l.walkable(x, z) || wall || y != Integer.MIN_VALUE && Math.abs(h - y) > 2) return 60;
                all += (bare ? 2 : l.taken(x, z) || pier(x, z) ? 20 : 0) + (y != Integer.MIN_VALUE && Math.abs(h - y) == 2 ? 10 : 0);
                y = h;
                if (w == to) return Math.min(all, 59);
            }
        }

        /** Whether something stands in a column of the paving that one does not step over. */
        private boolean stands(int x, int z) {
            net.minecraft.world.level.block.state.BlockState b = l.o.get(x, l.lv[t.i(x, z)] + 1 >> 1, z);
            return b != null && b.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).max(Direction.Axis.Y) > 0.6;
        }

        /** Whether the parapet of a bridge or something on it stands in a column. */
        private boolean pier(int x, int z) {
            if (l.at(x, z) != Layout.BRIDGE) return false;
            int c = t.i(x, z);
            for (int d : new int[]{1, -1, t.w, -t.w}) if (c + d >= 0 && c + d < t.w * t.h && l.kind[c + d] == Layout.BRIDGE && l.lv[c + d] == l.lv[c] - 2) return true;
            net.minecraft.world.level.block.state.BlockState b = l.o.get(x, l.lv[c] + 1 >> 1, z);
            return b != null && !b.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).isEmpty();
        }

        /** The rows of a quay to walk in from {@code a} to {@code e}: beside what stands on it, near the middle, and one row to the side at a time. */
        private int[] rows(Quay q, int a, int e) {
            int k = e - a + 1, m = q.deep;   // row j lies at mid + j - m / 2
            double[][] shut = new double[k][m];
            for (int i = 0; i < k; i++) for (int j = 0; j < m; j++) {
                int w = q.mid(a + i) + j - m / 2, x = q.px(a + i, w), z = q.pz(a + i, w);
                shut[i][j] = w >= q.frontAt(a + i) || !t.in(x, z) || !l.walkable(x, z) ? 60 : l.taken(x, z) || pier(x, z) ? 40 : 0;
            }
            double[] c = new double[m];
            byte[][] from = new byte[k][m];
            for (int i = 0; i < k; i++) {
                double[] o = c;
                c = new double[m];
                for (int j = 0; j < m; j++) {
                    double least = i == 0 ? 0 : 1e9;
                    int best = j;
                    // to the side only where neither corner is in the way, and more than one row only where the front of the quay springs
                    for (int p = 0, shift = i == 0 ? 0 : q.mid(a + i) - q.mid(a + i - 1); p < m && i > 0; p++) {
                        int d = Math.abs(j + shift - p), here = p - shift, there = j + shift;   // the row before in this column, this row in the column before
                        double v = o[p] + (d == 0 ? 0 : 25 * (d - 1) + 0.7 + 0.5 * ((here < 0 || here >= m ? 60 : shut[i][here]) + (there < 0 || there >= m ? 60 : shut[i - 1][there])));
                        if (v >= least) continue;
                        least = v;
                        best = p;
                    }
                    from[i][j] = (byte) best;
                    c[j] = least + 0.4 * Math.abs(j - m / 2) + shut[i][j];
                }
            }
            int[] w = new int[k];
            int j = 0;
            for (int o = 1; o < m; o++) if (c[o] < c[j]) j = o;
            for (int i = k - 1; i >= 0; i--) {
                w[i] = q.mid(a + i) + j - m / 2;
                j = from[i][j];
            }
            return w;
        }

        /** Whether a lane is no more than a stub that houses and the street it leaves have covered: nobody walks there. */
        private boolean buried(Way w) {
            if (w.rank < 1 || w.r.length() > 12) return false;
            for (int i = 0; i < w.r.n; i++) if (t.in((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i])) && l.owner[t.i((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]))] == w.owner) return false;
            return true;
        }

        private List<BuildingSite> sites(List<Plot> ps, int n) {
            List<BuildingSite> out = new ArrayList<>();
            for (Plot q : ps) out.add(q.site(t, p.palette, n));
            return out;
        }

        // ============================================================================================ the land

        /** The fields: between the roads that were there first. */
        private void land(int n) {
            p.land = new Land(Land.most(n));
            double far = Land.bound(Math.max(n, p.placedBuildings)) + 60;
            int w = 0;
            for (RoadNetwork.PlacedLink pl : RoadNetwork.enabled() ? RoadNetwork.linksOf(s) : List.<RoadNetwork.PlacedLink>of()) {
                RoadNetwork.Link k = pl.l();
                boolean a = k.a.id() == s.id();
                int m = k.xs.length, shift = a ? 0 : -k.bShift;
                List<double[]> c = new ArrayList<>();
                for (int i = 0; i < m; i++) {
                    double x = k.xs[a ? i : m - 1 - i] + shift, z = k.zs[a ? i : m - 1 - i];
                    c.add(0, new double[]{x, z});
                    if (Math.hypot(x - s.x(), z - s.z()) > far) break;
                }
                double[] rx = new double[c.size()], rz = new double[c.size()];
                for (int i = 0; i < rx.length; i++) {
                    rx[i] = c.get(i)[0];
                    rz[i] = c.get(i)[1];
                }
                p.land.roads.add(new FieldNet.Road(rx, rz, w++));
            }
            p.land.choose(p, n, p.placedBuildings, Land.bound(s));
        }

        // ============================================================================================ no village here

        /** The country road beyond the first houses is not the place's to shape or to put things on. */
        private void leaveRoads() {
            country(0.8, (x, z) -> {
                if (!t.in(x, z) || l.at(x, z) != Layout.NONE) return;
                l.take(x, z);
                l.road.set(t.i(x, z));
            });
        }

        /** A site that holds no village: the roads meet at a signpost by an inn or chapel, or end at a lone farm. */
        void junction() {
            p.coreRadius = 60;
            p.radius = 0;
            p.targetBuildings = 3;
            double cx = p.centreX + 0.5, cz = p.centreZ + 0.5;
            if (entries.isEmpty() || t.wet(p.centreX, p.centreZ)) return;
            for (Entry e : entries) {
                Route.Params q = mainParams(e.cls());
                q.offAxis = 0.05;
                Way w = street(0, q, e.x(), e.z(), e.y(), e.in(), cx, cz, Double.NaN, Double.NaN, !ways.isEmpty(), 6, e.link(), e.cls());
                if (w == null) p.notes.add("no way in from " + Math.round(e.x() - cx) + "," + Math.round(e.z() - cz));
                else w.begins = 1e9;
            }
            boolean busy = entries.get(0).cls() <= RoadNetwork.TRUNK || entries.size() > 2;
            BuildingType[] lone = entries.size() == 1 ? new BuildingType[]{BuildingType.FARMHOUSE, BuildingType.BARN}
                    : busy ? new BuildingType[]{BuildingType.INN, BuildingType.WAYSIDE_CHAPEL}
                    : new BuildingType[]{rand() < 0.5 ? BuildingType.COTTAGE : BuildingType.WAYSIDE_CHAPEL};
            country();
            for (BuildingType b : lone) lone(b);
            doors();
            signpost();
        }

        boolean lone(BuildingType b) {
            for (Way w : ways)
                for (int sd = -1; sd <= 1; sd += 2)
                    for (int i = w.r.n - 8; i > 8 && i > w.r.n - 70; i -= 4) if (plot(w, i, sd, b, 2)) return true;
            return false;
        }
    }
}
