package cubicproof;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.MobCategory;

import java.util.Locale;
import java.util.TreeMap;

/** Whether the game's own spawning brings anything where the player stands: all animals and monsters are taken away first, no new land is made meanwhile. */
final class Life {
    /** The night is looked for, not taken to be at 18000: the mod's sun stands by the longitude, and near the poles there is none in summer. */
    static void come(ClientGameTestContext ctx, TestSingleplayerContext sp, String name) {
        come(ctx, sp, name, true);
    }

    /** @param animals whether there is ground for them: on rock and snow there is none, and only monsters are asked for */
    static void come(ClientGameTestContext ctx, TestSingleplayerContext sp, String name, boolean animals) {
        BlockPos at = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition());
        int dark = -1;
        long night = 0;
        for (int day = 0; day < 2 && dark < 10; day++) { // (then half a year on)
            long from = day * 183L * 24_000;
            for (int h = 0; h < 24; h++) {
                long t = from + h * 1_000;
                sp.getServer().runCommand("time set " + t);
                int d = sp.getServer().computeOnServer(s -> LocalSun.active(s.overworld()) ? LocalSun.skyDarken(s.overworld(), at) : s.overworld().getSkyDarken());
                if (d > dark) {
                    dark = d;
                    night = t;
                }
            }
        }
        for (String c : new String[]{"gamemode creative @a", "difficulty normal", "gamerule spawn_mobs true", "gamerule advance_time false", "time set " + night, "kill @e[type=!player]"}) sp.getServer().runCommand(c);
        ctx.runOnClient(mc -> mc.player.getAbilities().flying = true); // (a spectator draws no monsters)
        int monsters = 0, others = 0;
        String kinds = "";
        long start = sp.getServer().computeOnServer(s -> s.overworld().getGameTime()), now = start;
        for (long end = System.nanoTime() + 240_000_000_000L; System.nanoTime() < end && now - start < 2400; ) {
            ctx.waitTicks(20);
            TreeMap<String, Integer> here = sp.getServer().computeOnServer(s -> {
                TreeMap<String, Integer> m = new TreeMap<>();
                for (var e : s.overworld().getAllEntities()) if (e.getType().getCategory() != MobCategory.MISC)
                    m.merge((e.getType().getCategory() == MobCategory.MONSTER ? "!" : "") + net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath(), 1, Integer::sum);
                return m;
            });
            int m = here.entrySet().stream().filter(e -> e.getKey().startsWith("!")).mapToInt(java.util.Map.Entry::getValue).sum(), all = here.values().stream().mapToInt(Integer::intValue).sum();
            if (all > monsters + others) kinds = here.toString().replace("!", "");
            monsters = Math.max(monsters, m);
            others = Math.max(others, all - m);
            now = sp.getServer().computeOnServer(s -> s.overworld().getGameTime());
        }
        Real.must(monsters > 0 && (others > 0 || !animals), String.format(Locale.ROOT, (animals ? "monsters and animals come" : "monsters come (animals are not asked for on rock and snow)") + ", %s: in the darkest hour there is (tick %d, sky darkened by %d) within %d ticks at most %d monsters and %d other animals at once; %s", name, night, dark, now - start, monsters, others, kinds));
        for (String c : new String[]{"gamerule spawn_mobs false", "gamemode spectator @a", "kill @e[type=!player]", "time set 6000"}) sp.getServer().runCommand(c);
    }

    private Life() {
    }
}
