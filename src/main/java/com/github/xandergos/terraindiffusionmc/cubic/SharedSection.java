package com.github.xandergos.terraindiffusionmc.cubic;

import net.minecraft.core.Holder;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;

import java.lang.invoke.VarHandle;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A section that is one block all through, air, water or solid rock, and that every column of a tall world shares.
 *
 * <p>A column of 23,088 blocks has 1,443 sections, nearly all of them of this kind; as sections of their own they weigh some
 * 650 kB a column. Nobody can write to a shared one: the first other block puts a section of the column's own in its place
 * ({@link #own()}), and saving hands the shared one on without a copy. Any thread may read it.
 *
 * <p>Where the column has one biome all through, all columns with that biome share. Where a border of biomes runs through a
 * column, the same border stands in every one of its sections, so that these share within the column.
 */
public final class SharedSection extends LevelChunkSection {
    /** Columns with more sections than the game's tallest world share theirs; the others stay as the game makes them. */
    public static final int GAME_MOST = 4_064 / 16;

    /** The biomes of a section, and the shared sections that have just these. */
    private static final class Biomes {
        final PalettedContainerFactory factory;
        final Fixed<Holder<Biome>> all;
        /** The only biome, or null where there are several. */
        final Holder<Biome> one;
        final ConcurrentHashMap<BlockState, SharedSection> sections = new ConcurrentHashMap<>();

        Biomes(PalettedContainerFactory factory, Holder<Biome> one) {
            this.factory = factory;
            this.one = one;
            all = new Fixed<>(one, factory.biomeStrategy());
        }

        Biomes(PalettedContainerFactory factory, PalettedContainerRO<Holder<Biome>> several) {
            this.factory = factory;
            one = null;
            all = new Fixed<>(several, factory.biomeStrategy());
        }

        SharedSection of(BlockState block) {
            return sections.computeIfAbsent(block, b -> new SharedSection(b, this));
        }

        boolean same(PalettedContainerRO<Holder<Biome>> o) {
            for (int i = 0; i < 64; i++) if (all.get(i & 3, i >> 4, i >> 2 & 3) != o.get(i & 3, i >> 4, i >> 2 & 3)) return false;
            return true;
        }
    }

    private static final ConcurrentHashMap<Holder<Biome>, Biomes> ALL = new ConcurrentHashMap<>();

    public final BlockState block;
    /** A block that gives no light and takes at least one level from what passes: rock, water, ice. */
    final boolean dark;
    private final Biomes biomes;

    private SharedSection(BlockState block, Biomes biomes) {
        super(new Fixed<>(block, biomes.factory.blockStatesStrategy()), biomes.all);
        this.block = block;
        this.biomes = biomes;
        dark = block.getLightDampening() > 0 && block.getLightEmission() == 0 && !block.useShapeForLightOcclusion();
    }

    private static Biomes of(PalettedContainerFactory factory, Holder<Biome> biome) {
        return ALL.computeIfAbsent(biome, b -> new Biomes(factory, b));
    }

    /** The shared section of another block with the same biomes. */
    public SharedSection of(BlockState other) {
        return biomes.of(other);
    }

    /** Fills the gaps of a new column with air and lets it share what is one block all through. */
    public static void fill(PalettedContainerFactory factory, LevelChunkSection[] sections) {
        SharedSection air = of(factory, factory.defaultBiome()).of(factory.defaultBlockState());
        for (int i = 0; i < sections.length; i++) sections[i] = sections[i] == null ? air : air.shared(sections[i], sections, i);
    }

    /** The shared section with the same content as {@code s}, which belongs at {@code i} in the column, or {@code s} itself when it holds more than one block. */
    public LevelChunkSection shared(LevelChunkSection s, LevelChunkSection[] column, int i) {
        if (s instanceof SharedSection) return s;
        BlockState b = s.getBlockState(0, 0, 0);
        if (s.maybeHas(o -> o != b)) return s;
        Holder<Biome> h = s.getNoiseBiome(0, 0, 0);
        if (!s.getBiomes().maybeHas(o -> o != h)) return of(biomes.factory, h).of(b);
        // columns are filled from the bottom up
        if (i > 0 && column[i - 1] instanceof SharedSection below && below.biomes.same(s.getBiomes())) return below.of(b);
        return new Biomes(biomes.factory, s.getBiomes()).of(b);
    }

    /** A new section with the same content, for the one column that asks. */
    public LevelChunkSection own() {
        return super.copy();
    }

    /** Puts a section into a column that other threads may be reading. */
    public static void put(LevelChunkSection[] column, int i, LevelChunkSection s) {
        VarHandle.releaseFence();
        column[i] = s;
    }

    /** Whether a column without any entry here would be given this very section. */
    public boolean isDefault() {
        return block == biomes.factory.defaultBlockState() && biomes.one == biomes.factory.defaultBiome();
    }

    /** At a change of worlds: the sections belong to the registries of the world that was left. */
    public static void forget() {
        ALL.clear();
    }

    @Override
    public LevelChunkSection copy() {
        return this;
    }

    @Override
    public BlockState setBlockState(int x, int y, int z, BlockState state, boolean lock) {
        if (state == block) return state;
        throw written();
    }

    @Override
    public void read(FriendlyByteBuf buf) {
        throw written();
    }

    @Override
    public void readBiomes(FriendlyByteBuf buf) {
        throw written();
    }

    @Override
    public void fillBiomesFromNoise(BiomeResolver resolver, Climate.Sampler sampler, int x, int y, int z) {
        throw written();
    }

    private static IllegalStateException written() {
        return new IllegalStateException("A section that many columns share was written to directly; LevelChunk.setBlockState or ProtoChunk.setBlockState give the column one of its own first");
    }

    /** Content that never changes, so that readers need no lock: the game would stop with an error if a column were sent while another thread saves it. */
    private static final class Fixed<T> extends PalettedContainer<T> {
        private boolean filled;

        Fixed(T value, Strategy<T> strategy) {
            super(value, strategy);
            filled = true;
        }

        /** Biomes, 4 x 4 x 4 of them. */
        Fixed(PalettedContainerRO<T> from, Strategy<T> strategy) {
            super(from.get(0, 0, 0), strategy);
            for (int i = 1; i < 64; i++) super.getAndSetUnchecked(i & 3, i >> 4, i >> 2 & 3, from.get(i & 3, i >> 4, i >> 2 & 3));
            filled = true;
        }

        @Override
        public void acquire() {
        }

        @Override
        public void release() {
        }

        @Override
        public int onResize(int bits, T value) {
            if (filled) throw written();
            return super.onResize(bits, value);
        }

        @Override
        public T getAndSet(int x, int y, int z, T value) {
            throw written();
        }

        @Override
        public T getAndSetUnchecked(int x, int y, int z, T value) {
            throw written();
        }

        @Override
        public void set(int x, int y, int z, T value) {
            throw written();
        }

        @Override
        public void read(FriendlyByteBuf buf) {
            throw written();
        }
    }
}
