package com.github.xandergos.terraindiffusionmc.client.far;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The mod's own distant view: land beyond the drawn chunks, from the terrain model instead of from chunks. This class says
 * whether it is on, what there is to draw and how far; {@link FarIris} draws it with a patched Photon.
 * <p>
 * Being built: the only land there is so far is a chequered hill for trying out the drawing
 * ({@code -Dterrain-diffusion-mc.far=hill}); without that option nothing here does anything.
 */
public final class FarView {
    static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc/far");
    private static final String TEST = System.getProperty("terrain-diffusion-mc.far", "");
    /** Mods that draw far land of their own: the mod's stands back. */
    private static final boolean OTHER = FabricLoader.getInstance().isModLoaded("distanthorizons") || FabricLoader.getInstance().isModLoaded("voxy");
    private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");

    private static boolean broken;
    private static FarRing[] rings = {};

    private FarView() {
    }

    /** Called once from the client entrypoint. */
    public static void init() {
        if (!wanted() || !IRIS) return;
        LevelRenderEvents.START_MAIN.register(context -> {
            ClientLevel level = Minecraft.getInstance().level;
            if (broken || level == null || level.dimension() != Level.OVERWORLD) return;
            if (rings.length == 0) rings = new FarRing[]{FarHill.ring()};
            try {
                FarIris.draw(rings, Minecraft.getInstance().gameRenderer.mainCamera().position());
            } catch (Throwable t) {
                // (no far hill is worth the game)
                broken = true;
                LOG.error("The distant view is off until the next start", t);
            }
        });
    }

    /** Whether shader packs are told of a distant view (TD_FAR_VIEW): asked when a pack is loaded. */
    public static boolean wanted() {
        return !OTHER && TEST.equals("hill");
    }

    /** Whether there is far land in the picture now. */
    static boolean drawn() {
        return !broken && rings.length > 0;
    }

    /** How far from the eye the outermost ring reaches at most (blocks). */
    public static int distance() {
        double d = 0;
        for (FarRing r : rings) d = Math.max(d, r.cell * FarRing.CELLS / 2.0);
        return (int) Math.ceil(d);
    }

    /** How far the game's own chunks are drawn (blocks). */
    static float chunks() {
        return Minecraft.getInstance().options.getEffectiveRenderDistance() * 16f;
    }
}
