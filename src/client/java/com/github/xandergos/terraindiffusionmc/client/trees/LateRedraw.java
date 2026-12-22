package com.github.xandergos.terraindiffusionmc.client.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.SeedlingBlock;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Trees that change while a chunk section is drawn for the first time. Sodium takes notice of a changed block only in sections that
 * are built; when the first build of a section is under way with the blocks of a moment ago, the change is lost, and a trunk
 * that was placed just then stays unseen until something near it changes again. Sections in which a tree changed too early
 * are remembered here and built once more when their first build is done. Nothing is kept for sections that are built already.
 */
public final class LateRedraw {
    /** Ticks after which a section is asked for in any case; sections out of sight are built when they come into sight. */
    private static final int LONGEST = 200;
    private static final Long2IntOpenHashMap WAITING = new Long2IntOpenHashMap();

    private LateRedraw() {
    }

    static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(LateRedraw::tick);
    }

    /** Client thread: a block of the world on screen changed. */
    public static void changed(BlockPos pos, BlockState old, BlockState now) {
        if (!ofTree(old) && !ofTree(now)) return;
        Minecraft mc = Minecraft.getInstance();
        // wood is joined to the wood beside it, also over the edge of a section
        for (int x = pos.getX() - 1 >> 4; x <= pos.getX() + 1 >> 4; x++) {
            for (int y = pos.getY() - 1 >> 4; y <= pos.getY() + 1 >> 4; y++) {
                for (int z = pos.getZ() - 1 >> 4; z <= pos.getZ() + 1 >> 4; z++) {
                    long s = SectionPos.asLong(x, y, z);
                    if (!WAITING.containsKey(s) && !built(mc, x, y, z)) WAITING.put(s, 0);
                }
            }
        }
    }

    private static boolean ofTree(BlockState s) {
        Block b = s.getBlock();
        return b instanceof LivingWoodBlock || b instanceof CrownBlock || b instanceof SeedlingBlock || s.is(BlockTags.LEAVES);
    }

    private static boolean built(Minecraft mc, int x, int y, int z) {
        return mc.levelRenderer.isSectionCompiledAndVisible(new BlockPos(x << 4, y << 4, z << 4));
    }

    private static void tick(Minecraft mc) {
        if (WAITING.isEmpty()) return;
        if (mc.level == null) {
            WAITING.clear();
            return;
        }
        ObjectIterator<Long2IntMap.Entry> it = WAITING.long2IntEntrySet().fastIterator();
        while (it.hasNext()) {
            Long2IntMap.Entry e = it.next();
            long s = e.getLongKey();
            int x = SectionPos.x(s), y = SectionPos.y(s), z = SectionPos.z(s);
            if (!built(mc, x, y, z) && e.getIntValue() < LONGEST) {
                e.setValue(e.getIntValue() + 1);
                continue;
            }
            mc.levelExtractor.setSectionDirty(x, y, z);
            it.remove();
        }
    }
}
