package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.cubic.TallSwitch;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.far.ScaleWorld;
import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarSnow;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowSource;
import com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The mod's own distant view: land beyond the drawn chunks, from the terrain model instead of from chunks. This class says
 * whether it is on, what there is to draw and how far; {@link FarLand} fills the land in, {@link FarIris} draws it with a
 * patched Photon.
 * <p>
 * On in worlds of 1 block = 1 metre, where no other mod can draw far land, as long as the option {@code far_land} is.
 * {@code -Dterrain-diffusion-mc.far=on} tries it in any world, {@code =hill} shows a chequered hill to try the drawing out
 * with. Everywhere else the packs hear nothing of it and nothing here does anything.
 */
public final class FarView {
    static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc/far");
    private static final String TEST = System.getProperty("terrain-diffusion-mc.far", "");
    /** Mods that draw far land of their own: the mod's stands back. */
    private static final boolean VOXY = FabricLoader.getInstance().isModLoaded("voxy"), DH = FabricLoader.getInstance().isModLoaded("distanthorizons");
    private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");
    private static final int REPORT_EVERY = 1200;

    /** Something went wrong: no more land; and again while the last of it was cleared away: nothing at all any more. */
    private static boolean broken, failed;
    private static ClientLevel level;
    private static volatile FarLand land;
    private static FarColours colours;
    /** The world is being closed: no land is asked for until the next one starts. */
    private static volatile boolean closing;
    private static FarRing[] hill;
    private static int ticks, looked, water = 0x3F76E4;
    /** Ticks from the start of the land to its first painting in the colours around the player, and between two later ones. */
    private static final int FIRST_PAINT = 100, PAINT_EVERY = 1200;

    /** Whether the overworld seen last is one of 1 block = 1 metre, and whether the packs were told of the distant view when they were loaded. */
    private static volatile boolean metres, told;

    private FarView() {
    }

    /** Called once from the client entrypoint. */
    public static void init() {
        if (DH && TallSwitch.ON) guarded(DhRest::init);
        if (VOXY || !IRIS || TEST.isEmpty() && !TallSwitch.ON) return;
        ClientTickEvents.END_CLIENT_TICK.register(FarView::tick);
        // (the picture stands still while a world is saved: its last tick would come too late to let the terrain models go)
        ServerLifecycleEvents.SERVER_STARTING.register(server -> closing = false);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            closing = true;
            FarLand l = land;
            if (l != null) l.stop();
        });
        LevelRenderEvents.START_MAIN.register(context -> {
            FarRing[] rings = rings();
            guarded(() -> {
                if (rings.length == 0) FarIris.none();
                else FarIris.draw(rings, eye());
            });
        });
        // (whichever of the two comes first after the pack has lit the ground)
        LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN.register(context -> sea());
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(context -> sea());
    }

    private static void sea() {
        if (rings().length > 0) guarded(() -> FarIris.drawSea(eye()));
    }

    private static Vec3 eye() {
        return Minecraft.getInstance().gameRenderer.mainCamera().position();
    }

    private static void guarded(Runnable draw) {
        if (failed) return;
        try {
            draw.run();
        } catch (Throwable t) {
            // (no far land is worth the game)
            failed = broken;
            broken = true;
            LOG.error("The distant view is off until the next start", t);
        }
    }

    /** The water's colour where the player is (sRGB): the sea takes it as far as the eye reaches. */
    static int waterColour() {
        return water;
    }

    private static void tick(Minecraft client) {
        ClientLevel now = client.level;
        // (another world, or the same one with other ground)
        if (land != null && (closing || now != level || broken || !land.current())) {
            land.stop();
            land = null;
        }
        level = now;
        ticks++;
        if (now == null || now.dimension() != Level.OVERWORLD) return;
        metres = client.hasSingleplayerServer() && ExactPlaces.metres(now.dimensionType());
        // (a pack is loaded with it or without it: once on the way into a world that has it, and once into the next that has not; behind the loading screen, if it is still there)
        if (wanted() != told) guarded(FarIris::reload);
        if (broken) return;
        if (!wanted()) {
            if (land != null) land.stop();
            land = null;
            return;
        }
        if (ticks % 20 == 0) water = BiomeColors.getAverageWaterColor(now, client.gameRenderer.mainCamera().blockPosition()) & 0xffffff;
        if (TEST.equals("hill")) {
            if (hill == null) hill = FarHill.rings();
            return;
        }
        if (closing || !client.hasSingleplayerServer() || !RiverWater.isActive()) return;
        // (until the player stands in the world the camera is at 0, 0: far land and its climate would be worked out there for nobody)
        if (land == null && client.gui.screen() instanceof LevelLoadingScreen) return;
        Camera c = client.gameRenderer.mainCamera();
        Vec3 p = c.position();
        double yaw = Math.toRadians(c.yRot()), aspect = (double) client.getWindow().getWidth() / Math.max(1, client.getWindow().getHeight());
        // (looking down or up the picture takes in more of the round: then all of it counts as seen)
        double half = Math.abs(c.xRot()) > 45 ? Math.PI : Math.atan(Math.tan(Math.toRadians(Math.min(150, client.options.fov().get() * 1.2)) / 2) * aspect) + 0.15;
        FarLand.Eye eye = new FarLand.Eye(p.x, p.y, p.z, -Math.sin(yaw), Math.cos(yaw), half, chunks() - 32);
        if (land == null) {
            land = new FarLand(ScaleWorld.current(), FarLand.GROUND);
            colours = new FarColours(FarGround::satellite);
            looked = 0;
            land.paint(null, snow(now, p));
            land.start(eye);
        } else {
            land.eye(eye);
            FarLand l = land;
            guarded(() -> {
                colours.look(now, (int) Math.floor(p.x), (int) Math.floor(p.z), client.options.getEffectiveRenderDistance());
                // (soon after the start, then seldom: every ring is painted anew)
                if (++looked == FIRST_PAINT || looked % PAINT_EVERY == 0) l.paint(colours.paint(), snow(now, p));
            });
            if (ticks % REPORT_EVERY == 0 && land.missing > 0) LOG.info("Distant land: {} tiles made, {} to go, gave way {} times", land.made, land.missing, land.gaveWay);
        }
    }

    private static FarSnow snow(ClientLevel level, Vec3 p) {
        SnowSource source = Snowpack.source();
        if (source == SnowSource.NONE) return null;   // (no seasons on the ground near the player either)
        double m = ScaleWorld.current().metresPerBlock();
        return new FarSnow(source, p.x * m, p.z * m, Season.doyContinuous(level.getOverworldClockTime()));
    }

    private static FarRing[] rings() {
        if (broken || level == null || level.dimension() != Level.OVERWORLD) return new FarRing[0];
        return TEST.equals("hill") ? hill == null ? new FarRing[0] : hill : land == null ? new FarRing[0] : land.rings();
    }

    /** Whether shader packs are told of a distant view (TD_FAR_VIEW): asked when a pack is loaded. */
    public static boolean wanted() {
        return !VOXY && (!DH || DhRest.free()) && (TEST.equals("hill") || TEST.equals("on") || metres && ClientSettings.farLand());
    }

    /** The mod that draws far land and would show none, or wrong land, in a world of 1 block = 1 metre, by name; null if there is none. */
    public static String inTheWay() {
        return VOXY ? "Voxy" : DH && DhRest.failed() ? "Distant Horizons" : null;
    }

    /** A world of 1 block = 1 metre is being opened on this computer: known before its first picture. */
    static void metres() {
        metres = true;
    }

    /** It has been closed. */
    static void left() {
        metres = false;
    }

    /** The packs are being loaded: whether they are to have the distant view. */
    public static boolean tell() {
        return told = wanted();
    }

    /** @return whether that is news for them */
    static boolean told() {
        return told != (told = wanted());
    }

    /** How far from the eye the outermost ring reaches at most (blocks). */
    public static int distance() {
        FarRing[] rings = rings();
        return rings.length == 0 ? 0 : (int) Math.ceil(rings[rings.length - 1].cell * FarRing.CELLS / 2);
    }

    /** How far the game's own chunks are drawn (blocks). */
    static float chunks() {
        return Minecraft.getInstance().options.getEffectiveRenderDistance() * 16f;
    }
}
