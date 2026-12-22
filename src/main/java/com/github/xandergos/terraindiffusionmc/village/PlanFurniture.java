package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Last stage of a plan: the final surfaces and everything that stands on streets, squares, quays and before the houses.
 * Each group of things draws its own random numbers, so that a new house moves nothing that stood before.
 */
abstract class PlanFurniture extends PlanRenewal {
    PlanFurniture(SettlementIndex.Settlement s) {
        super(s);
    }

    /** Starts a row of random numbers of its own for one group of things. */
    private void draw(int group, long what) {
        rng = SettlementIndex.mix(s.seed() ^ 0x5DEECE66DL * group, (int) what, (int) (what >>> 32));
    }

    // ============================================================================================ surfaces

    /** Where the last house, gate or side street of an open end lies: from there on it is a cart track. */
    private double last(Way w) {
        double last = 14;
        for (Way.Front g : w.fronts) last = Math.max(last, g.a1 + 5);
        for (double[] m : w.mouths) last = Math.max(last, m[0] + 5);
        return last;
    }

    private static boolean track(Way w) {
        return w.link == null && !w.joined && w.rank == 0;
    }

    private Paving.Style style(Way w) {
        return streetStyle(w.rank, w.r.p.half);
    }

    /** In a paved place the paving goes up to the house fronts: a bare strip of a column or two between them is laid too. */
    void strips() {
        if (!paved) return;
        List<int[]> add = new ArrayList<>();
        for (int i = 0; i < l.kind.length; i++) {
            if (l.kind[i] != Layout.NONE && l.kind[i] != Layout.VERGE || t.wy[i] != Terrain.DRY) continue;
            int x = i % t.w, z = i / t.w;
            if (x < 3 || z < 3 || x > t.w - 4 || z > t.h - 4) continue;
            for (int s : new int[]{1, -1, t.w, -t.w}) {
                int from = l.kind[i + s] == Layout.STREET ? i + s : l.kind[i + 2 * s] == Layout.STREET && l.kind[i + s] == l.kind[i] ? i + 2 * s : -1, d = from == i + s ? 2 : 1, house = -1;
                if (from < 0) continue;
                for (int k = 1; k <= d && house < 0; k++) if (l.kind[i - k * s] == Layout.PLOT) house = i - k * s;
                    else if (l.kind[i - k * s] != l.kind[i]) break;
                if (house < 0 || Math.abs(l.lv[house] - l.lv[from]) > 2 || Math.abs(2 * t.g[i] - l.lv[from]) > 2 || l.stair[from] != 0 || l.owner[from] <= 0 || l.owner[from] >= 1000) continue;
                add.add(new int[]{i, from});
                break;
            }
        }
        for (int[] q : add) {
            int i = q[0], f = q[1];
            l.claim(t.x0 + i % t.w, t.z0 + i / t.w, Layout.STREET, l.lv[f], l.owner[f]);
            l.along[i] = l.along[f];
            l.off[i] = l.off[f] + (l.off[f] < 0 ? -1 : 1);
            l.top[i] = l.top[f];
            l.half[i] = l.half[f];
            l.fill[i] = l.fill[f];
        }
    }

    /**
     * Lets the carriageway of a rich town's streets down by half a block between its footways. The footway keeps the level
     * of the ground and of the doors, and both climb at the same places. Where a lane comes in the kerb is let down too.
     * A street that runs aslant to the blocks keeps its carriageway level with the footways, for its kerb would be a saw;
     * there a line of other stones marks the edge.
     */
    void kerbs() {
        for (Way w : ways) {
            Paving.Style st = style(w);
            if (st.inner() <= 0) continue;
            Route r = w.r;
            int[] steep = Paving.steps(r, true)[1];
            double end = track(w) ? last(w) - 1 : r.length() + 9;
            boolean[] low = new boolean[r.n];
            int straight = 0;
            for (int i = 0; i < r.n; i++) if (Math.min(Math.abs(Math.sin(r.heading(i))), Math.abs(Math.cos(r.heading(i)))) < 0.3) straight++;
            boolean sunk = straight > 0.72 * r.n;
            for (int i = 0; i < r.n; i++) {
                low[i] = sunk && r.s[i] > w.begins + (w.link == null ? -1 : 1) && r.s[i] < end && r.halfAt(i) >= st.inner() + 0.55;
                for (int k = Math.max(0, i - 4); k <= Math.min(r.n - 1, i + 4) && low[i]; k++) if (steep[k] != 0 || Math.abs(k - i) < 3 && r.spanAt(k) != null) low[i] = false;
            }
            // 1 carriageway, 2 footway
            byte[] m = new byte[l.kind.length];
            List<Integer> on = new ArrayList<>();
            for (int i = 0; i < l.kind.length; i++) {
                if (l.owner[i] != w.owner || l.kind[i] != Layout.STREET || l.stair[i] != 0 || l.pass[i]) continue;
                m[i] = (byte) (Math.abs(l.off[i]) <= st.inner() ? 1 : 2);
                on.add(i);
            }
            // no teeth in the kerb: a column goes with the three that stand round it
            for (int round = 0; round < 2; round++)
                for (int i : on) {
                    int x = i % t.w, z = i / t.w, n = 0;
                    if (x == 0 || z == 0 || x == t.w - 1 || z == t.h - 1) continue;
                    for (int j : new int[]{i + 1, i - 1, i + t.w, i - t.w}) if (m[j] == 3 - m[i]) n++;
                    if (n >= 3) m[i] = (byte) (3 - m[i]);
                }
            // where the way is hardly wider than its carriageway, a few stones of footway would lie there like lost ones
            boolean[] seen = new boolean[m.length];
            for (int i : on) {
                if (m[i] != 2 || seen[i]) continue;
                List<Integer> part = new ArrayList<>(List.of(i));
                seen[i] = true;
                for (int q = 0; q < part.size(); q++) for (int j : new int[]{part.get(q) + 1, part.get(q) - 1, part.get(q) + t.w, part.get(q) - t.w})
                    if (j >= 0 && j < m.length && m[j] == 2 && !seen[j]) {
                        seen[j] = true;
                        part.add(j);
                    }
                if (part.size() < 9) for (int j : part) m[j] = 1;
            }
            for (int i : on) {
                boolean down = m[i] == 1, kerb = false;
                for (int j : new int[]{i + 1, i - 1, i + t.w, i - t.w}) if (j >= 0 && j < m.length && m[j] == 1) kerb = m[i] == 2;
                if (!down) for (double[] q : w.mouths) if (Math.abs(q[0] - l.along[i]) < 2.1 && q[1] * l.off[i] > 0) down = true;
                if (down && low[near(r, l.along[i])]) l.lv[i]--;
                int x = t.x0 + i % t.w, z = t.z0 + i / t.w;
                if (kerb || down && m[i] == 2) l.surface(x, z, stones.drain(), stones.drainSlab(), Things.s(Blocks.DIRT));
                else if (m[i] == 2) {
                    if (l.top[i] != stones.mossy()) l.surface(x, z, stones.flag(), stones.flagSlab(), Things.s(Blocks.DIRT));
                } else if (l.top[i] == stones.flag()) l.surface(x, z, stones.sett(), stones.settSlab(), Things.s(Blocks.DIRT));
            }
            // no single stone left standing in the carriageway, none missing in the kerb
            for (int round = 0; round < 3; round++)
                for (int i : on) {
                    int x = i % t.w, z = i / t.w, up = 0, down = 0;
                    if (x == 0 || z == 0 || x == t.w - 1 || z == t.h - 1) continue;
                    for (int j : new int[]{i + 1, i - 1, i + t.w, i - t.w}) if (Layout.walk(l.kind[j])) if (l.lv[j] > l.lv[i]) up++; else if (l.lv[j] < l.lv[i]) down++;
                    if (down >= 3) l.lv[i]--;
                    else if (up >= 3) l.lv[i]++;
                }
        }
    }

    /**
     * Where a street along the water meets the head of a bridge it goes on across it: the quay climbs to the deck, half a
     * block at a time, and the parapet leaves a gap as wide as the quay.
     */
    void bridgeheads() {
        int w = t.w, n = w * t.h;
        List<int[]> meet = new ArrayList<>();   // column of the parapet, of the quay, of the carriageway
        for (int i = w; i < n - w; i++) {
            if (l.kind[i] != Layout.BRIDGE) continue;
            for (int d : new int[]{1, -1, w, -w})
                if (l.kind[i + d] == Layout.QUAY && l.kind[i - d] == Layout.BRIDGE && l.kind[i - 2 * d] == Layout.BRIDGE && Math.abs(l.lv[i - d] - l.lv[i + d]) <= 7) meet.add(new int[]{i, i + d, i - d});
        }
        if (meet.isEmpty()) return;
        // how far a column is from the next door: there the quay stays as it is
        int[] free = new int[n], to = new int[n];
        java.util.Arrays.fill(free, 9);
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        for (int i = w; i < n - w; i++) {
            if (!quay(i)) continue;
            for (int d : new int[]{1, -1, w, -w}) if (l.kind[i + d] == Layout.PLOT || l.kind[i + d] == Layout.KERB) free[i] = 0;
            if (free[i] == 0) q.add(i);
        }
        while (!q.isEmpty()) {
            int i = q.poll();
            for (int d : new int[]{1, -1, w, -w}) if (i + d >= 0 && i + d < n && quay(i + d) && free[i + d] > free[i] + 1) {
                free[i + d] = free[i] + 1;
                q.add(i + d);
            }
        }
        // the level a column should have for a climb of half a block to each column
        short[] was = l.lv.clone();
        java.util.Arrays.fill(to, Integer.MIN_VALUE);
        for (int sign = 1; sign >= -1; sign -= 2) {
            java.util.Arrays.fill(to, Integer.MIN_VALUE);
            for (int[] m : meet) if (sign * (was[m[2]] - was[m[1]]) > 1) {
                to[m[1]] = Math.max(to[m[1]], sign * was[m[2]] - 1);
                q.add(m[1]);
            }
            while (!q.isEmpty()) {
                int i = q.poll();
                for (int d : new int[]{1, -1, w, -w}) {
                    int j = i + d;
                    if (j < 0 || j >= n || !quay(j) || to[j] >= to[i] - 1 || to[i] - 1 <= sign * was[j]) continue;
                    to[j] = to[i] - 1;
                    q.add(j);
                }
            }
            for (int i = 0; i < n; i++) if (to[i] != Integer.MIN_VALUE) l.lv[i] = (short) (was[i] + sign * Math.max(0, Math.min(free[i], to[i] - sign * was[i])));
        }
        for (int[] m : meet) {
            int L = l.lv[m[2]], x = t.x0 + m[0] % w, z = t.z0 + m[0] / w, ix = t.x0 + m[2] % w, iz = t.z0 + m[2] / w, y = L >> 1;
            BlockState way = l.o.get(ix, y - 1, iz), half = (L & 1) != 0 ? l.o.get(ix, y, iz) : null;
            if (Math.abs(L - l.lv[m[1]]) > 1 || way == null) continue;
            l.o.set(x, y - 1, z, way);
            for (int k = 0; k < 4; k++) l.o.set(x, y + k, z, k == 0 && half != null ? half : Overlay.AIR);
            l.lv[m[0]] = (short) L;
        }
    }

    private boolean quay(int i) {
        return l.kind[i] == Layout.QUAY || l.kind[i] == Layout.QUAY_EDGE;
    }

    /** The sample of a line nearest to an arc measured from its beginning. */
    private static int near(Route r, double at) {
        int i = r.nearestArc(at);
        while (i > 0 && Math.abs(r.s[i - 1] - at) < Math.abs(r.s[i] - at)) i--;
        while (i < r.n - 1 && Math.abs(r.s[i + 1] - at) < Math.abs(r.s[i] - at)) i++;
        return i;
    }

    /** Roads keep their country surface up to the first houses; the square gets its paving. */
    void relay() {
        for (Way w : ways) {
            boolean road = w.link != null && w.begins > 0;
            if (!road && !track(w)) continue;
            // a street that ends in the fields is a cart track from the last door on
            Paving.Style st = road ? roadStyle(w.link, w.r.p.half) : new Paving.Style(Paving.Kind.TRAIL, 1.4, false, false, 0.6, damp, stones, pal, s.seed());
            double last = road ? 0 : last(w);
            for (int i = 0; i < l.kind.length; i++) {
                if (l.owner[i] != w.owner || l.kind[i] != Layout.STREET || l.stair[i] != 0 || t.marsh[i] || (road ? l.along[i] >= w.begins : l.along[i] <= last)) continue;
                Paving.lay(l, t.x0 + i % t.w, t.z0 + i / t.w, st, l.along[i], l.off[i], road ? 0.2 : 0.3, Paving.climb(w.r, near(w.r, l.along[i]), 5));
            }
        }
        // stone where stone is at hand or there is money, planks pegged into the ground elsewhere
        BlockState slab = paved || pal.tradition() == Tradition.HIGHLAND || pal.tradition() == Tradition.NORTH_COAST ? stones.settSlab() : pal.arid() ? Things.s(Blocks.MUD_BRICK_SLAB) : pal.woodSlab();
        for (Way w : ways) Paving.rows(l, w.r, w.owner, Layout.STREET, slab);
        Paving.sills(l, slab);
        aprons();
        // a trodden place before a house ends in stones where the lane lies lower
        for (int i = t.w; i < l.kind.length - t.w; i++) {
            boolean way = l.kind[i] == Layout.STREET && l.stair[i] == 0 && l.top[i] != null && (l.top[i].is(Blocks.DIRT_PATH) || l.top[i].is(Blocks.GRASS_BLOCK) || l.top[i].is(Blocks.COARSE_DIRT) || l.top[i].is(Blocks.GRAVEL));
            if (!way && l.kind[i] != Layout.KERB && (l.kind[i] != Layout.YARD || l.fill[i] == null) || l.half[i] != null || l.taken[i] && l.kind[i] == Layout.YARD) continue;
            boolean edge = false;
            for (int j : new int[]{i + 1, i - 1, i + t.w, i - t.w}) if (Layout.walk(l.kind[j]) && l.half[j] == null && l.lv[i] + (l.flat[i] ? 1 : 0) - l.lv[j] - (l.flat[j] ? 1 : 0) >= 2) edge = true;
            int x = t.x0 + i % t.w, z = t.z0 + i / t.w;
            if (edge && way) l.top[i] = Stonework.block(pal, Stonework.Use.RUBBLE, Stonework.Form.FULL, x, l.lv[i] >> 1, z);
            else if (edge) l.surface(x, z, Stonework.block(pal, Stonework.Use.RUBBLE, Stonework.Form.FULL, x, l.lv[i] >> 1, z), null, pal.rubble());
        }
        if (!hasSquare()) return;
        for (int z = qz0; z < qz0 + qh; z++)
            for (int x = qx0; x < qx0 + qw; x++) {
                if (l.at(x, z) != Layout.SQUARE) continue;
                int ex = Math.min(x - qx0, qx0 + qw - 1 - x), ez = Math.min(z - qz0, qz0 + qh - 1 - z), e = rim(x, z);
                if (p.form == Form.GREEN) {
                    if (e >= 3) l.surface(x, z, Things.s(Blocks.GRASS_BLOCK), null, Things.s(Blocks.DIRT));
                    else Paving.lay(l, x, z, streetStyle(0, 1.4), ex < ez ? z : x, e - 1, 0.1, 0);
                    continue;
                }
                if (!paved) {
                    Paving.lay(l, x, z, new Paving.Style(Paving.Kind.GRAVEL, 40, false, false, 0.5, damp, stones, pal, s.seed()), x, 0, 0, 0);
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

    /**
     * The strip under a house's eaves goes with the street: in a paved place flagstones or setts, as the house has it, else
     * trodden earth before the door and grass beside it. Where the street falls away below it, it ends in a stone edge.
     */
    private void aprons() {
        for (Plot q : plots) {
            if (q.type.frontWall <= 0 || q.type.ownGround()) continue;
            double u = SettlementIndex.unit(SettlementIndex.mix(q.seed, 31, 7));
            BlockState stone = u < 0.45 ? stones.flag() : u < 0.8 ? stones.sett() : stones.other();
            for (int lz = 0; lz < Math.min(q.d, q.type.frontWall); lz++)
                for (int lx = 0; lx < q.w; lx++) {
                    int x = q.wx(lx, lz), z = q.wz(lx, lz);
                    if (!t.in(x, z) || l.at(x, z) != Layout.PLOT) continue;
                    boolean edge = false;
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        int i = t.near(x + d.getStepX(), z + d.getStepZ());
                        if (l.kind[i] != Layout.PLOT && (l.kind[i] == Layout.NONE ? 2 * t.g[i] : l.lv[i]) < 2 * q.gy - 1) edge = true;
                    }
                    BlockState top = paved ? stone : edge ? Stonework.block(pal, Stonework.Use.RUBBLE, Stonework.Form.FULL, x, q.gy - 1, z)
                            : Math.abs(lx - (q.w - 1) / 2.0) < 1.6 ? Things.s(pal.arid() || u < 0.5 ? Blocks.DIRT_PATH : Blocks.GRAVEL) : u < 0.7 && damp > 0.1 ? Things.s(Blocks.GRASS_BLOCK) : Things.s(Blocks.DIRT_PATH);
                    l.o.column(x, z, q.gy, top, pal.rubble(), -1);   // shutters and trapdoors of the front hang over it
                }
        }
    }

    // ============================================================================================ furniture

    void furnish(int n, Tradition tr) {
        doors();
        ends(n);
        for (Way w : ways) if (w.link != null && w.link.cls <= RoadNetwork.TRUNK && w.begins > 0 && stand(w)) break;
        Boundaries b = new Boundaries(this);
        b.run();
        if (b.shut > 0) p.notes.add(b.shut + " of " + b.walled + " parcels open only through the house");
        draw(1, 0);
        if (hasSquare()) squareThings(n);
        for (int k = 0; k < quays.size(); k++) {
            draw(2, k);
            // nothing is stacked up where a street comes out on the quay
            for (Way w : ways) for (int e = 0; e < w.r.n; e += Math.max(1, w.r.n - 1)) for (int c = 0; c < 9; c++) l.take((int) Math.floor(w.r.x[e]) + c % 3 - 1, (int) Math.floor(w.r.z[e]) + c / 3 - 1);
            wall(quays.get(k));
            quayThings(quays.get(k), n);
        }
        houseThings();
        yardThings();
        lamps();
        if (tr != Tradition.NORTH_COAST) avenues(tr);
        signpost();
        if (KeptTree.living()) new PlanTrees(this).plant(n);
    }

    /** Keeps the ways to doors free, those of houses still to come as well. */
    void doors() {
        for (List<Plot> ps : List.of(plots, later))
            for (Plot q : ps) {
                if (q.type == BuildingType.MARKET_HALL) continue;
                BuildingSite b = q.site(t, p.palette, p.targetBuildings);
                for (int[] d : BuildingCatalogue.doors(b))
                    for (int k = 0; k < 4; k++)
                        for (int a = k > 1 ? 0 : -1; a <= (k > 1 ? 0 : 1); a++) l.take(b.worldX(d[0] + a, d[1] - k), b.worldZ(d[0] + a, d[1] - k));
            }
    }

    /**
     * The main gate of a rich town: a tower with a guard room over its busiest road, which runs through under it. Only where
     * the road comes in straight and level along one of the axes; elsewhere the town has a gate like the others.
     */
    void gatehouse(int n) {
        Way w = arch;
        int i = w == null ? -1 : archAt;
        Plot q = w == null || w.rank < -2 ? null : passage(w, i);
        if (n < 50 || q == null) return;
        int id = plots.size(), c = q.w / 2, m = q.d / 2, gy = q.gy, x = (int) Math.floor(w.r.x[i]), z = (int) Math.floor(w.r.z[i]);
        // the road may come in at a slant: it widens to a small space before and behind the passage
        for (int lz = -3; lz < q.d + 3; lz++)
            for (int lx = c - 2; lx <= c + 2; lx++) {
                int a = q.wx(lx, lz), b = q.wz(lx, lz);
                if (l.kind[t.i(a, b)] != Layout.STREET) l.claim(a, b, Layout.STREET, 2 * gy, w.owner);
            }
        for (int lz = 0; lz < q.d; lz++)
            for (int lx = 0; lx < q.w; lx++) {
                int a = q.wx(lx, lz), b = q.wz(lx, lz), j = t.i(a, b);
                if (Math.abs(lx - c) <= 2) {
                    l.lv[j] = (short) (2 * gy);
                    l.pass[j] = true;
                } else if (lz > 0 && lz < q.d - 1) l.claim(a, b, Layout.PLOT, 2 * gy, 1000 + id);
                l.taken[j] = true;
            }
        for (int lz = -4; lz < q.d + 4; lz++) for (int lx = 0; lx < q.w; lx++) keep(q.wx(lx, lz), q.wz(lx, lz), false);
        q.seed = SettlementIndex.mix(s.seed(), 77, i);
        q.age = plots.size() + 1;
        q.out = way(q.midX(), q.midZ());
        q.rank = 0;
        plots.add(q);
        w.gate = -1;
        w.begins = Math.max(0, w.r.s[i] - 5);
        // the name of the place on a board beside the road, some steps before the gate
        Direction out = q.facing;
        for (int f = 6; f < 12; f++)
            for (int k = 4; k < 7; k++) {
                int a = x + out.getStepX() * (m + f) + out.getClockWise().getStepX() * k, b = z + out.getStepZ() * (m + f) + out.getClockWise().getStepZ() * k;
                if (!l.free(a, b) || l.walkable(a, b) || Math.abs(t.ground(a, b) - gy) > 1) continue;
                Things.nameBoard(l, a, b, t.ground(a, b), out, p.name, pal);
                l.take(a, b);
                return;
            }
    }

    /** Gates, gateposts and name boards where the roads come in, at the places kept for them. */
    void ends(int n) {
        for (Way w : ways) {
            if (w.link == null || w.gate < 0) continue;
            int i = w.gate, x = (int) Math.floor(w.r.x[i]), z = (int) Math.floor(w.r.z[i]), y = (l.lv[t.i(x, z)] + 1) >> 1, half = (int) Math.round(w.r.halfAt(i));
            Direction in = Things.dir(w.r.heading(i));
            for (int k = -10; k <= 10; k++)
                for (int d = -2; d <= 2; d++) keep(x + in.getStepX() * d + in.getClockWise().getStepX() * k, z + in.getStepZ() * d + in.getClockWise().getStepZ() * k, false);
            if (n >= 13 && w.link.cls != RoadNetwork.PATH && w.level) Things.gate(l, x, z, y, in, half, p.name, pal, paved || pal.tradition() == Tradition.HIGHLAND, n >= 30, s.seed() + i);
            else if (n >= 7 && w.level) Things.gateposts(l, x, z, y, in, half, p.name, pal);
            else for (int k = half + 1; k < half + 4; k++) {
                int bx = x + in.getClockWise().getStepX() * k, bz = z + in.getClockWise().getStepZ() * k;
                if (!l.free(bx, bz) || Math.abs(t.ground(bx, bz) - y) > 1) continue;
                Things.nameBoard(l, bx, bz, t.ground(bx, bz), in.getOpposite(), p.name, pal);
                break;
            }
        }
    }

    /** A place for wagons beside the main road, shortly before the first houses: level, gravelled, with a trough and a rail. */
    private boolean stand(Way w) {
        Route r = w.r;
        for (double at = Math.min(r.length() - 16, w.begins + 6); at > 16; at -= 4)
            for (int side = -1; side <= 1; side += 2) {
                int a = r.nearestArc(at - 6), b = r.nearestArc(at + 6), m = (a + b) / 2;
                if (Math.abs(r.y[a] - r.y[b]) > 1 || Math.abs(Math.sin(r.heading(a) - r.heading(b))) > 0.2) continue;
                boolean bridge = false;
                for (int i = a; i <= b; i++) if (r.spanAt(i) != null) bridge = true;
                if (bridge) continue;
                int level = (int) Math.round(r.y[m]);
                List<int[]> cells = new ArrayList<>();
                boolean ok = true;
                double h = r.heading(m), ox = r.x[m], oz = r.z[m], in = r.halfAt(m) + 0.3;
                int R = 14;
                for (int z = (int) oz - R; z <= oz + R && ok; z++)
                    for (int x = (int) ox - R; x <= ox + R; x++) {
                        double dx = x + 0.5 - ox, dz = z + 0.5 - oz, u = dx * Math.cos(h) + dz * Math.sin(h), v = side * (-dx * Math.sin(h) + dz * Math.cos(h));
                        if (Math.abs(u) > 6.6 || v < in - 1.5 || v > in + 5.4) continue;
                        if (l.at(x, z) == Layout.STREET) continue;
                        if (!l.free(x, z) || l.taken(x, z) || l.reserved[t.i(x, z)] || Math.abs(t.ground(x, z) - level) > 2) {
                            ok = false;
                            break;
                        }
                        cells.add(new int[]{x, z});
                    }
                if (!ok || cells.size() < 58) continue;
                for (int[] c : cells) {
                    l.claim(c[0], c[1], Layout.KERB, 2 * level, w.owner);
                    double n = Layout.noise(c[0], c[1], 4, s.seed() + 40);
                    l.surface(c[0], c[1], n < 0.3 ? stones.sett() : n < 0.75 ? Things.s(Blocks.GRAVEL) : Things.s(Blocks.COARSE_DIRT), stones.settSlab(), Things.s(Blocks.DIRT));
                }
                p.stands.add(new SettlementPlan.Stand(ox - Math.sin(h) * side * (in + 2.5), level, oz + Math.cos(h) * side * (in + 2.5), h));
                Direction al = SettlementPlanner.positive(Things.dir(h));
                int tx = (int) Math.floor(ox - Math.sin(h) * side * (in + 6)), tz = (int) Math.floor(oz + Math.cos(h) * side * (in + 6));
                if (l.free(tx, tz) && !l.taken(tx, tz) && Math.abs(t.ground(tx, tz) - level) <= 1) Things.trough(l, tx, tz, t.ground(tx, tz), al, 2, pal);
                return true;
            }
        return false;
    }

    /** Whether a street column can carry something and still leave {@code clear} columns to pass. */
    boolean room(int x, int z, int clear) {
        if (!l.walkable(x, z) || l.taken(x, z) || (l.lv[t.i(x, z)] & 1) != 0 || l.stair[t.i(x, z)] != 0) return false;
        // on one side at least along each of the two axes, so that a way is never narrowed below that
        boolean alongX = false, alongZ = false;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int k = 1;
            while (k <= clear && l.walkable(x + d.getStepX() * k, z + d.getStepZ() * k) && !l.taken(x + d.getStepX() * k, z + d.getStepZ() * k)) k++;
            if (k > clear) if (d.getAxis() == Direction.Axis.X) alongX = true; else alongZ = true;
        }
        return alongX && alongZ;
    }

    boolean roomRow(int x, int z, Direction al, int from, int to, int clear) {
        for (int k = from; k <= to; k++) if (!room(x + al.getStepX() * k, z + al.getStepZ() * k, clear) || l.lv[t.i(x + al.getStepX() * k, z + al.getStepZ() * k)] != l.lv[t.i(x, z)]) return false;
        return true;
    }

    void squareThings(int n) {
        boolean hall = false, wide = qw >= qh, green = p.form == Form.GREEN;
        Tradition tr = pal.tradition();
        for (Plot q : plots) if (q.type == BuildingType.MARKET_HALL) hall = true;
        // fountain or well, and an old tree with a stone bench round it, share the open part
        int x0 = qx0 + (hall && wide ? 16 : 0), z0 = qz0 + (hall && !wide ? 16 : 0), w = qx0 + qw - x0, h = qz0 + qh - z0;
        int tx = wide && !hall ? qx0 + qw * 3 / 4 : x0 + w / 2 - 1, tz = wide || hall ? z0 + h / 2 - 1 : qz0 + qh * 3 / 4;
        if (hall) {
            if (wide) tz = qz0 + 4;
            else tx = qx0 + 4;
        }
        int fx = hall ? (wide ? x0 + w / 2 : qx0 + qw - 5) : wide ? qx0 + qw / 4 + 1 : qx0 + qw / 2, fz = hall ? (wide ? qz0 + qh - 5 : z0 + h / 2) : wide ? qz0 + qh / 2 : qz0 + qh / 4 + 1;
        // water: a basin with a column in stone-built towns, one under a roof in the wet hills, a sweep well on the plains
        int cw = tr == Tradition.WET_HILLS || tr == Tradition.INLAND && (s.seed() >>> 12 & 3) == 0 ? 1 : tr == Tradition.STEPPE ? 2 : 0;
        if (cw == 1 && n >= 12 && Math.min(w, h) >= 11 && clear(fx - 3, fz - 3, 7, 7, Layout.SQUARE)) Decor.pavilion(l, fx, fz, qy, qw >= qh ? Direction.EAST : Direction.SOUTH, pal);
        else if (cw == 2 && clear(fx - 5, fz - 5, 11, 11, Layout.SQUARE)) Decor.sweep(l, fx, fz, qy, qw >= qh ? Direction.EAST : Direction.SOUTH, pal);
        else if (paved && n >= 14 && Math.min(w, h) >= 7) Things.fountain(l, fx, fz, qy, n >= 30 && !hall ? 3 : 2, pal);
        else well(fx, fz, qy);
        Things.Tree old = Things.treeOf(pal, true, rand());
        if (old != Things.Tree.NONE && !l.taken(tx, tz) && !l.taken(tx + 1, tz + 1)) {
            // a living trunk stands in the middle of its column, and an old one fills the columns round it too
            int a = KeptTree.living() ? -2 : -1;
            for (int dz = a; dz <= 2; dz++)
                for (int dx = a; dx <= 2; dx++) {
                    boolean in = dx > a && dx <= 1 && dz > a && dz <= 1, corner = (dx == a || dx == 2) && (dz == a || dz == 2);
                    if (in) l.o.set(tx + dx, qy - 1, tz + dz, Things.s(Blocks.ROOTED_DIRT));
                    else if (paved && !corner) l.o.set(tx + dx, qy, tz + dz, pal.dressedSlab());
                    l.take(tx + dx, tz + dz);
                }
            Things.tree(l, tx, tz, qy, old, Things.Age.OLD, Things.Use.SQUARE, s.seed());
        }
        if (green) for (int a = 0; a < 3 + n / 8; a++) {
            int x = qx0 + 4 + (int) (rand() * (qw - 8)), z = qz0 + 4 + (int) (rand() * (qh - 8));
            boolean ok = true;
            for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) if (l.taken(x + dx, z + dz)) ok = false;
            if (ok) Things.tree(l, x, z, qy, Things.treeOf(pal, false, rand()), rand() < 0.4 ? Things.Age.OLD : Things.Age.GROWN, Things.Use.SQUARE, SettlementIndex.mix(s.seed(), a, 5));
        }
        Direction side = wide ? Direction.SOUTH : Direction.EAST;   // from the first long side into the square
        Direction al = SettlementPlanner.positive(side.getClockWise());
        for (int a = 3; a < Math.max(qw, qh) - 3; a++) {
            int x = wide ? qx0 + a : qx0 + 1, z = wide ? qz0 + 1 : qz0 + a;
            boolean mouth = false;   // not across a street that comes in here
            for (int e = -1; e <= 1; e++) for (int b = 0; b < 3; b++) if (l.at(x + al.getStepX() * e - side.getStepX() * b, z + al.getStepZ() * e - side.getStepZ() * b) == Layout.STREET) mouth = true;
            if (mouth || !roomRow(x, z, al, -1, 1, 3)) continue;
            Things.noticeBoard(l, x, z, qy, side, pal, p.name);
            break;
        }
        for (int a = Math.max(qw, qh) - 4; a > 3; a--) {
            int x = wide ? qx0 + a : qx0 + qw - 2, z = wide ? qz0 + qh - 2 : qz0 + a;
            if (!roomRow(x, z, al, -1, 1, 3)) continue;
            Things.bell(l, x, z, qy, side.getOpposite(), pal);
            break;
        }
        // a column where the roads are measured from, a stage in the big towns, a swing on a green
        if (n >= 20 && !green) for (int k = 0; k < 30; k++) {
            int x = qx0 + 4 + (int) (rand() * (qw - 8)), z = qz0 + 4 + (int) (rand() * (qh - 8));
            if (!clear(x - 3, z - 3, 7, 7, Layout.SQUARE)) continue;
            Decor.column(l, x, z, qy, pal, n >= 40);
            break;
        }
        if (n >= 45 && rand() < 0.6) for (int k = 0; k < 30; k++) {
            Direction f = Direction.from2DDataValue((int) (rand() * 4));
            int x = qx0 + 5 + (int) (rand() * (qw - 10)), z = qz0 + 5 + (int) (rand() * (qh - 10));
            if (!clear(x - 4, z - 4, 9, 9, Layout.SQUARE)) continue;
            Decor.stage(l, x, z, qy, f, pal, s.seed());
            break;
        }
        if (green && n >= 6) for (int k = 0; k < 40; k++) {
            int x = qx0 + 5 + (int) (rand() * (qw - 10)), z = qz0 + 5 + (int) (rand() * (qh - 10));
            if (!clear(x - 3, z - 3, 7, 7, Layout.SQUARE)) continue;
            Decor.swing(l, x, z, qy, rand() < 0.5 ? Direction.EAST : Direction.SOUTH, pal);
            break;
        }
        // benches, lamps, beds of bushes and barrels round the edge
        for (int d = 0; d < 4; d++) {
            Direction in = Direction.from2DDataValue(d), pos = SettlementPlanner.positive(in.getClockWise());
            int len = in.getAxis() == Direction.Axis.X ? qh : qw;
            for (int a = 1; a < len - 2; a += 4 + (int) (rand() * 3)) {
                int x = in == Direction.EAST ? qx0 : in == Direction.WEST ? qx0 + qw - 1 : qx0 + a, z = in == Direction.SOUTH ? qz0 : in == Direction.NORTH ? qz0 + qh - 1 : qz0 + a;
                for (int k = 0; k < 14 && rim(x, z) < 0; k++) {
                    x += in.getStepX();
                    z += in.getStepZ();
                }
                if (l.at(x - in.getStepX(), z - in.getStepZ()) == Layout.STREET || !room(x, z, 4)) continue;
                double u = rand();
                if (rich() && u > 0.6 && roomRow(x, z, pos, 0, 2, 4)) {
                    Things.bed(l, x, z, qy, pos, 3, pal, p.tAnn, SettlementIndex.mix(s.seed(), x, z));
                    continue;
                }
                if (u < 0.4) Things.lamp(l, x, z, qy, in, pal, wealth > 0.5 ? 2 : 1);
                else if (u < 0.7 && roomRow(x, z, pos, 0, 1, 4)) Things.bench(l, x, z, qy, pos, in, 2, pal, false);
                else if (u < 0.85 && roomRow(x, z, pos, 0, 1, 4)) Things.barrels(l, x, z, qy, pos, SettlementIndex.mix(s.seed(), x, z));
            }
        }
        if (n >= 16 && !green) stalls(Math.min(5, 1 + n / 10));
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

    // ---- the quay ------------------------------------------------------------------------------------------------

    /**
     * What a riverside street has besides houses: steps down to the water, bollards, lamps, benches that look over it, a
     * low parapet in town where nothing lands; at sea stages, boats and barrels.
     */
    void quayThings(Quay q, int n) {
        Direction along = SettlementPlanner.positive(q.side);
        int lo = q.end(-1), hi = q.end(1), span = hi - lo - 10;
        if (span < 1) return;
        boolean town = q.kind == Quay.Kind.STONE;
        if (!q.river) for (int k = 0, done = 0; k < 30 && done < 1 + n / 22; k++) {
            int a = lo + 5 + (int) (rand() * span);
            if (jetty(q, a, 9 + (int) (rand() * 7), k)) done++;
        }
        boolean[] open = new boolean[q.a1 - q.a0 + 1];
        if (q.kind != Quay.Kind.BANK) for (int a = lo + 6 + (int) (rand() * 8); a < hi - 6; a += 26 + (int) (rand() * 14))
            for (int e = 0; e < 9; e++) if (steps(q, a + e)) {
                for (int u = -2; u < 6; u++) if (a + e + u >= q.a0 && a + e + u <= q.a1) open[a + e + u - q.a0] = true;
                break;
            }
        for (int k = 0; k < (q.river ? 1 : 4 + n / 8); k++) {
            int a = lo + 4 + (int) (rand() * span);
            if (q.at(a)) boat(q, a, q.frontAt(a) + 2 + (int) (rand() * 2), along, k);
        }
        for (int a = lo + 1; a < hi; a++) {
            int f = q.frontAt(a), x = q.px(a, f), z = q.pz(a, f);
            if (!q.at(a) || l.at(x, z) != Layout.QUAY_EDGE || l.taken(x, z) || open[a - q.a0]) continue;
            int m = Math.floorMod(a, q.river ? 7 : 5), y = q.yAt(a);
            if (q.kind == Quay.Kind.BANK) continue;
            boolean flat = (q.lvAt(a) & 1) == 0;
            if (m == 0 && flat) Things.bollard(l, x, z, y, pal);
            else if (town && q.river && Math.floorMod(Math.floorDiv(a, 14), 3) != 0) {
                // a parapet of dressed stone, knee high
                l.o.set(x, y, z, Stonework.block(pal, Stonework.Use.DRESSED, Stonework.Form.SLAB, x, y, z, 2, 0.4, 0.3));
                l.take(x, z);
            }
        }
        for (int a = lo + 2; a < hi - 2; a += 5 + (int) (rand() * 4)) {
            if (!q.at(a) || (q.lvAt(a) & 1) != 0) continue;
            boolean narrow = q.deep < 5;   // there the lamp stands on the edge itself
            int f = q.frontAt(a) - (narrow ? 0 : 1), x = q.px(a, f), z = q.pz(a, f), y = l.y(x, z);
            double u = rand();
            if (narrow && (open[a - q.a0] || l.taken(x, z) || l.at(x, z) != Layout.QUAY_EDGE || n < 10)) continue;
            if (narrow) {
                Things.lamp(l, x, z, y, q.sea.getOpposite(), pal, 1);
                continue;
            }
            if (!room(x, z, q.deep >= 5 ? 3 : 2)) continue;
            if (!q.river && u < 0.4 && roomRow(x, z, along, 0, 1, 2)) Things.barrels(l, x, z, y, along, SettlementIndex.mix(s.seed(), x, z));
            else if (u < 0.65) {
                if (n >= 10) Things.lamp(l, x, z, y, q.sea.getOpposite(), pal, 1);
            } else if (roomRow(x, z, along, 0, 1, 2)) Things.bench(l, x, z, y, along, q.sea, 2, pal, false);
        }
    }

    /** Steps along the wall down to the water, one column wide, with a landing at the bottom. */
    private boolean steps(Quay q, int a) {
        int y = q.yAt(a), f = q.frontAt(a), drop = y - q.lvAt(a) % 2 - (waterAt(q, a) - 1);
        if (drop < 1 || drop > 3) return false;
        for (int e = -1; e <= drop + 1; e++) {
            int x = q.px(a + e, f), z = q.pz(a + e, f), ox = q.px(a + e, f + 1), oz = q.pz(a + e, f + 1);
            if (!q.at(a + e) || q.frontAt(a + e) != f || q.lvAt(a + e) != 2 * y || l.at(x, z) != Layout.QUAY_EDGE || l.taken(x, z)) return false;
            if (e >= 0 && (l.at(ox, oz) != Layout.NONE || !t.wet(ox, oz) && t.ground(ox, oz) >= y - 1)) return false;
        }
        for (int e = 0; e <= drop + 1; e++) {
            int x = q.px(a + e, f), z = q.pz(a + e, f), top = y - 1 - Math.min(e, drop);
            for (int v = top + 1; v < y + 3; v++) l.o.set(x, v, z, Overlay.AIR);
            if (e < drop) l.o.set(x, top, z, pal.dressedStairs().setValue(net.minecraft.world.level.block.StairBlock.FACING, q.side.getOpposite()));
            else l.o.set(x, top, z, Stonework.block(pal, Stonework.Use.DRESSED, Stonework.Form.FULL, x, top, z, 0, 0.9, 0.4));
            l.take(x, z);
        }
        return true;
    }

    private int waterAt(Quay q, int a) {
        for (int k = 1; k < 5; k++) if (t.wet(q.px(a, q.frontAt(a) + k), q.pz(a, q.frontAt(a) + k))) return t.wy[t.i(q.px(a, q.frontAt(a) + k), q.pz(a, q.frontAt(a) + k))];
        return q.waterY;
    }

    void boat(Quay q, int a, int f, Direction along, int k) {
        int x = q.px(a, f), z = q.pz(a, f);
        Direction r = along.getClockWise();
        for (int u = -3; u <= 3; u++)
            for (int v = -1; v <= 1; v++) {
                int cx = x + along.getStepX() * u + r.getStepX() * v, cz = z + along.getStepZ() * u + r.getStepZ() * v;
                if (!t.in(cx, cz) || !t.wet(cx, cz) || l.at(cx, cz) != Layout.NONE || l.taken(cx, cz)) return;
            }
        Things.boat(l, x, z, q.waterY - 1, (k & 1) == 0 ? along : along.getOpposite(), pal, SettlementIndex.mix(s.seed(), a, k));
    }

    /** A landing stage of planks on posts, two wide, out from the quay at offset {@code a}. */
    boolean jetty(Quay o, int a, int len, int k) {
        if (!o.at(a) || !o.at(a + 1) || o.frontAt(a) != o.frontAt(a + 1)) return false;
        int f = o.frontAt(a) + 1;
        for (int q = f; q < f + len + 2; q++)
            for (int b = -3; b <= 4; b++) {
                int x = o.px(a + b, q), z = o.pz(a + b, q);
                if (!t.in(x, z) || !t.wet(x, z) || l.taken(x, z) || l.at(x, z) != Layout.NONE) return false;
            }
        for (int q = f; q < f + len; q++)
            for (int b = 0; b < 2; b++) {
                int x = o.px(a + b, q), z = o.pz(a + b, q);
                boolean head = q == f + len - 1;
                l.claim(x, z, Layout.JETTY, 2 * o.y - 1, 0);
                l.o.set(x, o.y - 1, z, pal.woodSlab());
                if ((q - f) % 4 == 2 || head) for (int y = o.y - 2; y >= t.ground(x, z) - 2; y--) l.o.set(x, y, z, pal.log());
                if (head) {
                    l.o.set(x, o.y - 1, z, pal.log());
                    if (b == 0) {
                        l.o.set(x, o.y, z, pal.fence());
                        l.o.set(x, o.y + 1, z, Things.s(Blocks.LANTERN));
                    }
                }
                l.take(x, z);
            }
        boat(o, a + 4, f + len / 2 + 1, o.sea, k);
        boat(o, a - 3, f + len / 2, o.sea, k + 1);
        return true;
    }

    // ---- streets -------------------------------------------------------------------------------------------------

    /** What stands before the houses: benches, bushes in a bed, barrels, hitching rails, troughs. */
    void houseThings() {
        for (Plot q : plots) {
            if (!q.type.counts() || q.type == BuildingType.MARKET_HALL) continue;
            draw(3, q.seed);
            Direction pos = SettlementPlanner.positive(q.facing.getClockWise());
            // a pair of trees in tubs beside the door of an inn, the hall or a rich house
            boolean fine = q.type == BuildingType.INN || q.type == BuildingType.VILLAGE_HALL || q.type == BuildingType.TAVERN && wealth > 0.4 || q.type.dwelling() && q.wealth == 2 && rand() < 0.4;
            if (fine && Decor.tubs(pal, p.tAnn)) pair(q);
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
                        else bed(q, x, z, y, pos, h);
                    }
                    case TAVERN, INN -> {
                        if (two && u < 0.45) Things.bench(l, x, z, y, pos, q.facing, 2, pal, false);
                        else if (two && u < 0.7) Things.hitching(l, x, z, y, pos, 2, pal);
                        else Things.barrels(l, x, z, y, pos, h | 1);
                    }
                    case SMITHY, BARN, STABLE, HAY_BARN, GRANARY -> {
                        if (two && u < 0.35) Things.trough(l, x, z, y, pos, 2, pal);
                        else if (two && u < 0.6) Things.hitching(l, x, z, y, pos, 2, pal);
                    }
                    default -> {
                        if (!q.type.dwelling()) break;
                        if (two && u < 0.28) Things.bench(l, x, z, y, pos, q.facing, 2, pal, false);
                        else if (u < 0.75) bed(q, x, z, y, pos, h);
                    }
                }
            }
        }
    }

    /** Bushes in the ground before a house, up to three in a row, where people care for such things and the way stays wide. */
    private void bed(Plot q, int x, int z, int y, Direction al, long h) {
        if (q.wealth == 0 && (h & 3) != 0) return;
        int from = 0, to = 0;
        while (to < 2 && roomRow(x, z, al, to + 1, to + 1, 3)) to++;
        while (to - from < 2 && roomRow(x, z, al, from - 1, from - 1, 3)) from--;
        Things.bed(l, x + al.getStepX() * from, z + al.getStepZ() * from, y, al, to - from + 1, pal, p.tAnn, h);
    }

    /** Two tubs, one on either side of the door. */
    private void pair(Plot q) {
        for (int[] d : BuildingCatalogue.doors(q.site(t, p.palette, founding))) {
            for (int e = 2; e < 4; e++) {
                int ax = q.wx(d[0] - e, -1), az = q.wz(d[0] - e, -1), bx = q.wx(d[0] + e, -1), bz = q.wz(d[0] + e, -1);
                if (d[0] - e < 0 || d[0] + e >= q.w || !place(ax, az) || !place(bx, bz) || l.y(ax, az) != l.y(bx, bz)) continue;
                long h = SettlementIndex.mix(q.seed, 4, 4);
                Decor.tub(l, ax, az, l.y(ax, az), pal, p.tAnn, h);
                Decor.tub(l, bx, bz, l.y(bx, bz), pal, p.tAnn, h);
                return;
            }
            return;
        }
    }

    /** Before a wall, on the way or on the strip beside it, with room left to pass. */
    private boolean place(int x, int z) {
        if (l.taken(x, z) || !t.in(x, z)) return false;
        byte k = l.at(x, z);
        return k == Layout.YARD || (k == Layout.KERB || k == Layout.STREET || k == Layout.SQUARE) && room(x, z, 3);
    }

    /** What stands in the yards behind and beside the houses: washing, wood, hives, an arbour, a cart, a corner of useful things. */
    void yardThings() {
        Tradition tr = pal.tradition();
        boolean south = tr == Tradition.COAST || tr == Tradition.DESERT || tr == Tradition.INLAND, sea = harbour != null;
        for (int id = 0; id < plots.size(); id++) {
            Plot q = plots.get(id);
            boolean farm = q.type.farm() || q.type == BuildingType.FARMHOUSE || q.type == BuildingType.CROFT;
            if (!q.type.dwelling() && !farm && q.type != BuildingType.TAVERN && q.type != BuildingType.INN) continue;
            draw(5, q.seed);
            List<int[]> yard = new ArrayList<>();
            for (int z = q.minZ - 14; z < q.minZ + q.sizeZ() + 14; z++)
                for (int x = q.minX - 14; x < q.minX + q.sizeX() + 14; x++) if (l.at(x, z) == Layout.YARD && l.owner[t.i(x, z)] == 1000 + id && !l.taken(x, z)) yard.add(new int[]{x, z});
            int want = Math.min(4, yard.size() / 14), had = 0;
            boolean[] done = new boolean[6];
            for (int k = 0; k < 40 && had < want; k++) {
                int[] c = yard.get((int) (rand() * yard.size()));
                int x = c[0], z = c[1], y = l.y(x, z), what = (int) (rand() * 6);
                Direction r = rand() < 0.5 ? Direction.EAST : Direction.SOUTH, f = Direction.from2DDataValue((int) (rand() * 4));
                long h = SettlementIndex.mix(q.seed, k, 21);
                if (done[what]) continue;
                boolean put = switch (what) {
                    case 0 -> {
                        int len = 4 + (int) (h & 1);
                        if (!strip(x, z, r, len, 1, y)) yield false;
                        Decor.line(l, x, z, y, r, len, pal, sea && (h & 6) == 0, h);
                        yield true;
                    }
                    case 1 -> {
                        if (!strip(x, z, r, 3, 0, y) || !wall(x, z, r, 3)) yield false;
                        Decor.wood(l, x, z, y, r, 3, pal, h);
                        yield true;
                    }
                    case 2 -> {
                        if (p.tAnn < 2 || tr == Tradition.DESERT || !strip(x, z, f.getClockWise(), 3, 1, y)) yield false;
                        Decor.hives(l, x, z, y, f, 3, pal);
                        yield true;
                    }
                    case 3 -> {
                        if (!south || !strip(x - 1, z - 1, Direction.EAST, 3, 0, y) || !strip(x - 1, z, Direction.EAST, 3, 0, y) || !strip(x - 1, z + 1, Direction.EAST, 3, 0, y)) yield false;
                        Decor.arbour(l, x + f.getStepX(), z + f.getStepZ(), y, f, pal, h);
                        yield true;
                    }
                    case 4 -> {
                        if (!farm && rand() < 0.6 || !strip(x - 1, z - 1, Direction.EAST, 3, 0, y) || !strip(x - 1, z, Direction.EAST, 3, 0, y) || !strip(x - 1, z + 1, Direction.EAST, 3, 0, y)) yield false;
                        Things.cart(l, x, z, y, f, pal, h, false);
                        yield true;
                    }
                    default -> {
                        if (!wall(x, z, r, 1)) yield false;
                        Decor.corner(l, x, z, y, pal, farm, h);
                        yield true;
                    }
                };
                if (!put) continue;
                done[what] = what != 5;
                had++;
            }
        }
    }

    /** Whether {@code len} columns of level yard lie free along {@code r}, with {@code side} more on both sides. */
    private boolean strip(int x, int z, Direction r, int len, int side, int y) {
        Direction c = r.getClockWise();
        for (int k = 0; k < len; k++)
            for (int e = -side; e <= side; e++) {
                int bx = x + r.getStepX() * k + c.getStepX() * e, bz = z + r.getStepZ() * k + c.getStepZ() * e;
                if (l.at(bx, bz) != Layout.YARD || l.taken(bx, bz) || l.y(bx, bz) != y) return false;
            }
        return true;
    }

    /** Whether a row of columns lies along the wall of a house or yard. */
    private boolean wall(int x, int z, Direction r, int len) {
        Direction c = r.getClockWise();
        for (int e = -1; e <= 1; e += 2) {
            int n = 0;
            for (int k = 0; k < len; k++) {
                byte q = l.at(x + r.getStepX() * k + c.getStepX() * e, z + r.getStepZ() * k + c.getStepZ() * e);
                if (q == Layout.PLOT || q == Layout.WALL) n++;
            }
            if (n == len) return true;
        }
        return false;
    }

    /** Lamps along the streets, now on one side and now on the other. */
    void lamps() {
        for (Way w : ways) {
            if (w.rank > 1 && w.fronts.isEmpty()) continue;
            draw(4, w.owner);
            double next = w.begins + 8, end = track(w) || w.rank > 1 ? last(w) + 3 : 1e9;
            int side = 1;
            for (int i = 4; i < w.r.n - 3; i++) {
                if (w.r.s[i] < next || w.r.s[i] > end || w.r.spanAt(i) != null) continue;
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
        if (w.r.halfAt(i) < 2.4) for (double q = w.r.halfAt(i); q < w.r.halfAt(i) + 2; q += 0.5)
            if (onFence((int) Math.floor(w.r.x[i] + nx * q), (int) Math.floor(w.r.z[i] + nz * q))) return true;
        for (double q = w.r.halfAt(i) - 0.5; q < w.r.halfAt(i) + 5; q += 0.5) {
            int x = (int) Math.floor(w.r.x[i] + nx * q), z = (int) Math.floor(w.r.z[i] + nz * q);
            if (l.free(x, z) && !l.taken(x, z)) {
                if (Math.abs(t.ground(x, z) - mid) > 1) return false;
                Things.lamp(l, x, z, t.ground(x, z), to, pal, 0);
                return true;
            }
            // on the way only at its very edge, whichever way it is
            if (l.at(x, z) == Layout.STREET && Math.abs(l.off[t.i(x, z)]) < (w.r.halfAt(i) < 2 ? w.r.halfAt(i) - 0.55 : Math.min(w.r.halfAt(i), 2.4) - 0.9)) continue;
            boolean amid = false;
            for (Way o : ways) if (o != w) {
                int j = o.r.nearest(x + 0.5, z + 0.5);
                if (Math.hypot(o.r.x[j] - x - 0.5, o.r.z[j] - z - 0.5) < Math.min(o.r.halfAt(j), 2) + 0.3) amid = true;
            }
            if (amid) continue;
            if (!l.walkable(x + to.getOpposite().getStepX(), z + to.getOpposite().getStepZ()) && room(x, z, 3)) {
                Things.lamp(l, x, z, l.y(x, z), to, pal, 1);
                return true;
            }
        }
        return false;
    }

    /** Where the yards come up to a narrow lane: a lantern on a post of the fence, or on the wall. */
    private boolean onFence(int x, int z) {
        byte k = l.at(x, z);
        if (k != Layout.YARD && k != Layout.GARDEN || !l.taken(x, z)) return false;
        int y = l.y(x, z), top = y;
        while (top < y + 4 && l.o.get(x, top, z) != null && !l.o.get(x, top, z).isAir()) top++;
        if (top == y || top > y + 2) return false;
        BlockState s = l.o.get(x, top - 1, z);
        if (s.is(net.minecraft.tags.BlockTags.FENCE_GATES) || s.is(net.minecraft.tags.BlockTags.DOORS) || s.is(net.minecraft.tags.BlockTags.STAIRS)) return false;
        boolean wall = s.is(net.minecraft.tags.BlockTags.WALLS) || s.is(net.minecraft.tags.BlockTags.SLABS) || s.isSolidRender();
        if (s.is(net.minecraft.tags.BlockTags.SLABS)) top--;
        if (!wall) for (int q = y; q < top; q++) l.o.set(x, q, z, pal.fence());
        for (; top < y + 2; top++) l.o.set(x, top, z, wall ? pal.dressedWall() : pal.fence());
        l.o.set(x, top, z, Things.s(Blocks.LANTERN));
        return true;
    }

    /** Rows of trees along the wide streets of the plains. */
    void avenues(Tradition tr) {
        boolean rows = tr == Tradition.STEPPE || tr == Tradition.BOREAL || tr == Tradition.INLAND;
        for (Way w : ways) {
            if (w.rank != 0) continue;
            Things.Tree k = Things.treeOf(pal, false, SettlementIndex.unit(SettlementIndex.mix(s.seed(), w.owner, 3)) * 0.5);
            for (int i = 6; i < w.r.n - 6; i += tr == Tradition.STEPPE ? 7 : 13) {
                if (w.r.spanAt(i) != null) continue;
                double h = w.r.heading(i);
                for (int sd = -1; sd <= 1; sd += 2) {
                    int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * sd * (w.r.p.half + 2)), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * sd * (w.r.p.half + 2));
                    // elsewhere only now and then, where the houses leave room
                    if (!rows && SettlementIndex.unit(SettlementIndex.mix(s.seed() ^ 0x77E1L, x, z)) > 0.5) continue;
                    if (l.free(x, z) && !l.taken(x, z)) Things.tree(l, x, z, t.ground(x, z), k, Things.ageOf(0, SettlementIndex.mix(s.seed(), x, z)), Things.Use.STREET, SettlementIndex.mix(s.seed(), x, z));
                }
            }
        }
    }

    /** Where the roads part: names, distances and arrows. */
    void signpost() {
        if (entries.isEmpty()) return;
        double cx = midX(), cz = midZ();
        List<Things.Way> all = new ArrayList<>();
        for (Entry e : entries) all.add(new Things.Way(SettlementNames.of(e.link().other(s)), e.link().length() + Math.hypot(e.x() - cx, e.z() - cz) + e.link().other(s).coreRadius() + RoadNetwork.JOINT, Math.atan2(e.z() - cz, e.x() - cx)));
        int mid = l.y((int) Math.floor(cx), (int) Math.floor(cz));
        for (int r = 2; r < 24; r++)
            for (int a = 0; a < 16; a++) {
                double g = a * Math.PI / 8 + 0.2;
                int x = (int) Math.floor(cx + Math.cos(g) * r), z = (int) Math.floor(cz + Math.sin(g) * r), y = l.y(x, z);
                Direction f = null;   // the boards face the way
                for (Direction d : Direction.Plane.HORIZONTAL) if (l.walkable(x + d.getStepX(), z + d.getStepZ())) f = d;
                if (f == null || Math.abs(y - mid) > 3 || !(l.free(x, z) && !l.taken(x, z) || room(x, z, 4))) continue;
                Things.signpost(l, x, z, y, f, all, pal);
                return;
            }
    }
}
