package com.github.xandergos.terraindiffusionmc.client.surf;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The surf under Iris: its mesh runs in a pack's water program. Touched only when Iris is installed. */
final class SurfIris {
    /** The pack whose programs asked for the surf's data. */
    private static String knows;

    private SurfIris() {
    }

    static VertexFormat format() {
        return IrisVertexFormats.TERRAIN;
    }

    static void assign(RenderPipeline pipeline) {
        IrisApi.getInstance().assignPipeline(pipeline, IrisProgram.TRANSLUCENT);
    }

    static boolean packInUse() {
        return IrisApi.getInstance().isShaderPackInUse();
    }

    static void packAsks() {
        knows = Iris.getCurrentPackName();
    }

    static boolean packKnows() {
        return knows != null && packInUse() && knows.equals(Iris.getCurrentPackName());
    }

    /** The number the pack gives water blocks (block.properties), 0 without. */
    static int waterId() {
        Object2IntMap<BlockState> ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        return ids == null ? 0 : Math.max(0, ids.getOrDefault(Blocks.WATER.defaultBlockState(), 0));
    }
}
