package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldRelief;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;

/**
 * Step three of 2.5D terrain ({@link WorldRelief#LANDFORMS} worlds): landforms the heightmap
 * cannot hold, placed where the ground and the climate call for them and added to the final
 * density.
 * <ul>
 *   <li><b>Sea stacks</b>: pillars of rock standing in shallow water off steep coasts, left as the
 *   sea cut the cliff back; their sides notched at the waterline.</li>
 *   <li><b>Hoodoos</b>: thin, waisted spires of soft rock under a harder cap, in fields on dry
 *   sandstone, soft sediment and volcanic tuff country.</li>
 *   <li><b>Arches</b>: openings through narrow rock fins, mostly in sandstone.</li>
 * </ul>
 * Each landform belongs to a cell of a jittered grid and is checked once against the heightmap
 * (and biome and rock province) where it would stand, so it only appears where it fits. Sizes are
 * in metres, converted with the world scale; at scales below 4 the blocks are too big for them.
 */
public final class Landforms {
    private Landforms() {
    }

    private static final int STACK = 0, HOODOO = 1, ARCH = 2;
    private static final double[] CELL_M = {170.0, 26.0, 120.0};
    private static final int[] SALT = {0x5EA5, 0x400D, 0xA4C4};

    private static final FastNoiseLite FIELD = noise(91_313, 2);
    private static final FastNoiseLite SHAPE = noise(91_717, 2);

    private static FastNoiseLite noise(int seed, int oct) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(oct);
        return n;
    }

    /** A landform checked against the terrain: where it is, how big, and its shape parameters. */
    private static final class Form {
        int type;
        double cx, cz;    // centre (blocks)
        float base, top;  // rows
        float r;          // radius (stack, hoodoo) or half width of the opening (arch)
        float dx, dz;     // arch: direction through the fin
        float phase;
        float reach;      // horizontal extent from the centre (blocks)
    }

    /** Checked cells, so each is tested once per thread: type, cell, stamp, and the form or null. */
    private static final class CellEntry {
        int type = -1, ci, cj;
        long stamp;
        Form form;
    }

    private static final int CELL_CACHE = 2048;
    private static final ThreadLocal<CellEntry[]> CELLS = ThreadLocal.withInitial(() -> {
        CellEntry[] a = new CellEntry[CELL_CACHE];
        for (int i = 0; i < CELL_CACHE; i++) a[i] = new CellEntry();
        return a;
    });

    /** Forms over one column. */
    private static final class ColumnForms {
        int x = Integer.MIN_VALUE, z;
        long stamp;
        Form[] forms = new Form[8];
        int count;
    }

    private static final ThreadLocal<ColumnForms[]> COLUMNS = ThreadLocal.withInitial(() -> {
        ColumnForms[] a = new ColumnForms[1024];
        for (int i = 0; i < a.length; i++) a[i] = new ColumnForms();
        return a;
    });

    private static float res() {
        return WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale();
    }

    /** The final density at (x, y, z) with the landforms in it. */
    public static double apply(int x, int y, int z, double density) {
        if (!WorldRelief.landforms()) return density;
        float res = res();
        if (res > 7.6f) return density;
        ColumnForms c = column(x, z, res);
        for (int i = 0; i < c.count; i++) {
            Form f = c.forms[i];
            if (y < f.base - 1 || y > f.top + 1) continue;
            switch (f.type) {
                case STACK -> {
                    if (inStack(f, x, y, z)) density = Math.max(density, 1.0);
                }
                case HOODOO -> {
                    if (inHoodoo(f, x, y, z)) density = Math.max(density, 1.0);
                }
                default -> {
                    if (inArch(f, x, y, z)) density = Math.min(density, -1.0);
                }
            }
        }
        return density;
    }

    /** The rows {lo, hi} outside which {@link #apply} leaves column (x, z) alone, or null when it does so everywhere. */
    public static int[] band(int x, int z) {
        if (!WorldRelief.landforms()) return null;
        float res = res();
        if (res > 7.6f) return null;
        ColumnForms c = column(x, z, res);
        if (c.count == 0) return null;
        float lo = Float.POSITIVE_INFINITY, hi = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < c.count; i++) {
            lo = Math.min(lo, c.forms[i].base - 1);
            hi = Math.max(hi, c.forms[i].top + 1);
        }
        return new int[]{(int) Math.floor(lo), (int) Math.ceil(hi)};
    }

    private static boolean inStack(Form f, int x, int y, int z) {
        float dx = (float) (ExactPlaces.of(x, 0.5f) - f.cx), dz = (float) (ExactPlaces.of(z, 0.5f) - f.cz);
        float d = (float) Math.sqrt(dx * dx + dz * dz);
        float t = (y - f.base) / Math.max(1f, f.top - f.base);
        float r = f.r * (1f + 0.28f * SHAPE.at(x / 5.0, y / 6f, ExactPlaces.of(z / 5.0) + f.phase));
        r *= 1f - 0.18f * t;                                   // narrowing upward
        if (t > 0.88f) r *= (float) Math.sqrt(Math.max(0f, (1f - t) / 0.12f)) * 0.5f + 0.5f;   // rounded top
        int sea = HeightConverter.seaLevel();
        if (y >= sea && y <= sea + 2) r *= 0.8f;               // wave notch
        return d <= r && y <= f.top;
    }

    private static boolean inHoodoo(Form f, int x, int y, int z) {
        float dx = (float) (ExactPlaces.of(x, 0.5f) - f.cx), dz = (float) (ExactPlaces.of(z, 0.5f) - f.cz);
        float d = (float) Math.sqrt(dx * dx + dz * dz);
        float t = (y - f.base) / Math.max(1f, f.top - f.base);
        float r;
        if (t > 0.86f) r = f.r * 1.4f;                         // hard cap rock
        else {
            r = f.r * (0.85f - 0.2f * t + 0.22f * (float) Math.sin(6.2832f * (2.2f * t + f.phase)));
            if (t < 0.15f) r *= 1.6f - 4f * t;                 // flared base
        }
        r *= 1f + 0.15f * SHAPE.at(x / 3.0, y / 3f, z / 3.0);
        if (y > f.top) return false;
        // the axis column always stands, so the cap never floats over a thin waist
        if (x == (int) Math.floor(f.cx) && z == (int) Math.floor(f.cz)) return true;
        return d <= r;
    }

    private static boolean inArch(Form f, int x, int y, int z) {
        float rx = (float) (ExactPlaces.of(x, 0.5f) - f.cx), rz = (float) (ExactPlaces.of(z, 0.5f) - f.cz);
        float through = rx * f.dx + rz * f.dz;                 // across the fin
        float along = -rx * f.dz + rz * f.dx;                  // along the fin
        if (Math.abs(through) > f.reach || y < f.base) return false;
        float a = along / f.r, h = (y - f.base) / (f.top - f.base);
        return a * a + h * h < 1f;
    }

    private static ColumnForms column(int x, int z, float res) {
        long stamp = LocalTerrainProvider.cacheStamp();
        int t = CliffRelief.twin(x, z, 16);
        ColumnForms c = COLUMNS.get()[((x + t & 31) << 5) | (z + t & 31)];
        if (c.x == x && c.z == z && c.stamp == stamp) return c;
        c.x = x;
        c.z = z;
        c.stamp = stamp;
        c.count = 0;
        double mx = x * (double) res, mz = z * (double) res;
        for (int type = 0; type < 3; type++) {
            double cell = CELL_M[type];
            int ci = (int) Math.floor(mx / cell), cj = (int) Math.floor(mz / cell);
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    Form f = cell(type, ci + a, cj + b, stamp, res);
                    if (f == null) continue;
                    if (Math.abs((float) (ExactPlaces.of(x, 0.5f) - f.cx)) > f.reach + 1 || Math.abs((float) (ExactPlaces.of(z, 0.5f) - f.cz)) > f.reach + 1) continue;
                    if (c.count < c.forms.length) c.forms[c.count++] = f;
                }
            }
        }
        return c;
    }

    private static Form cell(int type, int ci, int cj, long stamp, float res) {
        int slot = (int) ((hash(ci, cj, type) >>> 7) & (CELL_CACHE - 1));
        CellEntry e = CELLS.get()[slot];
        if (e.type == type && e.ci == ci && e.cj == cj && e.stamp == stamp) return e.form;
        e.type = type;
        e.ci = ci;
        e.cj = cj;
        e.stamp = stamp;
        e.form = switch (type) {
            case STACK -> stack(ci, cj, res);
            case HOODOO -> hoodoo(ci, cj, res);
            default -> arch(ci, cj, res);
        };
        return e.form;
    }

    private static Form base(int type, int ci, int cj, float res, long h) {
        Form f = new Form();
        f.type = type;
        double cell = CELL_M[type];
        f.cx = ExactPlaces.of((ci + 0.15 + 0.7 * unit(h >>> 8)) * cell / res);
        f.cz = ExactPlaces.of((cj + 0.15 + 0.7 * unit(h >>> 21)) * cell / res);
        f.phase = (float) unit(h >>> 34);
        return f;
    }

    /** Sea stack: in shallow water within reach of a high, steep coast. */
    private static Form stack(int ci, int cj, float res) {
        long h = hash(ci, cj, SALT[STACK]);
        if (unit(h) > 0.55) return null;
        Form f = base(STACK, ci, cj, res, h);
        int sea = HeightConverter.seaLevel();
        int floor = CliffRelief.heightAt((int) Math.round(f.cx), (int) Math.round(f.cz));
        if (floor >= sea - 1 || floor < sea - 16) return null;
        float cliffTop = Float.NEGATIVE_INFINITY;
        for (int k = 0; k < 8; k++) {
            double ang = k * Math.PI / 4;
            float ux = (float) Math.cos(ang), uz = (float) Math.sin(ang);
            for (int dist = 4; dist <= 40; dist += 4) {
                int hl = CliffRelief.heightAt((int) Math.round(ExactPlaces.of(f.cx + dist * ux)), (int) Math.round(ExactPlaces.of(f.cz + dist * uz)));
                if (hl > sea) {
                    if (hl >= sea + 8) cliffTop = Math.max(cliffTop, hl);
                    break;
                }
            }
        }
        if (cliffTop == Float.NEGATIVE_INFINITY) return null;
        f.base = floor - 1;
        f.top = sea + (0.4f + 0.45f * (float) unit(h >>> 45)) * (cliffTop - sea);
        f.r = Math.max(1.6f, (5f + 9f * (float) unit(h >>> 50)) / res);
        f.reach = f.r * 1.4f + 1f;
        return f;
    }

    /** The rock a form is worn out of. */
    private static BiomeClassifier.Province country(Form f, float res) {
        int y = WorldRock.history() ? CliffRelief.heightAt((int) Math.round(f.cx), (int) Math.round(f.cz)) - HeightConverter.seaLevel() : 0;
        return RockCountry.at(f.cx * res, y * res, f.cz * res);
    }

    /** Hoodoo: in fields on dry, gentle-to-moderate ground of soft or volcanic rock. */
    private static Form hoodoo(int ci, int cj, float res) {
        if (!com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.hoodoos()) return null;
        long h = hash(ci, cj, SALT[HOODOO]);
        double cell = CELL_M[HOODOO];
        float field = FIELD.GetNoise((float) (ci * cell / 520.0), (float) (cj * cell / 520.0));
        if (field < 0.3f || unit(h) > 0.65) return null;
        Form f = base(HOODOO, ci, cj, res, h);
        BiomeClassifier.Province p = country(f, res);
        if (p != BiomeClassifier.Province.SANDSTONE && p != BiomeClassifier.Province.SOFT_SEDIMENT
                && p != BiomeClassifier.Province.VOLCANIC) return null;
        int x = (int) Math.round(f.cx), z = (int) Math.round(f.cz);
        if (!dry(x, z) || CliffRelief.waterAt(x, z) != Integer.MIN_VALUE) return null;
        int g = CliffRelief.heightAt(x, z);
        if (g <= HeightConverter.seaLevel() + 3) return null;
        float sx = (CliffRelief.heightAt(x + 2, z) - CliffRelief.heightAt(x - 2, z)) / 4f;
        float sz = (CliffRelief.heightAt(x, z + 2) - CliffRelief.heightAt(x, z - 2)) / 4f;
        if (sx * sx + sz * sz > 0.8f * 0.8f) return null;
        if (com.github.xandergos.terraindiffusionmc.world.WorldGround.version() >= com.github.xandergos.terraindiffusionmc.world.WorldGround.DRAINAGE
                && (!badlandsOnly(x, z) || localReliefM(x, z, res) < 30f)) return null;
        f.base = g - 2;
        f.top = g + Math.max(5f, (14f + 28f * (float) unit(h >>> 45)) / res);
        f.r = Math.max(1.25f, (2.5f + 3f * (float) unit(h >>> 50)) / res);
        f.reach = f.r * 1.8f + 1f;
        return f;
    }

    /** Arch: an opening through a narrow, high fin of sandstone (rarely limestone). */
    private static Form arch(int ci, int cj, float res) {
        long h = hash(ci, cj, SALT[ARCH]);
        Form f = base(ARCH, ci, cj, res, h);
        BiomeClassifier.Province p = country(f, res);
        double chance = p == BiomeClassifier.Province.SANDSTONE ? 0.5 : p == BiomeClassifier.Province.LIMESTONE ? 0.12 : 0;
        if (unit(h) >= chance) return null;
        int x = (int) Math.round(f.cx), z = (int) Math.round(f.cz);
        int top = CliffRelief.heightAt(x, z);
        float best = 0f;
        for (int k = 0; k < 4; k++) {
            double ang = k * Math.PI / 4;
            float ux = (float) Math.cos(ang), uz = (float) Math.sin(ang);
            float side = Math.max(CliffRelief.heightBilinear(ExactPlaces.of(x, 6 * ux), ExactPlaces.of(z, 6 * uz)),
                    CliffRelief.heightBilinear(ExactPlaces.of(x, -6 * ux), ExactPlaces.of(z, -6 * uz)));
            float drop = top - side;
            if (drop > best) {
                best = drop;
                f.dx = ux;
                f.dz = uz;
                f.base = side + 1f;
            }
        }
        if (best < 8f) return null;   // not a fin
        float height = Math.min(top - f.base - 3f, Math.max(3f, (12f + 33f * (float) unit(h >>> 45)) / res));
        if (height < 3f) return null;
        f.top = f.base + height;
        f.r = Math.max(2f, (5f + 8f * (float) unit(h >>> 50)) / res);
        f.reach = 7f;
        return f;
    }

    /** Dry or bare country, from the biome at the column: deserts, steppe, badlands and bare alpine ground. */
    private static boolean dry(int x, int z) {
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        int tile = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(tile);
        int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
        LocalTerrainProvider.HeightmapData d = provider.fetchHeightmap(bz, bx, bz + tile, bx + tile);
        if (d == null || d.biomeIds == null) return false;
        TDBiome b = TDBiome.byId(d.biomeIds[Math.max(0, Math.min(d.height - 1, z - bz))][Math.max(0, Math.min(d.width - 1, x - bx))]);
        if (b == null) return false;
        if (b == TDBiome.BADLANDS || b == TDBiome.SLOT_CANYONS) return true;
        TDBiome base = b.base();
        // bare cold ground: frost wedging cuts hoodoos where nothing holds the soil (no ice cover)
        if (base == TDBiome.ALPINE_SCREE || base == TDBiome.ROCK_GLACIER || base == TDBiome.ALPINE_FELLFIELD
                || base == TDBiome.DRY_VALLEY || base == TDBiome.NUNATAKS || base.path.equals("alpine_tundra")) return true;
        return base.group == TDBiome.Group.DESERT || base.group == TDBiome.Group.STEPPE
                || base.path.equals("semi_desert_grassland") || base.path.equals("desert_steppe")
                || base.path.equals("chenopod_shrubland");
    }

    /**
     * Ground version 1 and later: hoodoos stand only in bare, eroded country (badlands, slot canyons, deserts and
     * bare cold ground), never in grassland or steppe, where a sod cover holds the soil and nothing cuts spires.
     */
    private static boolean badlandsOnly(int x, int z) {
        if (!dry(x, z)) return false;
        TDBiome b = biomeAt(x, z);
        if (b == null) return false;
        TDBiome base = b.base();
        if (b == TDBiome.BADLANDS || b == TDBiome.SLOT_CANYONS) return true;
        if (base.group == TDBiome.Group.STEPPE || base.path.contains("grassland") || base.path.contains("prairie")
                || base.path.contains("steppe") || base.path.contains("savanna")) return false;
        return true;
    }

    /** Height range (m) within about 40 blocks: hoodoos are cut on breaks and in dissected ground, not on flats. */
    private static float localReliefM(int x, int z, float res) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int r = 12; r <= 40; r += 14) {
            for (int k = 0; k < 8; k++) {
                double ang = k * Math.PI / 4;
                int h = CliffRelief.heightAt((int) Math.round(x + r * Math.cos(ang)), (int) Math.round(z + r * Math.sin(ang)));
                lo = Math.min(lo, h);
                hi = Math.max(hi, h);
            }
        }
        return (hi - lo) * res;
    }

    private static TDBiome biomeAt(int x, int z) {
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        int tile = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(tile);
        int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
        LocalTerrainProvider.HeightmapData d = provider.fetchHeightmap(bz, bx, bz + tile, bx + tile);
        if (d == null || d.biomeIds == null) return null;
        return TDBiome.byId(d.biomeIds[Math.max(0, Math.min(d.height - 1, z - bz))][Math.max(0, Math.min(d.width - 1, x - bx))]);
    }

    private static long hash(int a, int b, int salt) {
        long h = a * 0x9E3779B97F4A7C15L ^ b * 0xC2B2AE3D27D4EB4FL ^ salt * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    private static double unit(long h) {
        return (h & 0x1FFF) / 8192.0;
    }
}
