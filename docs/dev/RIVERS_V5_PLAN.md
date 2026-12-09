# Rivers v5 plan

Worktree `/home/user/terrain-diffusion_Unofficial-26.2-Modernisation/.claude/worktrees/rivers-v5`, branch `rivers-v5`
(from claude/wonderful-planck-1znimc @ 11f6fc9). Test world seed 4940325895194806924, scale 8 (3.75 m/block,
1 fine px = 30 m = 8 blocks, 1 coarse cell = 256 px = 7.68 km = 2048 blocks; cell ci = z/2048 (rows), cj = x/2048).
Package root below: `src/main/java/com/github/xandergos/terraindiffusionmc/`.

## 0. Version gate (first commit, no behaviour change)

- `world/WorldTerrain.java`: add `RIVERS_V5 = 5`, `CURRENT = RIVERS_V5`, `riversV5()` (version >= 5); javadoc entry for 5.
- Every change below is behind `WorldTerrain.riversV5()`; v4 code paths stay byte-identical.
  `HydroNetwork.width/depth/riverMinQ` keep v4 laws unless a step says otherwise (caches already key on `WorldTerrain.version()`:
  `RiverRouter.madeFor`, `HydroNetwork.solvedFor/blocksFor`).
- Gate check (every stage): `run.sh wt WithVersion 4 TileRiver2 ...` at glacier/userb/cross must be byte-identical
  (`cmp`) to `out/base_*.png.bin`; RidgeDump under WithVersion 4 identical reach files.
- No edits to `pipeline/LocalTerrainProvider.java` / `pipeline/WorldPipeline.java` (atmosphere workflow); if the fine
  window size must change, do it inside `RiverRouter.fine()` (it already asks `fineSource` for any window).

## 1. Canyons: carving follows discharge, small courses re-route on the fine ground (goal 1)

Where canyons come from today (HEAD): (a) courses are routed on the 240 m low-frequency grid and only shifted
+-min(300 m, 3hw+90) on the 30 m ground (`Poly.place`), then `Poly.groundLevels` keeps the level non-rising, so any
spur/sill of the fine ground under the course is cut to whatever depth (Rock Glacier/Alpine Scree: 100-227 blocks);
(b) fixed caps for every size: `GORGE_MAX_CUT 40`, `GAP_MAX_CUT 400`, `CUT_MAX 20`, `OUTLET_MAX_CUT 60`; a 10 m3/s
stream may cut a 400 m water gap ("cut through: cut 207" in cell 128,211); (c) heads (`spring`/`valleyHead`) are
chosen on the low-frequency grid and can sit on fine-ground benches; (d) `addStreams` side streams follow low-frequency
`next[]` too.

Steps (all in `hydro/RiverRouter.java`, v5 only):
1. `maxCut(q, slope) = incision(q) + (2 + 2*clamp(slope/0.05)) * HydroNetwork.depth(q)` (port from old branch
   01c5b46: ~4-6 m at 1 m3/s, 19-35 m at 100, 50-95 m at 1000). Caps scale with discharge in v5:
   gorge/gap/outlet cut limits = min(old cap, k * maxCut(q)) for the low-frequency routing (`Tree.route`, `gapFit`,
   `compute()` gorge/gap decisions). Do NOT repeat old 1af0823's mistake (rivers barred by the cap got no reaches =
   seam break): every barred case must go to the fallback in step 4, which always emits reaches to both crossings.
2. Fine re-route (`Tree.aroundHills`, re-implemented from old d3350f4/0dace43/b69df09 on current code): after
   `place()`+`smooth`, for every course with q <= `HILL_MAX_Q` (start 60 m3/s; big rivers keep their course but get
   cut-limited banks), compute the trench excess `groundUnder(k) - lv(k) - maxCut(q)`. If > `HILL_MIN_M` (4 m),
   re-lay the course on the fine ground (cell's 256x256 px + PAD) with a priority flood from its target seeds (own tail
   below the last sill / the joined river's centre line / the exit corridor's inner end; lakes, sea and the other
   courses' channel+bank footprints closed; cell margin closed by room()), allowing cut `maxCut(q)` per pixel
   (`lowWay`: minimax climb, flood again with the deepest hollows closed up to 6 rounds, keep least climb), path traced
   down the flood's parent pointers. Accept if trench shrinks by >= HILL_MIN_M/2. Keep old fixes: a joining course's
   last 480 m stays open; own end always a seed; kids of a moved course re-laid if their end is > 60 m from it;
   tributary q taken 240 m before its end (old 212d5e8); discharge spread along the replaced course by length (old f3).
3. Heads on fine valley axes: a course rising in the cell starts where the fine flow accumulation along its
   minimax path reaches its channel-head area (step 2.3 of goal 2) instead of at the low-frequency spring; if every
   way down from the low-frequency head still climbs > maxCut, start below the last such sill (old `headBelowSills`,
   f5) - NOT drop the head: the fine stream layer (goal 2) draws the valley-head streams above, so no water columns or
   stream km are lost (the old branch's trade-off: water cols 7206 -> 597 in the glacier window).
4. Fallback for an entering course barred by a fine ridge deeper than maxCut (coarse network inconsistent with the
   30 m ground; glacier cell 128,211 had 764 m): (a) try the minimax route with lake: the hollow behind the sill
   fills to `sill - maxCut(q)` if that lake stays inside the cell margin and is < LAKE_MAX_AREA; the outlet is cut
   maxCut into the sill; (b) else end the entering river in a lake at the lowest point its fine drainage reaches and
   feed the exit from a spring below the sill (existing "ridge -> lake" path), making sure both pieces emit reaches
   (no seam break); (c) only rivers with q > HILL_MAX_Q may cut a gorge, limited to `GAP_MAX_CUT * min(1, q/100)`.
5. Banks of deep cuts capped at `bankM(hw)` (old 7dfaf02) so a remaining cut is a narrow gorge, not a crater.
6. Benches: a course on a slope steeper than its valley (old c786f36 "under-lv > 3cut+30") starts below it; only keep
   if it does not cost headwater km (measure; the old it22 cost 1650 water columns).

Targets (glacier window x 433664-435712 z 262656-264704 + glacier3 reach dump + 15 two-by-two windows):
max cut of reaches with q < 25 m3/s <= ~2 x maxCut (<= ~10 blocks for q<5); area cut > 50 blocks in the glacier
render 24022 (base) -> ~0; water columns and stream km >= base (headwater km not regressed; with goal 2 they rise);
v4 render identical.

## 2. Network: denser channels, continuity, no uphill (goal 2)

Today a cell gets 1-3 low-frequency side streams (`addStreams`), so river density is ~0.15 km/km2 vs ~0.6-0.7 km/km2
of natural channels with >= 1 km2 catchment (rv/m/out/summary_riv.md: only ~9-13% of natural channels carry water).
1. Fine stream layer (new class `hydro/FineStreams.java`, used from `RiverRouter.compute()` in v5 instead of
   `addStreams`): per cell, on the fine ground of the cell plus a halo (start HALO = 96 px = 2.9 km; measure cost; the
   window comes from `fineSource`, cached like `fines`): priority-flood fill seeded from the window border and the sea
   (deterministic tie-break by global pixel index), D8 receivers on the filled ground, flow accumulation (km2).
2. Channels = pixels with acc >= A_head(climate, slope): A_head = 1 km2 in humid climate (runoff >= ~500 mm/yr from
   the cell's P and PET, `HydroNetwork.pet`), rising to ~5-10 km2 semi-arid and none (or rare dry washes, no water)
   where P/PET is arid; reduced on steep ground (Montgomery-Dietrich A*S^2 >= C, floor 0.3 km2) so alpine valley heads
   get streams. Discharge q = runoff * acc (cap acc at ~25 km2 for geometry so both cells of an edge agree).
3. Each channel pixel is owned by its cell; a cell emits reaches for its own channel pixels (polylines traced down the
   D8 tree, smoothed with a kernel that depends only on global pixel positions, clipped to the cell plus the stream's
   bank reach so both sides of an edge carve the same channel); a stream ends where it comes within its half width of
   a coarse river's channel, a lake (`Water`) or the open sea (junction flag set, so the confluence code applies).
   Edge continuity: existence and width at a pixel come from the owning cell's window; with halo >= 96 px the upstream
   seen by both cells agrees for the capped acc; probe "stream dangling ends at cell edges" must be 0 (else raise HALO
   or compute the neighbour's field for entries).
4. Levels: groundUnder - incision(q), running min over the last ~2 km upstream (window-independent), never below the
   river/lake/sea it joins; smaller `bankM` for streams (v5: max(6 m, 2hw + 6 m) below ~1 m3/s) so brooks do not carve
   80 m wide strips.
5. Coarse rivers: keep `RIVER_MIN_Q_V4` (2.5) unless density still short; a coarse course's head joins the fine stream
   of its valley (step 1.3).
6. Continuity/uphill fixes found by the probe: rivers vanishing at cell edges (rv: x=436896 z=272384, x=439776
   z=272384, x=430688 z=264192 - diagnose each with WfbReaches notes: exit without step, turned exits, sink trees),
   courses breaking into land and resuming (ridge -> lake fallback; after step 1.4 the entering piece always reaches
   its lake), channels climbing > tolerance (ridge.py climb > 10 m: 20-31% of river km; fine re-route should remove the
   path faults; "corridor" climbs along cell edges need the entry/exit corridors laid on fine ground: crossing k chosen
   on the fine edge profile instead of the low-frequency one, see 4.2).
7. (user, 2026-12-09) Streams start ONE block wide at their heads. Today the carver floors the half width at one
   block (`hw = max(.., bm)`, so >= 2 blocks wide) and the first coarse rivers (Q 2.5, W = 8 Q^0.5 = 12.6 m) are
   3-4 blocks wide at scale 8. v5: let the fine streams' width law reach 1 block (half width 0.5 bm) at the channel
   head and grow smoothly downstream (e.g. W = max(1 block, 8 Q^0.5) with Q from the capped acc), with depth to match
   (about one block); the carver's minimum half width and bank minimums (2.5 bm) must allow it (v5 only). Fine with
   the user since the denser network means many more of them.
Targets: river density / natural channel (>=1 km2) density >= ~0.6 in humid windows, arid windows stay sparse;
dangling ends 0 (excluding real sinks); climb>10 m share < 5% of river km; seams ok (seams.py).

## 3. Deltas, inland deltas, estuaries (goal 3)

Today: `Poly.delta()` (q >= 40, 7/10 of sea mouths) makes 1-2 distributaries + `lobe()`, but the v4 carver never
raises the sea floor (`RiverCarver` ground0 < 0 clamp, `yw > sea` water test), so no land lobe exists; distributaries
skip `splitAtWater`; rivers entering real lakes are cut by `splitAtWater` with no fan; estuary funnels only above sea.
1. Checked: `mixin/NoiseBasedChunkGeneratorMixin` keeps the vanilla fluid picker (water up to sea level, wrapped by
   `RiverWater`), so any column carved below sea level is filled by the sea: channels at/below sea level need no water
   writes, only a bed below sea level and no raised rim cutting them off from the sea (verify in a render).
2. Router (v5): delta descriptor per mouth: apex, 2-4 distributaries (bifurcation angles 20-45 deg, water split by
   width^(1/0.5)), each mouth with a sediment lobe polygon (length ~5-10 widths, front at sea depth <= ~10-25 m);
   distributaries routed down the plain (current code) but checked with `splitAtWater`/lakes; mouth bars.
3. Carver (v5 only): new `delta` flag on reaches/lobe polygons; inside a lobe polygon and outside channels the sea floor
   may be raised to sea level +0..1 block (marsh/sand, levees highest next to channels decaying with distance), never
   elsewhere (keeps task #50: no gravel rings); channels cut through the lobe to below sea level and are filled by the
   sea; `RiverbedFeature` dresses lobe land as mud/sand/marsh grass.
4. Inland: a river entering a lake with q >= 15 and lake area >= ~2 km2 builds a lacustrine fan: same descriptor with
   level = lake level, lobes raise the lake floor to lake level -0..+1 block (carver lake branch), 1-3 distributaries;
   alluvial fans where a course leaves a steep valley onto a plain (slope drop > 4x) optional.
5. Estuaries: carve the funnel bed below sea level where ground0 >= 0 and let the sea fill it; widen the last
   max(1 km, 16 hw) as now; render check at 2-3 real mouths (pick from the reach dumps: mouth=true, hw large).
Delta test spots from the base dumps: cm108_103 cell 108,102 (main mouth hw 57 m at x=210270 z=221216, 2
distributaries ~x 209470 z 222080) and hm97_227 cell 96,226 (3 mouths x~463050 z 197470-198320); lake fan/estuary spots
to pick from the next dumps.
Targets: render of 2 sea deltas + 1 lake fan + 1 estuary showing land between distributaries, open channels to the
sea, no dry rings, no walls; v4 identical.

## 4. Leftover bugs (goal 4)

1. Braid-bar 1-block water steps (main river near x 105650-105760 z 282050-282330, ~55 strips; strips2.py on
   out/*_userb): water level per pixel comes from the nearest centre-line point, quantized to blocks; across a bar the
   two threads step down at different places. Fix candidates: bar tops flush at the lower neighbouring water block;
   level steps placed by along-distance only (same block step line across the whole width); bars never at a level step.
2. 48-block raised wall at crossing x=432416 z=264192: `crossingLevel` holds the level at lowfreq - 120 m
   (`CROSSING_DROP_MAX`) while the fine floor is 189 m lower and the ground rises 270 m after. v5: choose crossing k on
   the fine-ground edge profile (both cells see the same fine ground) and drop the cap for small rivers; the
   downstream sill is then handled by step 1.4 (lake/outlet) instead of a wall.
3. Tributaries joining a main river higher than them (3 of 21 junctions: +23.6, +104.6, +2.2 m, held by exit
   corridors/crossings): in v5 lower the tributary's lower end instead (cascade down to the main's level within its
   last reach, cut limited by maxCut) when the main is fixed; or move the junction upstream of the fixed corridor.
4. BAR columns away from water in confluence wedges (~218-246 left at the user spot): BAR only where the column is
   within 1 block of a wet neighbour after carving (post-pass in RiverCarver), else plain bank.
5. Re-verify lake-shore spot x=105760 z=282504 (render + junc.py), crossings 0, side sheets 0.

## Validation (every stage, before commit)

- Build: `cd <worktree> && flock .../harness/.heavy.lock java -Xmx2g -jar gradle/wrapper/gradle-wrapper.jar build -q -PuseCpu=false -x test "-Dorg.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=512m"`; snapshot classes: `cp -r build/classes/java/main rivers5/cls/<tag>`.
- `bash rivers5/seq_base.sh <tag> noelev` (elevation unchanged by rivers; ana.sh links base .elev), then
  `bash rivers5/ana.sh <tag> base` and `python3 rivers5/summ.py base <tag>`.
- Renders: wfB/cutstats.py (cut p50/p90/p99/max by width class, water cols, area cut > 12/50/100), walls.py (water above
  dry neighbour), strips2.py (1-block strips), seams.py (cell-edge water pairs), levees.py (raised cols), wfD/junc.py
  (crossings, BAR, sheets) at user spots; v4 identity via WithVersion 4 (`cmp` against out/base_*.png.bin).
- Reach dumps: wfB/rises.py (level rises), counts (WfbCount: small/mid/large km), glacier reaches.
- Extra windows for deltas/estuaries/lake fans picked from data/base/*.reach.txt (mouth=true, wide).
- Metrics table in progress.md for every tag: river km, density vs natural, climb10 km, cut8b km, max cut, dangling,
  water cols (glacier), area cut>50 (glacier), strips, walls, seams, v4 identical.

## Order of work and commits

1. v5 gate. 2. maxCut + q-scaled caps + fallback (1.1, 1.4, 1.5). 3. fine re-route + heads (1.2, 1.3, 1.6).
4. crossing on fine edge profile + wall (4.2). 5. fine stream layer (2.1-2.4) + bank law. 6. continuity/uphill fixes
(2.6) + tributary levels (4.3). 7. deltas/fans/estuaries (3). 8. braid steps + BAR (4.1, 4.4). 9. wiki/javadoc,
re-verify user spots, final metrics. One commit per step, each validated as above.

Risks: performance (fine flood per cell with halo; more reaches in the carver - keep bank reach small for brooks);
seams for streams crossing cell edges (probe dangling/seams every stage); interaction of lakes made by fallbacks with
`Water`/`splitAtWater`; merge conflicts with the atmosphere workflow are unlikely (no shared files planned).
