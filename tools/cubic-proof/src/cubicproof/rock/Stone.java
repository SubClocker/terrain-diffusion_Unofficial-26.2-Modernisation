package cubicproof.rock;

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
    private static final int SEA;
    /** How many were made and how long that took, on all threads. */
    static final AtomicLong COUNT = new AtomicLong(), NANOS = new AtomicLong();
    private static final Map<Long, Geology.Column[]> LAST = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Geology.Column[]> e) {
            return size() > 64;
        }
    };

    static {
        try {
            for (var f : WorldScaleManager.class.getDeclaredFields())
                if (f.getName().equals("currentScale")) {
                    f.setAccessible(true);
                    f.setInt(null, 30);
                }
            WorldStrata.set(WorldStrata.FOLDED);
            MAKE = Geology.Column.class.getDeclaredConstructor(int.class, int.class, float.class, float.class, float.class);
            MAKE.setAccessible(true);
            var res = Geology.Column.class.getDeclaredField("res");
            var sea = Geology.Column.class.getDeclaredField("sea");
            res.setAccessible(true);
            sea.setAccessible(true);
            Geology.Column c = MAKE.newInstance(0, 0, 2f, 100f, 0.1f);
            if (res.getFloat(c) != 1) throw new IllegalStateException(res.getFloat(c) + " m a block");
            SEA = sea.getInt(c);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Geology.Column[] columns(int cx, int cz) {
        long key = (long) cx << 32 | cz & 0xFFFFFFFFL;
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
        synchronized (LAST) {
            LAST.put(key, c);
        }
        return c;
    }

    static MadeRock make(PalettedContainerFactory f, LevelChunkSection standIn, int cx, int cy, int cz) {
        long t = System.nanoTime();
        Geology.Column[] c = columns(cx, cz);
        var blocks = f.createForBlockStates();
        for (int y = 0; y < 16; y++) for (int k = 0; k < 256; k++) blocks.getAndSetUnchecked(k & 15, y, k >> 4, c[k].blockAt((cy << 4) + y + SEA));
        MadeRock m = new MadeRock(blocks, standIn.getBiomes());
        COUNT.incrementAndGet();
        NANOS.addAndGet(System.nanoTime() - t);
        return m;
    }

    /** Whether a section holds just what belongs there. */
    static boolean is(LevelChunkSection s, int cx, int cy, int cz) {
        Geology.Column[] c = columns(cx, cz);
        for (int y = 0; y < 16; y++) for (int k = 0; k < 256; k++) {
            BlockState b = c[k].blockAt((cy << 4) + y + SEA);
            if (s.getBlockState(k & 15, y, k >> 4) != b) return false;
        }
        return true;
    }

    private Stone() {
    }
}
