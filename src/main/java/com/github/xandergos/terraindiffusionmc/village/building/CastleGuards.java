package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.BlockSink;
import com.github.xandergos.terraindiffusionmc.village.Castles;

import java.util.List;

/**
 * Who holds a castle. This is the one place that decides which beings stand at the posts of a castle: today the game's own
 * (villagers with their iron golems, or a band of pillagers and its captain); guards of the mod's own would be put here.
 * Those who live and work in the castle's houses come with the beds and work places of the rooms.
 */
final class CastleGuards {
    /** Where someone stands: before or under a gate, on the wall walk, on top of a tower, in the yard, in the hall. */
    enum Where { GATE, WALL, TOWER, YARD, HALL }

    /** A post at a column of the world, with the level one stands on. */
    record Post(Where where, int x, int y, int z) {
    }

    /** Iron golems and pillagers by the size of the castle. */
    private static final int[] GOLEMS = {1, 1, 2, 3}, BAND = {4, 7, 11, 16};

    private CastleGuards() {
    }

    /** Puts the holder's people at the posts, which come in the order of their importance. */
    static void place(Castles.Holder holder, int size, List<Post> posts, BlockSink to) {
        int n = Math.max(0, Math.min(3, size));
        if (holder == Castles.Holder.TOWN) {
            int left = GOLEMS[n];
            for (Post p : posts) if (left > 0 && p.where == Where.YARD) { to.spawnAnimal(p.x + 0.5, p.y, p.z + 0.5, "iron_golem"); left--; }
        } else if (holder == Castles.Holder.PILLAGERS) {
            int left = BAND[n];
            boolean led = false;
            for (Post p : posts) {
                if (left <= 0) return;
                boolean first = !led && (p.where == Where.HALL || p.where == Where.YARD);
                to.spawnAnimal(p.x + 0.5, p.y, p.z + 0.5, first ? CAPTAIN : "pillager");
                led |= first;
                left--;
            }
        }
    }

    /** Name under which the leader of a band is asked for ({@link BlockSink#spawnAnimal}): a pillager with the dark banner. */
    static final String CAPTAIN = "pillager_captain";
}
