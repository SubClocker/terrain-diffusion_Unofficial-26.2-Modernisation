package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.Talus;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldPatches;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldSlopes;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SurfaceRules;

import java.lang.ref.WeakReference;
import java.util.Optional;

/**
 * Surface rule {@code terrain-diffusion-mc:talus}: scree and talus where rockfall lands, from the talus classes the
 * tile generator stored with the heightmap tile ({@link Talus}: sorting zone, loose thickness, height of the source
 * cliff). The debris is the rock of the cliff it fell from (the strata at the cliff's middle height, see
 * {@link Geology}), sorted by the zone: fine scree (gravel, or sand under sandstone, red sand under red beds, tuff
 * grit under volcanics) at the apex under the cliff; cobble scree; coarse blocks of the cliff rock at the foot; then
 * single blocks in the soil where the boulders run out.
 *
 * <p>{@code layer} {@code top} is the surface block, {@code under} the loose debris beneath it (its thickness grows
 * with the talus wedge; only its first block is gravel or sand, so no deep column of falling blocks hangs over a
 * cave). {@code own} replaces the cliff rock's debris in biomes whose cliffs are not the strata (glacier ice,
 * badlands banding, chalk). {@code humid} adds moss to the blocks and soil to the fine scree in wet forest country.
 * {@code legacy} is what the
 * biome had before (scree on every slope in a band of steepness): used when {@code worldgen.talus} is off or the
 * tile has no talus classes (scale 1).
 */
public final class TalusSurfaceRule extends SurfaceRules {
    private TalusSurfaceRule() {
    }

    public enum Layer implements StringRepresentable {
        TOP("top"), UNDER("under");

        public static final Codec<Layer> CODEC = StringRepresentable.fromEnum(Layer::values);
        private final String id;

        Layer(String id) {
            this.id = id;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    public record Source(Layer layer, boolean humid, Optional<SurfaceRules.RuleSource> own,
                         Optional<SurfaceRules.RuleSource> legacy) implements SurfaceRules.RuleSource {
        public static final MapCodec<Source> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Layer.CODEC.fieldOf("layer").forGetter(Source::layer),
                Codec.BOOL.optionalFieldOf("humid", false).forGetter(Source::humid),
                SurfaceRules.RuleSource.CODEC.optionalFieldOf("own").forGetter(Source::own),
                SurfaceRules.RuleSource.CODEC.optionalFieldOf("legacy").forGetter(Source::legacy)
        ).apply(i, Source::new));

        @Override
        public MapCodec<? extends SurfaceRules.RuleSource> codec() {
            return CODEC;
        }

        @Override
        public SurfaceRule apply(Context context) {
            SurfaceRule legacyRule = legacy.isPresent() ? legacy.get().apply(context) : TDSurfaceRules.StrataRuleSource.NONE;
            if (!WorldSlopes.talus()) return legacyRule;
            SurfaceRule ownRule = own.isPresent() ? own.get().apply(context) : null;
            return new Rule(layer, humid, ownRule, legacyRule, context);
        }
    }

    /** What the top rule of a column decided, for the under rule of the same chunk pass. */
    private static final class Slot {
        /**
         * The pass over a chunk that the note is from. Weak: the thread keeps its note for as long as it lives, and the pass
         * leads to all the land round the chunk, also of a world that was closed since.
         */
        WeakReference<Object> pass = new WeakReference<>(null);
        int x = Integer.MIN_VALUE, z = Integer.MIN_VALUE, topY;
        boolean placed;
    }

    private static final ThreadLocal<Slot> SLOT = ThreadLocal.withInitial(Slot::new);

    private static final class Rule implements SurfaceRule {
        private final Layer layer;
        private final boolean humid;
        private final SurfaceRule own, legacy;
        private final Object pass;
        private final Slot slot = SLOT.get();
        private int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
        private short cls;
        private boolean hasTile;

        Rule(Layer layer, boolean humid, SurfaceRule own, SurfaceRule legacy, Object pass) {
            this.layer = layer;
            this.humid = humid;
            this.own = own;
            this.legacy = legacy;
            this.pass = pass;
        }

        @Override
        public BlockState tryApply(int x, int y, int z) {
            if (x != lastX || z != lastZ) {
                lastX = x;
                lastZ = z;
                LocalTerrainProvider.HeightmapData d = tileAt(x, z);
                hasTile = d != null && d.talus != null;
                cls = hasTile ? d.talus[Math.floorMod(z, d.height)][Math.floorMod(x, d.width)] : 0;
            }
            if (!hasTile) return legacy.tryApply(x, y, z);
            int zone = Talus.zone(cls);
            Slot s = slot;
            if (layer == Layer.TOP) {
                BlockState b = zone >= Talus.FINE && zone <= Talus.BOULDER ? top(x, y, z, zone) : null;
                if (!s.pass.refersTo(pass)) s.pass = new WeakReference<>(pass);
                s.x = x;
                s.z = z;
                s.topY = y;
                s.placed = b != null && zone != Talus.BOULDER;
                return b;
            }
            if (!s.pass.refersTo(pass) || s.x != x || s.z != z || !s.placed) return null;
            int k = s.topY - y;
            if (k < 1 || k > Talus.looseBlocks(cls)) return null;
            return under(x, y, z, zone, k);
        }

        private BlockState top(int x, int y, int z, int zone) {
            if (own != null && zone != Talus.BOULDER) return own.tryApply(x, y, z);
            return topBlock(cls, x, y, z, humid);
        }

        private BlockState under(int x, int y, int z, int zone, int k) {
            if (own != null) return null;   // the biome's own under layer
            return underBlock(cls, x, y, z, k);
        }
    }

    /**
     * The top block of a talus column (packed value {@code cls}, see {@link Talus}) at height y, from the rock of the
     * cliff it fell from; null where the zone leaves the biome's ground (no talus, the boulder runout mostly).
     */
    public static BlockState topBlock(short cls, int x, int y, int z, boolean humid) {
        int zone = Talus.zone(cls);
        if (zone < Talus.FINE || zone > Talus.BOULDER) return null;
        float m = mix(x, y, z);
        if (zone == Talus.BOULDER) {
            // single blocks of the cliff rock lying in the soil where the boulders run out
            return m < 0.04f ? coarse(parent(cls, x, y, z)) : null;
        }
        BlockState p = parent(cls, x, y, z);
        Family f = family(p);
        boolean patches = WorldPatches.on();
        // (white from top to foot, with patches of flints and stained rubble)
        if (patches && f == Family.CALC) return GroundPatches.stones(x, z) ? GRAVEL : CALCITE;
        BlockState fine = f.fine, cobble = f.cobble(p), block = f.block(p);
        if (humid && cobble.is(Blocks.COBBLESTONE) && mix(x, y + 7, z) < 0.4f) cobble = MOSSY;
        switch (zone) {
            case Talus.FINE:
                if (f == Family.DARK) return m < 0.55f ? GRAVEL : TUFF_S;
                if (humid && (patches ? GroundPatches.soil(x, z) : m > 0.85f)) return COARSE_DIRT;
                if (humid && patches) return fine;
                return m < 0.92f ? fine : cobble;
            case Talus.MEDIUM:
                return m < 0.5f ? fine : m < 0.82f ? cobble : block;
            default:
                return m < 0.15f ? fine : m < 0.5f ? cobble : block;
        }
    }

    /** The loose debris k blocks under the top of a talus column (fine, cobble or coarse zone). */
    public static BlockState underBlock(short cls, int x, int y, int z, int k) {
        int zone = Talus.zone(cls);
        BlockState p = parent(cls, x, y, z);
        Family f = family(p);
        BlockState fine = f == Family.CALC && WorldPatches.on() ? CALCITE : f.fine;
        if (k == 1 && zone == Talus.FINE) return f == Family.DARK ? GRAVEL : fine;
        // below: a clast-supported mass that does not fall into caves
        float m = mix(x, y, z);
        if (fine.is(Blocks.GRAVEL) || fine.is(BlockTags.SAND)) fine = f == Family.SAND ? SANDSTONE
                : f == Family.RED ? f.block(p) : COARSE_DIRT;
        return m < 0.35f ? fine : m < 0.75f ? f.cobble(p) : f.block(p);
    }

    /** The rock of the cliff the debris of a column fell from (the strata at the cliff's middle height). */
    private static BlockState parent(short cls, int x, int y, int z) {
        float res = WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale();
        BlockState b = TDSurfaceRules.sharedColumn(x, z).blockAt(y + Math.round(Talus.sourceRise(cls) / res),
                Geology.Column.ROLE_CLIFF);
        return b == null ? STONE : b;
    }

    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState(), SAND = Blocks.SAND.defaultBlockState(),
            RED_SAND = Blocks.RED_SAND.defaultBlockState(), COBBLE = Blocks.COBBLESTONE.defaultBlockState(),
            MOSSY = Blocks.MOSSY_COBBLESTONE.defaultBlockState(), STONE = Blocks.STONE.defaultBlockState(),
            SANDSTONE = Blocks.SANDSTONE.defaultBlockState(), RED_SANDSTONE = Blocks.RED_SANDSTONE.defaultBlockState(),
            TUFF_S = Blocks.TUFF.defaultBlockState(), BLACKSTONE = Blocks.BLACKSTONE.defaultBlockState(),
            COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState(), PACKED_MUD = Blocks.PACKED_MUD.defaultBlockState(),
            CALCITE = Blocks.CALCITE.defaultBlockState(), COBBLED_DEEPSLATE = Blocks.COBBLED_DEEPSLATE.defaultBlockState();

    /** How a rock breaks up: its fine scree, its cobbles and its blocks. */
    enum Family {
        HARD(GRAVEL), SAND(Blocks.SAND.defaultBlockState()), RED(Blocks.RED_SAND.defaultBlockState()),
        MUD(Blocks.COARSE_DIRT.defaultBlockState()), DARK(Blocks.GRAVEL.defaultBlockState()),
        TUFF(Blocks.TUFF.defaultBlockState()), CALC(Blocks.GRAVEL.defaultBlockState()),
        DEEP(Blocks.GRAVEL.defaultBlockState());

        final BlockState fine;

        Family(BlockState fine) {
            this.fine = fine;
        }

        BlockState cobble(BlockState p) {
            return switch (this) {
                case SAND -> SANDSTONE;
                case RED -> p.is(BlockTags.TERRACOTTA) ? p : RED_SANDSTONE;
                case MUD -> PACKED_MUD;
                case DARK -> BLACKSTONE;
                case TUFF -> TUFF_S;
                case CALC -> CALCITE;
                case DEEP -> COBBLED_DEEPSLATE;
                default -> COBBLE;
            };
        }

        BlockState block(BlockState p) {
            return switch (this) {
                case SAND -> SANDSTONE;
                case RED -> p.is(BlockTags.TERRACOTTA) ? p : RED_SANDSTONE;
                case MUD -> PACKED_MUD;
                case DEEP -> Blocks.DEEPSLATE.defaultBlockState();
                default -> coarse(p);
            };
        }
    }

    static Family family(BlockState p) {
        Block b = p.getBlock();
        if (b == Blocks.SANDSTONE || b == Blocks.SMOOTH_SANDSTONE || b == Blocks.CUT_SANDSTONE) return Family.SAND;
        if (b == Blocks.RED_SANDSTONE || b == Blocks.SMOOTH_RED_SANDSTONE || b == Blocks.CUT_RED_SANDSTONE
                || p.is(BlockTags.TERRACOTTA)) return Family.RED;
        if (b == Blocks.PACKED_MUD || b == Blocks.CLAY || b == Blocks.MUD) return Family.MUD;
        if (b == Blocks.BASALT || b == Blocks.SMOOTH_BASALT || b == Blocks.BLACKSTONE) return Family.DARK;
        if (b == Blocks.TUFF) return Family.TUFF;
        if (b == Blocks.CALCITE) return Family.CALC;
        if (b == Blocks.DEEPSLATE) return Family.DEEP;
        return Family.HARD;
    }

    /** What a block of this rock is once it has broken off a roof or a wall. */
    public static BlockState fallen(BlockState p) {
        return family(p) == Family.DEEP ? COBBLED_DEEPSLATE : coarse(p);
    }

    /** A loose block of a rock: the rock itself, ore and smooth variants as their plain host rock. */
    static BlockState coarse(BlockState p) {
        Block b = p.getBlock();
        if (b == Blocks.SMOOTH_BASALT) return Blocks.BASALT.defaultBlockState();
        if (b == Blocks.SMOOTH_SANDSTONE) return SANDSTONE;
        if (b == Blocks.SMOOTH_RED_SANDSTONE) return RED_SANDSTONE;
        if (b == Blocks.POLISHED_DIORITE) return Blocks.DIORITE.defaultBlockState();
        if (b == Blocks.STONE) return COBBLE;
        String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
        if (path.contains("_ore")) return path.startsWith("deepslate") ? COBBLED_DEEPSLATE : COBBLE;
        return p;
    }

    private static float mix(int x, int y, int z) {
        long h = x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL + y * 0x165667B19E3779F9L;
        h ^= h >>> 31;
        h *= 0xbf58476d1ce4e5b9L;
        h ^= h >>> 29;
        return (h >>> 40) / (float) (1L << 24);
    }

    private static LocalTerrainProvider.HeightmapData tileAt(int x, int z) {
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        if (provider == null) return null;
        int tile = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(tile);
        int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
        return provider.fetchHeightmap(bz, bx, bz + tile, bx + tile);
    }

    /** The packed talus value of a column (0 when none, no tile or talus off). */
    public static short classAt(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tileAt(x, z);
        if (d == null || d.talus == null) return 0;
        return d.talus[Math.floorMod(z, d.height)][Math.floorMod(x, d.width)];
    }

    /** The rock a column's talus came from at height y of the column (the column's own rock when it has no talus). */
    public static BlockState parentRock(int x, int y, int z) {
        return coarse(parent(classAt(x, z), x, y, z));
    }
}
