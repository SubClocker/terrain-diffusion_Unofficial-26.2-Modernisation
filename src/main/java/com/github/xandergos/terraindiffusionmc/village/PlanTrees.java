package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Trees that people plant besides those of squares, wide streets, hedges and orchards, for worlds with living trees: a big
 * one by the church, cut-back willows along the water, rows on the way into a well-off place, and fruit trees trained flat
 * against walls that have neither door nor window there. Runs last, on ground that nothing else took.
 */
final class PlanTrees {
    private final PlanFurniture f;
    private final Layout l;
    private final Terrain t;
    private final Tradition tr;
    private final long seed;

    PlanTrees(PlanFurniture f) {
        this.f = f;
        l = f.l;
        t = f.t;
        tr = f.pal.tradition();
        seed = SettlementIndex.mix(f.s.seed(), 811, 3);
    }

    void plant(int n) {
        if (tr == Tradition.NORTH_COAST) return;   // the wind leaves none
        for (Plot q : f.plots) if (!q.gone && (q.type == BuildingType.CHURCH || q.type == BuildingType.CHAPEL || q.type == BuildingType.TOWN_CHURCH || q.type == BuildingType.MINSTER)) church(q);
        road(n);
        water(n);
        for (Plot q : f.plots) if (!q.gone && q.type.dwelling() && u(q.seed, 1) < 0.6) wall(q);
    }

    private double u(long a, int b) {
        return SettlementIndex.unit(SettlementIndex.mix(seed ^ a, b, 77));
    }

    /** Free natural ground, or a yard nobody uses. */
    private boolean open(int x, int z) {
        return (l.free(x, z) || l.at(x, z) == Layout.YARD || l.at(x, z) == Layout.VERGE) && !l.taken(x, z);
    }

    /** Steps to the nearest column that is a house ({@code house}) or a way, at most {@code max}. */
    private double off(int x, int z, int max, boolean house) {
        int best = max * max;
        for (int dz = -max; dz <= max; dz++)
            for (int dx = -max; dx <= max; dx++) {
                int d = dx * dx + dz * dz;
                if (d >= best) continue;
                byte k = l.at(x + dx, z + dz);
                if (house ? k == Layout.PLOT : Layout.walk(k)) best = d;
            }
        return Math.sqrt(best);
    }

    /** The tree of a church: where it has most room, near the walls but not before the door. */
    private void church(Plot q) {
        Things.Tree k = switch (tr) {
            case COAST -> u(q.seed, 2) < 0.5 ? Things.Tree.CYPRESS : Things.Tree.PLANE;
            case DESERT -> Things.Tree.PALM;
            case SAVANNA -> Things.Tree.ACACIA;
            case TROPICS -> Things.Tree.SHADE;
            default -> u(q.seed, 2) < 0.6 ? Things.Tree.LINDEN : Things.Tree.OAK;
        };
        boolean slim = k == Things.Tree.CYPRESS || k == Things.Tree.PALM;
        for (int a = 0; a < (slim ? 3 : 1); a++) {
            double best = slim ? 2.9 : 4.2;
            int bx = 0, bz = 0;
            boolean any = false;
            Direction front = q.facing;
            for (int z = q.minZ - 9; z < q.minZ + q.sizeZ() + 9; z++)
                for (int x = q.minX - 9; x < q.minX + q.sizeX() + 9; x++) {
                    if (!open(x, z) || Math.abs(l.y(x, z) - q.gy) > 2) continue;
                    double ox = x + 0.5 - q.midX(), oz = z + 0.5 - q.midZ();
                    double ahead = ox * front.getStepX() + oz * front.getStepZ(), aside = Math.abs(ox * front.getStepZ()) + Math.abs(oz * front.getStepX());
                    if (ahead > 0 && aside < 3) continue;
                    double h = off(x, z, 9, true), w = off(x, z, 4, false);
                    if (h < (slim ? 3 : 4.2) || w < 1.5) continue;
                    double v = Math.min(h, slim ? 4 : 8) + 0.25 * w - 0.12 * Math.hypot(ox, oz) + 0.4 * u(x * 31L + z, 3);
                    if (any ? v > best : v > 0) {
                        best = v;
                        bx = x;
                        bz = z;
                        any = true;
                    }
                }
            if (!any) return;
            Things.tree(l, bx, bz, l.y(bx, bz), k, slim ? Things.Age.GROWN : Things.Age.OLD, Things.Use.SQUARE, SettlementIndex.mix(seed, bx, bz));
            for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) l.take(bx + dx, bz + dz);
        }
    }

    /** Both sides of the main road before the first houses, where people can afford it. */
    private void road(int n) {
        if (f.wealth < 0.4 || n < 12 || tr == Tradition.SAVANNA) return;
        Things.Tree k = switch (tr) {
            case COAST -> u(4, 4) < 0.5 ? Things.Tree.PLANE : Things.Tree.CYPRESS;
            case STEPPE -> Things.Tree.POPLAR;
            case INLAND -> u(4, 4) < 0.6 ? Things.Tree.POPLAR : Things.Tree.PLANE;
            case HIGHLAND, BOREAL -> u(4, 4) < 0.5 ? Things.Tree.BIRCH : Things.Tree.LINDEN;
            case DESERT -> Things.Tree.PALM;
            case TROPICS -> Things.Tree.COCONUT;
            default -> u(4, 4) < 0.5 ? Things.Tree.LINDEN : Things.Tree.WALNUT;
        };
        List<Things.Planting> there = new ArrayList<>(l.trees);
        for (Things.Planting p : there) if (p.use() == Things.Use.AVENUE || p.use() == Things.Use.STREET) k = p.kind();
        double step = k == Things.Tree.POPLAR || k == Things.Tree.CYPRESS || k == Things.Tree.PALM || k == Things.Tree.COCONUT ? 6 : 9;
        for (Way w : f.ways) {
            if (w.link == null || w.begins <= 0 || w.link.cls > RoadNetwork.TRUNK + 1) continue;
            double next = Math.max(4, w.begins - 60);
            for (int i = 1; i < w.r.n - 1 && w.r.s[i] < w.begins - 3; i++) {
                if (w.r.s[i] < next || w.r.spanAt(i) != null) continue;
                next = w.r.s[i] + step;
                double h = w.r.heading(i), o = w.r.p.half + 2.8;
                for (int sd = -1; sd <= 1; sd += 2) {
                    int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * sd * o), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * sd * o);
                    boolean near = false;
                    for (Things.Planting p : there) if (Math.hypot(p.x() - x, p.z() - z) < 6) near = true;
                    if (near || !l.free(x, z) || l.taken(x, z) || !l.alone(x, z) || Math.abs(t.ground(x, z) - l.y((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]))) > 2 || off(x, z, 4, true) < 3) continue;
                    Things.tree(l, x, z, t.ground(x, z), k, Things.ageOf(0, SettlementIndex.mix(seed, x, z)), Things.Use.AVENUE, SettlementIndex.mix(seed, x, z));
                }
            }
        }
    }

    /** Willows on the bank of a river or lake, their heads cut back for wood and wicker; other trees where willows do not grow. */
    private void water(int n) {
        if (tr == Tradition.SAVANNA || tr == Tradition.DESERT || tr == Tradition.TROPICS) return;
        List<int[]> at = new ArrayList<>();
        int most = 4 + n / 5;
        double cx = f.p.centreX, cz = f.p.centreZ, far = 40 + 1.5 * n;
        for (int z = t.z0 + 4; z < t.z0 + t.h - 4 && at.size() < most; z++)
            for (int x = t.x0 + 4; x < t.x0 + t.w - 4 && at.size() < most; x++) {
                if (!(l.free(x, z) || l.at(x, z) == Layout.BANK) || l.taken(x, z) || Math.hypot(x - cx, z - cz) > far) continue;
                int y = l.y(x, z), wy = Integer.MIN_VALUE, near = 9;
                for (int dz = -2; dz <= 2; dz++)
                    for (int dx = -2; dx <= 2; dx++) {
                        int i = t.i(x + dx, z + dz);
                        if (t.wy[i] == Terrain.DRY || l.kind[i] != Layout.NONE) continue;
                        if (t.sea[i]) wy = Integer.MAX_VALUE;
                        else if (wy != Integer.MAX_VALUE) wy = t.wy[i];
                        near = Math.min(near, dx * dx + dz * dz);
                    }
                if (wy == Integer.MIN_VALUE || wy == Integer.MAX_VALUE || near < 2 || y < wy || y > wy + 2) continue;
                boolean room = true;
                for (int[] o : at) if (Math.hypot(o[0] - x, o[1] - z) < 7 + 6 * u(o[0] * 31L + o[1], 6)) room = false;
                if (!room || !l.alone(x, z) || off(x, z, 4, true) < 3.5 || off(x, z, 2, false) < 1.5) continue;
                at.add(new int[]{x, z});
                Things.tree(l, x, z, y, Things.Tree.WILLOW, Things.ageOf(0, SettlementIndex.mix(seed, x, z)), Things.Use.STREET, SettlementIndex.mix(seed, x, z));
            }
    }

    // ================================================================================================ against a wall

    /** What a building looks like from outside, drawn into nothing. */
    private final class Look implements BlockSink {
        final Long2ObjectOpenHashMap<BlockState> b = new Long2ObjectOpenHashMap<>();

        /** Open air that the building does not even clear: a tree that stands before the house is built keeps its leaves there. */
        boolean free(int x, int y, int z) {
            return !b.containsKey(BlockPos.asLong(x, y, z)) && get(x, y, z).isAir();
        }

        @Override
        public boolean writable(int x, int z) {
            return true;
        }

        @Override
        public BlockState get(int x, int y, int z) {
            BlockState s = b.get(BlockPos.asLong(x, y, z));
            return s != null ? s : y < t.ground(x, z) ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
        }

        @Override
        public void set(int x, int y, int z, BlockState s) {
            b.put(BlockPos.asLong(x, y, z), s);
        }

        @Override
        public int surface(int x, int z) {
            return t.ground(x, z);
        }

        @Override
        public int waterSurface(int x, int z) {
            int w = t.in(x, z) ? t.wy[t.i(x, z)] : Terrain.DRY;
            return w == Terrain.DRY ? Integer.MIN_VALUE : w;
        }

        @Override
        public int minY() {
            return -4096;
        }

        @Override
        public int maxY() {
            return 4096;
        }

        @Override
        public void spawnVillager(double x, double y, double z, String profession) {
        }
    }

    /** A pear, fig or cherry trained flat against the sunniest wall with a blank stretch of three to five blocks. */
    private void wall(Plot q) {
        Look look = null;
        int ax = Math.min(q.wx(0, 0), q.wx(q.w - 1, q.d - 1)), az = Math.min(q.wz(0, 0), q.wz(q.w - 1, q.d - 1));
        int bx = Math.max(q.wx(0, 0), q.wx(q.w - 1, q.d - 1)), bz = Math.max(q.wz(0, 0), q.wz(q.w - 1, q.d - 1));
        for (Direction d : f.pal.south() ? new Direction[]{Direction.NORTH, Direction.WEST, Direction.EAST} : new Direction[]{Direction.SOUTH, Direction.WEST, Direction.EAST}) {
            if (d == q.facing) continue;
            boolean ns = d.getAxis() == Direction.Axis.Z;
            int from = ns ? ax : az, len = (ns ? bx - ax : bz - az) + 1, turn = (int) (u(q.seed, 7) * len), sx = ns ? 1 : 0, sz = 1 - sx;
            for (int c = 0; c < len; c++) {
                int a = from + (c + turn) % len, ex = ns ? a : d == Direction.WEST ? ax : bx, ez = ns ? d == Direction.NORTH ? az : bz : a;
                if (a < from + 1 || a > from + len - 2) continue;
                // the wall may stand up to two blocks inside the plot; the tree in the last open column before it
                for (int in = -1; in < 2; in++) {
                    int x = ex - in * d.getStepX(), z = ez - in * d.getStepZ(), y = in < 0 ? l.y(x, z) : q.gy;
                    if (in < 0 && (y > q.gy + 1 || y < q.gy - 3)) continue;
                    if (look == null) {
                        look = new Look();
                        BuildingCatalogue.place(q.site(t, f.p.palette, f.p.targetBuildings), look);
                    }
                    if (!before(look, x, z, d, y, in) || !before(look, x + sx, z + sz, d, y, in) || !before(look, x - sx, z - sz, d, y, in)) continue;
                    double v = u(q.seed, 8);
                    Things.Tree k = tr == Tradition.COAST || tr == Tradition.DESERT ? v < 0.4 ? Things.Tree.FIG : v < 0.7 ? Things.Tree.ORANGE : Things.Tree.PEAR
                            : tr == Tradition.TROPICS || tr == Tradition.SAVANNA ? Things.Tree.ORANGE : v < 0.55 ? Things.Tree.PEAR : v < 0.8 ? Things.Tree.APPLE : Things.Tree.CHERRY;
                    int l0 = before(look, x - 2 * sx, z - 2 * sz, d, y, in) ? 2 : 1, h0 = before(look, x + 2 * sx, z + 2 * sz, d, y, in) ? 2 : 1;
                    // up to the eaves, and neither before nor close beside the windows of the floor above
                    int top = 3;
                    for (boolean on = true; on && top < 6; top += on ? 1 : 0)
                        for (int i = -l0 - 1; i <= h0 + 1; i++)
                            if (!look.free(x + i * sx, y + top, z + i * sz) || !look.get(x + i * sx - d.getStepX(), y + top, z + i * sz - d.getStepZ()).isSolidRender()) on = false;
                    KeptTree w = KeptTree.wall(x, y, z, k, ns, l0, h0, top, SettlementIndex.mix(seed, x, z), KeptTree.climate(x, z));
                    if (w == null) return;
                    for (int i = -l0; i <= h0; i++) l.take(x + i * sx, z + i * sz);
                    if (in < 0) l.o.set(x, y - 1, z, Things.s(Blocks.ROOTED_DIRT));
                    l.walls.add(w);
                    return;
                }
            }
        }
    }

    /**
     * Whether a bough may lie in this column: free from the ground to four blocks up, and behind it a wall without door,
     * window, shutter or lamp. {@code in}: how far inside the plot, -1 for the ground outside.
     */
    private boolean before(Look b, int x, int z, Direction out, int y, int in) {
        byte k = l.at(x, z);
        if (l.taken(x, z) || t.wy[t.i(x, z)] != Terrain.DRY) return false;
        if (in < 0 ? k != Layout.NONE && k != Layout.YARD && k != Layout.GARDEN || l.y(x, z) != y : k != Layout.PLOT || !b.get(x, y - 1, z).isSolidRender()) return false;
        for (int i = 0; i < 4; i++) {
            if (!b.free(x, y + i, z)) return false;
            BlockState s = b.get(x - out.getStepX(), y + i, z - out.getStepZ());
            if (i < 3 && (!s.isSolidRender() || s.getBlock() instanceof LeavesBlock)) return false;
        }
        return true;
    }
}
