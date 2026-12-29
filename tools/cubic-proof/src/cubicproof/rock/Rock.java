package cubicproof.rock;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The rock of one level that comes and goes. Below the made land a column holds one shared section of plain rock, the stand-in,
 * until its true content is needed: near a player, or because something was changed in it or beside it. Every section that was
 * changed has its 26 neighbours made at once, and those are kept and saved; so a stand-in never borders on an opening.
 *
 * <p>All of it runs on the server's thread, only the making near a player does not. Columns, their states and tickets stay as the
 * game has them.
 */
public final class Rock {
    public static final boolean ON = Boolean.getBoolean("td.rock");
    /** Sections around a player whose rock is made in advance, and those always made below the land. */
    static final int NEAR = Integer.getInteger("td.rock.near", 3), ALWAYS = 4, AT_ONCE = 48;
    /**
     * Threads of its own: in the game's pool rock would wait behind the new columns that a fast player asks for at the same time. Below
     * six cores only one, and always behind everything else that wants a core: the columns, the terrain model and the shaders need them too.
     */
    private static final java.util.concurrent.Executor MAKERS = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors() < 6 ? 1 : 2, r -> {
        Thread t = new Thread(r, "rock");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final AttachmentType<List<Long>> MARKS = !ON ? null : AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath("cubicproof", "rock"), Codec.LONG.listOf());
    public static volatile Rock server;

    static final class Column {
        final LevelChunk chunk;
        final SharedSection standIn;
        final long since;
        /** Nobody had been here: made just now, not read from the disk. */
        final boolean isNew;
        /** Sections with their true content; those of them that somebody changed; and those with their neighbours, which are kept. */
        final BitSet made = new BitSet(), changed = new BitSet(), kept = new BitSet();

        Column(LevelChunk chunk, boolean isNew) {
            this.chunk = chunk;
            this.isNew = isNew;
            since = chunk.getLevel().getGameTime();
            LevelChunkSection[] s = chunk.getSections();
            standIn = ((SharedSection) s[s.length - 1]).of(Blocks.DEEPSLATE.defaultBlockState());
        }
    }

    private record ToSave(SharedSection standIn, BitSet made, BitSet kept) {
    }

    record Done(Column column, int i, MadeRock section) {
    }

    final ServerLevel level;
    final PalettedContainerFactory factory;
    /** The first section above the rock. */
    final int top;
    final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    /** Also for those that have just left and are still to be saved. What stands beside a chunk here must not hold on to it, or it never goes. */
    private final Map<LevelChunk, ToSave> all = new java.util.WeakHashMap<>();
    /** Made only because a player is near. */
    final LongOpenHashSet near = new LongOpenHashSet(), asked = new LongOpenHashSet();
    private final ConcurrentLinkedQueue<Done> done = new ConcurrentLinkedQueue<>();
    private SectionPos at, to;
    private BlockPos before;
    /** Where he was when nothing was missing, and whether columns have come since: as long as neither changes, nothing is looked for. */
    private SectionPos calmAt, calmTo;
    /** For the comparison: the game's columns without any rock made beside them. */
    static volatile boolean off;
    int loaded, looked;
    /** What the server's thread had to make itself, and why. */
    final Map<String, int[]> doors = new TreeMap<>();
    final Map<String, Integer> readers = new TreeMap<>();
    final List<String> faults = new ArrayList<>();
    long doorNanos;
    int sent, bytes, dropped, late;
    /** How near to the player rock was still missing, in blocks, since the test last asked. */
    int closest = NEAR * 16;
    /** How many ticks the column of that nearest missing section had been there, and how near a missing column ever was. */
    long closestAge;
    int closestColumn = 999;
    /** Every section somebody changed since the world was opened: no column may come back without knowing it. */
    private final java.util.Set<Long> everChanged = new java.util.HashSet<>();

    Rock(ServerLevel level) {
        this.level = level;
        factory = PalettedContainerFactory.create(level.registryAccess());
        top = level.getSectionIndexFromSectionY(-1);
    }

    public static Rock of(Level level) {
        Rock r = server;
        return r != null && r.level == level ? r : null;
    }

    // ---- columns come and go as the game decides

    void columnLoaded(LevelChunk chunk, boolean isNew) {
        Column c = new Column(chunk, isNew);
        List<Long> marks = chunk.getAttached(MARKS);
        if (marks != null) {
            int n = marks.getFirst().intValue();
            c.changed.or(BitSet.valueOf(marks.subList(1, 1 + n).stream().mapToLong(Long::longValue).toArray()));
            c.kept.or(BitSet.valueOf(marks.subList(1 + n, marks.size()).stream().mapToLong(Long::longValue).toArray()));
            c.made.or(c.kept);
        }
        columns.put(chunk.getPos().pack(), c);
        loaded++;
        calmAt = null;
        all.put(chunk, new ToSave(c.standIn, c.made, c.kept));
        for (int i = 0; i < top; i++) if (chunk.getSections()[i] != c.standIn && !c.kept.get(i)) faults.add("the file holds what nobody changed, at " + chunk.getPos() + " " + level.getSectionYFromSectionIndex(i));
        for (int i = top - ALWAYS; i < top; i++) if (!c.made.get(i)) make(c, i, "always made, with the column");
        // a neighbour may have been changed while this column was not there, and the other way round
        for (int k = 0; k < 9; k++) {
            Column o = k == 4 ? null : columns.get(ChunkPos.pack(chunk.getPos().x() + k % 3 - 1, chunk.getPos().z() + k / 3 - 1));
            if (o == null) continue;
            beside(o.changed, c, "beside an older change, with the column");
            beside(c.changed, o, "beside a change that was loaded");
        }
    }

    private void beside(BitSet changed, Column c, String why) {
        for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1))
            for (int j = Math.max(0, i - 1); j <= i + 1 && j < top; j++) keep(c, j, why);
    }

    void columnUnloaded(LevelChunk chunk) {
        Column c = columns.remove(chunk.getPos().pack());
        if (c == null || c.chunk != chunk) faults.add("an unknown column left " + chunk.getPos());
        else for (int i = c.made.nextSetBit(0); i >= 0; i = c.made.nextSetBit(i + 1)) near.remove(key(c, i));
    }

    private long key(Column c, int i) {
        return SectionPos.asLong(c.chunk.getPos().x(), level.getSectionYFromSectionIndex(i), c.chunk.getPos().z());
    }

    // ---- true content in place of the stand-in

    /** On the server's thread, now: because something is written there or beside it. */
    private void make(Column c, int i, String why) {
        long t = System.nanoTime();
        ChunkPos p = c.chunk.getPos();
        put(c, i, Stone.make(factory, c.standIn, p.x(), level.getSectionYFromSectionIndex(i), p.z()));
        t = System.nanoTime() - t;
        doorNanos += t;
        doors.computeIfAbsent(why, k -> new int[2])[0]++;
        doors.get(why)[1] += (int) (t / 1000);
    }

    /** Made at once although nobody changed it: someone is about to touch it. It goes again like any other. */
    void now(SectionPos s) {
        Column c = columns.get(ChunkPos.pack(s.x(), s.z()));
        int i = level.getSectionIndexFromSectionY(s.y());
        if (c == null || i < 0 || i >= top || c.made.get(i)) return;
        make(c, i, "may be open, right ahead");
        near.add(key(c, i));
    }

    private void put(Column c, int i, MadeRock m) {
        LevelChunkSection[] s = c.chunk.getSections();
        if (s[i] != c.standIn) faults.add("no stand-in at " + c.chunk.getPos() + " " + level.getSectionYFromSectionIndex(i));
        SharedSection.put(s, i, m);
        c.made.set(i);
        tell(c, i, m);
    }

    /** Whoever has this column already gets the section; whoever does not will get it with the column. */
    private void tell(Column c, int i, LevelChunkSection m) {
        ChunkPos p = c.chunk.getPos();
        for (ServerPlayer q : level.players()) {
            if (!q.getChunkTrackingView().contains(p.x(), p.z()) || q.connection.chunkSender.isPending(p.pack())) continue;
            byte[] b = m == null ? null : RockPayload.bytes(m);
            if (b != null) {
                sent++;
                bytes += b.length;
            }
            ServerPlayNetworking.send(q, new RockPayload(p.x(), level.getSectionYFromSectionIndex(i), p.z(), b));
        }
    }

    private void keep(Column c, int i, String why) {
        if (c.kept.get(i)) return;
        if (!c.made.get(i)) make(c, i, why);
        c.kept.set(i);
        near.remove(key(c, i));
        note(c);
    }

    /** What the column's file has to know of its sections: which were changed, and which are kept. */
    private void note(Column c) {
        long[] a = c.changed.toLongArray(), b = c.kept.toLongArray();
        List<Long> l = new ArrayList<>();
        l.add((long) a.length);
        for (long v : a) l.add(v);
        for (long v : b) l.add(v);
        c.chunk.setAttached(MARKS, l);
    }

    /** Before a block is written: the section must be the true one. */
    public void write(LevelChunk chunk, int y) {
        int i = chunk.getSectionIndex(y);
        if (i < 0 || i >= top) return;
        Column c = columns.get(chunk.getPos().pack());
        if (c != null && c.chunk == chunk && !c.made.get(i)) make(c, i, "written to");
    }

    /** After the first change in a section: it and all around it are kept. */
    public void changed(LevelChunk chunk, BlockPos p) {
        int i = chunk.getSectionIndex(p.getY());
        Column c = columns.get(chunk.getPos().pack());
        if (i > top || c == null || c.chunk != chunk || c.changed.get(i)) return;
        c.changed.set(i);
        everChanged.add(key(c, i));
        note(c); // also when it was kept before, beside another change
        for (int k = 0; k < 9; k++) {
            Column o = columns.get(ChunkPos.pack(chunk.getPos().x() + k % 3 - 1, chunk.getPos().z() + k / 3 - 1));
            for (int j = Math.max(0, i - 1); o != null && j <= i + 1 && j < top; j++) keep(o, j, "beside a change");
        }
    }

    // ---- near a player

    void tick() {
        for (Done d; (d = done.poll()) != null; ) {
            asked.remove(key(d.column, d.i));
            if (columns.get(d.column.chunk.getPos().pack()) != d.column || d.column.made.get(d.i)) late++;
            else {
                put(d.column, d.i, d.section);
                near.add(key(d.column, d.i));
            }
        }
        if (level.players().isEmpty()) return;
        BlockPos here = level.players().getFirst().blockPosition(), step = before == null ? BlockPos.ZERO : here.subtract(before);
        before = here;
        at = SectionPos.of(here);
        // where he will be in eight ticks, unless he was put somewhere else
        to = step.distSqr(BlockPos.ZERO) > 400 ? at : SectionPos.of(here.offset(Math.clamp(8 * step.getX(), -48, 48), Math.clamp(8 * step.getY(), -48, 48), Math.clamp(8 * step.getZ(), -48, 48)));
        near.removeIf((long k) -> {
            if (distance(k) <= (NEAR + 1) * (NEAR + 1)) return false;
            Column c = columns.get(ChunkPos.pack(SectionPos.x(k), SectionPos.z(k)));
            int i = level.getSectionIndexFromSectionY(SectionPos.y(k));
            SharedSection.put(c.chunk.getSections(), i, c.standIn);
            c.made.clear(i);
            tell(c, i, null);
            dropped++;
            return true;
        });
        if (off || at.equals(calmAt) && to.equals(calmTo)) return;
        looked++;
        List<long[]> wanted = missing();
        calmAt = wanted.isEmpty() ? at : null;
        calmTo = to;
        BlockPos p = level.players().getFirst().blockPosition();
        int free = NEAR * 16;
        long age = 0;
        for (long[] w : wanted) {
            int gap = Math.max(gap(p.getX(), SectionPos.x(w[0])), Math.max(gap(p.getY(), SectionPos.y(w[0])), gap(p.getZ(), SectionPos.z(w[0]))));
            if (gap >= free) continue;
            free = gap;
            age = level.getGameTime() - columns.get(ChunkPos.pack(SectionPos.x(w[0]), SectionPos.z(w[0]))).since;
        }
        if (free < closest) {
            closest = free;
            closestAge = age;
        }
        for (int x = at.x() - 5; x <= at.x() + 5; x++) for (int z = at.z() - 5; z <= at.z() + 5; z++)
            if (!columns.containsKey(ChunkPos.pack(x, z))) closestColumn = Math.min(closestColumn, Math.max(gap(p.getX(), x), gap(p.getZ(), z)));
        // what may close an opening right ahead is not waited for
        if (Pauses.mark) wanted.removeIf(w -> {
            int x = SectionPos.x(w[0]), y = SectionPos.y(w[0]), z = SectionPos.z(w[0]);
            if (!Pauses.mayBeOpen(x, y, z) || Math.max(gap(p.getX(), x), Math.max(gap(p.getY(), y), gap(p.getZ(), z))) > 16) return false;
            now(SectionPos.of(x, y, z));
            return true;
        });
        if (asked.size() >= AT_ONCE) return;
        wanted.sort(java.util.Comparator.comparingLong(a -> a[1]));
        for (long[] w : wanted) {
            if (asked.size() >= AT_ONCE) break;
            if (!asked.add(w[0])) continue;
            Column c = columns.get(ChunkPos.pack(SectionPos.x(w[0]), SectionPos.z(w[0])));
            int x = SectionPos.x(w[0]), y = SectionPos.y(w[0]), z = SectionPos.z(w[0]);
            CompletableFuture.runAsync(() -> {
                while (Pauses.makersOut) java.util.concurrent.locks.LockSupport.parkNanos(2_000_000);
                done.add(new Done(c, level.getSectionIndexFromSectionY(y), Stone.make(factory, c.standIn, x, y, z)));
            }, MAKERS);
        }
    }

    /** Blocks between a height or side and a section, 0 inside it. */
    private static int gap(int p, int section) {
        return Math.max(0, Math.max((section << 4) - p, p - (section << 4) - 15));
    }

    /** To where the player is, will be soon, or is on the way, in sections, squared. */
    private long distance(long k) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < (at.equals(to) ? 1 : 3); i++) {
            long dx = SectionPos.x(k) - (i == 0 ? at.x() : i == 1 ? to.x() : at.x() + to.x() >> 1), dy = SectionPos.y(k) - (i == 0 ? at.y() : i == 1 ? to.y() : at.y() + to.y() >> 1), dz = SectionPos.z(k) - (i == 0 ? at.z() : i == 1 ? to.z() : at.z() + to.z() >> 1);
            best = Math.min(best, dx * dx + dy * dy + dz * dz);
        }
        return best;
    }

    /** What is near the player and still a stand-in: place, distance. */
    List<long[]> missing() {
        List<long[]> l = new ArrayList<>();
        for (int x = Math.min(at.x(), to.x()) - NEAR; x <= Math.max(at.x(), to.x()) + NEAR; x++) for (int z = Math.min(at.z(), to.z()) - NEAR; z <= Math.max(at.z(), to.z()) + NEAR; z++) {
            Column c = columns.get(ChunkPos.pack(x, z));
            for (int y = Math.min(at.y(), to.y()) - NEAR; c != null && y <= Math.max(at.y(), to.y()) + NEAR; y++) {
                int i = level.getSectionIndexFromSectionY(y);
                long k = SectionPos.asLong(x, y, z);
                if (i >= 0 && i < top && !c.made.get(i) && distance(k) <= NEAR * NEAR) l.add(new long[]{k, distance(k)});
            }
        }
        return l;
    }

    // ---- saving

    /** The sections a file should hold: a true one that is not kept is written as the stand-in it came from. */
    public LevelChunkSection[] toSave(LevelChunk chunk, LevelChunkSection[] s) {
        ToSave c = all.get(chunk);
        if (c == null) {
            faults.add("saved without its column " + chunk.getPos());
            return s;
        }
        LevelChunkSection[] out = s.clone();
        for (int i = c.made.nextSetBit(0); i >= 0; i = c.made.nextSetBit(i + 1)) if (!c.kept.get(i)) out[i] = c.standIn;
        return out;
    }

    // ---- who reads a stand-in

    private int reads;

    public void read(LevelChunk chunk, int y) {
        if (!level.getServer().isSameThread()) return;
        int i = chunk.getSectionIndex(y);
        Column c = i < 0 || i >= top ? null : columns.get(chunk.getPos().pack());
        if (c == null || c.chunk != chunk || c.made.get(i)) return;
        if (reads++ > 20_000 && (reads & 255) != 0) return;
        String who = StackWalker.getInstance().walk(s -> s.filter(f -> !f.getClassName().startsWith("cubicproof") && !f.getMethodName().contains("cubicproof"))
                .filter(f -> !(f.getClassName().endsWith(".LevelChunk") || f.getClassName().endsWith(".Level") && f.getMethodName().matches("getBlockState|getFluidState|setBlock.*")))
                .limit(3).map(f -> f.getClassName().replaceAll(".*\\.", "") + "." + f.getMethodName()).toList()).toString();
        readers.merge(who, reads > 20_000 ? 256 : 1, Integer::sum);
    }

    // ---- checks

    /** No changed section may border on a stand-in; and the books must agree with what stands in the columns. */
    void check(String when) {
        for (Column c : columns.values()) {
            ChunkPos p = c.chunk.getPos();
            for (int i = 0; i < top; i++) if (!c.changed.get(i) && everChanged.contains(key(c, i))) faults.add(when + ": a change that the column no longer knows at " + p + " " + level.getSectionYFromSectionIndex(i));
            LevelChunkSection[] s = c.chunk.getSections();
            for (int i = 0; i < top; i++) if (s[i] == c.standIn && c.made.get(i) && !c.kept.get(i) || s[i] != c.standIn && !c.made.get(i)) faults.add(when + ": the books are wrong at " + p + " " + level.getSectionYFromSectionIndex(i));
            for (int i = c.changed.nextSetBit(0); i >= 0; i = c.changed.nextSetBit(i + 1)) for (int k = 0; k < 9; k++) {
                Column o = columns.get(ChunkPos.pack(p.x() + k % 3 - 1, p.z() + k / 3 - 1));
                for (int j = Math.max(0, i - 1); o != null && j <= i + 1 && j < top; j++)
                    if (!o.made.get(j) || !o.kept.get(j)) faults.add(when + ": a stand-in beside a change at " + o.chunk.getPos() + " " + level.getSectionYFromSectionIndex(j));
            }
        }
        if (faults.size() > 40) faults.subList(40, faults.size()).clear();
    }

    /** Of the made sections nobody changed, how many of up to {@code most} hold something else than belongs there. */
    int[] wrongRock(int most, long seed) {
        List<long[]> all = new ArrayList<>();
        for (Column c : columns.values()) for (int i = c.made.nextSetBit(0); i >= 0; i = c.made.nextSetBit(i + 1)) if (!c.changed.get(i)) all.add(new long[]{c.chunk.getPos().pack(), i});
        java.util.Collections.shuffle(all, new java.util.Random(seed));
        int n = 0, bad = 0;
        for (long[] a : all) {
            if (n++ >= most) return new int[]{most, bad};
            Column c = columns.get(a[0]);
            if (!Stone.is(c.chunk.getSection((int) a[1]), c.chunk.getPos().x(), level.getSectionYFromSectionIndex((int) a[1]), c.chunk.getPos().z())) bad++;
        }
        return new int[]{n, bad};
    }

    int[] count() {
        int made = 0, kept = 0, changed = 0;
        for (Column c : columns.values()) {
            made += c.made.cardinality();
            kept += c.kept.cardinality();
            changed += c.changed.cardinality();
        }
        return new int[]{made, kept, changed};
    }

    /** Every section of rock that is no stand-in, in the columns the window has: place to content. */
    Map<Long, Integer> picture() {
        Map<Long, Integer> m = new HashMap<>();
        ServerPlayer q = level.players().getFirst();
        for (Column c : columns.values()) {
            ChunkPos p = c.chunk.getPos();
            if (q.getChunkTrackingView().contains(p.x(), p.z()) && !q.connection.chunkSender.isPending(p.pack())) picture(m, c.chunk.getSections(), c.chunk, top);
        }
        return m;
    }

    /** The columns the window should have by now. */
    java.util.Set<Long> sentColumns() {
        java.util.Set<Long> l = new java.util.HashSet<>();
        ServerPlayer q = level.players().getFirst();
        for (Column c : columns.values()) {
            ChunkPos p = c.chunk.getPos();
            if (q.getChunkTrackingView().contains(p.x(), p.z()) && !q.connection.chunkSender.isPending(p.pack())) l.add(p.pack());
        }
        return l;
    }

    static void picture(Map<Long, Integer> m, LevelChunkSection[] s, LevelChunk c, int top) {
        BlockState plain = Blocks.DEEPSLATE.defaultBlockState();
        int[] ids = new int[4096];
        Arrays.fill(ids, net.minecraft.world.level.block.Block.getId(plain));
        int none = Arrays.hashCode(ids);
        for (int i = 0; i < top; i++) {
            if (s[i] instanceof SharedSection h && h.block == plain && h.getBlockState(i & 15, 5, 5) == plain) continue;
            for (int k = 0; k < 4096; k++) ids[k] = net.minecraft.world.level.block.Block.getId(s[i].getBlockState(k & 15, k >> 8, k >> 4 & 15));
            int h = Arrays.hashCode(ids);
            if (h != none) m.put(SectionPos.asLong(c.getPos().x(), c.getSectionYFromSectionIndex(i), c.getPos().z()), h);
        }
    }

    /** The first change in a made section, on either side: from now on light may get in. */
    public static void light(LevelChunk chunk, BlockPos p) {
        int i = chunk.getSectionIndex(p.getY());
        if (i < 0 || i >= chunk.getSectionsCount() || !(chunk.getSections()[i] instanceof MadeRock m) || !m.untouched) return;
        m.untouched = false;
        BuriedRock.opened(chunk, p);
    }
}
