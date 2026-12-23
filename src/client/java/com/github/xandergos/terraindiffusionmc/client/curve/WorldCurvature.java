package com.github.xandergos.terraindiffusionmc.client.curve;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings.WorldCurve;
import com.github.xandergos.terraindiffusionmc.client.shader.ShaderPackInstaller;
import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.joml.Vector2f;

/**
 * World Curvature: the drawn ground sinks with its distance from the eye, by d^2 / (2 R), as on the round Earth. Only
 * the picture: the world, its collisions and its maps stay flat. This class says how much, every tick; the drawing is
 * done by whoever draws the ground: a patched Photon or the mod's own pack (td_drop in td_weather.glsl, uniform
 * uWorldCurve), Voxy ({@link VoxyCurve}) and Distant Horizons without a pack ({@link DhCurve}).
 * <p>
 * Things drawn at one place by different programs must sink alike. So "Stronger" is only for a pack that draws all of
 * it; ground drawn by the game itself stays flat (its own shaders have no such step), and the far ground beyond it then
 * sinks by the real curve at most, a step of a tenth of a block or less where they meet at the usual scales.
 */
public final class WorldCurvature {
    /** Twice the Earth's mean radius (m); td_weather.glsl's clouds lie on the same sphere. */
    public static final double TWICE_RADIUS = 2 * 6.371e6;
    /**
     * Stronger: the Earth's radius as so many times the drawn distance. The ground at the edge of the drawn world then
     * lies 2 % of its distance lower (10 blocks at 512, 160 at 8192) and the horizon falls inside the drawn world for an
     * eye less than that above the sea.
     */
    static final double STRONGER_RADII = 25;
    /** Stronger: at least this many times the real curve; the drop grows no more past this many drawn distances. */
    private static final double STRONGER_LEAST = 2, STRONGER_END = 1.5;
    private static final float NO_END = 1e18f;
    private static final int CHECK_EVERY = 20, REPORT_AFTER = 600;
    private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");

    /** 1 / (2 R) per block and the squared distance where the drop ends, for the ground of a pack and for far ground. */
    private static float ground, groundEnd = NO_END, far, farEnd = NO_END;
    private static ShaderPackInstaller.Curve pack = ShaderPackInstaller.Curve.NONE;
    private static ClientLevel known;
    private static int ticks, flatTicks;

    private WorldCurvature() {
    }

    /** Called once from the client entrypoint. */
    public static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(WorldCurvature::tick);
    }

    private static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null) {
            known = null;
            set(0, 0, NO_END);
            return;
        }
        if (ticks++ % CHECK_EVERY == 0) pack = IRIS ? packCurve() : ShaderPackInstaller.Curve.NONE;
        WorldCurve setting = ClientSettings.worldCurve();
        double real = setting == WorldCurve.OFF ? 0 : real(client, level);
        if (real <= 0) {
            set(0, 0, NO_END);
            return;
        }
        // Voxy draws the distance and could not be given the curve (or has not drawn yet): the ground before it stays flat with it
        boolean flatVoxy = WeatherShaderBridge.voxyDistance() > 0 && !VoxyCurve.bends();
        if (!flatVoxy) flatTicks = 0;
        else if (++flatTicks == REPORT_AFTER) VoxyCurve.report();
        if (pack == ShaderPackInstaller.Curve.FULL && setting == WorldCurve.STRONGER && !flatVoxy) {
            double reach = Math.max(128, WeatherShaderBridge.renderDistance()), end = STRONGER_END * reach;
            double k = stronger(real, reach);
            set(k, k, (float) (end * end));
        } else {
            set(pack == ShaderPackInstaller.Curve.NONE || flatVoxy ? 0 : real, real, NO_END);
        }
    }

    /** How much lower the ground of a pack is drawn (blocks) at a squared distance: td_drop. */
    public static double drop(double squared) {
        return ground * Math.min(squared, groundEnd);
    }

    /** 1 / (2 R) per block for "Stronger", with the world drawn out to {@code reach} blocks. */
    static double stronger(double real, double reach) {
        return Math.max(1 / (2 * STRONGER_RADII * reach), STRONGER_LEAST * real);
    }

    private static void set(double kGround, double kFar, float end) {
        ground = (float) kGround;
        far = (float) kFar;
        groundEnd = farEnd = end;
    }

    /** 1 / (2 R) per block of the real Earth at this world's scale; 0 where there is no Earth (other worlds and dimensions). */
    private static double real(Minecraft client, ClientLevel level) {
        if (level.dimension() != Level.OVERWORLD) return 0;
        if (level != known) {
            if (!ClientWeather.active() && !LocalSun.active(level) && !(client.hasSingleplayerServer() && RiverWater.isActive())) return 0;
            known = level;
        }
        return (ClientWeather.active() ? ClientWeather.metresPerBlock() : WorldPlanet.metresPerBlock()) / TWICE_RADIUS;
    }

    private static ShaderPackInstaller.Curve packCurve() {
        try {
            return PackCurve.now();
        } catch (Throwable t) {   // another Iris: a pack we know nothing of
            return ShaderPackInstaller.Curve.NONE;
        }
    }

    /** uWorldCurve: 1 / (2 R) per block for all a shader pack draws, 0 flat; the squared distance where the drop ends. */
    public static Vector2f forPack() {
        return new Vector2f(ground, groundEnd);
    }

    /** The same for far ground that Voxy or Distant Horizons draw with their own vertex programs. */
    public static float far() {
        return far;
    }

    public static float farEnd() {
        return farEnd;
    }

    /**
     * How much wider the view must be for deciding what is out of sight (radians): what stands above the picture's upper
     * edge may sink into it, and chunks are tested where they really are. The real curve stays below a pixel or two.
     */
    public static double cullingAngle() {
        if (ground <= 0f || groundEnd >= NO_END) return 0;
        double angle = ground * Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0 * Math.sqrt(2);
        return angle > 0.002 ? angle : 0;
    }
}
