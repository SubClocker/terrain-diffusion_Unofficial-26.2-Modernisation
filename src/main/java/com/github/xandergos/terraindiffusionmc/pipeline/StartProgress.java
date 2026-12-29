package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.concurrent.atomic.AtomicInteger;

/** What the terrain is busy with while a world is opened, for the line on the loading screen. Nothing is decided from it. */
public final class StartProgress {
    private StartProgress() {
    }

    public enum Stage {
        /** No world of this mod is open here. */
        NONE, MODELS, PLANET_MAP,
        /** A new world: where it is to begin, and all the land around that has to be known for it. */
        SPAWN,
        LAND
    }

    private static final AtomicInteger TILES = new AtomicInteger();
    private static volatile Stage stage = Stage.NONE;
    private static volatile long since;

    static void enter(Stage now) {
        if (now != Stage.LAND || stage == Stage.MODELS) TILES.set(0);
        since = System.nanoTime();
        stage = now;
    }

    /** A new world looks for the place to begin at ({@code true}), or has it. */
    public static void spawn(boolean looking) {
        if (stage != Stage.NONE) enter(looking ? Stage.SPAWN : Stage.LAND);
    }

    static void tileMade() {
        TILES.incrementAndGet();
    }

    public static Stage stage() {
        return stage;
    }

    /** Whole seconds since the stage began. */
    public static int seconds() {
        return (int) ((System.nanoTime() - since) / 1_000_000_000L);
    }

    /** Tiles made since the world was opened. */
    public static int tilesMade() {
        return TILES.get();
    }
}
