package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Self-checking test (run its main; seeds, types) of the room animals have: every building that sets animals is drawn in every
 * shape, region style and direction, on level and sloping ground. Of each animal, grown up, neither the box around its eyes
 * in which the game looks for a wall ({@code Entity.isInWall}: 0.8 times its width) may touch a block that suffocates nor
 * its body anything it cannot walk through, for a creature that begins inside a wall walks on into it. It must stand in the
 * stall it was meant for, on something, inside the plot and in no other animal.
 */
public final class StallCheck {
    private record Beast(double x, double y, double z, String kind) {
        EntityType<?> type() {
            return BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(kind));
        }

        AABB body() {
            return type().getDimensions().makeBoundingBox(x, y, z);
        }

        /** The box in which the game looks for a wall. */
        AABB eyes() {
            float w = type().getWidth() * 0.8f;
            return AABB.ofSize(new net.minecraft.world.phys.Vec3(x, y + type().getDimensions().eyeHeight(), z), w, 1e-6, w);
        }
    }

    private static final class World extends BuildingCheck.World {
        final List<Beast> herd = new ArrayList<>();

        @Override
        public void spawnAnimal(double x, double y, double z, String kind) {
            herd.add(new Beast(x, y, z, kind));
        }

        /**
         * Whether a body stands in the stall of a cell: it covers the middle of a cell to which something thin can walk from there
         * in a few steps, without passing a fence, a gate or a wall. (The body touches nothing itself, so nothing is between.)
         */
        boolean reaches(int x, int y, int z, AABB body) {
            List<BlockPos> l = new ArrayList<>(List.of(new BlockPos(x, y, z)));
            for (int n = 0; n < l.size(); n++) {
                BlockPos p = l.get(n);
                if (body.contains(p.getX() + 0.5, body.minY + 0.1, p.getZ() + 0.5)) return true;
                for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    BlockPos q = p.relative(d);
                    if (q.distManhattan(l.getFirst()) <= 3 && !l.contains(q) && !touches(new AABB(q.getX() + 0.4, y, q.getZ() + 0.4, q.getX() + 0.6, y + 1, q.getZ() + 0.6), false)) l.add(q);
                }
            }
            return false;
        }

        boolean touches(AABB box, boolean walls) {
            for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY - 1, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                BlockState b = get(p.getX(), p.getY(), p.getZ());
                if (b.isAir() || walls && !b.isSuffocating(EmptyBlockGetter.INSTANCE, p)) continue;
                for (AABB s : b.getCollisionShape(EmptyBlockGetter.INSTANCE, p).toAabbs()) if (s.move(p).intersects(box)) return true;
            }
            return false;
        }
    }

    private static int GY(BuildingSite s, int[] cell) {
        return s.groundY() + cell[1];
    }

    /** What is wrong, by rule and type of building. */
    private static final Map<String, Map<String, Integer>> WRONG = new TreeMap<>();
    private static final Map<String, String> FIRST = new TreeMap<>();
    private static final Map<String, Integer> KINDS = new TreeMap<>();
    /** Buildings of a type, those of them with a horse or a donkey, animals that had to be smaller, and animals left out. */
    private static final Map<BuildingType, int[]> STABLES = new TreeMap<>();

    private static void wrong(String rule, BuildingType t, String id) {
        WRONG.computeIfAbsent(rule, k -> new TreeMap<>()).merge(t.name(), 1, Integer::sum);
        FIRST.putIfAbsent(rule + " " + t, id);
    }

    public static void main(String[] a) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.exit(run(a) ? 0 : 1);
    }

    public static boolean run(String[] a) {
        WarmthCheck.tags();
        com.github.xandergos.terraindiffusionmc.village.SiteClimate.setSource((i, j) -> null);
        int seeds = a.length > 0 ? Integer.parseInt(a[0]) : 4, drawn = 0, animals = 0, wide = 0, planted = 0, noticed = 0;
        List<String> less = new ArrayList<>();
        List<String> only = a.length > 1 ? List.of(a[1].split(",")) : List.of();
        for (BuildingType t : BuildingType.values()) {
            if (!only.isEmpty() && !only.contains(t.name())) continue;
            for (int v = 0; v < t.variants(); v++) for (Tradition tr : Tradition.values()) for (int i = 0; i < seeds; i++) {
                World w = new World();
                BuildingSite s = BuildingCheck.site(w, t, v, tr, i);
                BuildingCanvas c = new BuildingCanvas(s, w);
                BuildingCatalogue.prepare(s, w);
                BuildingCatalogue.design(t).build(s, c);
                drawn++;
                List<Beast> herd = w.herd.stream().filter(b -> !b.kind.endsWith("boat") && !b.kind.endsWith("raft")).toList();
                int[] n = STABLES.computeIfAbsent(t, k -> new int[4]);
                n[0]++;
                if (herd.stream().anyMatch(b -> b.type().getWidth() > 1)) n[1]++;
                n[2] += c.narrowed;
                n[3] += c.leftOut;
                if (c.narrowed + c.leftOut > 0 && less.size() < 12) less.add(t + ":" + v + ":" + tr + " i=" + i + " " + s.facing() + (s.joinBack() ? " B" : "") + (c.leftOut > 0 ? " left out" : " smaller") + " " + c.stands.stream().map(Arrays::toString).toList());
                // planted: a horse in the middle of the cell that a design names, as it stood until now
                if (t == BuildingType.STABLE) for (int[] q : c.stands) {
                    planted++;
                    if (w.touches(new Beast(s.worldX(q[0], q[2]) + 0.5, GY(s, q), s.worldZ(q[0], q[2]) + 0.5, "horse").eyes(), true)) noticed++;
                }
                for (Beast b : herd) {
                    String id = t + ":" + v + ":" + tr + " i=" + i + " " + s.facing() + (s.joinBack() ? " B" : "") + " " + b;
                    animals++;
                    if (b.type().getWidth() > 1) wide++;
                    KINDS.merge(b.kind, 1, Integer::sum);
                    AABB body = b.body().deflate(1e-7);
                    if (w.touches(b.eyes(), true)) wrong("1 suffocates", t, id);
                    if (w.touches(body, false)) wrong("2 stands in a block", t, id);
                    if (!w.touches(new AABB(b.x - 0.01, b.y - 0.6, b.z - 0.01, b.x + 0.01, b.y - 0.01, b.z + 0.01), false)) wrong("3 stands on nothing", t, id);
                    if (body.minX < s.minX() || body.minZ < s.minZ() || body.maxX > s.minX() + s.sizeX() || body.maxZ > s.minZ() + s.sizeZ()) wrong("4 reaches out of the plot", t, id);
                    if (b.type().getWidth() > 1) for (Beast o : herd) if (o != b && o.body().deflate(1e-7).intersects(body)) wrong("5 stands in another animal", t, id);
                    if (c.stands.stream().noneMatch(q -> w.reaches(s.worldX(q[0], q[2]), GY(s, q), s.worldZ(q[0], q[2]), body))) wrong("6 stands outside its stall", t, id);
                }
            }
        }
        System.out.println(drawn + " buildings, " + animals + " animals, " + wide + " of them wider than a block: " + KINDS);
        STABLES.forEach((t, n) -> { if (n[1] + n[2] + n[3] > 0) System.out.println("  " + t + ": " + n[1] + " of " + n[0] + " with a horse or a donkey; " + n[2] + " animals had to be smaller, " + n[3] + " left out"); });
        WRONG.forEach((r, m) -> System.out.println("FAULT " + r + ": " + m.values().stream().mapToInt(Integer::intValue).sum() + " " + m));
        FIRST.forEach((r, id) -> System.out.println("      " + r + ": " + id));
        less.forEach(q -> System.out.println("  no room for what was meant: " + q));
        if (planted > 0) System.out.println("(horses in the middle of their cell, as they stood before: " + noticed + " of " + planted + " would suffocate)");
        boolean ok = WRONG.isEmpty() && (planted == 0 || noticed > 0);
        System.out.println(ok ? "all right" : "wrong");
        return ok;
    }
}
