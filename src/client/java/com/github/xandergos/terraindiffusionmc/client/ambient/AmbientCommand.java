package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * {@code /td-ambient} (client): {@code status} lists the positional ambient sounds playing (kind,
 * sound, distance, volume, occlusion, age) and the scanner's cost; {@code cells} the best clusters
 * of each kind near you and the distant shore; {@code probe} the weather driving them here.
 */
public final class AmbientCommand {
    private AmbientCommand() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(ClientCommands.literal("td-ambient")
                .executes(c -> print(c, AmbientSoundHandler.status(eye(c).x, eye(c).y, eye(c).z)))
                .then(ClientCommands.literal("status").executes(c -> print(c, AmbientSoundHandler.status(eye(c).x, eye(c).y, eye(c).z))))
                .then(ClientCommands.literal("cells").executes(c -> print(c, AmbientSoundHandler.cells(eye(c).x, eye(c).y, eye(c).z))))
                .then(ClientCommands.literal("probe").executes(c -> print(c, AmbientSoundHandler.probe(eye(c).x, eye(c).y, eye(c).z)))));
    }

    private static Vec3 eye(CommandContext<FabricClientCommandSource> c) {
        return c.getSource().getPlayer().getEyePosition();
    }

    private static int print(CommandContext<FabricClientCommandSource> c, List<String> lines) {
        for (String l : lines) c.getSource().sendFeedback(Component.literal(l));
        return lines.size();
    }
}
