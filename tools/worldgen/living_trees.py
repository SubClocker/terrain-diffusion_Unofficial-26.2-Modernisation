"""
Living trees: names and block tags of the branch and trunk blocks. The blocks have no blockstate or model files (their
models are built in code from the resource pack's log textures) and no loot tables (what falls depends on the whole
piece that is cut). The woods must match trees/block/LivingWood.java.

Run: python3 tools/worldgen/living_trees.py
"""
import json
import os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src", "main", "resources")
NS = "terrain-diffusion-mc"
VANILLA = ["oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak"]
WOODS = [w for v in VANILLA for w in (v, "stripped_" + v)] + ["weathered", "charred"]


def write(path, data):
    path = os.path.join(ROOT, path)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")


def add_to_tag(path, value):
    full = os.path.join(ROOT, path)
    data = json.load(open(full)) if os.path.exists(full) else {"values": []}
    if value not in data["values"]:
        data["values"].append(value)
    write(path, data)


def title(s):
    return " ".join(p.capitalize() for p in s.split("_"))


def main():
    blocks = [f"{NS}:{w}_{k}" for w in WOODS for k in ("branch", "trunk")]
    write(f"data/{NS}/tags/block/living_wood.json", {"values": blocks})
    # logs keep leaves alive, are cut with an axe and are not grown over by trees
    add_to_tag("data/minecraft/tags/block/logs.json", f"#{NS}:living_wood")
    lang = os.path.join(ROOT, f"assets/{NS}/lang/en_us.json")
    names = json.load(open(lang))
    for w in WOODS:
        names[f"block.{NS}.{w}_branch"] = title(w) + " Branch"
        names[f"block.{NS}.{w}_trunk"] = title(w) + " Trunk"
    names[f"entity.{NS}.falling_tree"] = "Falling Tree"
    names[f"{NS}.world_settings.flora.living"] = "Living trees"
    names[f"{NS}.world_settings.flora.living.tooltip"] = (
        "As \"By climate\", and trees and shrubs are living trees: round trunks and branches of their real thickness, "
        "crowns that share the light, slow growth from seed to old age, and felling. Off: the usual block trees.")
    with open(lang, "w") as f:
        json.dump(names, f, indent=2, ensure_ascii=False)
        f.write("\n")


if __name__ == "__main__":
    main()
