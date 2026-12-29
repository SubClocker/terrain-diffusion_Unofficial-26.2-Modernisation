package cubicproof.trace;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * -Dtd.watch=x,y,z;x,y,z: who sets these blocks while the world is made. Every change of one of them is printed with the way to it through the
 * program, and what stands there after each step of its chunk. In the chunks of these places every block of ground that a step takes out is
 * counted by who does it, with its place.
 */
public final class Watch {
    public static final boolean ON = System.getProperty("td.watch") != null;
    private static final long[] AT = places();
    private static final Map<String, String> LAST = new ConcurrentHashMap<>();
    private static final Map<String, StringBuilder> DUG = new TreeMap<>();

    private static long[] places() {
        if (!ON) return new long[0];
        String[] p = System.getProperty("td.watch").split(";");
        long[] out = new long[3 * p.length];
        for (int i = 0; i < p.length; i++) for (int k = 0; k < 3; k++) out[3 * i + k] = Long.parseLong(p[i].split(",")[k].trim());
        return out;
    }

    /** A block is about to be set. */
    public static void set(BlockGetter level, BlockPos p, BlockState b) {
        for (int i = 0; i < AT.length; i += 3) {
            if (AT[i] >> 4 != p.getX() >> 4 || AT[i + 2] >> 4 != p.getZ() >> 4) continue;
            BlockState old = level.getBlockState(p);
            if (p.getX() == AT[i] && p.getY() == AT[i + 1] && p.getZ() == AT[i + 2]) {
                System.out.println("[watch] " + p.toShortString() + ": " + old + " becomes " + b + " by " + way(14));
            }
            if (old.isSolidRender() && !b.isSolidRender()) {
                synchronized (DUG) {
                    DUG.computeIfAbsent(way(3) + " puts " + b, k -> new StringBuilder()).append(p.getX()).append(' ').append(p.getY()).append(' ').append(p.getZ()).append("; ");
                }
            }
            return;
        }
    }

    /** A step of a chunk is done. */
    public static void after(String step, BlockGetter chunk, int cx, int cz) {
        for (int i = 0; i < AT.length; i += 3) {
            if (AT[i] >> 4 != cx || AT[i + 2] >> 4 != cz) continue;
            StringBuilder s = new StringBuilder();
            for (int dy = 2; dy >= -2; dy--) s.append(' ').append(chunk.getBlockState(new BlockPos((int) AT[i], (int) AT[i + 1] + dy, (int) AT[i + 2])).getBlock().getDescriptionId().replaceAll(".*\\.", ""));
            System.out.println("[watch] " + AT[i] + ", " + AT[i + 1] + ", " + AT[i + 2] + " after " + step + ", from two above to two below:" + s);
        }
    }

    /** The calls that led here, without this class and the hooks. */
    private static String way(int most) {
        StringBuilder s = new StringBuilder();
        int n = 0;
        for (StackTraceElement e : new Throwable().getStackTrace()) {
            String c = e.getClassName();
            if (c.startsWith("cubicproof") || e.getMethodName().contains("cubicproof") || e.getMethodName().contains("setBlock") || e.getMethodName().contains("mixinextras")) continue;
            if (n++ == most) break;
            s.append(n == 1 ? "" : " < ").append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
        }
        return s.toString();
    }

    /** Who took ground out in the chunks looked at, and where. */
    public static void tell() {
        synchronized (DUG) {
            System.out.println("[watch] ground taken out in the chunks of these places, by " + DUG.size() + " ways");
            DUG.forEach((k, v) -> System.out.println("[watch] " + k + ": " + v));
        }
    }
}
