package cubicproof;

import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import com.github.xandergos.terraindiffusionmc.cubic.MetreClouds;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/** The game's own clouds in a metre world: at the weather's cloud base, and over a single block set high above it, in a column that is in view. */
final class Skies {
    /** The height the clouds get, the weather's base, the highest ground in view. */
    private static float[] heights(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> new float[]{MetreClouds.height(192.33f), WeatherShaderBridge.baseAltitudeY(), MetreClouds.highest()});
    }

    /** Says what is seen; empty when all is as it should be, else what is not. */
    static String look(ClientGameTestContext ctx, TestSingleplayerContext sp) {
        ctx.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.FANCY));
        seconds(ctx, 15);
        float[] a = heights(ctx);
        Proof.say(String.format("clouds hang at %.0f; the weather's base is at %.0f, the highest ground in view at %.0f", a[0], a[1], a[2]));
        ctx.takeScreenshot("clouds");
        BlockPos p = ctx.computeOnClient(mc -> mc.player.blockPosition()), high = new BlockPos((p.getX() >> 4 << 4) + 24, (int) a[1] + 300, (p.getZ() >> 4 << 4) + 8);
        sp.getServer().runOnServer(s -> s.overworld().setBlock(high, Blocks.STONE.defaultBlockState(), 2 | 16));
        seconds(ctx, 25);
        float[] b = heights(ctx);
        sp.getServer().runOnServer(s -> s.overworld().setBlock(high, Blocks.AIR.defaultBlockState(), 2 | 16));
        seconds(ctx, 25);
        float[] c = heights(ctx);
        Proof.say(String.format("with a block set at %d they hang at %.0f, after it is gone at %.0f", high.getY(), b[0], c[0]));
        ctx.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.OFF));
        String no = "";
        if (Math.abs(a[0] - Math.max(a[1], a[2] + 40)) > 5) no += "not at the weather's base; ";
        if (b[2] < high.getY() || b[0] < high.getY() + 35) no += "not over the block that was set; ";
        if (Math.abs(c[0] - a[0]) > 20) no += "not back again; ";
        return no;
    }

    private static void seconds(ClientGameTestContext ctx, int n) {
        for (long end = System.nanoTime() + n * 1_000_000_000L; System.nanoTime() < end; ) ctx.waitTicks(5);
    }

    private Skies() {
    }
}
