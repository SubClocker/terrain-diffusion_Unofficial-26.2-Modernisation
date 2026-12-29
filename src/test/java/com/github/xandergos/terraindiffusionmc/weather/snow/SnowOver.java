package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import java.lang.reflect.Method;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Test-only: deep snow over ground that a check has drawn, laid by the mod's own rules. */
public final class SnowOver {
    private SnowOver() {
    }

    /** The ground of a check. */
    public interface Land {
        /** The highest block of a column that is neither a plant nor in the crown of a tree. */
        int top(int x, int z);

        BlockState at(int x, int y, int z);

        /** Whether the plan of a road or a village has a column. */
        boolean trod(int x, int z);
    }

    /** Layers on the 256 columns (x | z << 4) of a chunk where the snow around is {@code depth} metres deep. */
    public static int[] layers(Land l, int x0, int z0, float depth) {
        bind();
        SnowShape.Grounds g = (x, z) -> ground(l, x, z);
        SnowShape s = SnowShape.of(g, x0, z0, 0.6);
        int[] out = new int[256];
        for (int k = 0; k < 256; k++) {
            int dx = k & 15, dz = k >> 4, x = x0 + dx, z = z0 + dz, v = g.at(x, z), n = s.holds(dx, dz) && (v & 3) != SnowShape.NONE ? SnowField.layers(s.depth(depth, dx, dz), s.most(dx, dz)) : 0;
            for (int d = 0; d < 4; d++) {   // (one layer against a wall, two against a trunk)
                int w = g.at(x + (d == 0 ? 1 : d == 1 ? -1 : 0), z + (d == 2 ? 1 : d == 3 ? -1 : 0));
                if ((w & 3) == SnowShape.BUILT && w >> 2 > v >> 2) n = Math.min(n, 1);
                else if ((w & 3) == SnowShape.NONE && w >> 2 > v >> 2) n = Math.min(n, 2);
            }
            out[k] = n;
        }
        return out;
    }

    private static boolean bound;

    /** The mod's own tags of what snow lies on, beside those of the game that the check has bound. */
    private static synchronized void bind() {
        if (bound) return;
        try {
            Method bind = Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
            bind.setAccessible(true);
            for (String name : new String[]{"snow_ground", "snow_covers"}) {
                TagKey<Block> key = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, name));
                java.util.Set<Block> in = new java.util.HashSet<>();
                read(name, in);
                for (Block b : in) {
                    Holder.Reference<Block> h = b.builtInRegistryHolder();
                    java.util.Set<TagKey<Block>> tags = new java.util.HashSet<>(h.tags().toList());
                    tags.add(key);
                    bind.invoke(h, tags);
                }
            }
        } catch (java.io.IOException | ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        if (!SnowRules.wild(Blocks.GRASS_BLOCK.defaultBlockState()) || SnowRules.wild(Blocks.OAK_PLANKS.defaultBlockState())) throw new IllegalStateException("the tags of the ground are not bound");
        bound = true;
    }

    private static void read(String name, java.util.Set<Block> to) throws java.io.IOException {
        String own = "#" + TerrainDiffusionMc.MOD_ID + ":";
        try (var in = new java.io.InputStreamReader(SnowOver.class.getResourceAsStream("/data/" + TerrainDiffusionMc.MOD_ID + "/tags/block/" + name + ".json"), java.nio.charset.StandardCharsets.UTF_8)) {
            for (var v : com.google.gson.JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("values")) {
                String n = v.isJsonObject() ? v.getAsJsonObject().get("id").getAsString() : v.getAsString();
                if (n.startsWith(own)) read(n.substring(own.length()), to);
                else if (n.startsWith("#")) {
                    TagKey<Block> all = TagKey.create(Registries.BLOCK, Identifier.parse(n.substring(1)));
                    for (Block b : BuiltInRegistries.BLOCK) if (b.builtInRegistryHolder().is(all)) to.add(b);
                } else BuiltInRegistries.BLOCK.getOptional(Identifier.parse(n)).ifPresent(to::add);
            }
        }
    }

    private static int ground(Land l, int x, int z) {
        int y = l.top(x, z);
        BlockState s = l.at(x, y, z);
        return y << 2 | (!s.getFluidState().isEmpty() || s.is(BlockTags.LOGS) ? SnowShape.NONE : SnowRules.wild(s) && !l.trod(x, z) ? SnowShape.LAND : SnowShape.BUILT);
    }
}
