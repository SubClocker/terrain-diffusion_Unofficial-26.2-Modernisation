package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * How high the game's own clouds hang in a metre world. Elsewhere they hang at one height for ever, 129 blocks over the sea; at a metre a
 * block that is in the middle of every hill. Here it is the base of the clouds that the weather works out (metres over the sea, so blocks),
 * but over the highest ground in view: these clouds are a flat sheet and would cut through a mountain.
 */
public final class MetreClouds {
    /** Blocks between the highest ground and the sheet. The ground is looked at once in every column of 16 blocks. */
    private static final int OVER = 40;
    /** Seconds in which the sheet goes about two thirds of its way, and from how far (blocks) it does not glide but is there. */
    private static final double GLIDE = 3, JUMP = 2_000;
    private static ClientLevel level;
    private static int highest;
    private static double now;
    private static long looked, moved;

    private MetreClouds() {
    }

    /** @param game what the game has in mind, and gets in every other world */
    public static float height(float game) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel l = mc.level;
        if (l == null || !TallWorlds.tall(l)) return game;
        long t = System.nanoTime();
        boolean fresh = l != level;
        if (fresh || t - looked > 1_000_000_000L) {
            level = l;
            looked = t;
            highest = highest(l, mc);
        }
        double want = Math.max(WeatherShaderBridge.baseAltitudeY(), highest + OVER);
        if (fresh || Math.abs(want - now) > JUMP) now = want;
        else now += (want - now) * (1 - Math.exp((moved - t) / 1e9 / GLIDE));
        moved = t;
        return (float) now;
    }

    /** The highest ground in view as it was last looked at, for the checks. */
    public static int highest() {
        return highest;
    }

    private static int highest(ClientLevel l, Minecraft mc) {
        var eye = mc.gameRenderer.mainCamera().blockPosition();
        int x = SectionPos.blockToSectionCoord(eye.getX()), z = SectionPos.blockToSectionCoord(eye.getZ()), r = mc.options.getEffectiveRenderDistance(), top = l.getSeaLevel();
        for (int i = -r; i <= r; i++) {
            for (int j = -r; j <= r; j++) {
                LevelChunk c = l.getChunkSource().getChunkNow(x + i, z + j);
                if (c != null) top = Math.max(top, c.getHeight(Heightmap.Types.WORLD_SURFACE, 8, 8));
            }
        }
        return top;
    }
}
