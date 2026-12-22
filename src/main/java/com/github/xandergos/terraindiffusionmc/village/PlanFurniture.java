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

    /** Roads keep their country surface up to the first houses; the square gets its paving. */
    void relay() {
        for (Way w : ways) {
            if (w.link == null || w.begins <= 0) continue;
            Paving.Style st = roadStyle(w.link, w.r.p.half);
            for (int i = 0; i < l.kind.length; i++)
                if (l.owner[i] == w.owner && l.kind[i] == Layout.STREET && l.stair[i] == 0 && l.along[i] < w.begins && !t.marsh[i])
                    Paving.lay(l, t.x0 + i % t.w, t.z0 + i / t.w, st, l.along[i], l.off[i], 0.2);
        }
        // a street that ends in the fields is a cart track from the last door on
        Paving.Style track = new Paving.Style(Paving.Kind.TRAIL, 1.4, false, false, 0.6, damp, stones, pal, s.seed());
        for (Way w : ways) {
            if (w.link != null || w.joined || w.rank != 0) continue;
            double last = 14;
            for (Way.Front g : w.fronts) last = Math.max(last, g.a1 + 5);
            for (double[] m : w.mouths) last = Math.max(last, m[0] + 5);
            for (int i = 0; i < l.kind.length; i++)
                if (l.owner[i] == w.owner && l.kind[i] == Layout.STREET && l.stair[i] == 0 && l.along[i] > last && !t.marsh[i])
                    Paving.lay(l, t.x0 + i % t.w, t.z0 + i / t.w, track, l.along[i], l.off[i], 0.3);
        }
        // the footway is let down where a lane comes in, so that carts can turn
        for (Way w : ways) {
            Paving.Style st = streetStyle(w.rank, w.r.p.half);
            if (st.walk() <= 0 || w.mouths.isEmpty()) continue;
            for (int i = 0; i < l.kind.length; i++) {
                if (l.owner[i] != w.owner || l.kind[i] != Layout.STREET || l.stair[i] != 0) continue;
                Paving.Style at = st.wide(w.r.halfAt(w.r.nearestArc(l.along[i])));
                if (!at.footway(l.off[i])) continue;
                for (double[] m : w.mouths) if (Math.abs(m[0] - l.along[i]) < 2.1 && m[1] * l.off[i] > 0) {
                    l.lv[i]--;
                    l.surface(t.x0 + i % t.w, t.z0 + i / t.w, stones.drain(), stones.drainSlab(), Things.s(Blocks.DIRT));
                    break;
                }
            }
        }
        if (!hasSquare()) return;
        for (int z = qz0; z < qz0 + qh; z++)
            for (int x = qx0; x < qx0 + qw; x++) {
                if (l.at(x, z) != Layout.SQUARE) continue;
                int ex = Math.min(x - qx0, qx0 + qw - 1 - x), ez = Math.min(z - qz0, qz0 + qh - 1 - z), e = rim(x, z);
                if (p.form == Form.GREEN) {
                    if (e >= 3) l.surface(x, z, Things.s(Blocks.GRASS_BLOCK), null, Things.s(Blocks.DIRT));
                    else Paving.lay(l, x, z, streetStyle(0, 1.4), ex < ez ? z : x, e - 1, 0.1);
                    continue;
                }
                if (!paved) {
                    Paving.lay(l, x, z, new Paving.Style(Paving.Kind.GRAVEL, 40, false, false, 0.5, damp, stones, pal, s.seed()), x, 0, 0);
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
        for (Way w : ways) if (w.link != null && w.link.cls <= RoadNetwork.TRUNK && w.begins > 0 && stand(w)) break;
        Boundaries b = new Boundaries(this);
        b.run();
        if (b.shut > 0) p.notes.add(b.shut + " of " + b.walled + " parcels open only through the house");
        draw(1, 0);
        if (hasSquare()) squareThings(n);
        for (int k = 0; k < quays.size(); k++) {
            draw(2, k);
            wall(quays.get(k));
            quayThings(quays.get(k), n);
        }
        houseThings();
        yardThings();
        lamps();
        if (tr == Tradition.STEPPE || tr == Tradition.BOREAL || tr == Tradition.INLAND) avenues(tr);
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
            if (!roomRow(x, z, al, -1, 1, 3)) continue;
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
        // benches, lamps, tubs and barrels round the edge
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
                if (rich() && Decor.tubs(pal, p.tAnn) && u > 0.55) {
                    Decor.tub(l, x, z, qy, pal, p.tAnn, s.seed());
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
            int f = q.frontAt(a) - 1, x = q.px(a, f), z = q.pz(a, f), y = q.yAt(a);
            double u = rand();
            if (!room(x, z, q.deep >= 5 ? 3 : 2)) continue;
            if (!q.river && u < 0.4 && roomRow(x, z, along, 0, 1, 2)) Things.barrels(l, x, z, y, along, SettlementIndex.mix(s.seed(), x, z));
            else if (u < 0.65 || q.deep < 5) {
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

    /** What stands before the houses: benches, pots, barrels, hitching rails, troughs. */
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
                        else Things.pot(l, x, z, y, h);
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
                        else if (u < 0.65) Things.pot(l, x, z, y, h);
                    }
                }
            }
        }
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
            if (w.rank > 1) continue;
            draw(4, w.owner);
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
        for (double q = w.r.halfAt(i) - 0.5; q < w.r.halfAt(i) + 5; q += 0.5) {
            int x = (int) Math.floor(w.r.x[i] + nx * q), z = (int) Math.floor(w.r.z[i] + nz * q);
            if (l.free(x, z) && !l.taken(x, z)) {
                if (Math.abs(t.ground(x, z) - mid) > 1) return false;
                Things.lamp(l, x, z, t.ground(x, z), to, pal, 0);
                return true;
            }
            // on the way only at its very edge, whichever way it is
            if (l.at(x, z) == Layout.STREET && Math.abs(l.off[t.i(x, z)]) < Math.min(w.r.halfAt(i), 2.4) - 0.9) continue;
            boolean amid = false;
            for (Way o : ways) if (o != w) {
                int j = o.r.nearest(x + 0.5, z + 0.5);
                if (Math.hypot(o.r.x[j] - x - 0.5, o.r.z[j] - z - 0.5) < Math.min(o.r.halfAt(j), 2) + 0.3) amid = true;
            }
            if (amid) continue;
            if (!l.walkable(x + to.getOpposite().getStepX(), z + to.getOpposite().getStepZ()) && room(x, z, w.r.p.half >= 2 ? 3 : 2)) {
                Things.lamp(l, x, z, l.y(x, z), to, pal, 1);
                return true;
            }
        }
        return false;
    }

    /** Rows of trees along the wide streets of the plains. */
    void avenues(Tradition tr) {
        for (Way w : ways) {
            if (w.rank != 0) continue;
            Things.Tree k = Things.treeOf(pal, false, SettlementIndex.unit(SettlementIndex.mix(s.seed(), w.owner, 3)) * 0.5);
            for (int i = 6; i < w.r.n - 6; i += tr == Tradition.STEPPE ? 7 : 13) {
                if (w.r.spanAt(i) != null) continue;
                double h = w.r.heading(i);
                for (int sd = -1; sd <= 1; sd += 2) {
                    int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * sd * (w.r.p.half + 2)), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * sd * (w.r.p.half + 2));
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
