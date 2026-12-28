package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.mixin.client.SoundChannelAccessor;
import com.github.xandergos.terraindiffusionmc.mixin.client.SoundEngineAccessor;
import com.github.xandergos.terraindiffusionmc.mixin.client.SoundManagerAccessor;
import com.github.xandergos.terraindiffusionmc.trees.block.BranchBlock;
import com.mojang.blaze3d.audio.Channel;
import com.mojang.logging.LogUtils;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.EXTEfx;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lets the mod Sound Physics Remastered, where it is installed, work on this mod's sounds: walls muffle them, rooms and caves
 * echo, and a hidden sound is heard from the way round the corner. That mod works a sound out once, as it starts; the long
 * sounds here are worked out again every half second or so, a few a tick, on the sound thread, because one walks and doors
 * open. While it does so, this mod's own damping by walls and shelter is off for those sounds ({@link #at}).
 * Found by name when the game runs; nothing here needs it, and nothing happens without it.
 */
public final class SoundPhysicsLink {
    private static final boolean INSTALLED = FabricLoader.getInstance().isModLoaded("sound_physics_remastered");
    /** Ticks between two workings of a sound: while the ear moves, while it stands, and for one hardly heard. */
    private static final int MOVING = 10, STANDING = 20, FAINT = 60;
    /** The filter changes by so much a tick at most (dB): a door that opens, a corner that one walks round, is no switch. */
    private static final float SHIFT = 4;
    /** Sounds worked out in a tick at most: new ones, others. */
    private static final int NEW_A_TICK = 4, A_TICK = 1;
    /** Sounds known only by their direction (the wind over the land, far surf, thunder) are put this far away (blocks). */
    public static final double OUT = 24;
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    private static final List<PlacedSound> playing = new ArrayList<>();
    private static MethodHandle work, enabled, moves, far, filter;
    private static boolean sought, on, theirs;
    private static double reach;
    private static long ticks, nanosHere, counted;
    /** Counts the changed blocks near by. */
    private static int changes;
    private static final AtomicLong nanos = new AtomicLong(), worked = new AtomicLong(), most = new AtomicLong();

    private SoundPhysicsLink() {
    }

    /** Whether that mod works on this mod's sounds now. */
    public static boolean on() {
        return on;
    }

    /** How far off a sound may be for it to work on it (blocks); 0: it does not. */
    static double reach() {
        return on ? reach : 0;
    }

    /** Whether it works on a sound at this place: it leaves out what is further off than its settings say. */
    public static boolean at(double x, double y, double z) {
        if (!on) return false;
        var p = Minecraft.getInstance().player;
        return p != null && p.distanceToSqr(x, y, z) <= reach * reach;
    }

    /**
     * The name a sound tells the engine. That mod leaves out what is called {@code ambient.}, so with the setting switched off
     * the sounds go by such a name.
     */
    static Identifier name(Identifier id) {
        return !INSTALLED || ClientSettings.soundPhysics() && (!sought || work != null) ? id : id.withPrefix("ambient.");
    }

    /** A block has changed: does it matter to a sound's way? */
    public static void changed(ClientLevel level, BlockPos pos, BlockState old, BlockState now) {
        if (on && at(pos.getX(), pos.getY(), pos.getZ()) && old.getCollisionShape(level, pos) != now.getCollisionShape(level, pos)) changes++;
    }

    static void list(PlacedSound s) {
        if (!INSTALLED || s.listed) return;
        s.listed = true;
        playing.add(s);
    }

    /** Every client tick, before the sounds are steered. */
    public static void tick(Minecraft mc) {
        if (!INSTALLED) return;
        long t0 = System.nanoTime();
        ticks++;
        boolean was = on;
        on = mc.level != null && mc.player != null && ClientSettings.soundPhysics() && find();
        try {
            if (on) {
                on = (boolean) enabled.invoke();
                theirs = (boolean) moves.invoke();
                reach = ((Number) far.invoke()).doubleValue();
            }
        } catch (Throwable e) {
            lost(e);
        }
        var channels = ((SoundEngineAccessor) ((SoundManagerAccessor) mc.getSoundManager()).terrainDiffusion$engine()).terrainDiffusion$channels();
        playing.removeIf(s -> s.isStopped() || !channels.containsKey(s));
        if (!on) {
            if (was) for (PlacedSound s : playing) {
                s.found = null;
                s.asked = -1;
            }
        } else if (theirs) {   // (its own setting for moving sounds: it asks for their places and works them out itself)
            if (ticks % 5 == 0) for (PlacedSound s : playing) start(s);
        } else if (!mc.isPaused()) {
            Vec3 ear = mc.gameRenderer.mainCamera().position();
            if (!playing.isEmpty()) {   // (has a door opened or shut?)
                PlacedSound s = playing.get((int) (ticks % playing.size()));
                boolean hidden = s.hidden;
                Vec3 own = new Vec3(s.x(), s.y(), s.z());
                if (!s.isRelative() && s.asked >= 0 && (s.looked != changes || s.eye.distanceToSqr(ear) > 0.01 || s.place.distanceToSqr(own) > 0.01)) {
                    way(mc.level, s, own, ear);
                    s.due |= s.hidden != hidden;
                }
            }
            for (PlacedSound s : playing) if (s.shifting) channels.get(s).execute(c -> shift(s, c));
            for (int n = 0, fresh = 0; n < NEW_A_TICK; n++) {
                PlacedSound next = null;
                long late = -1;
                for (PlacedSound s : playing) {
                    if (s.isRelative() || s.asked >= 0 && !s.isLooping() && s.getVolume() < 0.02f) continue;
                    long l = s.asked < 0 ? 1000 : s.due ? 999 : ticks - s.asked - (s.getVolume() < 0.01f ? FAINT : s.ear.distanceToSqr(ear) > 0.25 ? MOVING : STANDING);
                    if (l > late) {
                        late = l;
                        next = s;
                    }
                }
                if (next == null || late < 1000 && n - fresh >= A_TICK) break;
                if (late >= 1000) fresh++;
                ask(mc.level, next, channels.get(next), ear);
            }
        }
        nanosHere += System.nanoTime() - t0;
        counted++;
    }

    private static void ask(ClientLevel level, PlacedSound s, ChannelAccess.ChannelHandle channel, Vec3 ear) {
        s.asked = ticks;
        s.due = false;
        s.ear = ear;
        Vec3 own = new Vec3(s.x(), s.y(), s.z()), from = way(level, s, own, ear);
        SoundSource source = s.getSource();
        Identifier name = s.getIdentifier();
        channel.execute(c -> {
            if (!c.playing()) {   // (its file is still being read; that mod works it out as it starts)
                s.asked = -1;
                return;
            }
            long t0 = System.nanoTime();
            try {
                Vec3 at = (Vec3) work.invokeExact(((SoundChannelAccessor) c).terrainDiffusion$source(), from.x, from.y, from.z, source, name);
                s.found = bend(own, at == null ? from : at, ear);
                filtered(s, c);
            } catch (Throwable e) {
                lost(e);
            }
            long t = System.nanoTime() - t0;
            nanos.addAndGet(t);
            worked.incrementAndGet();
            most.accumulateAndGet(t, Math::max);
        });
    }

    /** That mod has set its filter for this sound at once: it is put back, and goes there in steps. */
    private static void filtered(PlacedSound s, Channel c) throws Throwable {
        if (filter == null) return;
        int f = (int) filter.invoke();
        s.wanted = new float[]{decibel(EXTEfx.alGetFilterf(f, EXTEfx.AL_LOWPASS_GAIN)), decibel(EXTEfx.alGetFilterf(f, EXTEfx.AL_LOWPASS_GAINHF))};
        if (s.now == null) s.now = s.wanted.clone();
        else shift(s, c);
    }

    private static void shift(PlacedSound s, Channel c) {
        if (s.wanted == null || !c.playing()) return;
        boolean there = true;
        for (int i = 0; i < 2; i++) {
            float d = s.wanted[i] - s.now[i];
            there &= Math.abs(d) <= SHIFT;
            s.now[i] += Math.max(-SHIFT, Math.min(SHIFT, d));
        }
        s.shifting = !there;
        try {
            int f = (int) filter.invoke();
            EXTEfx.alFilterf(f, EXTEfx.AL_LOWPASS_GAIN, (float) Math.pow(10, s.now[0] / 20));
            EXTEfx.alFilterf(f, EXTEfx.AL_LOWPASS_GAINHF, (float) Math.pow(10, s.now[1] / 20));
            AL10.alSourcei(((SoundChannelAccessor) c).terrainDiffusion$source(), EXTEfx.AL_DIRECT_FILTER, f);
        } catch (Throwable e) {
            filter = null;
        }
    }

    private static float decibel(float gain) {
        return 20 * (float) Math.log10(Math.max(gain, 0.003f));
    }

    /** Before a sound starts, where that mod works it out by itself: has it told the place its rays are to start from. */
    public static void start(PlacedSound s) {
        ClientLevel level = Minecraft.getInstance().level;
        if (!on || level == null) return;
        Vec3 own = new Vec3(s.x(), s.y(), s.z()), ear = Minecraft.getInstance().gameRenderer.mainCamera().position();
        Vec3 from = way(level, s, own, ear), heard = bend(own, from, ear), there = from.subtract(own);
        // (that mod finds the walls between the ear and the place told: the very place then, and not one on the way to it that is as
        // near as the sound's own. Only what is loud at once and softer with the distance has to be as far off as it is.)
        boolean flat = s.getAttenuation() == SoundInstance.Attenuation.NONE;
        s.begin(flat && theirs ? there : heard, flat || s.silent() && !theirs ? there : heard);
    }

    /**
     * From where that mod's rays are to start. A river, a wood, the surf or the wind is no point: where walls hide its middle
     * it is heard from the part of it that is hidden least, through the open door.
     */
    private static Vec3 way(ClientLevel level, PlacedSound s, Vec3 own, Vec3 ear) {
        Vec3 from = clear(level, s.origin == null ? own : s.origin, ear), at = from, was = s.rays;
        s.looked = changes;
        s.eye = ear;
        s.place = own;
        s.seen = 1f;
        double least = between(level, from, ear, Integer.MAX_VALUE);
        s.hidden = least > 0;
        if (least > 0 && s.wide > 0) {
            boolean one = s.spots == null;
            int n = one ? 8 : 3, all = 0, free = 0;
            for (int i = 0; i < (one ? 1 : Math.min(8, s.spots.size())); i++) {
                double[] p = one ? new double[]{from.x, from.y, from.z} : s.spots.get(i);
                double dx = ear.x - p[0], dz = ear.z - p[2], l = Math.max(1, Math.hypot(dx, dz)) * n / s.wide;
                for (int k = -n; k <= n; k++) {
                    double x = p[0] - dz / l * k, y = p[1], z = p[2] + dx / l * k;
                    int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
                    if (one && level.hasChunk(bx >> 4, bz >> 4)) y = Math.max(y, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) + 1.5);
                    Vec3 q = clear(level, new Vec3(x, y, z), ear);
                    double b = between(level, q, ear, (int) Math.ceil(least));   // (with as many walls it is no better)
                    all++;
                    boolean clear = b == 0;
                    if (clear) free++;
                    // (it stays with the opening it is heard through; with the door shut again it goes back to where it was before)
                    b += 0.01 * q.distanceTo(from) - (clear && was != null && q.distanceToSqr(was) < 2 ? 0.1 : 0);
                    if (b < least) {
                        least = b;
                        at = q;
                    }
                }
            }
            s.hidden = free == 0;
            // (no softer than through a wall, which leaves 0.74 of it there)
            if (free > 0) s.seen = (float) Math.max(0.85, Math.min(1, Math.sqrt(2.0 * free / all)));
        }
        s.rays = at;
        return at;
    }

    /**
     * Walls between a sound's place and the ear (blocks): not leaves and living wood; doors and the like as they stand. Counted
     * from the ear on, up to so many: indoors the first wall is near.
     */
    private static int between(ClientLevel level, Vec3 a, Vec3 b, int most) {
        double d = a.distanceTo(b);
        int n = 0, steps = (int) Math.ceil(2 * d);
        long own = BlockPos.containing(a).asLong(), last = own;
        for (int k = steps - 1; k > 0 && n < most; k--) {
            double t = k / (double) steps;
            POS.set(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
            if (POS.asLong() == last || POS.asLong() == own) continue;
            last = POS.asLong();
            BlockState s = level.getBlockState(POS);
            if (s.isAir() || !s.blocksMotion() || s.is(BlockTags.LEAVES) || s.getBlock() instanceof BranchBlock) continue;
            if (!s.isCollisionShapeFullBlock(level, POS)) {
                var shape = s.getCollisionShape(level, POS);
                if (shape.isEmpty() || shape.clip(a, b, POS) == null) continue;
            }
            n++;
        }
        return n;
    }

    /**
     * A place for that mod's rays: out of the ground and the water the sound was put in (what lies in a block of water is heard
     * as from under water), and past the leaves and living wood on the way to the ear, up to the first wall. That mod counts
     * each block of leaves as a quarter of a wall, which is right for a hedge and not for the crowns of a wood.
     */
    private static Vec3 clear(ClientLevel level, Vec3 own, Vec3 ear) {
        if (!level.hasChunk((int) Math.floor(own.x) >> 4, (int) Math.floor(own.z) >> 4)) return own;
        double y = own.y;
        for (int k = 0; ; k++) {
            BlockState s = level.getBlockState(POS.set(own.x, y, own.z));
            if (s.getFluidState().isEmpty() && (!s.blocksMotion() || s.is(BlockTags.LEAVES))) break;
            if (k == 4) {   // (deep in the ground: that mod's rays leave out the block it lies in)
                y = own.y;
                break;
            }
            y = Math.floor(y) + 1.2;
        }
        Vec3 from = new Vec3(own.x, y, own.z), way = ear.subtract(from);
        double d = way.length();
        if (d < 3) return y == own.y ? own : from;
        Vec3 step = way.scale(1 / d);
        int past = 0;
        for (int k = 1; k <= d - 2; k++) {
            BlockState s = level.getBlockState(POS.set(from.x + step.x * k, from.y + step.y * k, from.z + step.z * k));
            if (s.is(BlockTags.LEAVES) || s.getBlock() instanceof BranchBlock) past = k;
            else if (s.blocksMotion()) break;
        }
        return past > 0 ? from.add(step.scale(past)) : y == own.y ? own : from;
    }

    /** From the sound's own place to the one it is heard from, as far off as its own; null where they are the same. */
    private static Vec3 bend(Vec3 own, Vec3 at, Vec3 ear) {
        double d = at.distanceTo(ear);
        if (at == own || d < 0.1) return null;
        return at.subtract(ear).scale(own.distanceTo(ear) / d).add(ear).subtract(own);
    }

    /**
     * The place of a sound of which only the direction is known: out under the sky, {@link #OUT} blocks off, over whatever
     * stands or rises there, so that walls are between; its height changes slowly as one walks.
     */
    static final class Out {
        /** It comes from as far to the sides (blocks). */
        static final double WIDE = 0.8 * OUT;
        /** Height over the ear. */
        private double lift = Double.NaN;

        Vec3 at(ClientLevel level, double ex, double ey, double ez, double dx, double dy, double dz) {
            double x = ex + dx * OUT, y = ey + dy * OUT, z = ez + dz * OUT;
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            if (level.hasChunk(bx >> 4, bz >> 4)) y = Math.max(y, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) + 1.5);
            lift = Double.isNaN(lift) ? y - ey : lift + (y - ey - lift) * 0.1;
            return new Vec3(x, ey + lift, z);
        }
    }

    // ------------------------------------------------------------------

    private static boolean find() {
        if (sought) return work != null;
        sought = true;
        try {
            var look = MethodHandles.publicLookup();
            Object config = Class.forName("com.sonicether.soundphysics.SoundPhysicsMod").getField("CONFIG").get(null);
            enabled = setting(look, config, "enabled");
            moves = setting(look, config, "updateMovingSounds");
            far = setting(look, config, "maxSoundProcessingDistance");
            work = look.findStatic(Class.forName("com.sonicether.soundphysics.SoundPhysics"), "processSound", MethodType.methodType(Vec3.class,
                    int.class, double.class, double.class, double.class, SoundSource.class, Identifier.class));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            lost(e);
        }
        try {
            var f = Class.forName("com.sonicether.soundphysics.SoundPhysics").getDeclaredField("directFilter0");
            f.setAccessible(true);
            filter = MethodHandles.lookup().unreflectGetter(f);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            filter = null;   // (its filter then changes at once)
        }
        return work != null;
    }

    private static MethodHandle setting(MethodHandles.Lookup look, Object config, String name) throws ReflectiveOperationException {
        var field = config.getClass().getField(name);
        return look.unreflect(field.getType().getMethod("get")).bindTo(field.get(config));
    }

    /** That mod is not as expected: the sounds play as without it. */
    private static void lost(Throwable e) {
        if (work != null || !on) LogUtils.getLogger().warn("[terrain-diffusion] Sound Physics Remastered is not as expected; sounds play without it", e);
        work = null;
        on = false;
    }

    /** A line for /td-ambient status, null without that mod. */
    static String status() {
        if (!INSTALLED) return null;
        long n = worked.get();
        return String.format(Locale.ROOT, "Sound Physics: %s, %d placed sounds, worked out %d times (%.1f a second, %.2f ms each, %.1f at most, on the sound thread), here %.0f us a tick",
                on ? theirs ? "on (moves sounds itself)" : "on" : ClientSettings.soundPhysics() ? work == null && sought ? "not as expected" : "off there" : "off", playing.size(), n,
                counted == 0 ? 0 : 20.0 * n / counted, n == 0 ? 0 : nanos.get() / 1e6 / n, most.get() / 1e6, counted == 0 ? 0 : nanosHere / 1e3 / counted);
    }
}
