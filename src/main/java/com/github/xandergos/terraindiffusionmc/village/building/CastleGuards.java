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

    /** By the size of the castle: iron golems, pillagers with their captain, townspeople who live and work there, horses and other animals within the walls. Never more. */
    private static final int[] GOLEMS = {1, 1, 2, 3}, BAND = {4, 7, 11, 16}, PEOPLE = {2, 6, 12, 18}, ANIMALS = {2, 5, 9, 13};

    private CastleGuards() {
    }

    private static int size(int stage) { return Math.max(0, Math.min(3, stage)); }

    static int people(int stage) { return PEOPLE[size(stage)]; }

    static int animals(int stage) { return ANIMALS[size(stage)]; }

    /** How many iron golems or pillagers a holder has there at most. */
    static int guards(Castles.Holder holder, int stage) { return holder == Castles.Holder.TOWN ? GOLEMS[size(stage)] : holder == Castles.Holder.PILLAGERS ? BAND[size(stage)] : 0; }

    /** Puts the holder's people at the posts, which come in the order of their importance. */
    static void place(Castles.Holder holder, int size, List<Post> posts, BlockSink to) {
        if (holder == Castles.Holder.TOWN) {
            int left = guards(holder, size);
            for (Post p : posts) if (left > 0 && p.where == Where.YARD) { to.spawnAnimal(p.x + 0.5, p.y, p.z + 0.5, "iron_golem"); left--; }
        } else if (holder == Castles.Holder.PILLAGERS) {
            int left = guards(holder, size);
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
