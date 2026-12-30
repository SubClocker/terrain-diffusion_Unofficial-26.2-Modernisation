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
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.material.FluidState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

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
        /** Where there are several: the same once more, to notice a change and to put it right. */
        private final Fixed<Holder<Biome>> spare;
        final ConcurrentHashMap<BlockState, SharedSection> sections = new ConcurrentHashMap<>();

        Biomes(PalettedContainerFactory factory, Holder<Biome> one) {
            this.factory = factory;
            this.one = one;
            spare = null;
            all = new Fixed<>(one, factory.biomeStrategy());
        }

        Biomes(PalettedContainerFactory factory, PalettedContainerRO<Holder<Biome>> several) {
            this.factory = factory;
            one = null;
            all = new Fixed<>(several, factory.biomeStrategy());
            spare = new Fixed<>(several, factory.biomeStrategy());
        }

        SharedSection of(BlockState block) {
            return sections.computeIfAbsent(block, b -> new SharedSection(b, this));
        }

        boolean intact() {
            return one != null ? all.get(0, 0, 0) == one : same(spare);
        }

        /** The section of a block made anew, for one that is no longer what it was made with. */
        SharedSection renew(BlockState block, boolean biomesToo) {
            if (biomesToo) return (one != null ? new Biomes(factory, one) : new Biomes(factory, spare)).of(block);
            SharedSection s = new SharedSection(block, this);
            sections.put(block, s);
            return s;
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

    /**
     * Lets a new or loaded column share what is one block all through, and fills its gaps: between two sections that are the
     * same with that very content, as {@link #save} leaves them out, all others with air.
     */
    public static void fill(PalettedContainerFactory factory, LevelChunkSection[] sections) {
        SharedSection air = of(factory, factory.defaultBiome()).of(factory.defaultBlockState()), last = null;
        int at = -1;
        for (int i = 0; i < sections.length; i++) {
            if (sections[i] == null) continue;
            LevelChunkSection s = air.shared(sections[i], last);
            Arrays.fill(sections, at + 1, i, at >= 0 && sections[at] == s ? s : air);
            sections[at = i] = s;
            if (s instanceof SharedSection h) last = h;
        }
        Arrays.fill(sections, at + 1, sections.length, air);
    }

    /**
     * Adds a section to what is saved of a column, which comes from the bottom up. A column has some 700 sections of the same rock
     * and as many of the same air; of such a run only the lowest and the highest are written, and those with light of their own.
     *
     * @return whether it was dealt with here; if not, the game adds it itself
     */
    public static boolean save(List<SerializableChunkData.SectionData> list, SerializableChunkData.SectionData d) {
        if (!(d.chunkSection() instanceof SharedSection h)) return false;
        if (h.isDefault() && d.blockLight() == null && d.skyLight() == null) return true;
        SerializableChunkData.SectionData last = list.isEmpty() ? null : list.getLast();
        if (last == null || !h.same(last.chunkSection())) return false;
        if (last.y() + 1 != d.y()) { // air was left out between two sections that are the same: it has to be named
            if (!h.isDefault()) list.add(new SerializableChunkData.SectionData(d.y() - 1, of(h.biomes.factory, h.biomes.factory.defaultBiome()).of(h.biomes.factory.defaultBlockState()), null, null));
            return false;
        }
        if (last.blockLight() != null || last.skyLight() != null || list.size() < 2 || !h.same(list.get(list.size() - 2).chunkSection())) return false;
        list.set(list.size() - 1, d);
        return true;
    }

    private boolean same(LevelChunkSection o) {
        return o == this || o instanceof SharedSection h && h.block == block && h.biomes.same(biomes.all);
    }

    /** The shared section with the same content as {@code s}, or {@code s} itself when it holds more than one block; {@code below} is the one under it, if it is shared. */
    public LevelChunkSection shared(LevelChunkSection s, LevelChunkSection below) {
        if (s instanceof SharedSection) return s;
        BlockState b = s.getBlockState(0, 0, 0);
        if (s.maybeHas(o -> o != b)) return s;
        Holder<Biome> h = s.getNoiseBiome(0, 0, 0);
        if (!s.getBiomes().maybeHas(o -> o != h)) return of(biomes.factory, h).of(b);
        if (biomes.one == null && biomes.same(s.getBiomes())) return of(b); // (what stood here had them already)
        // columns are filled from the bottom up
        if (below instanceof SharedSection q && q.biomes.same(s.getBiomes())) return q.of(b);
        return new Biomes(biomes.factory, s.getBiomes()).of(b);
    }

    /** A new section with the same content, for the one column that asks. */
    public LevelChunkSection own() {
        return good().ownCopy();
    }

    /** Not with the game's own copy: the mod Lithium counts the blocks of a section where they are counted by the game, and would find no counts in a copy. */
    private LevelChunkSection ownCopy() {
        return new LevelChunkSection(super.getStates().copy(), super.getBiomes().copy());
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

    private static final Logger LOG = LoggerFactory.getLogger(SharedSection.class);
    private static final AtomicLong NEXT_REPORT = new AtomicLong(System.nanoTime());
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    /** How often one of them was found changed; must stay 0. */
    public static final AtomicInteger BROKEN = new AtomicInteger();

    /**
     * This section, or a new one in its place if its content is no longer what it was made with. All columns of a world hold the same
     * section: if a mistake anywhere changes it, no column may be saved, sent or drawn with the wrong blocks.
     */
    private SharedSection good() {
        boolean blocks = super.getStates().get(0, 0, 0) == block, rest = biomes.intact();
        if (blocks && rest) return this;
        BROKEN.incrementAndGet();
        report(super.getStates().get(0, 0, 0), rest);
        return biomes.renew(block, !rest);
    }

    /** Each place in the code that finds one is named once, and at most three in a minute: a real fault would find it many times a second. */
    private void report(BlockState inside, boolean rest) {
        long now = System.nanoTime(), next = NEXT_REPORT.get();
        if (now - next < 0 || !NEXT_REPORT.compareAndSet(next, now + 20_000_000_000L)) return;
        String place = StackWalker.getInstance().walk(f -> f.filter(q -> !q.getClassName().startsWith(SharedSection.class.getName())).findFirst()).map(Object::toString).orElse("");
        if (REPORTED.size() < 100 && REPORTED.add(place))
            LOG.error("A section that all columns share was changed: {} in it instead of {}{}. The right content is used; please report this.",
                    inside, block, rest ? "" : ", and other biomes", new IllegalStateException("found here"));
    }

    @Override
    public BlockState getBlockState(int x, int y, int z) {
        return block;
    }

    @Override
    public FluidState getFluidState(int x, int y, int z) {
        return block.getFluidState();
    }

    @Override
    public boolean maybeHas(Predicate<BlockState> test) {
        return test.test(block);
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z) {
        return biomes.one != null ? biomes.one : super.getNoiseBiome(x, y, z);
    }

    @Override
    public PalettedContainer<BlockState> getStates() {
        SharedSection g = good();
        return g == this ? super.getStates() : g.getStates();
    }

    @Override
    public PalettedContainerRO<Holder<Biome>> getBiomes() {
        SharedSection g = good();
        return g == this ? super.getBiomes() : g.getBiomes();
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        SharedSection g = good();
        if (g == this) super.write(buf);
        else g.write(buf);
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
        private final Strategy<T> strategy;
        /** The only content, or null where there are several. */
        private final T one;
        private boolean filled;

        Fixed(T value, Strategy<T> strategy) {
            super(value, strategy);
            this.strategy = strategy;
            one = value;
            filled = true;
        }

        /** Biomes, 4 x 4 x 4 of them. */
        Fixed(PalettedContainerRO<T> from, Strategy<T> strategy) {
            super(from.get(0, 0, 0), strategy);
            this.strategy = strategy;
            one = null;
            for (int i = 1; i < 64; i++) super.getAndSetUnchecked(i & 3, i >> 4, i >> 2 & 3, from.get(i & 3, i >> 4, i >> 2 & 3));
            filled = true;
        }

        /** The game's own copy of a container of one kind keeps the very same palette, and reading a packet into that copy changes it. */
        @Override
        public PalettedContainer<T> copy() {
            return one == null ? super.copy() : new PalettedContainer<>(one, strategy);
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
