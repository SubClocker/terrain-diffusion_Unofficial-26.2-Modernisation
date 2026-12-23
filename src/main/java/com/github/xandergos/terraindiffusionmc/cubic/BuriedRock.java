package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.mixin.cubic.ProtoChunkLight;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LevelLightEngine;

import java.util.ArrayList;
import java.util.List;

/**
 * Which sections of a tall column the light engine hears of.
 *
 * <p>It keeps a record for every section with blocks and for the 26 around it, so that light can spread there. Kilometres of
 * solid rock or deep sea would cost some 300 kB a column and hold no light at all. So a shared section of rock or water is only
 * reported while one of the 26 sections around it is nothing but air. All others report themselves.
 *
 * <p>Why nothing is lost: light starts at a lamp or in a cell the sun shines on, and loses at least one level a block, so it
 * ends within 15 blocks, that is in the 26 sections around the one it starts in. That one is never a shared one of rock or
 * water. If it is air, what is lit beside it is reported by the rule; if it is any other, it is reported itself, and its record
 * reaches the 26 around. What is asked of a section without a record is answered by the next record above it, whose lowest
 * layer is dark for the same reason.
 */
public final class BuriedRock {
    /** So many blocks may wait for their new light, 8 bytes each, before they are worked through. */
    public static int mostWaiting = 4 << 20;

    private BuriedRock() {
    }

    private static boolean rock(LevelChunkSection s) {
        return s instanceof SharedSection h && h.dark;
    }

    /** The columns a light engine asks. */
    public interface Known {
        LightChunkGetter td$columns();
    }

    private static LevelChunkSection[] sections(LightChunkGetter known, int x, int z) {
        return known.getChunkForLighting(x, z) instanceof ChunkAccess c ? c.getSections() : null;
    }

    /** What to report when a column becomes known to the light, in it and in the up to eight columns around that are known. */
    public static List<SectionPos> column(LevelLightEngine light, ChunkAccess c) {
        LightChunkGetter known = ((Known) light).td$columns();
        List<SectionPos> out = new ArrayList<>();
        LevelChunkSection[][] around = new LevelChunkSection[9][];
        int cx = c.getPos().x(), cz = c.getPos().z(), y0 = c.getMinSectionY();
        for (int k = 0; k < 9; k++) around[k] = k == 4 ? c.getSections() : sections(known, cx + k % 3 - 1, cz + k / 3 - 1);
        LevelChunkSection[] mine = around[4];
        for (int i = 0; i < mine.length; i++) {
            if (mine[i].hasOnlyAir()) continue;
            boolean report = !rock(mine[i]);
            for (int k = 0; k < 9 && !report; k++) report = around[k] != null && air(around[k], i);
            if (report) out.add(SectionPos.of(cx, y0 + i, cz));
        }
        for (int k = 0; k < 9; k++) {
            if (k == 4 || around[k] == null) continue;
            for (int i = 0; i < mine.length; i++)
                if (rock(around[k][i]) && air(mine, i)) out.add(SectionPos.of(cx + k % 3 - 1, y0 + i, cz + k / 3 - 1));
        }
        return out;
    }

    /** Whether a column has only air in the section i, the one above or the one below. */
    private static boolean air(LevelChunkSection[] s, int i) {
        return s[i].hasOnlyAir() || (i + 1 == s.length || s[i + 1].hasOnlyAir()) || i > 0 && s[i - 1].hasOnlyAir();
    }

    /** The first change in a section of shared rock: the light may need a record there from now on. */
    public static void opened(ChunkAccess c, BlockPos pos) {
        LevelLightEngine light = c instanceof LevelChunk l ? l.getLevel().getChunkSource().getLightEngine()
                : c instanceof ProtoChunk p && p.getPersistedStatus().isOrAfter(ChunkStatus.INITIALIZE_LIGHT) ? ((ProtoChunkLight) p).td$light() : null;
        if (light != null) light.updateSectionStatus(SectionPos.of(pos), false);
    }

    /** A section has become nothing but air, and is about to be reported so: the rock around it counts from now on. */
    public static void emptied(LevelLightEngine light, ChunkAccess c, BlockPos pos) {
        LightChunkGetter known = ((Known) light).td$columns();
        int cx = c.getPos().x(), cz = c.getPos().z(), i = c.getSectionIndex(pos.getY());
        for (int k = 0; k < 9; k++) {
            LevelChunkSection[] s = sections(known, cx + k % 3 - 1, cz + k / 3 - 1);
            for (int j = Math.max(0, i - 1); s != null && j <= i + 1 && j < s.length; j++)
                if (rock(s[j])) light.updateSectionStatus(SectionPos.of(cx + k % 3 - 1, c.getSectionYFromSectionIndex(j), cz + k / 3 - 1), false);
        }
    }
}
