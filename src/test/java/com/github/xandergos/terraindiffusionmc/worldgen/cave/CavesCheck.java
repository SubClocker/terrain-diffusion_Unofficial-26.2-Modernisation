package com.github.xandergos.terraindiffusionmc.worldgen.cave;

/**
 * The checks of the caves as they fit into the build, each small and with its planted faults (two and a half minutes on a busy machine). With a
 * second word the large ones instead, on every made-up land: for whoever changes how passages are found or dug, and before a release.
 */
public final class CavesCheck {
    private interface Part {
        int run() throws Exception;
    }

    private static int failed;

    /** @param args a folder for a game without terrain models, and "whole" for the large checks */
    public static void main(String[] args) throws Exception {
        if (args.length > 1) {
            long t = System.nanoTime();
            CaveNetCheck.main(new String[0]);   // (each of them ends the run where it fails)
            CaveBlocksCheck.main(new String[0]);
            CaveCleftCheck.main(new String[0]);
            CaveTreesCheck.main(args);
            System.out.printf("caves: all large checks passed, %.0f minutes%n", (System.nanoTime() - t) / 6e10);
            return;
        }
        part("networks", CaveNetCheck::small);
        part("blocks", CaveBlocksCheck::small);
        part("clefts", CaveCleftCheck::all);
        part("work ahead", CaveWorkCheck::all);
        part("trees at the ways in", () -> CaveTreesCheck.small(args[0]));
        System.out.println(failed == 0 ? "caves: all small checks passed" : "caves: " + failed + " small checks FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void part(String name, Part part) throws Exception {
        long t = System.nanoTime();
        double cpu = CaveNetCheck.cpu();
        int bad = part.run();
        failed += bad;
        System.out.printf("== %s: %d failed, %.0f s, %.0f s of processor time of this thread%n%n", name, bad, (System.nanoTime() - t) / 1e9, (CaveNetCheck.cpu() - cpu) / 1000);
    }
}
