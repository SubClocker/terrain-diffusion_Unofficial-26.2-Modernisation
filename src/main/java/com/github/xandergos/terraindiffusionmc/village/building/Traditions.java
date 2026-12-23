package com.github.xandergos.terraindiffusionmc.village.building;

import java.util.EnumMap;
import java.util.Map;

/** Which design draws a type in which {@link Tradition}; types and traditions without one keep the general design. */
final class Traditions {
    private static final Map<BuildingType, Map<Tradition, BuildingDesign>> BY = new EnumMap<>(BuildingType.class);

    private Traditions() {
    }

    private static void on(Tradition t, BuildingDesign d, BuildingType... types) {
        for (BuildingType b : types) BY.computeIfAbsent(b, k -> new EnumMap<>(Tradition.class)).put(t, d);
    }

    /**
     * A house of one storey in the share {@code low} of the plots, else one of several; where the plan of a town asks for storeys
     * ({@link BuildingSite#floors()}) or for a walk along a square, that decides.
     */
    private static BuildingDesign storeys(BuildingDesign flat, double low) {
        return (s, c) -> { if (s.floors() == 1 || s.floors() == 0 && !s.arcade() && height(s) < low) flat.build(s, c); else if (s.type() == BuildingType.HOUSE_TALL) Steads.draw(s, c); else House.draw(s, c); };
    }

    /** The share that decides between one storey and two. */
    private static double height(BuildingSite s) { return ((s.seed() * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53; }

    /** Part of the houses on cold coasts that are turf farms of one storey; the rest are of painted timber. */
    private static final double TURF = 0.45;

    static boolean turfHouse(BuildingSite s) { return height(s) < TURF; }

    static void register() {
        for (Tradition t : Tradition.values()) {
            // earth and clay countries build in one storey; only few rich houses have two
            boolean flatLand = t == Tradition.SAVANNA || t == Tradition.STEPPE;
            on(t, storeys(flatLand ? Ranges::draw : Steads::draw, flatLand ? 0.7 : 0), BuildingType.HOUSE_TALL);
            on(t, storeys(Cot::draw, flatLand ? 0.35 : 0), BuildingType.SHOP_HOUSE);
            on(t, storeys(Cot::draw, flatLand ? 1 : 0), BuildingType.ROW_HOUSE);
            on(t, Cot::draw, BuildingType.COTTAGE, BuildingType.HUT);
            on(t, Ranges::draw, BuildingType.CROFT);
            double low = switch (t) { case STEPPE -> 0.95; case BOREAL -> 0.6; case NORTH_COAST -> TURF; case SAVANNA -> 0.95; case TROPICS -> 0.65; case DESERT -> 0.4; case HIGHLAND -> 0.24; case COAST, INLAND -> 0.14; default -> 0.1; };
            on(t, storeys(Ranges::draw, low), BuildingType.HOUSE, BuildingType.FARMHOUSE);
        }
        for (Tradition t : Tradition.values()) on(t, Barn::draw, BuildingType.BARN, BuildingType.HAY_BARN, BuildingType.CART_SHED);
        // with its back to a wall it is a range in the ward of a castle
        BuildingCatalogue.register(BuildingType.STABLE, (s, c) -> { if (s.joinBack()) Quarters.draw(s, c); else Barn.draw(s, c); });
        for (Tradition t : Tradition.values()) on(t, Small::draw, BuildingType.COOP, BuildingType.SHED, BuildingType.DOVECOTE, BuildingType.ROOT_CELLAR, BuildingType.GRANARY);
        on(Tradition.NORTH_COAST, storeys(Ranges::draw, 1), BuildingType.FARMHOUSE);
        for (Tradition t : Tradition.values()) on(t, Courtyard::draw, BuildingType.COURTYARD_HOUSE);
        for (BuildingType t : new BuildingType[]{BuildingType.CHURCH, BuildingType.CHAPEL, BuildingType.TOWN_CHURCH, BuildingType.MINSTER, BuildingType.WAYSIDE_CHAPEL}) BuildingCatalogue.register(t, Worship::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.SMITHY, BuildingType.TANNERY, BuildingType.POTTERY, BuildingType.BAKEHOUSE, BuildingType.WOODCUTTER_YARD}) BuildingCatalogue.register(t, Trade::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.SMOKEHOUSE, BuildingType.WASH_HOUSE, BuildingType.KILN, BuildingType.BOAT_SHED}) BuildingCatalogue.register(t, Works::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.WATERMILL, BuildingType.WINDMILL, BuildingType.SAWMILL}) BuildingCatalogue.register(t, Mills::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.MINE_ADIT, BuildingType.MINE_SHAFT}) BuildingCatalogue.register(t, Industry::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.SMELTER, BuildingType.QUARRY, BuildingType.BRICKWORKS, BuildingType.CHARCOAL_BURNERS, BuildingType.PEAT_CUTTING, BuildingType.SALT_PANS,
                BuildingType.FISH_RACKS, BuildingType.NET_SHED}) BuildingCatalogue.register(t, Outwork::draw);
        BuildingCatalogue.register(BuildingType.WAREHOUSE, Depot::draw);
        BuildingCatalogue.register(BuildingType.BURIAL_GROUND, Rest::draw);
        BuildingCatalogue.register(BuildingType.HILL_CHAPEL, Hill::draw);
        BuildingCatalogue.register(BuildingType.OLD_CHURCH, Relic::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.ARMOURY, BuildingType.GUARDROOM}) BuildingCatalogue.register(t, Quarters::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.GATEHOUSE, BuildingType.WATCHTOWER, BuildingType.BARRACKS, BuildingType.ARMY_CAMP}) BuildingCatalogue.register(t, Guard::draw);
        BuildingCatalogue.register(BuildingType.INN, Hostels::draw);
        BuildingCatalogue.register(BuildingType.TOLL_HOUSE, Cot::draw);
        BuildingCatalogue.register(BuildingType.TOWER_HOUSE, ClanTower::draw);
        BuildingCatalogue.register(BuildingType.HOTEL, House::draw);
        BuildingCatalogue.register(BuildingType.CORNER_HOUSE, House::draw);
        BuildingCatalogue.register(BuildingType.PASSAGE_HOUSE, House::draw);
        BuildingCatalogue.register(BuildingType.TENEMENT, Tenement::draw);
        BuildingCatalogue.register(BuildingType.TOWN_HALL, TownHall::draw);
        BuildingCatalogue.register(BuildingType.CLOISTER, Cloister::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.HERMITAGE, BuildingType.ABBEY_GATE, BuildingType.PRESS_HOUSE, BuildingType.BEE_HOUSE}) BuildingCatalogue.register(t, Hermitage::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.LIGHTHOUSE, BuildingType.HARBOUR_LIGHT, BuildingType.ROCK_LIGHT, BuildingType.BEACON, BuildingType.LANDING}) BuildingCatalogue.register(t, Lights::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.VILLAGE_HALL, BuildingType.MARKET_HALL}) BuildingCatalogue.register(t, Halls::draw);
        for (BuildingType t : new BuildingType[]{BuildingType.MARKET_STALL, BuildingType.WELL}) BuildingCatalogue.register(t, Stands::draw);
        for (Tradition t : Tradition.values()) on(t, Steads::draw, BuildingType.TAVERN);
        for (var e : BY.entrySet()) {
            Map<Tradition, BuildingDesign> by = e.getValue();
            BuildingCatalogue.register(e.getKey(), (s, c) -> by.get(s.palette().tradition()).build(s, c));
        }
    }
}
