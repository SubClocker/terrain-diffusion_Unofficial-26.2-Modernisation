package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.FieldNet.Field;
import com.github.xandergos.terraindiffusionmc.village.Land.Grows;
import com.github.xandergos.terraindiffusionmc.village.Land.Use;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Form;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * The land round a village, worked out for one chunk at a time from the plan and the chunk's own ground.
 *
 * <p>How it is cut into fields and what grows there is in {@link FieldNet} and {@link Land}. Here each column finds its
 * field, or the lane or the boundary it belongs to. In mild and wet country hedges stand between the fields, with trees
 * left to grow in them; in the hills and by stony shores dry walls of what the plough turned up; old villages of the
 * lowland plough bundles of long strips; forest clearings have rail fences, dry country plots between ditches, and the
 * steppe nothing but a fold or two. Hillsides of the terraced traditions are stepped where they are ploughed.
 */
final class Fields {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private static final Field NONE = new Field(), LANE = new Field(), FARM = new Field();

    private final SettlementPlan p;
    private final BlockSink sink;
    private final int x0, z0;
    private final long seed;
    /**
     * For the chunk's columns and more rows all round: the field, and the place in the land's own net the column stands
     * for. The first {@code NEAR} rows are always known, the others only where a gate is near, for its place takes a wider look.
     */
    private static final int M = 8, NEAR = 3, N = 16 + 2 * M;
    private Field[] at;
    private double[] us, vs;

    /** What the columns of a chunk belong to, for whoever draws it next. */
    record Laid(Field[] at, double[] us, double[] vs) {
    }
    /** The chunk's columns over which a tree of the fields has leaves. */
    private final boolean[] crowns = new boolean[256];
    private final RoadTile roads;
    private final int shift;
    private final FieldNet net;
    private final List<Homestead> farms;
    private final LoneBridges lone;
    /** Pieces of the lanes near the chunk: ax, az, bx, bz, distance from the lane's far end at a, length of the lane, its number. */
    private final List<double[]> lanes = new ArrayList<>();
    private final List<FieldNet.Gate> gates = new ArrayList<>();

    private Fields(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        this.p = p;
        this.sink = sink;
        this.x0 = x0;
        this.z0 = z0;
        this.roads = roads;
        this.shift = shift;
        this.net = p.land.net;
        this.farms = p.land.steads(p, x0 + shift, z0, shift);
        this.lone = p.land.crossings(p, x0 + shift, z0, shift);
        this.seed = p.settlement.seed();
        for (int k = 0; k < net.lanes.size(); k++) {
            double[] l = net.lanes.get(k);
            double far = 0, all = 0;
            for (int i = 2; i < l.length; i += 2) all += Math.hypot(l[i] - l[i - 2], l[i + 1] - l[i - 1]);
            for (int i = 2; i < l.length; i += 2) {
                if (Math.max(l[i - 2], l[i]) > x0 - 16 && Math.min(l[i - 2], l[i]) < x0 + 32 && Math.max(l[i - 1], l[i + 1]) > z0 - 16 && Math.min(l[i - 1], l[i + 1]) < z0 + 32)
                    lanes.add(new double[]{l[i - 2], l[i - 1], l[i], l[i + 1], far, all, k});
                far += Math.hypot(l[i] - l[i - 2], l[i + 1] - l[i - 1]);
            }
        }
        for (FieldNet.Gate g : net.gates) if (g.x() > x0 - 60 && g.x() < x0 + 76 && g.z() > z0 - 60 && g.z() < z0 + 76) gates.add(g);
    }

    /** Draws the fields; what is to be done when everything else stands is left to {@link #graze}. Null where there are none. */
    static Fields draw(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        for (double[] s : p.land.stones) if (s[0] > x0 - 9 && s[0] < x0 + 25 && s[1] > z0 - 9 && s[1] < z0 + 25) stone(p, sink, s, roads, shift);
        Fields f = in(p, sink, x0, z0, roads, shift);
        if (f == null) return null;
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++) {
                int i = (z + M) * N + x + M;
                Field g = roads == null || x > 0 && z > 0 && x < 15 && z < 15 ? null : f.over(x0 + x, z0 + z, i);
                if (g != null) f.close(x0 + x, z0 + z, i, g);
                else if (f.at[i] == LANE) f.lane(x0 + x, z0 + z, i);
                else if (field(f.at[i]) && sink.writable(x0 + x, z0 + z)) f.column(x0 + x, z0 + z, i);
            }
        f.trees();
        return f;
    }

    /** The fields as they lie in a chunk of the plan's own frame, those too that a road has pushed there; null if there are none. */
    private static Fields in(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        if (!p.land.touches(x0, z0, PUSHED + FieldNet.S)) return null;
        boolean near = p.land.touches(x0, z0, FieldNet.S);
        if (!near && roads == null) return null;
        Fields f = new Fields(p, sink, x0, z0, roads, shift);
        Laid laid = p.land.pens.laid(x0 + shift, z0);
        if (laid != null) {
            f.at = laid.at;
            f.us = laid.us;
            f.vs = laid.vs;
            return f;
        }
        f.roads();
        if (!near) {
            double far = 0;
            for (double[] m : f.mid) far = Math.max(far, Math.hypot(m[2], m[3]));
            if (far < 1e-6 || !p.land.touches(x0, z0, (int) far + FieldNet.S + 1)) return null;
        }
        f.layOut();
        return f;
    }

    /** Whether fields may lie in a chunk of the plan's own frame. */
    static boolean near(SettlementPlan p, int x0, int z0, RoadTile roads, int shift) {
        return in(p, null, x0, z0, roads, shift) != null;
    }

    /** So far a road that runs otherwise than the land's own net has it may move what lies beside it. */
    private static final int PUSHED = 60;

    // ================================================================================================ herds

    /** Whether these are the fields of a plan that is seen {@code shift} from its own frame. */
    boolean of(SettlementPlan q, int shift) {
        return p.settlement.id() == q.settlement.id() && this.shift == shift;
    }

    int chunkX() {
        return x0 + shift >> 4;
    }

    int chunkZ() {
        return z0 >> 4;
    }

    Laid laid() {
        return new Laid(at, us, vs);
    }

    /** The number of the pasture with a herd that a column of the chunk belongs to, or -1. */
    int herded(int x, int z) {
        Field f = at[(z - z0 + M) * N + x - x0 + M];
        return p.land.herded(f) ? f.index : -1;
    }

    /** Whether the pasture of a column at the edge of its terrain tile ends there with nothing between it and what lies beyond. */
    boolean leaves(int x, int z, Direction d) {
        int i = (z - z0 + M) * N + x - x0 + M;
        Field to = at[i + d.getStepX() + N * d.getStepZ()];
        // the field to the east or south has the boundary on its side
        return to != at[i] && !((d == Direction.EAST || d == Direction.SOUTH) && field(to));
    }

    /**
     * Lets the herds come, now that all else in the chunk stands; before that every way out of the pastures is closed, but
     * on the paper ({@code real} false) on which those are looked for ({@link Pens}).
     */
    void graze(boolean real) {
        Pens.Pen pen = null;
        if (real) {
            boolean any = false;
            for (int k = 0; k < 256 && !any; k++) any = p.land.herded(at[(k / 16 + M) * N + k % 16 + M]);
            if (any) pen = p.land.pens.of(p, x0 + shift, z0, shift);
        }
        if (pen != null) for (Pens.Mend m : pen.mends)
            if (m.x() - shift >> 4 == x0 >> 4 && m.z() >> 4 == z0 >> 4) for (int k = 0, y = sink.surface(m.x() - shift, m.z()); k < m.of().length; k++) sink.set(m.x() - shift, y + k, m.z(), m.of()[k]);
        for (Land.Beast b : p.land.beasts) if (b.x() >> 4 == x0 >> 4 && b.z() >> 4 == z0 >> 4) {
            Field f = net.at(b.x() + 0.5, b.z() + 0.5);
            if (pen == null || !pen.open.contains(f.index)) beast(b, f);
        }
        if (pen != null) for (Land.Beast b : pen.moved) {
            int x = b.x() - shift;
            if (x >> 4 != x0 >> 4 || b.z() >> 4 != z0 >> 4) continue;
            Field f = at[(b.z() - z0 + M) * N + x - x0 + M];
            if (f != null && !pen.open.contains(f.index)) beast(new Land.Beast(x, b.z(), b.type()), f);
        }
    }

    /** A new piece of what stands round the pastures of a place. */
    static BlockState boundary(SettlementPlan p, int x, int y, int z) {
        return switch (p.boundaryStyle) {
            case 0 -> p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true);
            case 2 -> Stonework.block(p.palette, p.palette.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Form.WALL, x, y, z, 1, Stonework.damp(p.palette, 0, null, false, 99), 0.6);
            default -> p.palette.fence();
        };
    }

    /** The field that each column of a chunk (of the plan's own frame) belongs to as it is drawn, by rows, with what is no field by {@link #kind}; near roads they lie a little beside the land's own net. */
    static Field[] shown(SettlementPlan p, int x0, int z0, RoadTile roads, int shift) {
        Field[] out = new Field[256];
        Fields f = in(p, null, x0, z0, roads, shift);
        if (f == null) return out;
        for (int i = 0; i < 256; i++) out[i] = f.at[(i / 16 + M) * N + i % 16 + M];
        return out;
    }

    /** Lets an animal graze where it was meant to, or on the next grass of its field within a few steps in the same chunk. */
    private void beast(Land.Beast b, Field home) {
        boolean wide = b.type().equals("horse");
        for (int k = 0; k < 49; k++) {
            int d = k == 0 ? 0 : k < 9 ? 1 : k < 25 ? 2 : 3, side = 2 * d + 1, e = k == 0 ? 0 : k - (side - 2) * (side - 2), leg = Math.max(1, 2 * d), q = e / leg, o = e % leg - d;
            int x = b.x() + (q == 0 ? o : q == 1 ? d : q == 2 ? -o : -d), z = b.z() + (q == 0 ? -d : q == 1 ? o : q == 2 ? d : -o);
            if (x >> 4 != x0 >> 4 || z >> 4 != z0 >> 4 || !sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) continue;
            Field f = at[(z - z0 + M) * N + x - x0 + M];
            if (home != null && !home.open ? f != home : !field(f) || f.of != Use.PASTURE) continue;
            int s = sink.surface(x, z);
            if (!sink.get(x, s - 1, z).is(Blocks.GRASS_BLOCK) || sink.get(x, s, z).blocksMotion() || sink.get(x, s + 1, z).blocksMotion()) continue;
            if (wide && !room(x, z, s)) continue;
            sink.spawnAnimal(x + 0.5, s, z + 0.5, b.type());
            return;
        }
        if (wide) beast(new Land.Beast(b.x(), b.z(), "cow"), home);
    }

    /** Whether a horse has room in the middle of a column: it is wider than a block, so nothing may stand and no ground may rise beside it. */
    private boolean room(int x, int z, int y) {
        for (int i = 0; i < 9; i++) {
            int xx = x + i % 3 - 1, zz = z + i / 3 - 1;
            if (xx >> 4 != x0 >> 4 || zz >> 4 != z0 >> 4 || sink.surface(xx, zz) > y || sink.get(xx, y, zz).blocksMotion() || sink.get(xx, y + 1, zz).blocksMotion()) return false;
        }
        return true;
    }

    /** A boundary stone beside the road where the land of the next village begins. */
    private static void stone(SettlementPlan p, BlockSink sink, double[] s, RoadTile roads, int shift) {
        for (double off = 3; off < 8; off++) {
            int x = (int) Math.floor(s[0] - Math.sin(s[2]) * off), z = (int) Math.floor(s[1] + Math.cos(s[2]) * off);
            if (roads != null && roads.near(x + shift, z, 1)) continue;
            if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
            int y = sink.surface(x, z);
            double damp = Stonework.damp(p.palette, 0, null, false, 99);
            sink.set(x, y, z, Stonework.block(p.palette, Stonework.Use.DRESSED, Form.FULL, x, y, z, 0, damp, 0.5));
            sink.set(x, y + 1, z, Stonework.block(p.palette, Stonework.Use.DRESSED, Form.WALL, x, y + 1, z, 1, damp, 0.3));
            return;
        }
    }

    // ================================================================================================ layout

    private void roads() {
        if (roads == null) return;
        // where the land's own net has the road for each point of it: the same for all chunks of the tile
        int T = Terrain.size();
        double[][] all = p.land.pushed.computeIfAbsent(BlockPos.asLong(Math.floorDiv(x0 + shift, T), 0, Math.floorDiv(z0, T)), k -> {
            List<double[]> out = new ArrayList<>();
            for (double[] m : roads.middles(0, 0, Double.POSITIVE_INFINITY)) {
                double[] c = coarse(m[0] - shift, m[1]);
                double d = Math.hypot(c[0], c[1]);
                out.add(d > 1e-6 && d < PUSHED ? new double[]{m[0], m[1], c[0], c[1]} : new double[]{m[0], m[1], 0, 0});
            }
            return out.toArray(new double[0][]);
        });
        double reach = 40 + 2 * PUSHED + 12;
        for (double[] m : all) if (Math.abs(m[0] - (x0 + 8 + shift)) < reach && Math.abs(m[1] - (z0 + 8)) < reach) mid.add(m);
    }

    private void layOut() {
        at = new Field[N * N];
        us = new double[N * N];
        vs = new double[N * N];
        // the nearest point of a road to any column is one of those that lie at most a chunk's breadth farther from its middle than the nearest
        double least = 1e9;
        for (double[] m : mid) least = Math.min(least, Math.hypot(m[0] - shift - x0 - 8, m[1] - z0 - 8));
        double most = least + 2 * Math.hypot(N / 2.0, N / 2.0) + 1;
        mid.removeIf(m -> Math.hypot(m[0] - shift - x0 - 8, m[1] - z0 - 8) > most);
        boolean gate = false;
        for (int far = 0; far < (gate ? 2 : 1); far++)
            for (int z = 0; z < N; z++)
                for (int x = 0; x < N; x++) {
                    int i = z * N + x;
                    if (Math.min(Math.min(x, z), N - 1 - Math.max(x, z)) < M - NEAR != far > 0) continue;
                    at[i] = place(x0 + x - M, z0 + z - M, i, true);
                    for (int k = 0; k < gates.size() && !gate; k++) gate = field(at[i]) && close(gates.get(k), i);
                }
    }

    /** Points of the roads of this tile near the chunk, and how far from each the land's net has it. */
    private final List<double[]> mid = new ArrayList<>();

    /** What a column belongs to; {@code ways}: with this tile's roads, and where it lies in the net noted at {@code i}. */
    private Field place(int wx, int wz, int i, boolean ways) {
        boolean farm = false;
        for (Homestead f : farms) farm |= f.takes(wx + shift, wz);
        farm |= lone.takes(wx + shift, wz);
        farm |= LightStand.keepsOff(wx + shift, wz, false) || MonasteryStand.keepsOff(wx + shift, wz, false) || CastleStand.keepsOff(wx + shift, wz, false);
        if (farm) return FARM;
        boolean known = ways && roads != null;
        if (p.kindAt(wx, wz) != Layout.NONE || known && roads.near(wx + shift, wz, lanes.isEmpty() ? 2 : 0)) return NONE;
        double px = wx + 0.5, pz = wz + 0.5, qx = px, qz = pz;
        // fields end at the roads and lanes as these really run
        double best = 1e9, lx = 0, lz = 0, run = 0;
        double[] way = null;
        for (double[] l : lanes) {
            if (FieldNet.beyond(px, pz, l[0], l[1], l[2], l[3], best)) continue;
            double[] q = FieldNet.segment(px, pz, l[0], l[1], l[2], l[3]);
            if (q[0] >= best) continue;
            best = q[0];
            lx = l[0] + q[1] * (l[2] - l[0]);
            lz = l[1] + q[1] * (l[3] - l[1]);
            run = l[4] + q[1] * Math.hypot(l[2] - l[0], l[3] - l[1]);
            way = l;
        }
        if (best < 1.6) {
            // distance from the middle, right and left, and along the lane from its far end
            if (ways) {
                us[i] = (px - lx) * (way[3] - way[1]) - (pz - lz) * (way[2] - way[0]) > 0 ? best : -best;
                vs[i] = run + 1000 * way[6];
            }
            return LANE;
        }
        if (best < 2.7 || p.builtNear(wx, wz, SettlementPlan.VILLAGE_PAD) || known && roads.near(wx + shift, wz, 2)) return NONE;
        if (best < 8) {
            qx += (px - lx) / best * (8 - best);
            qz += (pz - lz) / best * (8 - best);
        }
        best = 1e9;
        int o = -1, T = Terrain.size();
        for (int k = 0; k < mid.size() && ways; k++) {
            double dx = mid.get(k)[0] - shift - px, dz = mid.get(k)[1] - pz;
            if (Math.abs(dx) >= best || Math.abs(dz) >= best) continue;   // so is the distance
            double d = Math.hypot(dx, dz);
            if (d < best) {
                best = d;
                o = k;
            }
        }
        if (o >= 0) {
            double[] m = mid.get(o), c = {m[2], m[3]};
            int ex = Math.floorMod(wx + shift, T), ez = Math.floorMod(wz, T);
            double edge = Math.min(Math.min(ex, T - 1 - ex), Math.min(ez, T - 1 - ez));
            double fade = (1 - SiteClimate.smooth((float) (best / (40 + 2 * Math.hypot(c[0], c[1]))), 0.1f, 1f)) * Math.min(1, edge / 16.0);
            qx += c[0] * fade;
            qz += c[1] * fade;
            if (best < 10 && best > 0.1) {
                qx += (px - m[0] + shift) / best * (10 - best);
                qz += (pz - m[1]) / best * (10 - best);
            }
        }
        Field q = net.at(qx, qz);
        if (ways) {
            us[i] = qx;
            vs[i] = qz;
        }
        if (q == null || q.of == null) return NONE;
        // the next tile knows its roads, this one only where they cross over: a pasture is closed there on both sides
        if (known && grazed(q)) {
            int tx = Math.floorDiv(x0 + shift, T) * T, tz = Math.floorDiv(z0, T) * T, ex = Math.max(tx, Math.min(tx + T - 1, wx + shift)), ez = Math.max(tz, Math.min(tz + T - 1, wz));
            if ((ex != wx + shift || ez != wz) && roads.near(ex, ez, 4)) return NONE;
        }
        return q;
    }

    /**
     * The pasture that goes on in the next tile up to this column, where a road of this tile has pushed it off here: the
     * other side cannot know of that road and leaves its edge open. Null everywhere else.
     */
    private Field over(int x, int z, int i) {
        if (at[i] == LANE || at[i] == FARM || p.kindAt(x, z) != Layout.NONE || roads.near(x + shift, z, 0)) return null;
        int T = Terrain.size(), a = Math.floorMod(x + shift, T), b = Math.floorMod(z, T);
        for (int k = 0; k < 4; k++) {
            if (k == 0 ? a != 0 : k == 1 ? a != T - 1 : k == 2 ? b != 0 : b != T - 1) continue;
            boolean ns = k < 2;
            Field g = place(x + (k == 0 ? -1 : k == 1 ? 1 : 0), z + (k == 2 ? -1 : k == 3 ? 1 : 0), 0, false);
            if (!grazed(g) || g == at[i] || place(x, z, 0, false) != g) continue;
            boolean crosses = false;   // there both sides close it themselves
            for (int e = -2; e <= 2 && !crosses; e++) crosses = roads.near(x + shift + (ns ? 0 : e), z + (ns ? e : 0), 0);
            // the other side knows nothing of a road that only runs along the edge
            if (!crosses || !roads.crosses(x + shift, z, k)) return g;
        }
        return null;
    }

    private void close(int x, int z, int i, Field g) {
        if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        int s = sink.surface(x, z);
        clearPlants(x, s, z);
        barrier(x, s, z, i, g, null, null, false, true, SettlementIndex.mix(seed, x, z));
    }

    /** From a point on a road as it was built to where the land's net takes it to be. */
    private double[] coarse(double x, double z) {
        double best = 1e9, dx = 0, dz = 0;
        for (FieldNet.Road r : p.land.roads)
            for (int i = 1; i < r.xs().length; i++) {
                if (FieldNet.beyond(x, z, r.xs()[i - 1], r.zs()[i - 1], r.xs()[i], r.zs()[i], best)) continue;
                double[] q = FieldNet.segment(x, z, r.xs()[i - 1], r.zs()[i - 1], r.xs()[i], r.zs()[i]);
                if (q[0] >= best) continue;
                best = q[0];
                dx = r.xs()[i - 1] + q[1] * (r.xs()[i] - r.xs()[i - 1]) - x;
                dz = r.zs()[i - 1] + q[1] * (r.zs()[i] - r.zs()[i - 1]) - z;
            }
        return new double[]{dx, dz};
    }

    /**
     * A cart lane: the tracks of two wheels and a strip of grass between them. The tracks change in runs of a few blocks
     * along the way: beaten hard, worn to bare earth where water stands, grown over here and there and more so towards
     * the lane's far end, broken stone only where it climbs.
     */
    private void lane(int x, int z, int i) {
        if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        if (!top.is(BlockTags.DIRT) && !top.is(Blocks.GRASS_BLOCK) && !top.is(BlockTags.SAND) && !top.is(Blocks.FARMLAND)) return;
        clearPlants(x, s, z);
        long h = SettlementIndex.mix(seed + 13, x, z), lane = (long) Math.floor(vs[i] / 1000);
        double far = vs[i] - 1000 * lane;
        int side = us[i] > 0 ? 1 : 0;
        // runs of 3 to 8 blocks, each track with its own
        double u = far / 5.5 + 0.35 * Math.sin(far / 3.7 + side * 2) + side * 0.5;
        double run = SettlementIndex.unit(SettlementIndex.mix(seed + 14 + lane, (long) Math.floor(u), side)), wet = Layout.noise(x, z, 26, seed + 15);
        boolean grown = Math.abs(us[i]) < 0.55 || run < 0.1 + 0.4 * Math.max(0, 1 - far / 40);
        if (grown) {
            sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            if ((h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            return;
        }
        boolean steep = slope(x, z) > 0.24;
        sink.set(x, s - 1, z, (steep && run > 0.45 ? Blocks.GRAVEL : wet > 0.62 && run > 0.5 ? Blocks.COARSE_DIRT : Blocks.DIRT_PATH).defaultBlockState());
    }

    // ================================================================================================ one column

    private void column(int x, int z, int i) {
        if (sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        Field f = at[i];
        Use k = f.of;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        // the boundary belongs to the field east or south of it, against open land to the field itself
        int j = -1, sides = 0;
        for (int e : new int[]{i - 1, i - N, i - N - 1}) if (at[e] != f) {
            if (j < 0 || grazed(at[e]) && !grazed(at[j])) j = e;
            sides++;
        }
        for (int e : new int[]{i + 1, i + N, i + N + 1, i + N - 1, i - N + 1}) if (j < 0 && !field(at[e])) j = e;
        boolean border = j >= 0, beside = false, beasts = border && (grazed(f) || grazed(at[j]));   // the last: there are beasts to keep in, whatever the ground is
        if (!beasts && !top.is(BlockTags.DIRT) && !top.is(Blocks.GRASS_BLOCK) && !top.is(Blocks.FARMLAND)) return;
        for (int e : new int[]{i + 1, i + N, i + N + 1, i + N - 1, i - N + 1}) if (at[e] != f) beside = true;
        double slope = slope(x, z);
        long h = SettlementIndex.mix(seed, x, z), id = f.id;
        if (!beasts && slope > 0.95) return;
        if (k == Use.WOOD && !border) {
            woodland(x, s, z, h);
            return;
        }
        if (!beasts && terraced() && (k == Use.ARABLE || k == Use.FALLOW || k == Use.ORCHARD) && p.inGrid(x - 9, z - 9) && p.inGrid(x + 9, z + 9) && terrace(x, z, id, h, border)) return;
        Grows g = f.grows;
        if (k == Use.ARABLE && slope > 0.45) {   // too steep to plough
            k = Use.PASTURE;
            g = Grows.ROUGH;
        }
        clearPlants(x, s, z);
        if (!gates.isEmpty() && (!border || gate(i) == null) && post(i)) {
            for (int e = 0, over = over(x, z); e <= over; e++) sink.set(x, s + e, z, p.palette.fence());
            return;
        }
        if (border || beside) {
            Field o = border ? at[j] : null;
            boolean shut = border && (p.land.shut(f) || p.land.shut(o));
            // here and there a hedge has grown out to both sides
            if (!shut && beside && p.boundaryStyle == 0 && Layout.noise(x, z, 11, seed + 22) > 0.6)
                for (int e : new int[]{i + 1, i + N}) if (at[e] != f && field(at[e]) && (p.land.shut(f) || p.land.shut(at[e]))) shut = true;
            boolean behind = border && !field(o) && p.builtNear(x, z, SettlementPlan.VILLAGE_PAD + 1);   // a green way runs round behind the houses
            if (beasts || shut && !(behind && f.common) && o != FARM) {
                barrier(x, s, z, i, f, o, gate(i), sides == 3 && at[i - 1] != at[i - N] && at[i - N - 1] != at[i - 1], enclosed(f) || border && enclosed(o), h);
                return;
            }
            // the plough turns before it: a strip of grass
            sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            if ((h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            return;
        }
        if ((k == Use.ARABLE || k == Use.PASTURE || k == Use.MEADOW) && worn(i, h)) {
            sink.set(x, s - 1, z, ((h & 12) == 0 ? Blocks.GRASS_BLOCK : (h & 12) == 4 ? Blocks.DIRT_PATH : Blocks.COARSE_DIRT).defaultBlockState());
            return;
        }
        if (k == Use.ARABLE && f.n >= 60 && headland(i, f)) {
            sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            if ((h & 7) < 3) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            else if ((h & 63) == 7) sink.set(x, s, z, Blocks.OXEYE_DAISY.defaultBlockState());
            return;
        }
        double c = Math.cos(f.dir), e = Math.sin(f.dir), dx = us[i] - f.x, dz = vs[i] - f.z;
        double along = dx * c + dz * e, across = dz * c - dx * e + 5 * (Layout.noise(us[i], vs[i], 64, seed + 95) - 0.5);
        int row = (int) Math.floor(across);
        if (k == Use.ARABLE || k == Use.FALLOW) {
            boolean beds = f.n < 100 && f.out < 0.3 && k == Use.ARABLE, strips = p.land.kind == Land.Kind.STRIPS || p.land.kind == Land.Kind.OPEN || p.land.kind == Land.Kind.WATERED;
            if (beds || strips) {
                double w = beds ? 5 : 6 + 3 * SettlementIndex.unit(SettlementIndex.mix(id, 29, 297));
                int strip = (int) Math.floor(across / w);
                long q = SettlementIndex.mix(id, strip, 9);
                if (across - strip * w < 1) {
                    boolean ditch = p.irrigate && slope < 0.12 && Math.floorMod(strip, 2) == 0;
                    sink.set(x, s - 1, z, (ditch ? Blocks.WATER : Blocks.GRASS_BLOCK).defaultBlockState());
                    return;
                }
                if (beds) g = Grows.ROOTS;
                else if (SettlementIndex.unit(q) < 0.3) g = f.other;
                if (beds) id = q;
            }
            crops(x, s, z, g, id, h, row, along, slope);
            return;
        }
        switch (k) {
            case PASTURE -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                double tuft = Layout.noise(x, z, 7, seed + 4);
                int r = (int) (h & 63);
                if (g == Grows.ROUGH) {
                    if (tuft > 0.55 && r < 26) sink.set(x, s, z, (r < 3 && p.hi > 0.7 ? Blocks.FERN : Blocks.SHORT_GRASS).defaultBlockState());
                    else if (tuft > 0.8 && r == 63 && !hem(i, f)) sink.set(x, s, z, p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true));   // a bush the sheep leave
                } else if (r < (tuft > 0.72 ? 12 : 2)) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            }
            case MEADOW -> {
                if (g == Grows.MOWN) {
                    sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                    if (Math.floorMod(row, 5) == 0 && (h & 7) < 3) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                    rick(x, s, z, f);
                } else meadow(x, s, z, h);
            }
            case ORCHARD -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h >>> 40 & 7) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                orchardTree(x, z, s);
            }
            default -> fallow(x, s, z, h);
        }
    }

    /** Beside the boundary: a beast on a bush there would be over it. */
    private boolean hem(int i, Field f) {
        for (int k = 0; k < 25; k++) if (at[i + k % 5 - 2 + (k / 5 - 2) * N] != f) return true;
        return false;
    }

    /** Within two or three columns of the field's edge, where the plough turns. */
    private boolean headland(int i, Field f) {
        int x = i % N, z = i / N, r = Layout.noise(us[i], vs[i], 19, seed + 17) > 0.5 ? 3 : 2;
        for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) if (a * a + b * b <= r * r + 1 && at[(z + b) * N + x + a] != f) return true;
        return false;
    }

    /** Bare ground where all that comes and goes passes the gate. */
    private boolean worn(int i, long h) {
        for (FieldNet.Gate g : gates) {
            double dx = us[i] - g.x(), dz = vs[i] - g.z(), a = dx * g.nx() + dz * g.nz(), b = dx * g.nz() - dz * g.nx();
            if (a < g.from() - 5 || a > g.to() + 5 || Math.abs(b) > 6) continue;
            if (Math.hypot(Math.max(0, Math.abs(a) - 2), b) < 2.2 + 2.6 * SettlementIndex.unit(SettlementIndex.mix(h, 17, 352))) return true;
        }
        return false;
    }

    /** ' ' for a field, 'n' where there is none, 'l' on a lane, 'f' on a farm's ground. */
    static char kind(Field f) {
        return f == null || f == NONE ? 'n' : f == LANE ? 'l' : f == FARM ? 'f' : ' ';
    }

    private static boolean field(Field f) {
        return f != NONE && f != LANE && f != FARM;
    }

    /** What stands on a ploughed field. */
    private void crops(int x, int s, int z, Grows g, long id, long h, int row, double along, double slope) {
        BlockState soil = Blocks.FARMLAND.defaultBlockState();   // dry: under the corn one does not see it, and wide fields far from water stay so
        double patch = Layout.noise(x, z, 17, seed + 5);
        int r = (int) (h & 31);
        switch (g) {
            case RIPE, GREEN, YOUNG -> {
                int age = g == Grows.RIPE ? 7 : g == Grows.GREEN ? 3 + (patch > 0.5 ? 1 : 0) + (r < 6 ? 1 : 0) : patch > 0.6 ? 2 : r < 10 ? 0 : 1;
                // the tracks of the seed cart
                if (g != Grows.RIPE && Math.floorMod(row, 24) == 0) sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
                else {
                    sink.set(x, s - 1, z, soil);
                    sink.set(x, s, z, ((CropBlock) Blocks.WHEAT).getStateForAge(age));
                }
            }
            case ROOTS -> {
                if ((h >>> 20 & 4095) == 0) {
                    sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
                    Decor.scarecrow(sink, x, z, s, Direction.from2DDataValue((int) (h >>> 34 & 3)), p.palette);
                    return;
                }
                sink.set(x, s - 1, z, soil);
                sink.set(x, s, z, crop(id, h));
            }
            case GOURDS -> {
                boolean melon = p.cropWeights.length > 5 && p.cropWeights[5] > p.cropWeights[4];
                sink.set(x, s - 1, z, Math.floorMod(row, 3) == 0 ? soil : Blocks.DIRT.defaultBlockState());
                if (Math.floorMod(row, 3) == 0) sink.set(x, s, z, (melon ? Blocks.MELON_STEM : Blocks.PUMPKIN_STEM).defaultBlockState().setValue(StemBlock.AGE, 6));
                else if (r < 3) sink.set(x, s, z, (melon ? Blocks.MELON : Blocks.PUMPKIN).defaultBlockState());
            }
            case PLOUGH -> sink.set(x, s - 1, z, (Math.floorMod(row, 2) == 0 ? (r < 5 ? Blocks.ROOTED_DIRT : Blocks.DIRT) : Blocks.COARSE_DIRT).defaultBlockState());
            case STUBBLE -> {
                sink.set(x, s - 1, z, (Math.floorMod(row, 2) == 0 || r < 6 ? Blocks.COARSE_DIRT : Blocks.DIRT).defaultBlockState());
                if (Math.floorMod(row, 2) == 0 && r > 3) sink.set(x, s, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
                sheaf(x, s, z, row, along, h);
            }
            case RAPE, FLAX -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if (Math.floorMod(row, 24) != 0 && r < (patch > 0.75 ? 22 : 29)) sink.set(x, s, z, (g == Grows.RAPE ? Blocks.DANDELION : Blocks.CORNFLOWER).defaultBlockState());
            }
            case SUNFLOWER -> {
                sink.set(x, s - 1, z, (Math.floorMod(row, 2) == 0 ? Blocks.GRASS_BLOCK : Blocks.COARSE_DIRT).defaultBlockState());
                if (Math.floorMod(row, 2) == 0 && r < 26 && sink.get(x, s + 1, z).isAir()) {
                    sink.set(x, s, z, Blocks.SUNFLOWER.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
                    sink.set(x, s + 1, z, Blocks.SUNFLOWER.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
                }
            }
            default -> fallow(x, s, z, h);
        }
    }

    /** Stooks on the stubble, in rows. */
    private void sheaf(int x, int s, int z, int row, double along, long h) {
        if (Math.floorMod(row, 9) != 4 || Math.floorMod((int) Math.floor(along), 7) != 3 || (h & 7) == 0) return;
        sink.set(x, s, z, Blocks.HAY_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS, (h & 16) == 0 ? Direction.Axis.Y : Direction.Axis.X));
    }

    /** Hay ricks round a pole on a mown meadow, each wholly within one chunk. */
    private void rick(int x, int s, int z, Field f) {
        long q = SettlementIndex.mix(seed + 71, x >> 4, z >> 4);
        if (SettlementIndex.unit(q) > 0.2) return;
        int mx = (x & ~15) + 4 + (int) (q >>> 8 & 7), mz = (z & ~15) + 4 + (int) (q >>> 12 & 7);
        int dx = x - mx, dz = z - mz;
        if (Math.abs(dx) > 1 || Math.abs(dz) > 1 || net.at(mx + 0.5, mz + 0.5) != f || net.at(mx + 3.5, mz + 3.5) != f || net.at(mx - 2.5, mz - 2.5) != f || net.line(mx, mz)[0] < 5) return;
        int y = sink.surface(mx, mz), corner = Math.abs(dx) + Math.abs(dz);
        BlockState hay = Blocks.HAY_BLOCK.defaultBlockState();
        for (int e = Math.min(s, y); e < y + (corner == 2 ? 1 + (int) (q >>> 20 & 1) : 2); e++) sink.set(x, e, z, hay);
        if (corner == 0) {
            sink.set(x, y + 2, z, hay);
            sink.set(x, y + 3, z, p.palette.fence());
        }
    }

    /**
     * Whether a gate lies in the boundary at a column, and which way it opens; null for none. In a boundary that runs
     * straight it is three wide; where it goes in steps the gate stands in one column, and in the next one along the way
     * through it where the boundary has two there.
     */
    private Direction gate(int i) {
        if (!field(at[i])) return null;
        for (FieldNet.Gate g : gates) {
            if (off(g, i) > 7) continue;
            int on = middle(g, i);
            for (int e = 0; e < 4 && on == 0; e++) {
                int o = i + (e == 0 ? 1 : e == 1 ? -1 : e == 2 ? N : -N), way = middle(g, o);
                if (way == 0) continue;
                if (way == Math.abs(o - i) ? rim(i) : edge(i) && straight(i, way) && straight(o, way)) on = way;
            }
            if (on != 0) return on == 1 ? Direction.EAST : Direction.SOUTH;
        }
        return null;
    }

    /** Whether nothing of a boundary lies before or behind a column of it. */
    private boolean straight(int i, int on) {
        return !edge(i + on) && !edge(i - on);
    }

    /** Whether the way through a gate leads over a column. */
    private boolean through(FieldNet.Gate g, int i) {
        double a = along(g, i);
        return a >= g.from() && a <= g.to() && off(g, i) <= 1.25;
    }

    /** Whether a column may have to do with a gate. */
    private boolean close(FieldNet.Gate g, int i) {
        double a = along(g, i);
        return a > g.from() - 1 && a < g.to() + 1 && off(g, i) < 4;
    }

    /**
     * The step along the way through a gate that stands at a column; 0 where none can: it is in the boundary, on the way,
     * and there is no more than one other column of the boundary to pass. Round the end of a lane the boundary may run the
     * other way than in the land's net; right at the gate's own place it is then passed crosswise.
     */
    private int gateway(FieldNet.Gate g, int i) {
        if (!field(at[i])) return 0;
        boolean main = through(g, i), cross = Math.hypot(along(g, i), off(g, i)) < 3;
        if (!main && !cross || !edge(i)) return 0;
        int on = Math.abs(g.nx()) > Math.abs(g.nz()) ? 1 : N;
        if (main && passes(i, on)) return on;
        return cross && passes(i, on = N + 1 - on) ? on : 0;
    }

    private boolean passes(int i, int on) {
        boolean a = edge(i + on), b = edge(i - on);
        return !(a && b) && !(a && edge(i + 2 * on)) && !(b && edge(i - 2 * on));
    }

    /**
     * The step along the way through a gate whose middle a column is, else 0: of all within two columns where it could
     * stand the nearest to the way through it, and one that is passed crosswise only if there is no other within three.
     * Where roads and lanes push the fields aside, many columns stand for almost the same place.
     */
    private int middle(FieldNet.Gate g, int i) {
        int on = gateway(g, i), main = Math.abs(g.nx()) > Math.abs(g.nz()) ? 1 : N;
        if (on == 0) return 0;
        boolean cross = on != main;
        double own = cross ? Math.hypot(along(g, i), off(g, i)) : off(g, i);
        for (int k = 0; k < 49; k++) {
            if (k == 24) continue;
            int dx = k % 7 - 3, dz = k / 7 - 3, o = i + dx + dz * N;
            boolean far = Math.max(Math.abs(dx), Math.abs(dz)) > 2;
            if (far && !cross) continue;
            int way = gateway(g, o);
            if (way == 0) continue;
            if (way == main) {
                if (cross) return 0;
                double d = off(g, o);
                if (k < 24 ? d <= own : d < own) return 0;
            } else if (cross && !far) {
                double d = Math.hypot(along(g, o), off(g, o));
                if (k < 24 ? d <= own : d < own) return 0;
            }
        }
        return on;
    }

    /** How far along the way through a gate a column lies from the gate's own place. */
    private double along(FieldNet.Gate g, int i) {
        return (us[i] - g.x()) * g.nx() + (vs[i] - g.z()) * g.nz();
    }

    /** How far beside the way through a gate a column lies. */
    private double off(FieldNet.Gate g, int i) {
        return Math.abs((us[i] - g.x()) * g.nz() - (vs[i] - g.z()) * g.nx());
    }

    /** Whether a column is one of those a boundary stands on: it belongs to the field east or south of it, against open land to the field itself. */
    private boolean edge(int i) {
        Field f = at[i];
        if (!field(f)) return false;
        for (int e : new int[]{i - 1, i - N, i - N - 1}) if (at[e] != f) return true;
        for (int e : new int[]{i + 1, i + N, i + N + 1, i + N - 1, i - N + 1}) if (!field(at[e])) return true;
        return false;
    }

    /** Whether a field ends at a column, on whatever side: a hedge that has grown out stands there as well. */
    private boolean rim(int i) {
        if (!field(at[i])) return false;
        for (int e : new int[]{1, N, N + 1, N - 1}) if (at[i + e] != at[i] || at[i - e] != at[i]) return true;
        return false;
    }

    /** Whether a gate that hangs beside this column needs a post here. */
    private boolean post(int i) {
        for (int k = 0; k < 4; k++) {
            int e = i + (k == 0 ? 1 : k == 1 ? -1 : k == 2 ? N : -N);
            if (!edge(e)) continue;
            Direction d = gate(e);
            if (d != null && (d.getAxis() == Direction.Axis.X) == (k > 1) && enclosed(at[e])) return true;
        }
        return false;
    }

    private void woodland(int x, int s, int z, long h) {
        double q = Layout.noise(x, z, 6, seed + 9);
        int r = (int) (h & 31);
        sink.set(x, s - 1, z, (q > 0.72 ? Blocks.PODZOL : q < 0.2 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK).defaultBlockState());
        if (!sink.get(x, s, z).isAir()) return;
        if (r < 7) sink.set(x, s, z, (r < 4 ? Blocks.FERN : Blocks.SHORT_GRASS).defaultBlockState());
        else if (r < 9 && q > 0.45) sink.set(x, s, z, p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true));
        else if (r > 25) sink.set(x, s, z, Blocks.LEAF_LITTER.defaultBlockState());
    }

    // ================================================================================================ trees

    /** The part of each tree near the chunk that lies in it. A tree keeps wholly within one tile, so all its chunks know its ground. */
    private void trees() {
        for (FieldNet.Tree t : net.trees) {
            if (t.x() < x0 - 7 || t.x() > x0 + 22 || t.z() < z0 - 7 || t.z() > z0 + 22 || KeptTree.living() && !sink.writable(t.x(), t.z())) continue;
            Things.Planting n = planting(t);
            if (n != null) plant(n);
        }
    }

    /** What stands at a place of the land's net; null: nothing, for something else is there. */
    private Things.Planting planting(FieldNet.Tree t) {
        int T = Terrain.size(), ex = Math.floorMod(t.x() + shift, T), ez = Math.floorMod(t.z(), T);
        // living trees that share the light stand in one tile, others are drawn from the chunks round them
        if (Math.min(Math.min(ex, T - 1 - ex), Math.min(ez, T - 1 - ez)) < (KeptTree.living() ? 5 : 7)) return null;
        Terrain g = Terrain.tile(t.x() + shift - ex, t.z() - ez);
        int i = g.i(t.x() + shift, t.z());
        if (g.wy[i] != Terrain.DRY || p.builtNear(t.x(), t.z(), SettlementPlan.VILLAGE_PAD + 1) || roads != null && roads.near(t.x() + shift, t.z(), 3)) return null;
        Things.Tree k = kindOf(t);
        if (k == Things.Tree.NONE) return null;
        for (Homestead f : farms) for (int d = 0; d < 9; d++) if (f.takes(t.x() + shift + 3 * (d % 3 - 1), t.z() + 3 * (d / 3 - 1))) return null;
        int room = 4;
        while (room < Things.ROOM && !p.builtNear(t.x(), t.z(), room + 2)) room += 2;
        return new Things.Planting(t.x(), g.g[i], t.z(), k, t.old() ? Things.Age.OLD : Things.ageOf(0, t.seed()), t.wood() ? Things.Use.WOOD : Things.Use.HEDGE, room, 3, t.seed());
    }

    /** Every tree of the land comes through here; the part of it that lies in the chunk is drawn. */
    private void plant(Things.Planting t) {
        if (KeptTree.living()) {
            KeptTree k = sink.writable(t.x(), t.z()) ? kept(t) : null;
            if (k != null) sink.plant(k);
            return;
        }
        Things.tree(new Things.Put() {
            @Override public void set(int x, int e, int z, BlockState b) {
                if (sink.writable(x, z)) sink.set(x, e, z, b);
            }

            @Override public void soft(int x, int e, int z, BlockState b) {
                if (!sink.writable(x, z) || !sink.get(x, e, z).isAir()) return;
                int a = (z - z0 + M) * N + x - x0 + M;
                if (e < t.y() + t.clear() && at[a] == LANE) return;
                crowns[(z & 15) << 4 | x & 15] = true;
                sink.set(x, e, z, b.hasProperty(LeavesBlock.PERSISTENT) ? b.setValue(LeavesBlock.PERSISTENT, true) : b);
            }
        }, t);
    }

    /**
     * Whether a crown reaching {@code r} blocks from (x, z), in the plan's frame, would meet that of a tree in a hedge, a small wood or
     * an orchard of the land. Asked by the wild trees, for which it has to be the same in whatever order the chunks are made.
     */
    static boolean meets(SettlementPlan p, int x, int z, int shift, float r) {
        FieldNet net = p.land.net;
        if (net == null) return false;
        int far = KeptTree.R + (int) Math.ceil(r) + 1;
        Fields f = null;
        for (FieldNet.Tree o : net.trees) {
            if (Math.abs(o.x() - x) > far || Math.abs(o.z() - z) > far) continue;
            KeptTree k = net.outlines.get((long) o.x() << 32 | o.z() & 0xffffffffL);
            if (k == null) {
                if (f == null) f = new Fields(p, null, x & ~15, z & ~15, RoadNetwork.enabled() ? RoadTile.of(x + shift >> 4, z >> 4) : null, shift);
                k = f.outline(o);
            } else if (k == NO_TREE) k = null;
            if (k != null && Math.hypot(o.x() - x, o.z() - z) < r + KeptTrees.choose(k).radius() + 1) return true;
        }
        // the trees of an orchard are small and stand two blocks and more inside it
        double reach = r + 1;
        for (double dz = -reach; dz <= reach; dz += 2)
            for (double dx = -reach; dx <= reach; dx += 2) {
                if (dx * dx + dz * dz > reach * reach) continue;
                Field of = net.at(x + 0.5 + dx, z + 0.5 + dz);
                if (of != null && of.of == Use.ORCHARD) return true;
            }
        return false;
    }

    /** The living tree with those round it: neighbours share the air between them. */
    private KeptTree kept(Things.Planting t) {
        KeptTree k = alone(t);
        if (k == null || t.use() == Things.Use.ORCHARD) return k;
        final int R = 2 * KeptTree.R;
        List<KeptTree.Near> near = new ArrayList<>();
        for (FieldNet.Tree o : net.trees) {
            int dx = o.x() - t.x(), dz = o.z() - t.z();
            if (Math.abs(dx) > R || Math.abs(dz) > R || (dx | dz) == 0) continue;
            KeptTree b = outline(o);
            if (b != null && (Math.abs(dx) <= 8 && Math.abs(dz) <= 8 || KeptTrees.touch(k, b, Math.hypot(dx, dz)))) near.add(new KeptTree.Near(dx, b.p.y() - t.y(), dz, b));
        }
        k.near = near.toArray(new KeptTree.Near[0]);
        return k;
    }

    private static final KeptTree NO_TREE = new KeptTree(new Things.Planting(0, 0, 0, Things.Tree.NONE, Things.Age.GROWN, Things.Use.HEDGE, 0, 0, 0), null, null, null);

    /** What the neighbours of a tree need to know of it, the same whichever chunk asks: worked out once, from its own chunk. */
    private KeptTree outline(FieldNet.Tree o) {
        long key = (long) o.x() << 32 | o.z() & 0xffffffffL;
        KeptTree k = net.outlines.get(key);
        if (k == null) {
            int cx = o.x() & ~15, cz = o.z() & ~15;
            Fields f = cx == x0 && cz == z0 ? this : new Fields(p, sink, cx, cz, RoadNetwork.enabled() ? RoadTile.of(cx + shift >> 4, cz >> 4) : null, shift);
            Things.Planting n = f.planting(o);
            k = n == null ? null : f.alone(n);
            net.outlines.put(key, k = k == null ? NO_TREE : k.outline());
        }
        return k == NO_TREE ? null : k;
    }

    /** The living tree: its boughs keep off roads, farms and houses, over orchards and three blocks over everything else that people walk on; null where its crown would meet that of a tree of the village, a farm or a road. */
    private KeptTree alone(Things.Planting t) {
        Things.Tree kind = KeptTrees.suited(t.kind(), KeptTree.climate(p.centreX, p.centreZ));
        if (kind == Things.Tree.NONE) return null;
        KeptTree k = new KeptTree(kind == t.kind() ? t : new Things.Planting(t.x(), t.y(), t.z(), kind, t.age(), t.use(), t.room(), t.clear(), t.seed()));
        if (t.use() == Things.Use.ORCHARD) {
            k.flat(2.6, 1.5);
            return k;
        }
        final int R = KeptTree.R, T = Terrain.size();
        int wx = t.x() + shift;
        Terrain g = Terrain.tile(Math.floorDiv(wx, T) * T, Math.floorDiv(t.z(), T) * T);
        boolean road = roads != null && roads.near(wx, t.z(), R + 1), built = t.room() < R;
        for (int dz = -R; dz <= R; dz++)
            for (int dx = -R; dx <= R; dx++) {
                int x = wx + dx, z = t.z() + dz;
                boolean in = g.in(x, z), wet = in && g.wy[g.i(x, z)] != Terrain.DRY;
                if (wet && dx * dx + dz * dz <= 30) k.water = true;
                k.column(dx, dz, !in ? t.y() : wet ? g.wy[g.i(x, z)] : g.g[g.i(x, z)], wet ? 1 : 3, !wet);
            }
        for (int dz = -R; dz <= R && (road || built || !farms.isEmpty()); dz++)
            for (int dx = -R; dx <= R; dx++) {
                boolean no = road && roads.near(wx + dx, t.z() + dz, 0), house = false;
                if (built) {
                    byte b = p.kindAt(t.x() + dx, t.z() + dz);
                    house = b == Layout.PLOT;
                    no |= Layout.walk(b);
                }
                for (Homestead f : farms) no |= f.takes(wx + dx, t.z() + dz);
                if (no || house) k.bar(dx, dz, house ? 2 : 1);
            }
        orchards(k);
        if (p.work.meets(k, 0) || roads != null && roads.work.meets(k, shift)) return null;
        for (Homestead f : farms) if (f.meets(k, shift)) return null;
        return k;
    }

    /** Over an orchard the boughs begin above its trees; where those are palms or acacias they stay away. */
    private void orchards(KeptTree k) {
        final int R = KeptTree.R, S = FieldNet.S;
        boolean any = false;
        for (int dz = -R - 4; dz <= R + 4 && !any; dz += S) for (int dx = -R - 4; dx <= R + 4 && !any; dx += S) any = orchard(k.p.x() + dx, k.p.z() + dz);
        if (!any) return;
        Tradition tr = p.palette.tradition();
        boolean high = tr == Tradition.DESERT || tr == Tradition.SAVANNA || tr == Tradition.TROPICS;
        for (int dz = -R; dz <= R; dz++)
            for (int dx = -R; dx <= R; dx++) {
                int x = k.p.x() + dx, z = k.p.z() + dz;
                if (!orchard(x, z) && !orchard(x - 3, z) && !orchard(x + 3, z) && !orchard(x, z - 3) && !orchard(x, z + 3)) continue;
                if (high) k.bar(dx, dz, 0);
                else k.raise(dx, dz, k.ground[KeptTree.i(dx, dz)] + KeptTrees.ORCHARD_TOP + 1);
            }
    }

    private boolean orchard(int x, int z) {
        Field f = net.at(x + 0.5, z + 0.5);
        return f != null && f.of == Use.ORCHARD;
    }

    /** What stands in the hedges and small woods of a region. */
    private Things.Tree kindOf(FieldNet.Tree t) {
        double u = t.kind();
        if (KeptTree.living()) {
            // woods of the Mediterranean are pines, and what is only a stand-in for a tree of blocks is the real tree
            switch (p.palette.tradition()) {
                case COAST -> {
                    if (t.wood() && u < 0.5) return Things.Tree.STONE_PINE;
                }
                case WET_HILLS -> {
                    if (u >= 0.45 && u < 0.7) return t.wood() ? Things.Tree.CHESTNUT : Things.Tree.WALNUT;
                }
                case TROPICS -> {
                    return u < 0.4 ? Things.Tree.COCONUT : Things.Tree.SHADE;
                }
                default -> {
                }
            }
        }
        return switch (p.palette.tradition()) {
            case COAST -> u < 0.55 ? Things.Tree.PLANE : u < 0.8 ? Things.Tree.WALNUT : Things.Tree.OLIVE;
            case INLAND -> u < 0.5 ? Things.Tree.PLANE : u < 0.75 ? Things.Tree.WALNUT : Things.Tree.POPLAR;
            case WET_HILLS -> u < 0.45 ? Things.Tree.PLANE : u < 0.7 ? Things.Tree.WALNUT : Things.Tree.LINDEN;
            case STEPPE -> u < 0.7 ? Things.Tree.POPLAR : Things.Tree.LINDEN;
            case HIGHLAND -> u < 0.5 ? Things.Tree.PINE : Things.Tree.BIRCH;
            case BOREAL -> u < 0.6 ? Things.Tree.BIRCH : Things.Tree.PINE;
            case NORTH_COAST -> Things.Tree.NONE;
            case DESERT -> Things.Tree.PALM;
            case SAVANNA -> Things.Tree.ACACIA;
            case TROPICS -> u < 0.4 ? Things.Tree.PALM : Things.Tree.LINDEN;
        };
    }

    // ================================================================================================ grass

    private void meadow(int x, int s, int z, long h) {
        sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
        int r = (int) (h & 31);
        double bloom = Layout.noise(x, z, 9, seed + 3);   // flowers stand in drifts
        BlockState b = r < 16 ? Blocks.SHORT_GRASS.defaultBlockState() : bloom < 0.6 ? AIR : r < 20 ? Blocks.OXEYE_DAISY.defaultBlockState()
                : r < 22 ? Blocks.DANDELION.defaultBlockState() : r < 24 ? (bloom > 0.8 ? Blocks.POPPY : Blocks.CORNFLOWER).defaultBlockState() : AIR;
        if (!b.isAir()) sink.set(x, s, z, b);
    }

    private void fallow(int x, int s, int z, long h) {
        double q = Layout.noise(x, z, 4, seed + 8);
        sink.set(x, s - 1, z, q < 0.4 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
        if (q > 0.55 && (h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
    }

    /** Where beasts are kept behind a fence. */
    private static boolean grazed(Field f) {
        return enclosed(f) && f.of == Use.PASTURE;
    }

    private static boolean enclosed(Field f) {
        return field(f) && !f.common && !f.open && (f.of == Use.PASTURE || f.of == Use.ORCHARD);
    }

    // ================================================================================================ boundaries

    /** Wall, hedge, fence or ditch between two fields, with one gate between any two of them. */
    private void barrier(int x, int s, int z, int i, Field f, Field o, Direction gate, boolean corner, boolean tight, long h) {
        int style = p.boundaryStyle == 3 && tight ? 1 : p.boundaryStyle;
        if (gate != null) {
            sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
            if (tight) for (int e = 0, over = over(x, z); e <= over; e++) sink.set(x, s + e, z, p.palette.fenceGate().setValue(FenceGateBlock.FACING, gate));
            return;
        }
        double wild = Layout.noise(x, z, 6, seed + 21);
        int over = tight ? over(x, z) : 0;
        switch (style) {
            case 0 -> {
                // near the houses it is clipped, further out it goes its own way: one to three high, of what seeded itself in
                // it, with gaps where a rail keeps the beasts in; some stand on a bank with its ditch
                double near = f.out, sort = Layout.noise(x, z, 9, seed + 23), high = 0.6 * Layout.noise(x, z, 13, seed + 24) + 0.4 * SettlementIndex.unit(SettlementIndex.mix(h, 5, 711));
                boolean clipped = near < 0.12, azalea = p.palette.leaves().is(Blocks.OAK_LEAVES) && sort > 0.62;
                long pair = SettlementIndex.mix(Math.min(f.id, o != null && field(o) ? o.id : 0), Math.max(f.id, o != null && field(o) ? o.id : 0), 21);
                if (!clipped && (pair & 3) == 0 && slope(x, z) < 0.3) {
                    sink.set(x, s - 1, z, Blocks.DIRT.defaultBlockState());
                    sink.set(x, s, z, (h & 3) == 0 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
                    s++;
                    over = Math.max(0, over - 1);
                    high -= 0.12;
                }
                if (!clipped && wild < (tight ? 0.12 : 0.17)) {
                    if (tight || wild < 0.05) for (int e = 0; e <= over; e++) sink.set(x, s + e, z, p.palette.fence());
                    else if ((h & 1) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                    return;
                }
                BlockState plain = p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true), b = !azalea ? plain : Blocks.AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
                boolean bloom = azalea && Layout.noise(x, z, 7, seed + 25) > 0.72;
                int tall = clipped || tight && high < 0.56 ? 2 : high < 0.27 ? 1 : high < 0.56 ? 2 : 3;
                if (over > 0) tall = Math.max(tall, 2 + over);
                for (int e = 0; e < tall; e++)
                    sink.set(x, s + e, z, bloom && (h >>> 20 + 3 * e & 7) < 3 ? Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true) : b);
            }
            case 1 -> {
                for (int e = 0; e <= over; e++) sink.set(x, s + e, z, corner ? p.palette.strippedLog() : p.palette.fence());
                // over a post the beasts would climb
                if (corner && tight) sink.set(x, s + over + 1, z, p.palette.fence());
            }
            case 2 -> {
                // cleared stones: a rough wall, tumbled here and there where no animals are kept, heaps in the corners
                double damp = Stonework.damp(p.palette, 0, null, false, 99);
                Stonework.Use use = p.palette.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE;
                if (corner) {
                    for (int e = 0; e <= over; e++) sink.set(x, s + e, z, Stonework.block(p.palette, use, Form.FULL, x, s + e, z, e, damp, 0.6));
                    sink.set(x, s + over + 1, z, Stonework.block(p.palette, use, Form.SLAB, x, s + over + 1, z, 1, damp, 0.6));
                } else if (!tight && wild < 0.2) {
                    if (wild > 0.12) sink.set(x, s, z, Stonework.block(p.palette, use, Form.SLAB, x, s, z, 0, damp, 0.6));
                } else for (int e = 0; e <= over; e++) sink.set(x, s + e, z, Stonework.block(p.palette, use, e < over ? Form.FULL : Form.WALL, x, s + e, z, e, damp, 0.6));
            }
            default -> {
                if (wets(x, z, s - 1, s)) return;
                sink.set(x, s - 1, z, AIR);
                sink.set(x, s - 2, z, Blocks.MUD.defaultBlockState());
            }
        }
    }

    /** On a slope the beasts look over a boundary from the higher side: there it is as much higher. */
    private int over(int x, int z) {
        int over = 0, g = ground(x, z);
        for (int k = 0; k < 9; k++) over = Math.max(over, Math.min(2, ground(x + k % 3 - 1, z + k / 3 - 1) - g));
        // the ground beyond this tile is not known
        return !(p.inGrid(x - 1, z - 1) && p.inGrid(x + 1, z + 1)) && rim(x, z) ? Math.max(over, 1) : over;
    }

    private static boolean rim(int x, int z) {
        int T = Terrain.size(), a = Math.floorMod(x, T), b = Math.floorMod(z, T);
        return a == 0 || b == 0 || a == T - 1 || b == T - 1;
    }

    // ================================================================================================ terraces

    private boolean terraced() {
        Tradition t = p.palette.tradition();
        return t == Tradition.WET_HILLS || t == Tradition.COAST || t == Tradition.TROPICS || t == Tradition.HIGHLAND;
    }

    /** Level of the terrace a column lies on: steps of two blocks in the smoothed ground. */
    private int step(int x, int z) {
        int s = 0;
        for (int dz = -4; dz <= 4; dz += 2) for (int dx = -4; dx <= 4; dx += 2) s += p.groundAt(x + dx, z + dz);
        return Math.floorDiv(s + 25, 50) * 2;
    }

    /**
     * Terraced slope: level strips behind dry-stone walls, rows of clipped tea bushes in the warm wet hills, vegetables
     * elsewhere, a stepped path through the walls now and then. False where the ground does not ask for it.
     */
    private boolean terrace(int x, int z, long f, long h, boolean border) {
        int gx = 0, gz = 0;
        for (int k = -6; k <= 6; k += 3) {
            gx += p.groundAt(x + 6, z + k) - p.groundAt(x - 6, z + k);
            gz += p.groundAt(x + k, z + 6) - p.groundAt(x + k, z - 6);
        }
        double g = Math.hypot(gx, gz) / 60;
        if (g < 0.16 || g > 0.7) return false;
        int lv = step(x, z), s = sink.surface(x, z);
        if (Math.abs(lv - s) > 3) return false;
        int low = Math.min(Math.min(step(x + 1, z), step(x - 1, z)), Math.min(step(x, z + 1), step(x, z - 1)));
        clearPlants(x, s, z);
        boolean riser = low < lv;
        if (wets(x, z, lv - 1, s)) {   // the bank of a river stays as it is
            sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            return true;
        }
        for (int y = lv; y <= Math.max(s, lv) + 1; y++) if (!sink.get(x, y, z).isAir()) sink.set(x, y, z, AIR);
        // up and down the slope, winding, with gaps
        boolean alongX = Math.abs(gx) < Math.abs(gz);
        double across = (alongX ? x : z) + 34 * Layout.noise(x, z, 41, seed + 77);
        boolean path = across - 52 * Math.floor(across / 52) < 2.2 && Layout.noise(x, z, 60, seed + 78) > 0.3;
        double damp = Stonework.damp(p.palette, 0, null, false, 99) * 0.8;
        for (int y = Math.min(s, riser ? low : s) - 1; y < lv - 1; y++)
            sink.set(x, y, z, riser ? Stonework.block(p.palette, p.palette.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Form.FULL, x, y, z, y - low, damp, 0.4) : Blocks.DIRT.defaultBlockState());
        if (riser) {
            if (path) sink.set(x, lv - 1, z, AIR);
            else sink.set(x, lv - 1, z, Stonework.block(p.palette, p.palette.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Form.FULL, x, lv - 1, z, 1, damp, 0.4));
            return true;
        }
        if (border || path) {
            sink.set(x, lv - 1, z, path ? Blocks.DIRT_PATH.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
            return true;
        }
        boolean tea = p.palette.tradition() == Tradition.WET_HILLS && p.tAnn > 9;
        int row = alongX ? z : x;
        if (tea) {
            sink.set(x, lv - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            if ((row & 1) == 0 && (h & 31) != 0) sink.set(x, lv, z, Blocks.AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        } else {
            sink.set(x, lv - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
            sink.set(x, lv, z, crop(SettlementIndex.mix(f, lv, 4), h));   // a crop to each step
        }
        return true;
    }

    /** Whether water beside a column would run into it if it were dug out from its ground {@code s} down to {@code low}. */
    private static boolean wets(int x, int z, int low, int s) {
        return low < s && Math.max(Math.max(Terrain.water(x - 1, z), Terrain.water(x + 1, z)), Math.max(Terrain.water(x, z - 1), Terrain.water(x, z + 1))) > low;
    }

    // ================================================================================================ what grows

    private double slope(int x, int z) {
        if (!p.inGrid(x - 2, z - 2) || !p.inGrid(x + 2, z + 2)) {
            // outside the plan's window, from the finished ground of the tile this column lies in
            int n = Terrain.size();
            Terrain t = Terrain.tile(Math.floorDiv(x, n) * n, Math.floorDiv(z, n) * n);
            int w = Math.max(t.x0, x - 2), e = Math.min(t.x0 + t.w - 1, x + 2), a = Math.max(t.z0, z - 2), b = Math.min(t.z0 + t.h - 1, z + 2);
            return Math.hypot((t.g[t.i(e, z)] - t.g[t.i(w, z)]) / (double) (e - w), (t.g[t.i(x, b)] - t.g[t.i(x, a)]) / (double) (b - a));
        }
        return Math.hypot(p.groundAt(x + 2, z) - p.groundAt(x - 2, z), p.groundAt(x, z + 2) - p.groundAt(x, z - 2)) / 4;
    }

    /** The first free block over the ground beside or in the chunk, where the world itself may not be asked; as far as this tile knows it. */
    private int ground(int x, int z) {
        if (p.inGrid(x, z)) return (int) p.groundAt(x, z);
        int n = Terrain.size();
        Terrain t = Terrain.tile(Math.floorDiv(x0, n) * n, Math.floorDiv(z0, n) * n);
        return t.g[t.i(Math.max(t.x0, Math.min(t.x0 + t.w - 1, x)), Math.max(t.z0, Math.min(t.z0 + t.h - 1, z)))];
    }

    private void clearPlants(int x, int s, int z) {
        for (int y = s; y < s + 3; y++) {
            BlockState b = sink.get(x, y, z);
            // the leaves of the field's own trees stay, and those of a living tree beside it
            if (b.getBlock() instanceof LeavesBlock && (b.getValue(LeavesBlock.PERSISTENT) ? crowns[(z & 15) << 4 | x & 15] : KeptTree.living())) continue;
            if (!b.isAir() && (b.canBeReplaced() || b.is(BlockTags.FLOWERS) || b.is(BlockTags.LEAVES) || b.is(BlockTags.CROPS)
                    || b.getBlock() instanceof VegetationBlock || b.getBlock() instanceof StemBlock)) sink.set(x, y, z, AIR);
        }
    }

    /** Fruit trees on a 5-block lattice, kept off chunk borders so that each lies wholly in one chunk. */
    private void orchardTree(int x, int z, int s) {
        int lx = x & 15, lz = z & 15;
        if (Math.floorMod(x, 5) != 2 || Math.floorMod(z, 5) != 2 || lx == 0 || lx == 15 || lz == 0 || lz == 15) return;
        Things.Tree k = switch (p.palette.tradition()) {
            case SAVANNA -> Things.Tree.ACACIA;
            case TROPICS -> Things.Tree.PALM;
            case COAST, DESERT -> (seed & 1) == 0 ? Things.Tree.OLIVE : Things.Tree.FRUIT;
            default -> Things.Tree.FRUIT;
        };
        if (KeptTree.living()) {
            // one kind to a field
            Tradition tr = p.palette.tradition();
            Field of = at[(z - z0 + M) * N + x - x0 + M];
            double u = SettlementIndex.unit(SettlementIndex.mix(seed + 5, of.id, 7)), v = SettlementIndex.unit(SettlementIndex.mix(seed + 6, of.id, 7));
            k = switch (tr) {
                case COAST -> u < 0.4 ? Things.Tree.OLIVE : Things.fruit(tr, p.tAnn, v);
                case DESERT -> u < 0.25 ? Things.Tree.OLIVE : u < 0.55 ? Things.Tree.PALM : Things.fruit(tr, p.tAnn, v);
                case SAVANNA -> k;
                case TROPICS -> u < 0.6 ? Things.Tree.COCONUT : Things.Tree.ORANGE;
                default -> Things.fruit(tr, p.tAnn, v);
            };
        }
        long h = SettlementIndex.mix(seed, x, z);
        plant(new Things.Planting(x, s, z, k, Things.ageOf(0, h), Things.Use.ORCHARD, 2, 2, h));
    }

    /** A crop by the plan's climate weights, one to a strip, at a mid-season age. */
    private BlockState crop(long f, long h) {
        float total = 0;
        for (float w : p.cropWeights) total += w;
        double r = SettlementIndex.unit(SettlementIndex.mix(f, 7, 8)) * total;
        String key = "wheat";
        for (int i = 0; i < p.cropWeights.length; i++) {
            if (r < p.cropWeights[i]) {
                key = p.crops[i];
                break;
            }
            r -= p.cropWeights[i];
        }
        Block b = switch (key) {
            case "potato" -> Blocks.POTATOES;
            case "carrot" -> Blocks.CARROTS;
            case "beetroot" -> Blocks.BEETROOTS;
            case "pumpkin" -> Blocks.PUMPKIN_STEM;
            case "melon" -> Blocks.MELON_STEM;
            default -> Blocks.WHEAT;
        };
        int age = 2 + (int) (h >>> 20 & 3) + (int) (f >>> 40 & 1) * 2;
        return b instanceof CropBlock c ? c.getStateForAge(Math.min(c.getMaxAge(), age)) : b.defaultBlockState();
    }
}
