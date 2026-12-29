package com.github.xandergos.terraindiffusionmc.world;

import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.structure.StructureSet;

/**
 * Which of the game's own structures a world gets, chosen when it is created and kept in
 * {@link WorldScaleSettingsState} under {@code feature_versions["structures"]}.
 *
 * <ul>
 *   <li>{@link #ALL} (1): everything the game knows.</li>
 *   <li>{@link #REALISTIC} (2): only what could stand in the real world: abandoned mines, wrecks, buried ruins and
 *   treasure, igloos (without the cellar under them), watchtowers, sunken ruins in shallow water, and the strongholds,
 *   without which the End cannot be reached. The default, also for worlds made before the setting.</li>
 * </ul>
 *
 * <p>Only the overworld of a Terrain Diffusion world is changed, and only structures of the game itself: those of
 * other mods and data packs, the Nether and the End stay as they are.
 */
public final class WorldStructures {
    public static final int ALL = 1, REALISTIC = 2;
    public static final int DEFAULT = REALISTIC;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "structures";

    /** Structures nobody would find in the real world. Monster rooms are a feature, not a structure: {@link #monsterRooms}. */
    public static final Set<String> UNREALISTIC = Set.of(
            "desert_pyramid", "jungle_pyramid", "swamp_hut", "mansion", "monument", "ancient_city", "trial_chambers",
            "ruined_portal", "ruined_portal_desert", "ruined_portal_jungle", "ruined_portal_swamp",
            "ruined_portal_mountain", "ruined_portal_ocean", "ruined_portal_nether");   // (one set; the Nether's own is not asked)

    /** Real sunken towns (Baiae, Pavlopetri, Port Royal) lie in at most a few tens of metres of water. */
    private static final double SUNKEN_DEPTH_M = 30;
    /** The ruins of the game are up to about this many blocks high: at small scales they need so much water. */
    private static final int SUNKEN_DEPTH_BLOCKS = 10;

    private static volatile int version = DEFAULT;
    private static final AtomicReference<Integer> PENDING = new AtomicReference<>();

    private WorldStructures() {
    }

    public static int version() {
        return version;
    }

    public static void set(int v) {
        version = v == ALL ? ALL : REALISTIC;
    }

    public static boolean realistic() {
        return version == REALISTIC;
    }

    /** False for a set of the game's own structures of which not one belongs in this world. */
    public static boolean allows(StructureSet set, BiomeSource biomes) {
        // 1:1: nothing of the game's is built yet. It draws the depth of mines and strongholds between the world's floor and the sea: kilometres down.
        boolean metre = WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE;
        if (!metre && !realistic() || !(biomes instanceof TerrainDiffusionBiomeSource)) return true;
        for (StructureSet.StructureSelectionEntry e : set.structures()) {
            // a structure without a key was written into the set itself: not the game's
            if (e.structure().unwrapKey().map(k -> !(metre ? Identifier.DEFAULT_NAMESPACE.equals(k.identifier().getNamespace()) : unrealistic(k.identifier()))).orElse(true)) return true;
        }
        return set.structures().isEmpty();
    }

    static boolean unrealistic(Identifier id) {
        return Identifier.DEFAULT_NAMESPACE.equals(id.getNamespace()) && UNREALISTIC.contains(id.getPath());
    }

    /** True if the small rooms with a monster spawner are built in this world's caves. */
    public static boolean monsterRooms() {
        return !realistic();
    }

    /** The deepest sea floor, in blocks below the sea, on which a town can have sunk. */
    public static int sunkenDepth() {
        return (int) Math.max(SUNKEN_DEPTH_BLOCKS, Math.round(SUNKEN_DEPTH_M / WorldPlanet.metresPerBlock()));
    }

    // ---- world-creation handoff (client and integrated server share the JVM) ----

    public static void setPending(int v) {
        PENDING.set(v == ALL ? ALL : REALISTIC);
    }

    public static int pendingOrDefault() {
        Integer p = PENDING.get();
        return p == null ? DEFAULT : p;
    }

    public static void consumePending() {
        PENDING.set(null);
    }
}
