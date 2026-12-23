package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/**
 * Whether somebody can walk out of every front door of every building to the edge of its plot, two blocks high and without a
 * jump of more than one, on flat ground and on ground that falls or rises in all directions. It draws far more houses than
 * {@link BuildingCheck}, which walks through every room: some designs are rare. Where a house stands across a yard and has no door to the
 * street, one of its other doors has to lead out. Arguments: types or - for all, seeds, land (0..8, - for all).
 */
public final class DoorCheck {
    private static final int GY = 64;

    /** Ground that leans to one side, or lies below the floor everywhere. */
    private static final class Land extends BuildingCheck.World {
        final int kind;

        Land(int kind) { this.kind = kind; }

        @Override int g(int x, int z) {
            if (site == null) return GY;
            double a = x - site.minX() - site.sizeX() / 2.0, b = z - site.minZ() - site.sizeZ() / 2.0;
            double h = switch (kind) {
                case 0 -> 0;
                case 1 -> a / 4;
                case 2 -> -a / 4;
                case 3 -> b / 4;
                case 4 -> -b / 4;
                case 5 -> -2.6 + b / 4;
                case 6 -> -2.6 - b / 4;
                case 7 -> 2 + a / 5;
                default -> -3;
            };
            return GY + Math.max(-4, Math.min(4, (int) Math.round(h)));
        }

        boolean open(int x, int y, int z) {
            BlockState s = get(x, y, z);
            return !s.blocksMotion() || s.getBlock() instanceof DoorBlock || s.getBlock() instanceof FenceGateBlock || s.getBlock() instanceof TrapDoorBlock;
        }

        /** The height somebody stands at in a column, coming from height y. */
        int feet(int x, int y, int z) {
            for (int e : new int[]{y, y + 1, y - 1}) if (!open(x, e - 1, z) && open(x, e, z) && open(x, e + 1, z)) return e;
            return Integer.MIN_VALUE;
        }

        boolean out(int x, int z) { return x < site.minX() || z < site.minZ() || x >= site.minX() + site.sizeX() || z >= site.minZ() + site.sizeZ(); }

        boolean leaves(int x0, int z0) {
            if (out(x0, z0)) return true;   // the gate of a light on natural ground lies in the lane itself
            int y0 = feet(x0, GY, z0);
            if (y0 == Integer.MIN_VALUE) return false;
            Set<Long> seen = new HashSet<>();
            ArrayDeque<int[]> next = new ArrayDeque<>();
            next.add(new int[]{x0, y0, z0});
            while (!next.isEmpty()) {
                int[] p = next.poll();
                if (!seen.add(BlockPos.asLong(p[0], p[1], p[2]))) continue;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    int x = p[0] + d.getStepX(), z = p[2] + d.getStepZ();
                    if (out(x, z)) return true;   // the plan of the village levels what lies round a plot
                    int y = feet(x, p[1], z);
                    if (y != Integer.MIN_VALUE) next.add(new int[]{x, y, z});
                }
            }
            return false;
        }
    }

    public static void main(String[] a) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        com.github.xandergos.terraindiffusionmc.village.SiteClimate.setSource((i, j) -> null);
        System.exit(run(a) ? 0 : 1);
    }

    public static boolean run(String[] a) {
        WarmthCheck.tags();
        String type = a.length > 0 && !a[0].equals("-") ? a[0] : "";
        int seeds = a.length > 1 ? Integer.parseInt(a[1]) : 6, only = a.length > 2 && !a[2].equals("-") ? Integer.parseInt(a[2]) : -1;
        int doors = 0, shut = 0, none = 0, houses = 0, shown = 0;
        Map<String, Integer> by = new TreeMap<>();
        for (BuildingType t : BuildingType.values()) {
            if (!type.isEmpty() && !List.of(type.split(",")).contains(t.name())) continue;
            for (int v = 0; v < t.variants(); v++) for (Tradition tr : Tradition.values()) for (int i = 0; i < seeds; i++) for (int kind = 0; kind < 9; kind++) {
                if (only >= 0 && kind != only) continue;
                BuildingSite b = BuildingCheck.site(new BuildingCheck.World(), t, v, tr, i);
                Land w = new Land(kind);
                w.site = b;
                for (int z = 0; z < b.plotDepth(); z++) for (int x = 0; x < b.width(); x++) b.terrainLocal()[z * b.width() + x] = (short) w.g(b.worldX(x, z), b.worldZ(x, z));
                BuildingCatalogue.place(b, w);
                houses++;
                int front = 0;
                for (int[] d : BuildingCatalogue.doors(b)) {
                    if (d[2] != BuildingCatalogue.DOOR_FRONT) continue;
                    front++;
                    if (w.leaves(b.worldX(d[0], d[1]), b.worldZ(d[0], d[1]))) continue;
                    shut++;
                    by.merge(t + ":" + v + ":" + tr, 1, Integer::sum);
                    if (shown++ < 12) System.out.println("      " + t + ":" + v + ":" + tr + " i=" + i + " land " + kind + ", door " + d[0] + "," + d[1]);
                }
                doors += front;
                if (front > 0 || !t.dwelling()) continue;
                // a house across a yard: one of its doors has to lead out all the same
                none++;
                boolean out = false;
                for (int[] d : BuildingCatalogue.doors(b)) out |= w.leaves(b.worldX(d[0], d[1]), b.worldZ(d[0], d[1]));
                if (out) continue;
                shut++;
                by.merge(t + ":" + v + ":" + tr + " yard", 1, Integer::sum);
                if (shown++ < 12) System.out.println("      " + t + ":" + v + ":" + tr + " i=" + i + " land " + kind + ", no door leads out of the yard");
            }
        }
        System.out.println((shut == 0 ? "ok    " : "FAULT ") + shut + " of " + doors + " front doors of " + houses + " buildings have no way to the edge of the plot " + by + "; dwellings without a front door: " + none);
        return shut == 0;
    }
}
