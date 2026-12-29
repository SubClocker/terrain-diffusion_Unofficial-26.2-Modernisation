package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;

/**
 * The light of a port: a mole with a tower on its head, which begins at the quay or at the shore beside it. The plan of the
 * port finds the place, for it knows the quays and what stands at the water. That is done in the history of the place at the
 * moment when all it was founded with stands: what comes later (houses, more quay, boats) keeps clear of the light, and the
 * light does not move when the place grows.
 */
final class HarbourLight {
    /** Who has one; replaceable for tools. */
    interface Source {
        CoastLights.Light of(SettlementIndex.Settlement s);
    }

    static volatile Source source = CoastLights::of;

    /** Deepest water a mole is heaped up in, blocks from the paths where it is still looked for, and how far the sea is looked over. */
    private static final int DEEP = 13, FAR = 70, OUT = 72, RAYS = 16;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    private record Spot(Plot at, double worth, int way, boolean quay) {
    }

    private final PlanGrowth r;
    private final Terrain t;
    private final Layout l;
    private final CoastLights.Light light;
    /** From the nearest street over open ground, and which neighbour leads there. */
    private final int[] way, from;

    private HarbourLight(PlanGrowth r, CoastLights.Light light) {
        this.r = r;
        this.light = light;
        t = r.t;
        l = r.l;
        way = new int[t.w * t.h];
        from = new int[t.w * t.h];
        ways();
    }

    /** Puts the light into the plan of a port that has one; {@link SettlementPlan#light}. */
    static void place(PlanGrowth r) {
        CoastLights.Light light = source.of(r.s);
        if (light == null) return;
        int wealth = light.wealth() < 0.3 ? 0 : light.wealth() < 0.7 ? 1 : 2;
        boolean stone = false;   // no wooden jetty at a quay of stone
        for (Quay q : r.quays) stone |= !q.river && (q.kind == Quay.Kind.STONE || q.kind == Quay.Kind.RUBBLE);
        HarbourLight h = new HarbourLight(r, light);
        double q = SettlementIndex.unit(SettlementIndex.mix(light.seed(), 21, 1));
        // a smaller one where the larger does not fit
        for (int v : wealth == 0 ? new int[]{stone ? 1 : 2} : wealth == 2 || q < 0.4 ? new int[]{0, 1} : new int[]{1}) if (h.build(v, wealth)) return;
        r.p.notes.add("no place for the light");
        CoastLights.built(light, null);
    }

    private void ways() {
        Arrays.fill(way, Integer.MAX_VALUE);
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        for (int i = 0; i < way.length; i++)
            if (Layout.walk(l.kind[i]) && l.kind[i] != Layout.BRIDGE) {
                way[i] = 0;
                from[i] = i;
                q.enqueue(i);
            }
        while (!q.isEmpty()) {
            int i = q.dequeueInt();
            if (way[i] >= FAR) continue;
            for (int d = 0; d < 4; d++) {
                int x = i % t.w + DX[d], z = i / t.w + DZ[d], j = z * t.w + x;
                if (x < 0 || z < 0 || x >= t.w || z >= t.h || way[j] != Integer.MAX_VALUE || t.wy[j] != Terrain.DRY || Math.abs(t.g[j] - t.g[i]) > 2) continue;
                if (l.kind[j] != Layout.NONE) continue;
                way[j] = way[i] + 1;
                from[j] = i;
                q.enqueue(j);
            }
        }
    }

    private boolean build(int v, int wealth) {
        List<Spot> all = new ArrayList<>();
        for (int z = t.z0 + 4; z < t.z0 + t.h - 4; z++)
            for (int x = t.x0 + 4; x < t.x0 + t.w - 4; x++) {
                int i = t.i(x, z);
                if (!t.sea[i] || l.kind[i] != Layout.NONE) continue;
                for (Direction out : Direction.Plane.HORIZONTAL) {
                    int b = t.i(x - out.getStepX(), z - out.getStepZ());
                    if (way[b] > FAR || l.kind[b] != Layout.QUAY_EDGE && (l.kind[b] != Layout.NONE || t.wy[b] != Terrain.DRY || t.g[b] > t.wy[i] + 2)) continue;
                    Spot s = spot(v, x, z, out, b);
                    if (s != null) all.add(s);
                }
            }
        all.sort(Comparator.comparingDouble(s -> -s.worth));
        for (int k = 0; k < Math.min(6, all.size()); k++) if (build(all.get(k), wealth)) return true;
        return false;
    }

    /** A mole from the water column (x, z) outwards, and what speaks for it; null where it cannot be. */
    private Spot spot(int v, int x, int z, Direction out, int back) {
        int i = t.i(x, z), wl = t.wy[i];
        boolean quay = l.kind[back] == Layout.QUAY_EDGE;
        if (quay && l.lv[back] != 2 * (wl + 1)) return null;
        Plot q = Plot.of(BuildingType.HARBOUR_LIGHT, v, out.getOpposite(), wl + 1);
        int mid = q.w / 2, head = q.w / 2 - 1;
        q.minX = x - q.wx(mid, 0);
        q.minZ = z - q.wz(mid, 0);
        if (!t.in(q.minX - 6, q.minZ - 6) || !t.in(q.minX + q.sizeX() + 5, q.minZ + q.sizeZ() + 5)) return null;
        // it joins the land with its whole width
        for (int a = -2; a <= 2; a++) {
            int k = t.near(q.wx(mid + a, -1), q.wz(mid + a, -1));
            if (quay ? l.kind[k] != Layout.QUAY_EDGE || l.lv[k] != l.lv[back] : l.kind[k] != Layout.NONE || t.wy[k] != Terrain.DRY && a * a < 4 || t.g[k] > wl + 3) return null;
        }
        for (int lz = 0; lz < q.d + 5; lz++)
            for (int lx = -2; lx < q.w + 2; lx++) {
                int k = t.i(q.wx(lx, lz), q.wz(lx, lz)), a = Math.abs(lx - mid);
                if (l.kind[k] != Layout.NONE && (a < head || lz > 2)) return null;
                boolean stone = a <= 3 || lz > q.d - q.w - 1;
                if (lz < 4 && t.wy[k] == Terrain.DRY && t.g[k] <= wl + 2) continue;
                if (t.wy[k] != wl ? stone && lx >= 0 && lx < q.w : stone && wl - t.g[k] > DEEP) return null;
            }
        double[] open = open(q.wx(mid, q.d - mid), q.wz(mid, q.d - mid));
        if (open[2] < 0.3) return null;
        double worth = (0.2 + open[2]) / (1 + way[back] / 25.0);
        if (quay) {
            // at one end of the quay rather than in the middle, where it would part the berths
            int m = 0, n = 0, bx = x - out.getStepX(), bz = z - out.getStepZ();
            Direction side = out.getClockWise();
            while (edge(bx + side.getStepX() * (m + 1), bz + side.getStepZ() * (m + 1), side)) m++;
            while (edge(bx - side.getStepX() * (n + 1), bz - side.getStepZ() * (n + 1), side)) n++;
            worth *= 1.5 * (0.5 + 0.5 * Math.abs(m - n) / Math.max(1.0, m + n));
        }
        return new Spot(q, worth * (0.95 + 0.05 * SettlementIndex.unit(SettlementIndex.mix(light.seed(), x, z))), way[back], quay);
    }

    /** Whether the front of a quay goes on at a column or, where it steps back or out, within four of it. */
    private boolean edge(int x, int z, Direction side) {
        for (int k = 0; k <= 4; k++)
            for (int s = -1; s <= 1; s += 2) {
                int a = x + side.getStepZ() * k * s, b = z + side.getStepX() * k * s;
                if (t.in(a, b) && l.at(a, b) == Layout.QUAY_EDGE) return true;
            }
        return false;
    }

    /** Where the sea lies open round a point: the sum of the directions, and their share. */
    private double[] open(int x, int z) {
        double ox = 0, oz = 0;
        int n = 0;
        for (int a = 0; a < RAYS; a++) {
            double c = Math.cos(2 * Math.PI * a / RAYS), s = Math.sin(2 * Math.PI * a / RAYS);
            boolean sea = true;
            for (int k = 14; k <= OUT && sea; k += 4) {
                int px = x + (int) Math.round(c * k), pz = z + (int) Math.round(s * k);
                if (!t.in(px, pz)) break;
                sea = t.sea[t.i(px, pz)];
            }
            if (!sea) continue;
            ox += c;
            oz += s;
            n++;
        }
        return new double[]{ox, oz, n / (double) RAYS};
    }

    private boolean build(Spot s, int wealth) {
        Plot q = s.at;
        int mid = q.w / 2, bx = q.wx(mid, -1), bz = q.wz(mid, -1);
        if (!s.quay && s.way > 0 && !path(bx, bz, q, wealth)) return false;
        q.seed = light.seed();
        q.wealth = wealth;
        q.repair = 2;
        int height = LightSearch.low(light), x = q.wx(mid, q.d - mid), z = q.wz(mid, q.d - mid);
        double[] open = open(x, z);
        CoastLights.Lamp lamp = LightSearch.harbour(light, height + 2, (x - r.s.waterX()) * open[1] - (z - r.s.waterZ()) * open[0]);
        BuildingSite b = q.site(t, r.p.palette, r.founding).light(Math.max(4, height - 3) + (lamp.colour() == CoastLights.Colour.RED ? 100 : 300));
        for (int[] m : BuildingCatalogue.places(b))
            if (m[3] == BuildingCatalogue.PLACE_LIGHT) {
                x = b.worldX(m[0], m[2]);
                z = b.worldZ(m[0], m[2]);
            }
        // the way out and the head are walked on; boats and stages keep off the rest
        int half = q.variant == 2 ? 1 : 2, R = mid - 1, hz = q.d - 2 - R;
        for (int lz = -2; lz < q.d + 2; lz++)
            for (int lx = -2; lx < q.w + 2; lx++) {
                int a = lx - mid, c = lz - hz, px = q.wx(lx, lz), pz = q.wz(lx, lz);
                if (lz < 0 && Math.abs(a) > half + 1) continue;
                l.take(px, pz);
                if (lz >= 0 && (Math.abs(a) <= half && lz <= hz || a * a + c * c <= R * R + R) && l.at(px, pz) == Layout.NONE) l.claim(px, pz, Layout.JETTY, 2 * q.gy, 0);
            }
        r.p.light = b;
        CoastLights.built(light, new CoastLights.Site(light, CoastLights.Kind.HARBOUR, x, z, height, x, z, x, z, false, true, lamp));
        return true;
    }

    /** A footpath from the foot of the mole to the next street. */
    private boolean path(int x, int z, Plot q, int wealth) {
        int i = t.i(x, z), j = i;
        while (way[j] > 0) j = from[j];
        Route.Params a = r.laneParams();
        a.half = wealth == 0 ? 0.6 : 1.1;
        a.offAxis = 0;
        a.most = 7 * way[i] + 160;
        double gx = j % t.w + t.x0 + 0.5, gz = j / t.w + t.z0 + 0.5;
        Route w = way[i] < 5 ? Route.through(t, a, new double[]{x + 0.5, z + 0.5}, new double[]{gx, gz})
                : Route.find(t, a, x + 0.5, z + 0.5, Math.atan2(q.facing.getStepZ(), q.facing.getStepX()), gx, gz, Double.NaN, (cx, cz) ->
                !t.in(cx, cz) ? Float.POSITIVE_INFINITY : l.walkable(cx, cz) ? 0f : l.at(cx, cz) != Layout.NONE || l.taken(cx, cz) || t.wet(cx, cz) ? Float.POSITIVE_INFINITY : 0.2f);
        if (w == null) return false;
        w.grade(t, q.gy, l.lv[j] / 2.0);
        Paving.way(l, w, new Paving.Style(wealth == 0 ? Paving.Kind.TRAIL : Paving.Kind.GRAVEL, a.half, false, false, 0.7, r.damp, r.stones, r.pal, light.seed()), 0, w.n - 1, Layout.STREET, 990);
        if (l.at(x, z) == Layout.NONE) {
            l.claim(x, z, Layout.STREET, 2 * q.gy, 990);
            l.surface(x, z, Things.s(Blocks.GRAVEL), null, r.pal.rubble());
        }
        return true;
    }
}
