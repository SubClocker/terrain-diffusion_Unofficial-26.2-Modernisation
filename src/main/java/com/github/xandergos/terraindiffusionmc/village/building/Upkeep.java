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
 * What years without repair do to a building that has been drawn: plaster comes off and shows the bricks or the clay behind it,
 * planks are replaced one by one, windows are boarded up, shutters are lost, the roof is mended with boards and in the end has
 * holes, creepers grow on the damp side. It changes the skin only: walls stay walls (a hole in the roof opens the loft, never a
 * room), doors, floors and stairs are not touched, so a building can be done up again block by block.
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
        if (u.ruin) u.weeds();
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
        return t instanceof CrossCollisionBlock || t instanceof WallBlock || t instanceof DoorBlock || t instanceof StairBlock || t instanceof SlabBlock || Kit.full(b);
    }

    private boolean open(int x, int y, int z) { return x < 0 || z < 0 || x >= k.w || z >= k.d + k.garden || out.get(k.index(x, y, z)); }

    // ================================================================================================= walls

    private void skin() {
        BlockState bare = bare(), board = B((l.boardWood.equals("dark_oak") ? "spruce" : l.boardWood.equals("spruce") ? "oak" : l.boardWood) + "_planks");
        BlockState old = B("spruce_planks"), nailed = B(l.t == Tradition.STEPPE ? "oak_trapdoor" : l.frameWood.equals("bamboo") ? "jungle_trapdoor" : l.frameWood + "_trapdoor");
        boolean painted = l.boardWood.equals("spruce") && !Look.name(l.board).startsWith("spruce") && !Look.name(l.board).startsWith("stripped");
        String lime = Look.name(l.infill.at(0, 0, 0));
        double lost = ruin ? 0.55 : 0.18, shut = ruin ? 0.6 : 0.14, flake = ruin ? 0.42 : 0.11;
        for (int y = 0; y < k.top(); y++) for (int z = 0; z < k.d; z++) for (int x = 0; x < k.w; x++) {
            BlockState b = k.at(x, y, z);
            if (b.isAir()) continue;
            if (Kit.isShutter(b) && b.getValue(BlockStateProperties.OPEN) && open(x, y, z)) {
                if (k.h(x, foot(x, y, z, true), z) < lost) k.set(x, y, z, Frame.AIR);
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
                if (k.h(gx, foot(gx, y, gz, false) + 40, gz) < shut && (k.free(ox, y, oz) || Kit.isShutter(k.at(ox, y, oz)))) k.set(ox, y, oz, Kit.shutter(nailed, side));
                continue;
            }
            String n = Look.name(b);
            int wx = k.worldX(x, z), wy = k.s.groundY() + y, wz = k.worldZ(x, z);
            double p = Stonework.patch(wx, wy, wz, 3, 2, 61) / (0.5 + Stonework.hash(wx, wy, wz, 62)) * (y == 0 || y == 1 ? 0.6 : 1);
            if (n.equals(lime) || LIMED.contains(n)) { if (bare != null && p < flake) k.set(x, y, z, bare); }
            else if (n.endsWith("_planks")) {
                if (painted) { if (p < flake * 1.3) k.set(x, y, z, old); }
                else if (Stonework.hash(wx, wy, wz, 63) < (ruin ? 0.07 : 0.05)) k.set(x, y, z, board);
            }
            if (ruin && l.p.wet() > 0.25 && k.free(ox, y, oz)) creeper(x, y, z, side, ox, oz);
        }
    }

    private static final java.util.Set<String> LIMED = java.util.Set.of("smooth_quartz", "calcite", "white_terracotta", "pink_terracotta", "polished_diorite", "diorite");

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

    /** Grass and bushes grow up along the walls and through the paving, not before the doors. */
    private void weeds() {
        for (int x = 0; x < k.w; x++) for (int z = 0; z < k.d; z++) {
            if (!k.free(x, 0, z) || !k.free(x, 1, z) || !open(x, 0, z) || k.nearDoor(x, z)) continue;
            BlockState g = k.at(x, -1, z);
            double q = k.h(x, 5, z);
            if (g.isAir() && k.drawn(x, -1, z)) continue;   // a pit
            if (!g.isAir() && !Kit.full(g) || q > 0.55) continue;
            boolean dry = l.p.wet() < 0.12;
            if (!g.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)) k.set(x, -1, z, B(dry ? "coarse_dirt" : "grass_block"));
            k.set(x, 0, z, B(dry ? "dead_bush" : q < 0.08 ? "bush" : q < 0.16 ? "fern" : "short_grass"));
        }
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

    /** Mended with boards; in a ruin with holes over the loft, some rafters left across them. */
    private void roof() {
        if (l.turf || l.flat) return;
        Block slab = B("spruce_slab").getBlock(), stair = B("spruce_stairs").getBlock();
        boolean wood = Look.name(l.tile.slab().at(0, 0, 0)).equals("spruce_slab");
        if (wood) { slab = B("oak_slab").getBlock(); stair = B("oak_stairs").getBlock(); }
        for (int x = 0; x < k.w; x++) for (int z = 0; z < k.d; z++) {
            int t = k.roofTopY(x, z);
            if (t == Integer.MIN_VALUE) continue;
            BlockState b = k.at(x, t, z);
            boolean s = b.getBlock() instanceof StairBlock;
            if (!s && !(b.getBlock() instanceof SlabBlock) || !k.free(x, t + 1, z)) continue;
            int wx = k.worldX(x, z), wz = k.worldZ(x, z);
            double fray = 0.5 + Stonework.hash(wx, 0, wz, 81);
            if (ruin && hole(x, z) && Stonework.patch(wx, 0, wz, 3, 1, 83) < 0.3) {
                for (int y = k.roofUnderY(x, z) + 1; y <= t; y++) k.set(x, y, z, Frame.AIR);
                continue;
            }
            if (Stonework.patch(wx, 0, wz, 2, 1, 82) < (ruin ? 0.2 : 0.07) * fray) k.set(x, t, z, (s ? stair : slab).withPropertiesOf(b));
        }
    }

    /** Over an empty loft and away from the edges, so that nothing hangs and no room is opened. */
    private boolean hole(int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            int c = k.loft.get(x + i, z + j, Integer.MIN_VALUE), u = k.roofUnderY(x + i, z + j);
            if (c == Integer.MIN_VALUE || u == Integer.MAX_VALUE) return false;
            for (int y = c + 1; y <= u; y++) if (!k.free(x + i, y, z + j)) return false;
        }
        return true;
    }
}
