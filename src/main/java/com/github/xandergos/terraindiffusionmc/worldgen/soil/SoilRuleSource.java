package com.github.xandergos.terraindiffusionmc.worldgen.soil;

import com.github.xandergos.terraindiffusionmc.world.WorldSoils;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology;
import com.github.xandergos.terraindiffusionmc.worldgen.TDSurfaceRules;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SurfaceRules;

import java.lang.ref.WeakReference;

/**
 * Surface rule {@code terrain-diffusion-mc:soil}: wraps one of a biome's ground rules and, in worlds
 * with soil version 1 ({@link WorldSoils}), replaces generic soil with the column's soil profile
 * ({@link SoilColumn}). In classic worlds it hands back the wrapped rule itself, so they generate the
 * same blocks as before.
 *
 * <ul>
 *   <li>{@code top}: the biome's default top. A bare dirt or coarse dirt top takes the order's bare
 *   top (always a block a hoe can till); grass, sand, snow and every other top stay.</li>
 *   <li>{@code under}: the biome's under and deep layers. Generic soil (dirt, coarse dirt, rooted dirt
 *   and the old one-colour terracotta deep layers) becomes the profile, or the strata where the
 *   profile has ended. Any other layer (mud pools, desert sand, sandstone, ice ...) stays, and the
 *   column then keeps its biome's ground all the way down.</li>
 *   <li>{@code regolith}: wraps the strata below the biome layers: the regolith and the rubbly
 *   transition continue there, then the strata.</li>
 * </ul>
 *
 * <p>A column takes a profile only when its top block came from the wrapped top rule (gentle ground,
 * not under water, not scree, bare rock or a tor). Its depth is counted from that top block, so
 * cave floors and overhang undersides further down keep the strata.
 */
public final class SoilRuleSource extends SurfaceRules {
    private SoilRuleSource() {
    }

    /** The rule's codec (registered as {@code terrain-diffusion-mc:soil}). */
    public static final MapCodec<Source> CODEC = Source.CODEC_;

    /** The rule as read from the noise settings. */
    public record Source(Source.Role role, String biome, SurfaceRules.RuleSource thenRun) implements SurfaceRules.RuleSource {
    static final MapCodec<Source> CODEC_ = RecordCodecBuilder.mapCodec(i -> i.group(
            Role.CODEC.fieldOf("role").forGetter(Source::role),
            Codec.STRING.optionalFieldOf("biome", "").forGetter(Source::biome),
            SurfaceRules.RuleSource.CODEC.fieldOf("then_run").forGetter(Source::thenRun)
    ).apply(i, Source::new));

    public enum Role implements StringRepresentable {
        TOP("top"), UNDER("under"), REGOLITH("regolith");

        public static final Codec<Role> CODEC = StringRepresentable.fromEnum(Role::values);
        private final String id;

        Role(String id) {
            this.id = id;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    @Override
    public MapCodec<? extends SurfaceRules.RuleSource> codec() {
        return CODEC_;
    }

    @Override
    public SurfaceRule apply(Context context) {
        SurfaceRule inner = thenRun.apply(context);
        if (!WorldSoils.profiles()) return inner;   // classic worlds: the wrapped rule itself
        SoilCatalogue.Entry e = biome.isEmpty() ? null
                : SoilCatalogue.byPath(biome.substring(biome.indexOf(':') + 1));
        if (role != Role.REGOLITH && (e == null || e.order() == SoilOrder.NONE)) return inner;
        return new Rule(role, e, inner, context);
    }
    }

    // ---------------------------------------------------------------------------------------------

    private static final int FRESH = 0, LIVE = 1, DEAD = 2;

    private static final class Slot {
        SoilColumn column;
        /**
         * The pass over a chunk that the note is from. Weak: the thread keeps its note for as long as it lives, and the pass
         * leads to all the land round the chunk, also of a world that was closed since.
         */
        WeakReference<Object> pass = new WeakReference<>(null);
        int state;
    }

    private static final ThreadLocal<Slot> SLOT = ThreadLocal.withInitial(Slot::new);

    private static final class Rule implements SurfaceRule {
        private final Source.Role role;
        private final SoilCatalogue.Entry entry;
        private final SurfaceRule inner;
        private final Object pass;
        private final Slot slot = SLOT.get();

        Rule(Source.Role role, SoilCatalogue.Entry entry, SurfaceRule inner, Object pass) {
            this.role = role;
            this.entry = entry;
            this.inner = inner;
            this.pass = pass;
        }

        @Override
        public BlockState tryApply(int x, int y, int z) {
            BlockState b = inner.tryApply(x, y, z);
            Slot s = slot;
            SoilColumn c = s.column;
            if (c == null || c.x != x || c.z != z || !s.pass.refersTo(pass)) {
                c = new SoilColumn(x, z);
                if (!s.pass.refersTo(pass)) s.pass = new WeakReference<>(pass);
                s.column = c;
                s.state = FRESH;
            }
            if (s.state == FRESH) {
                // the first wrapped call of a column decides: only a top from the wrapped top rule takes soil
                if (role != Source.Role.TOP || b == null) {
                    s.state = DEAD;
                    return b;
                }
                s.state = LIVE;
                c.topY = y;
                c.build(entry, SoilLattice.values(x, z));
            }
            if (s.state != LIVE || c.order == SoilOrder.NONE) return b;
            int k = c.topY - y;
            switch (role) {
                case TOP:
                    if (k != 0 || b == null) return b;
                    return isBare(b) ? c.bareTop(b) : b;
                case UNDER: {
                    if (k < 1 || b == null || c.foreign) return b;
                    c.underSeen = true;
                    if (c.order == SoilOrder.CALCISOL && k == 1 && loose(b)) return b;   // the desert's own cover
                    if (!replaceable(b, k, c.order)) {
                        c.foreign = true;
                        return b;
                    }
                    BlockState p = c.blockAt(y, k);
                    return p != null ? p : TDSurfaceRules.sharedColumn(x, z).blockAt(y, Geology.Column.ROLE_UNDER);
                }
                default: {
                    if (b == null || c.foreign || !c.underSeen || !c.reaches(k)) return b;
                    BlockState p = c.blockAt(y, k);
                    return p != null ? p : b;
                }
            }
        }
    }

    private static boolean isBare(BlockState b) {
        Block k = b.getBlock();
        return k == Blocks.DIRT || k == Blocks.COARSE_DIRT;
    }

    private static boolean loose(BlockState b) {
        Block x = b.getBlock();
        return x == Blocks.SAND || x == Blocks.RED_SAND || x == Blocks.GRAVEL;
    }

    /** Generic soil a profile may replace (per order: desert sand and gravel below a one-block cover). */
    static boolean replaceable(BlockState b, int k, SoilOrder order) {
        Block x = b.getBlock();
        if (x == Blocks.DIRT || x == Blocks.COARSE_DIRT || x == Blocks.ROOTED_DIRT
                || x == Blocks.DYED_TERRACOTTA.red() || x == Blocks.DYED_TERRACOTTA.orange()) return true;
        return order == SoilOrder.CALCISOL && k >= 2 && (x == Blocks.SAND || x == Blocks.RED_SAND || x == Blocks.GRAVEL);
    }
}
