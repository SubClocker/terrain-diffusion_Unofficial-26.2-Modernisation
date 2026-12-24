package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.client.surf.ShoreVoices;
import com.github.xandergos.terraindiffusionmc.client.surf.SurfSound;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * The edge of still water beside the player where no surf is drawn: lakes, ponds, harbours, the sea with the surf switched
 * off, the bank of a river that runs calmly, and the side of a boat. The columns within {@link #R} blocks are looked at once a second, a few each tick. How high
 * the ripples are there follows from the wind and the free water it blows over (effective fetch as Saville 1954 took it:
 * rays about the wind, weighed by the cosine), at the sea from its waves and how open the shore is to them; a current adds
 * the ripples it makes at every stone and root of the bank.
 */
final class ShoreEdges {
    static final int R = 13;
    private static final int SIDE = 2 * R + 1, ROUND = 20, STEP = 3, FAR = 96;
    /** Free water behind a ray that found no other shore (m), as for the lakes' own sound. */
    private static final float OPEN = 5000f;
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static final float[] UV = new float[3];

    /** A river faster than this (m/s) drowns its own ripples ({@link NatureGroup#RIVER}). */
    private static final float CALM = 1.3f;
    /** From here (m/s) on the water flows: a river, not a lake. */
    private static final float FLOWS = 0.05f;
    private static final RiverWater.Flow FLOW = new RiverWater.Flow();

    /** A block of the edge: its middle, the way from the water to the land, what the land is made of, the current there. */
    private record Bit(double x, double y, double z, int nx, int nz, int ground, float current) {
    }

    /** Height (m) of the ripples of a current of 1 m/s at its bank: half the height its speed could lift the water (v2 / 2g). */
    private static final double RIPPLES = 0.026;

    private List<Bit> found = new ArrayList<>(), working = new ArrayList<>();
    private int next, ox, oz;
    private double hs;
    private AbstractBoat boat;
    final int[] ground = {0, 0};
    /** What the edge's sounds are multiplied by: more than 1 only at the bank of a river ({@link NatureMix#bank}). */
    float louder = 1f;
    private final ShoreVoices.Ripples ripples = new ShoreVoices.Ripples(System.nanoTime());

    void clear() {
        found.clear();
        working.clear();
        next = 0;
        boat = null;
        louder = 1f;
    }

    /** What a shore of this block sounds like. */
    static int ground(BlockState s) {
        if (s.is(BlockTags.SNOW) || s.is(BlockTags.ICE)) return ShoreVoices.SNOW;
        if (s.is(Blocks.GRAVEL) || s.is(Blocks.SUSPICIOUS_GRAVEL)) return ShoreVoices.PEBBLES;
        if (s.is(BlockTags.SAND) || s.is(BlockTags.DIRT) || s.is(Blocks.CLAY) || s.is(BlockTags.LEAVES) || !s.blocksMotion()) return ShoreVoices.SAND;
        return ShoreVoices.ROCK;
    }

    /** The ground under the water's edge of the drawn surf at a place. */
    static int groundAt(ClientLevel level, double x, double y, double z) {
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        if (!level.hasChunk(bx >> 4, bz >> 4)) return ShoreVoices.SAND;
        BlockState s = level.getBlockState(POS.set(bx, by, bz));
        for (int k = 1; k < 5 && !s.blocksMotion(); k++) s = level.getBlockState(POS.set(bx, by - k, bz));
        return ground(s);
    }

    /** A tick: the edges on the left and on the right of the ear, none where there is no still water. */
    List<SurfSound.Edge> tick(ClientLevel level, double ex, double ey, double ez) {
        if (next == 0) {
            ox = (int) Math.floor(ex) - R;
            oz = (int) Math.floor(ez) - R;
            working = new ArrayList<>();
        }
        int all = SIDE * SIDE, until = Math.min(all, next + all / ROUND + 1);
        for (; next < until; next++) look(level, ox + next % SIDE, oz + next / SIDE, ey);
        if (next >= all) {
            next = 0;
            found = working;
            List<AbstractBoat> boats = level.getEntitiesOfClass(AbstractBoat.class, new AABB(ex - 8, ey - 5, ez - 8, ex + 8, ey + 3, ez + 8), AbstractBoat::isInWater);
            boat = null;
            for (AbstractBoat b : boats) if (boat == null || b.distanceToSqr(ex, ey, ez) < boat.distanceToSqr(ex, ey, ez)) boat = b;
            Bit b = nearest(ex, ez);
            if (b != null) hs = Math.hypot(height(level, b.x - 0.6 * b.nx, b.y, b.z - 0.6 * b.nz, -b.nx, -b.nz), RIPPLES * b.current * b.current);
            else if (boat != null) hs = height(level, boat.getX(), boat.getY(), boat.getZ(), 0, 0);
        }
        List<SurfSound.Edge> edges = new ArrayList<>(2);
        double flowing = 0, whole = 0;
        Bit first = nearest(ex, ez);
        if (first != null) {
            double[] sum = new double[8];
            double[][] kinds = new double[2][4];
            for (Bit b : found) {
                double dx = b.x - ex, dz = b.z - ez, q = SurfSound.edge(dx * dx + dz * dz + (b.y - ey) * (b.y - ey));
                if (q <= 0) continue;
                int side = first.nx * dz - first.nz * dx < 0 ? 0 : 1;
                whole += q;
                if (b.current >= FLOWS) flowing += q;
                sum[4 * side] += q;
                sum[4 * side + 1] += q * b.x;
                sum[4 * side + 2] += q * b.y;
                sum[4 * side + 3] += q * b.z;
                kinds[side][b.ground] += q;
            }
            for (int side = 0; side < 2; side++) {
                double q = sum[4 * side];
                if (q < 1e-3) continue;
                int g = 0;
                for (int k = 1; k < 4; k++) if (kinds[side][k] > kinds[side][g]) g = k;
                ground[edges.size()] = g;
                edges.add(ripples.step(side, sum[4 * side + 1] / q, sum[4 * side + 2] / q, sum[4 * side + 3] / q, hs, q));
            }
        }
        // a boat close by: the water slaps against its side
        if (boat != null && boat.isAlive() && boat.isInWater()) {
            double q = 2.5 * SurfSound.edge(boat.distanceToSqr(ex, ey, ez));
            int slot = edges.size() < 2 ? edges.size() : edges.get(0).near() < edges.get(1).near() ? 0 : 1;
            if (q > 1e-3 && (slot == edges.size() || q > edges.get(slot).near())) {
                whole += q;
                SurfSound.Edge e = ripples.step(slot, boat.getX(), boat.getY() + 0.2, boat.getZ(), Math.min(hs, 0.35), q);
                ground[slot] = ShoreVoices.ROCK;
                if (slot == edges.size()) edges.add(e);
                else edges.set(slot, e);
            }
        }
        louder = NatureMix.bank(flowing, whole);
        return edges;
    }

    private Bit nearest(double ex, double ez) {
        Bit best = null;
        double least = Double.MAX_VALUE;
        for (Bit b : found) {
            double d = (b.x - ex) * (b.x - ex) + (b.z - ez) * (b.z - ez);
            if (d >= least) continue;
            least = d;
            best = b;
        }
        return best;
    }

    /** The y of still water open to the sky at a column, or the lowest value: there is none. */
    private static int still(ClientLevel level, int x, int z) {
        if (!level.hasChunk(x >> 4, z >> 4)) return Integer.MIN_VALUE;
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        BlockState s = level.getBlockState(POS.set(x, top, z));
        return s.getFluidState().is(FluidTags.WATER) && s.getFluidState().isSource() ? top : Integer.MIN_VALUE;
    }

    private void look(ClientLevel level, int x, int z, double ey) {
        int top = still(level, x, z);
        if (top == Integer.MIN_VALUE || Math.abs(top - ey) > 9) return;
        float current = RiverWater.flow(x, z, FLOW) ? FLOW.now() : 0;
        if (current > CALM) return;
        for (int k = 0; k < 4; k++) {
            int nx = k == 0 ? 1 : k == 1 ? -1 : 0, nz = k == 2 ? 1 : k == 3 ? -1 : 0;
            if (!level.hasChunk(x + nx >> 4, z + nz >> 4)) continue;
            BlockState s = level.getBlockState(POS.set(x + nx, top, z + nz));
            if (!s.getFluidState().isEmpty() || s.isAir()) continue;
            working.add(new Bit(x + 0.5 + 0.5 * nx, top + 0.95, z + 0.5 + 0.5 * nz, nx, nz, ground(s), current));
        }
    }

    /** The free way over water from a place in a direction (blocks), at most {@link #FAR}; where nothing is loaded it is free. */
    private static int free(ClientLevel level, double x, int y, double z, double dx, double dz) {
        for (int d = STEP; d <= FAR; d += STEP) {
            int bx = (int) Math.floor(x + dx * d), bz = (int) Math.floor(z + dz * d);
            if (!level.hasChunk(bx >> 4, bz >> 4)) return FAR;
            if (still(level, bx, bz) == Integer.MIN_VALUE && level.getFluidState(POS.set(bx, y, bz)).isEmpty()) return d - STEP;
        }
        return FAR;
    }

    /** Height of the waves (m) at a place by the water; (wx, wz): the way out to the water, nought: any. */
    private static double height(ClientLevel level, double x, double y, double z, double wx, double wz) {
        int by = (int) Math.floor(y - 0.1);
        ClientWeather.windAt(x, y + 2, z, UV);
        float u = (float) Math.hypot(UV[0], UV[1]);
        double toWind = Math.atan2(-UV[1], -UV[0]), sum = 0, all = 0, open = 0;
        for (int k = -2; k <= 2; k++) {
            double a = k * Math.PI / 6, c = Math.cos(a);
            int way = free(level, x, by, z, Math.cos(toWind + a), Math.sin(toWind + a));
            sum += (way >= FAR ? OPEN : way) * c * c;
            all += c;
            if (wx != 0 || wz != 0) {
                double b = Math.atan2(wz, wx) + a;
                if (free(level, x, by, z, Math.cos(b), Math.sin(b)) >= FAR) open += 0.2;
            }
        }
        double own = AmbientMix.fetchHs(u, (float) (sum / all));
        byte kind = ClientWeather.waterKindAt((int) Math.floor(x), (int) Math.floor(z));
        if (kind != 1 && kind != 5) return own;
        ClientWeather.Sea sea = ClientWeather.seaAt(x, z);
        double swell = Math.hypot(sea.hsWind(), sea.hsSwell());
        return Math.max(own, swell > 0 ? swell * Math.sqrt(open) : 0);
    }
}
