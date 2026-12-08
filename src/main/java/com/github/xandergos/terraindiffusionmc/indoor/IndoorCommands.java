package com.github.xandergos.terraindiffusionmc.indoor;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomPhysics;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomScanner;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomShell;
import com.github.xandergos.terraindiffusionmc.indoor.core.ThermalProps;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static net.minecraft.commands.Commands.literal;

/**
 * {@code /td-indoor}: the room where the player stands, with what heats and cools it, or why it is outdoors (where its
 * air gets out). {@code /td-indoor block}: how the block the player looks at counts (other mods' blocks).
 */
public final class IndoorCommands {
    private IndoorCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("td-indoor").executes(IndoorCommands::show)
                .then(literal("block").executes(IndoorCommands::block)));
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        if (!(src.getEntity() instanceof ServerPlayer p)) {
            src.sendFailure(Component.literal("Only a player can ask"));
            return 0;
        }
        if (!IndoorClimate.applies(p.level())) {
            src.sendSuccess(() -> Component.literal("Indoor temperature does not run here (off in the config, not the "
                    + "overworld, or no regional weather)"), false);
            return 0;
        }
        IndoorClimate.Reading r = IndoorClimate.readingForPlayerNow(p);
        if (r == null) {
            String reason = outdoorsReason(p, IndoorClimate.lastOutdoors());
            src.sendSuccess(() -> Component.literal("Outdoors" + reason), false);
            return 1;
        }
        String msg = String.format(Locale.ROOT,
                "Indoors %.1f °C (heading for %.1f, day mean %.1f), outside %.1f °C; %d air blocks%s; "
                        + "losses %.0f W/K%s, heat %.0f W from blocks, %.0f W from bodies, %.0f W of sun; "
                        + "follows changes in %.1f game hours; draught %.0f %% of the outdoor wind",
                r.tempC(), r.steadyC(), r.dayMeanC(), r.outdoorC(), r.cells(), r.glass() ? ", glazed" : "",
                r.conductance(), r.toRooms() >= 0.5f
                        ? String.format(Locale.ROOT, " (%.0f of them to neighbouring rooms)", r.toRooms()) : "",
                r.sourcesW(), r.entitiesW(), r.solarW(), r.tauHours(), r.draught() * 100f) + cooling(r) + vents(r);
        src.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    /** What cools the room: melting ice and snow, evaporation, fixed coolers (empty when nothing does). */
    static String cooling(IndoorClimate.Reading r) {
        if (!(r.coolingW() >= 0.5f) && r.melting() == 0 && Float.isNaN(r.wetBulbC())) return "";
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "; cooling %.0f W", r.coolingW()));
        List<String> parts = new ArrayList<>();
        if (r.meltW() >= 0.5f || r.melting() > 0) {
            String m = String.format(Locale.ROOT, "ice and snow %.0f W", r.meltW());
            if (r.melting() > 0) {
                m += String.format(Locale.ROOT, " (%d block%s melting or drying", r.melting(), r.melting() == 1 ? "" : "s");
                if (Float.isFinite(r.nextMeltHours())) {
                    m += r.nextMeltHours() < 1f ? ", the next within the hour"
                            : String.format(Locale.ROOT, ", the next in about %.0f game hours", r.nextMeltHours());
                }
                m += ")";
            } else if (!TerrainDiffusionConfig.indoorMelting()) {
                m += " (not used up: indoor.melting=false)";
            }
            parts.add(m);
        }
        if (!Float.isNaN(r.wetBulbC())) {
            String e = String.format(Locale.ROOT, "evaporation %.0f W (wet bulb %.1f °C", r.evapW(), r.wetBulbC());
            if (Float.isFinite(r.vapourKPa())) {
                double rh = r.vapourKPa() / RoomPhysics.es(r.tempC());
                e += String.format(Locale.ROOT, ", room humidity %.0f %%", Math.min(100.0, rh * 100.0));
            }
            parts.add(e + ")");
        }
        if (r.coldW() >= 0.5f) parts.add(String.format(Locale.ROOT, "cold blocks %.0f W", r.coldW()));
        if (!parts.isEmpty()) b.append(": ").append(String.join(", ", parts));
        return b.toString();
    }

    /** What the open doors, windows and hatches do (empty when none is open). */
    static String vents(IndoorClimate.Reading r) {
        if (!(r.vents() > 0f)) return "";
        float d = r.outdoorC() - r.tempC();
        if (r.ventW() >= 0.5f) {
            return String.format(Locale.ROOT, "; open doors, windows and hatches flush %.0f W out (outdoor air %.1f K colder)",
                    r.ventW(), -d);
        }
        if (r.ventW() <= -0.5f) {
            return String.format(Locale.ROOT, "; open doors and windows let in %.0f W of warmer outdoor air (%.1f K warmer): "
                    + "close them by day, open them at night", -r.ventW(), d);
        }
        return "; open doors, windows and hatches: the outdoor air is about as warm as the room"
                + (d > 0f ? " (a roof hatch lets no warm air in)" : "");
    }

    /** Why the player is outdoors, with where the air gets out (a fresh scan from where they stand). */
    private static String outdoorsReason(ServerPlayer p, RoomScanner.Outdoors why) {
        if (!(p.level() instanceof ServerLevel level)) return "";
        if (why == RoomScanner.Outdoors.SKY || why == RoomScanner.Outdoors.TOO_BIG || why == null) {
            BlockPos start = start(level, p);
            RoomScanner.Result res = start != null ? IndoorClimate.diagnose(level, start) : null;
            if (res != null && !res.indoors()) {
                why = res.outdoors();
                if (why == RoomScanner.Outdoors.SKY) return sky(level, res);
                if (why == RoomScanner.Outdoors.TOO_BIG) return tooBig(res);
            }
        }
        if (why == null) return "";
        return switch (why) {
            case SKY -> " (the air here reaches the open sky)";
            case TOO_BIG -> " (the space is too big to be a room)";
            case UNLOADED -> " (it reaches unloaded chunks)";
            case NOT_PASSABLE -> " (standing in a block)";
        };
    }

    /** The cell a room is looked for from: the feet, the eyes, or the first open cell beside a doorway. */
    private static BlockPos start(ServerLevel level, ServerPlayer p) {
        ThermalProps props = InsulationTable.props();
        if (props == null) return null;
        BlockPos feet = p.blockPosition();
        if (props.passable(Block.getId(level.getBlockState(feet)))) return feet;
        BlockPos eye = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
        if (props.passable(Block.getId(level.getBlockState(eye)))) return eye;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos n = feet.relative(d);
            if (props.passable(Block.getId(level.getBlockState(n)))) return n;
        }
        return null;
    }

    private static String sky(ServerLevel level, RoomScanner.Result res) {
        long[] path = res.path();
        if (path == null || path.length == 0) return " (the air here reaches the open sky)";
        BlockPos out = pos(path[path.length - 1]);
        if (path.length == 1) return " (open sky above " + xyz(out) + ")";
        BlockPos via = pos(path[path.length - 2]);
        BlockState vs = level.getBlockState(via);
        StringBuilder b = new StringBuilder(" (the air here reaches the open sky at ").append(xyz(out));
        // the nearest block on the way out that has a body but lets air through (a window, a panel): that is what to
        // check. Air and plants without collision (grass under an eave) are skipped
        BlockPos culprit = null;
        BlockState cs = null;
        for (int k = path.length - 2; k >= Math.max(0, path.length - 10); k--) {
            BlockPos q = pos(path[k]);
            BlockState s = level.getBlockState(q);
            if (s.isAir()) continue;
            if (!s.getCollisionShape(level, q).isEmpty()) {
                culprit = q;
                cs = s;
                break;
            }
        }
        if (culprit != null) {
            if (!culprit.equals(via)) b.append(", last through ").append(vs.isAir() ? "an open gap" : id(vs))
                    .append(" at ").append(xyz(via));
            b.append(", after passing ").append(id(cs)).append(" at ").append(xyz(culprit))
                    .append(", which lets air through: check it with /td-indoor block");
        } else if (vs.isAir()) {
            b.append(", through an open gap at ").append(xyz(via));
        } else {
            b.append(", through ").append(id(vs)).append(" at ").append(xyz(via))
                    .append(", which lets air through: check it with /td-indoor block");
        }
        b.append("; ").append(res.visited() != null ? res.visited().length : 0).append(" air blocks searched)");
        return b.toString();
    }

    private static String tooBig(RoomScanner.Result res) {
        int[] box = res.box();
        int n = res.visited() != null ? res.visited().length : 0;
        String size = box != null ? String.format(Locale.ROOT, " in a %dx%dx%d box", box[3] - box[0] + 1,
                box[4] - box[1] + 1, box[5] - box[2] + 1) : "";
        return String.format(Locale.ROOT, " (the space is too big to be a room: the search reached %d air blocks%s; "
                        + "a room holds at most %d air blocks (indoor.max_room_blocks) within a %dx%dx%d box)",
                n, size, TerrainDiffusionConfig.indoorMaxRoomBlocks(), 2 * RoomScanner.HX + 1, 2 * RoomScanner.HY + 1,
                2 * RoomScanner.HZ + 1);
    }

    /** How the block the player looks at counts for indoor temperature. */
    private static int block(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        if (!(src.getEntity() instanceof ServerPlayer p) || !(p.level() instanceof ServerLevel level)) {
            src.sendFailure(Component.literal("Only a player can ask"));
            return 0;
        }
        ThermalProps props = InsulationTable.props();
        if (props == null) {
            src.sendFailure(Component.literal("The block table is not built (indoor temperature is not running)"));
            return 0;
        }
        HitResult hit = p.pick(p.blockInteractionRange(), 1f, false);
        if (!(hit instanceof BlockHitResult bh) || hit.getType() != HitResult.Type.BLOCK) {
            src.sendFailure(Component.literal("Look at a block"));
            return 0;
        }
        BlockPos at = bh.getBlockPos();
        BlockState s = level.getBlockState(at);
        String msg = describe(props, s) + " at " + xyz(at);
        src.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    static String describe(ThermalProps props, BlockState s) {
        int id = Block.getId(s);
        StringBuilder b = new StringBuilder(s.toString()).append(": ").append(InsulationTable.describe(s));
        if (props.passable(id)) {
            b.append("; passable: the room's air goes through it");
            if (props.overlayR[id] > 0f) b.append(String.format(Locale.ROOT, ", adds R %.2f to the floor", props.overlayR[id]));
        } else {
            b.append("; a barrier: ").append(String.format(Locale.ROOT, "R %.2f m²K/W, heat capacity %.1f, leak %.1f W/K",
                    props.r[id], props.mass[id], props.leak[id]));
            if (props.solar[id] > 0f) b.append(String.format(Locale.ROOT, ", lets %.0f %% of the sun in", props.solar[id] * 100f));
            List<String> f = new ArrayList<>();
            if (props.has(id, ThermalProps.FULL)) f.add("full block");
            if (props.has(id, ThermalProps.GROUND)) f.add("natural ground");
            if (props.has(id, ThermalProps.OPENING)) f.add("an opening");
            if (props.has(id, ThermalProps.SIDE_LEAK)) f.add("leaks at its sides only");
            if (!f.isEmpty()) b.append("; ").append(String.join(", ", f));
        }
        if (props.heat[id] > 0f) b.append(String.format(Locale.ROOT, "; gives %.0f W", props.heat[id]));
        else if (props.heat[id] < 0f) b.append(String.format(Locale.ROOT, "; cools: takes up %.0f W", -props.heat[id]));
        if (props.cools(id)) b.append("; ").append(coolingOf(props, id));
        return b.toString();
    }

    /** How a cooling block cools a room it stands in. */
    private static String coolingOf(ThermalProps props, int id) {
        List<String> f = new ArrayList<>();
        String into = props.into[id] < 0 ? "air" : id(Block.stateById(props.into[id]));
        boolean used = props.consumed(id) && TerrainDiffusionConfig.indoorMelting();
        if (!Float.isNaN(props.sinkC[id])) {
            String c = String.format(Locale.ROOT, "cold: takes up %.1f W per K the room is above %.0f °C for each face "
                    + "open to the room's air (ice or snow in the walls, floor or roof only insulates)",
                    RoomPhysics.H_COLD, props.sinkC[id]);
            if (used) {
                c += String.format(Locale.ROOT, "; melts after %.1f MJ into %s", props.budget[id] / 1e6, into);
            } else {
                c += "; never melts";
            }
            f.add(c);
        }
        if (props.wet[id] > 0f) {
            String w = String.format(Locale.ROOT, "evaporates: %.2f m² of water surface per %s face, cooling the room "
                    + "toward the wet bulb of its air", props.wet[id],
                    props.coolHas(id, ThermalProps.TOP_ONLY) ? "top" : "open");
            if (used && Float.isNaN(props.sinkC[id])) {
                w += String.format(Locale.ROOT, "; %.0f kg of water before it becomes %s",
                        props.budget[id] / RoomPhysics.L_V, into);
            } else if (Float.isNaN(props.sinkC[id])) {
                w += "; never dries out";
            }
            f.add(w);
        }
        return String.join("; ", f);
    }

    private static String id(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString();
    }

    private static BlockPos pos(long c) {
        return new BlockPos(RoomShell.unpackX(c), RoomShell.unpackY(c), RoomShell.unpackZ(c));
    }

    private static String xyz(BlockPos b) {
        return b.getX() + " " + b.getY() + " " + b.getZ();
    }
}
