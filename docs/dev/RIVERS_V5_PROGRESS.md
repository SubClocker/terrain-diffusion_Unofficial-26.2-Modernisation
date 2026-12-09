# rivers v5 progress (worktree /home/user/terrain-diffusion_Unofficial-26.2-Modernisation/.claude/worktrees/rivers-v5, branch rivers-v5 from 11f6fc9)

## Stage 1 (setup/plan/baseline) 
- Worktree + branch created from claude/wonderful-planck-1znimc @ 11f6fc9 (committed head; main checkout's uncommitted atmosphere edits not included).
- Built worktree (build0.log). Baseline classes snapshot: rivers5/cls/base (+ cls/base_res).
- Tooling (all in rivers5/):
  - run.sh <tag|wt> <MainClass> args... : heavy lock, Xmx3g, classpath = rivers5/hbin + old harness bins + cls/<tag> + libs.txt (main checkout build dirs removed from the lib list)
  - hsrc/ -> hbin/: TileRiver2 (block render, `cut` = also uncarved h0, writes .png + .png.bin), WithVersion (run with terrain version N), WfbReaches, WfbCount, RidgeDump, CoarseDump (compiled against the worktree)
  - windows.txt: glacier3 (cells 128..130 x 211..213 = both canyon spots + 48-block crossing) + 15 two-by-two windows from rv/m/windows.txt
  - seq_base.sh <tag> [noelev]: RidgeDump of every window -> data/<tag>/, renders out/<tag>_{glacier,userb,cross}.png(.bin), counts out/<tag>_count_{gl,ub}.log, reaches out/<tag>_reaches_gl.txt
  - analysis: rv/m/ridge.py (climb/cut/density/dangling), wfB/cutstats.py, walls.py, strips2.py, seams.py, levees.py, rises.py (see plan.md "Validation")
- Baseline run: `bash seq_base.sh base` -> seq_base.log (started)
- plan.md written (goals 1-4, order of commits, validation). Sea-fill checked: vanilla fluid picker fills carved columns below sea level (NoiseBasedChunkGeneratorMixin) -> TileRiver2 renders do NOT show that water (only carver water); treat h < sea as sea water in render analysis.
- ana.sh <tag> [elevtag] (ridge.py per window -> out/<tag>_<w>.json/png), summ.py <tags...> (table), rana.sh <tag> (cutstats/walls/strips/seams on renders)
- glacier3 base (ridge.py): river 89.4 km, density 0.169 vs natural>=1km2 0.592 (nat1 used 32 of 314 km), climb>10m 27.7 km (31%), cut>8 blk 32.8 km, max cut 200 blk, max climb 827 m (cell 128,211 r0 at x=432160 z=263122), dangling 0, widths <4 blk 40.8 km / 4-10 blk 48.6 km
- BASELINE DONE (tag base = 11f6fc9, terrain v4). Files: data/base/<window>.{elev,lake,lake.txt,reach.txt}; out/base_<window>.{json,txt,png,_ov.png}; out/summ_base.md (table);
  renders out/base_{glacier,userb,cross}.png(.bin); out/rana_base.txt; counts out/base_count_{gl,ub}.log; glacier reaches out/base_reaches_gl.{txt,log} (no level rises).
  Key numbers:
  - 16 windows (3853 km2 land): river 527.6 km, climb>10m 126.8 km (24%), climb>30m 94.1 km, cut>8 blk 138.3 km, cut>27 blk 73.9 km, dangling ends 0.
    Density river/natural(>=1 km2): glacier3 0.169/0.592, userb 0.227/0.685, mf110_109 0.337/0.691, cm123_56 0.164/1.38, hm138_41 0.053/0.607.
    Windows with NO river at all: desertD (P 230, arid - ok), cm137_103 (P 316, semi-arid), hm105_128 (P 709), hm170_213 (P 1062 humid!) -> density goal.
  - glacier render (x 433664-435712 z 262656-264704): water cols 7206, cut 0-1.5 bin p50/p90/p99/max 58/123/187/227 blk, 1.5-3 bin 26/139/194/219, area cut>50 24022, >100 12396, depth below h0 max 219.
  - userb render (106000,282700 8 tiles): water cols 20912, cut max 34 (6-12 bin = main river over spur), strips 15 cols / 5 clusters (braid-bar steps now mostly gone? recheck near x105650-105760 z282050-282330), walls 0, seams ok.
  - cross render (432416,264192 4 tiles): raised>2 cols 3094, raised max 64 blk (the wall), cut max 109, strip cluster 6 cols with 9+-block step at x432429-432431 z264254-264258.
  - counts: glacier cells 128-130x211-213 small 10/41.2 km, mid 8/48.3 km, large 2; userb cells 136-138x50-52 small 10/28.3, mid 12/66.3, large 7/23.4 km.
  - Sea deltas in dumps for goal 3 renders: cm108_103 cell 108,102 (main hw 57 m mouth x=210270 z=221216, distributaries x~209470 z~222080); hm97_227 cell 96,226 (3 mouths x~463050 z 197470-198320).
- Next stage: implement plan step 1 (v5 gate commit), then step 2.

## Stage 2 (goal 1: canyons) - in progress
- Code (uncommitted while iterating), all behind WorldTerrain.riversV5() (RIVERS_V5=5=CURRENT):
  maxCut(q,slope); Tree.aroundHills (fine priority-flood lowWay re-route of courses q<=HILL_MAX_Q=40 whose trench>4 m or raised water>POOL);
  Tree.split: course split at sills rising > maxCut-incision+SPLIT_MIN_M(20 m) above the low before (groundUnder along the re-laid course)
  -> upper piece ends in a dug round pond (Tree.pond, Poly.pondEnd) at the hollow's bottom (toPit <=8 px), next piece rises from a spring
  (q ramps 0.3->1); exit crossing higher than low+POOL -> the corridor is its own spring-fed piece.
  groundLevels v5: pools up to POOL_M=5 m in hollows (hold = min(downstream sill - maxCut, ground+5)); small rivers (q<=40) and corridors
  ignore the router's low-frequency lv cap; crossingLevel v5 (q<=40): max(gu - maxCut, min(gu,floor150)-inc) (no lowfreq clamp, both cells alike).
  Diagnostics: cell notes " [hills: i:qQ worst->after/pieces ...]".
- quick.sh <tag>: build+snapshot+glacier reach dump (WfbReaches 128..130 x 211..213) + rsum.py (courses/ponds/km/max cut by hw class) + reachdeep.
- Iterations (glacier reaches; base: 18 courses, km 90.2, km cut>30m 35.5, max cut 784 m):
  v5a no split threshold: 191 ponds (pixel noise splits) -> SPLIT_MIN_M; v5c pixel-path sills; v5d vertex sills + pools: km 113.5, cut>30m 1.57 km;
  v5g (+crossing level v5, corridor/low-freq cap removed): km 116.6, cut>30 0.49 km, max 135 (crossing corridor 432416,264192 on a 130 m hillside; goal 4.2) 
  and 129,211 tributaries "noway" (shut in by banks) -> v5i retry with narrow footprints.
- v5j FULL run (full.sh v5j: v4 identity + seq_base noelev + ana + summ + rana): v4 glacier/userb renders IDENTICAL to base.
  16 windows: river km 527.6->590.7, climb>10m 126.8->69.9 km, climb>30 94.1->22.7, cut>8blk 138.3->12.8 km, cut>27blk 73.9->5.8,
  per-window max cut <= 108 blk (mf128_44 big river q>40 unchanged; glacier3 200->22), dangling ends 0->10 (pond-less piece ends by cell edges).
  glacier render: water cols 7206->6685, small-stream cut max 227->19-22 blk, area cut>50 24022->0, depth below h0 219->14.
  userb: small cut max 32->13, water cols 20912->23262, walls 0, seams ok, strips 15->13. cross: raised max 64->12, cut>50 area 11460->184.
  Problems seen in cross render: broken pieces with ponds, straight segments (BFS through filled flats), tributaries running parallel
  to a piece of their (split) river.
- v5k: other river systems' laid reaches closed for re-routing; tarns (Tree.tarn: lake behind a sill when hollow stays inside the cell,
  <=4000 px, no spill) - in glacier cells all rejected (hollows reach the cell margin or are too big). v5l: pond-ended pieces trimmed
  back until a pond fits (no dry ends at cell edges). v5m: tributaries may join any piece of a split river (ON_RIVER seeds per piece).
