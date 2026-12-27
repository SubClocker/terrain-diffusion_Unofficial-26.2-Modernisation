package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.BitSet;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;

/**
 * What years without repair do to a building that has been drawn. A neglected one has lost tiles, so that the boards under them show,
 * a shutter and the plaster at one corner, and weeds grow along its walls. In a ruin part of the roof has come down: bare beams, a
 * crumbled wall top, a broken chimney, no door, rubble and bushes on the floor. Below the eaves only the skin, doors and windows
 * change; walls, floors and stairs stay where they are, so a building can be done up again block by block.
 */
final class Upkeep {
    private final Kit k;
    private final Look l;
    private final boolean ruin;
    private final BitSet out;

    private Upkeep(Shell sh) {
        this.k = sh.k;
        this.l = sh.l;
        this.ruin = l.repair == 0;
        this.out = outside(k);
    }

    /** Nothing to do in a kept building. */
    static void run(Shell sh) {
        if (sh.l.repair >= 2) return;
        Upkeep u = new Upkeep(sh);
        u.skin();
        u.roof();
        u.weeds();
        if (u.ruin) { u.collapse(); u.pots(); }
    }

    // ================================================================================================= outside

    /** The open cells of a plot that air reaches from its edge, at {@link Kit#index}; windows, bars, doors and fences keep it out. */
    static BitSet outside(Kit k) {
        int w = k.w, d = k.d + k.garden, top = k.top() + 2, n = 0;
        BitSet seen = new BitSet();
        int[] q = new int[1024];
        for (int y = 0; y < top; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            if (y < top - 1 && x > 0 && z > 0 && x < w - 1 && z < d - 1 || closed(k.at(x, y, z))) continue;
            int i = k.index(x, y, z);
            if (seen.get(i)) continue;
            seen.set(i);
            if (n == q.length) q = java.util.Arrays.copyOf(q, 2 * n);
            q[n++] = (y * d + z) * w + x;
        }
        while (n > 0) {
            int c = q[--n], x = c % w, z = c / w % d, y = c / w / d;
            for (Direction s : Direction.values()) {
                int xx = x + s.getStepX(), yy = y + s.getStepY(), zz = z + s.getStepZ();
                if (xx < 0 || yy < 0 || zz < 0 || xx >= w || yy >= top || zz >= d) continue;
                int i = k.index(xx, yy, zz);
                if (seen.get(i) || closed(k.at(xx, yy, zz))) continue;
                seen.set(i);
                if (n == q.length) q = java.util.Arrays.copyOf(q, 2 * n);
                q[n++] = (yy * d + zz) * w + xx;
            }
        }
        return seen;
    }

    private static boolean closed(BlockState b) {
        if (b.isAir()) return false;
        Block t = b.getBlock();
        return t instanceof CrossCollisionBlock || t instanceof WallBlock || t instanceof DoorBlock || t instanceof StairBlock || t instanceof SlabBlock || Kit.isShutter(b) && !b.getValue(BlockStateProperties.OPEN) || Kit.full(b);
    }

    private boolean open(int x, int y, int z) { return x < 0 || z < 0 || x >= k.w || z >= k.d + k.garden || out.get(k.index(x, y, z)); }

    // ================================================================================================= walls

    private void skin() {
        BlockState bare = bare(), board = B((l.boardWood.equals("dark_oak") ? "spruce" : l.boardWood.equals("spruce") ? "oak" : l.boardWood) + "_planks");
        BlockState old = B("spruce_planks"), nailed = B(l.t == Tradition.STEPPE ? "oak_trapdoor" : l.frameWood.equals("bamboo") ? "jungle_trapdoor" : l.frameWood + "_trapdoor");
        boolean painted = l.boardWood.equals("spruce") && !Look.name(l.board).startsWith("spruce") && !Look.name(l.board).startsWith("stripped");
        String lime = Look.name(l.infill.at(0, 0, 0));
        double lost = ruin ? 0.55 : 0.24, shut = ruin ? 0.35 : 0.14, flake = ruin ? 0.42 : 0.08;
        int kx = k.roll(162) < 0.5 ? 1 : k.w - 2, kz = k.roll(163) < 0.7 ? k.s.type().frontWall : k.d - 2;   // the corner the gutter drips on
        for (int y = 0; y < k.top(); y++) for (int z = 0; z < k.d; z++) for (int x = 0; x < k.w; x++) {
            BlockState b = k.at(x, y, z);
            if (b.isAir()) continue;
            if (Kit.isShutter(b) && b.getValue(BlockStateProperties.OPEN) && open(x, y, z)) {
                boolean trough = false;   // the side of a trough stays while there is water in it
                for (Direction s : Frame.SIDES) trough |= !k.at(x + s.getStepX(), y, z + s.getStepZ()).getFluidState().isEmpty();
                if (!trough && k.h(x, foot(x, y, z, true), z) < lost) k.set(x, y, z, Frame.AIR);
                continue;
            }
            boolean glass = b.getBlock() instanceof IronBarsBlock, full = !glass && Kit.full(b);
            if (!glass && !full) continue;
            Direction side = null;
            for (Direction s : Frame.SIDES) if (open(x + s.getStepX(), y, z + s.getStepZ())) { side = s; break; }
            if (side == null) continue;
            int ox = x + side.getStepX(), oz = z + side.getStepZ();
            if (glass) {
                Direction along = side.getClockWise();
                int gx = x, gz = z;   // the whole window is boarded or none of it
                while (k.at(gx + along.getStepX(), y, gz + along.getStepZ()).getBlock() instanceof IronBarsBlock) { gx += along.getStepX(); gz += along.getStepZ(); }
                if (k.h(gx, foot(gx, y, gz, false) + 40, gz) < shut && !gallery(ox, y, oz) && (k.free(ox, y, oz) || Kit.isShutter(k.at(ox, y, oz)))) k.set(ox, y, oz, Kit.shutter(nailed, side));
                else if (ruin && k.h(gx, foot(gx, y, gz, false) + 20, gz) < 0.45) k.set(x, y, z, Frame.AIR);   // broken
                continue;
            }
            String n = Look.name(b);
            int wx = k.worldX(x, z), wy = k.s.groundY() + y, wz = k.worldZ(x, z);
            double p = Stonework.patch(wx, wy, wz, 3, 2, 61) / (0.5 + Stonework.hash(wx, wy, wz, 62)) * (y == 0 || y == 1 ? 0.6 : 1);
            int far = Math.abs(x - kx) + Math.abs(z - kz);
            if (far < 5) p *= 0.12 + 0.17 * far;
            if (n.equals(lime) || LIMED.contains(n)) { if (bare != null && p < flake) k.set(x, y, z, bare); }
            else if (n.endsWith("_planks")) {
                if (painted) { if (p < flake * 1.3) k.set(x, y, z, old); }
                else if (Stonework.hash(wx, wy, wz, 63) < (ruin ? 0.07 : 0.05)) k.set(x, y, z, board);
            }
            if (ruin && l.p.wet() > 0.25 && k.free(ox, y, oz)) creeper(x, y, z, side, ox, oz);
        }
    }

    private static final java.util.Set<String> LIMED = java.util.Set.of("smooth_quartz", "quartz_bricks", "calcite", "white_terracotta", "pink_terracotta", "polished_diorite", "diorite");

    /** What shows where the plaster has come off; null where there is none. */
    private BlockState bare() {
        return switch (l.t) {
            case STEPPE -> B("packed_mud");
            case DESERT -> B(Look.name(l.infill.at(0, 0, 0)).contains("sandstone") ? "cut_sandstone" : "mud_bricks");
            case SAVANNA -> B("mud_bricks");
            case TROPICS, HIGHLAND, BOREAL, NORTH_COAST -> null;
            case WET_HILLS -> l.p.rubble();
            default -> l.above == Look.Wall.BRICK ? B("granite") : B("mud_bricks");
        };
    }

    /** Grass grows up along the walls and through the paving, in a ruin bushes too, not before the doors. */
    private void weeds() {
        for (int x = 0; x < k.w; x++) for (int z = 0; z < k.d; z++) {
            if (!k.free(x, 0, z) || !k.free(x, 1, z) || !open(x, 0, z) || k.nearDoor(x, z)) continue;
            BlockState g = k.at(x, -1, z);
            double q = k.h(x, 5, z);
            if (g.isAir() && k.drawn(x, -1, z)) continue;   // a pit
            if (!g.isAir() && !Kit.full(g) || q > (ruin ? 0.55 : 0.24)) continue;
            boolean dry = l.p.wet() < 0.12;
            if (!g.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)) k.set(x, -1, z, B(dry ? "coarse_dirt" : "grass_block"));
            k.set(x, 0, z, B(dry ? "dead_bush" : ruin && q < 0.08 ? "bush" : q < 0.16 ? "fern" : "short_grass"));
        }
    }

    /** Whether people walk past a window: a gallery, a landing or outer steps lie under it. */
    private boolean gallery(int x, int y, int z) {
        for (int q = y - 1; q >= Math.max(0, y - 3); q--) if (!k.free(x, q, z) && !Kit.isShutter(k.at(x, q, z))) return true;
        return false;
    }

    /** Lowest row of a run of shutters or panes one above the other. */
    private int foot(int x, int y, int z, boolean shutter) {
        while (y > 0 && (shutter ? Kit.isShutter(k.at(x, y - 1, z)) : k.at(x, y - 1, z).getBlock() instanceof IronBarsBlock)) y--;
        return y;
    }

    /** Creepers in broad patches on the shaded and the weather side. */
    private void creeper(int x, int y, int z, Direction side, int ox, int oz) {
        Direction w = k.world(side), shade = l.p.south() ? Direction.SOUTH : Direction.NORTH;
        double q = w == shade ? 0.34 : w == shade.getOpposite() ? 0 : 0.16;
        if (Stonework.patch(k.worldX(x, z), 0, k.worldZ(x, z), 3, 1, 71) > q * l.p.wet() || y > 1 + 5 * k.h(x, 3, z)) return;
        if (y == 0 && k.nearDoor(ox, oz)) return;
        k.set(ox, y, oz, B("vine").trySetValue(switch (side) {
            case NORTH -> BlockStateProperties.SOUTH;
            case SOUTH -> BlockStateProperties.NORTH;
            case EAST -> BlockStateProperties.WEST;
            default -> BlockStateProperties.EAST;
        }, true));
    }

    // ================================================================================================= roof

    /** Tiles have slipped in patches and show the boards under them. */
    private void roof() {
        if (l.turf || l.flat) return;
        Block slab = B("spruce_slab").getBlock(), stair = B("spruce_stairs").getBlock();
        boolean wood = Look.name(l.tile.slab().at(0, 0, 0)).equals("spruce_slab");
        if (wood) { slab = B("dark_oak_slab").getBlock(); stair = B("dark_oak_stairs").getBlock(); }   // a shade darker, damp where shingles are gone
        for (int x = 0; x < k.w; x++) for (int z = 0; z < k.d; z++) {
            int t = k.roofTopY(x, z);
            if (t == Integer.MIN_VALUE) continue;
            BlockState b = k.at(x, t, z);
            boolean s = b.getBlock() instanceof StairBlock;
            if (!s && !(b.getBlock() instanceof SlabBlock) || !k.free(x, t + 1, z)) continue;
            int wx = k.worldX(x, z), wz = k.worldZ(x, z);
            double fray = 0.5 + Stonework.hash(wx, 0, wz, 81);
            if (Stonework.patch(wx, 0, wz, 3, 1, 82) < (ruin ? 0.36 : 0.19) * fray) k.set(x, t, z, (s ? stair : slab).withPropertiesOf(b));
        }
    }

    // ================================================================================================= what has fallen

    /**
     * Over one part of the house, nearly half of it, the roof has come down with the boards under it. Every third rafter and beam still
     * spans the gap, some broken off; the walls there have lost their tops; the chimney ends where the roof was. Rubble and what
     * grows on it lie on the floor below. What has lost its hold falls too.
     */
    private void collapse() {
        int w = k.w, d = k.d, x0 = w, x1 = -1, z0 = d, z1 = -1, n = 0;
        int[][] top = new int[w][d];
        int[] all = new int[w * d];
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            int t = k.roofTopY(x, z);
            if (l.flat) { t = highest(x, z); if (t < 3 || !Kit.full(k.at(x, t, z))) t = Integer.MIN_VALUE; }
            top[x][z] = t;
            if (t == Integer.MIN_VALUE) continue;
            all[n++] = t;
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
        }
        doors();
        if (x1 < x0 + 4 || z1 < z0 + 4) { settle(); return; }
        java.util.Arrays.sort(all, 0, n);
        int limit = all[n / 2] + 4, sx = 0, sz = 0;   // a tower stands longer than the nave beside it
        for (int x = x0; x < x1; x++) for (int z = z0; z < z1; z++) {
            if (top[x][z] == Integer.MIN_VALUE || top[x + 1][z] == Integer.MIN_VALUE || top[x][z + 1] == Integer.MIN_VALUE) continue;
            sx += Math.abs(top[x + 1][z] - top[x][z]);
            sz += Math.abs(top[x][z + 1] - top[x][z]);
        }
        Direction.Axis fall = sx > sz ? Direction.Axis.X : Direction.Axis.Z;   // the way the rafters run
        double cx = x0 + (k.roll(160) < 0.5 ? 0.24 : 0.76) * (x1 - x0), cz = z0 + (k.roll(161) < 0.65 ? 0.26 : 0.74) * (z1 - z0), a = 0.44 * (x1 - x0) + 0.5, b = 0.46 * (z1 - z0) + 0.5;
        int first = (int) (3 * k.roll(164));
        BlockState beam = Frame.log(l.post, fall);
        java.util.List<int[]> floors = new java.util.ArrayList<>();
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            int t = top[x][z];
            if (t == Integer.MIN_VALUE || t > limit || stack(x, z)) continue;
            double q = Math.pow((x - cx) / a, 2) + Math.pow((z - cz) / b, 2), h = Stonework.patch(k.worldX(x, z), 0, k.worldZ(x, z), 3, 1, 84);
            if (q > 0.7 + 0.6 * h) continue;
            // the lowest row that goes: the ceiling over a room, a part of a wall's top, all of the eaves
            int c = k.loft.get(x, z, Integer.MIN_VALUE), high = highest(x, z);
            boolean room = c != Integer.MIN_VALUE;
            if (!room) {
                int under = l.flat ? t - 1 : k.roofUnderY(x, z);
                if (under == Integer.MIN_VALUE || under > t) under = t - 1;   // a roof of slabs laid by hand, or one whose underside nobody noted
                int y = under;
                while (y > 1 && !k.free(x, y, z)) y--;
                room = l.flat && y > 1 && y >= t - 3;
                int lost = 1 + (int) (h * h * 7 + 1.6 * k.h(x, 7, z));
                c = y == under || room ? y + 1 : Math.max(Math.max(y + 1, 2), under + 1 - lost);
                if (y == under && !l.flat) c = under + 1;
                // over an upper floor two rows of the wall stay: who climbs about in the ruin does not walk off its edge
                for (Direction s : Frame.SIDES) {
                    int over = k.loft.get(x + s.getStepX(), z + s.getStepZ(), Integer.MIN_VALUE), f = over - 1;
                    if (over == Integer.MIN_VALUE) continue;
                    while (f > 0 && k.free(x + s.getStepX(), f, z + s.getStepZ())) f--;
                    if (f > 1) c = Math.max(c, f + 3);
                }
            }
            boolean rafter = Math.floorMod((fall == Direction.Axis.X ? z : x) - first, 3) == 0 && !(q < 0.3 && k.h(fall == Direction.Axis.X ? 0 : x, 8, fall == Direction.Axis.X ? z : 0) < 0.6);
            for (int y = Math.max(0, c); y <= high; y++) if (!k.free(x, y, z)) k.set(x, y, z, Frame.AIR);
            if (rafter && room) k.set(x, c, z, beam);
            if (rafter && !l.flat && !l.turf && t > c) k.set(x, t, z, beam);
            k.fallen = Math.min(k.fallen, c);
            if (room) floors.add(new int[]{x, c, z});
        }
        for (int[] s : k.stacks) {
            int t = top[s[0]][s[1]], c = k.loft.get(s[0], s[1], t);
            if (t == Integer.MIN_VALUE) continue;   // no roof noted round this flue: it stays
            boolean bare = Math.pow((s[0] - cx) / a, 2) + Math.pow((s[1] - cz) / b, 2) < 1;
            for (int y = bare && c != Integer.MIN_VALUE ? Math.min(c + 2, t) : t + 1; y <= k.top(); y++) if (!k.free(s[0], y, s[1])) k.set(s[0], y, s[1], Frame.AIR);
        }
        k.apart(170, () -> rubble(floors));
        settle();
    }

    private int highest(int x, int z) {
        int y = k.top();
        while (y > -1 && k.free(x, y, z)) y--;
        return y;
    }

    private boolean stack(int x, int z) {
        for (int[] s : k.stacks) if (s[0] == x && s[1] == z) return true;
        return false;
    }

    private final java.util.List<int[]> gaps = new java.util.ArrayList<>();

    /** The front door is gone, others hang or lie about. */
    private void doors() {
        boolean front = true;
        for (int y = 0; y < k.top(); y++) for (int z = 0; z < k.d; z++) for (int x = 0; x < k.w; x++) {
            BlockState b = k.at(x, y, z);
            if (!(b.getBlock() instanceof DoorBlock) || b.getValue(DoorBlock.HALF) != net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) continue;
            if (front || k.h(x, y + 9, z) < 0.45) { gaps.add(new int[]{x, y, z}); for (int i = 0; i < 2; i++) k.set(x, y + i, z, Frame.AIR); }
            front = false;
        }
    }

    /** Stones, tiles and boards on the floor under the hole, and what grows between them. */
    private void rubble(java.util.List<int[]> floors) {
        BlockState stone = l.p.rubbleSlab(), tile = l.flat || l.turf ? stone : l.tile.slab().at(0, 0, 0);
        boolean dry = l.p.wet() < 0.12;
        for (int[] f : floors) {
            int x = f[0], z = f[2], y = f[1] - 1;
            while (y > 0 && k.free(x, y - 1, z)) y--;
            if (y < 0 || !k.free(x, y, z) || !Kit.full(k.at(x, y - 1, z)) || doorway(x, y, z)) continue;
            double q = k.h(x, 11, z);
            int walls = 0;
            for (Direction s : Frame.SIDES) if (Kit.full(k.at(x + s.getStepX(), y, z + s.getStepZ()))) walls++;
            if (walls > 1 && q < 0.8) { k.set(x, y, z, l.p.rubble()); if (q < 0.4) k.set(x, y + 1, z, Kit.bottom(stone)); }
            else if (q < 0.22) k.set(x, y, z, Kit.bottom(stone));
            else if (q < 0.34) k.set(x, y, z, Kit.bottom(tile));
            else if (q < 0.42) k.set(x, y, z, Kit.bottom(l.boardSlab));
            else if (q < 0.62) { k.set(x, y - 1, z, B(dry ? "coarse_dirt" : "moss_block")); k.set(x, y, z, B(dry ? "dead_bush" : q < 0.49 ? "bush" : q < 0.53 ? "fern" : "short_grass")); }
            else if (q < 0.72 && !dry) k.set(x, y, z, B("moss_carpet"));
        }
    }

    /** Whether a door, or the gap of one, stands within a step of the cell: no heap there, nobody could climb it under the lintel. */
    private boolean doorway(int x, int y, int z) {
        if (k.nearDoor(x, z)) return true;
        for (int[] g : gaps) if (Math.abs(g[0] - x) <= 1 && Math.abs(g[2] - z) <= 1 && Math.abs(g[1] - y) <= 1) return true;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) if (k.at(x + dx, y + dy, z + dz).getBlock() instanceof DoorBlock) return true;
        return false;
    }

    /** Everything that no longer hangs together with the ground, or has lost what it was fixed to, comes down. */
    private void settle() {
        int w = k.w, d = k.d + k.garden, top = k.top() + 1;
        for (int round = 0; round < 6; round++) {
            BitSet held = new BitSet();
            java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
            for (int y = -1; y <= 0; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (!k.free(x, y, z)) { held.set(k.index(x, y, z)); q.add(new int[]{x, y, z}); }
            while (!q.isEmpty()) {
                int[] c = q.poll();
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    int x = c[0] + dx, y = c[1] + dy, z = c[2] + dz;
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 2 || x < 0 || z < 0 || x >= w || z >= d || y < 0 || y > top || k.free(x, y, z)) continue;
                    int i = k.index(x, y, z);
                    if (held.get(i) || Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 2 && (thin(k.at(x, y, z)) || thin(k.at(c[0], c[1], c[2])))) continue;
                    held.set(i);
                    q.add(new int[]{x, y, z});
                }
            }
            int gone = 0;
            for (int y = 1; y <= top; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                if (k.free(x, y, z) || held.get(k.index(x, y, z)) && !loose(k.at(x, y, z), x, y, z)) continue;
                if (Kit.full(k.at(x, y, z)) || k.at(x, y, z).getBlock() instanceof net.minecraft.world.level.block.StairBlock) k.fallen = Math.min(k.fallen, y);
                k.set(x, y, z, Frame.AIR);
                gone++;
            }
            if (gone == 0) return;
        }
    }

    /** Nobody tends flowers where the roof has gone: no pot is left on such a floor, nor beside it. */
    private void pots() {
        for (int y = 0; y < 3; y++) for (int z = 0; z < k.d; z++) for (int x = 0; x < k.w; x++) {
            if (!(k.at(x, y, z).getBlock() instanceof net.minecraft.world.level.block.FlowerPotBlock) || k.at(x, y - 1, z).getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock) continue;
            boolean open = sky(x, y, z);
            for (Direction s : Frame.SIDES) open |= k.free(x + s.getStepX(), y, z + s.getStepZ()) && sky(x + s.getStepX(), y, z + s.getStepZ());
            if (open) k.set(x, y, z, Frame.AIR);
        }
    }

    private boolean sky(int x, int y, int z) {
        for (int q = y + 1; q <= k.top() + 1; q++) if (k.at(x, q, z).blocksMotion()) return false;
        return true;
    }

    /** Fences, walls, panes, chains and lanterns: what touches them only along an edge neither carries them nor is carried. */
    private static boolean thin(BlockState s) {
        Block b = s.getBlock();
        return b instanceof net.minecraft.world.level.block.FenceBlock || b instanceof net.minecraft.world.level.block.WallBlock || b instanceof net.minecraft.world.level.block.IronBarsBlock || b instanceof net.minecraft.world.level.block.LanternBlock || Look.name(s).endsWith("chain");
    }

    /** Whether something fixed to a wall, a ceiling or a floor has lost it. */
    private boolean loose(BlockState b, int x, int y, int z) {
        Block t = b.getBlock();
        if (t instanceof net.minecraft.world.level.block.BellBlock && b.getValue(BlockStateProperties.BELL_ATTACHMENT) == net.minecraft.world.level.block.state.properties.BellAttachType.CEILING) return k.free(x, y + 1, z);
        if (t instanceof net.minecraft.world.level.block.LanternBlock) return k.free(x, b.getValue(BlockStateProperties.HANGING) ? y + 1 : y - 1, z);
        if (t instanceof net.minecraft.world.level.block.WallTorchBlock || t instanceof LadderBlock || t instanceof net.minecraft.world.level.block.WallBannerBlock || t instanceof net.minecraft.world.level.block.TripWireHookBlock || t instanceof net.minecraft.world.level.block.WallSignBlock) {
            Direction back = b.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
            return x + back.getStepX() >= 0 && z + back.getStepZ() >= 0 && x + back.getStepX() < k.w && k.free(x + back.getStepX(), y, z + back.getStepZ());
        }
        if (t instanceof net.minecraft.world.level.block.CarpetBlock || t instanceof net.minecraft.world.level.block.FlowerPotBlock || t instanceof net.minecraft.world.level.block.CandleBlock || t instanceof net.minecraft.world.level.block.PressurePlateBlock || t instanceof net.minecraft.world.level.block.VegetationBlock) return k.free(x, y - 1, z);
        return k.unheld(x, y, z);
    }
}
