package com.github.xandergos.terraindiffusionmc.cubic;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The sections of the window's columns that hold only air. The game lists each by itself: 749 for one column on land in the metre world,
 * 67 MB at view distance 32, and copies the list at every full update of what can be seen. Here each column has one note with a bit for
 * each of its sections. A copy takes the notes over as they are; whichever side changes one first makes its own.
 */
public final class AirNotes extends LongOpenHashSet {
    private static final int LOW = WidePos.MIN_Y >> 4, WORDS = (WidePos.HEIGHT >> 4) + 63 >> 6;
    private static final AtomicLong EDITIONS = new AtomicLong();

    private static final class Note {
        final long[] air;
        final long edition;
        int n;

        Note(long[] air, int n, long edition) {
            this.air = air;
            this.n = n;
            this.edition = edition;
        }
    }

    private Long2ObjectOpenHashMap<Note> notes = new Long2ObjectOpenHashMap<>();
    /** Only notes of this edition belong to this set alone. */
    private long edition = EDITIONS.incrementAndGet();
    private int count;

    private static long column(long section) {
        return ChunkPos.pack(SectionPos.x(section), SectionPos.z(section));
    }

    private static int bit(long section) {
        int i = SectionPos.y(section) - LOW;
        if (i < 0 || i >= WORDS << 6) throw new IllegalArgumentException("No section of a world: " + SectionPos.of(section));
        return i;
    }

    /** The note of a column, to be changed. */
    private Note mine(long column) {
        Note m = notes.get(column);
        if (m == null || m.edition != edition) notes.put(column, m = m == null ? new Note(new long[WORDS], 0, edition) : new Note(m.air.clone(), m.n, edition));
        return m;
    }

    @Override
    public boolean contains(long section) {
        Note m = notes.get(column(section));
        int i = bit(section);
        return m != null && (m.air[i >> 6] >>> i & 1) != 0;
    }

    @Override
    public boolean add(long section) {
        if (contains(section)) return false;
        Note m = mine(column(section));
        int i = bit(section);
        m.air[i >> 6] |= 1L << i;
        m.n++;
        count++;
        return true;
    }

    @Override
    public boolean remove(long section) {
        if (!contains(section)) return false;
        long c = column(section);
        Note m = mine(c);
        int i = bit(section);
        m.air[i >> 6] &= ~(1L << i);
        count--;
        if (--m.n == 0) notes.remove(c);
        return true;
    }

    @Override
    public boolean addAll(LongCollection from) {
        int before = count;
        if (from instanceof AirNotes o) for (Long2ObjectMap.Entry<Note> e : o.notes.long2ObjectEntrySet()) {
            Note m = mine(e.getLongKey());
            int n = 0;
            for (int w = 0; w < WORDS; w++) n += Long.bitCount(m.air[w] |= e.getValue().air[w]);
            count += n - m.n;
            m.n = n;
        }
        else for (LongIterator i = from.iterator(); i.hasNext(); ) add(i.nextLong());
        return count != before;
    }

    @Override
    public void clear() {
        notes.clear();
        count = 0;
    }

    @Override
    public int size() {
        return count;
    }

    @Override
    public boolean isEmpty() {
        return count == 0;
    }

    /** How many columns have a note. */
    public int columns() {
        return notes.size();
    }

    @Override
    public AirNotes clone() {
        AirNotes c = (AirNotes) super.clone();
        c.notes = notes.clone();
        c.edition = EDITIONS.incrementAndGet();
        edition = EDITIONS.incrementAndGet();
        return c;
    }

    @Override
    public LongIterator iterator() {
        var all = notes.long2ObjectEntrySet().iterator();
        return new LongIterator() {
            private Note m;
            private int x, z, w;
            private long rest;

            @Override
            public boolean hasNext() {
                while (rest == 0) {
                    if (m != null && ++w < WORDS) rest = m.air[w];
                    else {
                        if (!all.hasNext()) {
                            m = null;
                            return false;
                        }
                        Long2ObjectMap.Entry<Note> e = all.next();
                        m = e.getValue();
                        x = ChunkPos.getX(e.getLongKey());
                        z = ChunkPos.getZ(e.getLongKey());
                        rest = m.air[w = 0];
                    }
                }
                return true;
            }

            @Override
            public long nextLong() {
                if (!hasNext()) throw new NoSuchElementException();
                int i = (w << 6) + Long.numberOfTrailingZeros(rest);
                rest &= rest - 1;
                return SectionPos.asLong(x, i + LOW, z);
            }
        };
    }
}
