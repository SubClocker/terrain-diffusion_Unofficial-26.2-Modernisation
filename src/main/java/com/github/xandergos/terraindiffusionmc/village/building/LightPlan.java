package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;

/**
 * Which light is built where the coast wants one, and how its parts lie on the ground: the station with its tower on the spot that was
 * asked for, its front to the land and its back to the sea, and the landing on the sheltered side.
 *
 * <p>How high the lamp hangs is asked for: a light that is to be seen from far away stands high above the sea, a harbour light only
 * clears the roofs, and what the ground already gives the tower is spared.
 */
public final class LightPlan {
    private LightPlan() { }

    public enum Kind { HARBOUR, HEADLAND, ROCK, BEACON }

    /**
     * @param x       middle of the tower, and {@code z}
     * @param height  blocks from the ground there to the lamp
     * @param houseX  the most level spot for a house near by, and {@code houseZ}; the tower's own spot when there is none
     * @param landing whether boats can land at {@code landX, landZ}
     * @param lamp    0 white, 1 red, 2 green
     * @param wealth  0 to 1
     * @param stump   whether an older light stood here before
     */
    public record Ask(Kind kind, int x, int z, int height, int houseX, int houseZ, boolean landing, int landX, int landZ, int lamp, double wealth, boolean stump, long seed) { }

    /**
     * The sites of a light, the tower's first.
     *
     * @param ground walking level of the natural ground, below the water its bed
     * @param sea    Y of the topmost block of water
     */
    public static List<BuildingSite> sites(Ask a, Palette p, IntBinaryOperator ground, int sea) {
        List<BuildingSite> all = new ArrayList<>();
        int wealth = a.wealth < 0.3 ? 0 : a.wealth < 0.7 ? 1 : 2, deck = sea + 2, up = Math.max(4, a.height - 3);
        double q = k(a, 1), q2 = k(a, 2);
        switch (a.kind) {
            case ROCK -> all.add(on(BuildingType.ROCK_LIGHT, q < 0.5 ? 0 : 1, a.x, a.z, a.landing ? toward(a.landX - a.x, a.landZ - a.z) : land(ground, a.x, a.z), deck, up, wealth, a, p, ground));
            case BEACON -> all.add(on(BuildingType.BEACON, wealth > 1 || q < 0.3 ? 2 : q > (p.wooded() ? 0.7 : 0.88) ? 1 : 0, a.x, a.z, land(ground, a.x, a.z), ground.applyAsInt(a.x, a.z), up, wealth, a, p, ground));
            case HARBOUR -> {
                Direction in = land(ground, a.x, a.z), out = in.getOpposite();
                int x = a.x, z = a.z;
                for (int i = 0; i < 16 && ground.applyAsInt(x, z) > sea - 1; i++) { x += out.getStepX(); z += out.getStepZ(); }   // out to where a boat has water under it
                if (ground.applyAsInt(x, z) > sea + 1 || ground.applyAsInt(x, z) < sea - 14) { x = a.x; z = a.z; }
                all.add(on(BuildingType.HARBOUR_LIGHT, wealth == 0 ? 2 : wealth == 2 || q < 0.4 ? 0 : 1, x, z, in, deck, up + (a.lamp == 1 ? 100 : a.lamp == 2 ? 300 : 0), wealth, a, p, ground));
            }
            default -> all.add(station(a, up, wealth, q, q2, p, ground, sea));
        }
        if (a.landing && a.kind != Kind.HARBOUR && a.kind != Kind.ROCK) {
            Direction in = land(ground, a.landX, a.landZ), out = in.getOpposite();
            int x = a.landX, z = a.landZ;
            for (int i = 0; i < 10 && ground.applyAsInt(x, z) > sea; i++) { x += out.getStepX(); z += out.getStepZ(); }   // to the edge of the water
            BuildingType t = BuildingType.LANDING;
            int v = wealth == 0 || q2 < 0.35 ? 1 : 0, deep = t.depth(v) / 2 - 2;
            all.add(plot(t, v, x + out.getStepX() * deep, z + out.getStepZ() * deep, t.width(v) / 2, t.depth(v) / 2, in, deck, 0, wealth, a, p, ground));
        }
        return all;
    }

    /** On a headland: with a house for one family or two where the ground allows, alone where it does not. */
    private static BuildingSite station(Ask a, int up, int wealth, double q, double q2, Palette p, IntBinaryOperator ground, int sea) {
        int here = ground.applyAsInt(a.x, a.z), far = Math.max(Math.abs(a.houseX - a.x), Math.abs(a.houseZ - a.z));
        boolean cliff = here - sea > 13 && up < 16;
        Tradition t = p.tradition();
        int light = wealth == 2 && up >= 26 && p.rock() == Province.SOFT_SEDIMENT && t != Tradition.BOREAL && t != Tradition.NORTH_COAST && k(a, 9) < 0.45 ? up + 1000 : up;   // on soft ground a rich port sets an iron frame on legs
        if (far > 3 && !a.stump) {   // where an older light stood before, its stump takes the place of the house
            Direction in = toward(a.houseX - a.x, a.houseZ - a.z), side = Math.abs(a.houseX - a.x) > Math.abs(a.houseZ - a.z) ? a.houseZ > a.z ? Direction.SOUTH : Direction.NORTH : a.houseX > a.x ? Direction.EAST : Direction.WEST;
            int v = up < 9 ? 5 : wealth == 2 && q < 0.6 ? 1 : wealth == 0 && q < 0.25 && up < 13 ? 5 : q2 < 0.3 ? 2 : 0;
            BuildingSite best = null;
            int least = v == 5 ? 6 : 8;   // more than this under the house would be a quarry
            for (Direction d : new Direction[]{in, side}) {
                BuildingSite s = on(BuildingType.LIGHTHOUSE, v, a.x, a.z, d, ground.applyAsInt(a.houseX, a.houseZ), light, wealth, a, p, ground);
                int lo = 999, hi = -999, y = s.groundY();
                for (int x = 1; x < s.width() - 1; x++) for (int z = 0; z < 11; z++) { int g = s.terrain(x, z) + y; lo = Math.min(lo, g); hi = Math.max(hi, g); }
                if (lo > sea && hi - lo < least) { least = hi - lo; best = level(s, lo, hi); }
            }
            if (best != null) return best;
        }
        Direction in = land(ground, a.x, a.z);
        int v = a.stump ? 6 : cliff ? 4 : 3;
        BuildingSite s = on(BuildingType.LIGHTHOUSE, v, a.x, a.z, in, here, light, wealth, a, p, ground);
        int front = s.terrain(s.width() / 2, 0) + here;
        return level(s, front, front - 1);
    }

    /** The same with its ground level in the middle of what lies under its front part. */
    private static BuildingSite level(BuildingSite s, int lo, int hi) {
        return new BuildingSite(s.type(), s.variant(), s.minX(), s.minZ(), s.facing(), (lo + hi + 1) / 2, s.seed(), s.palette(), s.settlementSize(), s.waterSide(), s.terrainLocal(), 0, false, false, s.wealth(), s.repair()).light(s.light());
    }

    private static double k(Ask a, int i) { return Stonework.hash((int) a.seed, i, (int) (a.seed >>> 32), 77); }

    static Direction toward(int dx, int dz) { return Math.abs(dx) > Math.abs(dz) ? dx > 0 ? Direction.EAST : Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH; }

    /** The side where the land lies: where the ground is highest from eight to thirty blocks away. */
    private static Direction land(IntBinaryOperator ground, int x, int z) {
        Direction best = Direction.NORTH;
        double most = -1e9;
        for (Direction d : Frame.SIDES) {
            double sum = 0;
            for (int i = 8; i <= 32; i += 6) for (int o = -1; o <= 1; o++) sum += ground.applyAsInt(x + d.getStepX() * i + d.getStepZ() * o * i / 2, z + d.getStepZ() * i + d.getStepX() * o * i / 2);
            if (sum > most) { most = sum; best = d; }
        }
        return best;
    }

    /** A light whose lamp stands over the block (x, z), its front to {@code in}. */
    private static BuildingSite on(BuildingType t, int v, int x, int z, Direction in, int y, int light, int wealth, Ask a, Palette p, IntBinaryOperator ground) {
        BuildingSite flat = new BuildingSite(t, v, 0, 0, in, 0, a.seed, p, 25, (char) 0, new short[t.width(v) * t.depth(v)], 0, false, false, wealth, 2).light(light);
        int lx = t.width(v) / 2, lz = t.depth(v) / 2;
        for (int[] m : BuildingCatalogue.places(flat)) if (m[3] == BuildingCatalogue.PLACE_LIGHT) { lx = m[0]; lz = m[2]; }
        return plot(t, v, x, z, lx, lz, in, y, light, wealth, a, p, ground);
    }

    /** A plot whose cell (lx, lz) lies on the block (x, z). */
    private static BuildingSite plot(BuildingType t, int v, int x, int z, int lx, int lz, Direction in, int y, int light, int wealth, Ask a, Palette p, IntBinaryOperator ground) {
        short[] g = new short[t.width(v) * t.depth(v)];
        BuildingSite o = new BuildingSite(t, v, 0, 0, in, y, a.seed, p, 25, (char) 0, g, 0, false, false, wealth, 2).light(light);
        BuildingSite s = new BuildingSite(t, v, x - o.worldX(lx, lz), z - o.worldZ(lx, lz), in, y, a.seed, p, 25, (char) 0, g, 0, false, false, wealth, 2).light(light);
        for (int j = 0; j < t.depth(v); j++) for (int i = 0; i < t.width(v); i++) g[j * t.width(v) + i] = (short) ground.applyAsInt(s.worldX(i, j), s.worldZ(i, j));
        return s;
    }
}
