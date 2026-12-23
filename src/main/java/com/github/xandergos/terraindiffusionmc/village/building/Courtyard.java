package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * House behind a street wall: rubble with a tile coping, a roofed double gate, a paved yard with a well or a vine arbour, and
 * the house at the back or along one side with its windows to the yard.
 */
final class Courtyard {
    private Courtyard() {
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Kit k = new Kit(s, c);
        Shell h = new Shell(k);
        Yard y = new Yard(h);
        int w = k.w, d = k.d;
        boolean side = k.chance(0.5), left = k.chance(0.5);
        int hd = d - (w > 15 ? 8 : 7), hw = w > 15 ? 10 : 8;   // depth of a house at the back, width of one along the side
        // ---- the yard
        y.paving(1, 1, w - 2, d - 1);
        int gx;
        if (side) {
            int hx = left ? 0 : w - hw;
            House[] house = new House[1];
            k.view(hx, 0, hw, d - 2, Direction.NORTH, () -> {
                House q = house[0] = new House(h);
                q.plain = true;
                q.front = 1;
                q.yard = left ? Direction.EAST : Direction.WEST;
                q.draw();
            });
            int a = left ? hw : 1, b = left ? w - 2 : w - hw - 1;
            gx = (a + b) / 2;
            y.wall(left ? hw - 1 : 0, 1, left ? w - 1 : w - hw, 1, 3);
            y.gate(gx, 1);
            y.wall(left ? w - 1 : 0, 2, left ? w - 1 : 0, d - 1, 2);
            y.wall(0, d - 1, w - 1, d - 1, 2);
            int ox = left ? w - 4 : 1;
            y.arbour(ox, d - 7, ox + 2, d - 4);
            y.woodpile(left ? w - 2 : 1, 4, 3, left ? Direction.WEST : Direction.EAST);
            if (w > 15) y.well(left ? w - 4 : 3, 8);
        } else {
            k.view(0, d - hd, w, hd, Direction.NORTH, () -> {
                House q = new House(h);
                q.plain = true;
                q.draw();
            });
            gx = left ? 3 : w - 5;
            y.wall(0, 1, w - 1, 1, 3);
            y.gate(gx, 1);
            y.wall(0, 2, 0, d - 1, 2);
            y.wall(w - 1, 2, w - 1, d - 1, 2);
            int wx = left ? w - 4 : 3;
            if (w > 15 || k.chance(0.5)) y.well(wx, 4); else y.arbour(wx - 1, 3, wx + 1, 5);
            y.woodpile(left ? 1 : w - 2, 4, 2, left ? Direction.EAST : Direction.WEST);
        }
        for (int i = 0; i < 4; i++) {
            int px = k.ri(1, w - 2);
            if (!y.bare(px, 2) || Math.abs(px - gx) <= 2) continue;   // a bush by the wall, in the ground
            k.set(px, -1, 2, B(h.l.p.arid() ? "coarse_dirt" : "grass_block"));
            k.set(px, 0, 2, B(px % 3 == 0 ? "azalea" : "flowering_azalea"));
        }
        k.put(gx == 3 ? 6 : gx - 2, 0, 2, stair(h.l.boardStair, Direction.NORTH, false));
        y.garden();
        k.flush();
    }
}
