package com.github.xandergos.terraindiffusionmc.village;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Where things stand or are planned, told from the files of a world alone: for whoever changes the ground of a world that
 * exists already and has to leave alone what people live on. Reads the lists that {@link SettlementStore} keeps and nothing
 * else: no list of the open world is asked, nothing is worked out, and no ground is waited for, so any thread may ask.
 */
public final class SavedThings {
    private SavedThings() {
    }

    /** Blocks from x0 to x1 and z0 to z1, both ends included. */
    record Box(double x0, double z0, double x1, double z1) {
        /** Whether a rectangle comes within {@code far} blocks of the box. */
        boolean near(double ax, double az, double bx, double bz, double far) {
            return Math.hypot(Math.max(0, Math.max(ax - x1, x0 - bx)), Math.max(0, Math.max(az - z1, z0 - bz))) <= far;
        }

        boolean near(double x, double z, double far) {
            return near(x, z, x, z, far);
        }
    }

    /**
     * Whether something kept in this folder of lists stands or is planned within blocks x0..x1, z0..z1, ends included:
     * settlements with their fields, ports, lights, monasteries, castles and the roads that stand. What is listed but has no
     * place yet counts wherever it may come to stand. Lists that are made anew because their rules or settings are others do
     * not count; roads always do. What has been decided and still waits to be written counts, but for roads laid within the
     * last moment.
     *
     * @param settlements the folder given to {@link SettlementIndex#open}
     * @throws IOException where a file is damaged, or holds roads of a form that can not be told
     */
    public static boolean in(Path settlements, int x0, int z0, int x1, int z1) throws IOException {
        int round = SettlementIndex.period();   // (the same land has another number for each turn round a planet)
        try {
            for (int k = round == 0 ? 0 : -1; k <= (round == 0 ? 0 : 1); k++)
                if (in(settlements, new Box(x0 + (double) k * round, z0, x1 + (double) k * round, z1))) return true;
        } catch (RuntimeException e) {   // (a number for a kind of thing that does not exist)
            throw new IOException("A list in " + settlements + " is damaged", e);
        }
        return false;
    }

    private static boolean in(Path folder, Box b) throws IOException {
        Home h = new Home(folder, 0, -1);   // (for the things that are read; nobody plans them)
        int far = Math.max(SettlementIndex.maxReach(), Castles.mostReach()) + SettlementIndex.maxRadius() + 2 * SettlementIndex.PLAN_SLACK + SettlementIndex.coarseBlocks(), R = SettlementIndex.regionBlocks();
        for (int rz = part(b.z0 - far, R); rz <= part(b.z1 + far, R); rz++)
            for (int rx = part(b.x0 - far, R); rx <= part(b.x1 + far, R); rx++) {
                DataInputStream in = SettlementStore.look(folder, 'r', rx, rz);
                if (in != null && SettlementIndex.kept(in, rx, rz, b)) return true;
                in = SettlementStore.look(folder, 'l', rx, rz);
                if (in != null && CoastLights.kept(in, h, b)) return true;
                in = SettlementStore.look(folder, 'm', rx, rz);
                if (in != null && Monasteries.kept(in, h, b)) return true;
                in = SettlementStore.look(folder, 'c', rx, rz);
                if (in != null && Castles.kept(in, h, b)) return true;
            }
        far = SettlementIndex.maxRadius() + SettlementIndex.PLAN_SLACK;
        R = RoadBook.regionBlocks();
        for (int rz = part(b.z0 - far, R); rz <= part(b.z1 + far, R); rz++)
            for (int rx = part(b.x0 - far, R); rx <= part(b.x1 + far, R); rx++) {
                DataInputStream in = SettlementStore.look(folder, 'w', rx, rz);
                if (in != null && RoadBook.kept(in, b)) return true;
            }
        return false;
    }

    private static int part(double x, int side) {
        return (int) Math.floor(x / side);
    }
}
