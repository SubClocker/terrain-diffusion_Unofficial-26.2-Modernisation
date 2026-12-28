package com.github.xandergos.terraindiffusionmc.village.building;

import java.util.ArrayList;
import java.util.List;

/**
 * What stands on the boards that hang over the street: the trade of the house, or the name of an inn. The lines are keys of the
 * language file, so everyone reads them in his own language; a house keeps its words for good, as they follow from its seed.
 */
public final class Signs {
    /** All keys begin with this; anything else on a sign is a name and is shown as it is. */
    public static final String KEY = "terrain-diffusion-mc.sign.";

    private static final String[] WHAT = {"red", "white", "black", "golden", "blue", "green", "silver", "old", "merry", "lucky"};
    private static final String[] ALL = {"barrel", "bell", "goose", "horse", "kettle", "key", "lantern", "rooster", "star", "wheel", "fox", "oak"},
            GREEN = {"boar", "bridge", "plough", "stag", "vine", "bear"}, DRY = {"camel", "lion", "moon", "palm", "well"}, SEA = {"anchor", "fish", "gull", "ship"};

    private Signs() {
    }

    /** The four lines of a sign on a house whose nearest work place is {@code job} (null for none). */
    static String[] words(BuildingSite s, String job) {
        return switch (s.type()) {
            case INN, TAVERN, HOTEL -> inn(s);
            default -> new String[]{"", KEY + "trade." + trade(s.type(), job), "", ""};
        };
    }

    private static String[] inn(BuildingSite s) {
        long h = s.seed() * 0x9E3779B97F4A7C15L ^ 0x51615L;
        h ^= h >>> 29;
        List<String> of = new ArrayList<>(List.of(ALL));
        of.addAll(List.of(switch (s.palette().tradition()) { case DESERT, SAVANNA, STEPPE -> DRY; case NORTH_COAST, COAST, TROPICS -> SEA; default -> GREEN; }));
        return new String[]{"", KEY + "inn." + WHAT[(int) ((h >>> 8 & 0xFFFF) % WHAT.length)], KEY + "inn." + of.get((int) ((h >>> 24 & 0xFFFF) % of.size())), ""};
    }

    private static String trade(BuildingType type, String job) {
        return switch (type) {
            case BAKEHOUSE -> "baker";
            case SMITHY -> "smith";
            case TANNERY -> "leather";
            case POTTERY -> "pots";
            case WOODCUTTER_YARD, SAWMILL -> "timber";
            case TOLL_HOUSE -> "toll";
            default -> job == null ? "goods" : switch (job) {
                case "butcher" -> "butcher";
                case "farmer" -> "grocer";
                case "fisherman" -> "fish";
                case "mason" -> "mason";
                case "cartographer" -> "maps";
                case "librarian" -> "books";
                case "cleric" -> "remedies";
                case "fletcher" -> "bows";
                case "shepherd" -> "cloth";
                case "leatherworker" -> "leather";
                case "weaponsmith", "toolsmith", "armorer" -> "smith";
                default -> "goods";
            };
        };
    }

    /** Every key a sign can carry, for the check of the language file. */
    static List<String> keys() {
        List<String> all = new ArrayList<>();
        for (String[] of : new String[][]{WHAT, ALL, GREEN, DRY, SEA}) for (String w : of) all.add(KEY + "inn." + w);
        for (BuildingType t : BuildingType.values()) for (String j : new String[]{null, "butcher", "farmer", "fisherman", "mason", "cartographer", "librarian", "cleric", "fletcher", "shepherd", "leatherworker", "smith", "toolsmith"}) {
            String k = KEY + "trade." + trade(t, j);
            if (!all.contains(k)) all.add(k);
        }
        return all;
    }
}
