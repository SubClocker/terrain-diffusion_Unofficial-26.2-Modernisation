package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Second stage of a plan: its form, and the skeleton that is there before the first house, namely the waterfront, the
 * bridge, the market place and the roads that come in. Nothing here depends on how far the settlement has grown, only on
 * its ground, its seed and the size it was founded for.
 */
abstract class PlanStreets extends PlanMarket {
    /** A crossing of the river: along x or z, the other coordinate, first and last wet column, water level. */
    record Crossing(boolean alongX, int cross, int from, int to, int wl) {
        int width() {
            return Math.abs(to - from) + 1;
        }

        /** The same crossing seen from the other bank. */
        Crossing back() {
            return new Crossing(alongX, cross, to, from, wl);
        }
    }

    /** For tools: every inland site takes this form. */
    static volatile Form force;

    /** The river crossing the place grew at; null without one. {@code from} lies on the home bank. */
    Crossing river;
    /** A river too wide to bridge is crossed by a ferry. */
    boolean ferry;
    /** 1 on the home bank, 2 on the far bank, 0 elsewhere; null without a river. */
    byte[] bank;
    /** The far bridge head: where the street over the bridge ends. */
    double farX = Double.NaN, farZ;
    /** Part of the houses that stand on the far bank. */
    double farShare;
    /** Where two rivers meet a town has a third bank: the crossing that leads there, null without. {@code from} lies on bank 1 or 2. */
    Crossing second;
    /** The bridge head on the third bank, and the part of the houses that stand there. */
    double thirdX = Double.NaN, thirdZ, thirdShare;
    private Way secondWay;
    /** The meeting of the two rivers, and the bank between them; 0 without. */
    int tipX, tipZ, tipBank;

    PlanStreets(SettlementIndex.Settlement s) {
        super(s);
    }

    // ================================================================================================ form

    void chooseForm(int n, Tradition tr) {
        double u = rand(), sl = slope(p.centreX, p.centreZ, 42), v = rand();
        boolean fishing = s.livelihood().bySea();
        if ((n >= 6 || fishing) && (place == null || !place.crossing())) {
            harbour = shore(n);
            if (harbour != null && otherBank(harbour) && (place == null || !place.harbour()) && crossing(n)) {   // a wide river is a river still
                harbour = null;
                p.form = Form.BRIDGE;
                return;
            }
            if (harbour != null && (t.sea[t.near(harbour.px(0, harbour.frontAt(0) + 2), harbour.pz(0, harbour.frontAt(0) + 2))] || v < 0.5 || fishing || place != null && place.harbour())) {
                p.form = Form.PORT;
                adopt(harbour);
                return;
            }
            harbour = null;
        }
        if (n >= 6 && (place == null || !place.harbour()) && crossing(n)) {
            p.form = Form.BRIDGE;
            return;
        }
        if (n >= 18 && sl < 0.05 && v < 0.05) p.form = Form.PLANNED;
        else if (n < 8) p.form = Form.HAMLET;
        else if (sl > 0.15) p.form = Form.HILL;
        else p.form = switch (tr) {
                case STEPPE, SAVANNA -> u < 0.6 ? Form.STREET : u < 0.85 ? Form.GREEN : Form.SQUARE;
                case BOREAL, TROPICS -> u < 0.45 ? Form.STREET : u < 0.75 ? Form.GREEN : Form.SQUARE;
                case WET_HILLS, HIGHLAND -> u < 0.4 ? Form.STREET : u < 0.55 ? Form.GREEN : Form.SQUARE;
                default -> u < (n < 14 ? 0.5 : 0.15) ? Form.STREET : Form.SQUARE;
            };
        if (force != null) p.form = force;
    }

    // ================================================================================================ the water's edge

    /** Looks for open water down one of the four axes, and draws the front of a quay along its shore in straight pieces. */
    private Quay shore(int n) {
        int dist = 999;
        Direction sea = null;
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
            if (at < 18 || at >= dist) continue;
            dist = at;
            sea = d;
        }
        if (sea == null) return null;
        int wy = t.wy[t.i(p.centreX + sea.getStepX() * dist, p.centreZ + sea.getStepZ() * dist)], A = Math.min(110, half() - 24);
        Quay all = new Quay(p.centreX, p.centreZ, sea, -A, A, wy, wy + 1, quayDeep(quayKind(n)) + 1, quayKind(n), false);
        int[] sh = waterline(all, dist, 26, 8);
        if (sh[A] == NO) return null;
        // it follows the shore; at the mouth of a river or a stream, and where a bar lies before it, it stops and goes on beyond
        boolean[] on = new boolean[sh.length];
        on[A] = true;
        int a0 = 0, a1 = 0;
        for (int dir = -1; dir <= 1; dir += 2)
            for (int a = dir, last = sh[A], miss = 0; a >= -A && a <= A && miss <= 26; a += dir) {
                if (sh[a + A] == NO || Math.abs(sh[a + A] - last) > 4 + miss / 2) {
                    miss++;
                    continue;
                }
                last = sh[a + A];
                miss = 0;
                on[a + A] = true;
                a0 = Math.min(a0, a);
                a1 = Math.max(a1, a);
            }
        if (a1 - a0 < 14) return null;
        Quay q = new Quay(p.centreX, p.centreZ, sea, a0, a1, wy, wy + 1, all.deep, all.kind, false);
        if (!t.sea[t.i(all.px(0, sh[A]), all.pz(0, sh[A]))]) {
            // a river keeps its width: the wall stands on the last dry columns
            for (int a = a0, last = sh[A] - 1; a <= a1; a++) {
                int m = 999;
                for (int e = -2; e <= 2; e++) if (a + e >= a0 && a + e <= a1 && on[a + e + A]) m = Math.min(m, sh[a + e + A]);
                q.front[a - a0] = m == 999 ? last : m - 1;
                q.ok[a - a0] = on[a + A] && (a == a0 || Math.abs(q.front[a - a0] - last) <= 2);
                last = q.front[a - a0];
            }
            firm(q);
            return q;
        }
        // straight pieces standing on the bed, worked out from the middle to either side
        for (int dir = -1; dir <= 1; dir += 2)
            for (int a = dir < 0 ? -1 : 0, f = sh[A]; a >= a0 && a <= a1; ) {
                if (!on[a + A]) {
                    q.front[a - a0] = f;
                    a += dir;
                    continue;
                }
                int most = 1;
                while (a + dir * most >= a0 && a + dir * most <= a1 && on[a + dir * most + A]) most++;
                int len = Math.min(most, 9 + (int) (rand() * 9)), lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                if (most - len < 6) len = most;
                for (int k = 0; k < len; k++) {
                    lo = Math.min(lo, sh[a + dir * k + A]);
                    hi = Math.max(hi, sh[a + dir * k + A]);
                }
                f = Math.min(hi + 1, lo + 4);
                for (int k = 0; k < len; k++) {
                    q.front[a + dir * k - a0] = f;
                    q.ok[a + dir * k - a0] = true;
                }
                a += dir * len;
            }
        firm(q);
        return q;
    }

    /** Whether the water before a quay is a river: fresh, and with land again on its far side. */
    private boolean otherBank(Quay q) {
        int seen = 0, land = 0;
        for (int a = Math.max(q.a0, -40); a <= Math.min(q.a1, 40); a += 8) {
            int k = q.frontAt(a) + 3;
            if (t.sea[t.near(q.px(a, k), q.pz(a, k))]) return false;
            seen++;
            while (k < q.frontAt(a) + 72 && t.in(q.px(a, k), q.pz(a, k)) && t.wet(q.px(a, k), q.pz(a, k))) k++;
            if (k < q.frontAt(a) + 72 && t.in(q.px(a, k), q.pz(a, k))) land++;
        }
        return 2 * land > seen;
    }

    /** Blocks from the centre to the nearest edge of the ground at hand. */
    int half() {
        return Math.min(Math.min(p.centreX - t.x0, t.x0 + t.w - p.centreX), Math.min(p.centreZ - t.z0, t.z0 + t.h - p.centreZ));
    }

    /** Where the bank can carry a street: not under a cliff, nor in deep water. */
    private void firm(Quay q) {
        for (int a = q.a0; a <= q.a1; a++) {
            int f = q.frontAt(a), y = q.yAt(a), back = t.ground(q.px(a, f - q.deep), q.pz(a, f - q.deep)) - y;
            // a stream that comes out here, or an arm of the river behind the bank, stays open
            for (int k = f - q.deep + 1; k <= f; k++) {
                int i = t.near(q.px(a, k), q.pz(a, k));
                if (t.wy[i] != Terrain.DRY && !t.sea[i]) q.ok[a - q.a0] = false;
            }
            q.ok[a - q.a0] = q.ok[a - q.a0] && back <= (q.river ? 4 : 9) && back >= -4 && t.ground(q.px(a, f), q.pz(a, f)) > q.waterY - 11 && t.in(q.px(a, f + 6), q.pz(a, f + 6)) && t.in(q.px(a, f - 16), q.pz(a, f - 16));
        }
    }

    /** Makes a line part of the plan. */
    private void adopt(Quay q) {
        quays.add(q);
        p.hasQuay = true;
        strip(q, true);
    }

    /** Keeps the line of a quay free where it is not built yet, or gives it back. */
    void strip(Quay q, boolean on) {
        for (int a = q.a0; a <= q.a1; a++) {
            if (!q.ok[a - q.a0] || q.at(a)) continue;
            for (int k = q.frontAt(a) - q.deep + 1; k <= q.frontAt(a); k++) {
                int x = q.px(a, k), z = q.pz(a, k);
                if (t.in(x, z) && (!on || l.at(x, z) == Layout.NONE)) l.reserved[t.i(x, z)] = on;
            }
        }
    }

    /** Trodden bank, then a wall of rubble or piles where timber is cheap, dressed stone in a well-to-do town. */
    Quay.Kind quayKind(int n) {
        Tradition tr = pal.tradition();
        boolean wood = tr == Tradition.BOREAL || tr == Tradition.WET_HILLS || tr == Tradition.TROPICS;
        return n < 10 ? Quay.Kind.BANK : wealth > 0.45 && n >= 18 ? Quay.Kind.STONE : wood ? Quay.Kind.TIMBER : Quay.Kind.RUBBLE;
    }

    int quayDeep(Quay.Kind k) {
        return switch (k) {
            case BANK, RUBBLE -> 3;
            case TIMBER -> 4;
            default -> wealth > 0.7 ? 6 : 5;
        };
    }

    private static final int NO = -999;

    /** First wet column of each {@code a} within {@code reach} of row {@code near}, with {@code open} wet columns behind it; NO without. */
    private int[] waterline(Quay q, int near, int reach, int open) {
        int[] sh = new int[q.a1 - q.a0 + 1];
        Arrays.fill(sh, NO);
        for (int a = q.a0; a <= q.a1; a++)
            for (int k = q.river ? near - reach : Math.max(2, near - reach); k < near + reach; k++) {
                if (!t.in(q.px(a, k + open), q.pz(a, k + open))) break;
                int i = t.near(q.px(a, k), q.pz(a, k));
                if (t.wy[i] == Terrain.DRY) continue;
                // water that comes from behind is the mouth of a river, or the shore lies out of reach
                boolean shore = true;
                for (int b = 1; b <= 3 && shore; b++) shore = t.wy[t.near(q.px(a, k - b), q.pz(a, k - b))] == Terrain.DRY;
                if (!shore) {
                    if (k == (q.river ? near - reach : Math.max(2, near - reach)) || Math.abs(t.wy[i] - q.waterY) <= 1) break;
                    continue;
                }
                if (Math.abs(t.wy[i] - q.waterY) <= (q.river ? 1 : 0) && t.wet(q.px(a, k + open / 2), q.pz(a, k + open / 2)) && t.wet(q.px(a, k + open), q.pz(a, k + open))) {
                    sh[a - q.a0] = k;
                    break;
                }
            }
        return sh;
    }

    /** Takes the columns {@code from} to {@code to} of a quay into the layout: from now on they are street. */
    @Override
    void quay(Quay q, int from, int to) {
        for (int a = Math.min(from, to); a <= Math.max(from, to); a++) {
            if (!q.could(a) || q.at(a)) continue;
            q.built[a - q.a0] = (short) (l.now + 1);
            int f = q.frontAt(a), L = q.lvAt(a);
            for (int k = f - q.deep + 1; k <= f; k++) {
                int x = q.px(a, k), z = q.pz(a, k), i = t.i(x, z);
                if (l.kind[i] != Layout.NONE) continue;
                boolean edge = q.edge(a, k);
                l.claim(x, z, edge ? Layout.QUAY_EDGE : Layout.QUAY, L, 0);
                double u = SettlementIndex.unit(SettlementIndex.mix(s.seed() + 9, x, z)), v = Layout.noise(x, z, 5, s.seed());
                boolean slab = !edge && u < (v < 0.42 ? 0.06 : v < 0.5 ? 0.45 : 0.9);   // relaid here and there with the second stone, in patches; light stone in the kerb only
                BlockState top = switch (q.kind) {
                    case STONE -> edge ? soft() ? stones.drain() : stones.flag() : slab ? stones.other() : u > 1 - 0.1 * damp ? stones.mossy() : stones.sett();
                    case TIMBER -> edge || k == f - 1 ? pal.planks() : paved ? stones.sett() : Things.s(Blocks.GRAVEL);
                    case RUBBLE -> edge ? stones.sett() : v < 0.3 ? Things.s(Blocks.DIRT_PATH) : u < 0.12 ? Things.s(Blocks.COBBLESTONE) : Things.s(Blocks.GRAVEL);
                    default -> edge ? Things.s(Blocks.COARSE_DIRT) : v < 0.4 ? Things.s(Blocks.GRAVEL) : Things.s(Blocks.DIRT_PATH);
                };
                BlockState half = switch (q.kind) {
                    case STONE -> edge ? soft() ? stones.drainSlab() : stones.flagSlab() : slab ? stones.otherSlab() : stones.settSlab();
                    case TIMBER -> edge || k == f - 1 ? pal.woodSlab() : stones.settSlab();
                    default -> stones.settSlab();
                };
                l.surface(x, z, top, half, pal.rubble());
            }
        }
    }

    /** Builds what stands of a quay, as one would: its wall or piles from the bed up, the fill behind, then the surface. */
    void wall(Quay q) {
        // light stone does not darken where it is wet: there the foot of the wall is laid of a harder, darker one
        boolean light = soft();
        for (int a = q.a0; a <= q.a1; a++) {
            if (!q.at(a)) continue;
            int f = q.frontAt(a);
            for (int k = f - q.deep + 1; k <= f; k++) {
                int x = q.px(a, k), z = q.pz(a, k), i = t.i(x, z);
                if (l.kind[i] != Layout.QUAY && l.kind[i] != Layout.QUAY_EDGE) continue;
                boolean edge = q.edge(a, k), wet = t.wy[i] != Terrain.DRY, open = !q.at(a - 1) || !q.at(a + 1);
                if (!wet && !edge) continue;
                int L = l.lv[i], y1 = L >> 1;
                boolean post = edge && Math.floorMod(a, 3) == 0;
                l.o.stage = edge ? 1 : 2;           // the wall in courses, then what lies behind it
                for (int y = t.g[i] - 3; y < y1 - 1; y++) {
                    int over = y - q.waterY + 1;
                    double wetness = Stonework.damp(pal, over + 1, q.sea, false, 0);
                    l.o.set(x, y, z, switch (q.kind) {
                        case STONE -> light && edge && over <= 1 && y >= q.waterY - 3 ? foot(x, y, z, over) : edge || open ? Stonework.block(pal, edge && over >= 0 && !light ? Stonework.Use.DRESSED : Stonework.Use.RUBBLE, Stonework.Form.FULL, x, y, z, over, wetness, 0.3) : pal.rubble();
                        case RUBBLE -> edge || open ? Stonework.block(pal, Stonework.Use.RUBBLE, Stonework.Form.FULL, x, y, z, over, wetness, 0.5) : pal.rubble();
                        case TIMBER -> !edge ? pal.rubble() : post ? pal.log() : pal.planks();
                        default -> !edge ? Things.s(Blocks.DIRT) : post ? pal.log() : Things.s(Blocks.PACKED_MUD);
                    });
                }
                l.o.stage = 3;                      // the surface
                l.o.set(x, y1 - 1, z, (L & 1) == 0 ? l.top[i] : pal.rubble());
                if ((L & 1) == 1) l.o.set(x, y1, z, l.half[i]);
                for (int y = y1 + (L & 1); y < Math.max(y1 + 4, t.g[i] + 1); y++) l.o.set(x, y, z, Overlay.AIR);
            }
        }
        if (q.kind == Quay.Kind.STONE || q.kind == Quay.Kind.RUBBLE) footing(q);
        l.o.stage = 0;
    }

    /** What is left of the bank between a wall and the water: large stones thrown before its foot, turf only close to the wall. */
    private void footing(Quay q) {
        l.o.stage = 1;
        for (int a = q.a0; a <= q.a1; a++) {
            if (!q.at(a)) continue;
            int f = q.frontAt(a), n = 1;
            while (n < 6 && t.in(q.px(a, f + n), q.pz(a, f + n)) && !t.wet(q.px(a, f + n), q.pz(a, f + n))) n++;
            if (n == 6 || !t.in(q.px(a, f + n), q.pz(a, f + n))) continue;   // no water there
            for (int k = 1; k < n; k++) {
                int x = q.px(a, f + k), z = q.pz(a, f + k), i = t.i(x, z), g = t.g[i];
                if (l.kind[i] != Layout.NONE && l.kind[i] != Layout.BANK || l.trunk(x, z) || g > q.yAt(a) || g < q.waterY - 1) continue;
                double u = SettlementIndex.unit(SettlementIndex.mix(s.seed() + 23, x, z));
                boolean turf = k < n - 1 && u < 0.3 && !pal.arid();
                for (int y = g - 1; y > g - 4; y--) if (y < g - 1 || !turf) l.o.set(x, y, z, foot(x, y, z, y - q.waterY + 1));
                if (!turf) l.o.set(x, g, z, Overlay.AIR);
            }
        }
    }

    /** Whether the local stone is a soft and light one, of which nobody builds kerbs or what stands in water. */
    boolean soft() {
        return pal.rubbleStem().contains("sandstone") || pal.rubbleStem().contains("mud") || pal.rubbleStem().equals("diorite");
    }

    /** A stone of the dark foot of a quay wall, mossy at the water's level. */
    private BlockState foot(int x, int y, int z, int over) {
        double u = SettlementIndex.unit(SettlementIndex.mix(s.seed() + 17 + y, x, z));
        return over < 1 && u < 0.45 * damp ? stones.mossy() : u > 0.72 ? stones.other() : stones.sett();
    }

    // ================================================================================================ the crossing

    /**
     * The narrowest firm place near the centre where the river runs square to one of the axes; moves the centre to the
     * better of its two banks. False where there is none.
     */
    private boolean crossing(int n) {
        boolean given = place != null && place.crossing();
        int most = n < 9 ? 26 : n < 16 ? 40 : 64, px = given ? place.x() : p.centreX, pz = given ? place.z() : p.centreZ;
        double bc = 1e9;
        Crossing best = null;
        for (int o = 0; o < 2; o++) {
            boolean ax = o == 0;
            int mid = ax ? px : pz;
            for (int c = -44; c <= 44; c += 4) {
                // on the lattice of the path search, so that the bridge comes straight out of it
                int cross = ax ? t.z0 + 2 + Math.floorDiv(pz + c - t.z0 - 2, 4) * 4 : t.x0 + 2 + Math.floorDiv(px + c - t.x0 - 2, 4) * 4;
                for (int u = mid - 70; u < mid + 70; u++) {
                    if (!fresh(ax, u, cross)) continue;
                    int e = u;
                    while (e < mid + 160 && fresh(ax, e + 1, cross)) e++;
                    int w = e - u + 1, wl = t.wy[at(ax, u, cross)], u0 = u;
                    u = e;
                    if (w < 3 || w > 150 || !dryRun(ax, u0 - 1, cross, -1) || !dryRun(ax, e + 1, cross, 1)) continue;
                    double off = Math.hypot((u0 + e) / 2.0 - mid, c);
                    if (off > 66) continue;
                    int ga = t.g[at(ax, u0 - 5, cross)], gb = t.g[at(ax, e + 5, cross)];
                    if (ga - wl > 7 || gb - wl > 7) continue;
                    double skew = 0;
                    for (int q = -8; q <= 8; q += 16) {
                        int m = 0;
                        while (m < 30 && !fresh(ax, u0 - 6 + m, cross + q)) m++;
                        skew += Math.abs(m - 6) / 16.0;
                    }
                    double k = 1.1 * w + 14 * skew + 0.3 * off + 1.5 * Math.abs(ga - gb) + 1.5 * Math.max(0, Math.max(ga, gb) - wl - 4);
                    if (k >= bc) continue;
                    Crossing here = new Crossing(ax, cross, u0, e, wl);
                    // a town wants room for houses on both banks
                    if (n >= 14) k += 40 * Math.max(0, 0.4 - Math.min(ground(here, -1), ground(here, 1)));
                    if (k < bc) {
                        bc = k;
                        best = here;
                    }
                }
            }
        }
        if (best == null || best.width() > most && (n < 12 || rand() < 0.4)) return false;
        // the drier, wider and more level bank carries the older half
        double a = ground(best, -1), b = ground(best, 1);
        if (Math.max(a, b) < 0.35) return false;
        if (!homeOn(b > a ? best.back() : best, n)) return false;
        ferry = best.width() > most;
        double min = Math.min(a, b);
        farShare = ferry ? 0.12 : min < 0.25 ? 0 : 0.2 + 0.2 * Math.min(1, min) * rand();
        if (n >= 60 && !ferry && farShare > 0) farShare = 0.26 + 0.1 * rand();
        banks();
        if (n >= 24 && !ferry) second = other(n, most);
        if (second != null) {
            thirdShare = n >= 60 ? 0.22 + 0.1 * rand() : 0.12;
            banks();
            tip();
            // the old town stands on the point between the rivers where that has the room for it
            Crossing r1 = river, r2 = second;
            List<Crossing> kept = List.copyOf(others);
            if (tipBank > 1) {
                Crossing c = tipBank == 2 ? r1.back() : r2.back();
                int bx = p.centreX, bz = p.centreZ, by = p.centreY;
                if (ground(c, -1) > 0.35 && between(tipBank, n)) {
                    river = c;
                    second = null;
                    banks();
                    second = other(n, most);
                    if (second != null) {
                        banks();
                        tip();
                    }
                }
                if (second == null || tipBank != 1) {
                    river = r1;
                    second = r2;
                    others.clear();
                    others.addAll(kept);
                    p.centreX = bx;
                    p.centreY = by;
                    p.centreZ = bz;
                    banks();
                    tip();
                }
            }
        }
        return true;
    }

    /** Puts the centre behind the near end of a crossing; false where that is too far from the place on the map. */
    private boolean homeOn(Crossing c, int n) {
        int sg = c.to > c.from ? 1 : -1, back = Math.min(46, 30 + n / 5);
        int hx = c.alongX ? c.from - sg * back : c.cross, hz = c.alongX ? c.cross : c.from - sg * back;
        if (Math.hypot(hx - s.x(), hz - s.z()) > Math.max(2.2 * SITE_SEARCH, n >= 60 ? 130 : n >= 24 ? 100 : 0) || t.wet(hx, hz)) return false;
        river = c;
        p.centreX = hx;
        p.centreZ = hz;
        p.centreY = (int) Math.round(t.mean(hx, hz, 2));
        return true;
    }

    /** Puts the centre on the point between two rivers, back from its end where there is room on both sides. */
    private boolean between(int id, int n) {
        short[] dw = t.waterDistance();
        double best = 1e9;
        int bx = 0, bz = 0, want = n < 45 ? 50 : 64;
        for (int z = tipZ - 96; z <= tipZ + 96; z += 4)
            for (int x = tipX - 96; x <= tipX + 96; x += 4) {
                if (!t.in(x, z) || bankAt(x, z) != id || Math.hypot(x - s.x(), z - s.z()) > (n >= 60 ? 140 : 110)) continue;
                double d = Math.hypot(x - tipX, z - tipZ), wet = dw[t.i(x, z)] / 2.0;
                if (d < 36 || wet < 20) continue;
                double c = Math.abs(d - want) + 1.2 * Math.max(0, 34 - wet) + 100 * slope(x, z, 20);
                if (c >= best) continue;
                best = c;
                bx = x;
                bz = z;
            }
        if (best > 60) return false;
        p.centreX = bx;
        p.centreZ = bz;
        p.centreY = (int) Math.round(t.mean(bx, bz, 2));
        return true;
    }

    /** Where the two rivers of a confluence meet, and the bank between them: the one with the least land round that place. */
    private void tip() {
        tipBank = 0;
        int[][] far = new int[3][];
        for (int b = 0; b < 3; b++) far[b] = awayFrom((byte) (b + 1));
        int at = -1, least = 80;
        for (int i = 0; i < bank.length; i++) {
            if (t.wy[i] == Terrain.DRY || t.sea[i]) continue;
            int d = Math.max(far[0][i], Math.max(far[1][i], far[2][i]));
            if (d < least) {
                least = d;
                at = i;
            }
        }
        if (at < 0) return;
        tipX = t.x0 + at % t.w;
        tipZ = t.z0 + at / t.w;
        int[] land = new int[4];
        for (int z = tipZ - 48; z <= tipZ + 48; z += 2) for (int x = tipX - 48; x <= tipX + 48; x += 2) if (t.in(x, z) && Math.hypot(x - tipX, z - tipZ) < 48) land[bank[t.i(x, z)]]++;
        for (int b = 1; b < 4; b++) if (land[b] > 20 && (tipBank == 0 || land[b] < land[tipBank])) tipBank = b;
    }

    /**
     * The best piece of free ground on the point between two rivers: {x, z, width, depth, level}, null without one. Asked for
     * after the quays and the first streets are laid.
     */
    int[] point() {
        if (tipBank == 0 || second == null) return null;
        int[] best = null;
        double bc = 1e9;
        for (int size = 28; size >= 12 && best == null; size -= 4)
            for (int z = tipZ - 70; z <= tipZ + 70; z += 2)
                next:
                for (int x = tipX - 70; x <= tipX + 70; x += 2) {
                    double c = Math.hypot(x + size / 2.0 - tipX, z + size / 2.0 - tipZ);
                    if (c >= bc) continue;
                    int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                    for (int b = 0; b < size; b += 2)
                        for (int a = 0; a < size; a += 2) {
                            if (!l.free(x + a, z + b) || bankAt(x + a, z + b) != tipBank) continue next;
                            int g = t.ground(x + a, z + b);
                            lo = Math.min(lo, g);
                            hi = Math.max(hi, g);
                            if (hi - lo > 3) continue next;
                        }
                    bc = c;
                    best = new int[]{x, z, size, size, lo + hi >> 1};
                }
        return best;
    }

    /** Steps over the ground from the land of one bank, up to 80. */
    private int[] awayFrom(byte id) {
        int[] d = new int[bank.length];
        for (int i = 0; i < d.length; i++) d[i] = bank[i] == id ? 0 : 80;
        for (int pass = 0; pass < 2; pass++)
            for (int n = 0; n < d.length; n++) {
                int i = pass == 0 ? n : d.length - 1 - n, x = i % t.w, z = i / t.w, e = pass == 0 ? -1 : 1;
                if (x + e >= 0 && x + e < t.w) d[i] = Math.min(d[i], d[i + e] + 1);
                if (z + e >= 0 && z + e < t.h) d[i] = Math.min(d[i], d[i + e * t.w] + 1);
            }
        return d;
    }

    /** The places fit for the bridge to the third bank, the best first. */
    private final List<Crossing> others = new ArrayList<>();

    /** The best place to cross the other river of a confluence, from ground the town has to ground it has not. */
    private Crossing other(int n, int most) {
        double mx = river.alongX ? (river.from + river.to) / 2.0 : river.cross, mz = river.alongX ? river.cross : (river.from + river.to) / 2.0;
        others.clear();
        List<Double> cost = new ArrayList<>();
        for (int o = 0; o < 2; o++) {
            boolean ax = o == 0;
            int mid = (int) (ax ? mx : mz), pc = (int) (ax ? mz : mx);
            for (int c = -140; c <= 140; c += 4) {
                int cross = ax ? t.z0 + 2 + Math.floorDiv(pc + c - t.z0 - 2, 4) * 4 : t.x0 + 2 + Math.floorDiv(pc + c - t.x0 - 2, 4) * 4;
                for (int u = mid - 140; u < mid + 140; u++) {
                    if (!fresh(ax, u, cross)) continue;
                    int e = u;
                    while (e < mid + 200 && fresh(ax, e + 1, cross)) e++;
                    int w = e - u + 1, wl = t.wy[at(ax, u, cross)], u0 = u;
                    u = e;
                    if (w < 3 || w > most || !dryRun(ax, u0 - 1, cross, -1) || !dryRun(ax, e + 1, cross, 1)) continue;
                    int ba = bank[at(ax, u0 - 5, cross)], bb = bank[at(ax, e + 5, cross)];
                    if ((ba == 0) == (bb == 0)) continue;
                    double off = Math.hypot((u0 + e) / 2.0 - mid, cross - pc);
                    if (off < 44 || off > 150) continue;
                    int ga = t.g[at(ax, u0 - 5, cross)], gb = t.g[at(ax, e + 5, cross)];
                    if (ga - wl > 7 || gb - wl > 7) continue;
                    double skew = 0;
                    for (int q = -8; q <= 8; q += 16) {
                        int m = 0;
                        while (m < 30 && !fresh(ax, u0 - 6 + m, cross + q)) m++;
                        skew += Math.abs(m - 6) / 16.0;
                    }
                    double k = 0.8 * w + 14 * skew + 0.3 * off + 1.5 * Math.abs(ga - gb) + ((ba == 1 || bb == 1) ? 0 : 12);
                    Crossing here = ba != 0 ? new Crossing(ax, cross, u0, e, wl) : new Crossing(ax, cross, e, u0, wl);
                    double room = ground(here, 1);
                    if (room < 0.22) continue;
                    k += 50 * Math.max(0, 0.5 - room);
                    int a = 0;
                    while (a < cost.size() && cost.get(a) <= k) a++;
                    cost.add(a, k);
                    others.add(a, here);
                }
            }
        }
        return others.isEmpty() ? null : others.get(0);
    }

    /** Works out which ground lies on which side of the river. */
    void banks() {
        Crossing c = river;
        int sg = c.to > c.from ? 1 : -1;
        bank = new byte[t.w * t.h];
        flood(c.alongX ? c.from - sg * 4 : c.cross, c.alongX ? c.cross : c.from - sg * 4, (byte) 1);
        flood(c.alongX ? c.to + sg * 4 : c.cross, c.alongX ? c.cross : c.to + sg * 4, (byte) 2);
        if (second == null) return;
        c = second;
        sg = c.to > c.from ? 1 : -1;
        flood(c.alongX ? c.to + sg * 4 : c.cross, c.alongX ? c.cross : c.to + sg * 4, (byte) 3);
    }

    private int at(boolean ax, int u, int cross) {
        return ax ? t.near(u, cross) : t.near(cross, u);
    }

    private boolean fresh(boolean ax, int u, int cross) {
        int i = at(ax, u, cross);
        return t.wy[i] != Terrain.DRY && !t.sea[i];
    }

    private boolean dryRun(boolean ax, int u, int cross, int dir) {
        for (int k = 0; k < 12; k++) if (t.wy[at(ax, u + dir * k, cross)] != Terrain.DRY) return false;
        return ax ? t.in(u + dir * 24, cross) : t.in(cross, u + dir * 24);
    }

    /** 0 to 1: how much dry, level ground above the floods lies behind a bank ({@code side} -1: before {@code from}). */
    private double ground(Crossing c, int side) {
        int good = 0, all = 0;
        for (int u = 6; u < 72; u += 6)
            for (int v = -48; v <= 48; v += 6) {
                int m = side < 0 ? c.from - u : c.to + u, i = at(c.alongX, m, c.cross + v), j = at(c.alongX, m + 6, c.cross + v);
                all++;
                if (t.wy[i] == Terrain.DRY && t.g[i] >= c.wl + 2 && t.g[i] < c.wl + 26 && Math.abs(t.g[i] - t.g[j]) <= 2) good++;
            }
        return good / (double) all;
    }

    private void flood(int x, int z, byte id) {
        if (!t.in(x, z) || t.wet(x, z)) return;
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        q.enqueue(t.i(x, z));
        bank[t.i(x, z)] = id;
        while (!q.isEmpty()) {
            int i = q.dequeueInt(), cx = i % t.w, cz = i / t.w;
            for (int d = 0; d < 4; d++) {
                int nx = cx + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = cz + (d == 2 ? 1 : d == 3 ? -1 : 0), j = nz * t.w + nx;
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h || bank[j] != 0 || t.wy[j] != Terrain.DRY) continue;
                bank[j] = id;
                q.enqueue(j);
            }
        }
    }

    int bankAt(double x, double z) {
        return bank == null ? 0 : bank[t.near((int) Math.floor(x), (int) Math.floor(z))];
    }

    /**
     * The line of a riverside street, followed from the bridge to either side: the wall stands on the last dry column, so
     * the river keeps its whole bed, and the surface lies two blocks above the water and falls with it in half steps.
     */
    private Quay bankLine(Quay all) {
        int n = all.a1 - all.a0 + 1, o = -all.a0;
        int[] sh = new int[n], wl = new int[n];
        Arrays.fill(sh, NO);
        for (int dir = -1; dir <= 1; dir += 2) {
            int at = 0, w = all.waterY, miss = 0;
            for (int a = dir < 0 ? -1 : 0; a >= all.a0 && a <= all.a1; a += dir) {
                int hit = NO, y = w;
                for (int e = 0; e < 15 && hit == NO; e++) {
                    int k = at + ((e & 1) == 0 ? -(e + 1) / 2 : (e + 1) / 2);
                    int x = all.px(a, k), z = all.pz(a, k), bx = all.px(a, k - 1), bz = all.pz(a, k - 1);
                    if (!t.in(all.px(a, k + 4), all.pz(a, k + 4)) || !t.in(bx, bz)) continue;
                    int i = t.i(x, z);
                    if (t.wy[i] == Terrain.DRY || t.sea[i] || Math.abs(t.wy[i] - w) > 2 || t.wet(bx, bz) || !t.wet(all.px(a, k + 2), all.pz(a, k + 2))) continue;
                    hit = k;
                    y = t.wy[i];
                }
                if (hit == NO) {
                    if (++miss > 6) break;
                    continue;
                }
                miss = 0;
                at = hit;
                w = y;
                sh[a + o] = hit;
                wl[a + o] = y;
            }
        }
        if (sh[o] == NO) return null;
        int a0 = 0, a1 = 0;
        for (int a = all.a0; a <= all.a1; a++) if (sh[a + o] != NO) {
            a0 = Math.min(a0, a);
            a1 = Math.max(a1, a);
        }
        if (a1 - a0 < 10) return null;
        Quay q = new Quay(all.cx, all.cz, all.sea, a0, a1, all.waterY, all.y, all.deep, all.kind, true);
        int last = 0;
        for (int a = a0; a <= a1; a++) {
            // the last dry column over a few columns, so that the wall runs in pieces and not with every tooth of the bank
            int m = 999;
            for (int e = -2; e <= 2; e++) if (a + e >= a0 && a + e <= a1 && sh[a + e + o] != NO) m = Math.min(m, sh[a + e + o]);
            q.front[a - a0] = m == 999 ? last : m - 1;
            last = q.front[a - a0];
            q.ok[a - a0] = m != 999 && sh[a + o] != NO && (a == a0 || Math.abs(q.front[a - a0] - q.front[a - a0 - 1]) <= 2);
            int top = Integer.MIN_VALUE;
            for (int b = Math.max(a0, a - 18); b <= Math.min(a1, a + 18); b++) if (sh[b + o] != NO) top = Math.max(top, 2 * (wl[b + o] + 2) - Math.abs(a - b) / 3);
            q.lv[a - a0] = top == Integer.MIN_VALUE ? 2 * q.y : top;
        }
        return q;
    }

    /** The same river a few blocks up or down from a crossing; null where it is not to be crossed there. */
    private Crossing beside(Crossing c, int by) {
        int cross = c.cross + by, sg = c.to > c.from ? 1 : -1, a = (c.from + c.to) / 2, b = a;
        if (!fresh(c.alongX, a, cross)) return null;
        while (Math.abs(a - c.from) < 60 && fresh(c.alongX, a - sg, cross)) a -= sg;
        while (Math.abs(b - c.to) < 60 && fresh(c.alongX, b + sg, cross)) b += sg;
        return Math.abs(b - a) + 1 > c.width() + 12 ? null : new Crossing(c.alongX, cross, a, b, t.wy[at(c.alongX, a, cross)]);
    }

    /** The bridge with its two heads, laid before anything else; or the ferry's landings. */
    private void overTheRiver(int n) {
        int sg = river.to > river.from ? 1 : -1, lead = 12, cls = RoadNetwork.PATH;
        for (Entry e : entries) cls = Math.min(cls, e.cls());
        if (n >= 14) cls = Math.min(cls, RoadNetwork.ROAD);
        double dir = river.alongX ? (sg > 0 ? 0 : Math.PI) : sg > 0 ? Math.PI / 2 : -Math.PI / 2;
        // where the way does not come out at the chosen place, a little up or down the river
        for (int by : new int[]{0, 6, -6, 12, -12, 20, -20}) {
            Crossing o = ferry || !Double.isNaN(farX) ? null : by == 0 ? river : beside(river, by);
            if (o == null) continue;
            double c = o.cross + 0.5, u0 = o.from + 0.5 - sg * lead, u1 = o.to + 0.5 + sg * lead;
            Route.Params q = mainParams(cls);
            q.maxSpan = 76;
            q.bridgeBase = q.bridgeCost = 0.1;
            q.offAxis = 2;
            q.ford = n < 9 && wealth < 0.35;
            Route f = find(q, o.alongX ? u0 : c, o.alongX ? c : u0, dir, o.alongX ? u1 : c, o.alongX ? c : u1, dir);
            Way w = f == null || f.spans.isEmpty() ? null : lay(0, f, Double.NaN, Double.NaN, false, 0, null, cls);
            if (w == null) continue;
            w.joined = true;
            farX = o.alongX ? u1 : c;
            farZ = o.alongX ? c : u1;
            river = o;
        }
        if (Double.isNaN(farX) && !ferry) p.notes.add("no bridge at the crossing");
        if (Double.isNaN(farX) && !ferry) farShare = 0;
        // the riverside streets: their whole line is laid down now, at first only a landing at the bridge is built
        int R = Math.min(110, half() - 24);
        for (int b = 0; b < 2; b++) {
            if (b == 1 && Double.isNaN(farX) && !ferry) break;
            Direction to = river.alongX ? (sg > 0 == (b == 0) ? Direction.EAST : Direction.WEST) : sg > 0 == (b == 0) ? Direction.SOUTH : Direction.NORTH;
            int edge = b == 0 ? river.from : river.to, ox = river.alongX ? edge : river.cross, oz = river.alongX ? river.cross : edge;
            Quay.Kind k = b == 1 && quayKind(n) == Quay.Kind.STONE && wealth < 0.7 ? Quay.Kind.RUBBLE : quayKind(n);
            Quay q = bankLine(new Quay(ox, oz, to, -R, R, river.wl, river.wl + 2, quayDeep(k), k, true));
            if (q == null) continue;
            firm(q);
            adopt(q);
            quay(q, -9, 9);
        }
        if (second != null) overTheOther(n, cls);
        if (!ferry) return;
        // a short stage on either bank for the ferry
        for (Quay q : quays)
            for (int k = q.frontAt(0) + 1; k <= q.frontAt(0) + 5; k++)
                for (int a = -1; a <= 1; a++) {
                    int x = q.px(a, k), z = q.pz(a, k);
                    if (!t.wet(x, z)) continue;
                    l.claim(x, z, Layout.JETTY, 2 * q.y - 2, 0);
                    l.o.set(x, q.y - 2, z, pal.planks());
                    if (a != 0 && (k & 1) == 0) for (int y = q.y - 3; y >= t.ground(x, z) - 2; y--) l.o.set(x, y, z, pal.log());
                }
        farX = river.alongX ? river.to + 0.5 + sg * 6 : river.cross + 0.5;
        farZ = river.alongX ? river.cross + 0.5 : river.to + 0.5 + sg * 6;
        p.notes.add("a ferry over " + river.width() + " blocks");
    }

    /** The bridge to the third bank, and the riverside streets on both sides of it. */
    private void overTheOther(int n, int cls) {
        Way w = null;
        List<Crossing> tried = new ArrayList<>();
        for (Crossing o : others) {   // where the way does not come out at one place, the next best
            if (w != null || tried.size() == 6) break;
            if (tried.stream().anyMatch(e -> e.alongX == o.alongX && Math.abs(e.cross - o.cross) < 12)) continue;
            tried.add(o);
            int sg = o.to > o.from ? 1 : -1, lead = 12;
            double dir = o.alongX ? (sg > 0 ? 0 : Math.PI) : sg > 0 ? Math.PI / 2 : -Math.PI / 2, c = o.cross + 0.5;
            double u0 = o.from + 0.5 - sg * lead, u1 = o.to + 0.5 + sg * lead;
            Route.Params q = mainParams(cls);
            q.maxSpan = 76;
            q.bridgeBase = q.bridgeCost = 0.1;
            q.offAxis = 2;
            Route f = find(q, o.alongX ? u0 : c, o.alongX ? c : u0, dir, o.alongX ? u1 : c, o.alongX ? c : u1, dir);
            if (f == null || f.spans.isEmpty()) continue;
            w = lay(0, f, Double.NaN, Double.NaN, false, 0, null, cls);
            if (w == null) continue;
            second = o;
            thirdX = o.alongX ? u1 : c;
            thirdZ = o.alongX ? c : u1;
        }
        if (w == null) {
            p.notes.add("no bridge to the third bank");
            thirdShare = 0;
            return;
        }
        w.joined = true;
        secondWay = w;
        if (bankAt(thirdX, thirdZ) != 3) banks();
        int sg = second.to > second.from ? 1 : -1;
        p.notes.add("a bridge to the third bank, " + second.width() + " wide");
        int R = Math.min(130, half() - 24);
        for (int b = 0; b < 2; b++) {
            Direction to = second.alongX ? (sg > 0 == (b == 0) ? Direction.EAST : Direction.WEST) : sg > 0 == (b == 0) ? Direction.SOUTH : Direction.NORTH;
            int edge = b == 0 ? second.from : second.to, ox = second.alongX ? edge : second.cross, oz = second.alongX ? second.cross : edge;
            Quay.Kind k = quayKind(n);
            Quay y = bankLine(new Quay(ox, oz, to, -R, R, second.wl, second.wl + 2, quayDeep(k), k, true));
            if (y == null) continue;
            firm(y);
            adopt(y);
            quay(y, -9, 9);
        }
    }

    // ================================================================================================ laying a street

    Route.Params mainParams(int cls) {
        Route.Params q = new Route.Params();
        q.half = Math.max(cls == RoadNetwork.PATH && !paved ? 1.4 : rich() ? cls == RoadNetwork.PATH ? 2.6 : 3 : 2, cls == RoadNetwork.HIGHWAY ? 3.4 : cls == RoadNetwork.TRUNK ? 2.6 : 0);
        q.grade = 0.16;
        // wagons take these: rather a cut and a bank than a climb they do not manage
        q.gradeLimit = 0.5;
        if (cls <= RoadNetwork.TRUNK) {
            q.cart = 0.168;
            q.deep = 5;
        }
        q.offAxis = 0.12;
        q.slopeCost = 4;
        q.turnCost = 3.5;
        q.maxSpan = cls <= RoadNetwork.TRUNK ? 72 : cls == RoadNetwork.ROAD ? 44 : 30;
        // the busier the road, the sooner a bridge pays that saves a way round
        if (cls <= RoadNetwork.TRUNK) q.bridgeCost = 1.3;
        q.maxGap = 30;
        q.wander = p.form == Form.PLANNED ? 0 : 6;
        q.seed = SettlementIndex.mix(s.seed(), 0x3A7, ways.size());
        return q;
    }

    Route.Params laneParams() {
        Route.Params q = new Route.Params();
        q.half = 1.2;
        q.grade = 0.34;
        q.gradeLimit = 0.5;
        q.offAxis = 0.1;
        q.slopeCost = 2.5;
        q.turnCost = 2.5;
        q.maxSpan = 0;
        q.maxGap = 0;
        q.maxWork = 2.5;
        return q;
    }

    /** With how many buildings the place was founded. */
    int founding;

    /** A town with money to spare: setts, footways, dressed quays. */
    boolean rich() {
        return paved && wealth > 0.55 && founding >= 20;
    }

    /**
     * What a street is made of, by the wealth of the place: trodden earth in a hamlet; a cobbled main street with a gutter
     * and lanes of gravel in a middling village; in a rich town setts between footways of flagstones, and cobbled lanes.
     */
    Paving.Style streetStyle(int rank, double half) {
        Tradition tr = pal.tradition();
        Paving.Kind k;
        boolean rich = rich();
        if (paved && rank <= 0) k = !rich && !closed ? Paving.Kind.COBBLES : tr == Tradition.COAST || tr == Tradition.INLAND && (s.seed() & 1) == 0 ? Paving.Kind.ARCS : Paving.Kind.COURSES;
        else if (paved) k = rank == 1 && (closed || wealth > 0.55) || rich ? Paving.Kind.COBBLES : Paving.Kind.GRAVEL;
        else k = rank <= 0 && half > 1.3 ? (wealth > 0.5 ? Paving.Kind.GRAVEL : Paving.Kind.EARTH) : Paving.Kind.TRAIL;
        boolean edging = k.ordinal() <= Paving.Kind.FLAGS.ordinal() && half >= 2, gutter = k.ordinal() <= Paving.Kind.COBBLES.ordinal() && half >= 2 && rank <= 0 && tr != Tradition.COAST;
        return new Paving.Style(k, half, edging, gutter, 0.5, damp, stones, pal, s.seed(), rich && rank <= 0 && half >= 2.45 ? Math.max(1.5, half - 1.1) : 0);
    }

    /** The country road's own surface, as the road network has it at the joint. */
    Paving.Style roadStyle(RoadNetwork.Link k, double half) {
        return new Paving.Style(RoadWorks.kind(k, s.id() == k.a.id() ? 0 : k.length()), half, false, false, 0.6, damp, stones, pal, k.key);
    }

    /** Old property lines, wet spots and big trees that nobody remembers: what bends a street on level ground. */
    private float streetCost(int x, int z) {
        byte k = l.at(x, z);
        // nobody gets onto the ramp of a bridge from its side: the way goes round before it
        if (k == Layout.BRIDGE && l.lv[t.i(x, z)] > 2 * t.g[t.i(x, z)] + 2) return Float.POSITIVE_INFINITY;
        if (k != Layout.NONE) return Layout.walk(k) ? 0f : Float.POSITIVE_INFINITY;
        if (bendsOf != t) {
            bendsOf = t;
            bends = new float[t.w * t.h];
            // the country roads come as far as the joints and are drawn by themselves, at levels of their own
            country(0.5, (a, b) -> {
                if (!t.in(a, b)) return;
                for (Entry e : entries) if (Math.hypot(a + 0.5 - e.x(), b + 0.5 - e.z()) < 6) return;
                bends[t.i(a, b)] = 6;
            });
        }
        int i = t.i(x, z);
        float v = bends[i];
        if (v == 0f) bends[i] = v = 0.2f + (float) (2.1 * Layout.noise(x, z, 34, s.seed() ^ 0x51A7));
        return v;
    }

    /** Told of columns, one after the other. */
    interface Column {
        void at(int x, int z);
    }

    /** Every column of the country roads round the place, and {@code by} blocks beside them. */
    abstract void country(double by, Column to);

    /** The cost of free ground, worked out once for each column of the ground as it is known now. */
    private float[] bends;
    private Terrain bendsOf;

    /**
     * Lays a street from a to b. {@code join}: it ends where it first meets a street (looked for from sample
     * {@code skip} on). Null if there is no way.
     */
    Way street(int rank, Route.Params q, double ax, double az, double ay, double adir, double bx, double bz, double by, double bdir,
               boolean join, int skip, RoadNetwork.Link link, int cls) {
        return lay(rank, find(q, ax, az, adir, bx, bz, bdir), ay, by, join, skip, link, cls);
    }

    /**
     * The road in. Serpentines belong on a hillside; where the ground is easy a road that doubles back on itself is
     * looked for again, with bridges that cost less and with the place of the bend made dear, and the straightest is taken.
     */
    private Route approach(Route.Params q, double ax, double az, double adir, double bx, double bz, double bdir) {
        Route best = find(q, ax, az, adir, bx, bz, bdir), r = best;
        if (best == null) return null;
        double least = trouble(q, best);
        List<double[]> dear = new ArrayList<>();
        double cost = q.bridgeCost;
        for (int k = 0; k < 3 && !bends(r).isEmpty(); k++) {
            if (k == 0 && q.maxSpan > 0) {
                q.bridgeCost = 0.5 * cost;
                q.maxSpan = Math.max(q.maxSpan, 76);
            } else dear.addAll(bends(r));
            Route o = Route.find(t, q, ax, az, k == 2 ? Double.NaN : adir, bx, bz, bdir, (x, z) -> {
                float c = streetCost(x, z);
                for (double[] b : dear) if ((x - b[0]) * (x - b[0]) + (z - b[1]) * (z - b[1]) < 26 * 26) c += 4;
                return c;
            });
            if (o == null) break;
            r = o;
            double v = trouble(q, o);
            if (v >= least) continue;
            least = v;
            best = o;
        }
        q.bridgeCost = cost;
        // carts go round where the straight way is too steep for them; who walks has the steps of the lanes
        double slope = q.slopeCost, grade = q.grade;
        for (int k = 0; k < 2 && steep(q, best) > 4; k++) {
            q.slopeCost *= 2.5;
            q.grade = 0.12;
            Route o = find(q, ax, az, k == 1 ? Double.NaN : adir, bx, bz, bdir);
            q.grade = grade;
            if (o == null) continue;
            double v = trouble(q, o);
            if (v >= least) continue;
            least = v;
            best = o;
        }
        q.slopeCost = slope;
        q.grade = grade;
        return best;
    }

    /** What speaks against a road in: its length, where it doubles back, and every block of it that is too steep for a cart. */
    private double trouble(Route.Params q, Route r) {
        return r.length() + 90 * bends(r).size() + 8 * steep(q, r);
    }

    /** Blocks of a road that rise by more than one in six over the natural ground, over eight blocks each. */
    private int steep(Route.Params q, Route r) {
        int bad = 0;
        for (int i = 0; i + 8 < r.n; i++) {
            if (r.spanAt(i) != null || r.spanAt(i + 8) != null) continue;
            double a = t.mean((int) Math.floor(r.x[i]), (int) Math.floor(r.z[i]), 1), b = t.mean((int) Math.floor(r.x[i + 8]), (int) Math.floor(r.z[i + 8]), 1);
            if (Math.abs(a - b) > 0.19 * (r.s[i + 8] - r.s[i])) bad++;
        }
        return bad;
    }

    /** Where a road turns by more than 120 degrees within 80 blocks although the ground there does not ask for it. */
    List<double[]> bends(Route r) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < r.n; i++) {
            double turned = 0;
            int j = i;
            while (j + 3 < r.n && r.s[j] - r.s[i] < 80 && Math.abs(turned) < 2.1) {
                turned += Math.IEEEremainder(r.heading(j + 3) - r.heading(j), 2 * Math.PI);
                j += 3;
            }
            if (Math.abs(turned) < 2.1) continue;
            int m = (i + j) / 2, x = (int) r.x[m], z = (int) r.z[m];
            double steep = Math.hypot(t.ground(near(x + 9, 0), z) - t.ground(near(x - 9, 0), z), t.ground(x, near(z + 9, 1)) - t.ground(x, near(z - 9, 1))) / 18;
            if (steep < 0.12) out.add(new double[]{r.x[m], r.z[m]});
            i = j;
        }
        return out;
    }

    private int near(int v, int axis) {
        return axis == 0 ? Math.max(t.x0, Math.min(t.x0 + t.w - 1, v)) : Math.max(t.z0, Math.min(t.z0 + t.h - 1, v));
    }

    Route find(Route.Params q, double ax, double az, double adir, double bx, double bz, double bdir) {
        // a lane that would have to go a long way round is not made
        if (q.maxSpan == 0 && q.most == Double.POSITIVE_INFINITY) q.most = 7 * Math.hypot(bx - ax, bz - az) + 120;
        return Route.find(t, q, ax, az, adir, bx, bz, bdir, this::streetCost);
    }

    Way lay(int rank, Route r, double ay, double by, boolean join, int skip, RoadNetwork.Link link, int cls) {
        if (r == null) return null;
        if (link == null) {
            // a way of the place's own that has to turn back to reach its goal ends where it turns
            int far = 0;
            for (int i = 1; i < r.n; i++) if (Math.hypot(r.x[i] - r.x[0], r.z[i] - r.z[0]) > Math.hypot(r.x[far] - r.x[0], r.z[far] - r.z[0])) far = i;
            if (rank == 0 && r.n - 1 - far > 8 && far > 12 && r.spanAt(far) == null) r = r.part(0, far + 1);
        }
        boolean met = false;
        if (join)
            for (int i = skip; i < r.n; i++) {
                int x = (int) Math.floor(r.x[i]), z = (int) Math.floor(r.z[i]);
                if (!l.walkable(x, z) || r.spanAt(i) != null) continue;
                if (i < 4) return null;
                by = l.lv[t.i(x, z)] / 2.0;
                if (i < r.n - 1) r = r.part(0, i + 1);
                met = true;
                break;
            }
        Route m = join && rank == 0 && link != null ? merge(r) : null;
        if (m != null) {
            r = m;
            met = true;
            by = levelAt(r.x[r.n - 1], r.z[r.n - 1]);
        }
        // no lane rises more than a half step a block, no path more than a stair
        if (rank > 0 && link == null && !Double.isNaN(ay) && !Double.isNaN(by) && r.spans.isEmpty() && Math.abs(by - ay) > (rank == 1 ? 0.55 : 0.7) * r.length() + 0.5) return null;
        if (link == null && !through(r) && rank > 0) return null;
        // a rill of a block or two slips through between the points of the search: boards over it
        boolean wet = false;
        for (int i = 1; i < r.n - 1 && r.deck == null && !wet; i++) {
            int x = (int) Math.floor(r.x[i]), z = (int) Math.floor(r.z[i]);
            wet = t.in(x, z) && t.wet(x, z) && r.spanAt(i) == null && !l.walkable(x, z);
        }
        if (wet) r.decks(t);
        r.grade(t, ay, by);
        int own = ways.size() + 1;
        Bridges.boards(l, r, r.p.half >= 3.2 ? 3 : r.p.half >= 2 ? 2 : 1, cls <= RoadNetwork.TRUNK || wealth > 0.5, pal, s.seed());
        for (Route.Span sp : r.spans) {
            Bridges.Job job = new Bridges.Job(pal, r.p.half >= 3.2 ? 7 : r.p.half >= 2 ? 5 : 3, cls == RoadNetwork.PATH && r.p.half < 2, cls <= RoadNetwork.TRUNK, wealth,
                    SettlementIndex.mix(s.seed(), sp.cross(), sp.from()));
            p.bridges.add(Bridges.build(l, r, sp, job) + " " + sp.length());
        }
        r.vary(s.seed() + own, rank == 0 ? 0.45 : 0.4);
        if (link != null) r.easeFrom(RoadTile.params(link.cls).half, 40);
        Paving.way(l, r, streetStyle(rank, r.p.half), 0, r.n - 1, Layout.STREET, own);
        Way w = new Way(rank, own, r, link, 0);
        w.joined = met;
        w.age = l.now;
        ways.add(w);
        return w;
    }

    /**
     * The line is smoothed after it was found and can cut a corner. Where that goes over a yard the yard gives up the strip;
     * false if a house or its garden stands there.
     */
    private boolean through(Route r) {
        List<Integer> strip = new ArrayList<>();
        for (int i = 0; i < r.n; i++) {
            if (r.spanAt(i) != null) continue;
            double h = r.halfAt(i), hd = r.heading(i);
            for (double o = -h; o <= h + 0.01; o += Math.max(0.4, h / 3)) {
                int x = (int) Math.floor(r.x[i] - Math.sin(hd) * o), z = (int) Math.floor(r.z[i] + Math.cos(hd) * o);
                if (!t.in(x, z)) continue;
                byte k = l.at(x, z);
                if (Math.abs(o) < 0.8 && (k == Layout.PLOT || k == Layout.GARDEN || k == Layout.THING)) return false;
                if (k == Layout.YARD) strip.add(t.i(x, z));
            }
        }
        for (int c : strip) giveUp(c);
        return true;
    }

    /** Takes a column away from the yard it belongs to. */
    void giveUp(int c) {
        l.clear(c);
    }

    /** Two roads that would run side by side become one: the line up to where it first keeps company with an older road, then into it. */
    private Route merge(Route r) {
        for (int i = 14; i < r.n - 12; i += 2)
            for (Way o : ways) {
                if (o.rank != 0) continue;
                int j = o.r.nearest(r.x[i], r.z[i]);
                double d = Math.hypot(o.r.x[j] - r.x[i], o.r.z[j] - r.z[i]);
                if (d > r.halfAt(i) + o.r.halfAt(j) + 5 || j < 4 || j > o.r.n - 5 || o.r.spanAt(j) != null || Math.abs(Math.sin(o.r.heading(j) - r.heading(i))) > 0.6) continue;
                for (Route.Span sp : r.spans) if (sp.i0() < i + 4) return null;
                int on = Math.cos(o.r.heading(j) - r.heading(i)) > 0 ? 1 : -1, e = Math.max(3, Math.min(o.r.n - 4, j + on * 9));
                List<double[]> c = new ArrayList<>();
                c.add(new double[]{r.x[0], r.z[0], r.heading(0)});
                for (int k = 5; k < i - 2; k += 5) c.add(new double[]{r.x[k], r.z[k]});
                c.add(new double[]{o.r.x[e], o.r.z[e]});
                Route.Params q = mainParams(RoadNetwork.ROAD);
                q.half = r.p.half;
                q.wander = 0;
                return Route.through(t, q, c.toArray(new double[0][]));
            }
        return null;
    }

    double levelAt(double x, double z) {
        int i = t.near((int) Math.floor(x), (int) Math.floor(z));
        return Layout.walk(l.kind[i]) ? l.lv[i] / 2.0 : t.g[i];
    }

    // ================================================================================================ the skeleton

    /** What is there before the first house: waterfront, bridge, market place and the roads that meet there. */
    void skeleton(int n) {
        if (p.form == Form.BRIDGE) overTheRiver(n);
        core(n);
        double cx = midX(), cz = midZ();
        if (p.form == Form.PORT) harbourStreet();
        if (p.form == Form.PLANNED) grid(n);
        if (p.form == Form.BRIDGE && !ferry && !Double.isNaN(farX)) {
            // from the market to the home head of the bridge, from whichever corner needs no detour
            Route r = ways.get(0).r, best = null;
            double bc = 1e9;
            for (int k = 0; k < (hasSquare() ? 5 : 1); k++) {
                double[] m = hasSquare() ? mouth(r.x[0], r.z[0]) : new double[]{cx, cz, Double.NaN};
                Route f = find(mainParams(RoadNetwork.ROAD), m[0], m[1], m[2] + Math.PI, r.x[0], r.z[0], r.heading(0));
                double c = f == null ? 1e9 : f.length() / Math.max(1, Math.hypot(m[0] - r.x[0], m[1] - r.z[0]));
                if (c < bc) {
                    bc = c;
                    best = f;
                }
            }
            if (bc > 1.4) {
                double[] m = hasSquare() ? side(towards(r.x[0], r.z[0]), 0) : new double[]{cx, cz, 0};
                best = Route.through(t, mainParams(RoadNetwork.ROAD), new double[]{m[0], m[1]}, new double[]{r.x[0], r.z[0]});
            }
            Way w = lay(0, best, hasSquare() ? levelAt(best == null ? cx : best.x[0], best == null ? cz : best.z[0]) : Double.NaN, r.y[0], true, 5, null, RoadNetwork.ROAD);
            if (w == null) p.notes.add("no street to the bridge");
        }
        if (secondWay != null) {   // from the market, or from the far head of the first bridge, to the bridge over the other river
            Route r = secondWay.r;
            boolean home = bankAt(r.x[0], r.z[0]) == 1;
            double[] m = !home ? new double[]{farX, farZ, Double.NaN} : hasSquare() ? mouth(r.x[0], r.z[0]) : new double[]{cx, cz, Double.NaN};
            Route.Params q = mainParams(RoadNetwork.ROAD);
            q.maxSpan = 0;
            Route f = find(q, m[0], m[1], Double.isNaN(m[2]) ? Double.NaN : m[2] + Math.PI, r.x[0], r.z[0], r.heading(0));
            Way w = f == null ? null : lay(0, f, home && hasSquare() ? m[3] : levelAt(m[0], m[1]), r.y[0], true, 5, null, RoadNetwork.ROAD);
            if (w == null) {   // the head lies close by the square
                double[] to = hasSquare() && home ? side(towards(r.x[0], r.z[0]), 0) : new double[]{m[0], m[1], 0, levelAt(m[0], m[1])};
                f = Route.through(t, q, new double[]{to[0], to[1]}, new double[]{r.x[0], r.z[0]});
                w = lay(0, f, to.length > 3 ? to[3] : levelAt(to[0], to[1]), r.y[0], true, 4, null, RoadNetwork.ROAD);
            }
            if (w == null) p.notes.add("no street to the second bridge");
        }
        // ---- the roads in ----
        List<Double> used = new ArrayList<>();
        for (Entry e : entries) {
            Route.Params q = mainParams(e.cls());
            boolean third = bankAt(e.x(), e.z()) == 3 && !Double.isNaN(thirdX), far = third || bankAt(e.x(), e.z()) == 2 && !Double.isNaN(farX);
            if (far || bankAt(e.x(), e.z()) == 1) q.maxSpan = 0;
            double[] m = third ? new double[]{thirdX, thirdZ, Double.NaN} : far ? new double[]{farX, farZ, Double.NaN} : hasSquare() ? mouth(e.x(), e.z()) : new double[]{cx, cz, Double.NaN};
            double level = far ? levelAt(m[0], m[1]) : hasSquare() ? m[3] : Double.NaN;
            boolean join = far || hasSquare() || !ways.isEmpty();
            Way w = lay(0, approach(q, e.x(), e.z(), e.in(), m[0], m[1], m[2]), e.y(), level, join, 6, e.link(), e.cls());
            if (w == null) {
                // a small road too gets the bridge and the climb it needs, rather than a town no road in
                if (q.maxSpan > 0) q.maxSpan = 76;
                q.gradeLimit = 0.68;
                w = street(0, q, e.x(), e.z(), e.y(), e.in(), m[0], m[1], level, m[2], join, 6, e.link(), e.cls());
                if (w == null) w = street(0, q, e.x(), e.z(), e.y(), Double.NaN, m[0], m[1], level, Double.NaN, join, 6, e.link(), e.cls());
                if (w == null) {
                    // between arms of water: on a low deck, but not across a lake
                    q.wade = true;
                    q.most = Double.POSITIVE_INFINITY;
                    Route r = find(q, e.x(), e.z(), Double.NaN, m[0], m[1], Double.NaN);
                    boolean lake = r == null;
                    if (r != null) for (boolean b : r.lakes(RoadTile.LAKE)) lake |= b;
                    if (!lake) w = lay(0, r, e.y(), level, join, 6, e.link(), e.cls());
                }
            }
            if (w == null) p.notes.add("no way in from " + Math.round(e.x() - cx) + "," + Math.round(e.z() - cz));
            else {
                w.joined = true;
                if (!far) used.add(e.angle());
            }
        }
        if (p.form == Form.PLANNED) return;
        // ---- a street through the place even where only one road or none comes in ----
        int want = p.form == Form.HAMLET || p.form == Form.BRIDGE ? 1 : 2;
        for (int k = 0; k < 5 && used.size() < want; k++) {
            double a = easiest(cx, cz, used);
            if (Double.isNaN(a)) break;
            used.add(a);
            double len = clearOfWater(cx, cz, a, Math.min(p.coreRadius * 0.95 + 8, 62)), ex = cx + Math.cos(a) * len, ez = cz + Math.sin(a) * len;
            Route.Params q = mainParams(RoadNetwork.PATH);
            q.maxSpan = n >= 14 && bank == null ? 40 : 0;
            double[] m = hasSquare() ? mouth(ex, ez) : new double[]{cx, cz, Double.NaN};
            street(0, q, m[0], m[1], hasSquare() ? m[3] : ways.isEmpty() ? Double.NaN : levelAt(cx, cz), m[2] + Math.PI, ex, ez, Double.NaN, Double.NaN, false, 0, null, RoadNetwork.PATH);
        }
        if (!Double.isNaN(thirdX) && entries.stream().noneMatch(e -> bankAt(e.x(), e.z()) == 3)) {
            double dir = Math.atan2(second.alongX ? 0 : second.to - second.from, second.alongX ? second.to - second.from : 0) + (rand() - 0.5) * 1.2;
            Route.Params q = mainParams(RoadNetwork.PATH);
            q.maxSpan = 0;
            street(0, q, thirdX, thirdZ, levelAt(thirdX, thirdZ), Double.NaN, thirdX + Math.cos(dir) * 60, thirdZ + Math.sin(dir) * 60, Double.NaN, Double.NaN, false, 0, null, RoadNetwork.PATH);
        }
        if (farShare <= 0 || Double.isNaN(farX)) return;
        for (Entry e : entries) if (bankAt(e.x(), e.z()) == 2) return;
        // the far bank's own street, along the river or on into the country
        double dir = Math.atan2(river.alongX ? 0 : river.to - river.from, river.alongX ? river.to - river.from : 0) + (rand() - 0.5) * 1.6;
        Route.Params q = mainParams(RoadNetwork.PATH);
        q.maxSpan = 0;
        street(0, q, farX, farZ, levelAt(farX, farZ), Double.NaN, farX + Math.cos(dir) * 44, farZ + Math.sin(dir) * 44, Double.NaN, Double.NaN, false, 0, null, RoadNetwork.PATH);
    }

    /** The quay, and the street that leads down to it from the market: seldom straight. */
    private void harbourStreet() {
        Quay k = harbour;
        if (hasSquare() && plazas.get(0).kind == Plaza.Kind.QUAY) return;   // the market lies on the quay itself
        boolean ax = k.sea.getAxis() == Direction.Axis.X;
        double dir = Math.atan2(k.sea.getStepZ(), k.sea.getStepX()), sx = midX(), sz = midZ(), sy = Double.NaN;
        if (hasSquare()) {
            double half = (ax ? qh : qw) / 2.0 - 4;
            double[] m = side(k.sea, (rand() - 0.5) * 2 * half);
            sx = m[0];
            sz = m[1];
            sy = m[3];
        }
        int at = (int) Math.floor((sx - p.centreX) * k.side.getStepX() + (sz - p.centreZ) * k.side.getStepZ()), way = rand() < 0.5 ? -1 : 1;
        at = Math.max(k.a0 + 10, Math.min(k.a1 - 10, at));
        k.first = at;
        quay(k, at - 14, at + 14);
        for (int q = 0; q < 8; q++) {
            int off = q == 7 ? 0 : ((q & 1) == 0 ? way : -way) * (6 + (int) (rand() * 8)), a = Math.max(k.a0 + 3, Math.min(k.a1 - 3, at + off));
            if (!k.at(a) || !k.at(a - 2) || !k.at(a + 2)) continue;
            Route.Params r = mainParams(RoadNetwork.ROAD);
            r.half = 2;
            r.maxSpan = r.maxGap = 0;
            Way w = street(0, r, sx, sz, sy, dir, k.px(a, k.frontAt(a) - k.deep + 1) + 0.5, k.pz(a, k.frontAt(a) - k.deep + 1) + 0.5, k.lvAt(a) / 2.0, dir, false, 0, null, RoadNetwork.ROAD);
            if (w == null) continue;
            w.joined = true;
            return;
        }
        p.notes.add("no street to the quay");
    }

    /** A founded town: long streets a plot's depth apart, cross streets, one block left open for the market. Nothing quite square. */
    private void grid(int n) {
        double lean = (rand() - 0.5) * 0.12, len = Math.min(p.coreRadius, 40 + n), cx = midX(), cz = midZ();
        boolean ax = qw >= qh;
        double v = (ax ? qh : qw) / 2.0, u = (ax ? qw : qh) / 2.0;
        double[] rows = {1.5 - v, v - 1.5, 1.5 - v - 36 - rand() * 4, v - 1.5 + 36 + rand() * 4}, cols = {1.5 - u, u - 1.5, u + 44 + rand() * 6, -u - 44 - rand() * 6};
        int m = n >= 28 ? 4 : 3;
        for (int k = 0; k < m; k++) straight(ax, cx, cz, -len, rows[k], len, rows[k], lean, k < 2 ? 0 : 1);
        for (int k = 0; k < (n >= 24 ? 4 : 2); k++) straight(ax, cx, cz, cols[k], rows[2], cols[k], m > 3 ? rows[3] : rows[1], lean, 1);
    }

    /** A straight street in the frame of a founded town, over its longest dry piece. */
    private void straight(boolean ax, double cx, double cz, double u0, double v0, double u1, double v1, double lean, int rank) {
        double[] a = {cx + (ax ? u0 - v0 * lean : v0 + u0 * lean), cz + (ax ? v0 + u0 * lean : u0 - v0 * lean)};
        double[] b = {cx + (ax ? u1 - v1 * lean : v1 + u1 * lean), cz + (ax ? v1 + u1 * lean : u1 - v1 * lean)};
        double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
        int from = 0, best0 = 0, best1 = 0;
        for (int i = 0; i <= (int) len + 1; i++) {
            double u = Math.min(1, i / len);
            int x = (int) Math.floor(a[0] + (b[0] - a[0]) * u), z = (int) Math.floor(a[1] + (b[1] - a[1]) * u);
            if (i <= (int) len && t.in(x, z) && !t.wet(x, z)) continue;
            if (i - 1 - from > best1 - best0) {
                best0 = from;
                best1 = i - 1;
            }
            from = i + 1;
        }
        if (best1 - best0 < 20) return;
        double u = best0 / len, v = best1 / len;
        Route r = Route.through(t, rank == 0 ? mainParams(RoadNetwork.ROAD) : laneParams(), new double[]{a[0] + (b[0] - a[0]) * u, a[1] + (b[1] - a[1]) * u},
                new double[]{a[0] + (b[0] - a[0]) * v, a[1] + (b[1] - a[1]) * v});
        lay(rank, r, Double.NaN, Double.NaN, false, 0, null, RoadNetwork.PATH);
    }

    /** The easiest direction for a street out of the centre, well away from those in use. */
    /** How far a street that only leads out of the place goes: it ends well before a stream or well behind it, not on its bank. */
    private double clearOfWater(double cx, double cz, double a, double len) {
        double first = -1, last = -1;
        for (double d = 8; d < len + 12; d++) {
            if (!t.wet((int) Math.floor(cx + Math.cos(a) * d), (int) Math.floor(cz + Math.sin(a) * d))) continue;
            if (first < 0) first = d;
            last = d;
        }
        if (first < 0 || last < len - 14) return len;
        return first > 34 || last - first > 30 ? Math.max(20, first - 8) : last + 20;
    }

    private double easiest(double cx, double cz, List<Double> used) {
        double best = 90, ba = Double.NaN;
        next:
        for (int k = 0; k < 16; k++) {
            double a = Route.ANGLE[k];
            for (double u : used) if (Math.abs(Math.IEEEremainder(a - u, 2 * Math.PI)) < 1.7) continue next;
            double c = rand() * 5;
            int prev = p.centreY;
            for (int d = 8; d <= 56; d += 8) {
                int x = (int) (cx + Math.cos(a) * d), z = (int) (cz + Math.sin(a) * d);
                if (!t.in(x, z)) continue next;
                if (t.wet(x, z)) c += t.sea[t.i(x, z)] ? 60 : bank != null ? 40 : 12;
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
}
