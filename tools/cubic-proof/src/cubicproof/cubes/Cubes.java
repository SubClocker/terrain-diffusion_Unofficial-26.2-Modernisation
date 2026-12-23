package cubicproof.cubes;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * The cubes of one level: which are asked for, made, put into their columns, ticking, sent and let go. All of it runs on the
 * server's thread; only the making does not. The columns stay in the game's hands: this only asks them for their state.
 */
public final class Cubes {
    public static final boolean ON = Boolean.getBoolean("td.cubes");
    static final int R = Integer.getInteger("td.cubes.r", 6), DELAY = Integer.getInteger("td.cubes.delay", 150);
    public static volatile Cubes server;

    static final class Column {
        final LevelChunk chunk;
        int lo = 1, hi;

        Column(LevelChunk chunk) {
            this.chunk = chunk;
        }
    }

    static final class Cube {
        final int x, y, z;
        final int asked;
        LevelChunkSection section;
        /** How many of the 26 cubes around it are loaded. */
        int around;
        boolean sent, changed;

        Cube(int x, int y, int z, int asked) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.asked = asked;
        }
    }

    record Made(Cube cube, LevelChunkSection section) {
    }

    final ServerLevel level;
    final PalettedContainerFactory factory;
    final SleepingSection sleeping;
    final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    final Long2ObjectOpenHashMap<Cube> cubes = new Long2ObjectOpenHashMap<>();
    /** Changed cubes that were let go (in place of a file); they stay here until they stand in a column again. */
    final Long2ObjectOpenHashMap<LevelChunkSection> kept = new Long2ObjectOpenHashMap<>();
    /** Block and fluid ticks that came due in a cube that does not tick. */
    final Long2ObjectOpenHashMap<List<Runnable>> parked = new Long2ObjectOpenHashMap<>();
    final ConcurrentLinkedQueue<Made> made = new ConcurrentLinkedQueue<>();
    private SectionPos at;
    private boolean moved;
    int ticks;

    // what the test reads
    int loaded, most, late, homeless, longest, missedPlayer, wentSent, bytes, parkedCount, refused, frozen;
    final Map<String, Integer> readers = new TreeMap<>(), writers = new TreeMap<>();
    final List<String> faults = new ArrayList<>();

    public Cubes(ServerLevel level) {
        this.level = level;
        factory = PalettedContainerFactory.create(level.registryAccess());
        sleeping = new SleepingSection(factory);
    }

    public static Cubes of(Level level) {
        Cubes c = server;
        return c != null && c.level == level ? c : null;
    }

    // ---- columns come and go as the game decides

    void columnLoaded(LevelChunk chunk) {
        LevelChunkSection[] s = chunk.getSections();
        java.util.Arrays.fill(s, sleeping);
        if (columns.put(chunk.getPos().pack(), new Column(chunk)) != null) faults.add("column loaded twice " + chunk.getPos());
        moved = true;
    }

    void columnState() {
        moved = true;
    }

    void columnUnloaded(LevelChunk chunk) {
        Column c = columns.remove(chunk.getPos().pack());
        if (c == null || c.chunk != chunk) faults.add("an unknown column left " + chunk.getPos());
        else for (int y = c.lo; y <= c.hi; y++) letGo(chunk.getPos().x(), y, chunk.getPos().z(), chunk);
    }

    // ---- once a tick

    void tick() {
        ticks++;
        if (level.players().isEmpty()) return;
        ServerPlayer p = level.players().getFirst();
        SectionPos now = SectionPos.of(p.blockPosition());
        if (moved || !now.equals(at)) {
            at = now;
            moved = false;
            for (Column c : columns.values()) demand(c);
        }
        for (Made m; (m = made.poll()) != null; ) putIn(m);
        send(p);
        most = Math.max(most, loaded);
    }

    /** Asks for the part of a column that lies in the sphere around the player and lets the rest go. */
    private void demand(Column c) {
        int x = c.chunk.getPos().x(), z = c.chunk.getPos().z(), d = (x - at.x()) * (x - at.x()) + (z - at.z()) * (z - at.z());
        int lo = 1, hi = 0;
        if (d <= R * R && c.chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL)) {
            int h = (int) Math.sqrt(R * R - d);
            lo = Math.max(at.y() - h, level.getMinSectionY());
            hi = Math.min(at.y() + h, level.getMaxSectionY());
        }
        int oldLo = c.lo, oldHi = c.hi;
        c.lo = lo;
        c.hi = hi;
        for (int y = oldLo; y <= oldHi; y++) if (y < lo || y > hi) letGo(x, y, z, c.chunk);
        for (int y = lo; y <= hi; y++) if (y < oldLo || y > oldHi) ask(x, y, z);
    }

    private void ask(int x, int y, int z) {
        Cube c = new Cube(x, y, z, ticks);
        if (cubes.put(SectionPos.asLong(x, y, z), c) != null) faults.add("cube asked for twice " + x + " " + y + " " + z);
        LevelChunkSection old = kept.get(SectionPos.asLong(x, y, z));
        c.changed = old != null;
        // as if from a disk: a while later, and not in the order asked for
        CompletableFuture.runAsync(() -> made.add(new Made(c, old != null ? old : CubeLand.make(factory, x, y, z))),
                CompletableFuture.delayedExecutor(ThreadLocalRandom.current().nextInt(1 + DELAY), TimeUnit.MILLISECONDS, Util.backgroundExecutor()));
    }

    private void putIn(Made m) {
        Cube c = m.cube;
        long key = SectionPos.asLong(c.x, c.y, c.z);
        if (cubes.get(key) != c) { // let go meanwhile
            late++;
            return;
        }
        Column col = columns.get(ChunkPos.pack(c.x, c.z));
        if (col == null) {
            homeless++;
            return;
        }
        kept.remove(key);
        c.section = m.section;
        col.chunk.getSections()[level.getSectionIndexFromSectionY(c.y)] = m.section;
        loaded++;
        longest = Math.max(longest, ticks - c.asked);
        around(c, 1);
    }

    /** Tells the 26 cubes around that this one came (+1) or goes (-1); a cube with all of them wakes. */
    private void around(Cube c, int by) {
        int n = 0;
        for (int i = 0; i < 27; i++) {
            if (i == 13) continue;
            Cube o = cubes.get(SectionPos.asLong(c.x + i % 3 - 1, c.y + i / 9 - 1, c.z + i / 3 % 3 - 1));
            if (o == null || o.section == null) continue;
            n++;
            o.around += by;
            if (o.around == 26 && by > 0) wake(o);
        }
        c.around = n;
        if (n == 26 && by > 0) wake(c);
    }

    private void wake(Cube c) {
        List<Runnable> l = parked.remove(SectionPos.asLong(c.x, c.y, c.z));
        if (l != null) l.forEach(Runnable::run);
    }

    private void letGo(int x, int y, int z, LevelChunk chunk) {
        long key = SectionPos.asLong(x, y, z);
        Cube c = cubes.remove(key);
        if (c == null) {
            faults.add("a cube to let go was not there " + x + " " + y + " " + z);
            return;
        }
        if (c.section == null) return;
        LevelChunkSection[] s = chunk.getSections();
        int i = level.getSectionIndexFromSectionY(y);
        if (s[i] != c.section) faults.add("another section stood in the column at " + x + " " + y + " " + z);
        s[i] = sleeping;
        loaded--;
        around(c, -1);
        if (c.changed) kept.put(key, c.section);
        if (c.sent) for (ServerPlayer p : level.players()) ServerPlayNetworking.send(p, new CubePayload(x, y, z, null));
    }

    // ---- the client

    private void send(ServerPlayer p) {
        for (Cube c : cubes.values()) {
            if (c.section == null || c.sent) continue;
            if (!p.getChunkTrackingView().contains(c.x, c.z) || p.connection.chunkSender.isPending(ChunkPos.pack(c.x, c.z))) continue;
            byte[] b = CubePayload.bytes(c.section);
            c.sent = true;
            wentSent++;
            bytes += b.length;
            ServerPlayNetworking.send(p, new CubePayload(c.x, c.y, c.z, b));
        }
    }

    /** The game will send this column again: its cubes too. */
    public void columnToSend(ChunkPos pos) {
        Column c = columns.get(pos.pack());
        if (c != null) for (int y = c.lo; y <= c.hi; y++) {
            Cube q = cubes.get(SectionPos.asLong(pos.x(), y, pos.z()));
            if (q != null) q.sent = false;
        }
    }

    // ---- what the game asks

    public Cube at(BlockPos p) {
        return cubes.get(SectionPos.asLong(p));
    }

    public boolean isLoaded(BlockPos p) {
        Cube c = at(p);
        return level.isOutsideBuildHeight(p) || c != null && c.section != null;
    }

    public boolean ticks(BlockPos p, FullChunkStatus need) {
        Cube c = at(p);
        if (c == null || c.section == null || c.around < 26) return false;
        Column col = columns.get(ChunkPos.pack(c.x, c.z));
        return col != null && col.chunk.getFullStatus().isOrAfter(need);
    }

    public void park(BlockPos p, Runnable again) {
        parkedCount++;
        parked.computeIfAbsent(SectionPos.asLong(p), k -> new ArrayList<>()).add(again);
    }

    public void frozen() {
        frozen++;
    }

    public void changed(BlockPos p) {
        Cube c = at(p);
        if (c != null) c.changed = true;
    }

    /** The first three calls outside the plain getters that lead to a sleeping cube. */
    private static String who() {
        return StackWalker.getInstance().walk(s -> s.filter(f -> !f.getClassName().startsWith("cubicproof") && !f.getMethodName().contains("cubicproof"))
                .filter(f -> !(f.getClassName().endsWith(".LevelChunk") || f.getClassName().endsWith(".Level") && f.getMethodName().matches("getBlockState|getFluidState|setBlock.*")))
                .limit(3).map(f -> f.getClassName().replaceAll(".*\\.", "") + "." + f.getMethodName()).toList()).toString();
    }

    private int reads;

    public void sleepingRead() {
        if (!level.getServer().isSameThread()) return;
        if (reads++ > 20_000 && (reads & 255) != 0) return;
        readers.merge(who(), reads > 20_000 ? 256 : 1, Integer::sum);
    }

    public void sleepingWrite(BlockPos p) {
        refused++;
        writers.merge(who(), 1, Integer::sum);
    }

    // ---- checks

    /** Compares every count and state with one made afresh. */
    void check(String when) {
        int n = 0;
        for (Cube c : cubes.values()) {
            Column col = columns.get(ChunkPos.pack(c.x, c.z));
            if (col == null) {
                faults.add(when + ": a cube without its column " + c.x + " " + c.y + " " + c.z);
                continue;
            }
            if (c.y < col.lo || c.y > col.hi) faults.add(when + ": a cube nobody asks for " + c.x + " " + c.y + " " + c.z);
            LevelChunkSection s = col.chunk.getSections()[level.getSectionIndexFromSectionY(c.y)];
            if (s != (c.section == null ? sleeping : c.section)) faults.add(when + ": not the column's section " + c.x + " " + c.y + " " + c.z);
            if (c.section == null) continue;
            n++;
            if (!CubeLand.is(c.section, c.x, c.y, c.z)) faults.add(when + ": wrong content " + c.x + " " + c.y + " " + c.z);
            int a = 0;
            for (int i = 0; i < 27; i++) {
                Cube o = i == 13 ? null : cubes.get(SectionPos.asLong(c.x + i % 3 - 1, c.y + i / 9 - 1, c.z + i / 3 % 3 - 1));
                if (o != null && o.section != null) a++;
            }
            if (a != c.around) faults.add(when + ": counted " + c.around + " around, are " + a);
        }
        if (n != loaded) faults.add(when + ": counted " + loaded + " loaded, are " + n);
        for (Column c : columns.values()) {
            if (level.getChunkSource().getChunkNow(c.chunk.getPos().x(), c.chunk.getPos().z()) != c.chunk && c.chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL))
                faults.add(when + ": another chunk in the game's hands at " + c.chunk.getPos());
            int awake = 0;
            for (LevelChunkSection s : c.chunk.getSections()) if (s != sleeping) awake++;
            if (awake > Math.max(0, c.hi - c.lo + 1)) faults.add(when + ": " + awake + " awake in " + c.chunk.getPos());
        }
    }

    int asked() {
        int n = 0;
        for (Column c : columns.values()) n += Math.max(0, c.hi - c.lo + 1);
        return n;
    }

    /** The loaded cubes, for the comparison with the client: place to number of blocks. */
    Map<Long, Integer> picture() {
        Map<Long, Integer> m = new HashMap<>();
        for (Cube c : cubes.values()) if (c.section != null && level.players().getFirst().getChunkTrackingView().contains(c.x, c.z)) m.put(SectionPos.asLong(c.x, c.y, c.z), digest(c.section));
        return m;
    }

    static int digest(LevelChunkSection s) {
        int h = 0;
        for (int k = 0; k < 4096; k++) h = h * 31 + net.minecraft.world.level.block.Block.getId(s.getBlockState(k & 15, k >> 8, k >> 4 & 15));
        return h;
    }
}
