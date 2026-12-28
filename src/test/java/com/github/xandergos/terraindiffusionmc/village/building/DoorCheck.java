package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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

        /**
         * What stands right before or behind a leaf of a door, so that one cannot go through it: something that collides within a third of a block
         * of it and more than half a block over its sill, or at head height. Steps are none, but a bench with its back to the door is.
         */
        String shut(BlockPos p, BlockState door) {
            for (Direction d : new Direction[]{door.getValue(DoorBlock.FACING), door.getValue(DoorBlock.FACING).getOpposite()}) {
                net.minecraft.world.phys.AABB way = new net.minecraft.world.phys.AABB(0.2, 0.51, 0.2, 0.8, 1.8, 0.8).move(p).move(d.getStepX() * 0.45, 0, d.getStepZ() * 0.45);
                for (int up = 0; up < 2; up++) {
                    BlockPos q = p.relative(d).above(up);
                    BlockState b = get(q.getX(), q.getY(), q.getZ());
                    if (b.isAir() || b.getBlock() instanceof DoorBlock || b.getBlock() instanceof FenceGateBlock || b.getBlock() instanceof TrapDoorBlock) continue;
                    if (up == 0 && b.getBlock() instanceof net.minecraft.world.level.block.StairBlock && b.getValue(net.minecraft.world.level.block.StairBlock.HALF) == net.minecraft.world.level.block.state.properties.Half.BOTTOM
                            && b.getValue(net.minecraft.world.level.block.StairBlock.FACING) != d.getOpposite()) continue;   // the first step of a stair
                    for (net.minecraft.world.phys.AABB s : b.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, q).toAabbs())
                        if (s.move(q).intersects(way)) return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath();
                }
            }
            return null;
        }

        /** What somebody has put down in line with a front door, one step beyond the cell before it, where one could go straight on without it. Null: nothing. */
        String before(int x, int z) {
            for (Direction d : Direction.Plane.HORIZONTAL) for (int y = GY - 3; y <= GY + 3; y++) {
                if (!(get(x - d.getStepX(), y, z - d.getStepZ()).getBlock() instanceof DoorBlock) || !open(x, y, z) || !open(x + 2 * d.getStepX(), y, z + 2 * d.getStepZ())) continue;
                Block b = get(x + d.getStepX(), y, z + d.getStepZ()).getBlock();
                if (b == Blocks.BARREL || b == Blocks.HAY_BLOCK || b == Blocks.COMPOSTER || b == Blocks.CAULDRON || b == Blocks.WATER_CAULDRON || b == Blocks.DECORATED_POT)
                    return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
            }
            return null;
        }

        /** What stands on the very cell where one steps off before a door, steps not counted. Null: nothing. */
        String on(int x, int z) {
            BlockState b = get(x, GY, z);
            if (open(x, GY, z) || b.getBlock() instanceof net.minecraft.world.level.block.StairBlock || b.getBlock() instanceof net.minecraft.world.level.block.SlabBlock) return null;
            return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath();
        }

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
        int doors = 0, shut = 0, none = 0, houses = 0, shown = 0, leaves = 0, blocked = 0, before = 0;
        Map<String, Integer> by = new TreeMap<>(), things = new TreeMap<>();
        Map<String, String> first = new TreeMap<>();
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
                if (kind == 0 && new Look(new Frame(new Kit(b, new BuildingCanvas(b, w)))).repair > 0) for (var e : w.m.entrySet()) {
                    BlockState k = e.getValue();
                    if (!(k.getBlock() instanceof DoorBlock) || k.getValue(DoorBlock.HALF) != net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) continue;
                    leaves++;
                    String what = w.shut(BlockPos.of(e.getKey()), k);
                    if (what == null) continue;
                    blocked++;
                    things.merge(t + ":" + v + " " + what, 1, Integer::sum);
                    first.putIfAbsent(t + ":" + v + " " + what, k.getValue(DoorBlock.FACING) + " " + tr + " i=" + i + " " + b.facing() + " at " + BlockPos.of(e.getKey()).toShortString());
                }
                int front = 0;
                for (int[] d : BuildingCatalogue.doors(b)) {
                    if (d[2] != BuildingCatalogue.DOOR_FRONT) continue;
                    front++;
                    if (kind == 0) {
                        int x = b.worldX(d[0], d[1]), z = b.worldZ(d[0], d[1]);
                        String on = w.on(x, z), what = on != null ? on + " where one steps out of the front door" : w.before(x, z) == null ? null : w.before(x, z) + " in line with the front door";
                        if (what != null) { before++; things.merge(t + ":" + v + " " + what, 1, Integer::sum); first.putIfAbsent(t + ":" + v + " " + what, tr + " i=" + i + " " + b.facing() + " at " + d[0] + " " + d[1]); }
                    }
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
        System.out.println((blocked == 0 ? "ok    " : "FAULT ") + blocked + " of " + leaves + " leaves of doors have something standing right before them " + things);
        System.out.println((before == 0 ? "ok    " : "FAULT ") + before + " front doors have something on the cell before them, or a barrel or the like in line a step farther out");
        first.forEach((k, at) -> System.out.println("      " + k + ": " + at));
        return shut == 0 && blocked == 0 && before == 0;
    }
}
