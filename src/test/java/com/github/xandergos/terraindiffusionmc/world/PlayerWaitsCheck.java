package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;

/**
 * How long a player waits for his land ({@link PlayerWaits}): as long as somebody is making it, be it hours, for the game would
 * stand still over the same work; but when nobody makes it, or its making has failed, the game waits in its own way
 * after ten seconds, which has it made. Asked of the game's own record of a chunk.
 */
public final class PlayerWaitsCheck {
    private static int wrong;

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Field full = ChunkHolder.class.getDeclaredField("fullChunkFuture");
        full.setAccessible(true);
        ChunkHolder chunk = new ChunkHolder(new ChunkPos(3, -5), ChunkLevel.byStatus(FullChunkStatus.FULL), LevelHeightAccessor.create(-64, 384), null, (p, old, now, set) -> { }, (p, edge) -> java.util.List.of());

        say("no record of the chunk: nobody makes it", !PlayerWaits.underWay(null));
        say("a chunk nobody has asked for as a finished one: nobody makes it", !PlayerWaits.underWay(chunk));
        CompletableFuture<ChunkResult<?>> work = new CompletableFuture<>();
        full.set(chunk, work);
        say("asked for and not finished: somebody makes it", PlayerWaits.underWay(chunk));

        // land that is being made: an hour and a half, far beyond the two minutes after which the game stood still before
        PlayerWaits.State s = new PlayerWaits.State();
        boolean on = true;
        for (int i = 0; i < 20 * 5400; i++) on &= s.goesOn(PlayerWaits.underWay(chunk));
        say("he waits for an hour and a half while it is being made", on);
        work.complete(ChunkResult.of(null));
        say("its work is done: nobody makes it any more", !PlayerWaits.underWay(chunk));
        say("he goes on from there, once", s.over() && !s.over());

        // the making breaks off
        CompletableFuture<ChunkResult<?>> broken = new CompletableFuture<>();
        full.set(chunk, broken);
        for (int i = 0; i < 500; i++) on &= s.goesOn(PlayerWaits.underWay(chunk));
        broken.completeExceptionally(new IllegalStateException("made up"));
        say("its making has failed: nobody makes it", on && !PlayerWaits.underWay(chunk));
        int n = 0;
        while (n < 10_000 && s.goesOn(PlayerWaits.underWay(chunk))) n++;
        say("the game waits in its own way after " + (n + 1) + " ticks without anybody", n + 1 == PlayerWaits.NOBODY);
        say("and he goes on once the land is there", s.over() && !s.over());

        // somebody takes it up again in time: the count begins anew
        PlayerWaits.State t = new PlayerWaits.State();
        on = true;
        for (int k = 0; k < 5; k++) {
            for (int i = 0; i < PlayerWaits.NOBODY - 1; i++) on &= t.goesOn(false);
            on &= t.goesOn(true);
        }
        say("gaps shorter than that do not end his wait", on);

        if (wrong > 0) {
            System.out.println("PlayerWaitsCheck: " + wrong + " wrong");
            System.exit(1);
        }
        System.out.println("PlayerWaitsCheck: all right");
    }

    private static void say(String what, boolean right) {
        System.out.println((right ? "  right: " : "  WRONG: ") + what);
        if (!right) wrong++;
    }
}
