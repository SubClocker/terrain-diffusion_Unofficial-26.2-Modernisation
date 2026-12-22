"""
Transitional (ecotone) biomes added after the variants: 11 new parents (ids 163-173) and one
regional variant each (ids 174-184). They are appended after variants.py has run, so no
existing id moves.

Each one is a real, distinct formation that fills a border where two zonal biomes used to
meet abruptly (measured on the test world): semi-desert grassland between desert and
savanna/steppe, the krummholz belt and the mountain birch tree line, thornveld, forest-steppe,
the Mongolian larch forest-steppe, Australian saltbush plains, the Guinean forest-savanna
mosaic, the Argentine espinal, semi-evergreen tropical forest and the Gobi desert steppe.
BiomeClassifier decides where they occur (bands set on topoclimate, so their edges follow
slopes and hollows); a record here only says what the biome looks like.

Vegetation density varies inside each biome through noise_threshold_count clumping (tree
islands, groves and bare ground), as in the older transitional biomes.
"""
from __future__ import annotations

from wg import S, p_solid
import flora as F
from flora import PLANT, patch, trees, tree_clusters, boulders, stones, fallen_logs
from surface import Surface, fine, mid
from biomes import (B, V, veg, ROCK, SEA_FLOOR, GRASS, PODZOL, DIRT, COARSE, SAND, RSAND, GRAVEL, MUD, PMUD,
                    MOSS, MUS, spawners, fl, grass, dunes, snow_patches, termite_mounds, tags, LAND, STD_PORTAL)

TERRA = S("red_terracotta")

# ===========================================================================
# New transitional parents (ids 163-173)
# ===========================================================================

# 163: Sahel acacia-grass steppe, Chihuahuan desert grassland (black grama, tobosa, scattered
# mesquite), Karoo-Kalahari margins: the warm side of the desert edge
B("semi_desert_grassland", "Semi-Desert Grassland", 12, temp=1.6, downfall=0.12,
  grass="#b9ae6a", foliage="#9c9a5c", dry="#b49a5e", water="desert", sky="dry", fog="dry", music=MUS("desert"),
  golem_melts=True,
  surface=Surface(top=[(RSAND, mid(0.45)), (COARSE, fine(0.35)), (SAND, fine(-1.0, -0.5)), GRASS],
                  under=[(RSAND, mid(0.3)), DIRT], steep=ROCK["redrock"], wet_top=SEA_FLOOR["lake"]),
  spawns=spawners("savanna", "desert"),
  tags=tags(LAND, STD_PORTAL, extra={"has_structure/village_savanna", "spawns_warm_variant_farm_animals"}))

# 164: Rocky Mountain and Alpine tree line: flagged, mat-forming spruce, fir and stone pine in
# tree islands scattered through alpine meadow
B("krummholz_treeline", "Krummholz Treeline", 12, temp=0.1, downfall=0.6,
  grass="#7f9a68", foliage="#4f6e4c", dry="#8c8a62", water="glacial", sky="alpine", fog="alpine",
  music=MUS("snowy_slopes"), mountain=True,
  surface=Surface(top=[(MOSS, fine(0.55)), (COARSE, fine(-1.0, -0.55)), (GRAVEL, fine(-0.55, -0.4)), GRASS],
                  under=DIRT, steep=ROCK["mountain"], wet_top=SEA_FLOOR["rocky"]),
  spawns=spawners("alpine", "cold"),
  tags=tags(LAND, STD_PORTAL, extra={"is_mountain", "has_structure/igloo", "spawns_cold_variant_farm_animals",
                                     "has_structure/ruined_portal_mountain"}))

# 165: Fennoscandian / Icelandic mountain birch (Betula pubescens czerepanovii), Kamchatka stone
# birch: the oceanic tree line, polycormic crooked birch over a crowberry-bilberry heath
B("mountain_birch_woodland", "Mountain Birch Woodland", 12, temp=0.25, downfall=0.75,
  grass="#86a05e", foliage="#7aa45a", dry="#8c7a50", water="boreal", sky="boreal", fog="boreal", music=MUS("forest"),
  surface=Surface(top=[(MOSS, fine(0.5)), (PODZOL, fine(-1.0, -0.4)), GRASS], under=DIRT, steep=ROCK["granite"],
                  wet_top=SEA_FLOOR["peat"]),
  spawns=spawners("boreal"),
  tags=tags(LAND, STD_PORTAL, extra={"is_forest", "has_structure/village_taiga", "spawns_cold_variant_farm_animals"}))

# 166: highveld thornveld (Vachellia karroo over red grass Themeda), Tamaulipan thornscrub,
# Gran Chaco margins: frost-prone warm-temperate semi-arid grassland with flat-topped thorn trees
B("thornveld", "Thornveld", 12, temp=1.2, downfall=0.3,
  grass="#a9a75c", foliage="#7f8f4a", dry="#ad8f55", water="temperate", sky="dry", fog="dry", music=MUS("meadow"),
  surface=Surface(top=[(COARSE, fine(0.6)), (RSAND, mid(0.7)), GRASS], under=DIRT, steep=ROCK["sandstone"],
                  wet_top=SEA_FLOOR["lake"]),
  spawns=spawners("savanna"),
  tags=tags(LAND, STD_PORTAL, extra={"is_savanna", "has_structure/village_savanna",
                                     "spawns_warm_variant_farm_animals"}))

# 167: East European / Kazakh forest-steppe: forb-rich meadow steppe on chernozem, oak, lime,
# maple and birch groves on pole-facing slopes and in ravines (the classifier places the groves)
B("forest_steppe", "Forest-Steppe", 12, temp=0.6, downfall=0.45,
  grass="#a2b45e", foliage="#6f9a48", dry="#a78f5a", water="lake", sky="temperate", fog="temperate",
  music=MUS("meadow"),
  surface=Surface(top=[(COARSE, fine(0.75)), GRASS], under=[(MUD, mid(0.6)), DIRT], steep=ROCK["limestone"],
                  wet_top=SEA_FLOOR["lake"]),
  spawns=spawners("grassland"),
  tags=tags(LAND, STD_PORTAL, extra={"has_structure/village_plains", "has_structure/pillager_outpost"}))

# 168: Mongolian / Altai larch forest-steppe: Larix sibirica on shaded slopes, steppe on the
# sunny ones (the classifier splits the slopes); Rocky Mountain parks; Tian Shan
B("mountain_forest_steppe", "Mountain Forest-Steppe (Larch)", 12, temp=0.3, downfall=0.35,
  grass="#98a660", foliage="#7d9a52", dry="#9c8a5a", water="boreal", sky="alpine", fog="alpine", music=MUS("grove"),
  mountain=True,
  surface=Surface(top=[(PODZOL, fine(0.65)), (COARSE, fine(-1.0, -0.6)), GRASS], under=DIRT, steep=ROCK["mountain"],
                  wet_top=SEA_FLOOR["rocky"]),
  spawns=spawners("highland"),
  tags=tags(LAND, STD_PORTAL, extra={"is_forest", "is_taiga", "is_mountain", "has_structure/village_taiga",
                                     "spawns_cold_variant_farm_animals"}))

# 169: Australian saltbush / bluebush plains (Atriplex vesicaria, Maireana sedifolia) of the
# Riverina, the Nullarbor and the Lake Eyre margins: the Australasian realm's desert edge
B("chenopod_shrubland", "Chenopod Shrubland (Saltbush)", 12, temp=1.5, downfall=0.12,
  grass="#a5a77a", foliage="#8a9a86", dry="#b39a6a", water="salt", sky="desert", fog="desert", music=MUS("desert"),
  golem_melts=True,
  surface=Surface(top=[(RSAND, mid(0.3)), (PMUD, fine(0.4)), (COARSE, fine(-1.0, -0.4)), (TERRA, fine(-0.4, -0.3)),
                       GRASS],
                  under=[(RSAND, mid(0.2)), DIRT], steep=ROCK["ironstone"], wet_top=SEA_FLOOR["mud"]),
  spawns=spawners("scrub", "desert"),
  tags=tags(LAND, STD_PORTAL, extra={"spawns_warm_variant_farm_animals", "has_structure/village_savanna"}))

# 170: Guinean and Congolian forest-savanna mosaic: elephant grass on the interfluves, closed
# forest islands and galleries in the valleys (the classifier puts monsoon forest there)
B("forest_savanna_mosaic", "Forest-Savanna Mosaic", 12, temp=1.2, downfall=0.75,
  grass="#9fb24a", foliage="#5f9a3a", dry="#b0954e", water="tropic_fresh", sky="tropic", fog="tropic",
  music=MUS("jungle"),
  surface=Surface(top=[(COARSE, fine(0.55)), (RSAND, mid(0.75)), GRASS], under=[(TERRA, mid(0.6)), DIRT],
                  steep=ROCK["laterite"], wet_top=SEA_FLOOR["mud"]),
  spawns=spawners("savanna"),
  tags=tags(LAND, STD_PORTAL, extra={"is_savanna", "has_structure/village_savanna",
                                     "spawns_warm_variant_farm_animals"}))

# 171: Argentine espinal (algarrobo Prosopis, tala Celtis, espinillo Vachellia caven), Albany
# thicket margins, Texas mesquite-oak: low broad-crowned thorn woodland, warm-temperate sub-humid
B("espinal", "Espinal (Thorn Woodland)", 12, temp=0.9, downfall=0.45,
  grass="#9cad58", foliage="#6e8f40", dry="#a48a52", water="temperate", sky="temperate", fog="temperate",
  music=MUS("meadow"),
  surface=Surface(top=[(COARSE, fine(0.6)), GRASS], under=DIRT, steep=ROCK["sandstone"], wet_top=SEA_FLOOR["lake"]),
  spawns=spawners("scrub"),
  tags=tags(LAND, STD_PORTAL, extra={"is_savanna", "has_structure/village_savanna",
                                     "spawns_warm_variant_farm_animals"}))

# 172: moist semi-evergreen forest of Thailand and Myanmar (dipterocarp-teak mixes), the
# semi-deciduous forests of Ghana and Ivory Coast: between rainforest and monsoon forest
B("semi_evergreen_forest", "Semi-Evergreen Tropical Forest", 12, temp=1.0, downfall=0.85,
  grass="#7fa448", foliage="#5f8f34", dry="#9a8a48", water="tropic_fresh", sky="humid", fog="humid",
  music=MUS("jungle"),
  surface=Surface(top=[(PODZOL, fine(0.5)), (COARSE, fine(-1.0, -0.6)), GRASS], under=[(TERRA, mid(0.65)), DIRT],
                  steep=ROCK["laterite"], wet_top=SEA_FLOOR["mud"]),
  spawns=spawners("jungle"),
  tags=tags(LAND, STD_PORTAL, extra={"is_jungle", "is_forest", "has_structure/jungle_temple",
                                     "spawns_warm_variant_farm_animals"}))

# 173: Gobi desert steppe (Stipa gobica, Allium polyrrhizum, Anabasis and Reaumuria dwarf shrubs
# on gravel pavement), the Great Basin shadscale-bunchgrass transition: the cold desert edge
B("desert_steppe", "Desert Steppe", 12, temp=0.45, downfall=0.12,
  grass="#a9a875", foliage="#8f9468", dry="#ad9a6a", water="desert", sky="dry", fog="dry", music=MUS("desert"),
  surface=Surface(top=[(GRAVEL, fine(0.35)), (COARSE, fine(-1.0, -0.2)), (SAND, mid(0.6)), GRASS],
                  under=[(GRAVEL, fine(0.2)), DIRT], steep=ROCK["grey"], wet_top=SEA_FLOOR["lake"]),
  spawns=spawners("steppe"),
  tags=tags(LAND, STD_PORTAL, extra={"has_structure/village_plains", "has_structure/pillager_outpost",
                                     "spawns_cold_variant_farm_animals"}))


# ---------------------------------------------------------------------------
# Vegetation of the new parents
# ---------------------------------------------------------------------------

@veg("semi_desert_grassland")
def _(b):
    # bunchgrass tussocks in clumps with bare ground between; mesquite, creosote and thorn shrubs
    patch(b, "grama", PLANT["dry_grass"], tries=40, noise=(0.0, 2, 10))
    grass(b, 3, "short_grass", tries=24)
    trees(b, "shrubs", [("saxaul", 3), ("shrub_thorn", 2), ("acacia", 1)], noise=(0.3, 0.4, 1.4))
    patch(b, "dead_bush", PLANT["dead_bush"], 0.6, tries=8)
    patch(b, "flowers", fl("t_semi_desert", ("golden_dandelion", 2), ("wildflowers", 1)), 0.2, tries=8)
    termite_mounds(b, 0.03)
    stones(b, "stones", [(S("red_sandstone"), 1), (S("cobblestone"), 1)], 0.2)


@veg("krummholz_treeline")
def _(b):
    # tree islands of mat-forming conifers in alpine meadow, thinning out with the noise
    tree_clusters(b, "islands", "krummholz", None, per_cluster=(3, 6), spread=2, noise=(0.2, 0.5, 4))
    trees(b, "stunted", [("spruce_stunted", 3), ("subalpine_fir", 2), ("pine_twisted", 1), ("shrub_juniper", 2)],
          noise=(0.1, 0.3, 2.0))
    grass(b, 5, "short_grass", tries=40)
    patch(b, "flowers", fl("t_krummholz", ("cornflower", 2), ("oxeye_daisy", 1), ("poppy", 1), ("allium", 1)),
          0.8, tries=16)
    patch(b, "moss", PLANT["moss_carpet"], 0.4, tries=12)
    snow_patches(b, 1.5)
    stones(b, "stones", [(S("cobblestone"), 2), (S("andesite"), 1)], 0.6)


@veg("mountain_birch_woodland")
def _(b):
    # polycormic, crooked birch stems in groups over a crowberry-bilberry heath
    tree_clusters(b, "birch_clumps", "birch", 4, per_cluster=(2, 4), spread=1)
    trees(b, "scrub", [("birch", 4), ("shrub_dwarf_birch", 2), ("shrub_willow", 2)], noise=(0.0, 1, 4))
    patch(b, "heath", PLANT["berries"], 1, tries=16)
    patch(b, "moss", PLANT["moss_carpet"], 1.5, tries=24)
    grass(b, 6, "short_grass", tries=48)
    patch(b, "ferns", PLANT["fern"], 2, tries=24)
    patch(b, "flowers", fl("t_mountain_birch", ("cornflower", 1), ("azure_bluet", 1), ("oxeye_daisy", 1)),
          0.4, tries=10)


@veg("thornveld")
def _(b):
    # flat-topped acacias and thorn shrubs, sparse to moderate, over a red-grass sward
    trees(b, "thorn_trees", [("acacia", 3), ("acacia_wide", 1), ("shrub_thorn", 3)], noise=(0.2, 0.5, 2.5))
    patch(b, "red_grass", PLANT["tall_grass"], 3, tries=32)
    grass(b, 8, "short_grass", tries=56)
    patch(b, "dry", PLANT["dry_grass"], 2, tries=24)
    termite_mounds(b, 0.05)
    patch(b, "flowers", fl("t_thornveld", ("golden_dandelion", 2), ("orange_tulip", 1), ("allium", 1)), 0.3, tries=10)
    stones(b, "stones", [(S("sandstone"), 1), (S("cobblestone"), 1)], 0.2)


@veg("forest_steppe")
def _(b):
    # meadow steppe with small groves (the large groves on shaded slopes are forest pixels)
    trees(b, "groves", [("oak", 3), ("linden", 2), ("maple", 1), ("birch", 2)], noise=(0.35, 0.2, 3))
    patch(b, "feather_grass", PLANT["tall_grass"], 6, tries=48)
    grass(b, 10, "short_grass", tries=64)
    patch(b, "berries", PLANT["berries_young"], 0.3, tries=8)
    patch(b, "forbs", fl("t_forest_steppe", ("cornflower", 2), ("allium", 2), ("oxeye_daisy", 2), ("poppy", 1),
                         ("wildflowers", 2)), 1.2, tries=32)


@veg("mountain_forest_steppe")
def _(b):
    # open larch stands over a steppe sward (shaded slopes); the sunny slopes are steppe pixels
    trees(b, "larch", [("larch", 5), ("pine", 1), ("birch", 1)], noise=(0.0, 2, 6))
    patch(b, "dry", PLANT["dry_grass"], 3, tries=32)
    grass(b, 8, "short_grass", tries=56)
    patch(b, "flowers", fl("t_mountain_forest_steppe", ("allium", 2), ("cornflower", 1), ("oxeye_daisy", 1)),
          0.6, tries=12)
    stones(b, "stones", [(S("andesite"), 1), (S("cobblestone"), 1)], 0.4)
    fallen_logs(b, "fallen", "spruce_log", 0.2, mossy=False)


@veg("chenopod_shrubland")
def _(b):
    # low grey-blue saltbush and bluebush mounds, clumped; scattered myall and mulga
    patch(b, "saltbush", PLANT["bush"], tries=32, noise=(0.0, 3, 9))
    patch(b, "dry", PLANT["dry_grass"], 3, tries=32)
    patch(b, "dead_bush", PLANT["dead_bush"], 1, tries=10)
    trees(b, "myall", [("saxaul", 1), ("shrub_thorn", 1)], 0.3)
    patch(b, "ephemerals", fl("t_chenopod", ("golden_dandelion", 1), ("wildflowers", 1)), 0.2, tries=8)
    stones(b, "gibbers", [(TERRA, 1)], 0.3)


@veg("forest_savanna_mosaic")
def _(b):
    # tall elephant grass with closed forest islands
    patch(b, "elephant_grass", PLANT["tall_grass"], 10, tries=64)
    grass(b, 6, "short_grass", tries=48)
    tree_clusters(b, "forest_islands", "rainforest_tree", None, per_cluster=(4, 9), spread=4, noise=(0.45, 0, 1.5))
    trees(b, "trees", [("teak", 2), ("kapok", 1), ("palm", 1)], noise=(0.3, 0.2, 2))
    termite_mounds(b, 0.1)
    patch(b, "flowers", fl("t_forest_savanna", ("orange_tulip", 1), ("golden_dandelion", 1)), 0.3, tries=10)


@veg("espinal")
def _(b):
    # low broad-crowned algarrobo and tala woodland with thorn shrubs, 30-60 % cover
    trees(b, "woodland", [("acacia_wide", 4), ("live_oak", 1), ("shrub_thorn", 3), ("saxaul", 1)], noise=(0.0, 2, 6))
    grass(b, 8, "short_grass", tries=56)
    patch(b, "tall", PLANT["tall_grass"], 2, tries=24)
    patch(b, "flowers", fl("t_espinal", ("golden_dandelion", 1), ("oxeye_daisy", 1), ("allium", 1)), 0.5, tries=12)
    patch(b, "berries", PLANT["berries_young"], 0.2, tries=6)


@veg("semi_evergreen_forest")
def _(b):
    # mixed evergreen and deciduous canopy, about 70 % of rainforest density, litter on the floor
    trees(b, "canopy", [("rainforest_tree", 3), ("sal", 3), ("teak", 2), ("kapok", 1)], 9)
    trees(b, "understory", [("rainforest_understory", 1)], 3, under=True)
    patch(b, "bamboo", PLANT["bamboo"], 0.3, tries=8)
    patch(b, "litter", PLANT["leaf_litter"], 2, tries=32)
    grass(b, 4, "short_grass", tries=32)
    patch(b, "ferns", PLANT["fern"], 3, tries=32)


@veg("desert_steppe")
def _(b):
    # feather-grass tussocks and dwarf shrubs on gravel pavement, 10-25 % cover
    patch(b, "feather_grass", PLANT["dry_grass"], tries=32, noise=(0.0, 1, 6))
    grass(b, 2, "short_grass", tries=20)
    patch(b, "dwarf_shrubs", PLANT["bush"], 1.5, tries=16)
    trees(b, "shrubs", [("sagebrush", 2), ("saxaul", 1)], 0.4)
    patch(b, "dead_bush", PLANT["dead_bush"], 0.5, tries=8)
    patch(b, "onions", fl("t_desert_steppe", ("allium", 3), ("dandelion", 1)), 0.3, tries=8)
    stones(b, "stones", [(S("cobblestone"), 1), (S("andesite"), 1), (S("gravel"), 1)], 0.8)


# ===========================================================================
# Their regional variants (ids 174-184)
# ===========================================================================

# nebkhas: sand hummocks heaped round mesquite (Chihuahuan Desert, Sahel)
V("semi_desert_grassland", "mesquite_coppice_dunes", "Mesquite Coppice Dunes", grass="#c2b276",
  surf=dict(top=[(RSAND, mid(0.4)), SAND], under=[(RSAND, mid(0.4)), SAND]))
# Pinus mugo "Latschen" belt of the Alps and Carpathians
V("krummholz_treeline", "dwarf_mountain_pine", "Dwarf Mountain Pine Thicket", foliage="#3f6440",
  surf=dict(top=[(MOSS, fine(0.3)), (COARSE, fine(-1.0, -0.4)), PODZOL]))
# Epirrita / Operophtera moth outbreaks in Finnmark: grey dead stems over a lush grass layer
V("mountain_birch_woodland", "moth_killed_birch_woodland", "Inland Mountain Birch Woodland", grass="#9aa868",
  foliage="#9aa070", tags_remove={"is_forest"})
# vertisols ("black cotton soil", turf) with Vachellia nilotica and V. tortilis
V("thornveld", "black_clay_thornveld", "Black-Clay Turf Thornveld", grass="#9aa257",
  surf=dict(top=[(MUD, fine(0.2)), (PMUD, fine(-1.0, -0.2)), GRASS], under=[(MUD, mid(0.0)), DIRT]))
# Scots pine forests on the sandy river terraces of the forest-steppe (Ukraine, Don)
V("forest_steppe", "steppe_pine_bor", "Steppe Pine Bor", foliage="#4f7a40", tags_add={"is_forest"},
  surf=dict(top=[(SAND, mid(0.2)), (PODZOL, fine(0.1)), GRASS], under=[(SAND, mid(0.0)), DIRT]))
# post-fire Betula platyphylla and aspen stands in the Mongolian larch forest
V("mountain_forest_steppe", "larch_burn", "Larch Burn (Birch Regrowth)", grass="#a0aa66", foliage="#8aa456",
  surf=dict(top=[(COARSE, fine(0.3)), (S("black_terracotta"), fine(-1.0, -0.8)), GRASS]))
# stony desert pavement (Sturt's Stony Desert)
V("chenopod_shrubland", "gibber_plain", "Gibber Plain", grass="#b0a070",
  surf=dict(top=[(TERRA, fine(0.1)), (S("brown_terracotta"), fine(-1.0, -0.3)), RSAND],
            under=[(RSAND, mid(0.0)), DIRT]))
# lateritic crust plateaus ("bowe") of Guinea and Mali
V("forest_savanna_mosaic", "bowal_ironstone_grassland", "Bowal Ironstone Grassland", grass="#b0a456",
  tags_remove={"is_savanna"},
  surf=dict(top=[(TERRA, fine(0.2)), (S("orange_terracotta"), fine(-1.0, -0.4)), (COARSE, fine(-0.4, -0.1)), GRASS],
            under=[(TERRA, mid(-1.0)), DIRT]))
# Butia yatay palm savannas on sandy soils (Entre Rios)
V("espinal", "yatay_palm_grove", "Yatay Palm Grove", grass="#a2b06a",
  surf=dict(top=[(SAND, mid(0.3)), GRASS], under=[(SAND, mid(0.1)), DIRT]))
# deciduous dipterocarp forest on laterite ridges (Thailand, Cambodia)
V("semi_evergreen_forest", "dry_dipterocarp_woodland", "Dry Dipterocarp Woodland", grass="#a09a52",
  foliage="#7f8a3e", tags_remove={"is_jungle", "has_structure/jungle_temple"}, tags_add={"is_savanna"},
  surf=dict(top=[(COARSE, fine(0.2)), (TERRA, fine(-1.0, -0.5)), GRASS]))
# Haloxylon stands on sandy depressions (Gobi, Karakum)
V("desert_steppe", "saxaul_woodland", "Saxaul Woodland", grass="#b2a678",
  surf=dict(top=[(SAND, mid(-0.2)), (GRAVEL, fine(0.4)), COARSE], under=[(SAND, mid(-0.2)), DIRT]))


@veg("mesquite_coppice_dunes")
def _(b):
    dunes(b, "coppice", 3, wavelength=14.0, coverage=0.4)
    trees(b, "mesquite", [("saxaul", 2), ("shrub_thorn", 2)], 2)
    patch(b, "dry", PLANT["dry_grass"], 2, tries=24)
    patch(b, "dead_bush", PLANT["dead_bush"], 1, tries=10)


@veg("dwarf_mountain_pine")
def _(b):
    tree_clusters(b, "latschen", "krummholz", 6, per_cluster=(4, 8), spread=2)
    trees(b, "pines", [("pine_twisted", 3), ("shrub_juniper", 1)], 3)
    grass(b, 1.5, "short_grass", tries=16)
    patch(b, "moss", PLANT["moss_carpet"], 1, tries=16)
    snow_patches(b, 1)
    stones(b, "stones", [(S("cobblestone"), 2), (S("andesite"), 1)], 0.4)


@veg("moth_killed_birch_woodland")
def _(b):
    trees(b, "survivors", [("birch", 4), ("shrub_dwarf_birch", 1)], noise=(0.0, 0.5, 1.5))
    trees(b, "dead_stems", [("snag", 1)], 1.5)
    fallen_logs(b, "fallen", "birch_log", 1.5)
    patch(b, "dead_bush", PLANT["dead_bush"], 1, tries=10)
    patch(b, "fireweed", PLANT["tall_grass"], 4, tries=40)
    grass(b, 8, "short_grass", tries=56)
    patch(b, "moss", PLANT["moss_carpet"], 1, tries=16)


@veg("black_clay_thornveld")
def _(b):
    trees(b, "thorn_trees", [("acacia", 2), ("acacia_wide", 1)], 0.8)
    patch(b, "turf_grass", PLANT["tall_grass"], 5, tries=40)
    grass(b, 8, "short_grass", tries=56)
    patch(b, "flowers", fl("t_black_clay", ("golden_dandelion", 1)), 0.2, tries=6)


@veg("steppe_pine_bor")
def _(b):
    trees(b, "pines", [("pine", 6), ("birch", 1), ("oak", 1)], 6)
    patch(b, "heather", PLANT["berries"], 0.5, tries=12)
    patch(b, "moss", PLANT["moss_carpet"], 1, tries=16)
    grass(b, 3, "short_grass", tries=32)
    patch(b, "litter", PLANT["leaf_litter"], 1, tries=16)


@veg("larch_burn")
def _(b):
    trees(b, "regrowth", [("birch", 3), ("aspen", 2)], noise=(0.1, 1.5, 5))
    trees(b, "standing_larch", [("larch", 1)], 0.5)
    trees(b, "charred", [("snag_charred", 1)], 0.8)
    fallen_logs(b, "fallen", "spruce_log", 1, mossy=False)
    patch(b, "fireweed", PLANT["tall_grass"], 5, tries=48)
    grass(b, 6, "short_grass", tries=48)


@veg("gibber_plain")
def _(b):
    patch(b, "bluebush", PLANT["bush"], 1, tries=12)
    patch(b, "dry", PLANT["dry_grass_short"], 1, tries=12)
    stones(b, "gibbers", [(TERRA, 2), (S("brown_terracotta"), 1)], 3, tries=10)


@veg("bowal_ironstone_grassland")
def _(b):
    grass(b, 6, "short_grass", tries=48)
    patch(b, "dry", PLANT["dry_grass_short"], 3, tries=32)
    trees(b, "shrubs", [("shrub_thorn", 1)], 0.2)
    stones(b, "ironstone", [(TERRA, 2), (S("orange_terracotta"), 1)], 1)


@veg("yatay_palm_grove")
def _(b):
    trees(b, "palms", [("palm", 4), ("acacia_wide", 1)], 3)
    patch(b, "tall", PLANT["tall_grass"], 6, tries=48)
    grass(b, 5, "short_grass", tries=40)
    patch(b, "flowers", fl("t_yatay", ("oxeye_daisy", 1), ("golden_dandelion", 1)), 0.4, tries=10)


@veg("dry_dipterocarp_woodland")
def _(b):
    trees(b, "dipterocarps", [("sal", 4), ("teak", 1)], 3)
    patch(b, "dry", PLANT["dry_grass"], 5, tries=40)
    grass(b, 3, "short_grass", tries=32)
    patch(b, "litter", PLANT["leaf_litter"], 2, tries=24)
    termite_mounds(b, 0.06)


@veg("saxaul_woodland")
def _(b):
    trees(b, "saxaul", [("saxaul", 5)], 2.5)
    patch(b, "dry", PLANT["dry_grass"], 1.5, tries=16)
    patch(b, "dead_bush", PLANT["dead_bush"], 0.6, tries=8)


NEW_PARENTS = ["semi_desert_grassland", "krummholz_treeline", "mountain_birch_woodland", "thornveld", "forest_steppe",
               "mountain_forest_steppe", "chenopod_shrubland", "forest_savanna_mosaic", "espinal",
               "semi_evergreen_forest", "desert_steppe"]
_all = __import__("biomes").BIOMES
assert [b.key for b in _all[162:173]] == NEW_PARENTS
assert all(_all[173 + i].base == k for i, k in enumerate(NEW_PARENTS))
assert len(_all) == 184
