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
import net.minecraft.world.level.chunk.Strategy;

import java.lang.invoke.VarHandle;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A section that is one block and one biome all through, air or solid rock, and that every column of a tall world shares.
 *
 * <p>A column of 23,088 blocks has 1,443 sections, nearly all of them of this kind; as sections of their own they weigh some
 * 650 kB a column. Nobody can write to a shared one: the first other block puts a section of the column's own in its place
 * ({@link #own()}), and saving hands the shared one on without a copy. Any thread may read it.
 */
public final class SharedSection extends LevelChunkSection {
    /** Columns with more sections than the game's tallest world share theirs; the others stay as the game makes them. */
    public static final int GAME_MOST = 4_064 / 16;

    private record Kind(BlockState block, Holder<Biome> biome) {
    }

    private static final ConcurrentHashMap<Kind, SharedSection> ALL = new ConcurrentHashMap<>();

    public final BlockState block;
    /** A block that gives no light and takes at least one level from what passes: rock, water, ice. */
    final boolean dark;
    private final Holder<Biome> biome;
    private final PalettedContainerFactory factory;

    private SharedSection(PalettedContainerFactory factory, Kind kind) {
        super(new Fixed<>(kind.block, factory.blockStatesStrategy()), new Fixed<>(kind.biome, factory.biomeStrategy()));
        this.factory = factory;
        block = kind.block;
        dark = block.getLightDampening() > 0 && block.getLightEmission() == 0 && !block.useShapeForLightOcclusion();
        biome = kind.biome;
    }

    private static SharedSection of(PalettedContainerFactory factory, BlockState block, Holder<Biome> biome) {
        return ALL.computeIfAbsent(new Kind(block, biome), k -> new SharedSection(factory, k));
    }

    /** The shared section of another block in the same biome. */
    public SharedSection of(BlockState other) {
        return of(factory, other, biome);
    }

    /** Fills the gaps of a new column with air and lets it share what is one block and one biome all through. */
    public static void fill(PalettedContainerFactory factory, LevelChunkSection[] sections) {
        SharedSection air = of(factory, factory.defaultBlockState(), factory.defaultBiome());
        for (int i = 0; i < sections.length; i++) sections[i] = sections[i] == null ? air : air.shared(sections[i]);
    }

    /** The shared section with the same content, or {@code s} itself when it holds more than one block or biome. */
    public LevelChunkSection shared(LevelChunkSection s) {
        if (s instanceof SharedSection) return s;
        BlockState b = s.getBlockState(0, 0, 0);
        if (s.maybeHas(o -> o != b)) return s;
        Holder<Biome> h = s.getNoiseBiome(0, 0, 0);
        return s.getBiomes().maybeHas(o -> o != h) ? s : of(factory, b, h);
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
        return block == factory.defaultBlockState() && biome == factory.defaultBiome();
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

    /** One value that never changes, so that readers need no lock. */
    private static final class Fixed<T> extends PalettedContainer<T> {
        Fixed(T value, Strategy<T> strategy) {
            super(value, strategy);
        }

        @Override
        public void acquire() {
        }

        @Override
        public void release() {
        }

        @Override
        public int onResize(int bits, T value) {
            throw written();
        }

        @Override
        public void read(FriendlyByteBuf buf) {
            throw written();
        }
    }
}
