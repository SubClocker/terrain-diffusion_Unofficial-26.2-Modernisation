package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Last stage of a plan: the final surfaces and everything that stands on streets, squares, quays and before the houses.
 * Each group of things draws its own random numbers, so that a new house moves nothing that stood before.
 */
abstract class PlanFurniture extends PlanSquares {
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

    /** In a paved place the paving goes up to the house fronts and to the next paving: a bare strip of a column or two between them is laid too. */
    void strips() {
        if (!paved) return;
        List<int[]> add = new ArrayList<>();
        int[] by = {1, -1, t.w, -t.w};
        for (int i = 0; i < l.kind.length; i++) {
            if (l.kind[i] != Layout.NONE && l.kind[i] != Layout.VERGE || t.wy[i] != Terrain.DRY) continue;
            int x = i % t.w, z = i / t.w;
            if (x < 3 || z < 3 || x > t.w - 4 || z > t.h - 4) continue;
            int joined = between(i);
            if (joined >= 0) {
                add.add(new int[]{i, joined});
                continue;
            }
            for (int s : by) {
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

    /** The column of a street that a bare one between two pavings goes with; -1 for none. */
    private int between(int i) {
        for (int k = 0; k < 2; k++) {
            int s = k == 0 ? 1 : t.w, a = i + s, b = i - s;
            if (l.kind[a] == l.kind[i] && Layout.walk(l.kind[b])) a += s;
            else if (l.kind[b] == l.kind[i] && Layout.walk(l.kind[a])) b -= s;
            if (!Layout.walk(l.kind[a]) || !Layout.walk(l.kind[b]) || Math.abs(l.lv[a] - l.lv[b]) > 1 || Paving.cover(l.top[a], stones) < 2 || Paving.cover(l.top[b], stones) < 2) continue;
            for (int f : new int[]{a, b})
                if (l.kind[f] == Layout.STREET && l.owner[f] > 0 && l.owner[f] < 1000 && l.stair[f] == 0 && Math.abs(2 * t.g[i] - l.lv[f]) <= 2) return f;
        }
        return -1;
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
        int[] by = {1, -1, w, -w};
        List<int[]> meet = new ArrayList<>();   // column of the parapet, of the quay, of the carriageway
        for (int i = w; i < n - w; i++) {
            if (l.kind[i] != Layout.BRIDGE) continue;
            for (int d : by)
                if (l.kind[i + d] == Layout.QUAY && l.kind[i - d] == Layout.BRIDGE && l.kind[i - 2 * d] == Layout.BRIDGE && Math.abs(l.lv[i - d] - l.lv[i + d]) <= 7) meet.add(new int[]{i, i + d, i - d});
        }
        if (meet.isEmpty()) return;
        // how far a column is from the next door: there the quay stays as it is
        int[] free = new int[n], to = new int[n];
        java.util.Arrays.fill(free, 9);
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        for (int i = w; i < n - w; i++) {
            if (!quay(i)) continue;
            for (int d : by) if (l.kind[i + d] == Layout.PLOT || l.kind[i + d] == Layout.KERB) free[i] = 0;
            if (free[i] == 0) q.enqueue(i);
        }
        while (!q.isEmpty()) {
            int i = q.dequeueInt();
            for (int d : by) if (i + d >= 0 && i + d < n && quay(i + d) && free[i + d] > free[i] + 1) {
                free[i + d] = free[i] + 1;
                q.enqueue(i + d);
            }
        }
        // the level a column should have for a climb of half a block to each column
        short[] was = l.lv.clone();
        java.util.Arrays.fill(to, Integer.MIN_VALUE);
        for (int sign = 1; sign >= -1; sign -= 2) {
            java.util.Arrays.fill(to, Integer.MIN_VALUE);
            for (int[] m : meet) if (sign * (was[m[2]] - was[m[1]]) > 1) {
                to[m[1]] = Math.max(to[m[1]], sign * was[m[2]] - 1);
                q.enqueue(m[1]);
            }
            while (!q.isEmpty()) {
                int i = q.dequeueInt();
                for (int d : by) {
                    int j = i + d;
                    if (j < 0 || j >= n || !quay(j) || to[j] >= to[i] - 1 || to[i] - 1 <= sign * was[j]) continue;
                    to[j] = to[i] - 1;
                    q.enqueue(j);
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
        for (PlazaLook k : looks) k.lay();
        joints();
    }

    /** Fronts laid with flags. */
    private boolean[] front;

    /** Where flags and setts meet over some breadth a gutter runs between them, one course of its own stone. */
    private void joints() {
        if (!paved) return;
        int w = t.w;
        List<Integer> add = new ArrayList<>();
        for (int i = 2 * w; i < l.kind.length - 2 * w; i++) {
            if (!Layout.walk(l.kind[i]) || l.kind[i] == Layout.BRIDGE || l.kind[i] == Layout.JETTY || l.stair[i] != 0) continue;
            int c = Paving.cover(l.top[i], stones), x = i % w;
            if (c < 3 || x < 2 || x > w - 3) continue;
            for (int s : new int[]{1, -1, w, -w}) {
                int o = i + s, b = i - s;
                boolean wall = c == 3 && front != null && front[o];   // along a front of flags the gutter lies in the street
                if (!wall && (c != 4 || !setts(o) || !setts(o + s) || l.kind[i] == Layout.SQUARE && l.kind[o] == Layout.SQUARE)) continue;
                if (wall ? !setts(b) || !setts(b - s) || l.lv[i] != l.lv[b] : Math.abs(l.lv[o] - l.lv[i]) > 1 || !Layout.walk(l.kind[b]) || Paving.cover(l.top[b], stones) != 4) continue;
                add.add(i);
                break;
            }
        }
        for (int i : add) l.surface(t.x0 + i % w, t.z0 + i / w, stones.drain(), stones.drainSlab(), Things.s(Blocks.DIRT));
    }

    private boolean setts(int i) {
        return Layout.walk(l.kind[i]) && Paving.cover(l.top[i], stones) == 3;
    }

    /**
     * The strip under a house's eaves goes with the street: in a paved place flagstones or setts, as the house has it, else
     * trodden earth before the door and grass beside it. Where the street falls away below it, it ends in a stone edge.
     */
    private void aprons() {
        front = new boolean[l.kind.length];
        for (Plot q : plots) {
            if (q.type.frontWall <= 0 || q.type.ownGround()) continue;
            double u = SettlementIndex.unit(SettlementIndex.mix(q.seed, 31, 7));
            BlockState stone = u < 0.5 ? stones.flag() : stones.sett();
            for (int lz = 0; lz < Math.min(q.d, q.type.frontWall); lz++)
                for (int lx = 0; lx < q.w; lx++) {
                    int x = q.wx(lx, lz), z = q.wz(lx, lz);
                    if (!t.in(x, z) || l.at(x, z) != Layout.PLOT) continue;
                    front[t.i(x, z)] = paved && stone == stones.flag();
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
        for (Plaza q : plazas) {
            even(q);
            PlazaLook.develop(this, q, count(), q == plazas.get(0));
            PlazaLook.arcades(this, q);
        }
        StreetLife.develop(this, count());
        doors();
        ends(n);
        for (Way w : ways) if (w.link != null && w.link.cls <= RoadNetwork.TRUNK && w.begins > 0 && stand(w)) break;
        Boundaries b = new Boundaries(this);
        b.run();
        if (b.shut > 0) p.notes.add(b.shut + " of " + b.walled + " parcels open only through the house");
        draw(1, 0);
        squareThings(count());
        for (Quay q : quays) if (!q.land) wall(q);   // all of them first: where two meet, the wall of one clears the edge of the other
        for (int k = 0; k < quays.size(); k++) {
            // nothing is stacked up where a street comes out on the quay
            for (Way w : ways) for (int e = 0; e < w.r.n; e += Math.max(1, w.r.n - 1)) {
                double h = w.r.heading(e) + (e == 0 ? Math.PI : 0);
                // its mouth and two steps on
                for (int d = 0; d < 3; d++) for (int c = 0; c < 9; c++) l.take((int) Math.floor(w.r.x[e] + d * Math.cos(h)) + c % 3 - 1, (int) Math.floor(w.r.z[e] + d * Math.sin(h)) + c / 3 - 1);
            }
            Quay q = quays.get(k);
            if (q.land) {
                if (q.length() > 0) terraces.wall(q);
                continue;
            }
            QuayLife.develop(this, q, count(), k);
            QuayLife life = new QuayLife(this, q, count(), k);
            life.run();
            p.waterfronts.add(new SettlementPlan.Waterfront(q.kind.name(), q.length(), q.stage, q.upkeep, life.reaches()));
        }
        ends();
        street = new StreetLife(this, n);
        street.probe();
        street.run();
        p.notes.add(street.drawn());
        yardThings();
        lamps();
        if (tr != Tradition.NORTH_COAST) {
            avenues(tr);
            street.roadside();
        }
        signpost();
        Apart.tree(this);
        if (KeptTree.living()) new PlanTrees(this).plant(n);
        street.last();
        StreetLight light = new StreetLight(this, street);
        int dark = light.run();
        if (dark > 0) p.notes.add(dark + " columns of streets stay dark:" + light.where);
    }

    /**
     * Where the middle of a street passes over the end of a parapet, or over the pier with the lantern at the head of a
     * bridge, that ends one column earlier, and the street goes on over its place.
     */
    private void ends() {
        List<int[]> heads = new ArrayList<>(), walls = new ArrayList<>();
        List<double[][]> lines = new ArrayList<>();
        for (Way w : ways) lines.add(new double[][]{java.util.Arrays.copyOf(w.r.x, w.r.n), java.util.Arrays.copyOf(w.r.z, w.r.n)});
        for (Crossings.Path c : crossings.paths) lines.add(new double[][]{c.x(), c.z()});
        for (double[][] w : lines)
            for (int e = 0; w[0].length > 1 && e <= 40 * (w[0].length - 1); e++) {   // (from one point of the line to the next it may cut a corner)
                int i = Math.min(e / 40, w[0].length - 2);
                double f = e / 40.0 - i;
                int x = (int) Math.floor(w[0][i] + f * (w[0][i + 1] - w[0][i])), z = (int) Math.floor(w[1][i] + f * (w[1][i + 1] - w[1][i]));
                if (!t.in(x, z)) continue;
                byte k = l.at(x, z);
                if (k != Layout.BRIDGE && k != Layout.QUAY && k != Layout.QUAY_EDGE) continue;
                int c = t.i(x, z), lv = l.lv[c], in = -1;
                // the face of a stone bridge is a course higher than the carriageway: what is laid beside it is laid here
                // (a face has the open on its other side; where the deck goes on there, it is a step of the deck itself)
                if (k == Layout.BRIDGE) for (int d : new int[]{1, -1, t.w, -t.w}) if (Math.min(c + d, c - d) >= 0 && Math.max(c + d, c - d) < t.w * t.h && l.kind[c + d] == Layout.BRIDGE && l.lv[c + d] == lv - 2 && l.kind[c - d] != Layout.BRIDGE) in = c + d;
                boolean stands = in >= 0;
                for (int y = lv + 1 >> 1; y <= (lv + 1 >> 1) + 2; y++) {
                    BlockState b = l.o.get(x, y, z);
                    if (b == null || b.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).isEmpty()) continue;
                    l.o.set(x, y, z, Overlay.AIR);
                    stands = true;
                }
                // under the parapet of a small bridge the stones stand half a block higher than the boards
                if (in < 0 && stands && k == Layout.BRIDGE) for (int d : new int[]{1, -1, t.w, -t.w}) if (Math.min(c + d, c - d) >= 0 && Math.max(c + d, c - d) < t.w * t.h && l.kind[c + d] == Layout.BRIDGE && Math.abs(l.lv[c + d] - lv) < 2 && l.kind[c - d] != Layout.BRIDGE && bare(c + d)) in = c + d;
                if (in >= 0) {
                    int deck = l.lv[in] >> 1, nx = t.x0 + in % t.w, nz = t.z0 + in / t.w;
                    for (int y = deck - 1; y < deck + 4; y++) {
                        BlockState b = l.o.get(nx, y, nz);
                        l.o.set(x, y, z, b != null ? b : Overlay.AIR);
                    }
                    l.lv[c] = l.lv[in];
                }
                List<int[]> of = k == Layout.BRIDGE ? heads : walls;
                if (stands && of.stream().noneMatch(q -> Math.hypot(q[0] - x, q[1] - z) < 7)) of.add(new int[]{x, z});
            }
        if (!heads.isEmpty() || !walls.isEmpty()) p.notes.add("a street passes over the parapets of " + heads.size() + " bridge heads and of " + walls.size() + " quays and terraces");
    }

    /** Whether nothing stands on the paving or the boards of a column. */
    private boolean bare(int c) {
        BlockState b = l.o.get(t.x0 + c % t.w, l.lv[c] + 1 >> 1, t.z0 + c / t.w);
        return b == null || b.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).isEmpty();
    }

    /** Takes out the humps and pits of half a block that are only a few stones wide where the levels of a square and its streets meet. */
    private void even(Plaza q) {
        int w = t.w;
        int[] by = {1, -1, w, -w};
        // tongues and bays one stone wide first
        for (int round = 0; round < 4; round++)
            for (int z = q.z0 - 3; z < q.z0 + q.h + 3; z++)
                for (int x = q.x0 - 3; x < q.x0 + q.w + 3; x++) {
                    if (!t.in(x, z) || !level(t.i(x, z))) continue;
                    int i = t.i(x, z), v = l.lv[i], up = 0, down = 0, far = 0;
                    for (int s : by) {
                        int j = i + s;
                        if (j < 0 || j >= l.kind.length || !Layout.walk(l.kind[j])) continue;
                        if (Math.abs(l.lv[j] - v) > 1) far++;
                        else if (l.lv[j] > v) up++;
                        else if (l.lv[j] < v) down++;
                    }
                    if (far == 0 && (up >= 3 && down == 0 || down >= 3 && up == 0)) l.lv[i] += up > 0 ? 1 : -1;
                }
        boolean[] seen = new boolean[l.kind.length];
        for (int z = q.z0 - 3; z < q.z0 + q.h + 3; z++)
            for (int x = q.x0 - 3; x < q.x0 + q.w + 3; x++) {
                if (!t.in(x, z) || seen[t.i(x, z)] || !level(t.i(x, z))) continue;
                int v = l.lv[t.i(x, z)], up = 0, down = 0;
                boolean fast = false;
                List<Integer> part = new ArrayList<>(List.of(t.i(x, z)));
                seen[t.i(x, z)] = true;
                for (int e = 0; e < part.size(); e++)
                    for (int s : by) {
                        int j = part.get(e) + s;
                        if (j < 0 || j >= l.kind.length || !Layout.walk(l.kind[j])) continue;
                        if (l.lv[j] != v) {
                            if (l.stair[j] != 0 || Math.abs(l.lv[j] - v) > 1) fast = true;
                            if (l.lv[j] > v) up++;
                            else down++;
                        } else if (!level(j)) fast = true;   // it goes on into a stair or a street
                        else if (!seen[j]) {
                            seen[j] = true;
                            part.add(j);
                        }
                    }
                if (fast || part.size() > 9 || up > 0 == down > 0) continue;
                for (int i : part) l.lv[i] += up > 0 ? 1 : -1;
            }
    }

    private boolean level(int i) {
        return l.kind[i] == Layout.SQUARE && l.stair[i] == 0;
    }

    private final java.util.Map<Plot, int[][]> doorways = new java.util.IdentityHashMap<>();
    /** Wells and fountains: x, z. */
    final List<int[]> waters = new ArrayList<>();
    StreetLife street;
    /** Customs booths so far. */
    int booths;

    /** The doors of a building in its own frame. */
    int[][] doorsOf(Plot q) {
        return doorways.getOrDefault(q, new int[0][]);
    }

    /** How well off a house is and how well kept. */
    abstract void standing(Plot q);

    /** Whether a column lies straight before a front door, within six blocks of it: no tree stands there. */
    boolean faces(int x, int z) {
        for (Plot q : plots) if (!q.gone) for (int[] d : doorsOf(q)) {
            if (d[2] != BuildingCatalogue.DOOR_FRONT) continue;
            int dx = x - q.wx(d[0], d[1]), dz = z - q.wz(d[0], d[1]), ahead = dx * q.facing.getStepX() + dz * q.facing.getStepZ();
            if (ahead > -2 && ahead < 7 && Math.abs(dx * q.facing.getStepZ() - dz * q.facing.getStepX()) < 2) return true;
        }
        return false;
    }

    /** Keeps the ways to doors free, those of houses still to come as well. */
    void doors() {
        for (List<Plot> ps : List.of(plots, later))
            for (Plot q : ps) {
                if (q.type == BuildingType.MARKET_HALL) continue;
                BuildingSite b = q.site(t, p.palette, p.targetBuildings);
                int[][] all = BuildingCatalogue.doors(b);
                doorways.put(q, all);
                for (int[] d : all)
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
                if (!l.free(a, b) || l.walkable(a, b) || Math.abs(t.ground(a, b) - gy) > 1 || l.trunk(a, b)) continue;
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
            // no pillar of it in a stream beside the road
            boolean dry = true;
            for (int k = -half - 3; k <= half + 3 && dry; k++)
                for (int d = -1; d <= 1; d++) dry &= Math.abs(k) < half || !t.wet(x + in.getStepX() * d + in.getClockWise().getStepX() * k, z + in.getStepZ() * d + in.getClockWise().getStepZ() * k);
            if (dry && n >= 13 && w.link.cls != RoadNetwork.PATH && w.level) Things.gate(l, x, z, y, in, half, p.name, pal, paved || pal.tradition() == Tradition.HIGHLAND, n >= 30, s.seed() + i);
            else if (dry && n >= 7 && w.level) Things.gateposts(l, x, z, y, in, half, p.name, pal);
            else for (int k = half + 1; k < half + 4; k++) {
                int bx = x + in.getClockWise().getStepX() * k, bz = z + in.getClockWise().getStepZ() * k;
                if (!l.free(bx, bz) || Math.abs(t.ground(bx, bz) - y) > 1 || l.trunk(bx, bz)) continue;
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

    /** How many blocks between a trunk and a market stall stay free. */
    static final int STALL = 3;

    /** Whether a market stall stands too near for a tree in a column. */
    boolean stall(int x, int z) {
        for (Plot b : plots) if (b.type == BuildingType.MARKET_STALL && !b.gone && x >= b.minX - STALL && x < b.minX + b.sizeX() + STALL && z >= b.minZ - STALL && z < b.minZ + b.sizeZ() + STALL) return true;
        return false;
    }

    /** Whether a street column can carry something and still leave {@code clear} columns to pass. */
    boolean room(int x, int z, int clear) {
        if (!l.walkable(x, z) || l.taken(x, z) || over != null && over[t.i(x, z)] || (l.lv[t.i(x, z)] & 1) != 0 || l.stair[t.i(x, z)] != 0) return false;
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

    /** What the squares look like; they are paved last. */
    private final List<PlazaLook> looks = new ArrayList<>();

    /** Columns of the ways over squares and quays, kept free by all that comes after. */
    private boolean[] over;

    boolean over(int x, int z) {
        return over != null && t.in(x, z) && over[t.i(x, z)];
    }

    void squareThings(int n) {
        over = new boolean[l.kind.length];
        // the three blocks in the middle of a street that loaded wagons pass
        for (Way w : ways) if (w.carts()) for (int i = 0; i < w.r.n; i++)
            for (int z = (int) Math.floor(w.r.z[i]) - 2; z <= w.r.z[i] + 2; z++)
                for (int x = (int) Math.floor(w.r.x[i]) - 2; x <= w.r.x[i] + 2; x++) if (t.in(x, z) && Math.hypot(x + 0.5 - w.r.x[i], z + 0.5 - w.r.z[i]) < 1.9) over[t.i(x, z)] = true;
        // where a street comes out on a quay, its last blocks
        for (Way w : ways) for (int i = 0; i < w.r.n; i++) if (l.at((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i])) == Layout.QUAY)
            for (int z = (int) Math.floor(w.r.z[i] - 1.5); z <= w.r.z[i] + 1.5; z++)
                for (int x = (int) Math.floor(w.r.x[i] - 1.5); x <= w.r.x[i] + 1.5; x++) if (l.at(x, z) == Layout.QUAY && Math.hypot(x + 0.5 - w.r.x[i], z + 0.5 - w.r.z[i]) < 1.5) over[t.i(x, z)] = true;
        for (Plaza q : plazas) {
            PlazaLook k = new PlazaLook(this, q, n);
            looks.add(k);
            k.furnish(q == plazas.get(0));
            for (int z = q.z0; z < q.z0 + q.h; z++) for (int x = q.x0; x < q.x0 + q.w; x++) if (t.in(x, z) && k.g.way[k.g.i(x, z)]) over[t.i(x, z)] = true;
        }
    }

    // ---- the quay ------------------------------------------------------------------------------------------------

    /** Steps along the wall down to the water, one column wide, with a landing at the bottom. */
    boolean steps(Quay q, int a) {
        int y = q.yAt(a), f = q.frontAt(a), drop = y - waterAt(q, a);
        if (drop < 1 || drop > 3) return false;
        for (int e = -1; e <= drop + 1; e++) {
            int x = q.px(a + e, f), z = q.pz(a + e, f), ox = q.px(a + e, f + 1), oz = q.pz(a + e, f + 1);
            if (!q.at(a + e) || q.frontAt(a + e) != f || q.lvAt(a + e) != 2 * y || l.at(x, z) != Layout.QUAY_EDGE || l.taken(x, z)) return false;
            if (e >= 0 && (l.at(ox, oz) != Layout.NONE || !t.wet(ox, oz) && t.ground(ox, oz) >= y - 1)) return false;
            if (e >= 0 && waterAt(q, a + e) != waterAt(q, a)) return false;   // where the river falls a block it would run over the foot of the steps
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

    int waterAt(Quay q, int a) {
        for (int k = 1; k < 5; k++) if (t.wet(q.px(a, q.frontAt(a) + k), q.pz(a, q.frontAt(a) + k))) return t.wy[t.i(q.px(a, q.frontAt(a) + k), q.pz(a, q.frontAt(a) + k))];
        return q.waterY;
    }

    /** Moors a boat; false where there is no room for one. */
    boolean boat(Quay q, int a, int f, Direction along, int k) {
        int x = q.px(a, f), z = q.pz(a, f);
        Direction r = along.getClockWise();
        for (int u = -3; u <= 3; u++)
            for (int v = -1; v <= 1; v++) {
                int cx = x + along.getStepX() * u + r.getStepX() * v, cz = z + along.getStepZ() * u + r.getStepZ() * v;
                if (!t.in(cx, cz) || !t.wet(cx, cz) || l.at(cx, cz) != Layout.NONE || l.taken(cx, cz)) return false;
            }
        Things.boat(l, x, z, q.waterY - 1, (k & 1) == 0 ? along : along.getOpposite(), pal, SettlementIndex.mix(s.seed(), a, k));
        return true;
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

    /**
     * Lamps along the streets, now on one side and now on the other: one where a street leaves another, then so many that a
     * street that is kept up has none of its length farther than half a dozen blocks from the next. A lane nobody looks after
     * makes do with fewer.
     */
    void lamps() {
        street.lights();
        for (Way w : ways) {
            if (w.rank > 1 && w.fronts.isEmpty()) continue;
            draw(4, w.owner);
            double reach = w.stage >= 2 ? 6.3 : w.stage == 1 ? 8 : 11, end = track(w) || w.rank > 1 ? last(w) + 3 : 1e9;
            int side = rand() < 0.5 ? 1 : -1;
            if (w.rank > 0) for (int i = 1; i < w.r.n - 1 && w.r.s[i] < w.begins + 5; i++) {
                if (w.r.s[i] < w.begins + 0.5) continue;
                if (street.light(w.r.x[i], w.r.z[i], 5) || w.r.spanAt(i) == null && (lamp(w, i, side) || lamp(w, i, -side))) break;
            }
            for (int i = 2; i < w.r.n - 2 && w.r.s[i] <= end; i++) {
                if (w.r.s[i] < w.begins || w.r.spanAt(i) != null || street.light(w.r.x[i], w.r.z[i], reach)) continue;
                // as far on as its light still reaches back to here
                int far = i;
                while (far < w.r.n - 3 && w.r.s[far + 1] < Math.min(end, w.r.s[i] + reach - 1)) far++;
                boolean done = false;
                for (int k = far; k >= Math.max(2, i - 2) && !done; k--) done = w.r.spanAt(k) == null && (lamp(w, k, side) || lamp(w, k, -side));
                side = -side;
            }
        }
    }

    /** In a narrow lane a lamp hangs on a wall or stands beyond the edge; only a street of five blocks and more has posts on it, and where loaded wagons pass they stand beside the paving as long as the ground there is free. */
    boolean lamp(Way w, int i, int side) {
        double h = w.r.heading(i), nx = -Math.sin(h) * side, nz = Math.cos(h) * side;
        Direction to = Things.dir(Math.atan2(-nz, -nx));
        int mid = l.y((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]));
        boolean narrow = w.r.halfAt(i) < 2.4;
        if (street.onWall(w.r.x[i] + nx * w.r.halfAt(i), w.r.z[i] + nz * w.r.halfAt(i), narrow ? 5 : 3.5, w.r.x[i], w.r.z[i])) return true;
        if (narrow) for (double q = w.r.halfAt(i); q < w.r.halfAt(i) + 2; q += 0.5)
            if (onFence((int) Math.floor(w.r.x[i] + nx * q), (int) Math.floor(w.r.z[i] + nz * q))) return true;
        if (w.carts()) for (double q = w.r.halfAt(i); q < w.r.halfAt(i) + 2; q += 0.5) {
            int x = (int) Math.floor(w.r.x[i] + nx * q), z = (int) Math.floor(w.r.z[i] + nz * q);
            if (l.trunk(x, z) || !l.free(x, z) || l.taken(x, z) || Math.abs(t.ground(x, z) - mid) > 1) continue;
            beside(x, z, to, true);
            return true;
        }
        for (double q = w.r.halfAt(i) - 0.5; q < w.r.halfAt(i) + 5; q += 0.5) {
            int x = (int) Math.floor(w.r.x[i] + nx * q), z = (int) Math.floor(w.r.z[i] + nz * q);
            if (l.trunk(x, z)) continue;
            if (l.free(x, z) && !l.taken(x, z)) {
                if (Math.abs(t.ground(x, z) - mid) > 1) return false;
                beside(x, z, to, w.carts());
                return true;
            }
            if (narrow) continue;
            // on the way only at its very edge, whichever way it is
            if (l.at(x, z) == Layout.STREET && Math.abs(l.off[t.i(x, z)]) < (w.r.halfAt(i) < 2 ? w.r.halfAt(i) - 0.55 : Math.min(w.r.halfAt(i), 2.4) - 0.9)) continue;
            boolean amid = false;
            for (Way o : ways) if (o != w) {
                int j = o.r.nearest(x + 0.5, z + 0.5);
                if (Math.hypot(o.r.x[j] - x - 0.5, o.r.z[j] - z - 0.5) < Math.min(o.r.halfAt(j), 2) + 0.3) amid = true;
            }
            if (amid) continue;
            if (!l.walkable(x + to.getOpposite().getStepX(), z + to.getOpposite().getStepZ()) && room(x, z, 3) && !lane(x, z)) {
                Things.lamp(l, x, z, l.y(x, z), to, pal, 1);
                street.lit(x, l.y(x, z) + 3, z);
                return true;
            }
        }
        return false;
    }

    /** Whether a column is the paving of a way too narrow for a post. */
    boolean lane(int x, int z) {
        if (l.at(x, z) != Layout.STREET) return false;
        for (Way w : ways) if (w.owner == l.owner[t.i(x, z)] && w.r.halfAt(w.r.nearest(x + 0.5, z + 0.5)) < 2.4) return true;
        return false;
    }

    /** A lamp post on the ground beside a way, with an arm where that hangs over no door and not over the paving of a way for wagons. */
    private void beside(int x, int z, Direction to, boolean carts) {
        int y = t.ground(x, z), ax = x + to.getStepX(), az = z + to.getStepZ();
        Things.lamp(l, x, z, y, to, pal, l.clears(ax, az, y + 3) && !(carts && l.walkable(ax, az)) ? 0 : 1);
        street.lit(x, y + 3, z);
    }

    /**
     * How high a lantern would hang on the fence or the low wall in a column, or {@link Integer#MIN_VALUE} where it cannot:
     * no fence there, a gate, or a wall too high. What merely stands about in a yard, a barrel or a stack of hay, carries none.
     */
    int fenceTop(int x, int z) {
        if (l.at(x, z) != Layout.WALL || !l.taken(x, z)) return Integer.MIN_VALUE;
        // as seen from the way beside it, where there is one
        int y = Integer.MIN_VALUE;
        for (Direction d : Direction.Plane.HORIZONTAL) if (l.walkable(x + d.getStepX(), z + d.getStepZ())) y = Math.max(y, l.y(x + d.getStepX(), z + d.getStepZ()));
        if (y == Integer.MIN_VALUE) y = t.ground(x, z);
        int top = y;
        while (top < y + 4 && l.o.get(x, top, z) != null && !l.o.get(x, top, z).isAir()) top++;
        if (top == y || top > y + 2) return Integer.MIN_VALUE;
        Block of = l.o.get(x, top - 1, z).getBlock();
        return of instanceof FenceGateBlock || of instanceof DoorBlock || of instanceof StairBlock ? Integer.MIN_VALUE : y + 2;
    }

    /** Where the yards come up to a narrow lane: a lantern on a post of the fence, or on the wall. */
    boolean onFence(int x, int z) {
        int at = fenceTop(x, z);
        if (at == Integer.MIN_VALUE) return false;
        int top = at;
        while (l.o.get(x, top - 1, z) == null || l.o.get(x, top - 1, z).isAir()) top--;
        // by class, not by tag: the tags are there only once a world is loaded
        BlockState s = l.o.get(x, top - 1, z);
        Block of = s.getBlock();
        boolean wood = of instanceof FenceBlock || of instanceof RotatedPillarBlock || !(of instanceof SlabBlock || of instanceof WallBlock || s.isSolidRender());
        if (of instanceof SlabBlock) top--;
        if (wood && !(of instanceof RotatedPillarBlock)) for (int q = top - 1; q >= at - 2 && !l.o.get(x, q, z).isSolidRender(); q--) l.o.set(x, q, z, pal.fence());
        for (; top < at; top++) l.o.set(x, top, z, wood ? pal.fence() : pal.dressedWall());
        l.o.set(x, at, z, Things.s(Blocks.LANTERN));
        street.lit(x, at, z);
        return true;
    }

    /** Trees on the grass beside the main streets: in rows on the plains, elsewhere now and then where the houses leave room. */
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
                    if (l.free(x, z) && !l.taken(x, z) && l.alone(x, z) && street.alone(x, z, k)) Things.tree(l, x, z, t.ground(x, z), k, Things.ageOf(0, SettlementIndex.mix(s.seed(), x, z)), Things.Use.STREET, SettlementIndex.mix(s.seed(), x, z));
                }
            }
        }
    }

    /** Whether a thing in this column would stand in the way of a wagon that drives through on one of the main streets. */
    private boolean inTheWay(int x, int z) {
        for (Way w : ways) {
            if (w.rank != 0) continue;
            int j = w.r.nearest(x + 0.5, z + 0.5);
            if (Math.hypot(w.r.x[j] - x - 0.5, w.r.z[j] - z - 0.5) < 3.5) return true;
        }
        return false;
    }

    /** Where the roads part: names, distances and arrows. */
    void signpost() {
        if (entries.isEmpty()) return;
        double cx = midX(), cz = midZ();
        List<Things.Way> all = new ArrayList<>();
        for (Entry e : entries) {
            boolean toA = s.id() != e.link().a.id();
            Things.Way w = RoadWorks.to(e.link(), toA, toA ? e.link().length() : 0, Math.atan2(e.z() - cz, e.x() - cx));
            all.add(new Things.Way(w.name(), w.blocks() + Math.hypot(e.x() - cx, e.z() - cz), w.about(), w.angle()));
        }
        int mid = l.y((int) Math.floor(cx), (int) Math.floor(cz));
        for (int r = 2; r < 32; r++)
            for (int a = 0; a < 16; a++) {
                double g = a * Math.PI / 8 + 0.2;
                int x = (int) Math.floor(cx + Math.cos(g) * r), z = (int) Math.floor(cz + Math.sin(g) * r), y = l.y(x, z);
                Direction f = null;   // the boards face the way
                for (Direction d : Direction.Plane.HORIZONTAL) if (l.walkable(x + d.getStepX(), z + d.getStepZ())) f = d;
                if (f == null || Math.abs(y - mid) > 3 || !(l.free(x, z) && !l.taken(x, z) || room(x, z, 4)) || l.trunk(x, z) || inTheWay(x, z)) continue;
                Things.signpost(l, x, z, y, f, all, pal);
                return;
            }
    }
}
