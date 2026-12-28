package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;

/**
 * What the player hears the wind through: rays from the eye find walls and roofs (a building, a cave, a slot canyon) and the
 * way out, the sky light and the rock overhead tell a cave from a house, and the biome and the height above the sea tell how
 * exposed the place is.
 */
public final class EarShelter {
    /** How far the rays look (blocks). */
    private static final int RAY_LENGTH = 12;
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    /** Up and level directions for the rays: 8 level, 8 rising at 45 degrees, 1 straight up. */
    private static final float[][] RAYS;

    static {
        List<float[]> d = new ArrayList<>();
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            d.add(new float[]{(float) Math.cos(a), 0f, (float) Math.sin(a), 1f});
            d.add(new float[]{(float) (Math.cos(a) * Math.sqrt(0.5)), (float) Math.sqrt(0.5),
                    (float) (Math.sin(a) * Math.sqrt(0.5)), 1f});
        }
        d.add(new float[]{0f, 1f, 0f, 1.5f});
        RAYS = d.toArray(new float[0][]);
    }

    /** Per ray: whether it got out under the open sky, how far it reached, where it met a solid block (-1: none). */
    private static final boolean[] rayEscaped = new boolean[RAYS.length];
    private static final float[] rayReach = new float[RAYS.length], rayHit = new float[RAYS.length];
    private static float open = 1f, connected = 1f, exposure = 1f;
    private static boolean primed;
    private static long ticks;

    private EarShelter() {
    }

    static void tick(ClientLevel level, double ex, double ey, double ez) {
        ticks++;
        if (!primed || ticks % 5 == 0) shelter(level, ex, ey, ez, !primed);
        if (!primed || ticks % 20 == 0) exposure = exposure(level, ex, ey, ez);
        primed = true;
    }

    static void reset() {
        open = connected = exposure = 1f;
        java.util.Arrays.fill(rayEscaped, false);
        java.util.Arrays.fill(rayHit, -1f);
        primed = false;
        ticks = 0;
    }

    /** Shelter of the ear: 0 enclosed, 1 in the open. */
    public static float open() {
        return open;
    }

    /** 0 deep in rock, 1 near the outside. */
    public static float connected() {
        return connected;
    }

    /** How loud the wind is for the height and the kind of land, about 0.8 to 1.4. */
    static float exposure() {
        return exposure;
    }

    /**
     * From an enclosed place the way to its largest opening, as a place relative to the ear, into {@code out}; false where the
     * ear is out of doors or nothing leads out.
     */
    static boolean opening(double[] out) {
        if (open >= 0.35f || connected <= 0.4f) return false;
        int escaped = 0;
        double x = 0, y = 0, z = 0, reach = 0;
        for (int k = 0; k < RAYS.length; k++) {
            if (!rayEscaped[k]) continue;
            escaped++;
            float r = rayReach[k];
            x += RAYS[k][0] * r;
            y += RAYS[k][1] * r;
            z += RAYS[k][2] * r;
            reach += r;
        }
        double l = Math.sqrt(x * x + y * y + z * z);
        if (escaped == 0 || l < 1e-6) return false;
        double far = Math.min(6.0, reach / escaped);
        out[0] = x / l * far;
        out[1] = y / l * far;
        out[2] = z / l * far;
        return true;
    }

    /** The edge of a wall 2 to 6 blocks off on the side the wind (u, v) comes from, relative to the ear, into {@code out}; false: none. */
    static boolean edge(double u, double v, double[] out) {
        double l = Math.hypot(u, v);
        if (l < 1e-3 || open < 0.2f || open > 0.85f) return false;
        double best = 0.3;
        int hit = -1;
        for (int k = 0; k < RAYS.length; k++) {
            if (rayHit[k] < 2f || rayHit[k] > 6f) continue;
            double dot = -(RAYS[k][0] * u + RAYS[k][2] * v) / l;
            if (dot > best) {
                best = dot;
                hit = k;
            }
        }
        if (hit < 0) return false;
        for (int i = 0; i < 3; i++) out[i] = RAYS[hit][i] * (rayHit[hit] - 0.5f);
        return true;
    }

    /**
     * Shelter around the eye. Each ray runs until a solid block stops it, out to {@link #RAY_LENGTH}
     * blocks or into a column open to the sky (out of doors); its openness is how far it got, and
     * leaves let a little through. The rock overhead and the sky light tell how far the place is
     * from the outside: a cave far in hears nothing, a house still hears the storm.
     */
    private static void shelter(ClientLevel level, double ex, double ey, double ez, boolean snap) {
        float sum = 0f, weights = 0f;
        for (int r = 0; r < RAYS.length; r++) {
            float[] d = RAYS[r];
            float through = 1f, got = RAY_LENGTH;
            rayEscaped[r] = false;
            rayHit[r] = -1f;
            rayReach[r] = RAY_LENGTH;
            for (int s = 1; s <= RAY_LENGTH; s++) {
                int x = (int) Math.floor(ex + d[0] * s), y = (int) Math.floor(ey + d[1] * s), z = (int) Math.floor(ez + d[2] * s);
                if (!level.hasChunk(x >> 4, z >> 4)) break;
                if (y >= level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z)) {   // under open sky
                    rayEscaped[r] = true;
                    rayReach[r] = s;
                    break;
                }
                BlockState st = level.getBlockState(POS.set(x, y, z));
                if (st.is(BlockTags.LEAVES)) {
                    through *= 0.85f;
                } else if (st.blocksMotion()) {
                    got = s - 1;
                    rayHit[r] = s;
                    rayReach[r] = s - 1;
                    break;
                }
            }
            sum += d[3] * through * got / RAY_LENGTH;
            weights += d[3];
        }
        float rawOpen = sum / weights;

        int bx = (int) Math.floor(ex), by = (int) Math.floor(ey), bz = (int) Math.floor(ez);
        float sky = level.getBrightness(LightLayer.SKY, POS.set(bx, by, bz)) / 15f;
        float rock = level.hasChunk(bx >> 4, bz >> 4)
                ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) - (float) ey : 0f;
        float rawConnected = Math.max(sky, 1f - AmbientMix.smoothstep(4f, 24f, rock));
        if (snap) {
            open = rawOpen;
            connected = rawConnected;
        } else {
            open += (rawOpen - open) * 0.35f;
            connected += (rawConnected - connected) * 0.35f;
        }
    }

    private static final TagKey<Biome> PEAK = tag("is_mountain/peak"), MOUNTAIN = tag("is_mountain"),
            BEACH = tag("is_beach"), OCEAN = tag("is_ocean"), DESERT = tag("is_desert"), BADLANDS = tag("is_badlands"),
            SNOWY_PLAINS = tag("is_snowy_plains"), ICY = tag("is_icy"), PLATEAU = tag("is_plateau"), HILL = tag("is_hill"),
            FOREST = tag("is_forest"), JUNGLE = tag("is_jungle"), SWAMP = tag("is_swamp"), DENSE = tag("is_dense_vegetation");

    private static TagKey<Biome> tag(String path) {
        return TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", path));
    }

    /**
     * How loud the wind is for the place: more on high ground (up to 30% by 2500 m) and on open
     * land (peaks, coasts, deserts, tundra), less among trees.
     */
    private static float exposure(ClientLevel level, double ex, double ey, double ez) {
        float alt = AmbientMix.clamp01((ClientWeather.elevation() - 300f) / 2200f);
        float e = 1f + 0.3f * alt;
        Holder<Biome> b = level.getBiome(POS.set((int) Math.floor(ex), (int) Math.floor(ey), (int) Math.floor(ez)));
        if (b.is(PEAK)) e += 0.15f;
        else if (b.is(MOUNTAIN) || b.is(ICY)) e += 0.1f;
        else if (b.is(BEACH) || b.is(OCEAN) || b.is(DESERT) || b.is(BADLANDS) || b.is(SNOWY_PLAINS)) e += 0.08f;
        else if (b.is(PLATEAU) || b.is(HILL)) e += 0.05f;
        if (b.is(JUNGLE) || b.is(SWAMP)) e -= 0.12f;
        else if (b.is(FOREST) || b.is(DENSE)) e -= 0.08f;
        return Math.max(0.8f, Math.min(1.45f, e));
    }
}
