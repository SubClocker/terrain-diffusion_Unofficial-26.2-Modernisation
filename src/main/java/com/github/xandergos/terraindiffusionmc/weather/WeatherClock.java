package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.WeatherTime;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * The weather's time (FINAL_ATMOSPHERE §2): SavedData {@code td_weather_clock} of the overworld, published as
 * {@link WeatherRuntime#time()}.
 *
 * <ul>
 *   <li>{@link #seconds()}: game seconds since the world started, monotonic. It moves with the game time, and a forward
 *   clock jump (sleep, {@code /time add}) adds the skipped time as a forward step; a backward one adds nothing.</li>
 *   <li>{@link #clock()}: {@code getOverworldClockTime()} at the last server tick (the date and the hour).</li>
 *   <li>{@link #generation()}: bumps on every jump, every {@code /weather} or driver forcing change and every rebuild.</li>
 * </ul>
 * A jump is a forward step of the overworld clock of more than {@value #JUMP_TICKS} ticks in one server tick, or any
 * backward step. On a jump the clock bumps the generation and asks the engines to catch up
 * ({@link WeatherRuntime.Engine#clockJump}) over the skipped weather seconds; a backward jump asks for nothing to be
 * integrated (the driver is pure, so its sample at the earlier time is bit-identical to the earlier one).
 *
 * <p>Server thread only for {@link #update}; the getters are plain volatile reads, safe from any thread.
 */
public final class WeatherClock extends SavedData implements WeatherTime {
    /** Forward steps of the overworld clock up to this many ticks per server tick are ordinary (a raised clock rate). */
    public static final int JUMP_TICKS = 200;

    private static final Codec<WeatherClock> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.DOUBLE.optionalFieldOf("seconds", 0.0).forGetter(c -> c.seconds),
            Codec.LONG.optionalFieldOf("clock", Long.MIN_VALUE).forGetter(c -> c.clock),
            Codec.LONG.optionalFieldOf("game_time", Long.MIN_VALUE).forGetter(c -> c.gameTime),
            Codec.LONG.optionalFieldOf("generation", 0L).forGetter(c -> c.generation),
            Codec.LONG.optionalFieldOf("jumps", 0L).forGetter(c -> c.jumps)
    ).apply(i, WeatherClock::new));

    public static final SavedDataType<WeatherClock> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "td_weather_clock"),
            WeatherClock::new, CODEC, null);

    private volatile double seconds;
    private volatile long clock;
    private volatile long gameTime;
    private volatile long generation;
    private volatile long jumps;
    /** The last jump seen: from and to weather seconds, and whether it went backward (for /td-weather and J1). */
    private volatile double lastJumpFrom = Double.NaN, lastJumpTo = Double.NaN;
    private volatile long lastJumpClockDelta;

    private WeatherClock() {
        this(0.0, Long.MIN_VALUE, Long.MIN_VALUE, 0L, 0L);
    }

    private WeatherClock(double seconds, long clock, long gameTime, long generation, long jumps) {
        this.seconds = seconds;
        this.clock = clock;
        this.gameTime = gameTime;
        this.generation = generation;
        this.jumps = jumps;
    }

    /** The overworld's clock, loaded or made, and installed in {@link WeatherRuntime} (server thread). */
    public static WeatherClock attach(ServerLevel overworld) {
        WeatherClock c = overworld.getDataStorage().computeIfAbsent(TYPE);
        if (WeatherRuntime.time() != c) WeatherRuntime.setTime(c);
        return c;
    }

    /** Removes the clock from the runtime (server stop). */
    public static void detach() {
        if (WeatherRuntime.time() instanceof WeatherClock) WeatherRuntime.setTime(null);
    }

    /** The clock installed now, or null. */
    public static WeatherClock current() {
        return WeatherRuntime.time() instanceof WeatherClock c ? c : null;
    }

    /**
     * Once per server tick, before the engines tick: follows the game time and the overworld clock, and handles a
     * jump. Returns true when this tick was a jump.
     */
    public boolean update(ServerLevel overworld) {
        long gt = overworld.getGameTime(), clk = overworld.getOverworldClockTime();
        if (clock == Long.MIN_VALUE || gameTime == Long.MIN_VALUE) {   // a new world, or one from before the clock
            clock = clk;
            gameTime = gt;
            seconds = Math.max(seconds, gt / 20.0);
            setDirty();
            return false;
        }
        long dGt = Math.max(0, gt - gameTime);
        if (gt < gameTime) dGt = 0;   // a reload with an older game time: the weather's time never runs back
        long dClk = clk - clock;
        double before = seconds;
        double after = before + dGt / 20.0;
        boolean jump = dClk < 0 || dClk - dGt > JUMP_TICKS;
        if (jump && dClk > dGt) after += (dClk - dGt) / 20.0;   // skipped time counts as a forward step
        seconds = after;
        clock = clk;
        gameTime = gt;
        if (jump) {
            jumps++;
            lastJumpFrom = before;
            lastJumpTo = after;
            lastJumpClockDelta = dClk;
            bump();
            double from = before + dGt / 20.0;
            if (after > from) {
                WeatherRuntime.regionalEngine().clockJump(from, after);
                WeatherRuntime.microEngine().clockJump(from, after);
            } else {
                WeatherRuntime.regionalEngine().clockJump(from, from);
                WeatherRuntime.microEngine().clockJump(from, from);
            }
        }
        if (dGt > 0 && gt % 200 == 0) setDirty();
        if (jump) setDirty();
        return jump;
    }

    /** A new generation: caches and engines treat everything before as stale (forcing changes, rebuilds). */
    public void bump() {
        generation++;
        setDirty();
    }

    @Override
    public double seconds() {
        return seconds;
    }

    @Override
    public long clock() {
        return clock;
    }

    @Override
    public long generation() {
        return generation;
    }

    /** Jumps seen since the world began. */
    public long jumps() {
        return jumps;
    }

    /** The last jump: {from s, to s, clock delta in ticks}; NaNs before the first. */
    public double[] lastJump() {
        return new double[]{lastJumpFrom, lastJumpTo, lastJumpClockDelta};
    }
}
