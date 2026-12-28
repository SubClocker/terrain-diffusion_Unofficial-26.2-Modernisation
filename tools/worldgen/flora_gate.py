#!/usr/bin/env python3
"""
The classic plant features: every placed feature of the namespace that a biome lists and whose purpose
is a living plant (trees, shrubs, palms, cypresses, grasses, flowers, ferns, cacti, reeds, mushrooms,
moss and litter carpets, vines, bamboo, fresh-water plants, fallen logs).
Worlds with plants by species (Java: world/WorldFlora, flora_version >= 1) skip them: the flora
feature places the vegetation there. What shapes the ground (local step: tussock mounds, floors of moss
blocks) stays, and so does the driftwood of beaches. Snow layers, stones, boulders, termite mounds, hoodoos, cushion
ground, pools, dunes and every other mineral or hydrological feature stay.

Reads the generated JSON (run after generate.py, which calls it) and writes
  data/terrain-diffusion-mc/flora/classic_plants.txt   (one placed feature id per line)
The list only matters in flora worlds; old worlds never consult it.
"""
from __future__ import annotations

import json
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
RES = os.path.join(ROOT, "src", "main", "resources")
NS = "terrain-diffusion-mc"
WG = os.path.join(RES, "data", NS, "worldgen")
OUT = os.path.join(RES, "data", NS, "flora", "classic_plants.txt")

PLANT_BLOCK = re.compile(
    "grass|fern|flower|mushroom|bush|sugar_cane|cactus|bamboo|azalea|berry|dripleaf|lily|seagrass|kelp|vine"
    "|moss_carpet|litter|petal|sunflower|lilac|rose|peony|tulip|poppy|dandelion|orchid|allium|bluet|daisy"
    "|eyeblossom|torchflower|pitcher|propagule|pickle|hanging_moss|_sapling|pumpkin|melon")
PLANT_TYPES = {"minecraft:tree", "minecraft:fallen_tree", "minecraft:bamboo", "minecraft:vines",
               "minecraft:seagrass", "minecraft:kelp", "minecraft:sea_pickle",
               NS + ":palm", NS + ":cypress"}
# vegetation_patch grounds that are themselves vegetation (moss floors), not mineral (cushions of rooted dirt...)
ORGANIC_GROUND = re.compile("moss_block|pale_moss_block")
VEG_STEP, TOP_STEP = 9, 10
# cushion plants of the high Andes and alpine tundra are kept with their biomes: the flora feature has
# no cushion-plant counterpart, and they read as ground (mounds of moss blocks) rather than plants
KEEP_LABELS = {"cushions", "yareta", "cushion_bog", "driftwood"}
VANILLA_TREE = re.compile("tree|checked|mangrove|oak|birch|spruce|pine|jungle|acacia|cherry|bush|flower|grass")


def load_cf(ref):
    if isinstance(ref, dict):
        return ref
    ns, path = ref.split(":")
    if ns != NS:
        return None
    with open(os.path.join(WG, "configured_feature", path + ".json")) as f:
        return json.load(f)


def load_pf(ref):
    if isinstance(ref, dict):
        return ref
    ns, path = ref.split(":")
    if ns != NS:
        return {"vanilla": ref}
    with open(os.path.join(WG, "placed_feature", path + ".json")) as f:
        return json.load(f)


def block_names(o, acc):
    if isinstance(o, dict):
        if "Name" in o:
            acc.add(o["Name"])
        for v in o.values():
            block_names(v, acc)
    elif isinstance(o, list):
        for v in o:
            block_names(v, acc)


def is_plant_cf(cf) -> bool:
    if cf is None:
        return False
    t, cfg = cf["type"], cf.get("config", {})
    if t in PLANT_TYPES or t.endswith(":tree") and "trunk_placer" in cfg:
        return True
    if t in ("minecraft:simple_block", "minecraft:block_column", "terrain-diffusion-mc:standing_column"):
        names = set()
        block_names(cfg, names)
        # plants, and dead standing trees (log columns: snags)
        return (any(PLANT_BLOCK.search(n) or n.endswith("_log") for n in names)
                and not names <= {"minecraft:snow"})
    if t in ("minecraft:vegetation_patch", "terrain-diffusion-mc:standing_patch"):
        names = set()
        block_names(cfg.get("ground_state", {}), names)
        return bool(ORGANIC_GROUND.search(" ".join(names))) or (
            cfg.get("vegetation_chance", 0) > 0 and is_plant_pf(cfg.get("vegetation_feature")))
    if t in ("minecraft:weighted_random_selector", "minecraft:random_selector", "minecraft:simple_random_selector",
             "minecraft:random_boolean_selector", "minecraft:sequence"):
        subs = []
        for k in ("features", "feature_true", "feature_false", "default"):
            v = cfg.get(k)
            if v is None:
                continue
            for e in (v if isinstance(v, list) else [v]):
                subs.append(e.get("data", e.get("feature", e)) if isinstance(e, dict) and ("data" in e or "feature" in e) else e)
        return any(is_plant_pf(s) for s in subs)
    return False


def is_plant_pf(ref) -> bool:
    if ref is None:
        return False
    if isinstance(ref, dict) and "type" in ref:      # an inline configured feature
        return is_plant_cf(ref)
    pf = load_pf(ref)
    if pf is None:
        return False
    if "vanilla" in pf:                              # a vanilla tree or plant inside one of ours
        return bool(VANILLA_TREE.search(pf["vanilla"]))
    return is_plant_cf(load_cf(pf["feature"]))


def main():
    gated = set()
    for name in sorted(os.listdir(os.path.join(WG, "biome"))):
        with open(os.path.join(WG, "biome", name)) as f:
            biome = json.load(f)
        for step, ids in enumerate(biome["features"]):
            if step not in (VEG_STEP, TOP_STEP):
                continue
            for pid in ids:
                if pid.startswith(NS + ":") and pid.split("/")[-1] not in KEEP_LABELS and is_plant_pf(pid):
                    gated.add(pid)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        f.write("# Generated by tools/worldgen/flora_gate.py: classic plant features, off in worlds with plants by species\n")
        for pid in sorted(gated):
            f.write(pid + "\n")
    print(f"classic plant features: {len(gated)}")


if __name__ == "__main__":
    main()
