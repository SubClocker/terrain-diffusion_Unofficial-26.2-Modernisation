package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.mixin.client.SpriteImageAccessor;
import com.github.xandergos.terraindiffusionmc.worldgen.SnowSlope;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * What the ground of each biome looks like from above, measured on the chunks around the player: a few columns every tick,
 * the textures of the resource pack in use times the tint the blocks have there now, crowns and plants with the ground that
 * shows between them. So the distant land goes on in the colours of the ground in front of it, with any resource pack and in
 * any season. Biomes nobody has come near keep the explorer's satellite colour, moved by what the measured ones differ from
 * theirs on the whole. Client thread only, but for {@link Paint}, which never changes.
 */
final class FarColours {
    /** Columns looked at in a tick; how many of a biome count (older ones fade out); how many are needed for half the word. */
    private static final int COLUMNS = 8, MEMORY = 600, HALF = 40;
    /** Blocks looked through in a column, until less than {@link #DARK} of the light would come back from below. */
    private static final int DEEP = 8;
    private static final float DARK = 0.04f;
    /**
     * Crowns shade one another and themselves: seen from above a wood sends back about this share of what its leaves would
     * lying flat (a rough figure: leaves send back 10 to 15 % of green light, closed woods 5 to 8 %). The distant land is one
     * smooth face, so nothing in it does this shading by itself.
     */
    private static final float CROWNS = 0.6f;
    /** Snow, until its texture was looked at. */
    static final int SNOW = 0xE6EBF0;
    /** Bare rock, until some was looked at. */
    static final int ROCK = 0x7E7E7E;

    /** The colours to draw with: of each biome (sRGB, -1 not measured), by how much satellite colours are off (linear light), of snow and of bare rock on steep ground. */
    record Paint(int[] measured, float[] off, int snow, int rock, int[] satellite, FarWoods.Trees trees, byte[] nearest) {
        /**
         * The biome a satellite colour is most likely of: ground whose biome is not known yet (its fine tiles are still to be made) has
         * nothing but that. One that was measured goes before others as near. 0: none is like it.
         */
        int guess(int rgb) {
            if (rgb < 0 || nearest.length == 0) return 0;
            int k = (rgb >> 19 & 31) << 10 | (rgb >> 11 & 31) << 5 | rgb >> 3 & 31;
            int known = nearest[k] & 255;
            if (known != 0) return known == 255 ? 0 : known;
            int r = (rgb >> 16 & 255) & ~7 | 4, g = (rgb >> 8 & 255) & ~7 | 4, b = (rgb & 255) & ~7 | 4, best = 255, least = 3 * 26 * 26;
            for (int id = 1; id < Math.min(satellite.length, 255); id++) {
                int s = satellite[id];
                if (s < 0) continue;
                int dr = r - (s >> 16 & 255), dg = g - (s >> 8 & 255), db = b - (s & 255), d = dr * dr + dg * dg + db * db;
                if (measured[id] >= 0) d /= 3;
                if (d >= least) continue;
                least = d;
                best = id;
            }
            nearest[k] = (byte) best;
            return best == 255 ? 0 : best;
        }

        int of(int biome, int satellite) {
            if (biome >= 0 && biome < measured.length && measured[biome] >= 0) return measured[biome];
            return satellite < 0 ? satellite : pack(linear(satellite >> 16) * off[0], linear(satellite >> 8) * off[1], linear(satellite) * off[2]);
        }

        /** Whether a picture painted with {@code o} would look the same. */
        boolean like(Paint o) {
            for (int k = 0; k < measured.length; k++) if (far(measured[k], o.measured[k])) return false;
            for (int c = 0; c < 3; c++) if (Math.abs(off[c] / o.off[c] - 1) > 0.05) return false;
            for (int k = 0; k < trees.cover().length; k++) {
                if (Math.abs(trees.cover()[k] - o.trees.cover()[k]) > 0.07 || Math.abs(trees.high()[k] - o.trees.high()[k]) > 2) return false;
                if (far(trees.crown()[k], o.trees.crown()[k]) || far(trees.floor()[k], o.trees.floor()[k])) return false;
            }
            return !far(snow, o.snow) && !far(rock, o.rock);
        }

        private static boolean far(int a, int b) {
            if (a < 0 || b < 0) return a != b;
            return Math.abs((a >> 16 & 255) - (b >> 16 & 255)) > 4 || Math.abs((a >> 8 & 255) - (b >> 8 & 255)) > 4 || Math.abs((a & 255) - (b & 255)) > 4;
        }
    }

    private record Texture(float r, float g, float b, float cover) {
    }

    private final Map<ResourceKey<Biome>, Integer> ids = new HashMap<>();
    /** The explorer's colour of each biome that was met. */
    private final int[] satellite;
    /** Red, green, blue (linear, summed) and the number of columns. */
    private final double[][] sums;
    /** The same of columns with a crown at their top (in the light, without {@link #CROWNS}), ; and of those without. */
    private final double[][] crowns, floors;
    /** Of each biome, under snow as well: columns under crowns, their heights summed, all columns. */
    private final double[][] stands;
    /** Share of the ground under crowns and their height, as long as nothing was seen. */
    private final float[][] guesses;
    /** A crown is so far over the ground at least; it is looked for so far down. */
    private static final int TREE = 4, TALL = 70;
    /** The same of bare rock on steep ground, of whatever biome. */
    private final double[] rock = new double[4];
    private final Map<SpriteContents, Texture> textures = new WeakHashMap<>();
    private final RandomSource random = RandomSource.create();

    FarColours(java.util.function.IntUnaryOperator satelliteOf) {
        int n = TDBiome.count() + 1;   // (they count from 1)
        satellite = new int[n];
        sums = new double[n][4];
        crowns = new double[n][4];
        floors = new double[n][4];
        stands = new double[n][3];
        guesses = new float[n][];
        for (int id = 0; id < n; id++) {
            TDBiome b = TDBiome.byId(id);
            satellite[id] = b == null ? -1 : satelliteOf.applyAsInt(id);
            if (b != null) ids.put(b.key, id);
            guesses[id] = FarWoods.guess(b);
        }
    }

    /** Looks at a few columns of one of the chunks around the player. */
    void look(ClientLevel level, int blockX, int blockZ, int chunks) {
        int cx = (blockX >> 4) + random.nextInt(2 * chunks + 1) - chunks, cz = (blockZ >> 4) + random.nextInt(2 * chunks + 1) - chunks;
        LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
        if (chunk == null) return;
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int k = 0; k < COLUMNS; k++) {
            int dx = random.nextInt(16), dz = random.nextInt(16);
            at.set((cx << 4) + dx, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, dx, dz), (cz << 4) + dz);
            column(level, chunk, at);
        }
    }

    private void column(ClientLevel level, LevelChunk chunk, BlockPos.MutableBlockPos at) {
        Integer id = level.getBiome(at).unwrapKey().map(ids::get).orElse(null);
        if (id == null || satellite[id] < 0) return;
        float r = 0, g = 0, b = 0, through = 1;
        boolean steep = steep(chunk, at), bare = false;
        int tree = tree(level, chunk, at);
        if (!steep && chunk.getBlockState(at).getFluidState().isEmpty()) {
            double[] of = stands[id];
            if (of[2] >= MEMORY) for (int k = 0; k < 3; k++) of[k] *= 1 - 1.0 / MEMORY;
            of[2]++;
            if (tree > 0) {
                of[0]++;
                of[1] += tree;
            }
        }
        for (int d = 0; d < DEEP && through > DARK && at.getY() >= level.getMinY(); d++, at.move(Direction.DOWN)) {
            BlockState s = chunk.getBlockState(at);
            if (s.isAir()) continue;
            if (!s.getFluidState().isEmpty()) return;   // (water has its own surface)
            // snow is no colour of the biome's ground, but where the ground is ice and snow for good
            if ((s.is(Blocks.SNOW) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.POWDER_SNOW)) && !bright(satellite[id])) return;
            boolean crown = s.is(BlockTags.LEAVES);
            if (d == 0) bare = steep && s.is(BlockTags.MINEABLE_WITH_PICKAXE) && !s.is(BlockTags.ICE);
            Texture t = null;
            int tint = -1;
            BlockStateModel model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(s);
            List<BlockStateModelPart> parts = new ArrayList<>();
            random.setSeed(s.getSeed(at));
            model.collectParts(random, parts);
            for (BlockStateModelPart part : parts) {
                for (BakedQuad q : part.getQuads(Direction.UP)) {
                    BakedQuad.MaterialInfo m = q.materialInfo();
                    // (a tinted face over a plain one: grass blocks of some resource packs)
                    if (t != null && !m.isTinted()) continue;
                    t = texture(m.sprite());
                    tint = m.isTinted() ? tint(level, s, at, m.tintIndex()) : -1;
                }
            }
            if (t == null) {   // (plants, and crowns the mod shapes itself)
                t = texture(model.particleMaterial().sprite());
                tint = tint(level, s, at, 0);
            }
            float cover = through * t.cover * (crown || t.cover == 1 || s.isCollisionShapeFullBlock(level, at) ? 1 : 0.5f), light = cover * (crown ? CROWNS : 1);
            r += light * t.r * linear(tint >> 16);
            g += light * t.g * linear(tint >> 8);
            b += light * t.b * linear(tint);
            through -= cover;
        }
        random.setSeed(System.nanoTime());
        if (through > 0.5f) return;
        double[] sum = bare ? rock : sums[id];
        double keep = sum[3] < MEMORY ? 1 : 1 - 1.0 / MEMORY, share = 1 / Math.max(1 - through, 0.01);
        sum[0] = sum[0] * keep + r * share;
        sum[1] = sum[1] * keep + g * share;
        sum[2] = sum[2] * keep + b * share;
        sum[3] = sum[3] * keep + 1;
        if (bare || steep) return;
        double[] of = tree > 0 ? crowns[id] : floors[id];
        double all = crowns[id][3] + floors[id][3], fade = all < MEMORY ? 1 : 1 - 1.0 / MEMORY, lit = tree > 0 ? share / CROWNS : share;
        for (double[] each : new double[][]{crowns[id], floors[id]}) for (int k = 0; k < each.length; k++) each[k] *= fade;
        of[0] += r * lit;
        of[1] += g * lit;
        of[2] += b * lit;
        of[3]++;
    }

    /** How high the top of a column stands over the ground if it is a tree's; 0 if it is none. */
    private static int tree(ClientLevel level, LevelChunk chunk, BlockPos top) {
        BlockPos.MutableBlockPos at = top.mutable();
        BlockState s = chunk.getBlockState(at);
        for (int d = 0; d < 2 && (s.isAir() || s.is(Blocks.SNOW)); d++) s = chunk.getBlockState(at.move(Direction.DOWN));
        if (!wood(s)) return 0;
        for (int d = 1; d <= TALL && at.getY() > level.getMinY(); d++) {
            s = chunk.getBlockState(at.move(Direction.DOWN));
            if (s.isAir() || wood(s) || !s.isCollisionShapeFullBlock(level, at)) continue;
            return d >= TREE ? d : 0;
        }
        return 0;
    }

    private static boolean wood(BlockState s) {
        return s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.getBlock() instanceof LivingWoodBlock;
    }

    /** Whether the ground is so steep that the blocks have bare rock there: from the heights two blocks to the sides, within the chunk. */
    private static boolean steep(LevelChunk chunk, BlockPos at) {
        int x = at.getX() & 15, z = at.getZ() & 15, x0 = Math.max(0, x - 2), x1 = Math.min(15, x + 2), z0 = Math.max(0, z - 2), z1 = Math.min(15, z + 2);
        Heightmap.Types top = Heightmap.Types.WORLD_SURFACE;
        double dx = (chunk.getHeight(top, x1, z) - chunk.getHeight(top, x0, z)) / (double) (x1 - x0), dz = (chunk.getHeight(top, x, z1) - chunk.getHeight(top, x, z0)) / (double) (z1 - z0);
        return Math.hypot(dx, dz) >= SnowSlope.SHED_SLOPE;
    }

    private static int tint(ClientLevel level, BlockState s, BlockPos at, int index) {
        var source = Minecraft.getInstance().getBlockColors().getTintSource(s, index);
        return source == null ? -1 : source.colorInWorld(s, level, at);
    }

    /** The mean colour of a texture (linear light) and how much of it is there at all. */
    private Texture texture(TextureAtlasSprite sprite) {
        return textures.computeIfAbsent(sprite.contents(), c -> {
            NativeImage image = ((SpriteImageAccessor) (Object) c).terrainDiffusion$image();
            double r = 0, g = 0, b = 0;
            int there = 0, w = Math.min(image.getWidth(), c.width()), h = Math.min(image.getHeight(), c.height());
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int p = image.getPixel(x, y);
                    if ((p >>> 24) < 26) continue;
                    r += linear(p >> 16);
                    g += linear(p >> 8);
                    b += linear(p);
                    there++;
                }
            }
            return there == 0 ? new Texture(0, 0, 0, 0) : new Texture((float) (r / there), (float) (g / there), (float) (b / there), (float) there / (w * h));
        });
    }

    /** What is known by now. */
    Paint paint() {
        int[] measured = new int[sums.length];
        double[] was = new double[3], is = new double[3];
        for (int id = 0; id < sums.length; id++) {
            double[] s = sums[id];
            if (s[3] == 0) continue;
            for (int c = 0; c < 3; c++) {
                double share = s[3] / (s[3] + HALF);   // (one that covers most of the land has no more to say than the next one)
                is[c] += share * s[c] / s[3];
                was[c] += share * linear(satellite[id] >> 16 - 8 * c);
            }
        }
        float[] off = {1, 1, 1};
        for (int c = 0; c < 3; c++) if (was[c] > 0) off[c] = (float) Math.max(0.3, Math.min(2, (is[c] + 0.02) / (was[c] + 0.02)));
        Paint general = new Paint(new int[0], off, SNOW, ROCK, satellite, null, new byte[0]);
        double sure = rock[3] / (rock[3] + HALF), n = Math.max(rock[3], 1);
        int stone = pack((float) (sure * rock[0] / n + (1 - sure) * linear(ROCK >> 16)), (float) (sure * rock[1] / n + (1 - sure) * linear(ROCK >> 8)), (float) (sure * rock[2] / n + (1 - sure) * linear(ROCK)));
        for (int id = 0; id < sums.length; id++) {
            double[] s = sums[id];
            if (s[3] == 0) {
                measured[id] = -1;
                continue;
            }
            // (few columns: still near what a biome never seen would get)
            int guess = general.of(-1, satellite[id]);
            double share = s[3] / (s[3] + HALF);
            measured[id] = pack((float) (share * s[0] / s[3] + (1 - share) * linear(guess >> 16)), (float) (share * s[1] / s[3] + (1 - share) * linear(guess >> 8)),
                    (float) (share * s[2] / s[3] + (1 - share) * linear(guess)));
        }
        Texture white = texture(Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(Blocks.SNOW_BLOCK.defaultBlockState()).particleMaterial().sprite());
        return new Paint(measured, off, white.cover == 0 ? SNOW : pack(white.r, white.g, white.b), stone, satellite, trees(measured), new byte[1 << 15]);
    }

    private FarWoods.Trees trees(int[] measured) {
        int n = sums.length;
        FarWoods.Trees t = new FarWoods.Trees(new float[n], new float[n], new int[n], new int[n]);
        for (int id = 0; id < n; id++) {
            double[] c = crowns[id], f = floors[id];
            double[] st = stands[id];
            double all = st[2], sure = all / (all + HALF);
            t.cover()[id] = (float) (sure * (all == 0 ? 0 : st[0] / all) + (1 - sure) * guesses[id][0]);
            double tall = st[0] / (st[0] + 10);
            t.high()[id] = st[0] == 0 ? guesses[id][1] : (float) (tall * st[1] / st[0] + (1 - tall) * Math.max(TREE, guesses[id][1]));
            t.crown()[id] = c[3] < 5 ? -1 : pack((float) (c[0] / c[3]), (float) (c[1] / c[3]), (float) (c[2] / c[3]));
            t.floor()[id] = f[3] < 5 ? -1 : pack((float) (f[0] / f[3]), (float) (f[1] / f[3]), (float) (f[2] / f[3]));
        }
        return t;
    }

    private static boolean bright(int rgb) {
        return (rgb >> 16 & 255) + (rgb >> 8 & 255) + (rgb & 255) > 3 * 190;
    }

    private static final float[] LINEAR = new float[256];

    static {
        for (int k = 0; k < 256; k++) LINEAR[k] = (float) (k <= 10 ? k / 255.0 / 12.92 : Math.pow((k / 255.0 + 0.055) / 1.055, 2.4));
    }

    static float linear(int channel) {
        return LINEAR[channel & 255];
    }

    static int pack(float r, float g, float b) {
        return srgb(r) << 16 | srgb(g) << 8 | srgb(b);
    }

    private static int srgb(float v) {
        double x = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return Math.max(0, Math.min(255, (int) Math.round(255 * x)));
    }
}
