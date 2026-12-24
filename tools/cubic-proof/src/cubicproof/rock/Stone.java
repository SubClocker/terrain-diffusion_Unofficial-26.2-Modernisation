package cubicproof.rock;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldStrata;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;

import java.lang.reflect.Constructor;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** The rock of the proof: the mod's own layers and ores at 1 m a block, under level ground at y = 0. A function of the place alone; any thread may ask. */
final class Stone {
    private static final Constructor<Geology.Column> MAKE;
    /** How many were made and how long that took, on all threads. */
    static final AtomicLong COUNT = new AtomicLong(), NANOS = new AtomicLong();
    /** How often the mod had taken the world for another one, and rock would have come out differently: opening any world sets its size anew. */
    static final AtomicLong RESET = new AtomicLong();
    private static final java.lang.reflect.Field SCALE;
    private static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
    private static final Map<Long, Geology.Column[]> LAST = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Geology.Column[]> e) {
            return size() > 64;
        }
    };

    static {
        try {
            SCALE = WorldScaleManager.class.getDeclaredField("currentScale");
            SCALE.setAccessible(true);
            world(30, 0);
            MAKE = Geology.Column.class.getDeclaredConstructor(int.class, int.class, float.class, float.class, float.class);
            MAKE.setAccessible(true);
            var res = Geology.Column.class.getDeclaredField("res");
            res.setAccessible(true);
            Geology.Column c = MAKE.newInstance(0, 0, 2f, 100f, 0.1f);
            if (res.getFloat(c) != 1) throw new IllegalStateException(res.getFloat(c) + " m a block");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the rock follows from, besides the place: a real metre world has it in its save, and it must be known before the first column. */
    static void world(int scale, int sea) throws IllegalAccessException {
        synchronized (LAST) {
            SCALE.setInt(null, scale);
            WorldStrata.set(WorldStrata.FOLDED);
            HeightConverter.setWorldLimits(sea, WidePos.MIN_Y + WidePos.HEIGHT - 1);
            LAST.clear();
        }
        want = scale;
        wantSea = sea;
    }

    private static volatile int want, wantSea;

    private static boolean other() {
        return WorldScaleManager.getCurrentScale() != want || HeightConverter.seaLevel() != wantSea || !WorldStrata.folded();
    }

    private static Geology.Column[] columns(int cx, int cz) {
        if (other()) try {
            RESET.incrementAndGet();
            world(want, wantSea);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        long key = (long) cx << 32 | cz & 0xFFFFFFFFL, reset = RESET.get();
        synchronized (LAST) {
            Geology.Column[] c = LAST.get(key);
            if (c != null) return c;
        }
        Geology.Column[] c = new Geology.Column[256];
        try {
            for (int k = 0; k < 256; k++) c[k] = MAKE.newInstance((cx << 4) + (k & 15), (cz << 4) + (k >> 4), 2f, 100f, 0.1f);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        if (reset != RESET.get() || other()) return columns(cx, cz); // it changed meanwhile
        synchronized (LAST) {
            LAST.put(key, c);
        }
        return c;
    }

    static MadeRock make(PalettedContainerFactory f, LevelChunkSection standIn, int cx, int cy, int cz) {
        long t = System.nanoTime();
        Geology.Column[] c = columns(cx, cz);
        var blocks = f.createForBlockStates();
        for (int y = 0; y < 16; y++) for (int k = 0; k < 256; k++) blocks.getAndSetUnchecked(k & 15, y, k >> 4, Pauses.open((cx << 4) + (k & 15), (cy << 4) + y, (cz << 4) + (k >> 4)) ? AIR : c[k].blockAt((cy << 4) + y + wantSea));
        MadeRock m = new MadeRock(blocks, standIn.getBiomes());
        COUNT.incrementAndGet();
        NANOS.addAndGet(System.nanoTime() - t);
        return m;
    }

    /** Whether a section holds just what belongs there. */
    static boolean is(LevelChunkSection s, int cx, int cy, int cz) {
        Geology.Column[] c = columns(cx, cz);
        for (int y = 0; y < 16; y++) for (int k = 0; k < 256; k++) {
            BlockState b = Pauses.open((cx << 4) + (k & 15), (cy << 4) + y, (cz << 4) + (k >> 4)) ? AIR : c[k].blockAt((cy << 4) + y + wantSea);
            if (s.getBlockState(k & 15, y, k >> 4) != b) return false;
        }
        return true;
    }

    private Stone() {
    }
}
