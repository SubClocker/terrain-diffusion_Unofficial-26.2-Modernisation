package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

import com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor;
import com.github.xandergos.terraindiffusionmc.pipeline.CoastStep;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldDeltas;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldTerrain;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * River courses inside each coarse cell of the {@link HydroNetwork}.
 *
 * <p>The drainage network says which cell drains into which. This class finds where the water
 * actually runs: along the valley floors of the low-frequency elevation (one sample per
 * {@link #LC} native pixels, 240 m), from where a river enters a cell to where it leaves.
 *
 * <h2>Locality</h2>
 * A cell's rivers are a function of the cell, its eight neighbours' drainage and the elevation
 * of the cell plus a one-sample ring, so they can be computed for any tile in any order:
 * <ul>
 *   <li>A river crosses from one cell into the next at a point on their shared edge that both
 *       cells compute alike: the lowest stretch of the edge, away from the corners.</li>
 *   <li>Near the edge it runs straight across, at the crossing's water level and discharge, for
 *       further than its channel and banks reach. Everywhere else it keeps that far away from
 *       the cell's edges. A pixel is therefore only ever carved by its own cell's rivers, and
 *       the two halves of a crossing meet exactly.</li>
 *   <li>A river leaving a cell diagonally passes through one of the two cells beside the corner,
 *       chosen alike by every cell that sees it.</li>
 * </ul>
 *
 * <h2>Water level</h2>
 * The level at a crossing is the ground there. Inside a cell the water runs down the valley
 * floor and never rises. A river cuts up to {@link #CUT_MAX} into a sill across its way; behind a
 * higher sill the water rises into a lake until it spills over (less that cut), and the river
 * goes on from the outlet. A river only takes ways along which its water never has to rise, so
 * it goes round a ridge rather than through it. A lake stays inside its cell and below the
 * rivers that feed it; where it would not, its outlet is cut deeper, at most as deep as a gorge.
 *
 * <h2>Ridges across the way</h2>
 * The drainage network is solved on cells 7.68 km wide, so now and then it sends a river over
 * a ridge that the finer elevation puts across its way. Like real water, the river then leaves
 * its valley where the rim is lowest: over another edge of the cell into the valley of a lower
 * river beside it (or the sea). Only where no edge is low enough does it cut through, and only
 * a low ridge: the crossing beyond takes the level the river gets to, a little lower still,
 * and the drop is spread through the gap as rapids. Over a high ridge the river ends in a lake
 * and the river beyond rises again from springs.
 *
 * <p>Each cell decides its exits from its own ground and the flows the network sends into it,
 * so a neighbour can ask what it decided without looking further: a cell's final rivers take
 * their entries from its four neighbours' decisions. Water a neighbour turns away is made up by
 * a spring, so every exit keeps its river.
 *
 * <h2>On the ground as it will be (terrain version 3)</h2>
 * The low-frequency elevation decides where rivers go; the finished 30 m elevation (see
 * {@link Fine}) decides where exactly they run and how high their water stands. Each course moves
 * across its way onto the valley floor of the finished ground and meanders only where that floor
 * is flat; its water stands a little below the ground under the channel and never rises
 * downstream, held up only by the lakes it flows through and the level where it leaves the cell.
 * Where a crossing joins two cells, its level comes from the ground at the crossing, which both
 * cells see alike, within {@link #CROSSING_DROP_MAX} of the low-frequency level. Reaches also
 * carry what the carver needs to shape their beds: distance along the course, curvature, how
 * braided they are, and, at the sea, deltas.
 *
 * <h2>Carving power (terrain version 5)</h2>
 * A river cuts into the finished ground only as deep as its discharge lets it ({@link #maxCut}:
 * a few metres for a brook, tens of metres for a large river). A course of up to
 * {@link #HILL_MAX_Q} that the low-frequency router sends through a spur or a ridge of the finished
 * ground is laid anew on the way water takes down that ground ({@code Tree.aroundHills}); where
 * even that way climbs over a sill higher than the river can cut, the water above ends in a pond
 * in the hollow before it and the course rises again from a spring below it. Small hollows on the
 * way hold shallow pools ({@link #POOL_M}) instead of being drained by a notch cut through the sill
 * beyond. A small river crosses into the next cell at a level taken from the finished ground there
 * (which both cells see alike), no deeper than it can cut.
 *
 * <p>Coordinates are native pixels: {@code i} along Z (rows), {@code j} along X (columns).
 */
public final class RiverRouter {
    /** Supplies low-frequency elevation (m) for latent rows li0..li1 and columns lj0..lj1, row-major. */
    public interface Lowfreq {
        float[] get(int li0, int lj0, int li1, int lj1);
    }

    /** Supplies the finished 30 m elevation (m) for native rows i0..i1 and columns j0..j1, row-major. */
    public interface Fine {
        float[] get(int i0, int j0, int i1, int j1);
    }

    /** Native pixels per elevation sample. */
    public static final int LC = WorldPipelineModelConfig.latentCompression();
    /** Samples along a cell side. */
    public static final int CL = HydroNetwork.CELL / LC;
    static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Metres per sample. */
    static final float SAMPLE_M = LC * RES;
    /** Grid side including the one-sample ring. */
    static final int GS = CL + 2;
    /** Deepest pool (m) a river may stand in behind the sill where it leaves a cell; deeper, it ends in the basin. */
    static final float POND_MAX = 10f;
    /** Elevation (m) above the cell's lowest ground that doubles the cost of a step. */
    static final float VALLEY_H = 15f;
    /** Highest ridge (m above where the water gets to) a river cuts through rather than ending in a lake. */
    static final float GORGE_MAX_CUT = 40f;
    /** Deepest cut (m) a version 4 river makes through a ridge that bars its only way on (a water gap). */
    static final float GAP_MAX_CUT = 400f;
    /** Deepest pool (m) a water gap's river may stand in on its way, held in by low natural levees. */
    static final float GAP_MAX_POND = 20f;
    /** Samples before the crossing over which the rapids of a gorge fall at the least. */
    static final int RAPIDS_MIN_SAMPLES = 3;
    /** Deepest a river cuts (m) into a sill across its valley; behind a higher one the water rises into a lake. */
    static final float CUT_MAX = 20f;
    /** Deepest a river's way out of a lake, or down from where it enters a cell, is cut (m); deeper, it is barred. */
    static final float OUTLET_MAX_CUT = 60f;
    /** Share of a river's water each distributary of its delta carries (where {@link DeltaRCM} grew none). */
    static final float ARM_SHARE = 0.25f;
    /** Steepest grade (m/m) of a river's water over its way down to the sea (one not graded by {@code gradeToSea}). */
    static final float MOUTH_GRADE = 0.008f;
    /** Share of its braiding threshold slope a river graded to the sea runs at (a meandering channel). */
    static final float GRADE_SHARE = 0.55f;
    /** Steepest grade (m/m) a river graded to the sea keeps over its knickzone: rapids, short of a waterfall's. */
    static final float KNICK_SLOPE = 0.04f;
    /** Farthest (m, counted longer over higher ground) a course that ends short of the sea at the coast runs on to it. */
    private static final float STRIP_M = 600f;
    /** Highest ground (m) of the strip it runs through: a beach ridge, sand and shingle the stream keeps open. */
    private static final float RIDGE_M = 4f;
    /** Channel widths before the sea over which a river runs straight (and as many again easing into its bends). */
    static final float MOUTH_STRAIGHT_W = 5f;
    /** Widths of a reach that must be free to meander (about two bends) for its meander belt to grow. */
    static final float MEANDER_MIN_FREE_W = 24f;
    /** Water this much (m) above the ground makes a lake that fills its basin, not just a channel. */
    static final float LAKE_MIN_DEPTH = 3f;
    /** {@code Tree.badness()} of a way out that is barred. */
    static final float BLOCKED = 1e6f;
    /** Furthest (m) a crossing's water is lowered below its low-frequency level to lie in the finished ground. */
    static final float CROSSING_DROP_MAX = 120f;
    /** Length (samples) of the curve by which a course leaves or reaches a crossing's corridor (terrain version 3). */
    static final float BEND_IN = 1.5f;
    /** Radius (m) around a crossing within which its water finds the valley floor of the finished ground. */
    static final float CROSSING_FLOOR_M = 150f;
    /** Smallest discharge (m^3/s) that builds a delta where it reaches the sea. */
    static final float DELTA_MIN_Q = 40f;
    /** Smallest discharge (m^3/s) that grows a {@link DeltaRCM} delta; smaller rivers keep a plain mouth. */
    static final float DELTA_RCM_Q = 120f;
    /** Time spent in, and number of, {@link DeltaRCM} deltas grown (for measurement). */
    public static final java.util.concurrent.atomic.AtomicLong DELTA_NS = new java.util.concurrent.atomic.AtomicLong(),
            DELTA_COUNT = new java.util.concurrent.atomic.AtomicLong(),
            DELTA_CHANNELS = new java.util.concurrent.atomic.AtomicLong();
    /**
     * How close (m) standing water must come to the edge of a river's channel for the river to
     * run into it rather than along its shore (terrain version 4).
     */
    static final float SHORE_CONTACT_M = 45f;
    /** Smallest body of standing water (native pixels) a river runs into rather than past (terrain version 4). */
    static final int WATER_MIN_PIXELS = 12;
    /**
     * Depth (m) of lake water a river's channel runs out to where it enters or leaves a lake
     * (terrain version 4): shallower water at the rim may lie within its surface's block and
     * show as dry ground.
     */
    static final float SHORE_SHALLOWS_M = 8f;
    /**
     * How far (m) a river's water may stand above standing water beside it and still run into it
     * (terrain version 4). A river passing higher up beside the water runs on past it; past this
     * height, cutting the river down to the water's level where it came out again would carve a
     * gorge.
     */
    static final float SHORE_RISE_M = 6f;
    /**
     * Terrain version 5: the largest discharge (m^3/s) whose course is laid anew on the finished
     * ground where it would cut deeper than it can ({@link #maxCut}); larger rivers keep the
     * router's course.
     */
    static final float HILL_MAX_Q = 40f;
    /** Terrain version 5: how far (m) beyond {@link #maxCut} a course may cut before it is laid anew. */
    static final float HILL_MIN_M = 4f;
    /** Terrain version 5: the shortest piece (m) of a course split at a ridge that is kept. */
    static final float PIECE_MIN_M = 300f;
    /** Relief version 6: {@link #PIECE_MIN_M} (shorter scraps of a split course are left out). */
    static final float PIECE_MIN_M_VALLEYS = 800f;
    /** Relief version 6: the height (m) of the faint undulation that leads water across flats. */
    static final float FLAT_WANDER_M = 0.8f;
    /**
     * Terrain version 5: how far (m) beyond {@link #maxCut} a sill on the finished ground must rise
     * before a course is split at it ({@link Tree#split}); a lower bump of the 30 m ground is cut
     * through in a short notch, as water wears it down.
     */
    static final float SPLIT_MIN_M = 20f;
    /** Relief version 6: {@link #SPLIT_MIN_M} (a higher sill is cut in a notch rather than ending the river in a pond). */
    static final float SPLIT_MIN_M_VALLEYS = 35f;
    /** Relief version 6: the widest (m) a deeply cut river's banks reach out, so its sides slope back. */
    static final float VALLEY_BANK_MAX_M = 700f;

    /**
     * Whether courses follow the finished ground (terrain version 5, or relief version 6): levels
     * from the 30 m ground, courses laid anew round hills they would trench.
     */
    static boolean fineCourses() {
        return WorldTerrain.riversV5() || com.github.xandergos.terraindiffusionmc.world.WorldRelief.valleys();
    }

    /**
     * Whether water follows the lowest ground of the finished 30 m terrain (relief version 7):
     * crossings at the lowest pass across each edge, courses down the way water takes on that
     * ground, small hollows cut through or filled by ponds, and a dense network of streams.
     */
    public static boolean fineDrainage() {
        return !WorldTerrain.riversV5() && com.github.xandergos.terraindiffusionmc.world.WorldRelief.drainage();
    }

    /**
     * Relief version 7: pixels of the finished ground either side of a cell's edge across which a
     * crossing is sought (the lowest pass between the far rows). Both cells' windows of the
     * finished ground ({@link FineGround#PAD} beyond the cell) match bit for bit from four pixels in,
     * so both find the same pass.
     */
    static final int BAND_PX = 32;
    /** Relief version 7: largest pond (pixels of 30 m, about 1.9 km^2) a course fills behind a sill it cannot cut through. */
    static final int POND_MAX_PX = 2133;
    /** Relief version 7: deepest pond (m) a course may fill behind a sill; deeper, the course is laid as before (a ridge). */
    static final float RIDGE_POND_M = 60f;
    /** Relief version 7: deepest gorge (m beyond what it cuts by itself) a river cuts through a sill before a lake is sought instead. */
    static final float GORGE_MAX_M = 20f;
    /** Relief version 7: deepest (m) hollow no wider than about twice the river that the river has filled. */
    static final float POOL_FILL_M = 20f;
    /** Relief version 7: hollows of no more native pixels than this hold no pond on a stream that can cut through their sill. */
    static final int BEAD_PX = 4;
    /**
     * Relief version 7: how much (m) higher than where a river comes into a cell the crossing it
     * leaves by may stand (each is set from the ground at its own edge) for the river still to be
     * laid down the finished ground, its water level at the height it came in at.
     */
    static final float EXIT_OVER_M = 25f;
    /** Relief version 7: deepest lake (m) a river fills behind a ridge where no pond fits and the gorge would be deeper. */
    static final float DEEP_LAKE_M = 250f;
    /** Relief version 7: largest such lake (pixels of 30 m, about 7.7 km^2). */
    static final int DEEP_LAKE_PX = 8532;
    /**
     * Relief version 7: highest (m) a river's water may stand above a hollow of its floodplain
     * that the level it leaves its cell at holds it over, where no pond fits there: the river
     * runs on between natural levees, an alluvial ridge, as lowland rivers do, rather than end.
     * Rivers build their beds up to about one bankfull depth above the floodplain beside them
     * before they avulse (Mohrig et al. 2000, Jerolmack and Mohrig 2007), so up to that depth,
     * at least {@link #LAKE_MIN_DEPTH} and at most 10 m (the Yellow River's, the highest known).
     */
    static float perchM(float q) {
        return Math.max(LAKE_MIN_DEPTH, Math.min(10f, HydroNetwork.depth(q)));
    }

    /** Relief version 7: pixels a pond keeps from the cell's edges, for its banks. */
    static final int POND_EDGE_PX = 6;
    /** Relief version 7: smallest discharge (m^3/s) at which a stream's channel begins. */
    static final float STREAM_QC = 0.01f;
    /** Relief version 7: smallest catchment (km^2) at which a stream's channel begins. */
    static final float STREAM_AMIN_KM2 = 0.3f;
    /** Relief version 7: runoff (mm/yr) below which only dry washes form, from {@link #WASH_AMIN_KM2} up. */
    static final float WASH_RUNOFF_MM = 50f;
    /** Relief version 7: smallest catchment (km^2) of a dry wash. */
    static final float WASH_AMIN_KM2 = 5f;
    /** Relief version 7: pixels over which a stream's discharge eases to its crossing's where it leaves a cell. */
    static final int STREAM_TAPER_PX = 10;
    /**
     * Relief version 7: pixels in from a cell's edge where a stream crossing it comes in, the inner
     * end of its straight corridor (the same whatever it carries, so the cell and its tables agree).
     */
    static final int STREAM_EDGE_PX = 3;
    /**
     * Relief version 7: pixels along the edge a stream's straight corridor may lie from where its
     * course reaches the edge (to cross where the ground beside the edge is lowest).
     */
    static final int STREAM_SHIFT_PX = 3;

    /** Relief version 7: how much further in (pixels) a stream the ground sends straight back may go on from. */
    static final int STREAM_RETURN_PX = 5;

    /**
     * Relief version 7: how far (pixels, beyond the banks) from a ridge-barred cell's exit a river
     * coming in may leave the cell on the finished ground to be laid down to that exit.
     */
    static final int BASIN_EXIT_PX = 12;
    /**
     * Relief version 7: deepest hollow (m from its lowest point to where it spills) a stream cuts
     * through; a deeper one holds a pond, or where none fits, ends the streams running into it.
     */
    static final float STREAM_BREACH_M = 15f;
    /** Relief version 7: deepest a stream coming in at its crossing's level is cut below its own floor before it follows that floor instead. */
    static final float STREAM_LIFT_M = 6f;
    /** Relief version 7: depth (m) of the pond at the lowest point of a hollow streams end in. */
    static final float SINK_POND_M = 4f;
    /**
     * Relief version 7: radius (m) of the pool a stream of no size ends in where no pond fits, what it
     * grows by with the root of the discharge, its most, and its depth.
     */
    static final float POOL_R = 18f, POOL_R_Q = 25f, POOL_R_MAX = 45f, POOL_DEEP = 5f;
    /** Relief version 7: pixels such a pond keeps from the cell's edges ({@link #POND_EDGE_PX} for one a stream runs through). */
    static final int SINK_EDGE_PX = 2;
    /** Relief version 7: how often the hollows are looked over for more to end streams in: making one an outlet leaves those inside it. */
    static final int SINK_PASSES = 12;
    /** Relief version 7: pixels up a stream's main stem whose ground its crossing's level may not stand above. */
    static final int STREAM_LEVEL_PX = 96;
    /** Relief version 7: how far (m) smoothing may lift a course onto higher ground than the pixels it was laid on. */
    static final float SMOOTH_LIFT_M = 1f;
    /**
     * Relief version 7: shortest wavelength (m) of a stream's wander ({@code Poly.streamCourse}):
     * about twelve widths of a channel two blocks wide, so the smallest streams, drawn a block or
     * two wide, still swing over many blocks rather than run as a sawtooth.
     */
    static final float STREAM_WAVE_MIN_M = 80f;
    /**
     * Relief version 7: how much a stream's wavelength (share of it, as a power of e) and the
     * swing of its course vary along it, over a few wavelengths: no real stream repeats its bends.
     */
    static final float STREAM_WAVE_VARY = 0.45f, STREAM_SWING_LEAST = 0.35f;
    /** Relief version 7: furthest (native pixels) a stream's course moves across onto the lowest line of its valley floor. */
    static final float STREAM_THALWEG_PX = 0.75f;
    /**
     * Relief version 7: what moving a stream's course one metre across costs (m of height) when
     * it looks for the lowest line of its valley floor, so a flat floor does not pull it about.
     */
    static final float STREAM_THALWEG_COST = 0.02f;
    /**
     * Relief version 7: how far (m) a stream's wandering course may move onto ground higher than
     * where it was laid, beyond its incision: a low cut bank, never the valley's side.
     */
    static final float STREAM_ALLOW_M = 2f;

    /** Relief version 7: how far (m) a stream's simplified course may lie off its wandering line ({@code Poly.simplify}). */
    static final float STREAM_SIMPLIFY_M = 0.6f;

    /** Relief version 7: narrowest channel (m) whose course is given the planform of a river ({@code Poly.planform}). */
    static final float PLAN_MIN_W = 24f;
    /** Relief version 7: how far (channel widths, one standard deviation) a river's course is smoothed. */
    static final float PLAN_SIGMA = 1.5f;
    /** Relief version 7: meander wavelength (channel widths). */
    static final float PLAN_WAVE = 12f;
    /** Relief version 7: channel widths either way over which a river's width and depth are eased ({@code steadyWidth}). */
    static final float WIDTH_EASE = 12f;
    /** Relief version 7: greatest turn (radians, about 70 degrees) of a sine-generated meander on a gentle alluvial reach. */
    static final float OMEGA_MAX = 1.22f;
    /** Relief version 7: greatest turn (radians) of a river's winding where it is steep for its size (a swing down its valley). */
    static final float OMEGA_SWING = 0.5f;
    /** Kinoshita's skewness and flatness coefficients of a meander bend. */
    static final double KINOSHITA_JS = 1.0 / 32.0, KINOSHITA_JF = 1.0 / 192.0;
    /** Relief version 7: tightest bend radius (channel widths) a sine-generated meander is drawn with. */
    static final float SINE_RC = 2f;
    /** Relief version 7: most times a sine-generated meander is eased and drawn again to fit its valley floor. */
    static final int SINE_ROUNDS = 10;
    /** Relief version 7: greatest amplitude (channel widths) of a river's winding about its smoothed course ({@code sineMeanders}). */
    static final float PLAN_MEANDER = 3f;
    /** Diagnostics kind of an oxbow: a loop a meandering river cut off ({@link Reach#kind}). */
    public static final int OXBOW = 5;
    /** An outlet from a lagoon to the sea ({@link Reach#kind}, {@link LagoonOutlet}). */
    public static final int OUTLET = 7;
    /** Relief version 7 with meanders: half width of the meander belt about the valley's course (channel widths). */
    static final float MEANDER_BELT = 6f;
    /** Relief version 7 with meanders: most migration steps of a reach's meander belt. */
    static final int MEANDER_STEPS = 700;

    /** Relief version 7: whether alluvial rivers grow a meander belt ({@code worldgen.river_meanders}). */
    public static boolean meanders() {
        return fineDrainage() && com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.riverMeanders();
    }

    /** The most {@code channelForm} widens a river. */
    static final float FORM_MAX = 2.23f;

    /**
     * Relief version 7: how far (native pixels) from its centre line a river of width w (m) may
     * find its valley floor where its course is moved ({@code Poly.planFits}): a quarter of its
     * width for rivers wider than 300 m, easing in from 150 m (none for narrower ones, whose
     * centre line keeps to the floor's pixels).
     */
    static float planFoot(float w) {
        return smoothstep(clamp01((w - 150f) / 150f)) * 0.25f * w / RES;
    }

    /** Relief version 7: width (m) from which a river's course is smoothed over its width as it becomes a reach ({@code Poly.wideCourse}). */
    static final float WIDE_SMOOTH_W = 200f;

    /** Relief version 7: the tightest bend radius of a river's course (channel widths). */
    static final float PLAN_RC = 2.5f;
    /** Relief version 7: most rounds of opening out a river's bends ({@code Poly.planform}). */
    static final int PLAN_RELAX = 40;
    /** Relief version 7: rounds of evening out a river's wiggles shorter than a few widths ({@code Poly.planform}). */
    static final int PLAN_EVEN = 6;
    /** Relief version 7: the sharpest turn (1 - cos) opening out a bend may leave by a vertex it moves, unless sharper ones were there. */
    static final float PLAN_CORNER = 0.3f;
    /** Relief version 7: widths of a wide river's corridor kept ruler straight in from a cell's edge ({@code Poly.planform}). */
    static final float CORRIDOR_KEEP = 0.5f;
    /** Relief version 7: furthest a wide river's corridor swings across per unit along beyond its straight stretch. */
    static final float CORRIDOR_SWING = 0.5f;

    /** Relief version 7: how far (m) a river's course may move onto ground higher than the pixel it was laid on. */
    static float planLift(float q) {
        return Math.max(SMOOTH_LIFT_M, Math.min(4f, 0.35f * HydroNetwork.depth(q)));
    }

    /** Relief version 7: wavelength (m) of a stream's wander: {@link #PLAN_WAVE} widths, at least {@link #STREAM_WAVE_MIN_M}. */
    static float streamWave(float q) {
        return Math.max(STREAM_WAVE_MIN_M, PLAN_WAVE * HydroNetwork.width(q));
    }

    /**
     * Relief version 7: how far (m) above its water level, or the pixel it was laid on if that is
     * higher, a river of width {@code w} (m) may move its course: a cut bank a little higher than
     * its channel is deep, never the valley's side.
     */
    static float planAllow(float q, float w) {
        return Math.max(planLift(q), Math.min(6f, 0.12f * w));
    }

    static float pieceMinM() {
        return !WorldTerrain.riversV5() && com.github.xandergos.terraindiffusionmc.world.WorldRelief.valleys() ? PIECE_MIN_M_VALLEYS : PIECE_MIN_M;
    }

    static float splitMinM() {
        return !WorldTerrain.riversV5() && com.github.xandergos.terraindiffusionmc.world.WorldRelief.valleys() ? SPLIT_MIN_M_VALLEYS : SPLIT_MIN_M;
    }
    /**
     * Terrain version 5: the deepest (m) a course's water may stand above the ground under it in a
     * hollow it crosses (a pool), rather than cut the sill beyond deeper than it can.
     */
    static final float POOL_M = 5f;
    /** Terrain version 5: how far (m) a tributary's end may lie from the river it joins before it is laid anew down to it. */
    static final float REJOIN_M = 60f;
    private static final int[] NEIGHBOUR_R = {-1, 1, 0, 0, -1, -1, 1, 1}, NEIGHBOUR_C = {0, 0, -1, 1, -1, 1, -1, 1};

    /** Relief version 7 with meanders: a loop cut off a meander belt, in its cell's samples. */
    record Oxbow(float[] r, float[] c, float level, float q, float age) {
    }

    /** A river course: a polyline with its hydraulic geometry at every vertex. */
    public static final class Reach {
        public final int n;
        /** Vertex positions, native pixels. */
        public final float[] i, j;
        /** Water surface (m). */
        public final float[] level;
        /** Half the channel width (m). */
        public final float[] halfWidth;
        /** Channel depth at the centre line (m). */
        public final float[] depth;
        /** Banks reshaped beyond the channel (m). */
        public final float[] bank;
        /** Furthest distance from the centre line this vertex may change the ground (m). */
        public final float[] reachLimit;
        /** True where the reach ends in the sea. */
        public final boolean mouth;
        /** Distance along the course from its first vertex (m). */
        public final float[] along;
        /**
         * Curvature of the course (1/m), signed so that the outer bank of a bend lies on the side
         * where {@code (p - a) x (b - a)} (with {@code x} as {@code di * dj' - dj * di'}) has the
         * same sign.
         */
        public final float[] curvature;
        /** How braided the river is here, 0 (one channel) to 1. */
        public final float[] braid;
        /**
         * How freely the bed may vary here, 0 to 1: 0 on the straight stretch at a cell's edge,
         * which must be carved alike from both sides.
         */
        public final float[] detail;
        /** Bounds of the vertices widened by their reach limit, native pixels. */
        public final float minI, minJ, maxI, maxJ;
        /** True where the reach ends by joining another river (its last vertex is the confluence). */
        public boolean junction;
        /** Diagnostics: discharge (m^3/s) at each vertex, or null. */
        public float[] discharge;
        /** Valley floor (m) kept flat beyond the foot of each vertex's banks, or null (none). */
        public float[] floor;
        /** Relief version 7: width (m) of the flood plain kept beyond each bank, or null ({@link ValleyShape}). */
        public float[] plain;
        /** Relief version 7: how far (m) over low ground the river builds its bed and flood plain at each vertex, or null. */
        public float[] fill;
        /** Relief version 7: rise per metre of the valley's sides beyond it, or null ({@link ValleyShape}). */
        public float[] side;
        /** Relief version 7: deepest (m) the ground beside the channel may be cut, or null ({@link ValleyShape}). */
        public float[] cut;
        /** How far (m) a river that falls from pool to pool stands under its even course, or null ({@link SteepWater}). */
        public float[] under;
        /**
         * Diagnostics: how the reach was laid: 0 as before relief version 7, 1 down the finished
         * ground (relief version 7), 2 as before where relief version 7 could not (a ridge), 3 a
         * stream of relief version 7, 4 down the finished ground through a gorge it cut deeper
         * than it could by itself (relief version 7), {@link #OXBOW} (5) a loop a meandering river
         * cut off (still water), 6 an arm of a delta ({@link RiverDelta#ARM}), 7 an outlet from a
         * lagoon to the sea ({@link LagoonOutlet}).
         */
        public int kind;
        /** Relief version 7 with meanders: for an oxbow ({@link #OXBOW}), how old it is, 0 (just cut off) to 1. */
        public float oxbowAge;
        /** Relief version 7 with meanders: whether the reach was laid along a meander belt (diagnostics). */
        public boolean meandered;

        Reach(float[] i, float[] j, float[] level, float[] halfWidth, float[] depth, float[] bank, float[] reachLimit,
              boolean mouth) {
            this(i, j, level, halfWidth, depth, bank, reachLimit, mouth, null, null, null, null);
        }

        Reach(float[] i, float[] j, float[] level, float[] halfWidth, float[] depth, float[] bank, float[] reachLimit,
              boolean mouth, float[] along, float[] curvature, float[] braid, float[] detail) {
            this.n = i.length;
            if (ExactPlaces.on()) settle(i);
            if (ExactPlaces.on()) settle(j);
            this.along = along != null ? along : new float[i.length];
            this.curvature = curvature != null ? curvature : new float[i.length];
            this.braid = braid != null ? braid : new float[i.length];
            this.detail = detail != null ? detail : new float[i.length];
            this.i = i;
            this.j = j;
            this.level = level;
            this.halfWidth = halfWidth;
            this.depth = depth;
            this.bank = bank;
            this.reachLimit = reachLimit;
            this.mouth = mouth;
            float a = Float.MAX_VALUE, b = Float.MAX_VALUE, c = -Float.MAX_VALUE, d = -Float.MAX_VALUE;
            for (int k = 0; k < n; k++) {
                float r = reachLimit[k] / RES;
                a = Math.min(a, i[k] - r);
                b = Math.min(b, j[k] - r);
                c = Math.max(c, i[k] + r);
                d = Math.max(d, j[k] + r);
            }
            this.minI = a;
            this.minJ = b;
            this.maxI = c;
            this.maxJ = d;
        }

        /**
         * Rounds positions to 1/2048 of a native pixel (15 mm). Every such place within 8,192 pixels of where it is counted
         * from is a float of its own, so a reach {@link #moved} to another square's corner has the very same course there.
         */
        private static void settle(float[] a) {
            for (int k = 0; k < a.length; k++) a[k] = Math.round(a[k] * 2048f) / 2048f;
        }

        /** The same reach with its positions {@code di} rows and {@code dj} columns farther on: exactly, by whole pixels. */
        Reach moved(int di, int dj) {
            if (di == 0 && dj == 0) return this;
            float[] mi = i.clone(), mj = j.clone();
            for (int k = 0; k < n; k++) {
                mi[k] += di;
                mj[k] += dj;
            }
            return rest(new Reach(mi, mj, level, halfWidth, depth, bank, reachLimit, mouth, along, curvature, braid, detail));
        }

        /** The same reach with its water at other levels. */
        Reach at(float[] level) {
            return rest(new Reach(i, j, level, halfWidth, depth, bank, reachLimit, mouth, along, curvature, braid, detail));
        }

        /** The same reach with a channel of other widths and depths, and other banks. */
        Reach with(float[] halfWidth, float[] depth, float[] bank, float[] plain) {
            Reach o = rest(new Reach(i, j, level, halfWidth, depth, bank, reachLimit, mouth, along, curvature, braid, detail));
            o.plain = plain;
            return o;
        }

        /** Gives a copy of this reach what the constructor does not take. */
        private Reach rest(Reach o) {
            o.junction = junction;
            o.discharge = discharge;
            o.floor = floor;
            o.plain = plain;
            o.fill = fill;
            o.side = side;
            o.cut = cut;
            o.under = under;
            o.kind = kind;
            o.oxbowAge = oxbowAge;
            o.meandered = meandered;
            return o;
        }
    }

    /**
     * A lake filling a basin of one cell up to the level where it spills: the samples of the cell
     * below that level. Water stands at the level wherever the ground lies below it within the
     * squares of four samples that touch the basin.
     */
    public static final class Lake {
        public final int ci, cj;
        /** Water surface (m). */
        public final float level;
        /** Level of the basin in the low-frequency ground, before it was laid on the finished ground. */
        float basinLevel;
        private final boolean[] mask;
        /**
         * Relief version 7: the pixels the lake fills, over the rows and columns it spans alone (from
         * {@link #fineR0}, {@link #fineC0}, {@link #fineW} columns wide), or null for a lake over the samples of
         * {@link #mask}. A cell keeps up to hundreds of ponds, most a few pixels wide.
         */
        private final boolean[] fineMask;
        private final int fineR0, fineC0, fineW;
        /** The cell, counted from where the positions are ({@link #frame}). */
        private final int fi, fj;
        /** Bounds of the basin, native pixels. */
        public final float minI, minJ, maxI, maxJ;

        /**
         * Relief version 7: a pond filling {@code n} pixels {@code px} of the cell (row *
         * {@link HydroNetwork#CELL} + column) up to its level.
         */
        static Lake pond(int ci, int cj, float level, int[] px, int n) {
            return new Lake(ci, cj, level, px, n);
        }

        /** How many native pixels it fills. */
        int pixels() {
            int n = 0;
            if (fineMask != null) for (boolean b : fineMask) if (b) n++;
            return n;
        }

        private Lake(int ci, int cj, float level, int[] px, int n) {
            int cells = HydroNetwork.CELL;
            this.ci = ci;
            this.cj = cj;
            this.fi = in(ci);
            this.fj = in(cj);
            this.level = level;
            this.basinLevel = level;
            this.mask = new boolean[CL * CL];
            int r0 = cells, c0 = cells, r1 = -1, c1 = -1;
            for (int k = 0; k < n; k++) {
                int r = px[k] / cells, c = px[k] % cells;
                mask[(r / LC) * CL + c / LC] = true;
                r0 = Math.min(r0, r);
                r1 = Math.max(r1, r);
                c0 = Math.min(c0, c);
                c1 = Math.max(c1, c);
            }
            this.fineR0 = r0;
            this.fineC0 = c0;
            this.fineW = c1 - c0 + 1;
            this.fineMask = new boolean[(r1 - r0 + 1) * fineW];
            for (int k = 0; k < n; k++) fineMask[(px[k] / cells - r0) * fineW + px[k] % cells - c0] = true;
            this.minI = fi * cells + r0 - 1f;
            this.maxI = fi * cells + r1 + 2f;
            this.minJ = fj * cells + c0 - 1f;
            this.maxJ = fj * cells + c1 + 2f;
        }

        Lake(int ci, int cj, float level, boolean[] mask) {
            this.ci = ci;
            this.cj = cj;
            this.fi = in(ci);
            this.fj = in(cj);
            this.level = level;
            this.basinLevel = level;
            this.mask = mask;
            this.fineMask = null;
            this.fineR0 = this.fineC0 = this.fineW = 0;
            int r0 = CL, c0 = CL, r1 = -1, c1 = -1;
            for (int v = 0; v < mask.length; v++) {
                if (!mask[v]) continue;
                r0 = Math.min(r0, v / CL);
                r1 = Math.max(r1, v / CL);
                c0 = Math.min(c0, v % CL);
                c1 = Math.max(c1, v % CL);
            }
            this.minI = (fi * CL + r0 - 0.5f) * LC;
            this.maxI = (fi * CL + r1 + 1.5f) * LC;
            this.minJ = (fj * CL + c0 - 0.5f) * LC;
            this.maxJ = (fj * CL + c1 + 1.5f) * LC;
        }

        /** The same lake with its positions {@code di} rows and {@code dj} columns of cells farther on. */
        private Lake(Lake o, int di, int dj) {
            this.ci = o.ci;
            this.cj = o.cj;
            this.fi = o.fi + di;
            this.fj = o.fj + dj;
            this.level = o.level;
            this.basinLevel = o.basinLevel;
            this.mask = o.mask;
            this.fineMask = o.fineMask;
            this.fineR0 = o.fineR0;
            this.fineC0 = o.fineC0;
            this.fineW = o.fineW;
            this.minI = o.minI + di * HydroNetwork.CELL;
            this.maxI = o.maxI + di * HydroNetwork.CELL;
            this.minJ = o.minJ + dj * HydroNetwork.CELL;
            this.maxJ = o.maxJ + dj * HydroNetwork.CELL;
        }

        /** Whether native pixel position (i, j) lies where this lake may stand. */
        public boolean covers(float i, float j) {
            if (fineMask != null) {
                // the pixels it fills and those touching them (the ground there may dip below its level)
                int cells = HydroNetwork.CELL, rows = fineMask.length / fineW;
                int y = (int) Math.floor(i) - fi * cells - fineR0, x = (int) Math.floor(j) - fj * cells - fineC0;
                for (int yy = Math.max(0, y - 1); yy <= Math.min(rows - 1, y + 1); yy++) {
                    for (int xx = Math.max(0, x - 1); xx <= Math.min(fineW - 1, x + 1); xx++) {
                        if (fineMask[yy * fineW + xx]) return true;
                    }
                }
                return false;
            }
            float rs = i / LC - fi * CL, cs = j / LC - fj * CL;
            int a = (int) Math.floor(rs - 0.5f), b = (int) Math.floor(cs - 0.5f);
            return has(a, b) || has(a + 1, b) || has(a, b + 1) || has(a + 1, b + 1);
        }

        boolean has(int r, int c) {
            return r >= 0 && r < CL && c >= 0 && c < CL && mask[r * CL + c];
        }

        boolean has(int v) {
            return mask[v];
        }

        public int samples() {
            int n = 0;
            for (boolean b : mask) if (b) n++;
            return n;
        }

        /** Relief version 7: pixels of 30 m the pond fills, or -1 for a lake over samples. */
        public int finePixels() {
            if (fineMask == null) return -1;
            int n = 0;
            for (boolean b : fineMask) if (b) n++;
            return n;
        }
    }

    /** Coarse cells along a side of the squares positions are counted from in a metre world (123 km). */
    static final int FRAME = 16;

    /**
     * The cell from whose first row (or column) the positions of cell {@code cell}'s rivers are counted. At scales 1 to 8 the
     * world's middle, as ever. In a metre world, whose edge lies 660,000 native pixels out, where a float tells only every
     * sixteenth of a pixel (two metres) apart, the corner of a square of {@link #FRAME} cells: no position is then farther than
     * 4,096 pixels from where it is counted, and a float holds it to a centimetre. Whole-number positions (pixels, crossings
     * along an edge) and the places noises and hashes are taken at stay the true ones.
     */
    static int frame(int cell) {
        return ExactPlaces.on() ? Math.floorDiv(cell, FRAME) * FRAME : 0;
    }

    /** {@link #frame} as a native pixel: the row (or column) positions in a cell are counted from. */
    public static int origin(int cell) {
        return frame(cell) * HydroNetwork.CELL;
    }

    /** The cell counted from its {@link #frame}. */
    static int in(int cell) {
        return cell - frame(cell);
    }

    /** The rivers of one coarse cell. */
    public static final class CellRivers {
        public final int ci, cj;
        /** The native pixel (row, column) the positions of the reaches and lakes are counted from ({@link #frame}): 0 at scales 1 to 8. */
        public final int oi, oj;
        public final List<Reach> reaches;
        /** Lakes the rivers fill on their way. */
        public final List<Lake> lakes;
        /** Pools behind sills where the river leaves the cell higher than it entered (diagnostics). */
        public final float pondRise;
        /** Diagnostics: the crossings and trees of the cell. */
        public final StringBuilder notes = new StringBuilder();
        /** Where the cell's rivers leave it. */
        final ExitInfo info;
        /** Gorges cut through low ridges, and rivers turned from where the network sent them (diagnostics). */
        public int gorges, turns;

        CellRivers(int ci, int cj, List<Reach> reaches, List<Lake> lakes, float pondRise, ExitInfo info) {
            this.ci = ci;
            this.cj = cj;
            this.reaches = reaches;
            this.lakes = lakes;
            this.pondRise = pondRise;
            this.info = info;
            this.oi = origin(ci);
            this.oj = origin(cj);
        }

        private CellRivers(CellRivers o, int oi, int oj) {
            this.ci = o.ci;
            this.cj = o.cj;
            this.pondRise = o.pondRise;
            this.info = o.info;
            this.gorges = o.gorges;
            this.turns = o.turns;
            this.oi = oi;
            this.oj = oj;
            int di = o.oi - oi, dj = o.oj - oj;
            this.reaches = new ArrayList<>(o.reaches.size());
            for (Reach r : o.reaches) reaches.add(r.moved(di, dj));
            this.lakes = new ArrayList<>(o.lakes.size());
            for (Lake l : o.lakes) lakes.add(new Lake(l, di / HydroNetwork.CELL, dj / HydroNetwork.CELL));
        }

        private volatile CellRivers seen;
        /** Vertices of all its courses as it was put away. */
        private int kept;

        /** These rivers with their positions counted from native pixel (oi, oj), for a look at several cells at once. */
        public CellRivers from(int oi, int oj) {
            if (oi == this.oi && oj == this.oj) return this;
            CellRivers s = seen;
            if (s == null || s.oi != oi || s.oj != oj || s.reaches.size() != reaches.size()) seen = s = new CellRivers(this, oi, oj);
            return s;
        }

        public boolean isEmpty() {
            return reaches.isEmpty() && lakes.isEmpty();
        }
    }

    private final HydroNetwork hydro;
    private final Lowfreq lowfreq;
    private final long seed;
    private final FastNoiseLite meander;
    /** The most vertices of courses kept at once (63 bytes each, 75 MB in all): of cells full of winding brooks fewer are kept than 256. */
    private static final int MOST_KEPT = 1_200_000;
    /** Vertices of all cells in {@link #cache}. */
    private int kept;
    private final Map<Long, CellRivers> cache = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CellRivers> e) {
            if (size() <= 256) return false;
            kept -= e.getValue().kept;
            return true;
        }
    };
    /** Worlds with deltas: each cell's rivers before its deltas grew; where none grew they are the ones in {@link #cache}. A quarter of its vertices at most. */
    private final Map<Long, CellRivers> beforeMemo = new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CellRivers> e) {
            if (size() <= 128) return false;
            keptBefore -= vertices(e.getValue());
            return true;
        }
    };
    private int keptBefore;
    private int beforeFor = madeFor();
    /** Where each cell's rivers leave it, as decided by the cell. */
    private final Map<Long, ExitInfo> exitMemo;
    /** Elevation of a cell plus its one-sample ring. */
    private final Map<Long, float[]> rings;
    private final Fine fineSource;
    /** Finished elevation of cells whose rivers were laid on it. */
    private final Map<Long, FineGround> fines;
    /** Relief version 7: each cell's rivers of the drainage network, without its streams. */
    private final Map<Long, CellRivers> networkMemo = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CellRivers> e) {
            return size() > 256;
        }
    };
    /** Relief version 7: where each cell's streams leave it, from its own ground alone. */
    private final Map<Long, StreamTable> ownTableMemo = new LinkedHashMap<>(512, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, StreamTable> e) {
            return size() > 1024;
        }
    };
    /** Relief version 7: each cell's {@link DrainBase}. */
    private final Map<Long, DrainBase> baseMemo;
    /** A map that holds on to the entries asked for last, at most {@code most} of them. */
    private static <V> Map<Long, V> lately(int most) {
        return new LinkedHashMap<>(Math.min(512, 2 * most), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, V> e) {
                return size() > most;
            }
        };
    }

    /** The terrain version the cached rivers were made for. */
    private int madeFor = madeFor();

    private static int madeFor() {
        return WorldTerrain.version() * 64 + com.github.xandergos.terraindiffusionmc.world.WorldRelief.version()
                + com.github.xandergos.terraindiffusionmc.world.WorldGlacial.version() * 4096;   // glacial (feat-glacial)
    }

    public RiverRouter(HydroNetwork hydro, Lowfreq lowfreq, long seed) {
        this(hydro, lowfreq, null, seed);
    }

    /** @param fine the finished elevation, or null to lay rivers on the low-frequency elevation alone */
    public RiverRouter(HydroNetwork hydro, Lowfreq lowfreq, Fine fine, long seed) {
        this(hydro, lowfreq, fine, seed, null);
    }

    /** @param of another router of the same land, whose ground and whose rivers' ways from cell to cell this one shares; or null */
    private RiverRouter(HydroNetwork hydro, Lowfreq lowfreq, Fine fine, long seed, RiverRouter of) {
        this.exitMemo = of != null ? of.exitMemo : lately(1024);
        this.rings = of != null ? of.rings : lately(192);
        this.fines = of != null ? of.fines : lately(64);
        this.baseMemo = of != null ? of.baseMemo : lately(24);
        this.hydro = hydro;
        this.lowfreq = lowfreq;
        this.fineSource = fine;
        this.seed = seed;
        this.meander = new FastNoiseLite((int) (seed ^ (seed >>> 32)) ^ 0x51ab1e);
        meander.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        meander.SetFrequency(1f);
        meander.SetFractalType(FastNoiseLite.FractalType.FBm);
        meander.SetFractalOctaves(2);
        meander.SetFractalGain(0.35f);
    }

    /**
     * About the rivers of a coarse cell, from the finished ground of this cell alone: those of the drainage network as
     * {@link #cell} has them, and the streams that rise in the cell itself. Streams that enter from the cells beside are
     * missing, and the others are not joined up with them; a delta near by is there with all its arms. {@link #cell} reads the ground of the four cells beside as
     * well; for choosing where a settlement stands this is enough. Call on the inference thread.
     */
    public CellRivers sketch(int ci, int cj) {
        forget();
        CellRivers r = fineDrainage() && fineSource != null ? withStreams(ci, cj, false) : compute(ci, cj, true);
        return deltas != null ? deltas.finish(r) : r;
    }

    /** Rivers of coarse cell (ci = row/Z, cj = column/X). Call on the inference thread. */
    public CellRivers cell(int ci, int cj) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        forget();
        synchronized (cache) {
            CellRivers r = cache.get(key);
            if (r != null) return r;
        }
        CellRivers r = before(ci, cj);
        if (deltas != null) r = deltas.finish(r);
        keep(key, r);
        // for the maps: what the cell has, and what of the network it has not
        FinishedRivers f = FinishedRivers.of(r, hydro);
        synchronized (finished) {
            finished.put(((long) f.ci() << 32) ^ (f.cj() & 0xffffffffL), f);
        }
        f.tell();
        return r;
    }

    /** Puts a cell's rivers away, and lets go of those not asked for the longest while there are too many. */
    private void keep(long key, CellRivers r) {
        synchronized (cache) {
            // (reckoned afresh: a cell without a delta is the one kept in beforeMemo, and may come here again)
            r.kept = vertices(r);
            kept += r.kept;
            CellRivers had = cache.put(key, r);   // (two threads may have worked out the same cell)
            if (had != null) kept -= had.kept;
            for (var it = cache.values().iterator(); kept > MOST_KEPT && cache.size() > 1; it.remove()) kept -= it.next().kept;
        }
    }

    private static int vertices(CellRivers r) {
        int n = 0;
        for (Reach a : r.reaches) n += a.n;
        return n;
    }

    /** Most records kept for the maps ({@link #finished(int, int)}): a kilobyte or two each. */
    private static final int MOST_FINISHED = 2048;
    /** The records of the cells worked out last. */
    private final Map<Long, FinishedRivers> finished = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, FinishedRivers> e) {
            return size() > MOST_FINISHED;
        }
    };

    /**
     * The rivers of a cell as they lie on the finished ground, or null where the cell has not been worked out (or so long ago
     * that its record is gone; {@link FinishedRivers#listen} tells of every one). Never works anything out; any thread.
     */
    public FinishedRivers finished(int ci, int cj) {
        synchronized (finished) {
            return finished.get(((long) ci << 32) ^ (wc(cj, 1) & 0xffffffffL));
        }
    }

    /** Forgets what was made for another world. */
    private void forget() {
        synchronized (cache) {
            if (madeFor != madeFor()) {   // another world, whose rivers are made differently
                cache.clear();
                kept = 0;
                synchronized (exitMemo) {
                    exitMemo.clear();
                }
                synchronized (networkMemo) {
                    networkMemo.clear();
                }
                synchronized (ownTableMemo) {
                    ownTableMemo.clear();
                }
                synchronized (baseMemo) {
                    baseMemo.clear();
                }
                synchronized (finished) {
                    finished.clear();
                }
                synchronized (fines) {   // glacial (feat-glacial): the finished ground differs too
                    fines.clear();
                }
                madeFor = madeFor();
            }
        }
    }

    /** What changes a cell's rivers where a delta has grown (see {@link RiverDelta}). */
    public interface Deltas {
        CellRivers finish(CellRivers before);

        /** Whether the river that ends in a cell's sea keeps the older delta ({@code world.WorldDeltas}). */
        default boolean old(int ci, int cj) {
            return false;
        }

        /** Which form the larger mouths of a cell have ({@code world.WorldDeltas}); 0: the older one. */
        default int form(int ci, int cj) {
            return 0;
        }
    }

    /** Whether a river of {@code q} m^3/s that ends in a cell's sea has its mouth in the later form, which begins behind the cell's edge ({@link #openings}). */
    private boolean laterMouth(int ci, int cj, float q) {
        return WorldBrooks.mouths() || q >= DELTA_MIN_Q && deltas != null && deltas.form(ci, cj) >= WorldDeltas.MOUTHS;
    }

    /** The rivers of a cell's drainage network, without its streams, as they would run if no river had a delta, old or new: where they end. */
    public CellRivers bare(int ci, int cj) {
        RiverRouter r = new RiverRouter(hydro, lowfreq, fineSource, seed, this);
        r.deltas = before -> before;
        return r.network(ci, cj);
    }

    /** Furthest (m) from the mouth of a river of {@code q} m^3/s that its older delta lays an arm; 0 where it has none. */
    public static float oldReach(float q) {
        float w = HydroNetwork.width(q);
        if (TerrainDiffusionConfig.riverDeltasRcm()) return q < DELTA_RCM_Q ? 0f : 3.2f * Math.max(900f, Math.min(2500f, 8f * w));
        return q < DELTA_MIN_Q ? 0f : 4f * Math.max(1200f, Math.min(5000f, 18f * w));
    }

    private Deltas deltas;

    /** Sets what grows the deltas of this world; its rivers then end at the coast as it was before the deltas grew. */
    public void setDeltas(Deltas d) {
        deltas = d;
        synchronized (cache) {
            cache.clear();
            kept = 0;
        }
        synchronized (beforeMemo) {
            beforeMemo.clear();
            keptBefore = 0;
        }
        // (whether a river ends in an older delta is in these too)
        synchronized (networkMemo) {
            networkMemo.clear();
        }
        synchronized (ownTableMemo) {
            ownTableMemo.clear();
        }
        // (and what the streams start from: the arms of an older delta take their water in)
        synchronized (baseMemo) {
            baseMemo.clear();
        }
    }

    /** The rivers of a cell on the ground as it was before its deltas grew. Call on the inference thread. */
    public CellRivers before(int ci, int cj) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        synchronized (beforeMemo) {
            if (beforeFor != madeFor()) {
                beforeMemo.clear();
                keptBefore = 0;
                beforeFor = madeFor();
            }
            CellRivers r = beforeMemo.get(key);
            if (r != null) return r;
        }
        CellRivers r = fineDrainage() && fineSource != null ? withStreams(ci, cj, true) : compute(ci, cj, true);
        if (deltas != null) {
            synchronized (beforeMemo) {
                CellRivers had = beforeMemo.put(key, r);
                keptBefore += vertices(r) - (had == null ? 0 : vertices(had));
                for (var it = beforeMemo.values().iterator(); keptBefore > MOST_KEPT / 4 && beforeMemo.size() > 1; it.remove()) keptBefore -= vertices(it.next());
            }
        }
        return r;
    }

    private float[] ring(int ci, int cj) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        synchronized (rings) {
            float[] r = rings.get(key);
            if (r != null) return r;
        }
        float[] r = lowfreq.get(ci * CL - 1, cj * CL - 1, ci * CL + CL + 1, cj * CL + CL + 1);
        synchronized (rings) {
            rings.put(key, r);
        }
        return r;
    }

    /** The finished elevation of a cell and {@link FineGround#PAD} pixels around it, or null without a source. */
    private FineGround fine(int ci, int cj) {
        if (fineSource == null) return null;
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        synchronized (fines) {
            FineGround f = fines.get(key);
            if (f != null) return f;
        }
        int n = HydroNetwork.CELL + 2 * FineGround.PAD;
        int i0 = ci * HydroNetwork.CELL - FineGround.PAD, j0 = cj * HydroNetwork.CELL - FineGround.PAD;
        FineGround f = new FineGround(fineSource.get(i0, j0, i0 + n, j0 + n), i0, j0, n);
        synchronized (fines) {
            fines.put(key, f);
        }
        return f;
    }

    /** The finished 30 m elevation over a cell and a margin around it. */
    static final class FineGround {
        /** Native pixels beyond the cell: the far end of a crossing's straight stretch, and more. */
        static final int PAD = 40;
        final float[] g;
        final int i0, j0, n;
        /** The first row and column, counted from where the cell's positions are ({@link #frame}). */
        final int fi, fj;

        FineGround(float[] g, int i0, int j0, int n) {
            this.g = g;
            this.i0 = i0;
            this.j0 = j0;
            this.fi = i0 - origin(Math.floorDiv(i0 + PAD, HydroNetwork.CELL));
            this.fj = j0 - origin(Math.floorDiv(j0 + PAD, HydroNetwork.CELL));
            this.n = n;
        }

        /** Bilinear elevation at native position (i, j); pixel centres lie at index + 0.5. */
        float at(float i, float j) {
            float y = Math.max(0f, Math.min(n - 1.001f, i - fi - 0.5f));
            float x = Math.max(0f, Math.min(n - 1.001f, j - fj - 0.5f));
            int y0 = (int) y, x0 = (int) x;
            float fy = y - y0, fx = x - x0;
            int p = y0 * n + x0;
            return (g[p] * (1 - fx) + g[p + 1] * fx) * (1 - fy) + (g[p + n] * (1 - fx) + g[p + n + 1] * fx) * fy;
        }

        /**
         * Elevation at native position (i, j) as the blocks get it: the Catmull-Rom bicubic
         * upsampling of the 30 m ground (pixel centres at index + 0.5), whose valley lines lie
         * between the pixels' centres, not on them.
         */
        float atCubic(float i, float j) {
            float y = Math.max(1f, Math.min(n - 2.001f, i - fi - 0.5f));
            float x = Math.max(1f, Math.min(n - 2.001f, j - fj - 0.5f));
            int y0 = (int) y, x0 = (int) x;
            float ty = y - y0, tx = x - x0;
            float sum = 0f;
            for (int a = -1; a <= 2; a++) {
                float wy = cubicW(ty, a);
                int p = (y0 + a) * n + x0;
                sum += wy * (cubicW(tx, -1) * g[p - 1] + cubicW(tx, 0) * g[p] + cubicW(tx, 1) * g[p + 1] + cubicW(tx, 2) * g[p + 2]);
            }
            return sum;
        }

        /** Catmull-Rom weight of the sample at offset k (-1..2) for a position t (0..1) past sample 0. */
        private static float cubicW(float t, int k) {
            float t2 = t * t, t3 = t2 * t;
            switch (k) {
                case -1: return 0.5f * (-t3 + 2f * t2 - t);
                case 0: return 0.5f * (3f * t3 - 5f * t2 + 2f);
                case 1: return 0.5f * (-3f * t3 + 4f * t2 + t);
                default: return 0.5f * (t3 - t2);
            }
        }

        /** The highest ground within {@code r} native pixels of (i, j): the centre and two rings of eight. */
        float maxAround(float i, float j, float r) {
            float m = at(i, j);
            for (int k = 0; k < 8; k++) {
                double a = k * Math.PI / 4;
                m = Math.max(m, at(i + r * (float) Math.cos(a), j + r * (float) Math.sin(a)));
                double b = a + Math.PI / 8;
                m = Math.max(m, at(i + 0.5f * r * (float) Math.cos(b), j + 0.5f * r * (float) Math.sin(b)));
            }
            return m;
        }

        /** The lowest ground within {@code r} native pixels of (i, j): the centre and up to two rings of eight. */
        float minAround(float i, float j, float r) {
            float m = at(i, j);
            if (r < 0.25f) return m;
            for (int k = 0; k < 8; k++) {
                double a = k * Math.PI / 4;
                m = Math.min(m, at(i + r * (float) Math.cos(a), j + r * (float) Math.sin(a)));
                if (r > 1.5f) {
                    double b = a + Math.PI / 8;
                    m = Math.min(m, at(i + 0.5f * r * (float) Math.cos(b), j + 0.5f * r * (float) Math.sin(b)));
                }
            }
            return m;
        }
    }

    /**
     * Standing water on the finished ground of a cell and its margin (terrain version 4): ground
     * below sea level, which the sea fills (the sea itself, and hollows below sea level inland),
     * and the water of the cell's lakes. Water that touches is one body.
     */
    static final class Water {
        final FineGround fg;
        /** Body of each pixel of {@link #fg}, counted from 1; 0 where the ground is dry. */
        final int[] body;
        /** Pixels of each body (index body - 1). */
        final int[] size;
        /** Water level of each body (m): its highest lake, or the sea. */
        final float[] level;

        Water(FineGround fg, List<Lake> lakes) {
            this.fg = fg;
            int n = fg.n, total = n * n;
            boolean[] wet = new boolean[total];
            float[] lv = new float[total];
            for (int p = 0; p < total; p++) wet[p] = fg.g[p] < 0f;
            for (Lake lk : lakes) {
                // where the carver lets a lake's water stand
                int y0 = Math.max(0, (int) Math.floor(lk.minI) - fg.fi), y1 = Math.min(n - 1, (int) Math.ceil(lk.maxI) - fg.fi);
                int x0 = Math.max(0, (int) Math.floor(lk.minJ) - fg.fj), x1 = Math.min(n - 1, (int) Math.ceil(lk.maxJ) - fg.fj);
                for (int y = y0; y <= y1; y++) {
                    for (int x = x0; x <= x1; x++) {
                        int p = y * n + x;
                        if (fg.g[p] >= lk.level || !lk.covers(fg.fi + y + 0.5f, fg.fj + x + 0.5f)) continue;
                        wet[p] = true;
                        lv[p] = Math.max(lv[p], lk.level);
                    }
                }
            }
            body = new int[total];
            List<Integer> sizes = new ArrayList<>();
            List<Float> levels = new ArrayList<>();
            int[] queue = new int[total];
            for (int p0 = 0; p0 < total; p0++) {
                if (!wet[p0] || body[p0] != 0) continue;
                int id = sizes.size() + 1, head = 0, tail = 0;
                float top = 0f;
                body[p0] = id;
                queue[tail++] = p0;
                while (head < tail) {
                    int p = queue[head++];
                    top = Math.max(top, lv[p]);
                    int y = p / n, x = p % n;
                    for (int d = 0; d < 4; d++) {
                        int yy = y + SIDE_DI[d], xx = x + SIDE_DJ[d];
                        if (yy < 0 || xx < 0 || yy >= n || xx >= n) continue;
                        int q = yy * n + xx;
                        if (!wet[q] || body[q] != 0) continue;
                        body[q] = id;
                        queue[tail++] = q;
                    }
                }
                sizes.add(tail);
                levels.add(top);
            }
            size = new int[sizes.size()];
            level = new float[sizes.size()];
            for (int k = 0; k < size.length; k++) {
                size[k] = sizes.get(k);
                level[k] = levels.get(k);
            }
        }

        /** The body at native position (i, j) if it has at least {@code minSize} pixels, else 0. */
        int at(float i, float j, int minSize) {
            int y = (int) Math.floor(i) - fg.fi, x = (int) Math.floor(j) - fg.fj;
            if (y < 0 || x < 0 || y >= fg.n || x >= fg.n) return 0;
            int b = body[y * fg.n + x];
            return b != 0 && size[b - 1] >= minSize ? b : 0;
        }
    }

    /** How far (m) a river's water stands below the ground under its channel: deeper for larger rivers. */
    static float incision(float q) {
        float w = HydroNetwork.width(q), river = Math.min(6f, 1.5f + 0.02f * w);
        return ExactPlaces.on() && w < BrookBeds.RIVER_M ? brookBank(w, river) : river;
    }

    /**
     * Metre worlds: a brook's water stands 0.4 to 1 m below its meadow, not 1.5 m as where a block is several metres high:
     * that would be a ditch. From 7 m of width to {@link BrookBeds#RIVER_M} it goes over to what rivers have.
     */
    private static float brookBank(float w, float river) {
        float bank = Math.min(1f, 0.35f + 0.1f * w);
        return bank + (river - bank) * smoothstep(Math.max(0f, (w - 7f) / (BrookBeds.RIVER_M - 7f)));
    }

    /** How much steeper than a valley's side the ground above a cut may stand. */
    public static final float STEEP = 1.2f;

    /**
     * Relief version 7: how high (m) over the water's edge the ground a river has not cut down may
     * stand {@code out} metres from it: at {@link #STEEP} times the slope of the valley's side
     * there, and steeper farther out (over some 30 m), so a bank is laid back and the mountain
     * above it left as it is.
     */
    public static float laidBack(float slope, float out, float hw) {
        float far = out / (30f + 0.1f * hw);
        return STEEP * slope * out * (1f + far * far);
    }

    /** The level a crossing beyond a ridge takes: where the river gets to, less the fall of its rapids. */
    static float gorgeLevel(float natural, float ground) {
        float drop = Math.max(4f, Math.min(24f, 0.08f * (ground - natural)));
        return Math.max(natural - drop, Math.min(natural, 1f));
    }

    /**
     * Terrain version 5: the deepest (m) a river of discharge q cuts below the ground under its
     * channel: its {@link #incision} plus an entrenchment of two to four bankfull depths
     * ({@link HydroNetwork#depth}). A bank two to four times as high as the channel is deep is a
     * deeply incised channel (Rosgen's bank height ratio counts over 1.5 as incised); the larger
     * figure is for steep reaches, as the power to cut down grows with discharge times slope
     * (stream power, E = K Q^m S^n), reaching it at a slope of 5%. That gives about 4 to 6 m for a
     * stream of 1 m^3/s, 19 to 35 m for a river of 100 m^3/s and 50 to 95 m for one of 1000 m^3/s.
     *
     * @param slope fall of the ground along the course (m per m)
     */
    static float maxCut(float q, float slope) {
        float steep = Math.max(0f, Math.min(1f, slope / 0.05f));
        return incision(q) + (2f + 2f * steep) * HydroNetwork.depth(q);
    }

    /**
     * Relief version 7: the level a course cutting on through the sills below a hollow it cannot
     * pond is held to there, so the hollow is left no deeper than a channel ({@link #LAKE_MIN_DEPTH}
     * over its lowest ground g). A hundredth of a metre under that: exactly at it, the depth
     * worked out again in floats ({@code level - g}) could come out a hair over the limit, the
     * hollow be found again every round, the course's levels never settle, and the tree be
     * taken for a ridge, its river ending in a lake and rising again beyond, gone over the
     * plain between.
     */
    static float shallowCap(float g) {
        return g + LAKE_MIN_DEPTH - 0.01f;
    }

    /** A priority flood's heap key: the elevation (ordered as a signed int) above the pixel. */
    static long floodKey(float z, int pixel) {
        int bits = Float.floatToIntBits(z);
        bits ^= (bits >> 31) & 0x7fffffff;
        return ((long) bits << 32) | pixel;
    }

    /** Adds a key to a binary min-heap of n keys; returns the new size. */
    static int heapPush(long[] heap, int n, long key) {
        int i = n;
        while (i > 0) {
            int up = (i - 1) >> 1;
            if (heap[up] <= key) break;
            heap[i] = heap[up];
            i = up;
        }
        heap[i] = key;
        return n + 1;
    }

    /** Removes the smallest key of a binary min-heap of n keys; returns the new size. */
    static int heapPop(long[] heap, int n) {
        long key = heap[--n];
        int i = 0;
        while (true) {
            int l = 2 * i + 1;
            if (l >= n) break;
            int s = l + 1 < n && heap[l + 1] < heap[l] ? l + 1 : l;
            if (heap[s] >= key) break;
            heap[i] = heap[s];
            i = s;
        }
        if (n > 0) heap[i] = key;
        return n;
    }

    // ------------------------------------------------------------------
    // Hydraulic geometry shared by the router and the carver
    // ------------------------------------------------------------------

    /**
     * Corridor depth class (samples) of a crossing carrying discharge q: the straight stretch
     * either side of a crossing reaches {@code band - 0.5} samples in, just past the channel and
     * banks, and the crossing keeps {@code band} samples from the cell's corners.
     */
    static int band(float q) {
        return Math.max(1, interiorMargin(q));
    }

    static float halfWidthM(float q) {
        return 0.5f * HydroNetwork.width(q);
    }

    /** How many times as wide a river of discharge q runs {@code left} metres before its mouth in the sea: an estuary funnels out over its last kilometres. */
    static float opening(float q, float left) {
        float u = Math.max(0f, 1f - left / openingLength(q));
        return 1f + 2f * u * u;
    }

    /**
     * How many times as wide a river that ends in the sea is at each vertex of its course for its {@link #opening}. A river is laid
     * cell by cell, and the cell above its mouth's knows nothing of the mouth: where the river came over the edge on the stretch where
     * it widens, it stood up to three times as wide there as on the other side, cut off straight, in high land with a wall. With
     * {@code behind} it is as wide at the edge as it comes over it (its first {@code detail} is 0 there) and widens from there, no
     * faster than an estuary does anywhere; the averaging of a river's width along it ({@code steadyWidth}) is in it then.
     */
    static float[] openings(float[] q, float[] along, float[] detail, int n, boolean behind) {
        float[] open = new float[n];
        for (int k = 0; k < n; k++) open[k] = opening(q[k], along[n - 1] - along[k]);
        if (!behind) return open;
        float[] o = new float[n];
        for (int k = 0, lo = 0, hi = 0; k < n; k++) {
            float sig = Math.max(60f, WIDTH_EASE * halfWidthM(q[k])), sum = 0f, of = 0f;
            while (along[k] - along[lo] > 2f * sig) lo++;
            while (hi + 1 < n && along[hi + 1] - along[k] <= 2f * sig) hi++;
            for (int u = Math.min(lo, k); u <= Math.max(hi, k); u++) {
                float x = (along[u] - along[k]) / sig, e = (float) Math.exp(-0.5f * x * x);
                sum += e * (float) Math.log(open[u]);
                of += e;
            }
            o[k] = (float) Math.exp(sum / of);
            if (detail[0] <= 0f) o[k] = Math.min(o[k], 1f + 4f * (along[k] - along[0]) / openingLength(q[k]));
        }
        return o;
    }

    /** The stretch (m) before its mouth over which a river of discharge q widens. */
    private static float openingLength(float q) {
        return Math.max(1000f, 8f * 2f * halfWidthM(q));
    }

    static float bankM(float hw) {
        return Math.max(40f, Math.min(250f, 2f * hw + 40f));
    }

    /**
     * Rows of samples by the cell's edges a river's centre line keeps out of: enough for its
     * channel and banks (a sample's centre lies half a sample in from its edge).
     */
    static int interiorMargin(float q) {
        float hw = halfWidthM(q);
        float reach = hw + bankM(hw) + 20f;
        return Math.max(0, Math.min(4, (int) Math.ceil(reach / SAMPLE_M - 0.5f)));
    }

    // ------------------------------------------------------------------
    // Flows through the cell
    // ------------------------------------------------------------------

    /** One orthogonal step of a flow between two cells, local offsets in -1..1 relative to the cell. */
    private record Step(int fa, int fb, int ta, int tb, float q) {
    }

    /** Gorges one behind the other that {@link #comesAt} follows a river up through. */
    private static final int GORGES_ON = 3;

    /**
     * The level (m) on the finished ground at which the river that leaves cell (ci, cj) by {@code side} through a gorge comes into that
     * cell: the lowest of its crossings there. The low-frequency ground decides on such a gorge, and how deep it is; on the finished
     * ground the edge it leaves by may still lie higher than where it came in. The river cannot stand higher there than it came: the cell
     * it goes on into starts it at the same level, and does not have to work out this one's rivers to know it. Of the finished ground it
     * takes the strip along the edge the river comes in by.
     */
    private float comesAt(int ci, int cj, int side, int gorges) {
        ExitInfo x = exitInfo(ci, cj);
        if (gorges == GORGES_ON && !Float.isNaN(x.comes[side])) return x.comes[side];
        float low = Float.MAX_VALUE;
        for (int k = 0; k < 4; k++) {
            if ((x.from[side] >> k & 1) == 0) continue;
            int ni = ci + SIDE_DI[k], nj = cj + SIDE_DJ[k];
            Crossing u = exitInfo(ni, nj).out[OPPOSITE[k]];
            if (u == null) continue;   // (it was turned elsewhere)
            Crossing[] in = new Crossing[4], out = new Crossing[4];
            in[k] = copyOf(u, k, false);
            if (x.out[k] != null) out[k] = copyOf(x.out[k], k, true);
            int cells = HydroNetwork.CELL, line = k == 0 ? ci * cells : k == 1 ? (ci + 1) * cells : k == 2 ? cj * cells : (cj + 1) * cells;
            int i0 = k <= 1 ? line - BAND_PX : ci * cells, j0 = k <= 1 ? cj * cells : line - BAND_PX;
            int rows = k <= 1 ? 2 * BAND_PX : cells, cols = k <= 1 ? cells : 2 * BAND_PX;
            fineCrossings(fineSource.get(i0, j0, i0 + rows, j0 + cols), i0, j0, cols, ci, cj, in, out);
            if (!in[k].fine) continue;
            float level = in[k].flevel;
            if (in[k].gorge() && gorges > 0) level = Math.min(level, comesAt(ni, nj, OPPOSITE[k], gorges - 1));
            low = Math.min(low, level);
        }
        if (gorges == GORGES_ON) x.comes[side] = low;
        return low;
    }

    /** An edge of the cell with a flow direction across it. */
    private static final class Crossing {
        final int side;     // 0 top, 1 bottom, 2 left, 3 right
        final boolean out;  // leaves the cell
        float q;            // total discharge across
        int k;              // sample index along the edge
        float ground;       // ground at the crossing (m)
        float level;        // water level (m): the ground, or lower where a gorge cuts through
        boolean turned;     // opened by the cell for a river a ridge turned from the network's way
        boolean fine;       // relief version 7: placed on the finished ground (fk, flevel hold)
        float fk;           // relief version 7: position along the edge (local samples, fractional)
        float flevel;       // relief version 7: water level at the crossing on the finished ground (m)
        int k0;             // relief version 7: the sample index along the edge before it moved to fk

        Crossing(int side, boolean out) {
            this.side = side;
            this.out = out;
        }

        /** Whether the river leaves here through a gorge, lower than the low-frequency ground. */
        boolean gorge() {
            return level < ground - 0.01f;
        }
    }

    /** Neighbour across each side, and the side it sees this cell on. */
    private static final int[] SIDE_DI = {-1, 1, 0, 0}, SIDE_DJ = {0, 0, -1, 1}, OPPOSITE = {1, 0, 3, 2};

    private static int sideOf(int a, int b) {
        if (a == -1) return 0;
        if (a == 1) return 1;
        if (b == -1) return 2;
        return 3;
    }

    private HydroNetwork.Cell at(HydroNetwork.Cell[] h, int a, int b) {
        return h[(a + 1) * 3 + (b + 1)];
    }

    /**
     * The orthogonal neighbour a diagonal flow from (a, b) in direction (da, db) passes through:
     * the lower of the two cells beside the corner, avoiding one that would send water back.
     */
    private int[] via(HydroNetwork.Cell[] h, int a, int b, int da, int db) {
        int[][] cand = {{a + da, b}, {a, b + db}};
        HydroNetwork.Cell r = at(h, a + da, b + db);
        float bestS = Float.MAX_VALUE;
        int best = 0;
        for (int k = 0; k < 2; k++) {
            HydroNetwork.Cell m = at(h, cand[k][0], cand[k][1]);
            float s = m.level();
            if (m.dir() >= 0 && m.receiverI() == m.ci() - cand[k][0] + a && m.receiverJ() == m.cj() - cand[k][1] + b) {
                s += 1e6f;   // m drains into c: crossing back would loop
            }
            if (r.dir() >= 0 && r.receiverI() == m.ci() && r.receiverJ() == m.cj()) s += 1e6f;
            if (s < bestS || (s == bestS && hash01(m.ci(), wc(m.cj(), 1), 7) < 0.5f)) {
                bestS = s;
                best = k;
            }
        }
        return cand[best];
    }

    /** Where a cell's rivers leave it, as its neighbours see them. */
    static final class ExitInfo {
        /** Crossings leaving the cell, by side (null where none). */
        final Crossing[] out = new Crossing[4];
        /** Side a river leaves by, for each side the drainage network sends it out of. */
        final int[] route = {0, 1, 2, 3};
        /** The sides the river that leaves by each side comes in by (one bit each), as decided. */
        final int[] from = new int[4];
        /** What {@link RiverRouter#comesAt} found for each side, or NaN. */
        final float[] comes = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
    }

    private static final ExitInfo NO_EXITS = new ExitInfo();

    /**
     * Whether water in cell {@code x} may leave towards neighbour {@code n} instead of where the
     * network sends it, when a ridge bars that way: into the sea, or into another river whose way
     * down never comes back through {@code x}.
     */
    private boolean canTurn(HydroNetwork.Cell x, HydroNetwork.Cell n) {
        if (!x.isRiver() || x.is(HydroNetwork.SEA)) return false;
        if (n.is(HydroNetwork.SEA)) return true;
        if (n.dir() < 0) return false;
        if (!n.isRiver()) {
            // a side valley without a river of its own carries the water down to the river (or
            // sea) it drains into; lower than x, so water turned this way never comes round again
            if (!carrier(n) || n.level() >= x.level() - 0.01f) return false;
            n = hydro.cell(n.receiverI(), n.receiverJ());
            if (n.ci() == x.ci() && n.cj() == x.cj()) return false;
            if (n.is(HydroNetwork.SEA)) return true;
        }
        // follow n's river down until it is lower than x (it can then never reach x)
        HydroNetwork.Cell c = n;
        for (int step = 0; step < 256; step++) {
            if (c.ci() == x.ci() && c.cj() == x.cj()) return false;
            if (c.dir() < 0 || c.is(HydroNetwork.SEA) || c.level() < x.level() - 0.01f) return true;
            c = hydro.cell(c.receiverI(), c.receiverJ());
        }
        return false;
    }

    /** A land cell without a river that drains straight into a river or the sea. */
    private boolean carrier(HydroNetwork.Cell n) {
        if (n.isRiver() || n.is(HydroNetwork.SEA) || n.dir() < 0) return false;
        if (HydroNetwork.DI[n.dir()] != 0 && HydroNetwork.DJ[n.dir()] != 0) return false;
        HydroNetwork.Cell r = hydro.cell(n.receiverI(), n.receiverJ());
        return r.is(HydroNetwork.SEA) || r.isRiver();
    }

    /** Of two rivers turned towards each other across the edge between x and n, whether x's goes on. */
    private boolean turnWins(HydroNetwork.Cell x, HydroNetwork.Cell n) {
        if (x.level() != n.level()) return x.level() > n.level();
        return x.ci() != n.ci() ? x.ci() < n.ci() : x.cj() < n.cj();
    }

    /** The exits a cell decides on from its own ground and the flows the network sends into it. */
    private ExitInfo exitInfo(int ci, int cj) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        synchronized (exitMemo) {
            ExitInfo r = exitMemo.get(key);
            if (r != null) return r;
        }
        ExitInfo r = compute(ci, cj, false).info;
        synchronized (exitMemo) {
            exitMemo.put(key, r);
        }
        return r;
    }

    private static Crossing copyOf(Crossing o, int side, boolean out) {
        Crossing c = new Crossing(side, out);
        c.q = o.q;
        c.k = o.k;
        c.ground = o.ground;
        c.level = o.level;
        c.turned = o.turned;
        c.fine = o.fine;
        c.fk = o.fk;
        c.flevel = o.flevel;
        c.k0 = o.k0;
        return c;
    }

    /**
     * The rivers of a cell. Deciding ({@code fin} false), the cell takes the flows the drainage
     * network sends in and works out where each leaves: where the network says if the water can
     * get there, else over the lowest edge into a lower valley beside, else through a low ridge
     * in a gorge, else into a lake (the river beyond rising again from springs). The final cell
     * keeps those exits and takes its entries from what its neighbours decided.
     */
    /** Runs r once every tree of the cell has filled its lakes (version 4's pending emits), or now where there are none. */
    private static void later(Grid grid, Runnable r) {
        if (grid.pending != null) grid.pending.add(r);
        else r.run();
    }

    /**
     * Relief version 7: lays a cell's rivers once every tree has filled its lakes (its pending
     * emits, in order). Where a tree laid as before (over a ridge) brings lakes of the
     * low-frequency routing that trees laid down the finished ground before it did not know of,
     * those trees (and everything else not laid as before) are laid again with those lakes known;
     * each tree laid as before keeps what it laid.
     */
    private static void emitTwice(Grid grid, List<Reach> reaches, List<Lake> lakes) {
        int m = grid.pending.size(), r0 = reaches.size(), l0 = lakes.size();
        int onFloors = grid.onFloors, gorgeTrees = grid.gorgeTrees, ponds = grid.ponds;
        int[] ra = new int[m + 1], la = new int[m + 1];
        boolean[] before = new boolean[m];
        boolean redo = false, others = false;
        for (int k = 0; k < m; k++) {
            ra[k] = reaches.size();
            la[k] = lakes.size();
            Runnable r = grid.pending.get(k);
            r.run();
            Tree t = r instanceof Tree.Emit e ? e.tree() : null;
            before[k] = t != null && t.fellBack;
            if (before[k] && others && t.coarseLakes != null && !t.coarseLakes.isEmpty()) redo = true;
            if (!before[k]) others = true;
        }
        ra[m] = reaches.size();
        la[m] = lakes.size();
        if (!redo) return;
        List<Reach> keepR = new ArrayList<>(reaches.subList(0, r0));
        List<Lake> keepL = new ArrayList<>(lakes.subList(0, l0));
        for (int k = 0; k < m; k++) {
            if (!before[k]) continue;
            keepR.addAll(reaches.subList(ra[k], ra[k + 1]));
            keepL.addAll(lakes.subList(la[k], la[k + 1]));
        }
        reaches.clear();
        reaches.addAll(keepR);
        lakes.clear();
        lakes.addAll(keepL);
        grid.water = null;
        grid.openBody = null;
        grid.onFloors = onFloors;
        grid.gorgeTrees = gorgeTrees;
        grid.ponds = ponds;
        grid.hills.append(" [laid again]");
        for (int k = 0; k < m; k++) if (!before[k]) grid.pending.get(k).run();
    }

    private CellRivers compute(int ci, int cj, boolean fin) {
        boolean v4 = WorldTerrain.riverHierarchy();
        HydroNetwork.Cell[] h = new HydroNetwork.Cell[9];
        for (int a = -1; a <= 1; a++)
            for (int b = -1; b <= 1; b++)
                h[(a + 1) * 3 + (b + 1)] = hydro.cell(ci + a, cj + b);
        HydroNetwork.Cell self = at(h, 0, 0);

        // every orthogonal step of every river flow among the 3x3 cells
        List<Step> steps = new ArrayList<>();
        // through flows: the step into this cell paired with the step out of it
        List<Step[]> through = new ArrayList<>();
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                HydroNetwork.Cell c = at(h, a, b);
                if (!c.isRiver() || c.dir() < 0) continue;
                int da = HydroNetwork.DI[c.dir()], db = HydroNetwork.DJ[c.dir()];
                int ra = a + da, rb = b + db;
                if (Math.abs(ra) > 1 || Math.abs(rb) > 1) continue;
                float q = c.discharge();
                if (da == 0 || db == 0) {
                    steps.add(new Step(a, b, ra, rb, q));
                } else {
                    int[] m = via(h, a, b, da, db);
                    Step s1 = new Step(a, b, m[0], m[1], q);
                    steps.add(s1);
                    if (!at(h, m[0], m[1]).is(HydroNetwork.SEA)) {
                        Step s2 = new Step(m[0], m[1], ra, rb, q);
                        steps.add(s2);
                        if (m[0] == 0 && m[1] == 0) through.add(new Step[]{s1, s2});
                    }
                }
            }
        }

        // crossings the network puts on this cell's four edges
        Crossing[] in = new Crossing[4], out = new Crossing[4];
        for (Step s : steps) {
            if (s.fa == 0 && s.fb == 0) {
                int side = sideOf(s.ta, s.tb);
                if (out[side] == null) out[side] = new Crossing(side, true);
                out[side].q += s.q;
            } else if (s.ta == 0 && s.tb == 0) {
                int side = sideOf(s.fa, s.fb);
                if (in[side] == null) in[side] = new Crossing(side, false);
                in[side].q += s.q;
            }
        }
        boolean[] clean = new boolean[4];
        for (int k = 0; k < 4; k++) clean[k] = in[k] == null && out[k] == null;
        // neighbours that may turn their river into this cell across an edge without network flow
        boolean[] mayTurnIn = new boolean[4];
        for (int k = 0; k < 4; k++) {
            HydroNetwork.Cell m = at(h, SIDE_DI[k], SIDE_DJ[k]);
            mayTurnIn[k] = clean[k] && (canTurn(m, self) || (fin && carrier(m)
                    && m.receiverI() == ci && m.receiverJ() == cj));
        }
        boolean carrying = !fin && carrier(self);

        boolean any = false;
        for (int k = 0; k < 4; k++) any |= in[k] != null || out[k] != null || (fin && mayTurnIn[k]);
        boolean source = self.isRiver() && !self.is(HydroNetwork.SEA);
        if (carrying) return carrierExits(ci, cj, h, self, clean);
        if (!any && !source) return new CellRivers(ci, cj, List.of(), List.of(), 0f, NO_EXITS);

        // the exits this cell decided on, and the water its neighbours send in
        ExitInfo own = fin ? exitInfo(ci, cj) : new ExitInfo();
        Crossing[] up = new Crossing[4];
        boolean[] turnedIn = new boolean[4], cancelled = new boolean[4];
        if (fin) {
            boolean anyIn = false;
            for (int k = 0; k < 4; k++) {
                if (in[k] == null && !mayTurnIn[k]) continue;
                Crossing o = exitInfo(ci + SIDE_DI[k], cj + SIDE_DJ[k]).out[OPPOSITE[k]];
                if (o != null) {
                    up[k] = o;
                    turnedIn[k] = in[k] == null;
                    anyIn = true;
                }
            }
            // two rivers turned towards each other across one edge: the one turned down into the
            // lower cell goes on, the other ends in a lake here
            for (int k = 0; k < 4; k++) {
                if (up[k] == null || !up[k].turned || own.out[k] == null || !own.out[k].turned) continue;
                if (turnWins(self, at(h, SIDE_DI[k], SIDE_DJ[k]))) {
                    up[k] = null;
                    turnedIn[k] = false;
                } else {
                    cancelled[k] = true;
                }
            }
            boolean anyOut = false;
            for (int k = 0; k < 4; k++) anyOut |= own.out[k] != null;
            if (!anyIn && !anyOut) return new CellRivers(ci, cj, List.of(), List.of(), 0f, NO_EXITS);
        }

        int ownExit = -1;   // side, or -1 for none
        boolean ownSea = self.is(HydroNetwork.SEA);
        if (!ownSea && (self.isRiver() || carrier(self)) && self.dir() >= 0) {
            int da = HydroNetwork.DI[self.dir()], db = HydroNetwork.DJ[self.dir()];
            if (da == 0 || db == 0) ownExit = sideOf(da, db);
            else {
                int[] m = via(h, 0, 0, da, db);
                ownExit = sideOf(m[0], m[1]);
            }
        }

        // how far from the edges the rivers keep: room for the largest one's channel and banks
        float qMax = source ? self.discharge() : 0f;
        for (int k = 0; k < 4; k++) {
            if (in[k] != null) qMax = Math.max(qMax, in[k].q);
            if (out[k] != null) qMax = Math.max(qMax, out[k].q);
            if (mayTurnIn[k]) qMax = Math.max(qMax, at(h, SIDE_DI[k], SIDE_DJ[k]).discharge());
            if (up[k] != null) qMax = Math.max(qMax, up[k].q);
        }

        float[] g = ring(ci, cj);
        for (int side = 0; side < 4; side++) placeCrossings(ci, cj, g, side, in[side], out[side]);
        Grid grid = new Grid(g, interiorMargin(qMax), ci, cj);
        if (fin && WorldTerrain.naturalRivers()) grid.fine = fine(ci, cj);
        if (v4 && grid.fine != null) {
            grid.pending = new ArrayList<>();
            for (HydroNetwork.Cell c : h) grid.coast |= c.is(HydroNetwork.SEA);
        }

        // the trees each entry feeds: the cell's own (water ending here) and those of through flows
        boolean[] ownSide = new boolean[4];
        boolean ownInflow = false;
        for (Step s : steps) {
            if (!(s.ta == 0 && s.tb == 0) || (s.fa == 0 && s.fb == 0)) continue;
            boolean isThrough = false;
            for (Step[] t : through) isThrough |= t[0] == s;
            if (!isThrough) {
                ownSide[sideOf(s.fa, s.fb)] = true;
                ownInflow = true;
            }
        }
        if (fin) {
            // entries as the neighbours let them go; a river turned elsewhere does not come in
            for (int k = 0; k < 4; k++) {
                in[k] = up[k] != null ? copyOf(up[k], k, false) : null;
                if (turnedIn[k]) ownSide[k] = true;
                out[k] = own.out[k] != null && !cancelled[k] ? copyOf(own.out[k], k, true) : null;
            }
            // (relief version 7) every crossing at the lowest pass of the finished ground across its edge
            if (fineDrainage() && grid.fine != null) {
                fineCrossings(grid.fine, ci, cj, in, out);
                if (WorldBrooks.steepWater()) for (int k = 0; k < 4; k++) {
                    if (in[k] != null && in[k].gorge()) in[k].flevel = Math.min(in[k].flevel, comesAt(ci + SIDE_DI[k], cj + SIDE_DJ[k], OPPOSITE[k], GORGES_ON));
                    if (out[k] != null && out[k].gorge()) out[k].flevel = Math.min(out[k].flevel, comesAt(ci, cj, k, GORGES_ON));
                }
            }
        }
        Map<Integer, List<Crossing>> feeds = new LinkedHashMap<>();
        for (int side = 0; side < 4; side++)
            if (ownSide[side] && in[side] != null) feeds.computeIfAbsent(ownExit, x -> new ArrayList<>()).add(in[side]);
        for (Step[] t : through) {
            int si = sideOf(t[0].fa, t[0].fb), so = sideOf(t[1].ta, t[1].tb);
            List<Crossing> l = feeds.computeIfAbsent(so, x -> new ArrayList<>());
            if (in[si] != null && !l.contains(in[si])) l.add(in[si]);
        }
        if (source && !ownInflow) feeds.computeIfAbsent(ownExit, x -> new ArrayList<>());
        if (fin && v4 && ownExit >= 0 && !feeds.containsKey(ownExit)) {
            // every exit this cell decided keeps its river: where the river coming in was turned
            // away by a neighbour, a spring feeds the exit
            int fe = own.route[ownExit];
            if (fe >= 0 && out[fe] != null && !cancelled[fe]) feeds.put(ownExit, new ArrayList<>());
        }

        StringBuilder notes = new StringBuilder();
        List<Reach> reaches = new ArrayList<>();
        List<Lake> lakes = new ArrayList<>();
        if (grid.pending != null) grid.lakes = lakes;
        float pondRise = 0f;
        int gorges = 0, turns = 0;
        ExitInfo info = fin ? own : new ExitInfo();
        Crossing[] turned = new Crossing[4];   // exits this cell opened for turned rivers

        for (Map.Entry<Integer, List<Crossing>> f : feeds.entrySet()) {
            int exit = f.getKey();
            List<Crossing> entries = f.getValue();
            int finalExit = exit >= 0 && fin ? own.route[exit] : exit;
            boolean lost = finalExit >= 0 && cancelled[finalExit];
            if (lost) {
                notes.append(String.format(" [turn %d -> %d lost: lake]", exit, finalExit));
                finalExit = -1;
            }
            Crossing ex = finalExit >= 0 ? out[finalExit] : null;
            if (finalExit >= 0 && ex == null) {
                // an exit without a step: before version 4 the river was dropped at the cell's
                // edge; since, it ends in this cell (in the sea, or a lake)
                if (!v4 || entries.isEmpty()) continue;
                finalExit = -1;
            }
            boolean toCoast = v4 && ex != null && ex.level < 0f && grid.fineSea();
            if (toCoast) {
                // the network sends the river over the cell's edge into the sea, but the real coast
                // lies in this cell: the river ends where its course first meets the sea here, with
                // its mouth there, not in a trench run out to a crossing offshore
                notes.append(String.format(" [mouth at the coast: exit %d at %.0f offshore]", finalExit, ex.level));
                finalExit = -1;
                ex = null;
            }
            int mode = finalExit >= 0 ? Tree.EDGE : ((ownSea || toCoast) && !lost ? Tree.SEA : Tree.SINK);
            float qOut = ex != null ? ex.q : 0f;
            if (mode != Tree.EDGE) {
                for (Crossing e : entries) qOut += e.q;
                if (mode == Tree.SINK) qOut *= 0.5f;
            }
            // a river rising here, or water the network sends this way that a neighbour turned elsewhere
            float srcQ = 0f;
            if (entries.isEmpty()) srcQ = exit == ownExit && source ? self.discharge() : (ex != null ? ex.q : 0f);
            if (entries.isEmpty() && srcQ <= 0f) continue;
            boolean headwater = entries.isEmpty() && exit == ownExit && source;
            Tree tree = tree(grid, entries, ex, mode, qOut, srcQ, headwater);
            if (fin) {
                // an exit taken lower than the ground there runs through a gorge
                tree.gorge = ex != null && ex.level < ex.ground - 0.01f;
                if (tree.gorge) {
                    gorges++;
                    notes.append(String.format(" [gorge: exit %.0f at %.0f]", ex.ground, ex.level));
                }
                if (finalExit != exit) {
                    turns++;
                    notes.append(String.format(" [turned %d -> %d]", exit, finalExit));
                }
            } else if (mode == Tree.EDGE && tree.badness() > POND_MAX) {
                // a ridge bars the way the network sends this river: find the best way out
                float bestPond = tree.badness();
                Crossing best = ex;
                for (int k = 0; k < 4; k++) {
                    if (!clean[k] || !canTurn(self, at(h, SIDE_DI[k], SIDE_DJ[k]))) continue;
                    Crossing c = turned[k];
                    if (c == null) {
                        c = new Crossing(k, true);
                        c.turned = true;
                        c.q = ex.q;
                        boolean horizontal = k <= 1;
                        int ea = horizontal ? ci + (k == 1 ? 1 : 0) : ci;
                        int eb = horizontal ? cj : cj + (k == 3 ? 1 : 0);
                        c.k = bestK(g, k, ea, eb, horizontal, -100, band(c.q));
                        c.ground = c.level = edgeGround(g, k, c.k);
                    }
                    float p = tree(grid, entries, c, mode, c.q, srcQ, headwater).badness();
                    if (p < bestPond - 0.5f) {
                        bestPond = p;
                        best = c;
                    }
                }
                if (best != ex) {
                    Tree probe = tree(grid, entries, best, mode, best.q, srcQ, headwater);
                    if (bestPond <= POND_MAX || (bestPond < BLOCKED && best.ground - gorgeNatural(probe) <= GORGE_MAX_CUT)) {
                        // over the lowest edge into the valley beside
                        if (turned[best.side] == best) best.q += ex.q;   // joins another turned river
                        else turned[best.side] = best;
                        out[exit] = null;
                        out[best.side] = best;
                        info.route[exit] = best.side;
                        ex = best;
                        qOut = ex.q;
                        tree = tree(grid, entries, ex, mode, qOut, srcQ, headwater);
                        turns++;
                        notes.append(String.format(" [turned %d -> %d, pond %.0f]", exit, best.side, bestPond));
                    }
                }
                if (tree.badness() > POND_MAX) {
                    // still barred: a low ridge is cut through in a gorge with rapids
                    Tree probe = tree(grid, entries, ex, mode, qOut, srcQ, headwater);
                    if (ex.ground - gorgeNatural(probe) <= GORGE_MAX_CUT) {
                        float keep = ex.level;
                        Tree g2 = tree(grid, entries, ex, mode, qOut, srcQ, headwater);
                        g2.gorge = true;
                        g2.setExit = true;
                        g2.route();
                        if (!g2.blocked) {
                            tree = g2;
                            gorges++;
                            notes.append(String.format(" [gorge: exit %.0f -> %.0f]", ex.ground, ex.level));
                        } else {
                            ex.level = keep;
                        }
                    }
                }
            }
            if (!fin && ex != null) for (Crossing e : entries) info.from[ex.side] |= 1 << e.side;
            // side streams only where one river system has the cell, so none crosses another's
            boolean single = feeds.size() == 1;
            tree.streams = single;
            float pond = tree.build(reaches, lakes);
            if (pond == Float.POSITIVE_INFINITY && ex != null && v4 && fin) {
                // version 4: rather than end in a lake and rise again beyond the ridge, the river
                // cuts its way through it in a gorge, down the lowest ground
                Tree cut = tree(grid, entries, ex, mode, qOut, srcQ, headwater);
                cut.plain = true;
                cut.gorge = true;
                cut.gap = true;
                cut.streams = single;
                float[] fit = cut.gapFit();
                if (fit[0] <= GAP_MAX_POND && fit[1] <= GAP_MAX_CUT) {
                    pond = cut.build(reaches, lakes);
                    if (pond != Float.POSITIVE_INFINITY) notes.append(String.format(" [cut through: pond %.0f, cut %.0f]", fit[0], fit[1]));
                } else {
                    // a hollow too deep to cross, or a ridge too high to cut: as before
                    notes.append(String.format(" [no gap: pond %.0f, cut %.0f]", fit[0], fit[1]));
                }
            }
            if (pond == Float.POSITIVE_INFINITY && ex == null) {
                // to the sea or a closed basin: the water just runs down the lowest ground
                Tree plain = tree(grid, entries, null, mode, qOut, srcQ, headwater);
                plain.plain = true;
                plain.streams = single;
                pond = plain.build(reaches, lakes);
                notes.append(" [no lakes]");
            }
            if (pond == Float.POSITIVE_INFINITY) {
                // no way out but over a high ridge: the river ends in a lake in this basin, and the one
                // below rises again in the valley that drains to the crossing
                float qSink = 0f;
                for (Crossing e : entries) qSink += e.q;
                // (relief version 7: the exit the rivers coming in may reach on the finished ground
                // after all, while the spring below has not been laid to it, and whether they did)
                Crossing[] exitFor = {null};
                boolean[] metExit = {false};
                if (!entries.isEmpty()) {
                    Tree sink = new Tree(grid, entries, null, Tree.SINK, qSink * 0.5f, 0f);
                    if (sink.build(reaches, lakes) == Float.POSITIVE_INFINITY && fineDrainage() && grid.fine != null) {
                        // (relief version 7: where the low-frequency ground offers them no basin
                        // either, the rivers coming in run down the finished ground into the hollow
                        // each meets, and end in a lake there, or leave by the exit where that is
                        // where the ground takes them)
                        later(grid, () -> notes.append(String.format(" [basin: %s]", sink.basinOnFloor(lakes, reaches, exitFor[0], metExit))));
                    }
                }
                // (since version 4 it rises small, from springs below the ridge, and gathers its
                // water on the way, rather than starting at full width)
                Tree spring = new Tree(grid, List.of(), ex, Tree.EDGE, ex.q, v4 ? Math.min(ex.q, 8f) : ex.q);
                spring.springRange = new float[]{2.5f, 7f};
                spring.headwater = true;   // at the head of a valley draining to the exit, if there is one
                spring.gorge = ex.level < ex.ground - 0.01f;
                boolean sprung = spring.build(reaches, lakes) != Float.POSITIVE_INFINITY;
                if (!sprung && ex.fine && ex.k != ex.k0) {
                    // (relief version 7: where the low-frequency ground offers the spring no way to
                    // the pass the crossing moved to, it is routed to where the crossing lay before;
                    // it is laid down the finished ground to the pass all the same)
                    Crossing ex0 = copyOf(ex, ex.side, ex.out);
                    ex0.k = ex.k0;
                    Tree again = new Tree(grid, List.of(), ex0, Tree.EDGE, ex.q, v4 ? Math.min(ex.q, 8f) : ex.q);
                    again.springRange = spring.springRange;
                    again.headwater = true;
                    again.gorge = spring.gorge;
                    sprung = again.build(reaches, lakes) != Float.POSITIVE_INFINITY;
                }
                if (!sprung && fineDrainage() && grid.fine != null) {
                    // (relief version 7: still no way: it rises at the head of the valley that
                    // drains to the exit on the finished ground, and runs down it, unless the rivers
                    // coming in were laid down to the exit already)
                    exitFor[0] = ex;
                    later(grid, () -> {
                        if (metExit[0]) {
                            notes.append(" [spring on floor: met by the basin]");
                            return;
                        }
                        String why = spring.springOnFloor(lakes, reaches);
                        notes.append(" [spring on floor").append(why == null ? "" : ": " + why).append("]");
                    });
                }
                notes.append(" [ridge -> lake: ").append(tree.why).append("]");
                pond = 0f;
            }
            pondRise = Math.max(pondRise, pond);
            notes.append(String.format(" tree exit=%d mode=%d qOut=%.0f src=%.0f exitLvl=%s |", finalExit, mode, qOut, srcQ,
                    ex != null ? String.format("%.0f@k%d", ex.level, ex.k) : "-"));
            for (Crossing e : entries) notes.append(String.format(" in side %d k%d lvl %.0f q %.0f;", e.side, e.k, e.level, e.q));
        }
        // (version 4) the rivers on the finished ground, now that every lake of the cell is known
        if (grid.pending != null) {
            if (fineDrainage() && grid.fine != null) emitTwice(grid, reaches, lakes);
            else for (Runnable r : grid.pending) r.run();
        }
        if (fin && fineDrainage() && grid.fine != null) {
            // bends as wide as the channel can turn on, now that its width is known
            int opened = BendShaper.open(reaches, in(ci), in(cj));
            if (opened > 0) notes.append(" [bends opened ").append(opened).append("]");
            // their water graded along the course they now have
            float raised = LongProfile.apply(reaches, lakes, grid.fine);
            if (raised > 0f) notes.append(String.format(" [graded, raised %.1f]", raised));
            int shores = EndLake.shape(reaches, grid.fine, ci, cj);
            if (shores > 0) notes.append(" [end lakes ").append(shores).append("]");
            int outlets = lagoonOutlets(grid, reaches);
            if (outlets > 0) notes.append(" [lagoon outlets ").append(outlets).append("]");
        }
        if (!fin) for (int k = 0; k < 4; k++) info.out[k] = out[k];
        if (grid.hills.length() > 0) notes.append(" [hills:").append(grid.hills).append("]");
        if (grid.onFloors + grid.fallbacks + grid.ridges > 0) notes.append(String.format(" [v7 floor %d v6 %d gorge %d ponds %d ridges %d perched %d filled %d]", grid.onFloors, grid.fallbacks, grid.gorgeTrees, grid.ponds, grid.ridges, grid.perched, grid.filled));
        CellRivers res = new CellRivers(ci, cj, reaches, lakes, pondRise, info);
        res.gorges = gorges;
        res.turns = turns;
        res.notes.append(String.format("self river=%b sea=%b dir=%d q=%.0f lvl=%.0f p5=%.0f", self.isRiver(),
                self.is(HydroNetwork.SEA), self.dir(), self.discharge(), self.level(), self.p5())).append(notes);
        return res;
    }

    /**
     * Relief version 7: large rivers ({@link #DELTA_MIN_Q}) that end in a lagoon the land shuts off from the sea on all
     * sides hold an outlet open from it to the sea ({@link LagoonOutlet}): a reach of its own at sea level, as wide as a
     * river with all their water is, that brings it out to the sea. A mouth that keeps its older form ({@link Deltas#old})
     * gets none.
     *
     * @return how many outlets were added to {@code reaches}
     */
    int lagoonOutlets(Grid grid, List<Reach> reaches) {
        if (deltas == null || !grid.coast) return 0;
        FineGround fg = grid.fine;
        List<Reach> ends = new ArrayList<>();
        for (Reach r : reaches) {
            if (!r.mouth || r.kind == OXBOW || r.discharge == null || r.discharge[r.n - 1] < DELTA_MIN_Q) continue;
            boolean goesOn = false;
            for (Reach o : reaches) goesOn |= o != r && o.mouth && Math.hypot(o.i[0] - r.i[r.n - 1], o.j[0] - r.j[r.n - 1]) < 0.01;
            if (!goesOn) ends.add(r);
        }
        if (ends.isEmpty()) return 0;
        // (looked at first on the cell's own ground: hardly ever is there another water beyond a low strip)
        LagoonOutlet.Waters near = new LagoonOutlet.Waters(fg.g, fg.n), all = null;
        int cells = HydroNetwork.CELL, wide = LagoonOutlet.WIDE, made = 0;
        boolean[] served = null;
        for (Reach r : ends) {
            float hw = halfWidthM(r.discharge[r.n - 1]), i = r.i[r.n - 1], j = r.j[r.n - 1];
            // the channel and its banks stay inside the cell (as {@link Tree.Poly#room})
            int pad = (int) Math.ceil((hw + bankM(hw)) / RES) + 2, from = near.at((int) Math.floor(i) - fg.fi, (int) Math.floor(j) - fg.fj);
            if (from < 0 || near.way(from, 0, FineGround.PAD + pad, FineGround.PAD + cells - 1 - pad) == null) continue;
            if (all == null) {
                int i0 = grid.ci * cells - wide, j0 = grid.cj * cells - wide, n = cells + 2 * wide;
                all = new LagoonOutlet.Waters(fineSource.get(i0, j0, i0 + n, j0 + n), n);
                served = new boolean[all.size.length];
            }
            int shift = wide - FineGround.PAD, f = (from / fg.n + shift) * all.n + from % fg.n + shift, lagoon = all.of[f];
            if (lagoon == 0 || all.open[lagoon] || served[lagoon]) continue;
            served[lagoon] = true;
            float q = 0f;
            for (Reach o : ends) {
                int p = near.at((int) Math.floor(o.i[o.n - 1]) - fg.fi, (int) Math.floor(o.j[o.n - 1]) - fg.fj);
                if (p >= 0 && all.of[(p / fg.n + shift) * all.n + p % fg.n + shift] == lagoon) q += o.discharge[o.n - 1];
            }
            hw = halfWidthM(q);
            pad = (int) Math.ceil((hw + bankM(hw)) / RES) + 2;
            int lo = wide + pad, hi = wide + cells - 1 - pad;
            int[] way = all.way(f, 0, lo, hi), clear = way == null ? null : all.way(f, Math.round(hw / RES), lo, hi);
            if (clear != null) way = clear;
            int[] at = way == null ? null : LagoonOutlet.channel(all, way, (int) Math.ceil(8f * hw / RES), lo, hi);
            if (at == null || deltas.old(grid.ci, grid.cj)) continue;
            Reach o = new Tree(grid, List.of(), null, Tree.SEA, q, q).new Poly().outlet(at, all.n, q);
            if (o == null) continue;
            reaches.add(o);
            made++;
        }
        return made;
    }

    /**
     * What a side valley without a river of its own decides: rivers its neighbours turned into
     * it leave towards the river or sea it drains into, over the lowest stretch of that edge.
     */
    private CellRivers carrierExits(int ci, int cj, HydroNetwork.Cell[] h, HydroNetwork.Cell self, boolean[] clean) {
        float q = 0f;
        int from = 0;
        for (int k = 0; k < 4; k++) {
            HydroNetwork.Cell m = at(h, SIDE_DI[k], SIDE_DJ[k]);
            if (!clean[k] || !m.isRiver() || !canTurn(m, self)) continue;
            Crossing o = exitInfo(ci + SIDE_DI[k], cj + SIDE_DJ[k]).out[OPPOSITE[k]];
            if (o != null && o.turned) {
                q += o.q;
                from |= 1 << k;
            }
        }
        if (q <= 0f) return new CellRivers(ci, cj, List.of(), List.of(), 0f, NO_EXITS);
        int side = sideOf(HydroNetwork.DI[self.dir()], HydroNetwork.DJ[self.dir()]);
        float[] g = ring(ci, cj);
        boolean horizontal = side <= 1;
        int ea = horizontal ? ci + (side == 1 ? 1 : 0) : ci;
        int eb = horizontal ? cj : cj + (side == 3 ? 1 : 0);
        Crossing c = new Crossing(side, true);
        c.q = q;
        c.turned = true;
        c.k = bestK(g, side, ea, eb, horizontal, -100, band(q));
        c.ground = c.level = edgeGround(g, side, c.k);
        ExitInfo info = new ExitInfo();
        info.out[side] = c;
        info.from[side] = from;
        CellRivers r = new CellRivers(ci, cj, List.of(), List.of(), 0f, info);
        r.notes.append(String.format("carrier q=%.0f -> side %d", q, side));
        return r;
    }

    // ------------------------------------------------------------------
    // Relief version 7: the streams of the finished ground
    // ------------------------------------------------------------------

    /**
     * Relief version 7: where a cell's streams leave it, worked out from the cell's ground, its
     * rivers of the drainage network and at most what its neighbours' own ground sends in, so a
     * neighbour can ask for it without a cycle: per crossing the side, the absolute pixel along
     * the edge (a column on a horizontal edge, a row on a vertical one) its straight corridor
     * crosses at, the pixel along the edge where its course reaches the edge, the discharge
     * (m^3/s) and catchment (km^2), and the water level (m) (see {@link #streamCrossingLevel}).
     */
    static final class StreamTable {
        int n;
        int[] side = new int[8], along = new int[8], reach = new int[8];
        float[] q = new float[8], area = new float[8], level = new float[8];

        void add(int s, int a, int at, float qq, float ar, float lv) {
            if (n == side.length) {
                side = Arrays.copyOf(side, 2 * n);
                along = Arrays.copyOf(along, 2 * n);
                reach = Arrays.copyOf(reach, 2 * n);
                q = Arrays.copyOf(q, 2 * n);
                area = Arrays.copyOf(area, 2 * n);
                level = Arrays.copyOf(level, 2 * n);
            }
            side[n] = s;
            along[n] = a;
            reach[n] = at;
            q[n] = qq;
            area[n] = ar;
            level[n] = lv;
            n++;
        }

        /** The crossing on side s of the course reaching the edge at absolute pixel a along it, or -1. */
        int find(int s, int a) {
            for (int k = 0; k < n; k++) if (side[k] == s && reach[k] == a) return k;
            return -1;
        }

        /** Whether a crossing on side s crosses at absolute pixel a along it. */
        boolean crosses(int s, int a) {
            for (int k = 0; k < n; k++) if (side[k] == s && along[k] == a) return true;
            return false;
        }
    }

    private static final StreamTable NO_STREAMS = new StreamTable();

    /** Relief version 7: the rivers of the drainage network of a cell, without its streams. */
    private CellRivers network(int ci, int cj) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        synchronized (networkMemo) {
            CellRivers r = networkMemo.get(key);
            if (r != null) return r;
        }
        InfiniteTensor.beforePiece.run();
        CellRivers r = compute(ci, cj, true);
        synchronized (networkMemo) {
            networkMemo.put(key, r);
        }
        return r;
    }

    /** Relief version 7: where a cell's streams leave it, worked out from its own ground alone. */
    private StreamTable ownTable(int ci, int cj) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        synchronized (ownTableMemo) {
            StreamTable t = ownTableMemo.get(key);
            if (t != null) return t;
        }
        StreamTable t = NO_STREAMS;
        FineGround fg = seaAround(ci, cj) ? null : fine(ci, cj);
        if (fg != null) {
            CellRivers net = network(ci, cj);
            InfiniteTensor.beforePiece.run();
            t = new StreamTable();
            streams(ci, cj, fg, net, null, null, null, null, t);
        }
        synchronized (ownTableMemo) {
            ownTableMemo.put(key, t);
        }
        return t;
    }

    /** Whether a cell and its four neighbours are all sea in the drainage network (no streams there). */
    private boolean seaAround(int ci, int cj) {
        if (!hydro.cell(ci, cj).is(HydroNetwork.SEA)) return false;
        for (int k = 0; k < 4; k++) if (!hydro.cell(ci + SIDE_DI[k], cj + SIDE_DJ[k]).is(HydroNetwork.SEA)) return false;
        return true;
    }

    /** Relief version 7: a cell's rivers of the drainage network and its streams, with or without those the cells beside send in. */
    private CellRivers withStreams(int ci, int cj, boolean beside) {
        CellRivers net = network(ci, cj);
        List<Reach> reaches = new ArrayList<>(net.reaches);
        List<Lake> lakes = new ArrayList<>(net.lakes);
        CellRivers res = new CellRivers(ci, cj, reaches, lakes, net.pondRise, net.info);
        res.gorges = net.gorges;
        res.turns = net.turns;
        res.notes.append(net.notes);
        if (seaAround(ci, cj)) return res;
        FineGround fg = fine(ci, cj);
        if (fg == null) return res;
        StreamTable[] in = new StreamTable[4];
        // (one deep: each neighbour's table from its own ground alone, so a cell needs only its
        // four neighbours' networks and ground, not those of the cells beyond them)
        for (int k = 0; k < 4; k++) in[k] = beside ? ownTable(ci + SIDE_DI[k], cj + SIDE_DJ[k]) : NO_STREAMS;
        InfiniteTensor.beforePiece.run();
        streams(ci, cj, fg, net, in, reaches, lakes, res.notes, null);
        int lowered = lowerToStreams(ci, cj, in, reaches);
        if (lowered > 0) res.notes.append(" [entries lowered ").append(lowered).append("]");
        int met = meetEntries(ci, cj, net, fg, reaches);
        if (met > 0) res.notes.append(" [met ").append(met).append("]");
        int softened = BendShaper.soften(reaches, fg);
        if (softened > 0) res.notes.append(" [softened ").append(softened).append("]");
        settleOnGround(reaches, lakes, fg, res.notes);
        int hung = meetRivers(reaches);
        if (hung > 0) res.notes.append(" [hanging ").append(hung).append("]");
        if (ExactPlaces.on()) BrookLevels.lower(reaches, lakes, fg, res.notes);
        // the valleys the rivers now lie in, once their levels are settled
        int backed = LongProfile.backwater(reaches, fg);
        if (backed > 0) res.notes.append(" [backed up ").append(backed).append("]");
        java.util.function.Predicate<Reach> later = r -> laterMouth(ci, cj, r.discharge == null ? 0f : r.discharge[r.n - 1]);
        Reach[] steep = WorldBrooks.steepWater() && !ExactPlaces.on() ? stepDown(ci, cj, reaches, res, fg, later) : null;
        ValleyShape.apply(reaches, fg, in(ci), in(cj), later);
        if (steep != null) for (int k = 0; k < steep.length; k++) if (steep[k] != null) reaches.set(k, steep[k]);
        if (WorldBrooks.throughPonds()) {
            int ways = PondWays.lay(ci, cj, reaches, lakes, fg, this::hash01);
            if (ways > 0) res.notes.append(" [through ponds ").append(ways).append("]");
        }
        return res;
    }

    /**
     * Lets the cell's steep water of some width fall from pool to pool ({@link SteepWater}) wherever no waterfall ({@link Waterfalls})
     * takes its drop, and what joins it come down to the pools.
     *
     * @return those rivers in the valleys they had before, by their number among the reaches (null: none): only the land beside the
     * water knows of the pools ({@link SteepWater.Sides}). Shaped by them, a valley changed its depth and its width at every drop
     */
    private Reach[] stepDown(int ci, int cj, List<Reach> reaches, CellRivers res, FineGround fg, java.util.function.Predicate<Reach> later) {
        float bm = RES / WorldScaleManager.getCurrentScale();
        List<SteepWater.Stretch> steep = SteepWater.stretches(reaches, bm);
        if (steep.isEmpty()) return null;
        // (the falls are chosen among the courses as they lie in their valleys)
        CellRivers as = new CellRivers(ci, cj, new ArrayList<>(reaches), res.lakes, res.pondRise, res.info);
        ValleyShape.apply(as.reaches, fg, in(ci), in(cj), later);
        SteepWater.leaveFalls(steep, as, bm);
        List<Reach> made = SteepWater.lay(reaches, steep, res.oi, res.oj, bm, as.reaches, fg == null ? null : fg::atCubic);
        if (made.isEmpty()) return null;
        res.notes.append(" [steep water ").append(made.size()).append("]");
        Reach[] laid = reaches.toArray(new Reach[0]), out = new Reach[laid.length];
        meetRivers(reaches, made);
        // (one that came down to another's pool in turn takes its valley from its new levels, as any stream does)
        for (int k = 0; k < laid.length; k++) if (made.contains(laid[k]) && reaches.get(k) == laid[k]) out[k] = SteepWater.in(as.reaches.get(k), laid[k]);
        return out;
    }

    /** Relief version 7: steepest (m/m) a stream comes down to the river it hangs over. */
    static final float HANG_SLOPE = 1f;
    /** Relief version 7: farthest (native pixels) a stream's end lies from the river it joins. */
    private static final float HANG_NEAR_PX = 0.5f;

    /**
     * Relief version 7: a stream ends at the level of the water it joins. A tributary's levels
     * are routed on the ground it runs on and it is snapped onto its river's course as routed,
     * but its river may then be cut down well below that ground (graded to the sea, lowered for
     * another tributary, settled on its ground): the tributary was left hanging over the cut,
     * its last stretch standing on the gorge's wall. A real tributary meets a trunk that cut
     * down faster than it can with a knickpoint at the confluence: a steep step it cannot wear
     * back far, a hanging valley whose stream comes down the wall in falls and cascades (Wobus,
     * Crosby and Whipple 2006; Crosby, Whipple, Gasparini and Wobus 2007). So its water comes
     * down to the river's level at their meeting, and above it is held no higher than that level
     * plus {@link #HANG_SLOPE} times the distance up the stream (a cascade of one-block steps,
     * or a fall where the wall is steeper: the carver cuts the notch and lets the water down the
     * wall). Its upper course keeps its levels, and so does any vertex on a crossing's corridor
     * (detail 0), which the cell beside carves alike. Rivers are settled before the streams
     * that join them (a few passes for streams joining streams). The courses are replaced, not
     * changed (the network's are shared with other cells').
     *
     * @return how many reaches were lowered
     */
    static int meetRivers(List<Reach> reaches) {
        return meetRivers(reaches, null);
    }

    /** As {@link #meetRivers(List)}, only for what joins one of {@code lower} (and in turn those lowered for them); null: any. */
    private static int meetRivers(List<Reach> reaches, List<Reach> lower) {
        java.util.Set<Reach> to = lower == null ? null : java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        if (to != null) to.addAll(lower);
        int lowered = 0;
        for (int pass = 0; pass < 4; pass++) {
            int changed = 0;
            for (int idx = 0; idx < reaches.size(); idx++) {
                Reach r = reaches.get(idx);
                if (!r.junction || r.n < 2 || r.mouth) continue;
                int n = r.n;
                float ei = r.i[n - 1], ej = r.j[n - 1];
                float best = HANG_NEAR_PX * HANG_NEAR_PX, at = Float.NaN;
                for (int o = 0; o < reaches.size(); o++) {
                    if (o == idx) continue;
                    Reach p = reaches.get(o);
                    if (to != null && !to.contains(p)) continue;
                    if (ei < p.minI - HANG_NEAR_PX || ei > p.maxI + HANG_NEAR_PX || ej < p.minJ - HANG_NEAR_PX || ej > p.maxJ + HANG_NEAR_PX) continue;
                    for (int k = 0; k + 1 < p.n; k++) {
                        float di = p.i[k + 1] - p.i[k], dj = p.j[k + 1] - p.j[k];
                        float l2 = di * di + dj * dj;
                        float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((ei - p.i[k]) * di + (ej - p.j[k]) * dj) / l2)) : 0f;
                        float qi = p.i[k] + t * di - ei, qj = p.j[k] + t * dj - ej;
                        float d = qi * qi + qj * qj;
                        // (not the head of a course that begins where this one ends)
                        if (d < best && !(k == 0 && t == 0f)) {
                            best = d;
                            at = p.level[k] + t * (p.level[k + 1] - p.level[k]);
                        }
                    }
                }
                if (Float.isNaN(at) || r.level[n - 1] <= at + 0.05f) continue;
                float[] lv = r.level.clone();
                boolean any = false;
                for (int k = n - 1; k >= 0; k--) {
                    if (k < n - 1 && r.detail[k] <= 0f) break;   // (a crossing's corridor keeps its level)
                    float cap = at + HANG_SLOPE * (r.along[n - 1] - r.along[k]);
                    if (lv[k] <= cap) break;
                    lv[k] = cap;
                    any = true;
                }
                if (!any) continue;
                Reach o = new Reach(r.i, r.j, lv, r.halfWidth, r.depth, r.bank, r.reachLimit, r.mouth, r.along, r.curvature,
                        r.braid, r.detail);
                o.junction = r.junction;
                o.discharge = r.discharge;
                o.floor = r.floor;
                o.kind = r.kind;
                o.meandered = r.meandered;
                reaches.set(idx, o);
                if (to != null) to.add(o);
                changed++;
            }
            lowered += changed;
            if (changed == 0) break;
        }
        return lowered;
    }

    /** Relief version 7: furthest (native pixels) a stream reaching the edge where the cell beyond takes none in runs over to a crossing it does take in. */
    static final int ORPHAN_SNAP_PX = 12;

    /**
     * The crossing of table t on side s nearest absolute pixel a along it, within
     * {@link #ORPHAN_SNAP_PX} and at a level no higher than {@code level}, or -1.
     */
    private static int nearbyCrossing(StreamTable t, int s, int a, float level) {
        int best = -1, bd = ORPHAN_SNAP_PX + 1;
        for (int k = 0; k < t.n; k++) {
            if (t.side[k] != s || t.level[k] > level) continue;
            int d = Math.abs(t.along[k] - a);
            if (d < bd) {
                bd = d;
                best = k;
            }
        }
        return best;
    }

    /** The lowest level of the crossings of table t on side s within a pixel of native position a along it, or +infinity. */
    private static float tableLevelAt(StreamTable t, int s, float a, int from) {
        float m = Float.POSITIVE_INFINITY;
        for (int e = 0; e < t.n; e++) if (t.side[e] == s && Math.abs(t.along[e] - from + 0.5f - a) <= 1f) m = Math.min(m, t.level[e]);
        return m;
    }

    /**
     * Relief version 7: a river of the drainage network coming into this cell where a stream
     * of the neighbour's crosses the same edge at the same point, lower, comes in at the
     * stream's level (and no higher on its way down from there): the two cells meet there at
     * one level, and the water never rises from the stream into the river.
     *
     * @return the rivers lowered
     */
    private int lowerToStreams(int ci, int cj, StreamTable[] in, List<Reach> reaches) {
        int cells = HydroNetwork.CELL, made = 0;
        for (int idx = 0; idx < reaches.size(); idx++) {
            Reach r = reaches.get(idx);
            if (r.n < 2 || r.kind == 3) continue;
            for (int k = 0; k < 4; k++) {
                boolean horiz = k <= 1;
                float edge = horiz ? (k == 0 ? in(ci) * cells : (in(ci) + 1) * cells) : (k == 2 ? in(cj) * cells : (in(cj) + 1) * cells);
                if (Math.abs((horiz ? r.i[0] : r.j[0]) - edge) > 1e-3f) continue;
                float m = tableLevelAt(in[k], OPPOSITE[k], horiz ? r.j[0] : r.i[0], origin(horiz ? cj : ci));
                if (!(m < r.level[0])) continue;
                float[] lv = r.level.clone();
                float prev = m;
                for (int v = 0; v < r.n; v++) {
                    lv[v] = Math.min(lv[v], prev);
                    prev = lv[v];
                }
                Reach o = new Reach(r.i, r.j, lv, r.halfWidth, r.depth, r.bank, r.reachLimit, r.mouth, r.along, r.curvature,
                        r.braid, r.detail);
                o.junction = r.junction;
                o.discharge = r.discharge;
                o.floor = r.floor;
                o.kind = r.kind;
                reaches.set(idx, o);
                made++;
                break;
            }
        }
        return made;
    }

    /**
     * Relief version 7: where a neighbour's river of the drainage network comes in over an edge
     * of this cell's but this cell laid no river of its network to it (no valley here drains
     * to the crossing, as on the far side of a ridge), the river rises here all the same, at
     * the inner end of the crossing's straight corridor, and runs out over the edge as the cell
     * beyond takes it in: with the level, width and banks it has there. So a crossing is never
     * drawn on one side of the edge only, and the two sides meet alike (each cell works it out
     * from the two cells' networks alone).
     *
     * @return the rivers so begun
     */
    private int meetEntries(int ci, int cj, CellRivers net, FineGround fg, List<Reach> out) {
        int cells = HydroNetwork.CELL, made = 0;
        for (int k = 0; k < 4; k++) {
            CellRivers nb = network(ci + SIDE_DI[k], cj + SIDE_DJ[k]).from(net.oi, net.oj);
            boolean horiz = k <= 1;
            float edge = horiz ? (k == 0 ? in(ci) * cells : (in(ci) + 1) * cells) : (k == 2 ? in(cj) * cells : (in(cj) + 1) * cells);
            float lo = horiz ? in(cj) * cells : in(ci) * cells, hi = lo + cells;
            for (Reach r : nb.reaches) {
                if (r.n < 2) continue;
                float e0 = horiz ? r.i[0] : r.j[0], a0 = horiz ? r.j[0] : r.i[0];
                if (Math.abs(e0 - edge) > 1e-3f || a0 <= lo || a0 >= hi) continue;
                // (its second point lies beyond the edge, in the neighbour: it comes in from here)
                float e1 = horiz ? r.i[1] : r.j[1];
                float inward = Math.signum(edge - e1);
                if (inward == 0f) continue;
                boolean found = false;
                for (Reach o : net.reaches) {
                    if (o.n >= 2 && Math.abs(o.i[o.n - 1] - r.i[0]) < 0.05f && Math.abs(o.j[o.n - 1] - r.j[0]) < 0.05f) {
                        found = true;
                        break;
                    }
                }
                if (found) continue;
                float depthPx = 3f;
                float ii = horiz ? r.i[0] + inward * depthPx : r.i[0], jj = horiz ? r.j[0] : r.j[0] + inward * depthPx;
                float q = r.discharge != null ? r.discharge[0] : 0f;
                // (as the neighbour lowers it to a stream of this cell's crossing there: see lowerToStreams)
                float lv = Math.min(r.level[0], tableLevelAt(ownTable(ci, cj), k, horiz ? r.j[0] : r.i[0], origin(horiz ? cj : ci)));
                float lvIn = Math.max(lv, fg.at(ii, jj) - incision(q));   // (falling from the ground there to the crossing, not cut into it)
                float hw = r.halfWidth[0];
                Reach c = new Reach(new float[]{ii, r.i[0]}, new float[]{jj, r.j[0]}, new float[]{lvIn, lv},
                        new float[]{0.6f * hw, hw}, new float[]{r.depth[0], r.depth[0]}, new float[]{r.bank[0], r.bank[0]},
                        new float[]{r.reachLimit[0], r.reachLimit[0]}, false, new float[]{0f, depthPx * RES}, new float[2], new float[2],
                        new float[2]);
                c.discharge = new float[]{0.6f * q, q};
                c.kind = 1;
                out.add(c);
                made++;
            }
        }
        return made;
    }

    /**
     * Relief version 7: no course's water stands above the finished ground under it, where
     * smoothing a course, or a level eased between two points, would hold it there on banks
     * built up over the ground. At each vertex inside the cell (not its ends: a crossing, which
     * the cell beyond carves alike, a confluence, a lake or the sea) and outside the lakes, the
     * level comes down to the ground; then each vertex takes the highest of those levels from
     * it down to the end, so the water still never rises downstream and never stands lower than
     * it did behind a sill it cannot cut through (no deeper cut than before: a pond held there
     * stays). The courses are replaced, not changed (the network's are shared with other cells').
     */
    private static void settleOnGround(List<Reach> reaches, List<Lake> lakes, FineGround fg, StringBuilder notes) {
        int settled = 0;
        float most = 0f;
        for (int idx = 0; idx < reaches.size(); idx++) {
            Reach r = reaches.get(idx);
            int n = r.n;
            if (n < 3) continue;
            float[] c = r.level.clone();
            boolean any = false;
            for (int k = 1; k < n - 1; k++) {
                boolean inLake = false;
                for (Lake lk : lakes) {
                    if (lk.covers(r.i[k], r.j[k])) {
                        inLake = true;
                        break;
                    }
                }
                if (inLake) continue;
                // (a river fills a hollow of its flood plain: LongProfile)
                float g = fg.at(r.i[k], r.j[k]) + (r.discharge == null ? 0f : LongProfile.fill(r.discharge[k]));
                if (c[k] > g) {
                    c[k] = g;
                    any = true;
                }
            }
            if (!any) continue;
            float[] lv = new float[n];
            float m = -Float.MAX_VALUE;
            boolean changed = false;
            for (int k = n - 1; k >= 0; k--) {
                m = Math.max(m, c[k]);
                lv[k] = Math.min(r.level[k], m);
                if (lv[k] < r.level[k]) {
                    changed = true;
                    most = Math.max(most, r.level[k] - lv[k]);
                }
            }
            if (!changed) continue;
            Reach o = new Reach(r.i, r.j, lv, r.halfWidth, r.depth, r.bank, r.reachLimit, r.mouth, r.along, r.curvature,
                    r.braid, r.detail);
            o.junction = r.junction;
            o.discharge = r.discharge;
            o.floor = r.floor;
            o.kind = r.kind;
            reaches.set(idx, o);
            settled++;
        }
        if (notes != null) notes.append(String.format(" [settled %d most %.1f]", settled, most));
    }

    /**
     * Relief version 7: the streams of a cell. One priority flood ({@link FineDrainage#flood})
     * over the cell's window of the finished ground runs from its outlets: the window's border,
     * the sea, the cell's lakes and the channels of its rivers. A hollow with its lowest point in
     * the cell deeper than a stream cuts through ({@link #STREAM_BREACH_M}) and with no room for a
     * pond is an outlet too ({@link #sinkHollows}): water running into it ends there. Each pixel
     * of the cell sheds the runoff of its climate (bilinear between the cells' centres); the margin
     * beyond the cell sheds nothing (that water is its neighbours'), and each stream a neighbour's
     * table sends over the shared edge comes in {@link #STREAM_EDGE_PX} pixels in, at the inner end
     * of its straight corridor, with the discharge and catchment the table gives, unless the ground
     * there would send it straight back over the edge it came by (where the two cells' windows see
     * a hollow on their shared edge each from its own side: it ends there rather than run round
     * and round) or it comes in onto water. A channel begins where at least {@link #STREAM_QC}
     * gathers from at least {@link #STREAM_AMIN_KM2} ({@link #WASH_AMIN_KM2} in dry country, where
     * only washes form); none begins right at the cell's edge. Channels follow the pixels each
     * drains to; at a confluence the larger goes on and the smaller ends on it. A stream ends in a
     * river, a lake, a hollow or the sea, on a larger stream, or at the cell's edge, where it
     * leaves by a straight corridor at its crossing (as its table has it: the cell beyond takes it
     * in there alike). Its water stands {@link #incision} below the ground and never rises; it
     * cuts through shallow hollows and fills ponds in deeper ones; it is never held above the
     * ground of its own course by the water it ends in (it meets that below its surface).
     * Streams start one block wide.
     *
     * @param inflow the four neighbours' tables, by side of this cell, or null for none
     * @param table  where to work out this cell's table (nothing else is made then), or null
     */
    private void streams(int ci, int cj, FineGround fg, CellRivers net, StreamTable[] inflow, List<Reach> outReaches,
                         List<Lake> outLakes, StringBuilder notes, StreamTable table) {
        int cells = HydroNetwork.CELL, n = fg.n, nn = n * n, pad = FineGround.PAD;
        float[] z = fg.g;
        float px2 = RES * RES;
        // what does not depend on the streams coming in: worked out once per cell
        DrainBase db = drainBase(ci, cj, fg, net);
        byte[] state = db.state;
        float[] outLevel = db.outLevel;
        boolean[] river = db.river;
        FineDrainage.Flood f = db.f;
        List<Lake> sinkPonds = db.sinkPonds;
        int sinks = db.sinks;
        int[] rank = db.rank;
        float[] rmm = db.rmm, geo = db.geo;
        float[] w = db.w.clone(), wa = db.wa.clone();
        boolean[] scratch = new boolean[nn];
        int[] inflowOf = new int[nn];
        Arrays.fill(inflowOf, -1);
        int intoWater = 0, returned = 0;
        // streams coming in that are drawn only along their corridor: {side, entry, ends on water or a stream}
        List<int[]> stubs = new ArrayList<>();
        if (inflow != null) {
            for (int k = 0; k < 4; k++) {
                StreamTable t = inflow[k];
                for (int e = 0; e < t.n; e++) {
                    if (t.side[e] != OPPOSITE[k]) continue;
                    int v = inflowPixel(ci, cj, fg, k, t.along[e], STREAM_EDGE_PX);
                    if (state[v] != FineDrainage.OPEN) {
                        intoWater++;
                        stubs.add(new int[]{k, e, 1});
                        continue;
                    }
                    if (z[v] - incision(0f) - t.level[e] > STREAM_LIFT_M) {
                        // the corridor's inner end stands high above the level it comes in at (the
                        // water runs on along the edge below it): it goes on from the lowest pixel
                        // near by low enough, if there is one
                        int u = awayFrom(f, z, state, ci, cj, fg, k, t.along[e], t.level[e] + incision(0f) + STREAM_LIFT_M, 1);
                        if (u >= 0) v = u;
                    }
                    if (leavesBy(f, v, k, ci, cj, fg)) {
                        // the ground here sends it straight back over the edge it came by: it goes
                        // on from the lowest pixel near by that leads away from that edge instead
                        v = awayFrom(f, z, state, ci, cj, fg, k, t.along[e], t.level[e] + incision(0f) + STREAM_BREACH_M, STREAM_EDGE_PX);
                        if (v < 0) {
                            returned++;
                            stubs.add(new int[]{k, e, 0});
                            continue;
                        }
                    }
                    w[v] += t.q[e];
                    wa[v] += t.area[e] * 1e6f / px2;
                    if (inflowOf[v] >= 0) {
                        stubs.add(new int[]{k, e, 1});
                        continue;
                    }
                    inflowOf[v] = k * 65536 + e;
                }
            }
        }
        float[] qa = FineDrainage.accumulate(f, w), area = FineDrainage.accumulate(f, wa);

        // channels: heads upstream, each pixel going on with the larger of the channels reaching it
        float amin = STREAM_AMIN_KM2 * 1e6f / px2, awash = WASH_AMIN_KM2 * 1e6f / px2;
        int[] mainUp = new int[nn], owner = new int[nn];
        Arrays.fill(mainUp, -1);
        Arrays.fill(owner, -1);
        List<Integer> heads = new ArrayList<>();
        int edgeHeads = 0;
        for (int k = f.count - 1; k >= 0; k--) {
            int v = f.order[k];
            int y = v / n - pad, x = v % n - pad;
            if (y < 0 || x < 0 || y >= cells || x >= cells || state[v] != FineDrainage.OPEN) continue;
            boolean up = mainUp[v] >= 0;
            boolean chan = inflowOf[v] >= 0 || (rmm[v] < WASH_RUNOFF_MM ? area[v] >= awash : qa[v] >= STREAM_QC && area[v] >= amin);
            if (!chan && !up) continue;
            if (inflowOf[v] >= 0 || !up) {
                int depth = Math.min(Math.min(y, x), Math.min(cells - 1 - y, cells - 1 - x));
                if (inflowOf[v] < 0 && depth < 3) {
                    edgeHeads++;
                    continue;
                }
                owner[v] = heads.size();
                heads.add(v);
            } else {
                owner[v] = owner[mainUp[v]];
            }
            int r = f.rec[v];
            if (r < 0) continue;
            int m = mainUp[r];
            if (m < 0 || qa[v] > qa[m] || (qa[v] == qa[m]
                    && FineDrainage.tie(seed, fg.i0 + v / n, fg.j0 + v % n) > FineDrainage.tie(seed, fg.i0 + m / n, fg.j0 + m % n))) {
                mainUp[r] = v;
            }
        }
        // each stream from its head down
        final int OUT = 0, JOIN = 1, EDGE_OUT = 2, ORPHAN = 3;
        int ns = heads.size();
        int[][] paths = new int[ns][];
        int[] endType = new int[ns], target = new int[ns], crossSide = new int[ns];
        for (int id = 0; id < ns; id++) {
            int v = heads.get(id);
            int[] buf = new int[64];
            int len = 0;
            endType[id] = ORPHAN;
            target[id] = -1;
            crossSide[id] = -1;
            for (int guard = 0; guard < nn; guard++) {
                if (len + 1 >= buf.length) buf = Arrays.copyOf(buf, buf.length * 2);
                buf[len++] = v;
                int r = f.rec[v];
                if (r < 0) break;
                int ry = r / n - pad, rx = r % n - pad;
                if (ry < 0 || rx < 0 || ry >= cells || rx >= cells) {
                    boolean outI = ry < 0 || ry >= cells, outJ = rx < 0 || rx >= cells;
                    if (outI != outJ) {
                        endType[id] = EDGE_OUT;
                        crossSide[id] = outI ? (ry < 0 ? 0 : 1) : (rx < 0 ? 2 : 3);
                    }
                    break;
                }
                if (state[r] == FineDrainage.SEED) {
                    buf[len++] = r;
                    endType[id] = OUT;
                    break;
                }
                if (owner[r] != id) {
                    buf[len++] = r;
                    endType[id] = JOIN;
                    target[id] = owner[r];
                    break;
                }
                v = r;
            }
            paths[id] = Arrays.copyOf(buf, len);
        }

        if (table != null) {
            // this cell's table: where its streams leave, what they carry and the level they cross
            // at. The straight corridor crosses within STREAM_SHIFT_PX of where the course reaches
            // the edge, where the ground it runs through either side of the edge is lowest (where
            // a course runs along the edge, not up the slope beside it)
            float inc = incision(0f);
            for (int id = 0; id < ns; id++) {
                if (endType[id] != EDGE_OUT) continue;
                int[] path = paths[id];
                int v = path[path.length - 1], sd = crossSide[id];
                int at = sd <= 1 ? fg.j0 + v % n : fg.i0 + v / n, base = sd <= 1 ? cj * cells : ci * cells;
                int along = at;
                float best = Float.MAX_VALUE;
                for (int k = 0; k <= 2 * STREAM_SHIFT_PX; k++) {
                    int a = at + ((k & 1) == 0 ? k / 2 : -(k + 1) / 2);
                    if (a < base + 1 || a > base + cells - 2 || table.crosses(sd, a)) continue;
                    float top = -Float.MAX_VALUE;
                    for (int d = -STREAM_EDGE_PX - 1; d <= STREAM_EDGE_PX; d++) top = Math.max(top, z[inflowPixel(ci, cj, fg, sd, a, d)]);
                    if (top < best) {
                        best = top;
                        along = a;
                    }
                }
                // its level: no higher than the stream's way down allows, nor above the ground its
                // corridor runs through on this side of the edge
                float level = streamCrossingLevel(f, z, geo, v, n);
                float edge = Math.min(z[inflowPixel(ci, cj, fg, sd, along, 0)], z[inflowPixel(ci, cj, fg, sd, along, -1)]) - inc;
                float side = Float.MAX_VALUE;
                for (int d = 0; d <= STREAM_EDGE_PX; d++) side = Math.min(side, z[inflowPixel(ci, cj, fg, sd, along, d)] - inc);
                // (lowered for the ground up the stem by at most STREAM_LIFT_M: the cell beyond
                // takes it in at this level, and would have to trench its own floor to it)
                level = Math.max(edge - STREAM_LIFT_M, Math.min(level, Math.min(edge, side)));
                level = Math.min(level, z[v] - inc);
                int head = path[0];
                if (inflowOf[head] >= 0) level = Math.min(level, inflow[inflowOf[head] / 65536].level[inflowOf[head] % 65536]);
                table.add(sd, along, at, qa[v], area[v] * px2 / 1e6f, level);
            }
            return;
        }

        // the streams in an order that has each after the one it ends on: by how far down the
        // flood's order (from the outlets up) its last pixel lies
        Integer[] byRank = new Integer[ns];
        for (int id = 0; id < ns; id++) byRank[id] = id;
        Arrays.sort(byRank, (a, b) -> {
            int ra = rank[paths[a][paths[a].length - 1]], rb = rank[paths[b][paths[b].length - 1]];
            if (ra != rb) return Integer.compare(ra, rb);
            int ja = endType[a] == JOIN ? 1 : 0, jb = endType[b] == JOIN ? 1 : 0;
            return ja != jb ? Integer.compare(ja, jb) : Integer.compare(heads.get(a), heads.get(b));
        });

        // levels and ponds
        float[] lvAt = new float[nn];
        Arrays.fill(lvAt, Float.NaN);
        float[][] lvs = new float[ns][], qs = new float[ns][];
        int[] tableAt = new int[ns];
        Arrays.fill(tableAt, -1);
        boolean[] noCorridor = new boolean[ns];
        int[] trim = new int[ns];
        Arrays.fill(trim, STREAM_EDGE_PX);
        int snapped = 0;
        // (the ponds of the hollows within hollows only where a stream does end in them)
        List<Lake> ponds = new ArrayList<>(sinkPonds.subList(0, db.sinkPondsFirst));
        for (Lake lk : sinkPonds.subList(db.sinkPondsFirst, sinkPonds.size())) {
            boolean fed = false;
            for (int id = 0; id < ns && !fed; id++) {
                int v = paths[id][paths[id].length - 1];
                fed = endType[id] == OUT && lk.covers(fg.fi + v / n + 0.5f, fg.fj + v % n + 0.5f);
            }
            for (int k = 0; k < stubs.size() && !fed; k++) {
                int[] sb = stubs.get(k);
                int v = inflowPixel(ci, cj, fg, sb[0], inflow[sb[0]].along[sb[1]], STREAM_EDGE_PX);
                fed = lk.covers(fg.fi + v / n + 0.5f, fg.fj + v % n + 0.5f);
            }
            if (fed) ponds.add(lk);
        }
        StreamTable own = ownTable(ci, cj);
        int orphans = 0, cutThrough = 0, below = 0, riseOut = 0, held = 0, lifted = 0, unsettled = 0, stubCut = 0, pools = 0;
        float cutMax = 0f, qLost = 0f, liftMax = 0f;
        for (int id : byRank) {
            int[] path = paths[id];
            int len = path.length;
            float[] q = new float[len];
            for (int t = 0; t < len; t++) q[t] = qa[path[t]];
            float startLevel = Float.NaN, endFloor = -Float.MAX_VALUE;
            int head = path[0];
            if (inflowOf[head] >= 0) {
                StreamTable t = inflow[inflowOf[head] / 65536];
                int e = inflowOf[head] % 65536;
                startLevel = t.level[e];
            }
            if (endType[id] == JOIN || endType[id] == OUT) {
                // (a stream's mouth carries its own water)
                if (len > 1) q[len - 1] = q[len - 2];
                float l = endType[id] == JOIN ? lvAt[path[len - 1]] : outLevel[path[len - 1]];
                if (!Float.isNaN(l)) endFloor = l;
                // (never held above the ground of its own course by the water it ends in: it
                // meets that below its surface only where its ground dips below that water; where
                // the ground only lies within its incision of it, the stream runs shallower there
                // and meets the water at its level, an accordant junction)
                float low = Float.MAX_VALUE;
                for (int t = 0; t < len - 1; t++) low = Math.min(low, z[path[t]]);
                if (len > 1 && endFloor > low) {
                    endFloor = low;
                    held++;
                }
                // (a stream coming in lower than the water it ends in meets it there all the same)
                if (!Float.isNaN(startLevel) && endFloor > startLevel) {
                    endFloor = startLevel;
                    below++;
                }
            } else if (endType[id] == EDGE_OUT) {
                int v = path[len - 1];
                int along = crossSide[id] <= 1 ? fg.j0 + v % n : fg.i0 + v / n;
                int e = own.find(crossSide[id], along);
                if (e < 0) {
                    // (a stream the water coming in from the neighbours made, leaving where the
                    // cell's own ground alone makes none, so the cell beyond takes nothing in
                    // there: it runs over to the nearest crossing on that edge the cell beyond does
                    // take in, if one lies near enough and no higher, rather than end at the edge)
                    e = nearbyCrossing(own, crossSide[id], along, z[v] - incision(q[len - 1]));
                    if (e >= 0) {
                        snapped++;
                        trim[id] = Math.max(STREAM_EDGE_PX, Math.abs(own.along[e] - along));
                    }
                }
                if (e >= 0) {
                    tableAt[id] = e;
                    endFloor = own.level[e];
                    // (where it comes in lower than the crossing it leaves by, as the cell beyond
                    // takes it in, it has to rise to it there: only where what comes in from two
                    // cells away makes it so)
                    if (!Float.isNaN(startLevel) && endFloor > startLevel + 0.01f) {
                        endFloor = startLevel;
                        riseOut++;
                    }
                    // its discharge eases to the crossing's, which the cell beyond takes in
                    qLost += Math.max(0f, q[len - 1] - own.q[e]);
                    for (int t = Math.max(0, len - STREAM_TAPER_PX); t < len; t++) {
                        float u = (t - (len - STREAM_TAPER_PX)) / (float) Math.max(1, STREAM_TAPER_PX - 1);
                        u = Math.max(0f, Math.min(1f, u));
                        q[t] = q[t] + (own.q[e] - q[t]) * u;
                    }
                } else {
                    orphans++;
                    qLost += q[len - 1];
                }
            } else {
                qLost += q[len - 1];
            }
            float[] g = new float[len], want = new float[len], floor = new float[len];
            for (int t = 0; t < len; t++) {
                g[t] = z[path[t]];
                want[t] = g[t] - incision(q[t]);
            }
            for (int t = 0; t < len; t++) {
                int ta = Math.max(0, t - 3), tb = Math.min(len - 1, t + 3);
                float slope = tb > ta ? Math.abs(g[ta] - g[tb]) / ((tb - ta) * RES) : 0f;
                floor[t] = g[t] - maxCut(q[t], slope);
            }
            float[] lv = null;
            List<Lake> mine = new ArrayList<>();
            float gorge = 0f;
            float[] floor0 = floor.clone();
            float useStart = startLevel;
            for (int round = 0; round < 64 && lv == null; round++) {
                mine.clear();
                float[] l = FineDrainage.levels(g, want, floor, useStart, endFloor);
                int bad = -1;
                float cap = 0f;
                if (!Float.isNaN(useStart) && l[0] > useStart + 0.01f) {
                    // a sill it cannot cut would hold the water above where it comes in
                    bad = 0;
                    cap = useStart;
                }
                for (int t = 0; t < len && bad < 0; ) {
                    if (l[t] - g[t] <= LAKE_MIN_DEPTH) {
                        t++;
                        continue;
                    }
                    int s0 = t, pit = t;
                    while (t < len && l[t] - g[t] > 0f) {
                        if (g[t] < g[pit]) pit = t;
                        t++;
                    }
                    // (it runs into the water it ends in)
                    if (pit == len - 1 && state[path[pit]] == FineDrainage.SEED) continue;
                    float pi = fg.fi + path[pit] / n + 0.5f, pj = fg.fj + path[pit] % n + 0.5f;
                    boolean known = false;
                    for (Lake lk : ponds) known |= lk.covers(pi, pj);
                    for (Lake lk : mine) known |= lk.covers(pi, pj);
                    if (known) continue;
                    Lake lk = l[pit] - g[pit] > RIDGE_POND_M ? null : pondInWindow(ci, cj, fg, state, path[pit], l[pit], scratch, lvAt);
                    // (a hollow of a few pixels no deeper than a stream cuts by itself holds no pond:
                    // it would be a bead on the stream)
                    if (lk != null && (lk.pixels() > BEAD_PX || l[pit] - g[pit] > ValleyShape.ownCut(HydroNetwork.width(q[pit])))) {
                        mine.add(lk);
                        continue;
                    }
                    bad = s0;
                    cap = shallowCap(g[pit]);
                }
                if (bad < 0) {
                    lv = l;
                    break;
                }
                // no room for the pond: the stream cuts on through the sills below it, deeper
                // than it could by itself (a shallow hollow; deeper ones end it or hold a pond)
                for (int t = bad; t < len; t++) {
                    if (floor[t] > cap) {
                        gorge = Math.max(gorge, floor[t] - cap);
                        floor[t] = cap;
                    }
                }
                if (gorge > STREAM_BREACH_M && !Float.isNaN(useStart)) {
                    // the level it comes in at would trench it through the ground below (deeper
                    // than a stream cuts through): the stream coming in ends at the edge, and this
                    // one rises where it would have come in, on its own floor
                    useStart = Float.NaN;
                    noCorridor[id] = true;
                    System.arraycopy(floor0, 0, floor, 0, len);
                    gorge = 0f;
                    lifted++;
                }
            }
            if (lv == null) {
                // (no settled levels: as last tried, ponds dropped)
                lv = FineDrainage.levels(g, want, floor, useStart, endFloor);
                mine.clear();
                unsettled++;
            }
            if (Float.isNaN(useStart) && !Float.isNaN(startLevel)) liftMax = Math.max(liftMax, lv[0] - startLevel);
            if (gorge > 0f) cutThrough++;
            cutMax = Math.max(cutMax, gorge);
            ponds.addAll(mine);
            if (endType[id] == JOIN || endType[id] == OUT || tableAt[id] >= 0) {
                if (endFloor > -Float.MAX_VALUE) lv[len - 1] = endFloor;
            }
            lvs[id] = lv;
            qs[id] = q;
            for (int t = 0; t < len - (endType[id] == JOIN || endType[id] == OUT ? 1 : 0); t++) lvAt[path[t]] = lv[t];
        }

        // the streams' courses
        Grid sg = new Grid(ring(ci, cj), 1, ci, cj);
        sg.fine = fg;
        List<Lake> allLakes = new ArrayList<>(outLakes);
        allLakes.addAll(ponds);
        sg.lakes = allLakes;
        for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) sg.coast |= hydro.cell(ci + a, cj + b).is(HydroNetwork.SEA);
        Tree st = new Tree(sg, List.of(), null, Tree.EDGE, 0f, 0f);
        List<Tree.Poly> polys = new ArrayList<>(ns);
        int[] index = new int[ns];
        for (int id : byRank) {
            index[id] = polys.size();
            int[] path = paths[id];
            int len = path.length;
            float[] lv = lvs[id], q = qs[id];
            Tree.Poly o = st.new Poly();
            int from = 0;
            int head = path[0];
            if (inflowOf[head] >= 0 && !noCorridor[id]) {
                // in by a straight corridor from the crossing on the edge
                int k = inflowOf[head] / 65536;
                StreamTable t = inflow[k];
                int e = inflowOf[head] % 65536;
                float[] edge = edgePoint(ci, cj, k, t.along[e]);
                o.add(edge[0], edge[1], t.level[e], t.q[e], true);
                // (falling to the stream's level there where the ground falls away from the edge)
                o.add(sampleR(ci, fg, head), sampleC(cj, fg, head), Math.min(t.level[e], lv[0]), t.q[e], true);
                from = 1;
            }
            int to = len;
            float[] tail = null;
            if (tableAt[id] >= 0) {
                // out by a straight corridor to the crossing the cell beyond takes it in at
                int e = tableAt[id], sd = crossSide[id];
                int inner = inflowPixel(ci, cj, fg, sd, own.along[e], STREAM_EDGE_PX);
                while (to > from + 1 && edgeDepth(path[to - 1], sd, fg, ci, cj) <= trim[id]) to--;
                float[] edge = edgePoint(ci, cj, sd, own.along[e]);
                // (where the ground falls steeply to the edge the water falls with it down the
                // corridor, rather than standing at the crossing's level already at its inner end)
                float in = Math.max(own.level[e], Math.min(lv[Math.max(from, to - 1)], z[inner] - incision(own.q[e])));
                tail = new float[]{sampleR(ci, fg, inner), sampleC(cj, fg, inner), edge[0], edge[1], own.level[e], own.q[e], in};
            }
            o.interiorStart = o.size();
            float[] gp = new float[Math.max(1, to - from)];
            for (int t = from; t < to; t++) {
                gp[t - from] = z[path[t]];
                o.add(sampleR(ci, fg, path[t]), sampleC(cj, fg, path[t]), lv[t], q[t], false);
            }
            o.interiorEnd = o.size() - 1;
            if (tail != null) {
                o.add(tail[0], tail[1], tail[6], tail[5], true);
                o.add(tail[2], tail[3], tail[4], tail[5], true);
            }
            if (endType[id] == JOIN) o.joins = target[id];   // remapped below
            if (o.n >= 2) o.streamCourse(gp);
            polys.add(o);
        }
        for (Tree.Poly o : polys) {
            if (o.joins >= 0) o.joins = index[o.joins];
            o.owners = polys;
        }
        for (Tree.Poly o : polys) if (o.joins >= 0) o.snapToEased(polys.get(o.joins));
        if (ExactPlaces.on() || WorldBrooks.bends()) {
            boolean[] toRiver = new boolean[polys.size()];
            for (int i = 0; i < toRiver.length; i++) toRiver[i] = endType[byRank[i]] == OUT && river[paths[byRank[i]][paths[byRank[i]].length - 1]];
            bendStreams(ci, cj, polys, toRiver, outReaches, fg);
        }
        int made = 0;
        for (int i = 0; i < polys.size(); i++) {
            Tree.Poly o = polys.get(i);
            if (o.n < 2) continue;
            int first = outReaches.size();
            o.toReaches(outReaches);
            for (int k = first; k < outReaches.size(); k++) if (outReaches.get(k).kind != OXBOW) outReaches.get(k).kind = 3;
            made += outReaches.size() - first;
            int id = byRank[i];
            if (endType[id] == OUT && outReaches.size() > first && river[paths[id][paths[id].length - 1]]) {
                outReaches.get(outReaches.size() - 1).junction = true;
            }
        }
        // where a stream ends at the bottom of a hollow no pond fits in, a pool
        for (int id = 0; id < ns; id++) {
            int v = paths[id][paths[id].length - 1];
            if (endType[id] != OUT || river[v] || !Float.isNaN(outLevel[v])) continue;
            Reach pd = pool(ci, cj, fg, v, lvs[id][paths[id].length - 1], qs[id][paths[id].length - 1]);
            if (pd == null) continue;
            outReaches.add(pd);
            pools++;
        }
        // streams coming in that end on their corridor: onto water, onto another stream coming
        // in at the same pixel, or where the ground would send them straight back
        for (int[] sb : stubs) {
            StreamTable t = inflow[sb[0]];
            int e = sb[1];
            int v = inflowPixel(ci, cj, fg, sb[0], t.along[e], STREAM_EDGE_PX);
            if (sb[2] == 0) {
                // (sent straight back: it ends at the edge where its corridor would notch the ground
                // beside it deeper than a stream cuts through)
                float top = -Float.MAX_VALUE;
                for (int d = 0; d <= STREAM_EDGE_PX; d++) top = Math.max(top, z[inflowPixel(ci, cj, fg, sb[0], t.along[e], d)]);
                if (top - incision(t.q[e]) - t.level[e] > STREAM_LIFT_M) {
                    stubCut++;
                    continue;
                }
            }
            Tree.Poly o = st.new Poly();
            float[] edge = edgePoint(ci, cj, sb[0], t.along[e]);
            o.add(edge[0], edge[1], t.level[e], t.q[e], true);
            o.add(sampleR(ci, fg, v), sampleC(cj, fg, v), Math.min(t.level[e], z[v] - incision(t.q[e])), t.q[e], true);
            o.interiorStart = 1;
            o.interiorEnd = 1;
            o.owners = polys;
            int first = outReaches.size();
            o.toReaches(outReaches);
            for (int k = first; k < outReaches.size(); k++) if (outReaches.get(k).kind != OXBOW) outReaches.get(k).kind = 3;
            if (sb[2] == 1 && outReaches.size() > first) outReaches.get(outReaches.size() - 1).junction = true;
            made += outReaches.size() - first;
            if (sb[2] == 0 || state[v] == FineDrainage.SEED && !river[v] && Float.isNaN(outLevel[v])) {
                Reach pd = pool(ci, cj, fg, v, Math.min(t.level[e], z[v] - incision(t.q[e])), t.q[e]);
                if (pd != null) {
                    outReaches.add(pd);
                    pools++;
                }
            }
        }
        outLakes.addAll(ponds);
        if (notes != null) {
            notes.append(String.format(" [streams %d reaches %d ponds %d sinks %d cut %d cutMax %.0f orphan %d edgeHeads %d intoWater %d returned %d"
                            + " below %d held %d riseOut %d qLost %.2f lifted %d liftMax %.1f unsettled %d stubCut %d snapped %d pools %d]", ns, made, ponds.size(), sinks, cutThrough, cutMax, orphans, edgeHeads,
                    intoWater, returned, below, held, riseOut, qLost, lifted, liftMax, unsettled, stubCut, snapped, pools));
        }
    }

    /**
     * Metre worlds, and worlds made with {@link WorldBrooks#BENDS}: lays a cell's streams bend by bend about the courses
     * they have ({@link StreamBends}).
     *
     * @param toRiver which of them end in a river
     * @param laid    the cell's rivers, which stay where they are
     */
    private void bendStreams(int ci, int cj, List<Tree.Poly> polys, boolean[] toRiver, List<Reach> laid, FineGround fg) {
        List<StreamBends.Course> all = new ArrayList<>(polys.size() + laid.size());
        for (Tree.Poly o : polys) {
            StreamBends.Course a = new StreamBends.Course();
            a.n = o.n;
            a.y = new float[o.n];
            a.x = new float[o.n];
            a.width = new float[o.n];
            for (int k = 0; k < o.n; k++) {
                a.y[k] = o.r[k] * SAMPLE_M;
                a.x[k] = o.c[k] * SAMPLE_M;
                a.width[k] = HydroNetwork.width(o.q[k]);
            }
            a.level = Arrays.copyOf(o.lv, o.n);
            a.q = Arrays.copyOf(o.q, o.n);
            if (o.n > 1 && o.fix[0] && o.fix[1]) a.corridorIn = (float) Math.hypot(a.y[1] - a.y[0], a.x[1] - a.x[0]);
            if (o.n > 1 && o.fix[o.n - 1] && o.fix[o.n - 2]) a.corridorOut = (float) Math.hypot(a.y[o.n - 1] - a.y[o.n - 2], a.x[o.n - 1] - a.x[o.n - 2]);
            int hi = Math.round((ci * CL + (float) Math.floor(o.r[0])) * LC) + Math.round((o.r[0] - (float) Math.floor(o.r[0])) * LC),
                    hj = Math.round((cj * CL + (float) Math.floor(o.c[0])) * LC) + Math.round((o.c[0] - (float) Math.floor(o.c[0])) * LC);
            a.dice = salt -> hash01(hi, hj, 0x5b1d0000 + salt);
            a.joins = o.joins;
            all.add(a);
        }
        for (Reach r : laid) {
            if (r.kind == OXBOW) continue;
            StreamBends.Course a = new StreamBends.Course();
            a.river = true;
            a.n = r.n;
            a.y = new float[r.n];
            a.x = new float[r.n];
            a.width = new float[r.n];
            for (int k = 0; k < r.n; k++) {
                a.y[k] = (r.i[k] - in(ci) * HydroNetwork.CELL) * RES;
                a.x[k] = (r.j[k] - in(cj) * HydroNetwork.CELL) * RES;
                a.width[k] = 2f * r.halfWidth[k];
            }
            all.add(a);
        }
        for (int i = 0; i < toRiver.length; i++) if (toRiver[i]) all.get(i).joins = StreamBends.near(all, i);
        StreamBends.Look look = ExactPlaces.on() ? StreamBends.Look.METRE : StreamBends.Look.blocks(RES / WorldScaleManager.getCurrentScale());
        StreamBends.lay(all, CL * SAMPLE_M, look, (y, x) -> fg.atCubic(in(ci) * HydroNetwork.CELL + y / RES, in(cj) * HydroNetwork.CELL + x / RES));
        for (int i = 0; i < polys.size(); i++) {
            Tree.Poly o = polys.get(i);
            o.take(all.get(i), look);
            if (o.joins >= 0 && all.get(i).joins < polys.size()) o.joins = all.get(i).joins;
        }
        for (Tree.Poly o : polys) if (o.joins >= 0) o.snapToEased(polys.get(o.joins));
    }

    /**
     * Relief version 7: the small pool a stream of discharge q ends in at window pixel v, the
     * bottom of a hollow no pond fits in (its water seeps away there), standing no higher than the
     * ground round it nor than the stream; or null where it would lie over the cell's edge.
     */
    private static Reach pool(int ci, int cj, FineGround fg, int v, float level, float q) {
        int cells = HydroNetwork.CELL, n = fg.n, pad = FineGround.PAD;
        float y = v / n - pad + 0.5f, x = v % n - pad + 0.5f;
        float edge = Math.min(Math.min(y, cells - y), Math.min(x, cells - x)) * RES;
        float radius = Math.min(POOL_R_MAX, POOL_R + POOL_R_Q * (float) Math.sqrt(Math.max(q, 0f)));
        radius = Math.min(radius, edge - 20f);
        if (!(radius >= 0.75f * POOL_R)) return null;
        float oi = fg.fi + v / n + 0.5f, oj = fg.fj + v % n + 0.5f;
        float bank = bankM(radius), lim = edge - 5f;
        level = Math.min(level, fg.minAround(oi, oj, radius / RES) - incision(q));
        return new Reach(new float[]{oi, oi + 0.01f}, new float[]{oj, oj}, new float[]{level, level},
                new float[]{radius, radius}, new float[]{POOL_DEEP, POOL_DEEP}, new float[]{bank, bank},
                new float[]{lim, lim}, false);
    }

    /** Relief version 7: what a cell's streams start from, whatever comes in from its neighbours (see {@link #streams}). */
    static final class DrainBase {
        byte[] state;
        float[] outLevel, rmm, w, wa, geo;
        boolean[] river;
        FineDrainage.Flood f;
        List<Lake> sinkPonds;
        /** How many of those the first look over the hollows made, and how many hollows were made outlets. */
        int sinkPondsFirst, sinks;
        int[] rank;
    }

    /** Relief version 7: a cell's {@link DrainBase}, memoised (the flood of its window is the costly part). */
    private DrainBase drainBase(int ci, int cj, FineGround fg, CellRivers net) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        synchronized (baseMemo) {
            DrainBase d = baseMemo.get(key);
            if (d != null) return d;
        }
        InfiniteTensor.beforePiece.run();
        DrainBase d = makeDrainBase(ci, cj, fg, net);
        synchronized (baseMemo) {
            baseMemo.put(key, d);
        }
        return d;
    }

    private DrainBase makeDrainBase(int ci, int cj, FineGround fg, CellRivers net) {
        int cells = HydroNetwork.CELL, n = fg.n, nn = n * n, pad = FineGround.PAD;
        float[] z = fg.g;
        float px2 = RES * RES;
        byte[] state = new byte[nn];
        float[] outLevel = new float[nn];
        Arrays.fill(outLevel, Float.NaN);
        for (int v = 0; v < nn; v++) {
            int y = v / n, x = v % n;
            if (y == 0 || x == 0 || y == n - 1 || x == n - 1) state[v] = FineDrainage.SEED;
            if (z[v] < 0f) {
                state[v] = FineDrainage.SEED;
                outLevel[v] = 0f;
            }
        }
        // the cell's lakes and the channels of its rivers
        for (Lake lk : net.lakes) {
            int y0 = Math.max(0, (int) Math.floor(lk.minI) - fg.fi), y1 = Math.min(n - 1, (int) Math.ceil(lk.maxI) - fg.fi);
            int x0 = Math.max(0, (int) Math.floor(lk.minJ) - fg.fj), x1 = Math.min(n - 1, (int) Math.ceil(lk.maxJ) - fg.fj);
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    int v = y * n + x;
                    if (z[v] >= lk.level || !lk.covers(fg.fi + y + 0.5f, fg.fj + x + 0.5f)) continue;
                    state[v] = FineDrainage.SEED;
                    outLevel[v] = Float.isNaN(outLevel[v]) ? lk.level : Math.min(outLevel[v], lk.level);
                }
            }
        }
        boolean[] river = new boolean[nn];
        for (Reach r : net.reaches) if (r.kind != OXBOW) rasterise(r, fg, state, outLevel, river);
        boolean[] scratch = new boolean[nn];
        long fseed = seed ^ 0x57AEA4L;
        FineDrainage.Flood f = FineDrainage.flood(z, n, n, state, fseed, fg.i0, fg.j0);
        // hollows too deep to cut through with no room for a pond: the water running in ends there
        List<Lake> sinkPonds = new ArrayList<>();
        // (again until none is left: draining a deep hollow leaves the hollows on its floor and sides on their
        // own, and a stream through one of those would be held down to it under the sill beyond)
        int sinks = 0, firstPonds = 0;
        for (int pass = 0; pass < SINK_PASSES; pass++) {
            int more = sinkHollows(ci, cj, fg, f, state, outLevel, scratch, sinkPonds);
            if (more == 0) break;
            if (pass == 0) firstPonds = sinkPonds.size();
            sinks += more;
            f = FineDrainage.flood(z, n, n, state, fseed, fg.i0, fg.j0);
        }
        int[] rank = new int[nn];
        Arrays.fill(rank, Integer.MAX_VALUE);
        for (int k = 0; k < f.count; k++) rank[f.order[k]] = k;

        // what each pixel of the cell sheds, and what comes in from the neighbours
        float[] rc = new float[9];
        for (int a = 0; a < 3; a++) {
            for (int b = 0; b < 3; b++) {
                HydroNetwork.Cell c = hydro.cell(ci + a - 1, cj + b - 1);
                rc[a * 3 + b] = HydroNetwork.runoff(c.temperature(), c.precipitation());
            }
        }
        float[] w = new float[nn], wa = new float[nn], rmm = new float[nn];
        for (int row = 0; row < cells; row++) {
            float u = (row + 0.5f) / cells - 0.5f;
            int a0 = u < 0f ? -1 : 0;
            float fu = u - a0;
            for (int col = 0; col < cells; col++) {
                float t = (col + 0.5f) / cells - 0.5f;
                int b0 = t < 0f ? -1 : 0;
                float fv = t - b0;
                float r = (rc[(a0 + 1) * 3 + b0 + 1] * (1f - fv) + rc[(a0 + 1) * 3 + b0 + 2] * fv) * (1f - fu)
                        + (rc[(a0 + 2) * 3 + b0 + 1] * (1f - fv) + rc[(a0 + 2) * 3 + b0 + 2] * fv) * fu;
                int v = (row + pad) * n + col + pad;
                rmm[v] = r;
                if (state[v] != FineDrainage.OPEN) continue;
                w[v] = px2 * r / 1000f / (float) HydroNetwork.YEAR_S;
                wa[v] = 1f;
            }
        }
        // the main stem up to a crossing: through the pixels the most of the cell's own ground drains through
        DrainBase d = new DrainBase();
        d.state = state; d.outLevel = outLevel; d.river = river; d.f = f; d.sinkPonds = sinkPonds; d.sinkPondsFirst = firstPonds; d.sinks = sinks;
        d.rank = rank; d.rmm = rmm; d.w = w; d.wa = wa; d.geo = FineDrainage.accumulate(f, wa);
        return d;
    }

    /**
     * Relief version 7: whether water at window pixel v, following flood f, leaves cell (ci, cj)
     * by side k.
     */
    /**
     * Relief version 7: for a stream coming in over side k at {@code along} where the ground sends
     * it straight back, the lowest open pixel at most {@link #STREAM_SHIFT_PX} pixels along and
     * {@link #STREAM_RETURN_PX} pixels further in whose course does not leave by side k (ties to
     * the nearer one) and whose ground lies no higher than {@code top}, or -1 if there is none.
     * Only the cell's own ground and flood decide it.
     */
    private static int awayFrom(FineDrainage.Flood f, float[] z, byte[] state, int ci, int cj, FineGround fg,
                                int k, int along, float top, int dMin) {
        int cells = HydroNetwork.CELL;
        int base = k < 2 ? cj * cells : ci * cells;
        int best = -1;
        float bz = Float.MAX_VALUE;
        int bd = Integer.MAX_VALUE;
        for (int d = dMin; d <= STREAM_EDGE_PX + STREAM_RETURN_PX; d++) {
            for (int o = -STREAM_SHIFT_PX; o <= STREAM_SHIFT_PX; o++) {
                int a = along + o;
                if (a < base + STREAM_EDGE_PX || a > base + cells - 1 - STREAM_EDGE_PX) continue;
                int v = inflowPixel(ci, cj, fg, k, a, d);
                if (state[v] != FineDrainage.OPEN || z[v] > top || leavesBy(f, v, k, ci, cj, fg)) continue;
                int dist = Math.abs(o) + d;
                if (z[v] < bz || (z[v] == bz && dist < bd)) {
                    best = v;
                    bz = z[v];
                    bd = dist;
                }
            }
        }
        return best;
    }

    private static boolean leavesBy(FineDrainage.Flood f, int v, int k, int ci, int cj, FineGround fg) {
        int cells = HydroNetwork.CELL, n = fg.n, pad = FineGround.PAD;
        for (int guard = 0; guard < f.count; guard++) {
            int r = f.rec[v];
            if (r < 0) return false;
            int y = r / n - pad, x = r % n - pad;
            if (y < 0 || x < 0 || y >= cells || x >= cells) return (y < 0 ? 0 : y >= cells ? 1 : x < 0 ? 2 : 3) == k;
            v = r;
        }
        return false;
    }

    /**
     * Relief version 7: the level (m) a stream crosses the cell's edge at, leaving by window pixel
     * v: {@link #incision} (of the smallest stream) below the lower of the pixels either side of the
     * edge, or lower where the ground up the main stem above it ({@link #STREAM_LEVEL_PX} pixels,
     * through the pixels the most of the cell's own ground drains through) lies lower still, so
     * the stream is not held above the ground it comes down, by at most {@link #STREAM_BREACH_M}.
     * The ground and the flood alone decide it, not what comes in from the neighbours, so the
     * cell and its tables agree.
     */
    private static float streamCrossingLevel(FineDrainage.Flood f, float[] z, float[] geo, int v, int n) {
        float inc = incision(0f);
        float edge = Math.min(z[v], z[f.rec[v]]) - inc;
        float low = z[v];
        int cur = v;
        for (int s = 0; s < STREAM_LEVEL_PX; s++) {
            int up = -1, row = cur / n, col = cur % n;
            for (int d = 0; d < 8; d++) {
                int r = row + NEIGHBOUR_R[d], c = col + NEIGHBOUR_C[d];
                if (r < 0 || c < 0 || r >= n || c >= n) continue;
                int u = r * n + c;
                if (f.rec[u] != cur || geo[u] <= 0f) continue;
                if (up < 0 || geo[u] > geo[up] || (geo[u] == geo[up] && u < up)) up = u;
            }
            if (up < 0) break;
            cur = up;
            low = Math.min(low, z[cur]);
        }
        return Math.max(edge - STREAM_BREACH_M, Math.min(edge, low - inc));
    }

    /**
     * Relief version 7: makes outlets of the hollows of the window's ground (as flood f fills them)
     * that reach into the cell, deeper than a stream cuts through
     * ({@link #STREAM_BREACH_M}), with no room for a pond (larger than {@link #POND_MAX_PX},
     * deeper than {@link #RIDGE_POND_M} or reaching within {@link #POND_EDGE_PX} of the cell's
     * edges): the water running into one ends there, in a pond {@link #SINK_POND_M} deep at its
     * lowest point where that fits ({@code ponds}), else at that point, in a small pool
     * ({@link #pool}). The ground alone decides, so the cell and its tables agree.
     *
     * @return how many hollows were made outlets
     */
    private static int sinkHollows(int ci, int cj, FineGround fg, FineDrainage.Flood f, byte[] state, float[] outLevel,
                                   boolean[] scratch, List<Lake> ponds) {
        int cells = HydroNetwork.CELL, n = fg.n, nn = n * n, pad = FineGround.PAD;
        float[] z = fg.g;
        boolean[] seen = new boolean[nn];
        int[] queue = new int[nn];
        List<Integer> pits = new ArrayList<>();
        for (int v0 = 0; v0 < nn; v0++) {
            if (seen[v0] || state[v0] != FineDrainage.OPEN || !(f.fill[v0] > z[v0])) continue;
            float level = f.fill[v0];
            int head = 0, tail = 0, pit = v0;
            boolean nearEdge = false, inCell = false;
            seen[v0] = true;
            queue[tail++] = v0;
            while (head < tail) {
                int v = queue[head++];
                if (z[v] < z[pit] || (z[v] == z[pit] && v < pit)) pit = v;
                int y = v / n - pad, x = v % n - pad;
                if (y < POND_EDGE_PX || x < POND_EDGE_PX || y >= cells - POND_EDGE_PX || x >= cells - POND_EDGE_PX) nearEdge = true;
                inCell |= y >= 0 && x >= 0 && y < cells && x < cells;
                int row = v / n, col = v % n;
                for (int d = 0; d < 8; d++) {
                    int r = row + NEIGHBOUR_R[d], c = col + NEIGHBOUR_C[d];
                    if (r < 0 || c < 0 || r >= n || c >= n) continue;
                    int u = r * n + c;
                    if (seen[u] || state[u] != FineDrainage.OPEN || f.fill[u] != level || !(level > z[u])) continue;
                    seen[u] = true;
                    queue[tail++] = u;
                }
            }
            float depth = level - z[pit];
            int py = pit / n - pad, px = pit % n - pad;
            // (one that reaches into the cell with its lowest point over the edge, or just over it,
            // too: the cells either side both end their streams in it, rather than one sending them
            // over the edge into a hollow they could only leave by a trench)
            int e = STREAM_EDGE_PX + 1;
            if (depth <= STREAM_BREACH_M || !inCell && (py < -e || px < -e || py >= cells + e || px >= cells + e)) continue;
            if (!nearEdge && tail <= POND_MAX_PX && depth <= RIDGE_POND_M) continue;   // a pond fills it
            pits.add(pit);
        }
        for (int pit : pits) {
            float level = z[pit] + SINK_POND_M;
            int[] px = hollowPixels(fg, state, pit, level, scratch, null, SINK_EDGE_PX);
            if (px != null) {
                for (int v : px) {
                    state[v] = FineDrainage.SEED;
                    outLevel[v] = level;
                }
                ponds.add(windowLake(ci, cj, fg, px, level));
            } else {
                state[pit] = FineDrainage.SEED;
            }
        }
        return pits.size();
    }

    /** Relief version 7: marks the window's pixels on reach r's channel as outlets, with its water level. */
    private static void rasterise(Reach r, FineGround fg, byte[] state, float[] outLevel, boolean[] river) {
        int n = fg.n;
        for (int k = 0; k + 1 < r.n; k++) {
            float ai = r.i[k] - fg.fi, aj = r.j[k] - fg.fj, bi = r.i[k + 1] - fg.fi, bj = r.j[k + 1] - fg.fj;
            float rad = Math.max(0.75f, 0.5f * (r.halfWidth[k] + r.halfWidth[k + 1]) / RES);
            int y0 = Math.max(0, (int) Math.floor(Math.min(ai, bi) - rad)), y1 = Math.min(n - 1, (int) Math.ceil(Math.max(ai, bi) + rad));
            int x0 = Math.max(0, (int) Math.floor(Math.min(aj, bj) - rad)), x1 = Math.min(n - 1, (int) Math.ceil(Math.max(aj, bj) + rad));
            float di = bi - ai, dj = bj - aj, l2 = di * di + dj * dj;
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    float py = y + 0.5f, px = x + 0.5f;
                    float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((py - ai) * di + (px - aj) * dj) / l2)) : 0f;
                    float ey = ai + t * di - py, ex = aj + t * dj - px;
                    if (ey * ey + ex * ex > rad * rad) continue;
                    int v = y * n + x;
                    state[v] = FineDrainage.SEED;
                    river[v] = true;
                    float l = r.level[k] + t * (r.level[k + 1] - r.level[k]);
                    outLevel[v] = Float.isNaN(outLevel[v]) ? l : Math.min(outLevel[v], l);
                }
            }
        }
    }

    /**
     * Relief version 7: the window pixel {@code depth} pixels in from side k of cell (ci, cj),
     * at absolute pixel {@code along} along that side.
     */
    private static int inflowPixel(int ci, int cj, FineGround fg, int k, int along, int depth) {
        int cells = HydroNetwork.CELL;
        int i, j;
        switch (k) {
            case 0 -> { i = ci * cells + depth; j = along; }
            case 1 -> { i = ci * cells + cells - 1 - depth; j = along; }
            case 2 -> { i = along; j = cj * cells + depth; }
            default -> { i = along; j = cj * cells + cells - 1 - depth; }
        }
        return (i - fg.i0) * fg.n + (j - fg.j0);
    }

    /** Relief version 7: how far (pixels) window pixel v lies in from side k of cell (ci, cj). */
    private static int edgeDepth(int v, int k, FineGround fg, int ci, int cj) {
        int cells = HydroNetwork.CELL;
        int i = fg.i0 + v / fg.n - ci * cells, j = fg.j0 + v % fg.n - cj * cells;
        return switch (k) {
            case 0 -> i;
            case 1 -> cells - 1 - i;
            case 2 -> j;
            default -> cells - 1 - j;
        };
    }

    /** Relief version 7: the point (local samples) on side k of the cell at the middle of absolute pixel {@code along}. */
    private static float[] edgePoint(int ci, int cj, int k, int along) {
        int cells = HydroNetwork.CELL;
        return switch (k) {
            case 0 -> new float[]{0f, (along - cj * cells + 0.5f) / LC};
            case 1 -> new float[]{CL, (along - cj * cells + 0.5f) / LC};
            case 2 -> new float[]{(along - ci * cells + 0.5f) / LC, 0f};
            default -> new float[]{(along - ci * cells + 0.5f) / LC, CL};
        };
    }

    /** Local sample row of the middle of window pixel v. */
    private static float sampleR(int ci, FineGround fg, int v) {
        return (fg.fi + v / fg.n + 0.5f) / LC - in(ci) * CL;
    }

    /** Local sample column of the middle of window pixel v. */
    private static float sampleC(int cj, FineGround fg, int v) {
        return (fg.fj + v % fg.n + 0.5f) / LC - in(cj) * CL;
    }

    /**
     * Relief version 7: a pond filling the hollow of the window's ground around pixel pit up to
     * level, or null where it would be larger than {@link #POND_MAX_PX}, come within
     * {@link #POND_EDGE_PX} of the cell's edges, touch other water or a river, or (given
     * {@code lvAt}) drown the channel of a stream already laid.
     */
    private static Lake pondInWindow(int ci, int cj, FineGround fg, byte[] state, int pit, float level, boolean[] scratch, float[] lvAt) {
        int[] px = hollowPixels(fg, state, pit, level, scratch, lvAt, POND_EDGE_PX);
        return px == null ? null : windowLake(ci, cj, fg, px, level);
    }

    /**
     * Relief version 7: the window pixels of the hollow around pit below level (see
     * {@link #pondInWindow}), or null where they come within {@code edge} pixels of the cell's edges.
     * {@code scratch} (a window's worth, all false) is left all false.
     */
    private static int[] hollowPixels(FineGround fg, byte[] state, int pit, float level, boolean[] scratch, float[] lvAt, int edge) {
        int cells = HydroNetwork.CELL, n = fg.n, pad = FineGround.PAD;
        int[] queue = new int[64];
        int head = 0, tail = 0;
        boolean ok = true;
        scratch[pit] = true;
        queue[tail++] = pit;
        while (head < tail && ok) {
            int v = queue[head++];
            int y = v / n - pad, x = v % n - pad;
            if (y < edge || x < edge || y >= cells - edge || x >= cells - edge
                    || state[v] != FineDrainage.OPEN || (lvAt != null && !Float.isNaN(lvAt[v]))) {
                ok = false;
                break;
            }
            for (int d = 0; d < 8; d++) {
                int u = v + NEIGHBOUR_R[d] * n + NEIGHBOUR_C[d];
                if (scratch[u] || fg.g[u] >= level) continue;
                if (tail >= POND_MAX_PX) {
                    ok = false;
                    break;
                }
                scratch[u] = true;
                if (tail == queue.length) queue = Arrays.copyOf(queue, 2 * tail);
                queue[tail++] = u;
            }
        }
        for (int t = 0; t < tail; t++) scratch[queue[t]] = false;
        return ok ? Arrays.copyOf(queue, tail) : null;
    }

    /** Relief version 7: a pond of cell (ci, cj) over window pixels px, up to level. */
    private static Lake windowLake(int ci, int cj, FineGround fg, int[] px, float level) {
        int cells = HydroNetwork.CELL, n = fg.n, pad = FineGround.PAD;
        int[] own = new int[px.length];
        for (int k = 0; k < px.length; k++) own[k] = (px[k] / n - pad) * cells + px[k] % n - pad;
        return Lake.pond(ci, cj, level, own, own.length);
    }

    private Tree tree(Grid grid, List<Crossing> entries, Crossing exit, int mode, float qOut, float srcQ, boolean headwater) {
        Tree t = new Tree(grid, entries, exit, mode, qOut, srcQ);
        t.headwater = headwater;
        return t;
    }

    /** Where the water gets to at the exit when it keeps to the valley floor (the bottom of a gorge). */
    private static float gorgeNatural(Tree probe) {
        probe.gorge = true;
        return probe.naturalLevel();
    }

    // ------------------------------------------------------------------
    // Crossings
    // ------------------------------------------------------------------

    /** Ground (m) along one edge of the cell at sample k: the mean of the samples on either side. */
    private static float edgeGround(float[] g, int side, int k) {
        return switch (side) {
            case 0 -> 0.5f * (g[k + 1] + g[GS + k + 1]);
            case 1 -> 0.5f * (g[CL * GS + k + 1] + g[(CL + 1) * GS + k + 1]);
            case 2 -> 0.5f * (g[(k + 1) * GS] + g[(k + 1) * GS + 1]);
            default -> 0.5f * (g[(k + 1) * GS + CL] + g[(k + 1) * GS + CL + 1]);
        };
    }

    /**
     * Places the crossings of one edge. Both cells sharing the edge see the same flows across it
     * and the same ground along it, so they place the crossings alike. Water going down/right is
     * placed first; water going the other way (rare) keeps clear of it.
     */
    private void placeCrossings(int ci, int cj, float[] g, int side, Crossing in, Crossing out) {
        if (in == null && out == null) return;
        // global identity of the edge: horizontal edges by (row boundary, column), vertical by (row, column boundary)
        boolean horizontal = side <= 1;
        int ea = horizontal ? ci + (side == 1 ? 1 : 0) : ci;
        int eb = horizontal ? cj : cj + (side == 3 ? 1 : 0);
        // "forward" is down (horizontal edge) or right (vertical edge)
        boolean outForward = side == 1 || side == 3;
        Crossing fwd = outForward ? out : in, back = outForward ? in : out;
        int kf = -100;
        if (fwd != null) {
            kf = bestK(g, side, ea, eb, horizontal, -100, band(fwd.q));
            fwd.k = kf;
            fwd.ground = fwd.level = edgeGround(g, side, kf);
        }
        if (back != null) {
            back.k = bestK(g, side, ea, eb, horizontal, kf, band(back.q));
            back.ground = back.level = edgeGround(g, side, back.k);
        }
    }

    /**
     * The lowest stretch of the edge. A crossing keeps {@code kMin} samples from the corners, so its
     * straight corridor (and the banks it carves) never reaches the cell's other edges.
     */
    private int bestK(float[] g, int side, int ea, int eb, boolean horizontal, int avoid, int kMin) {
        float best = Float.MAX_VALUE;
        int bk = CL / 2;
        float mid = (CL - 1) / 2f;
        for (int k = kMin; k <= CL - 1 - kMin; k++) {
            if (avoid > -100 && Math.abs(k - avoid) < 6) continue;
            float t = (k - mid) / mid;
            float s = edgeGround(g, side, k) + 8f * t * t * t * t
                    + 4f * hash01(ea * 2 + (horizontal ? 0 : 1), wc(eb, 1), k);
            if (s < best) {
                best = s;
                bk = k;
            }
        }
        return bk;
    }

    /**
     * Relief version 7: moves the crossings of a cell's final rivers to the lowest pass of the
     * finished ground across their edges ({@link #bandCrossing}). Water going down or right is
     * placed first and water going the other way keeps clear of it, as {@link #placeCrossings}
     * does, so the cell beyond places them alike.
     */
    private void fineCrossings(FineGround fg, int ci, int cj, Crossing[] in, Crossing[] out) {
        fineCrossings(fg.g, fg.i0, fg.j0, fg.n, ci, cj, in, out);
    }

    /** As above, on the finished ground g in rows of {@code wide} pixels from (i0, j0) on, which holds the bands along the edges the crossings lie on. */
    private void fineCrossings(float[] g, int i0, int j0, int wide, int ci, int cj, Crossing[] in, Crossing[] out) {
        for (int side = 0; side < 4; side++) {
            if (in[side] == null && out[side] == null) continue;
            boolean outForward = side == 1 || side == 3;
            Crossing fwd = outForward ? out[side] : in[side], back = outForward ? in[side] : out[side];
            float avoid = Float.NaN;
            if (fwd != null && bandCrossing(g, i0, j0, wide, ci, cj, fwd, Float.NaN)) avoid = fwd.fk;
            if (back != null) bandCrossing(g, i0, j0, wide, ci, cj, back, avoid);
        }
    }

    /**
     * Relief version 7: places crossing c at the lowest pass of the finished ground across its
     * edge: over a band {@link #BAND_PX} pixels either side of the edge (laid out in absolute
     * pixel coordinates, and keeping {@link #band} samples from the cell's corners as the crossings
     * of the low-frequency ground do), the way from the upstream side's far row to the downstream
     * side's far row that climbs least, crossing the edge where that way does. The water stands
     * there {@link #incision} below the graded profile of that way ({@link LongProfile#atEdge}). The cell
     * on the other side of the edge works out the same from its own window of the finished ground,
     * which matches this one across the band bit for bit. The sample index along the edge follows,
     * so the low-frequency routing starts and ends where the crossing now lies.
     *
     * @param avoidK a crossing already on the edge (local samples along it) to keep six samples
     *               clear of, or NaN
     * @return whether the crossing was placed
     */
    private boolean bandCrossing(float[] g, int i0, int j0, int wide, int ci, int cj, Crossing c, float avoidK) {
        int cells = HydroNetwork.CELL, side = c.side;
        boolean horizontal = side <= 1;
        int line = horizontal ? (ci + (side == 1 ? 1 : 0)) * cells : (cj + (side == 3 ? 1 : 0)) * cells;
        int base = horizontal ? cj * cells : ci * cells;
        int kMin = band(c.q);
        int a0 = base + kMin * LC + 2, a1 = base + (CL - kMin) * LC - 2;
        int cols = a1 - a0, rows = 2 * BAND_PX;
        if (cols < 4) return false;
        boolean forward = c.out == (side == 1 || side == 3);
        int r0 = line - BAND_PX;
        float[] z = new float[rows * cols];
        for (int r = 0; r < rows; r++) {
            for (int a = 0; a < cols; a++) {
                int ii = horizontal ? r0 + r : a0 + a, jj = horizontal ? a0 + a : r0 + r;
                z[r * cols + a] = g[(ii - i0) * wide + (jj - j0)];
            }
        }
        int avoidLo = -1, avoidHi = -1;
        if (!Float.isNaN(avoidK)) {
            int mid = Math.round(avoidK * LC) + base - a0;
            avoidLo = mid - 6 * LC;
            avoidHi = mid + 6 * LC;
        }
        int[] cross = new int[1];
        int[] path = FineDrainage.bandPath(z, rows, cols, forward, seed, r0, a0, !horizontal, avoidLo, avoidHi, cross);
        if (path == null) return false;
        float[] way = new float[path.length];
        for (int t = 0; t < path.length; t++) way[t] = z[path[t]];
        int along = a0 + path[cross[0]] % cols;
        c.fine = true;
        c.fk = (along - base + 0.5f) / LC;
        c.flevel = LongProfile.atEdge(way, cross[0], c.q) - incision(c.q);
        c.k0 = c.k;
        c.k = Math.max(kMin, Math.min(CL - 1 - kMin, (int) Math.floor(c.fk)));
        return true;
    }

    // ------------------------------------------------------------------
    // Valley-floor routing inside the cell
    // ------------------------------------------------------------------

    /** The cell's elevation grid and the nodes a river may use away from the edges. */
    private final class Grid {
        final float[] g;
        final int lo, hi;     // allowed node rows/columns
        final int ci, cj;
        /** The cell, counted from where the positions are ({@link #frame}). */
        final int fi, fj;
        final float gMin;
        /** The finished elevation the final rivers are laid on (terrain version 3), else null. */
        FineGround fine;
        /**
         * Terrain version 4, on the finished ground: trees waiting to lay their rivers on it until
         * every tree of the cell has filled its lakes, so each river meets all of them; else null.
         */
        List<Runnable> pending;
        /** The cell's lakes (terrain version 4, on the finished ground). */
        List<Lake> lakes = List.of();
        /** Whether the cell or one beside it is sea in the drainage network (terrain version 4). */
        boolean coast;
        /** Diagnostics: what {@link Tree#aroundHills} did (terrain version 5). */
        final StringBuilder hills = new StringBuilder();
        /**
         * Diagnostics (relief version 7): trees laid down the finished ground, laid as before, laid
         * down the ground through a gorge, and ponds filled.
         */
        int onFloors, fallbacks, gorgeTrees, ponds, ridges, perched, filled;
        private Water water;

        /** Whether each body of {@link #water()} is the open sea: 0 not yet known, 1 yes, 2 no. */
        private byte[] openBody;

        /** Whether the finished ground of the cell itself holds sea (a few hectares below sea level). */
        boolean fineSea() {
            if (fine == null) return false;
            int pad = FineGround.PAD, cells = HydroNetwork.CELL, wetPx = 0;
            for (int row = 0; row < cells; row += 2) {
                for (int col = 0; col < cells; col += 2) {
                    if (fine.g[(row + pad) * fine.n + col + pad] < 0f && ++wetPx >= 64) return true;
                }
            }
            return false;
        }

        private FineGround shore;
        private boolean[] dips;

        /**
         * The side of the shore the ground lies on as the blocks are drawn: below 0 for the sea
         * ({@link CoastStep#shoreSide}).
         */
        FineGround shore() {
            if (shore == null) {
                int n = fine.n;
                float[][] rows = new float[n][];
                for (int r = 0; r < n; r++) rows[r] = Arrays.copyOfRange(fine.g, r * n, (r + 1) * n);
                rows = CoastStep.shoreSide(rows, n, n);
                float[] side = new float[n * n];
                for (int r = 0; r < n; r++) System.arraycopy(rows[r], 0, side, r * n, n);
                boolean[] d = new boolean[n * n];
                CoastStep.patches(side, n, n, d);
                dips = d;
                shore = new FineGround(side, fine.i0, fine.j0, n);
            }
            return shore;
        }

        /**
         * Whether the sea as the blocks are drawn covers native position (i, j): water joined to the
         * open sea, not a dip in the land behind it (the shore's own test, {@link CoastStep#patches};
         * the margin around the cell is wider than the longest dip, so one that starts in the cell
         * lies whole in the ground looked at).
         */
        boolean drawnSea(float i, float j) {
            FineGround s = shore();
            if (s.atCubic(i, j) >= 0f) return false;
            int y0 = (int) Math.floor(i) - s.fi, x0 = (int) Math.floor(j) - s.fj;
            for (int y = Math.max(0, y0 - 1); y <= Math.min(s.n - 1, y0 + 1); y++) {
                for (int x = Math.max(0, x0 - 1); x <= Math.min(s.n - 1, x0 + 1); x++) {
                    int p = y * s.n + x;
                    if (s.g[p] < 0f && !dips[p]) return true;
                }
            }
            return false;
        }

        /** Standing water on the finished ground with all of the cell's lakes (terrain version 4). */
        Water water() {
            if (water == null) water = new Water(fine, lakes);
            return water;
        }

        /**
         * Whether body b of {@link #water()} is the open sea: somewhere in it the low-frequency
         * ground lies below sea level, or the sea lies all around for 150 m (as
         * {@code Poly.openSea} judges a vertex). Only meaningful by a coast.
         */
        boolean openSea(int b) {
            Water w = water();
            if (openBody == null) openBody = new byte[w.size.length];
            if (openBody[b - 1] == 0) {
                FineGround fg = w.fg;
                boolean open = false;
                for (int y = 0; y < fg.n && !open; y += 2) {
                    for (int x = 0; x < fg.n && !open; x += 2) {
                        if (w.body[y * fg.n + x] != b) continue;
                        float i = fg.fi + y + 0.5f, j = fg.fj + x + 0.5f;
                        open = ground(i / LC - fi * CL, j / LC - fj * CL) < 0f || fg.maxAround(i, j, 150f / RES) < 0f;
                    }
                }
                openBody[b - 1] = (byte) (open ? 1 : 2);
            }
            return openBody[b - 1] == 1;
        }

        Grid(float[] g, int band, int ci, int cj) {
            this.g = g;
            this.lo = band;
            this.hi = CL - 1 - band;
            this.ci = ci;
            this.cj = cj;
            this.fi = in(ci);
            this.fj = in(cj);
            float m = Float.MAX_VALUE;
            for (int r = lo; r <= hi; r++) for (int c = lo; c <= hi; c++) m = Math.min(m, at(r, c));
            this.gMin = m;
        }

        /** The true native row of local sample row r, for noises and the like. */
        double placeI(float r) {
            return ExactPlaces.of(ExactPlaces.of(ci * CL, r) * LC);
        }

        /** The true native column of local sample column c. */
        double placeJ(float c) {
            return ExactPlaces.of(ExactPlaces.of(cj * CL, c) * LC);
        }

        float at(int r, int c) {
            return g[(r + 1) * GS + c + 1];
        }

        /** Bilinear ground at local sample coordinates (sample centres at index + 0.5). */
        float ground(float r, float c) {
            float y = r - 0.5f + 1f, x = c - 0.5f + 1f;   // grid coordinates
            y = Math.max(0f, Math.min(GS - 1.001f, y));
            x = Math.max(0f, Math.min(GS - 1.001f, x));
            int y0 = (int) y, x0 = (int) x;
            float fy = y - y0, fx = x - x0;
            float a = g[y0 * GS + x0], b = g[y0 * GS + x0 + 1], c2 = g[(y0 + 1) * GS + x0], d = g[(y0 + 1) * GS + x0 + 1];
            return (a * (1 - fx) + b * fx) * (1 - fy) + (c2 * (1 - fx) + d * fx) * fy;
        }

        boolean allowed(int r, int c) {
            return r >= lo && r <= hi && c >= lo && c <= hi;
        }

        private float[] rim;

        /**
         * The level at which water standing at each sample would spill to the cell's outermost
         * samples: a lake there must stay below it to keep inside the cell.
         */
        float rim(int v) {
            if (rim == null) {
                int n = CL * CL;
                float[] f = new float[n];
                Arrays.fill(f, Float.MAX_VALUE);
                PriorityQueue<long[]> pq = new PriorityQueue<>((x, y) -> Long.compare(x[0], y[0]));
                for (int u = 0; u < n; u++) {
                    int r = u / CL, c = u % CL;
                    if (r == 0 || c == 0 || r == CL - 1 || c == CL - 1) {
                        f[u] = at(r, c);
                        pq.add(new long[]{sortable(f[u]), u});
                    }
                }
                while (!pq.isEmpty()) {
                    long[] e = pq.poll();
                    int u = (int) e[1];
                    if (sortable(f[u]) != e[0]) continue;
                    int ur = u / CL, uc = u % CL;
                    for (int d = 0; d < 8; d++) {
                        int vr = ur + HydroNetwork.DI[d], vc = uc + HydroNetwork.DJ[d];
                        if (vr < 0 || vc < 0 || vr >= CL || vc >= CL) continue;
                        int w = vr * CL + vc;
                        float nf = Math.max(at(vr, vc), f[u]);
                        if (nf < f[w]) {
                            f[w] = nf;
                            pq.add(new long[]{sortable(nf), w});
                        }
                    }
                }
                rim = f;
            }
            return rim[v];
        }

        /**
         * Cost of stepping onto a node: length times how far it sits above the valley floor, or, for
         * a river that must leave the cell at level {@code ref}, how far it strays from that level:
         * hollows below the exit would leave the river standing in a pond, so they cost more.
         */
        float cost(int r, int c, float len, float ref) {
            return cost(r, c, at(r, c), len, ref);
        }

        /** {@link #cost(int, int, float, float)} for a node whose water stands at {@code e}. */
        float cost(int r, int c, float e, float len, float ref) {
            float lift = e >= ref ? (e - ref) / VALLEY_H : 3f * (ref - e) / VALLEY_H;
            float wander = 0.25f * valueNoise(ci * CL + r, wc(cj * CL + c, CL));
            return len * (1f + lift) * (1f + wander);
        }
    }

    private final class Tree {
        static final int EDGE = 0, SEA = 1, SINK = 2;
        final Grid grid;
        final List<Crossing> entries;
        final Crossing exit;
        final int mode;
        final float qOut;
        final float sourceQ;
        /** Distance (samples) from the exit within which a rising river starts. */
        float[] springRange = {0.35f * CL, 0.6f * CL};
        /** The river rises in this cell: it starts at the head of its valley. */
        boolean headwater;
        /** The river leaves through a gorge below the ground at the exit, and keeps to the valley floor. */
        boolean gorge;
        /**
         * Version 4's way through a ridge where there is no other (a water gap): the path keeps
         * to ground at or above the exit level, cutting through what stands higher, and goes down
         * into hollows below it only where there is no way round them.
         */
        boolean gap;
        /** Small streams may run down side valleys into this tree's rivers (terrain version 4). */
        boolean streams;
        /** Work out the exit level from where the river gets to (a gorge cut here); otherwise it is given. */
        boolean setExit;
        /** Relief version 7: the lakes of the low-frequency routing, kept only where the tree is laid as before; else null. */
        List<Lake> coarseLakes;
        /** Relief version 7: whether the tree was laid as before (a ridge it could not be laid down the finished ground over). */
        boolean fellBack;
        /** Relief version 7: the pixel of the cell {@link #onFloor} runs a tree ending in a closed basin to, or -1 to look round its node. */
        int sinkPit = -1;
        /** Relief version 7: the pixel of the cell {@link #onFloor} did run it to, where its lake lies, or -1 where it was laid as before. */
        int endPit = -1;

        /** Relief version 7: a tree's pending emit, laid from a copy of its polylines, so it can be laid again. */
        record Emit(Tree tree, List<Poly> polys, List<Lake> lakes, List<Reach> out) implements Runnable {
            @Override
            public void run() {
                tree.emit(new ArrayList<>(polys), lakes, out);
            }
        }

        Tree(Grid grid, List<Crossing> entries, Crossing exit, int mode, float qOut, float sourceQ) {
            this.grid = grid;
            this.entries = entries;
            this.exit = exit;
            this.mode = mode;
            this.qOut = qOut;
            this.sourceQ = sourceQ;
        }

        int innerNode(Crossing c) {
            int lo = grid.lo, hi = grid.hi;
            // where the crossing's straight corridor ends
            int d = Math.max(lo, band(c.q) - 1);
            int k = Math.max(lo, Math.min(hi, c.k));
            return switch (c.side) {
                case 0 -> d * CL + k;
                case 1 -> (CL - 1 - d) * CL + k;
                case 2 -> k * CL + d;
                default -> k * CL + (CL - 1 - d);
            };
        }

        /** Boundary point and the end of the straight stretch, local sample coordinates {r0, c0, r1, c1}. */
        float[] corridor(Crossing c) {
            float d = band(c.q) - 0.5f;   // constant stretch: deeper than the crossing's carving reaches
            float k = c.fine ? c.fk : c.k + 0.5f;
            return switch (c.side) {
                case 0 -> new float[]{0f, k, d, k};
                case 1 -> new float[]{CL, k, CL - d, k};
                case 2 -> new float[]{k, 0f, k, d};
                default -> new float[]{k, CL, k, CL - d};
            };
        }

        // routing state: the level water fills each node to on its way out, the valley-floor paths
        // to the exit along which that level never rises, and where the branches start
        float[] dist, plen, fill;
        int[] next, par;
        List<Integer> targets;
        float exitLevel;
        List<Branch> branches;
        /** No way out but through a lake that would spill over the cell's edge, or a cut deeper than a gorge. */
        boolean blocked;
        /** The water follows the lowest ground met so far, whatever it cuts through, and fills no lakes. */
        boolean plain;
        /** Diagnostics: why the tree is blocked. */
        String why = "";

        void route() {
            if (branches != null) return;
            int n = CL * CL;
            targets = new ArrayList<>();
            if (mode == EDGE) {
                targets.add(innerNode(exit));
                exitLevel = exit.level;
            } else if (mode == SEA) {
                for (int r = grid.lo; r <= grid.hi; r++)
                    for (int c = grid.lo; c <= grid.hi; c++) if (grid.at(r, c) < 0f) targets.add(r * CL + c);
                if (targets.isEmpty()) targets.add(argmin());
                exitLevel = -Float.MAX_VALUE;
            } else {
                targets.add(argmin());
                exitLevel = -Float.MAX_VALUE;   // a river ending in a basin only runs down
            }
            // the water leaves no lower than the crossing (unless this works out a gorge's level)
            float floor0 = mode == EDGE && !setExit ? exitLevel : -Float.MAX_VALUE;
            float[] cut = new float[n];
            Arrays.fill(cut, CUT_MAX);
            if (gorge) for (int t : targets) cut[t] = GORGE_MAX_CUT;
            for (int it = 0; it < 6; it++) {
                flood(cut, floor0);
                descend();
                placeBranches();
                if (plain) break;
                // lakes that would spill over the cell's edge, and entries the water would have to
                // rise above: cut the way out deeper so they sit lower
                List<float[]> caps = new ArrayList<>();
                boolean[] seen = new boolean[n];
                for (Branch b : branches) {
                    if (b.entry != null && fill[b.start] > b.entry.level + 0.01f) caps.add(new float[]{b.start, b.entry.level});
                    for (int v = b.start, guard = 0; v >= 0 && !seen[v] && guard++ < n; v = next[v]) {
                        seen[v] = true;
                        float z = grid.at(v / CL, v % CL), rim = grid.rim(v) - 0.5f;
                        if (fill[v] > z + LAKE_MIN_DEPTH && fill[v] > rim) caps.add(new float[]{v, rim});
                    }
                }
                boolean changed = false;
                for (float[] cp : caps) {
                    int v = (int) cp[0];
                    float cap = cp[1];
                    if (cap < floor0 - 0.01f) {
                        // it cannot sit lower than where the river leaves: a shallow pool stays a
                        // pool in the channel, a deep one has no way out
                        if (fill[v] - Math.min(cap, grid.at(v / CL, v % CL)) > POND_MAX) {
                            blocked = true;
                            why = String.format("%s pool %.0f>%.0f at r%d c%d", b2s(v == branches.get(0).start), fill[v], cap, v / CL, v % CL);
                        }
                        continue;
                    }
                    for (int u = v, guard = 0; u >= 0 && fill[u] > cap + 1e-3f && guard++ < n; u = par[u]) {
                        float need = grid.at(u / CL, u % CL) - cap;
                        if (need > cut[u]) {
                            if (need > OUTLET_MAX_CUT && !blocked) {
                                blocked = true;
                                why = String.format("cut %.0f at r%d c%d for cap %.0f from r%d c%d (z %.0f fill %.0f)", need, u / CL, u % CL, cap,
                                        v / CL, v % CL, grid.at(v / CL, v % CL), fill[v]);
                            }
                            cut[u] = need;
                            changed = true;
                        }
                    }
                }
                if (blocked || !changed) break;
                if (it == 5) {
                    blocked = true;
                    why = "iterations";
                }
            }
            if (!branches.isEmpty() && mode == EDGE && setExit) {
                // the level the water gets to at the exit, less the fall of the rapids through the gap
                exit.level = gorgeLevel(naturalLevel(), exit.ground);
                exitLevel = exit.level;
            }
        }

        /**
         * Fills the cell from its outlets: the lowest level the water at each node must rise to on
         * its way out, where it may cut {@code cut} into the ground on the way. Nodes filled to the
         * same level spread from the outlet outwards.
         */
        private void flood(float[] cut, float floor0) {
            int n = CL * CL;
            fill = new float[n];
            par = new int[n];
            Arrays.fill(fill, Float.MAX_VALUE);
            Arrays.fill(par, -1);
            boolean[] done = new boolean[n];
            PriorityQueue<long[]> pq = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
            long seq = 0;
            for (int t : targets) {
                fill[t] = Math.max(grid.at(t / CL, t % CL) - cut[t], floor0);
                pq.add(new long[]{sortable(fill[t]), seq++, t});
            }
            while (!pq.isEmpty()) {
                long[] e = pq.poll();
                int u = (int) e[2];
                if (done[u]) continue;
                done[u] = true;
                int ur = u / CL, uc = u % CL;
                for (int d = 0; d < 8; d++) {
                    int vr = ur + HydroNetwork.DI[d], vc = uc + HydroNetwork.DJ[d];
                    if (!grid.allowed(vr, vc)) continue;
                    int v = vr * CL + vc;
                    if (done[v]) continue;
                    float f = Math.max(grid.at(vr, vc) - cut[v], fill[u]);
                    if (f < fill[v]) {
                        fill[v] = f;
                        par[v] = u;
                        pq.add(new long[]{sortable(f), seq++, v});
                    }
                }
            }
        }

        /**
         * Cost of a water gap's step onto ground at {@code z}: the depth of the cut through ground
         * above the exit level, and far more for a hollow below it, where the water would stand
         * above the ground.
         */
        private float gapCost(float z, float len, float ref) {
            float lift = z >= ref ? (z - ref) / VALLEY_H : 40f * (ref - z) / VALLEY_H;
            return len * (1f + lift);
        }

        /** Cheapest valley-floor paths to the outlets along which the water never has to rise. */
        private void descend() {
            int n = CL * CL;
            dist = new float[n];
            plen = new float[n];
            next = new int[n];
            Arrays.fill(dist, Float.MAX_VALUE);
            Arrays.fill(next, -1);
            PriorityQueue<long[]> pq = new PriorityQueue<>((x, y) -> Long.compare(x[0], y[0]));
            for (int t : targets) {
                dist[t] = 0f;
                plen[t] = 0f;
                pq.add(new long[]{0L, t});
            }
            float ref = mode == EDGE && (!gorge || gap) ? exitLevel : grid.gMin;
            while (!pq.isEmpty()) {
                long[] e = pq.poll();
                int u = (int) e[1];
                if (sortable(dist[u]) != e[0]) continue;
                int ur = u / CL, uc = u % CL;
                for (int d = 0; d < 8; d++) {
                    int vr = ur + HydroNetwork.DI[d], vc = uc + HydroNetwork.DJ[d];
                    if (!grid.allowed(vr, vc)) continue;
                    int v = vr * CL + vc;
                    // water would flow uphill from v to u (a water gap's level follows its path instead)
                    if (!gap && fill[v] < fill[u] - 1e-3f) continue;
                    float len = (HydroNetwork.DI[d] != 0 && HydroNetwork.DJ[d] != 0) ? 1.4142f : 1f;
                    float z = grid.at(vr, vc);
                    float nd = dist[u] + (gap ? gapCost(z, len, ref) : grid.cost(vr, vc, gorge ? z : Math.max(z, fill[v]), len, ref));
                    if (nd < dist[v]) {
                        dist[v] = nd;
                        plen[v] = plen[u] + len;
                        next[v] = u;
                        pq.add(new long[]{sortable(nd), v});
                    }
                }
            }
        }

        /** Branch starts: entry corridors, or a spring for a river rising in this cell. */
        private void placeBranches() {
            branches = new ArrayList<>();
            for (Crossing c : entries) branches.add(new Branch(innerNode(c), c.q, c.level, c));
            if (sourceQ > 0f) {
                int s = spring(plen, exitLevel);
                branches.add(new Branch(s, 0.3f * sourceQ, grid.at(s / CL, s % CL), null));
            }
        }

        /**
         * How badly the way to the exit is barred: {@link #BLOCKED} where there is none, else the
         * deepest pool the water would stand in behind the exit sill (m).
         */
        float badness() {
            route();
            return blocked ? BLOCKED : pondDepth();
        }

        /** Deepest pool the water would stand in behind the exit sill (m); 0 for a river that only runs down. */
        float pondDepth() {
            route();
            return mode == EDGE && !branches.isEmpty() ? probePond(branches, next, exitLevel) : 0f;
        }

        /**
         * For a water gap: the deepest water standing above the ground on the way (m) and the
         * deepest cut through the ground (m), with the levels {@link #build} gives the water.
         */
        float[] gapFit() {
            route();
            float pond = 0f, cutDepth = 0f;
            if (blocked) return new float[]{Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY};
            for (Branch b : branches) {
                float cm = b.startLevel;
                int v = b.start, guard = 0;
                while (v >= 0 && guard++ < CL * CL) {
                    float z = grid.at(v / CL, v % CL);
                    cm = Math.min(cm, z);
                    float l = Math.max(cm, exitLevel);
                    pond = Math.max(pond, l - z);
                    cutDepth = Math.max(cutDepth, z - l);
                    v = next[v];
                }
            }
            return new float[]{pond, cutDepth};
        }

        /** The lowest level the water has fallen to by the time it gets to the exit. */
        float naturalLevel() {
            route();
            float natural = Float.MAX_VALUE;
            for (Branch b : branches) natural = Math.min(natural, reachedLevel(b, next));
            return natural;
        }

        /**
         * Builds the reaches and lakes of this tree; returns the deepest water above the ground on
         * its way (m), or infinity where it has no way out.
         */
        float build(List<Reach> outReaches, List<Lake> outLakes) {
            route();
            int n = CL * CL;
            if (branches.isEmpty()) return 0f;
            if (blocked) return Float.POSITIVE_INFINITY;
            boolean v7 = fineDrainage() && grid.fine != null;
            // (relief version 7: the cell's streams come from its whole ground, after its rivers)
            if (streams && WorldTerrain.riverHierarchy() && grid.fine != null && !v7) addStreams();
            branches.sort((x, y) -> Float.compare(y.q, x.q));

            float sumIn = 0f, lref = 1f;
            float[] accum = new float[n];
            float[] lvl = new float[n];
            Arrays.fill(lvl, Float.MAX_VALUE);
            float pond = 0f;
            for (Branch b : branches) {
                b.path = trace(b.start, next);
                sumIn += b.q;
                lref = Math.max(lref, plen[b.start]);
                int pl = b.path.length;
                float[] lv = new float[pl];
                float cm = b.startLevel;
                for (int k = 0; k < pl; k++) {
                    int v = b.path[k];
                    accum[v] += b.q;
                    float z = grid.at(v / CL, v % CL);
                    cm = Math.min(cm, z);
                    lv[k] = plain ? Math.max(cm, exitLevel) : Math.max(cm, fill[v]);
                    pond = Math.max(pond, lv[k] - z);
                }
                if (mode == EDGE && gorge) rapids(b.path, lv, plen, exitLevel);
                for (int k = 0; k < pl; k++) lvl[b.path[k]] = Math.min(lvl[b.path[k]], lv[k]);
            }
            if (!plain && v7) {
                // (relief version 7: lakes come from the finished ground the rivers are laid on,
                // these only where a tree is laid as before)
                coarseLakes = new ArrayList<>();
                collectLakes(lvl, coarseLakes);
            } else if (!plain) {
                collectLakes(lvl, outLakes);
            }
            float[] qn = new float[n];
            for (int v = 0; v < n; v++) {
                if (accum[v] <= 0f) continue;
                float w = Math.max(0f, Math.min(1f, 1f - plen[v] / lref));
                qn[v] = Math.max(0.25f * accum[v], accum[v] + (qOut - sumIn) * w);
            }

            // smoothed node positions along the tree
            float[] pr = new float[n], pc = new float[n];
            int[] up = new int[n];
            Arrays.fill(up, -1);
            boolean[] fixed = new boolean[n];
            for (Branch b : branches) {
                fixed[b.start] = true;
                for (int k = 0; k + 1 < b.path.length; k++) {
                    int v = b.path[k], d = b.path[k + 1];
                    if (up[d] < 0 || accum[v] > accum[up[d]]) up[d] = v;
                }
            }
            for (int t : targets) fixed[t] = true;
            for (int v = 0; v < n; v++) {
                pr[v] = v / CL + 0.5f;
                pc[v] = v % CL + 0.5f;
            }
            for (int it = 0; it < 3; it++) {
                float[] nr = pr.clone(), nc = pc.clone();
                for (int v = 0; v < n; v++) {
                    if (accum[v] <= 0f || fixed[v] || up[v] < 0 || next[v] < 0) continue;
                    nr[v] = 0.5f * pr[v] + 0.25f * (pr[up[v]] + pr[next[v]]);
                    nc[v] = 0.5f * pc[v] + 0.25f * (pc[up[v]] + pc[next[v]]);
                }
                pr = nr;
                pc = nc;
            }

            // polylines: the largest branch runs to the exit, the others to where they join
            boolean[] emitted = new boolean[n];
            int[] owner = new int[n];
            List<Poly> polys = new ArrayList<>();
            for (Branch b : branches) {
                int stop = b.path.length - 1;
                boolean joins = false;
                for (int k = 1; k < b.path.length; k++) {
                    if (emitted[b.path[k]]) {
                        stop = k;
                        joins = true;
                        break;
                    }
                }
                Poly p = new Poly();
                p.entryC = b.entry;
                if (b.entry != null) {
                    float[] cor = corridor(b.entry);
                    p.add(cor[0], cor[1], b.entry.level, b.entry.q, true);
                    p.add(cor[2], cor[3], b.entry.level, b.entry.q, true);
                }
                p.interiorStart = p.size();
                for (int k = 0; k <= stop; k++) {
                    int v = b.path[k];
                    // (terrain version 4) a tributary's mouth carries its own water, not the river's
                    // below the confluence, so it is no wider than the tributary
                    float qv = joins && k == stop && WorldTerrain.riverHierarchy() ? qn[b.path[stop - 1]] : qn[v];
                    p.add(pr[v], pc[v], lvl[v], qv, false);
                }
                p.interiorEnd = p.size() - 1;
                if (joins) {
                    p.joins = owner[b.path[stop]];
                } else if (mode == EDGE) {
                    p.exitC = exit;
                    float[] cor = corridor(exit);
                    p.add(cor[2], cor[3], exit.level, exit.q, true);
                    p.add(cor[0], cor[1], exit.level, exit.q, true);
                }
                for (int k = 0; k < stop; k++) {
                    emitted[b.path[k]] = true;
                    owner[b.path[k]] = polys.size();
                }
                if (!joins) {
                    emitted[b.path[stop]] = true;
                    owner[b.path[stop]] = polys.size();
                }
                polys.add(p);
            }

            if (grid.pending != null) {
                // version 4: laid on the ground once every tree of the cell has filled its lakes
                if (v7) grid.pending.add(new Emit(this, new ArrayList<>(polys), outLakes, outReaches));
                else grid.pending.add(() -> emit(polys, outLakes, outReaches));
                return pond;
            }
            if (grid.fine != null) {
                layOnGround(polys, outLakes, outReaches);
            } else {
                for (Poly p : polys) p.smooth(2);
                for (Poly p : polys) p.meander();
                for (Poly p : polys) if (p.joins >= 0) p.snapTo(polys.get(p.joins));
                for (Poly p : polys) {
                    Reach r = p.toReach();
                    if (r != null) outReaches.add(r);
                }
            }
            if (mode == SINK && !playa()) {
                Reach lake = lake(targets.get(0), qOut);
                if (lake != null) outReaches.add(lake);
            }
            return pond;
        }

        /**
         * Terrain version 4: lays the polylines on the finished ground with every lake of the cell
         * known. A river ending in a closed basin ends in the water standing there if it meets
         * any, else in a small round lake.
         */
        void emit(List<Poly> polys, List<Lake> lakes, List<Reach> out) {
            layOnGround(polys, lakes, out);
            if (mode != SINK || playa()) return;
            int t = targets.get(0);
            float ti = (grid.fi * CL + endRow(t)) * LC, tj = (grid.fj * CL + endCol(t)) * LC;
            if (polys.get(0).endedInWater || grid.water().at(ti, tj, WATER_MIN_PIXELS) != 0) return;
            if (com.github.xandergos.terraindiffusionmc.world.WorldRelief.basins() && grid.fine != null) {
                Lake lk = balanceLake(t, qOut, lakes);
                if (lk != null) {
                    lakes.add(lk);
                    grid.water = null;
                    grid.openBody = null;
                    return;
                }
            }
            Reach lake = lake(t, qOut);
            if (lake != null) out.add(lake);
        }

        /**
         * Terrain version 3: lays the polylines on the finished ground (valley floors, levels a
         * little below the ground), smooths their bends and makes their reaches, with deltas.
         * Tributaries end on the stream they join once that stream's levels are settled. Since
         * terrain version 4 a tributary ends where it first reaches its river, and the river is
         * lowered there if it would stand above the tributary's mouth ({@link Poly#lowerFor}).
         */
        void layOnGround(List<Poly> polys, List<Lake> lakes, List<Reach> out) {
            int first = out.size();
            if (fineDrainage() && grid.fine != null) {
                String why = onFloor(polys, lakes, out);
                if (why == null) return;
                if (why.startsWith("gorge") || why.startsWith("no levels")) {
                    // a ridge the water cannot get over, but by a canyon: the rivers coming in end
                    // in lakes in the hollows their way runs into (or leave by the exit where the
                    // ground takes them there), and the river below rises again in the valley that
                    // drains to the exit, as where the low-frequency ground has such a ridge
                    boolean[] met = {false};
                    String b = entries.isEmpty() ? "none" : basinOnFloor(lakes, out, mode == EDGE ? exit : null, met);
                    String sp = mode == EDGE && exit != null && !met[0] ? springOnFloor(lakes, out) : null;
                    grid.hills.append(" [v7 ridge (").append(why).append("): basin ").append(b)
                            .append(" spring ").append(sp == null ? "ok" : sp).append("]");
                    grid.ridges++;
                    return;
                }
                // a ridge the water cannot get over: laid as before relief version 7
                grid.hills.append(" [v6 ").append(why).append("]");
                grid.fallbacks++;
                fellBack = true;
                if (coarseLakes != null && !coarseLakes.isEmpty()) {
                    lakes.addAll(coarseLakes);
                    grid.water = null;
                    grid.openBody = null;
                }
                layAsBefore(polys, lakes, out);
                for (int k = first; k < out.size(); k++) if (out.get(k).kind != OXBOW) out.get(k).kind = 2;
                return;
            }
            layAsBefore(polys, lakes, out);
        }

        /**
         * Relief version 7: lays the tree's courses down the way water takes on the finished ground.
         * One priority flood ({@link FineDrainage#flood}) over the cell's pixels runs from the
         * tree's outlet (the pixel where its exit crossing's straight corridor ends, the sea, or
         * the bottom of the basin it ends in), with the cell's edges closed as far as the banks
         * need, the cell's other water and the channels of its other river systems closed too.
         * Every course runs from where it starts (the inner end of the corridor it comes in by, or
         * its source) down the pixels each drains to, until it reaches the outlet or a course
         * already laid: there it joins that one, so rivers meet at real confluences on the valley
         * floors. The largest course (the one leaving by the exit) is laid first.
         *
         * <p>Discharge along each course is taken from the course it replaces at the same share of
         * its length, so the network's budget is kept. The water stands {@link #incision} below the
         * ground and never rises downstream; a river cuts through a sill on its way as deep as it
         * can ({@link #maxCut}) and behind a higher one fills a pond to where it spills over the sill
         * so cut ({@link Lake#pond}). Where there is no room for the pond (deeper than
         * {@link #RIDGE_POND_M}, larger than {@link #POND_MAX_PX}, reaching the cell's edges or other
         * water) or it would back up above the crossing the river comes in by, the river cuts on
         * through the sills below as a gorge, deeper than it could by itself. A tributary coming in
         * below its river's surface meets it all the same ({@link Poly#lowerFor} lowers the river
         * for it where it can). Where the gorge would be more than {@link #RIDGE_POND_M} deeper than
         * the river could cut, where the crossing it leaves by lies above the one it comes in by,
         * or where a course finds no way, the tree is a ridge the coarse network sends the river
         * over: it is laid as before.
         *
         * @return null where the tree was laid, else why not
         */
        String onFloor(List<Poly> polys, List<Lake> lakes, List<Reach> laid) {
            String why = onFloor(polys, lakes, laid, 0);
            if (why != null && (why.startsWith("gorge") || why.startsWith("no levels"))) {
                // no pond small enough behind the ridge, nor a shallow gorge through it: the water
                // fills the hollow to where it spills (a large, deep lake where it fits), and where
                // even that does not fit, cuts the lowest pass on its way if that is not deeper
                // than RIDGE_POND_M
                String why2 = onFloor(polys, lakes, laid, 1);
                if (why2 == null) grid.hills.append(" [v7 deep: ").append(why).append("]");
                why = why2;
            }
            if (why != null) endPit = -1;
            return why;
        }

        /** {@link #onFloor}: in pass 0 with small ponds and shallow gorges, in pass 1 with large lakes and any gorge. */
        private String onFloor(List<Poly> polys, List<Lake> lakes, List<Reach> laid, int pass) {
            float pondDepth = pass == 0 ? RIDGE_POND_M : DEEP_LAKE_M;
            int pondPx = pass == 0 ? POND_MAX_PX : DEEP_LAKE_PX;
            float gorgeMax = pass == 0 ? GORGE_MAX_M : RIDGE_POND_M;
            int rounds = pass == 0 ? 64 : 256;
            FineGround fg = grid.fine;
            int cells = HydroNetwork.CELL, nn = cells * cells, pad = FineGround.PAD, m = polys.size();
            if (m == 0) {
                grid.hills.append(" [v7 empty]");
                return null;
            }
            float[] z = new float[nn];
            for (int row = 0; row < cells; row++) System.arraycopy(fg.g, (row + pad) * fg.n + pad, z, row * cells, cells);
            float qmax = 0f;
            for (Poly p : polys) for (int k = 0; k < p.n; k++) qmax = Math.max(qmax, p.q[k]);
            float hw = halfWidthM(qmax);
            int need = (int) Math.ceil((hw + bankM(hw) + 30f) / RES);
            byte[] state = new byte[nn];
            for (int row = 0; row < cells; row++) {
                for (int col = 0; col < cells; col++) {
                    if (row < need || col < need || row >= cells - need || col >= cells - need) state[row * cells + col] = FineDrainage.CLOSED;
                }
            }
            // the cell's water: closed, but the sea where the river ends in it
            boolean[] wet = new boolean[nn];
            for (int v = 0; v < nn; v++) wet[v] = z[v] < 0f;
            for (Lake lk : lakes) markLake(wet, lk, z);
            for (int v = 0; v < nn; v++) {
                if (wet[v]) state[v] = mode == SEA && z[v] < 0f ? FineDrainage.SEED : FineDrainage.CLOSED;
            }
            // the channels of the cell's other river systems, laid already
            boolean[] taken = new boolean[nn];
            for (Reach o : laid) {
                for (int k = 0; k + 1 < o.n; k++) {
                    float r0 = o.i[k] / LC - grid.fi * CL, c0 = o.j[k] / LC - grid.fj * CL;
                    float r1 = o.i[k + 1] / LC - grid.fi * CL, c1 = o.j[k + 1] / LC - grid.fj * CL;
                    markNear(taken, r0, c0, r1, c1, (o.halfWidth[k] + hw) / RES + 1f);
                }
            }
            for (int v = 0; v < nn; v++) if (taken[v] && state[v] != FineDrainage.SEED) state[v] = FineDrainage.CLOSED;
            boolean[] scratch = new boolean[nn];
            // where each course starts, and the outlet: the corridors of the crossings run on in
            // straight past the strip kept clear along the edges
            int exitIdx = -1;
            for (int i = 0; i < m; i++) if (polys.get(i).exitC != null) exitIdx = i;
            int[] start = new int[m];
            for (int i = 0; i < m; i++) {
                Poly p = polys.get(i);
                start[i] = p.entryC != null ? corridorEnd(p.entryC, need, state, FineDrainage.OPEN)
                        : pixelOf(p.r[p.interiorStart], p.c[p.interiorStart]);
            }
            if (mode == EDGE) {
                if (exitIdx < 0 || exit == null) return "no exit";
                corridorEnd(exit, need, state, FineDrainage.SEED);
            } else if (mode == SINK) {
                int pit = sinkPit >= 0 && state[sinkPit] == FineDrainage.OPEN ? sinkPit : -1;
                if (pit < 0) {
                    int r0, c0;
                    if (sinkPit >= 0) {
                        // (its pit taken by water laid since: the lowest open ground about it)
                        r0 = sinkPit / cells - LC / 2;
                        c0 = sinkPit % cells - LC / 2;
                    } else if (!targets.isEmpty()) {
                        int t = targets.get(0);
                        r0 = (t / CL) * LC;
                        c0 = (t % CL) * LC;
                    } else {
                        return "no basin";
                    }
                    for (int row = Math.max(0, r0 - LC); row < Math.min(cells, r0 + 2 * LC); row++) {
                        for (int col = Math.max(0, c0 - LC); col < Math.min(cells, c0 + 2 * LC); col++) {
                            int v = row * cells + col;
                            if (state[v] == FineDrainage.OPEN && (pit < 0 || z[v] < z[pit])) pit = v;
                        }
                    }
                }
                if (pit < 0) return "no basin";
                state[pit] = FineDrainage.SEED;
                endPit = pit;
            } else {
                boolean any = false;
                for (int v = 0; v < nn && !any; v++) any = state[v] == FineDrainage.SEED;
                if (!any) return "no sea";
            }
            FineDrainage.Flood f = FineDrainage.flood(z, cells, cells, state, seed, grid.ci * cells, grid.cj * cells);

            // the courses, the exit's first
            int[] order = new int[m];
            int o0 = 0;
            if (exitIdx >= 0) order[o0++] = exitIdx;
            for (int i = 0; i < m; i++) if (i != exitIdx) order[o0++] = i;
            int[] owner = new int[nn];
            Arrays.fill(owner, -1);
            int[][] paths = new int[m][];
            int[] joinsTo = new int[m];
            float[] drains = null;
            for (int i : order) {
                int v = start[i];
                if (f.rec[v] == -2) v = nearestReached(f, state, v, 12);
                if (v < 0) return "no way from " + (polys.get(i).entryC != null ? "entry" : "source");
                int[] buf = new int[256];
                int len = 0;
                joinsTo[i] = -1;
                for (int guard = 0; guard < nn; guard++) {
                    if (len == buf.length) buf = Arrays.copyOf(buf, len * 2);
                    buf[len++] = v;
                    if (owner[v] >= 0) {
                        joinsTo[i] = owner[v];
                        break;
                    }
                    if (f.rec[v] < 0) break;
                    v = f.rec[v];
                }
                // a river rising here rises where enough ground drains to it for a channel
                // (at least STREAM_AMIN_KM2), not on the crest above, if that leaves it half its course
                int from = 0;
                if (polys.get(i).entryC == null) {
                    if (drains == null) {
                        float[] one = new float[nn];
                        for (int u = 0; u < nn; u++) one[u] = state[u] == FineDrainage.OPEN ? 1f : 0f;
                        drains = FineDrainage.accumulate(f, one);
                    }
                    float amin = STREAM_AMIN_KM2 * 1e6f / (RES * RES);
                    int lim = (len - 1) / 2;
                    while (from < lim && drains[buf[from]] < amin) from++;
                }
                paths[i] = Arrays.copyOfRange(buf, from, len);
                len -= from;
                if (joinsTo[i] < 0 && i != exitIdx && mode == EDGE) return "missed the exit";
                for (int t = 0; t < len - (joinsTo[i] >= 0 ? 1 : 0); t++) owner[paths[i][t]] = i;
            }

            // discharge as along the courses replaced, then the water levels and ponds
            float[] lvAt = new float[nn];
            Arrays.fill(lvAt, Float.NaN);
            float[][] qs = new float[m][], lvs = new float[m][];
            List<Lake> ponds = new ArrayList<>();
            float gorge = 0f;
            Poly exitPoly = exitIdx >= 0 ? polys.get(exitIdx) : null;
            float exitLevel = exit != null && exitPoly != null ? exitPoly.crossingAt(exit, exitPoly.n - 1) : 0f;
            for (int i : order) {
                Poly p = polys.get(i);
                int[] path = paths[i];
                int len = path.length, a = p.interiorStart, e = Math.max(a, p.interiorEnd);
                float[] q = new float[len];
                for (int t = 0; t < len; t++) {
                    float pos = a + (len > 1 ? t / (float) (len - 1) : 0f) * (e - a);
                    int k = Math.min(e, (int) pos);
                    float u = pos - k;
                    q[t] = k < e ? p.q[k] + u * (p.q[k + 1] - p.q[k]) : p.q[e];
                }
                // (a tributary's mouth carries its own water)
                if (joinsTo[i] >= 0 && len > 1) q[len - 1] = q[len - 2];
                float[] g = new float[len], want = new float[len], floor = new float[len];
                for (int t = 0; t < len; t++) g[t] = z[path[t]];
                for (int t = 0; t < len; t++) {
                    int ta = Math.max(0, t - 3), tb = Math.min(len - 1, t + 3);
                    float slope = tb > ta ? Math.abs(g[ta] - g[tb]) / ((tb - ta) * RES) : 0f;
                    want[t] = g[t] - incision(q[t]);
                    floor[t] = g[t] - maxCut(q[t], slope);
                }
                float startLevel = p.entryC != null ? p.crossingAt(p.entryC, 0) : Float.NaN;
                float endFloor = joinsTo[i] >= 0 ? lvAt[path[len - 1]] : i == exitIdx ? exitLevel : -Float.MAX_VALUE;
                if (Float.isNaN(endFloor)) endFloor = -Float.MAX_VALUE;
                // (a tributary coming in lower than its river's surface where it joins meets it
                // there all the same: the river is lowered for it below, where it can be)
                if (joinsTo[i] >= 0 && !Float.isNaN(startLevel)) endFloor = Math.min(endFloor, startLevel);
                if (!Float.isNaN(startLevel) && endFloor > startLevel + 0.01f) {
                    if (endFloor - startLevel > EXIT_OVER_M) return String.format("exit %.0f over entry", endFloor - startLevel);
                    // (the ground at the exit lies a little higher than where it comes in: on it
                    // runs, level, down the valley there is, not over the hills beside it)
                    endFloor = startLevel;
                }
                float[] lv = null;
                List<Lake> mine = new ArrayList<>();
                for (int round = 0; round < rounds && lv == null; round++) {
                    mine.clear();
                    float[] l = FineDrainage.levels(g, want, floor, startLevel, endFloor);
                    int bad = -1;
                    float cap = 0f;
                    if (!Float.isNaN(startLevel) && l[0] > startLevel + 0.01f) {
                        // a sill it cannot cut would hold the water above where it comes in
                        bad = 0;
                        cap = startLevel;
                    }
                    for (int t = 0; t < len && bad < 0; ) {
                        if (l[t] - g[t] <= LAKE_MIN_DEPTH) {
                            t++;
                            continue;
                        }
                        int s0 = t, pit = t;
                        while (t < len && l[t] - g[t] > 0f) {
                            if (g[t] < g[pit]) pit = t;
                            t++;
                        }
                        float px = grid.fi * cells + path[pit] / cells + 0.5f, py = grid.fj * cells + path[pit] % cells + 0.5f;
                        boolean known = false;
                        for (Lake lk : ponds) known |= lk.covers(px, py);
                        for (Lake lk : mine) known |= lk.covers(px, py);
                        if (known) continue;
                        Lake lk = l[pit] - g[pit] > pondDepth ? null : pondOf(z, wet, taken, scratch, path[pit], l[pit], pondPx);
                        if (lk != null) {
                            // (a hollow hardly wider than the river, no deeper than it fills with its
                            // own sediment, is a part of its channel, not a lake it runs through)
                            // (a deeper one, as deep as it cuts by itself: down through the sill)
                            float w = HydroNetwork.width(q[pit]), deep = l[pit] - g[pit], fill = LongProfile.fill(q[pit]);
                            if (lk.pixels() * RES / Math.max(1, t - s0) < 2f * w + RES) {
                                // (a hollow no larger than that holds little: a river soon fills it, deep as it is)
                                if (deep <= Math.max(fill, w >= 2f * LongProfile.W0 ? POOL_FILL_M : 0f)) {
                                    grid.filled++;
                                    continue;
                                }
                                float to = Math.max(shallowCap(g[pit]), g[pit] + fill - 0.01f), most = gorge;
                                for (int v = s0; v < len; v++) most = Math.max(most, floor[v] - to);
                                if (most <= Math.min(0.5f * gorgeMax, ValleyShape.ownCut(w))) {
                                    grid.filled++;
                                    bad = s0;
                                    cap = to;
                                    continue;
                                }
                            }
                            mine.add(lk);
                            continue;
                        }
                        // held up over a low stretch of its floodplain only by the level it
                        // leaves by (which no cut below can lower), with no room for a pond: it
                        // runs on above the ground there between its levees, where that is no
                        // higher than a river builds its bed (else it would loop here, its
                        // levels never settled, and the tree be taken for a ridge, the river
                        // ending in a lake and rising again beyond, gone over the plain between)
                        if (endFloor > -Float.MAX_VALUE && l[pit] <= endFloor + 0.01f && l[pit] - g[pit] <= perchM(q[pit])) {
                            grid.perched++;
                            continue;
                        }
                        bad = s0;
                        cap = shallowCap(g[pit]);
                    }
                    if (bad < 0) {
                        lv = l;
                        break;
                    }
                    // no room for the pond (or it would back up over the edge): the course cuts on
                    // through the sills below, deeper than it could by itself (a gorge)
                    for (int t = bad; t < len; t++) {
                        if (floor[t] > cap) {
                            gorge = Math.max(gorge, floor[t] - cap);
                            floor[t] = cap;
                        }
                    }
                    if (gorge > gorgeMax) return String.format("gorge %.0f m", gorge);
                }
                if (lv == null) return "no levels";
                ponds.addAll(mine);
                // (a tributary ends at its river's level, or where it comes in lower, its own)
                if (joinsTo[i] >= 0 && endFloor > -Float.MAX_VALUE) lv[len - 1] = Math.min(lv[len - 1], endFloor);
                qs[i] = q;
                lvs[i] = lv;
                for (int t = 0; t < len - (joinsTo[i] >= 0 ? 1 : 0); t++) lvAt[path[t]] = lv[t];
            }

            // the courses: corridors kept, the pixels between, smoothed only where that keeps them
            // on ground no higher than the pixels they were laid on
            for (int i = 0; i < m; i++) {
                Poly p = polys.get(i);
                int[] path = paths[i];
                Poly o = new Poly();
                if (p.entryC != null) {
                    float lin = p.crossingAt(p.entryC, 0);
                    for (int k = 0; k < p.interiorStart; k++) o.add(p.r[k], p.c[k], lin, p.q[k], p.fix[k]);
                    o.entryC = p.entryC;
                }
                o.interiorStart = o.size();
                float[] gp = new float[path.length];
                for (int t = 0; t < path.length; t++) {
                    gp[t] = z[path[t]];
                    o.add((path[t] / cells + 0.5f) / LC, (path[t] % cells + 0.5f) / LC, lvs[i][t], qs[i][t], false);
                }
                o.interiorEnd = o.size() - 1;
                if (i == exitIdx && mode == EDGE) {
                    float leaves = Math.min(exitLevel, o.lv[o.n - 1]);
                    for (int k = p.interiorEnd + 1; k < p.n; k++) o.add(p.r[k], p.c[k], leaves, p.q[k], p.fix[k]);
                    o.exitC = p.exitC;
                }
                o.joins = joinsTo[i];
                o.smoothOnGround(gp);
                o.planform(gp);
                polys.set(i, o);
            }
            // (a tributary ends where it first reaches its river as the river now lies)
            for (Poly p : polys) if (p.joins >= 0) p.endNearRiver(polys.get(p.joins));
            if (!ponds.isEmpty()) {
                lakes.addAll(ponds);
                grid.water = null;
                grid.openBody = null;
                grid.ponds += ponds.size();
            }
            for (int i = m - 1; i >= 0; i--) {
                Poly p = polys.get(i);
                if (p.joins >= 0) polys.get(p.joins).lowerFor(p, lakes);
            }
            for (Poly p : polys) if (p.joins >= 0) p.snapTo(polys.get(p.joins));
            for (Poly p : polys) p.owners = polys;
            int first = laid.size();
            for (Poly p : polys) p.toReaches(laid);
            for (int k = first; k < laid.size(); k++) if (laid.get(k).kind != OXBOW) laid.get(k).kind = gorge > 0f ? 4 : 1;
            grid.onFloors++;
            if (gorge > 0f) grid.gorgeTrees++;
            return null;
        }

        /**
         * Relief version 7: lays the rivers coming into a cell whose way on is barred by a ridge,
         * where the low-frequency ground offers them no basin either: each runs down the way water
         * takes on the finished ground (a flood from the cell's edges and its water) to the lowest
         * point of the first hollow on its way deeper than a stream cuts through
         * ({@link #STREAM_BREACH_M}), or, meeting none, to the lowest point of its way in the cell;
         * the rivers ending in one hollow are laid down to it by {@link #onFloor} and end in a lake
         * there ({@link #balanceLake}, else a small round one). Those whose way leaves the cell
         * near crossing {@code out} (not null where no river has been laid to it yet) are laid down
         * to it instead, as one tree, and {@code met[0]} is set where that was done.
         *
         * @return what was laid (diagnostics)
         */
        String basinOnFloor(List<Lake> lakes, List<Reach> laid, Crossing out, boolean[] met) {
            FineGround fg = grid.fine;
            int cells = HydroNetwork.CELL, nn = cells * cells, pad = FineGround.PAD;
            float[] z = new float[nn];
            for (int row = 0; row < cells; row++) System.arraycopy(fg.g, (row + pad) * fg.n + pad, z, row * cells, cells);
            float qmax = 0f;
            for (Crossing e : entries) qmax = Math.max(qmax, e.q);
            float hw = halfWidthM(qmax);
            int need = (int) Math.ceil((hw + bankM(hw) + 30f) / RES);
            boolean[] wet = new boolean[nn];
            for (int v = 0; v < nn; v++) wet[v] = z[v] < 0f;
            for (Lake lk : lakes) markLake(wet, lk, z);
            byte[] state = new byte[nn];
            for (int v = 0; v < nn; v++) {
                int row = v / cells, col = v % cells;
                if (row == 0 || col == 0 || row == cells - 1 || col == cells - 1 || wet[v]) state[v] = FineDrainage.SEED;
            }
            FineDrainage.Flood f = FineDrainage.flood(z, cells, cells, state, seed, grid.ci * cells, grid.cj * cells);
            // the hollows (pixels filled to one spill level, joined), as met: lowest pixel and depth
            int[] label = new int[nn];
            List<Integer> pitOf = new ArrayList<>();
            List<Float> depthOf = new ArrayList<>();
            int[] queue = new int[nn];
            Map<Integer, List<Crossing>> byPit = new LinkedHashMap<>();
            List<Crossing> toOut = new ArrayList<>();
            int outAlong = out == null ? -1 : (int) Math.floor((out.fine ? out.fk : out.k + 0.5f) * LC);
            for (Crossing e : entries) {
                int v = corridorEnd(e, need, new byte[nn], FineDrainage.OPEN), best = -1, to = -1, last = -1;
                for (int guard = 0; guard < nn && v >= 0; guard++) {
                    last = v;
                    int row = v / cells, col = v % cells;
                    boolean inner = row > need && col > need && row < cells - 1 - need && col < cells - 1 - need;
                    if (inner && state[v] == FineDrainage.OPEN && (best < 0 || z[v] < z[best])) best = v;
                    if (f.fill[v] > z[v] && state[v] == FineDrainage.OPEN) {
                        if (label[v] == 0) {
                            int id = pitOf.size() + 1, head = 0, tail = 0, pit = v;
                            float level = f.fill[v];
                            label[v] = id;
                            queue[tail++] = v;
                            while (head < tail) {
                                int u = queue[head++];
                                if (z[u] < z[pit] || (z[u] == z[pit] && u < pit)) pit = u;
                                int ur = u / cells, uc = u % cells;
                                for (int d = 0; d < 8; d++) {
                                    int nr = ur + NEIGHBOUR_R[d], nc = uc + NEIGHBOUR_C[d];
                                    if (nr < 0 || nc < 0 || nr >= cells || nc >= cells) continue;
                                    int x = nr * cells + nc;
                                    if (label[x] != 0 || state[x] != FineDrainage.OPEN || f.fill[x] != level || !(level > z[x])) continue;
                                    label[x] = id;
                                    queue[tail++] = x;
                                }
                            }
                            pitOf.add(pit);
                            depthOf.add(level - z[pit]);
                        }
                        int id = label[v] - 1, pit = pitOf.get(id), pr = pit / cells, pc = pit % cells;
                        boolean pinner = pr > need && pc > need && pr < cells - 1 - need && pc < cells - 1 - need;
                        if (depthOf.get(id) > STREAM_BREACH_M && pinner) {
                            to = pit;
                            break;
                        }
                    }
                    v = f.rec[v];
                }
                if (to < 0 && out != null && last >= 0 && f.rec[last] < 0) {
                    // (leaving the cell near the exit: down to it)
                    int row = last / cells, col = last % cells;
                    int side = row == 0 ? 0 : row == cells - 1 ? 1 : col == 0 ? 2 : col == cells - 1 ? 3 : -1;
                    int along = side < 2 ? col : row;
                    if (side == out.side && Math.abs(along - outAlong) <= BASIN_EXIT_PX + need) {
                        toOut.add(e);
                        continue;
                    }
                }
                if (to < 0) to = best;
                if (to < 0) continue;
                byPit.computeIfAbsent(to, x -> new ArrayList<>()).add(e);
            }
            StringBuilder said = new StringBuilder();
            if (!toOut.isEmpty()) {
                String why = toExit(toOut, out, lakes, laid);
                if (why == null) {
                    met[0] = true;
                    said.append("to exit ").append(toOut.size()).append(';');
                } else {
                    said.append("exit ").append(why).append(';');
                    for (Crossing e : toOut) {
                        int v = corridorEnd(e, need, new byte[nn], FineDrainage.OPEN);
                        if (v >= 0) byPit.computeIfAbsent(v, x -> new ArrayList<>()).add(e);
                    }
                }
            }
            for (Map.Entry<Integer, List<Crossing>> b : byPit.entrySet()) {
                int pit = b.getKey();
                float q = 0f;
                for (Crossing e : b.getValue()) q += e.q;
                Tree t = new Tree(grid, b.getValue(), null, SINK, 0.5f * q, 0f);
                t.sinkPit = pit;
                List<Poly> polys = new ArrayList<>();
                for (Crossing e : b.getValue()) {
                    Poly p = t.new Poly();
                    p.entryC = e;
                    float[] cor = t.corridor(e);
                    p.add(cor[0], cor[1], e.level, e.q, true);
                    p.add(cor[2], cor[3], e.level, e.q, true);
                    p.interiorStart = p.size();
                    p.add(cor[2], cor[3], e.level, e.q, false);
                    p.interiorEnd = p.size() - 1;
                    polys.add(p);
                }
                String why = t.onFloor(polys, lakes, laid);
                said.append(why == null ? "laid" : why).append(' ').append(b.getValue().size());
                if (why != null) continue;
                int node = (pit / cells / LC) * CL + (pit % cells) / LC;
                Lake lk = com.github.xandergos.terraindiffusionmc.world.WorldRelief.basins() ? t.balanceLake(node, 0.5f * q, lakes) : null;
                if (lk != null) {
                    lakes.add(lk);
                    grid.water = null;
                    grid.openBody = null;
                    said.append(" lake;");
                } else {
                    Reach r = t.lake(node, 0.5f * q);
                    if (r != null) laid.add(r);
                    said.append(" round;");
                }
            }
            return said.toString();
        }

        /**
         * Relief version 7: lays the rivers coming in by {@code ins}, whose way on the finished
         * ground leaves the cell by crossing {@code out}, down to it by {@link #onFloor} as one tree
         * (the largest carries on to the exit, the others join it).
         *
         * @return null where they were laid, else why not
         */
        String toExit(List<Crossing> ins, Crossing out, List<Lake> lakes, List<Reach> laid) {
            float q = 0f;
            Crossing main = ins.get(0);
            for (Crossing e : ins) {
                q += e.q;
                if (e.q > main.q) main = e;
            }
            Tree t = new Tree(grid, ins, out, EDGE, Math.max(q, out.q), 0f);
            float[] oc = t.corridor(out);
            List<Poly> polys = new ArrayList<>();
            for (Crossing e : ins) {
                Poly p = t.new Poly();
                p.entryC = e;
                float[] cor = t.corridor(e);
                p.add(cor[0], cor[1], e.level, e.q, true);
                p.add(cor[2], cor[3], e.level, e.q, true);
                p.interiorStart = p.size();
                p.add(cor[2], cor[3], e.level, e.q, false);
                if (e == main) {
                    p.add(oc[2], oc[3], out.level, Math.max(q, out.q), false);
                    p.interiorEnd = p.size() - 1;
                    p.add(oc[2], oc[3], out.level, Math.max(q, out.q), true);
                    p.add(oc[0], oc[1], out.level, Math.max(q, out.q), true);
                    p.exitC = out;
                } else {
                    p.interiorEnd = p.size() - 1;
                }
                // (the course leaving by the exit first)
                if (e == main) polys.add(0, p);
                else polys.add(p);
            }
            return t.onFloor(polys, lakes, laid);
        }

        /**
         * Relief version 7: lays the river rising in a cell to leave by its exit where the
         * low-frequency ground offered it no way: from the head of the valley draining to the exit
         * on the finished ground (up the main stem from the exit, through the pixels the most
         * ground drains through, as far as at least {@link #STREAM_AMIN_KM2} drains there) down to
         * the exit by {@link #onFloor}.
         *
         * @return null where it was laid, else why not
         */
        String springOnFloor(List<Lake> lakes, List<Reach> laid) {
            if (exit == null) return "no exit";
            FineGround fg = grid.fine;
            int cells = HydroNetwork.CELL, nn = cells * cells, pad = FineGround.PAD;
            float[] z = new float[nn];
            for (int row = 0; row < cells; row++) System.arraycopy(fg.g, (row + pad) * fg.n + pad, z, row * cells, cells);
            float hw = halfWidthM(exit.q);
            int need = (int) Math.ceil((hw + bankM(hw) + 30f) / RES);
            byte[] state = new byte[nn];
            for (int row = 0; row < cells; row++) {
                for (int col = 0; col < cells; col++) {
                    if (row < need || col < need || row >= cells - need || col >= cells - need) state[row * cells + col] = FineDrainage.CLOSED;
                }
            }
            boolean[] wet = new boolean[nn];
            for (int v = 0; v < nn; v++) wet[v] = z[v] < 0f;
            for (Lake lk : lakes) markLake(wet, lk, z);
            for (int v = 0; v < nn; v++) if (wet[v]) state[v] = FineDrainage.CLOSED;
            int out = corridorEnd(exit, need, state, FineDrainage.SEED);
            FineDrainage.Flood f = FineDrainage.flood(z, cells, cells, state, seed, grid.ci * cells, grid.cj * cells);
            float[] one = new float[nn];
            for (int v = 0; v < nn; v++) one[v] = state[v] == FineDrainage.OPEN ? 1f : 0f;
            float[] a = FineDrainage.accumulate(f, one);
            float amin = STREAM_AMIN_KM2 * 1e6f / (RES * RES);
            int cur = out;
            for (int guard = 0; guard < nn; guard++) {
                int up = -1, row = cur / cells, col = cur % cells;
                for (int d = 0; d < 8; d++) {
                    int nr = row + NEIGHBOUR_R[d], nc = col + NEIGHBOUR_C[d];
                    if (nr < 0 || nc < 0 || nr >= cells || nc >= cells) continue;
                    int u = nr * cells + nc;
                    if (f.rec[u] != cur || state[u] != FineDrainage.OPEN) continue;
                    if (up < 0 || a[u] > a[up] || (a[u] == a[up] && u < up)) up = u;
                }
                // (not up into a hollow deeper than a stream cuts through: the river below a ridge
                // rises below it, and its course needs no gorge)
                if (up < 0 || a[up] < amin || f.fill[up] - z[up] > STREAM_BREACH_M) break;
                cur = up;
            }
            if (cur == out) return "no valley";
            Poly p = new Poly();
            float[] cor = corridor(exit);
            p.interiorStart = 0;
            p.add((cur / cells + 0.5f) / LC, (cur % cells + 0.5f) / LC, exit.level, 0.3f * Math.min(exit.q, sourceQ > 0f ? sourceQ : exit.q), false);
            p.add(cor[2], cor[3], exit.level, exit.q, false);
            p.interiorEnd = p.size() - 1;
            p.add(cor[2], cor[3], exit.level, exit.q, true);
            p.add(cor[0], cor[1], exit.level, exit.q, true);
            p.exitC = exit;
            List<Poly> polys = new ArrayList<>();
            polys.add(p);
            return onFloor(polys, lakes, laid);
        }

        /**
         * Relief version 7: the pixel where crossing c's straight corridor, run on perpendicular
         * to its edge, lies {@code need} pixels in from the edge (or the corridor's own end, if
         * further): given {@code end} as its state; the pixels before it are closed.
         */
        int corridorEnd(Crossing c, int need, byte[] state, byte end) {
            int cells = HydroNetwork.CELL;
            int depth = Math.max((int) Math.ceil((band(c.q) - 0.5f) * LC), need + 1);
            int along = Math.max(0, Math.min(cells - 1, (int) Math.floor((c.fine ? c.fk : c.k + 0.5f) * LC)));
            int px = -1;
            for (int d = 0; d <= depth; d++) {
                int row, col;
                switch (c.side) {
                    case 0 -> { row = d; col = along; }
                    case 1 -> { row = cells - 1 - d; col = along; }
                    case 2 -> { row = along; col = d; }
                    default -> { row = along; col = cells - 1 - d; }
                }
                px = row * cells + col;
                state[px] = d < depth ? FineDrainage.CLOSED : end;
            }
            return px;
        }

        /** The nearest pixel within r of v that flood f reached (not an outlet), or -1. */
        int nearestReached(FineDrainage.Flood f, byte[] state, int v, int r) {
            int cells = HydroNetwork.CELL, row = v / cells, col = v % cells, best = -1, bd = Integer.MAX_VALUE;
            for (int a = -r; a <= r; a++) {
                for (int b = -r; b <= r; b++) {
                    int y = row + a, x = col + b;
                    if (y < 0 || x < 0 || y >= cells || x >= cells) continue;
                    int u = y * cells + x, d = a * a + b * b;
                    if (f.rec[u] >= 0 && state[u] == FineDrainage.OPEN && d < bd) {
                        bd = d;
                        best = u;
                    }
                }
            }
            return best;
        }

        /**
         * Relief version 7: a pond filling the hollow of the cell's ground z around pixel pit up
         * to level, or null where it would be larger than {@link #POND_MAX_PX}, come within
         * {@link #POND_EDGE_PX} of the cell's edges, touch other water ({@code wet}) or drown the
         * channel of another river system of the cell ({@code taken}). {@code scratch} (a cell's
         * worth, all false) is left all false.
         */
        Lake pondOf(float[] z, boolean[] wet, boolean[] taken, boolean[] scratch, int pit, float level, int maxPx) {
            int cells = HydroNetwork.CELL;
            int[] queue = new int[Math.min(64, maxPx + 8)];   // most hollows are a few pixels wide, or no pond at all
            int head = 0, tail = 0;
            boolean ok = true;
            scratch[pit] = true;
            queue[tail++] = pit;
            while (head < tail && ok) {
                int v = queue[head++];
                int row = v / cells, col = v % cells;
                if (row < POND_EDGE_PX || col < POND_EDGE_PX || row >= cells - POND_EDGE_PX || col >= cells - POND_EDGE_PX || wet[v] || taken[v]) {
                    ok = false;
                    break;
                }
                for (int d = 0; d < 8; d++) {
                    int nr = row + NEIGHBOUR_R[d], nc = col + NEIGHBOUR_C[d];
                    int u = nr * cells + nc;
                    if (scratch[u] || z[u] >= level) continue;
                    if (tail >= maxPx) {
                        ok = false;
                        break;
                    }
                    scratch[u] = true;
                    if (tail == queue.length) queue = Arrays.copyOf(queue, 2 * tail);
                    queue[tail++] = u;
                }
            }
            for (int t = 0; t < tail; t++) scratch[queue[t]] = false;
            return ok ? Lake.pond(grid.ci, grid.cj, level, queue, tail) : null;
        }

        /** {@link #layOnGround} as before relief version 7. */
        void layAsBefore(List<Poly> polys, List<Lake> lakes, List<Reach> out) {
            for (Poly p : polys) p.bendIn();
            for (Poly p : polys) p.smooth(2);
            for (Poly p : polys) p.place();
            for (Poly p : polys) p.smooth(2);
            if (com.github.xandergos.terraindiffusionmc.world.WorldRelief.basins()) {
                for (int i = 0; i < polys.size(); i++) polys.get(i).unhug(i);
                for (Poly p : polys) p.smooth(1);
            }
            if (fineCourses()) {
                aroundHills(polys, lakes, out);
                for (Poly p : polys) if (p.pondEnd) p.trimForPond();
                if (tarnWhy[0] + tarnWhy[1] + tarnWhy[2] + tarnWhy[3] > 0) {
                    grid.hills.append(String.format(" tarn-no %d/%d/%d/%d", tarnWhy[0], tarnWhy[1], tarnWhy[2], tarnWhy[3]));
                }
            }
            if (fineDrainage() && grid.fine != null) {
                // (relief version 7) a river laid this way also gets the planform of its size
                for (Poly p : polys) p.planform(p.groundUnder());
            }
            if (WorldTerrain.riverHierarchy()) {
                for (Poly p : polys) if (p.joins >= 0) p.endAtRiver(polys.get(p.joins));
            }
            for (Poly p : polys) p.groundLevels(lakes);
            if (WorldTerrain.riverHierarchy()) {
                // tributaries before the rivers they join (a river comes before its tributaries),
                // so a river lowered for its tributary lowers the river it joins in turn
                for (int i = polys.size() - 1; i >= 0; i--) {
                    Poly p = polys.get(i);
                    if (p.joins >= 0) polys.get(p.joins).lowerFor(p, lakes);
                }
            }
            for (Poly p : polys) {
                if (p.joins < 0) continue;
                p.snapTo(polys.get(p.joins));
                p.smooth(1);
            }
            for (Poly p : polys) p.owners = polys;
            for (Poly p : polys) p.toReaches(out);
            if (fineCourses()) {
                for (Poly p : polys) {
                    if (!p.pondEnd || p.endedInWater) continue;
                    Reach pd = pond(p);
                    if (pd != null) out.add(pd);
                }
            }
        }

        /**
         * Terrain version 5: lays each course of up to {@link #HILL_MAX_Q} that would cut a trench
         * of its own deeper than it can ({@link #maxCut}, by more than {@link #HILL_MIN_M}) on the
         * way water takes down the finished ground instead. The router lays courses on ground
         * sampled every 240 m, in which a spur or a ridge a few hundred metres across hardly shows;
         * on the finished ground a small river sent straight through it would run at the bottom of a
         * slot canyon (in high mountains hundreds of metres deep). The new way runs round the hill
         * where there is a way round and over the lowest pass where there is not
         * ({@link #lowWay}), from where the course starts (its source, or the inner end of the
         * corridor it comes in by) down to its own course below the last sill it cannot cut, or to
         * the river it joins. Where even that way climbs over a sill higher than the river can
         * cut through, the course is split there: the water above ends in a pond in the hollow
         * before the sill (as tarns and sinks do in high mountains, where streams also vanish into
         * scree), and the course rises again from a spring below the sill. No course is dropped,
         * and a course coming in over the cell's edge or leaving over it keeps its crossing, so the
         * cell beyond always finds it. The new way keeps out of lakes, the sea, the cell's edges as
         * far as its banks need and the channels and banks of the other courses (not the end of one
         * joining it), so it crosses none. A tributary whose river has moved away from its end is
         * laid anew down to the river's new course, or the piece of it nearest its end.
         */
        void aroundHills(List<Poly> polys, List<Lake> lakes, List<Reach> laid) {
            int m0 = polys.size(), cells = HydroNetwork.CELL;
            boolean[] forced = new boolean[m0];
            // the course each piece was split from (its own index for a course not split)
            List<Integer> rootOf = new ArrayList<>();
            for (int j = 0; j < m0; j++) rootOf.add(j);
            float[] z = null;
            boolean[] wet = null;
            for (int i = 0; i < m0; i++) {
                Poly p = polys.get(i);
                Poly target = p.joins >= 0 ? polys.get(p.joins) : null;
                int a = p.interiorStart, last = Math.min(p.n - 1, p.interiorEnd + 1);
                if (last - a < 3) continue;
                // its own discharge (a tributary's last vertex takes on the river's it joins)
                int own = last;
                while (target != null && own > a && p.lengthFrom(own) < SAMPLE_M) own--;
                float qmax = 0f;
                for (int k = a; k <= own; k++) qmax = Math.max(qmax, p.q[k]);
                if (qmax > HILL_MAX_Q) continue;
                float worst = Math.max(p.trench(lakes), p.raised(lakes) - POOL_M);
                if (!forced[i] && (worst <= HILL_MIN_M || p.throughLake(lakes, a, last))) continue;
                if (z == null) {
                    z = new float[cells * cells];
                    FineGround fg = grid.fine;
                    int pad = FineGround.PAD;
                    for (int row = 0; row < cells; row++) System.arraycopy(fg.g, (row + pad) * fg.n + pad, z, row * cells, cells);
                    // lakes and the sea
                    wet = new boolean[cells * cells];
                    for (int v = 0; v < wet.length; v++) wet[v] = z[v] < 0f;
                    for (Lake lk : lakes) markLake(wet, lk, z);
                }
                // it may end on its own course below the last sill it cannot cut (its own end
                // where there is none), or on the river it joins
                int tail = last;
                if (!forced[i]) {
                    float[] exc = p.sillExcess(a, last);
                    for (int k = last; k >= a; k--) {
                        if (exc[k - a] > 0f) {
                            tail = k + 1;
                            break;
                        }
                    }
                }
                // the cell's edges as far as its banks need, lakes, the sea, the other rivers
                float hw = halfWidthM(qmax);
                float need = ((hw + bankM(hw) + 30f) / SAMPLE_M) * LC;   // pixels
                boolean[] edges = wet.clone();
                // relief version 6: the strip kept clear along each edge swings in and out (by up
                // to about 400 m, over a kilometre or two), so a course held against it, its valley
                // lying just over the edge, winds instead of running ruler-straight beside the edge
                float[][] extra = new float[4][cells];
                if (com.github.xandergos.terraindiffusionmc.world.WorldRelief.valleys()) {
                    int gr0 = grid.ci * cells, gc0 = grid.cj * cells;
                    for (int t = 0; t < cells; t++) {
                        extra[0][t] = edgeSwing(gc0 + t, gr0, 0);
                        extra[1][t] = edgeSwing(gc0 + t, gr0 + cells, 0);
                        extra[2][t] = edgeSwing(gr0 + t, gc0, 1);
                        extra[3][t] = edgeSwing(gr0 + t, gc0 + cells, 1);
                    }
                }
                for (int row = 0; row < cells; row++) {
                    for (int col = 0; col < cells; col++) {
                        float y = row + 0.5f, x = col + 0.5f;
                        if (y < need + extra[0][col] || x < need + extra[2][row] || cells - y < need + extra[1][col]
                                || cells - x < need + extra[3][row]) edges[row * cells + col] = true;
                    }
                }
                boolean[] closed = edges.clone(), narrow = edges.clone(), open = wet.clone();
                int targetRoot = p.joins >= 0 ? rootOf.get(p.joins) : -1;
                for (int j = 0; j < polys.size(); j++) {
                    Poly o = polys.get(j);
                    if (j == i || rootOf.get(j) == targetRoot) continue;
                    for (int k = 0; k + 1 < o.n; k++) {
                        // (not where a course joining this one comes to it)
                        if (o.joins == i && o.lengthFrom(k) < 2f * SAMPLE_M) break;
                        float ohw = halfWidthM(o.q[k]);
                        markNear(closed, o.r[k], o.c[k], o.r[k + 1], o.c[k + 1], (ohw + bankM(ohw) + hw) / RES);
                        markNear(narrow, o.r[k], o.c[k], o.r[k + 1], o.c[k + 1], (ohw + hw) / RES + 0.5f);
                        markNear(open, o.r[k], o.c[k], o.r[k + 1], o.c[k + 1], (ohw + hw) / RES + 0.5f);
                    }
                }
                // the courses of the cell's other river systems, laid already
                for (Reach o : laid) {
                    for (int k = 0; k + 1 < o.n; k++) {
                        float r0 = o.i[k] / LC - grid.fi * CL, c0 = o.j[k] / LC - grid.fj * CL;
                        float r1 = o.i[k + 1] / LC - grid.fi * CL, c1 = o.j[k + 1] / LC - grid.fj * CL;
                        float ohw = o.halfWidth[k];
                        markNear(closed, r0, c0, r1, c1, (ohw + o.bank[k] + hw) / RES);
                        markNear(narrow, r0, c0, r1, c1, (ohw + hw) / RES + 0.5f);
                        markNear(open, r0, c0, r1, c1, (ohw + hw) / RES + 0.5f);
                    }
                }
                int[] seedOf = new int[cells * cells];
                Arrays.fill(seedOf, -1);
                if (!forced[i]) {
                    for (int k = Math.min(tail, last - 1); k < last; k++) markSeeds(seedOf, p.r[k], p.c[k], p.r[k + 1], p.c[k + 1], k + 1);
                }
                if (target != null) {
                    // (any piece of the course it joins, where that was split at a ridge)
                    for (int j = 0; j < polys.size(); j++) {
                        if (rootOf.get(j) != targetRoot) continue;
                        Poly o = polys.get(j);
                        int t0 = o.interiorStart, t1 = Math.min(o.n - 1, o.interiorEnd + 1);
                        for (int k = t0; k < t1; k++) markSeeds(seedOf, o.r[k], o.c[k], o.r[k + 1], o.c[k + 1], ON_RIVER + j);
                    }
                }
                int src = pixelOf(p.r[a], p.c[a]);
                if (seedOf[src] >= 0) {
                    grid.hills.append(String.format(" %d:atseed %.0f", i, worst));
                    continue;
                }
                float enough = maxCut(qmax, 0f) - incision(qmax);
                int[] path = lowWay(z, closed, seedOf, src, enough);
                // (where the banks of the courses about it shut it in, it may pass between them)
                if (path == null) path = lowWay(z, narrow, seedOf, src, enough);
                // (and where the cell's edge does, it may come nearer it: its banks are cut off there)
                if (path == null) path = lowWay(z, open, seedOf, src, enough);
                if (path == null) {
                    grid.hills.append(String.format(" %d:noway %.0f", i, worst));
                    continue;
                }
                int seed = seedOf[path[path.length - 1]];
                List<Poly> pieces = split(p, path, seed, a, z, closed, edges, enough);
                if (pieces.isEmpty()) continue;
                List<Lake> withTarns = lakes;
                if (!tarns.isEmpty()) {
                    withTarns = new ArrayList<>(lakes);
                    withTarns.addAll(tarns);
                }
                float after = 0f;
                for (Poly o : pieces) after = Math.max(after, Math.max(o.trench(withTarns), o.raised(withTarns) - POOL_M));
                grid.hills.append(String.format(" %d:q%.0f %.0f->%.0f/%d/t%d", i, qmax, worst, after, pieces.size(), tarns.size()));
                if (!forced[i] && after > worst - 0.5f * HILL_MIN_M) continue;
                if (!tarns.isEmpty()) {
                    lakes.addAll(tarns);
                    grid.water = null;
                    grid.openBody = null;
                    // (lakes and the sea, for the courses still to be laid)
                    for (Lake lk : tarns) markLake(wet, lk, z);
                }
                // the last piece goes on as this course; those above it end in ponds
                Poly lower = pieces.get(pieces.size() - 1);
                boolean whole = pieces.size() == 1 && lower.entryC == p.entryC;
                p.copyFrom(lower);
                p.entryC = lower.entryC;
                p.pondEnd = lower.pondEnd;
                if (seed >= ON_RIVER && !lower.pondEnd) p.joins = seed - ON_RIVER;
                if (!whole) splits++;
                List<Poly> placed = new ArrayList<>();
                placed.add(p);
                for (int k = 0; k + 1 < pieces.size(); k++) {
                    Poly o = pieces.get(k);
                    polys.add(o);
                    rootOf.add(rootOf.get(i));
                    placed.add(o);
                }
                if (lower.pondEnd) {
                    // nothing of it reaches the seed: it ended above a sill (a tributary barred from
                    // its river); it joins nothing and leaves by no crossing
                    p.joins = -1;
                    p.exitC = null;
                }
                // a course joining it where it no longer runs joins the nearest piece, laid anew
                // down to it where that is too far
                for (int j = i + 1; j < m0; j++) {
                    Poly t = polys.get(j);
                    if (t.joins != i) continue;
                    float er = t.r[t.n - 1], ec = t.c[t.n - 1], bestD = Float.MAX_VALUE;
                    int bestJ = i;
                    for (Poly o : placed) {
                        float d = o.distanceTo(er, ec);
                        if (d < bestD) {
                            bestD = d;
                            bestJ = o == p ? i : polys.indexOf(o);
                        }
                    }
                    t.joins = bestJ;
                    if (bestD * SAMPLE_M > REJOIN_M) forced[j] = true;
                }
            }
        }

        /** Seeds of {@link #aroundHills} on the river a course joins: this plus the index of the piece of it. */
        static final int ON_RIVER = 1 << 24;

        /** Terrain version 5: courses split at a ridge by {@link #aroundHills} (diagnostics). */
        int splits;
        /** Diagnostics: why tarns were not filled (too shallow, at an edge or lake, too large, spilling). */
        final int[] tarnWhy = new int[4];
        /** Terrain version 5: the tarns the last {@link #split} would fill. */
        List<Lake> tarns = List.of();
        /** Largest tarn (pixels of 30 m) a course fills behind a sill it cannot cut through: about 3.6 km^2. */
        static final int TARN_MAX_PX = 4000;

        /** Marks the cell's pixels where lake lk stands. */
        void markLake(boolean[] wet, Lake lk, float[] z) {
            int cells = HydroNetwork.CELL;
            for (int row = 0; row < cells; row++) {
                float ii = grid.fi * cells + row + 0.5f;
                if (ii < lk.minI || ii > lk.maxI) continue;
                for (int col = 0; col < cells; col++) {
                    float jj = grid.fj * cells + col + 0.5f;
                    int v = row * cells + col;
                    if (jj >= lk.minJ && jj <= lk.maxJ && z[v] < lk.level && lk.covers(ii, jj)) wet[v] = true;
                }
            }
        }

        /**
         * Terrain version 5: a lake filling the hollow of the finished ground around pixel pit up to
         * level (where the water spills over the sill beyond, cut as deep as the river can), or
         * null where it would reach the cell's edges, lakes or the sea (closed), be larger than
         * {@link #TARN_MAX_PX}, or stand above dry ground lower than its level beside it.
         */
        Lake tarn(int pit, float level, float[] z, boolean[] closed) {
            return tarn(pit, level, z, closed, TARN_MAX_PX);
        }

        /** Pixels the last lake {@link #tarn} made covers. */
        int tarnPx;

        Lake tarn(int pit, float level, float[] z, boolean[] closed, int maxPx) {
            int cells = HydroNetwork.CELL, nn = cells * cells;
            if (z[pit] >= level - LAKE_MIN_DEPTH) {
                tarnWhy[0]++;
                return null;
            }
            boolean[] in = new boolean[nn];
            int[] queue = new int[maxPx + 8];
            int head = 0, tail = 0;
            in[pit] = true;
            queue[tail++] = pit;
            while (head < tail) {
                int v = queue[head++];
                if (closed[v]) {
                    tarnWhy[1]++;
                    return null;
                }
                int row = v / cells, col = v % cells;
                for (int d = 0; d < 8; d++) {
                    int nr = row + NEIGHBOUR_R[d], nc = col + NEIGHBOUR_C[d];
                    if (nr < 0 || nc < 0 || nr >= cells || nc >= cells) return null;
                    int u = nr * cells + nc;
                    if (in[u] || z[u] >= level) continue;
                    if (tail >= maxPx) {
                        tarnWhy[2]++;
                        return null;
                    }
                    in[u] = true;
                    queue[tail++] = u;
                }
            }
            tarnPx = tail;
            boolean[] mask = new boolean[CL * CL];
            for (int t = 0; t < tail; t++) mask[(queue[t] / cells / LC) * CL + (queue[t] % cells) / LC] = true;
            Lake lk = new Lake(grid.ci, grid.cj, level, mask);
            // no water where the lake covers ground below its level that is not in its hollow and
            // runs on, below that level, out of what it covers (it would stand above dry ground)
            int y0 = Math.max(0, (int) Math.floor(lk.minI) - grid.fi * cells), y1 = Math.min(cells - 1, (int) Math.ceil(lk.maxI) - grid.fi * cells);
            int x0 = Math.max(0, (int) Math.floor(lk.minJ) - grid.fj * cells), x1 = Math.min(cells - 1, (int) Math.ceil(lk.maxJ) - grid.fj * cells);
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    int v = y * cells + x;
                    if (in[v] || z[v] >= level || !lk.covers(grid.fi * cells + y + 0.5f, grid.fj * cells + x + 0.5f)) continue;
                    if (closed[v]) {
                        tarnWhy[3]++;
                        return null;
                    }
                    for (int d = 0; d < 8; d++) {
                        int nr = y + NEIGHBOUR_R[d], nc = x + NEIGHBOUR_C[d];
                        if (nr < 0 || nc < 0 || nr >= cells || nc >= cells) return null;
                        int u = nr * cells + nc;
                        if (z[u] < level && !lk.covers(grid.fi * cells + nr + 0.5f, grid.fj * cells + nc + 0.5f)) {
                            tarnWhy[3]++;
                            return null;
                        }
                    }
                }
            }
            return lk;
        }

        /**
         * Terrain version 5: course p laid along pixels path (from its start at vertex a down to a
         * seed of {@link #aroundHills} of value seed: the vertex of its own course the path reaches,
         * or {@link #ON_RIVER} and more on the river it joins), in pieces split at every sill higher
         * than the river can cut through (enough, m, above the lowest ground before it). Each piece
         * but the last ends in the hollow before its sill, at the bottom of that hollow, and is
         * marked {@link Poly#pondEnd}; the next rises below the sill, where the ground has fallen
         * well below its top. A piece shorter than {@link #PIECE_MIN_M} is left out, unless it
         * carries a river in from the cell's edge or out over it. Discharge grows along the path
         * as it did along the course it replaces (at the same share of its length); a piece rising
         * from a spring starts at three tenths of that and gathers the rest on its way.
         */
        List<Poly> split(Poly p, int[] path, int seed, int a, float[] z, boolean[] closed, boolean[] edges, float enough) {
            int cells = HydroNetwork.CELL, len = path.length;
            tarns = new ArrayList<>();
            boolean toRiver = seed >= ON_RIVER;
            // discharge along the path, as along the course it replaces
            int before = p.n - 1;
            while (toRiver && before > a && p.lengthFrom(before) < SAMPLE_M) before--;
            int qEnd = toRiver ? before : Math.min(seed, p.n - 1);
            float[] so = new float[qEnd + 1];
            for (int k = a + 1; k <= qEnd; k++) so[k] = so[k - 1] + (float) Math.hypot(p.r[k] - p.r[k - 1], p.c[k] - p.c[k - 1]);
            float[] qAt = new float[len];
            int at = a;
            for (int t = 0; t < len; t++) {
                float want = len > 1 ? t / (float) (len - 1) * so[qEnd] : 0f;
                while (at < qEnd && so[at + 1] < want) at++;
                float span = at < qEnd ? so[at + 1] - so[at] : 0f;
                float u = span > 0f ? Math.min(1f, (want - so[at]) / span) : 0f;
                qAt[t] = at < qEnd ? p.q[at] + u * (p.q[at + 1] - p.q[at]) : p.q[qEnd];
            }
            Poly full = fromPixels(p, path, qAt, p.entryC != null, true, a, toRiver ? -1 : seed);
            full.joins = p.joins;
            // the pieces, as ranges of full's vertices: split at every sill of the ground under the
            // course higher than the river can cut through
            List<int[]> segs = new ArrayList<>();
            int s0 = 0, k0 = full.interiorStart, k1 = full.interiorEnd;
            float low = Float.MAX_VALUE;
            int lowAt = k0;
            // the level the course leaves the cell at, which it cannot cut below
            float exitLevel = full.exitC != null && full.fix[full.n - 1] ? full.crossingAt(full.exitC, full.n - 1) : -Float.MAX_VALUE;
            for (int k = k0; k <= k1; k++) {
                if (full.fix[k]) continue;
                float gk = full.groundUnder(k);

                if (gk < low) {
                    low = gk;
                    lowAt = k;
                } else if (gk - low > maxCut(full.q[k], 0f) - incision(full.q[k]) + splitMinM()) {
                    // past the sill's top, where the ground has fallen well below it
                    float top = gk, drop = Math.max(enough, 8f);
                    int u = k, topAt = k;
                    while (u + 1 <= k1 && !full.fix[u + 1] && full.groundUnder(u + 1) > top - drop) {
                        u++;
                        if (full.groundUnder(u) > top) {
                            top = full.groundUnder(u);
                            topAt = u;
                        }
                    }
                    // the hollow before the sill fills to where the water spills over it, cut as
                    // deep as the river can: a lake (a tarn), where it stays small and inside the cell
                    Lake tarn = tarn(pixelOf(full.r[lowAt], full.c[lowAt]), top - maxCut(full.q[topAt], 0f), z, edges);
                    if (tarn != null) {
                        tarns.add(tarn);
                        k = u;
                        low = Float.MAX_VALUE;
                        continue;
                    }
                    segs.add(new int[]{s0, lowAt});
                    s0 = Math.min(u + 1, full.n - 1);
                    k = s0;
                    low = s0 <= k1 ? full.groundUnder(s0) : Float.MAX_VALUE;
                    lowAt = s0;
                }
            }
            if (exitLevel - low > POOL_M && s0 <= k1 && lowAt >= s0) {
                // the crossing it leaves by stands higher than the water could rise to in a pool:
                // the water ends before it, and the crossing is fed by a spring
                segs.add(new int[]{s0, lowAt});
                s0 = k1 + 1;
            }
            segs.add(new int[]{s0, full.n - 1});
            List<Poly> out = new ArrayList<>();
            int nseg = segs.size();
            for (int g = 0; g < nseg; g++) {
                int[] sg = segs.get(g);
                boolean first = g == 0, lastSeg = g == nseg - 1;
                Poly o = new Poly();
                if (first) o.entryC = full.entryC;
                int span = sg[1] - sg[0];
                for (int k = sg[0]; k <= sg[1]; k++) {
                    float qk = full.q[k];
                    // a piece rising from a spring below a sill gathers its water on the way
                    if (!first && !full.fix[k]) qk *= 0.3f + 0.7f * (k - sg[0]) / Math.max(1f, span);
                    o.add(full.r[k], full.c[k], full.lv[k], qk, full.fix[k]);
                }
                o.interiorStart = first ? full.interiorStart : 0;
                if (lastSeg) {
                    o.interiorEnd = Math.max(o.interiorStart, full.interiorEnd - sg[0]);
                    o.exitC = full.exitC;
                    o.joins = full.joins;
                    if (o.exitC != null || toRiver || nseg == 1 || o.lengthFrom(o.interiorStart) >= pieceMinM()) out.add(o);
                    continue;
                }
                // on down to the bottom of the hollow before the sill
                int[] pit = toPit(new int[]{pixelOf(o.r[o.n - 1], o.c[o.n - 1])}, z, closed);
                for (int t = 1; t < pit.length; t++) {
                    float pr = (pit[t] / cells + 0.5f) / LC, pc = (pit[t] % cells + 0.5f) / LC;
                    o.add(pr, pc, grid.fine.at((grid.fi * CL + pr) * LC, (grid.fj * CL + pc) * LC), o.q[o.n - 1], false);
                }
                o.interiorEnd = o.n - 1;
                o.pondEnd = true;
                if (o.entryC != null || o.lengthFrom(o.interiorStart) >= pieceMinM()) out.add(o);
            }
            // the last piece is the course that goes on (when the one reaching the seed was left
            // out, a piece ending in a pond takes its place)
            return out;
        }

        /** The pixels pix, continued down the steepest way to the bottom of the hollow the last one lies in (at most 8 more, 240 m). */
        int[] toPit(int[] pix, float[] z, boolean[] closed) {
            int cells = HydroNetwork.CELL;
            int[] buf = Arrays.copyOf(pix, pix.length + 8);
            int m = pix.length, v = pix[m - 1];
            for (int s = 0; s < 8; s++) {
                int row = v / cells, col = v % cells, best = -1;
                float bz = z[v];
                for (int d = 0; d < 8; d++) {
                    int nr = row + NEIGHBOUR_R[d], nc = col + NEIGHBOUR_C[d];
                    if (nr < 0 || nc < 0 || nr >= cells || nc >= cells) continue;
                    int u = nr * cells + nc;
                    if (closed[u] || z[u] >= bz) continue;
                    bz = z[u];
                    best = u;
                }
                if (best < 0) break;
                buf[m++] = best;
                v = best;
            }
            return Arrays.copyOf(buf, m);
        }

        /**
         * Terrain version 5: a course along the cell's pixels pix with discharge qs, in place of
         * p's course from its vertex a: every second pixel, rounded by two rounds of corner cutting;
         * after p's entry corridor where keepEntry, from p's own start where atSource, and followed
         * by the rest of p's course from vertex restFrom where that is 0 or more. Its levels are the
         * ground's until {@link Poly#groundLevels} works them out.
         */
        Poly fromPixels(Poly p, int[] pix, float[] qs, boolean keepEntry, boolean atSource, int a, int restFrom) {
            int cells = HydroNetwork.CELL, len = pix.length;
            float[] pr = new float[len / 2 + 3], pc = new float[pr.length], pq = new float[pr.length];
            int m = 0;
            pr[m] = atSource ? p.r[a] : (pix[0] / cells + 0.5f) / LC;
            pc[m] = atSource ? p.c[a] : (pix[0] % cells + 0.5f) / LC;
            pq[m++] = qs[0];
            for (int t = 2; t < len - 1; t += 2) {
                pr[m] = (pix[t] / cells + 0.5f) / LC;
                pc[m] = (pix[t] % cells + 0.5f) / LC;
                pq[m++] = qs[t];
            }
            if (len > 1) {
                pr[m] = (pix[len - 1] / cells + 0.5f) / LC;
                pc[m] = (pix[len - 1] % cells + 0.5f) / LC;
                pq[m++] = qs[len - 1];
            }
            for (int round = 0; round < 2 && m > 2; round++) {
                float[] nr = new float[2 * m], nc = new float[2 * m], nq = new float[2 * m];
                int k2 = 0;
                nr[k2] = pr[0];
                nc[k2] = pc[0];
                nq[k2++] = pq[0];
                for (int k = 0; k + 1 < m; k++) {
                    if (k > 0) {
                        nr[k2] = 0.75f * pr[k] + 0.25f * pr[k + 1];
                        nc[k2] = 0.75f * pc[k] + 0.25f * pc[k + 1];
                        nq[k2++] = 0.75f * pq[k] + 0.25f * pq[k + 1];
                    }
                    if (k + 2 < m) {
                        nr[k2] = 0.25f * pr[k] + 0.75f * pr[k + 1];
                        nc[k2] = 0.25f * pc[k] + 0.75f * pc[k + 1];
                        nq[k2++] = 0.25f * pq[k] + 0.75f * pq[k + 1];
                    }
                }
                nr[k2] = pr[m - 1];
                nc[k2] = pc[m - 1];
                nq[k2++] = pq[m - 1];
                pr = nr;
                pc = nc;
                pq = nq;
                m = k2;
            }
            Poly o = new Poly();
            if (keepEntry) {
                o.entryC = p.entryC;
                for (int k = 0; k < a; k++) o.add(p.r[k], p.c[k], p.lv[k], p.q[k], p.fix[k]);
            }
            o.interiorStart = o.size();
            for (int k = 0; k < m; k++) {
                float ground = grid.fine.at((grid.fi * CL + pr[k]) * LC, (grid.fj * CL + pc[k]) * LC);
                o.add(pr[k], pc[k], ground, pq[k], false);
            }
            int end = o.size() - 1;
            if (restFrom >= 0) {
                o.exitC = p.exitC;
                for (int k = restFrom; k < p.n; k++) o.add(p.r[k], p.c[k], p.lv[k], p.q[k], p.fix[k]);
                o.interiorEnd = restFrom <= p.interiorEnd ? end + 1 + (p.interiorEnd - restFrom) : end;
            } else {
                o.interiorEnd = end;
            }
            return o;
        }

        /**
         * Terrain version 5: a round pond where course p ends in a hollow before a sill it cannot
         * cut through (see {@link #split}), dug a little below the lowest ground around it, or null
         * where there is no room for one inside the cell.
         */
        Reach pond(Poly p) {
            int k = p.n - 1;
            float qk = p.q[k];
            float edge = Math.min(Math.min(p.r[k], CL - p.r[k]), Math.min(p.c[k], CL - p.c[k])) * SAMPLE_M;
            float radius = pondRadius(p);
            float bank = bankM(radius * 0.5f);
            if (radius < 20f) return null;
            float oi = p.ni(k), oj = p.nj(k);
            float level = Math.min(p.lv[k], grid.fine.minAround(oi, oj, radius / RES) - incision(qk));
            float lim = edge - 10f;
            float depth = Math.max(2f, radius / 20f);
            return new Reach(new float[]{oi, oi + 0.01f}, new float[]{oj, oj}, new float[]{level, level},
                    new float[]{radius, radius}, new float[]{depth, depth}, new float[]{bank, bank}, new float[]{lim, lim}, false);
        }

        /** Radius (m) of the pond course p ends in ({@link #pond}): below 20 there is no room for one. */
        float pondRadius(Poly p) {
            int k = p.n - 1;
            float edge = Math.min(Math.min(p.r[k], CL - p.r[k]), Math.min(p.c[k], CL - p.c[k])) * SAMPLE_M;
            float radius = Math.min(Math.max(30f, 20f + 12f * (float) Math.sqrt(Math.max(p.q[k], 0.5f))), 150f);
            return Math.min(radius, edge - bankM(radius * 0.5f) - 20f);
        }

        /** The cell's pixel (row * {@link HydroNetwork#CELL} + column) at local sample position (r, c). */
        int pixelOf(float r, float c) {
            int cells = HydroNetwork.CELL;
            int row = Math.max(0, Math.min(cells - 1, (int) Math.floor(r * LC)));
            int col = Math.max(0, Math.min(cells - 1, (int) Math.floor(c * LC)));
            return row * cells + col;
        }

        /** Marks the cell's pixels within rad pixels of the segment between local sample positions (r0, c0) and (r1, c1). */
        void markNear(boolean[] mask, float r0, float c0, float r1, float c1, float rad) {
            int cells = HydroNetwork.CELL;
            float y0 = r0 * LC, x0 = c0 * LC, dy = (r1 - r0) * LC, dx = (c1 - c0) * LC;
            float l2 = dy * dy + dx * dx;
            int a0 = Math.max(0, (int) Math.floor(Math.min(y0, y0 + dy) - rad));
            int a1 = Math.min(cells - 1, (int) Math.ceil(Math.max(y0, y0 + dy) + rad));
            int b0 = Math.max(0, (int) Math.floor(Math.min(x0, x0 + dx) - rad));
            int b1 = Math.min(cells - 1, (int) Math.ceil(Math.max(x0, x0 + dx) + rad));
            for (int row = a0; row <= a1; row++) {
                for (int col = b0; col <= b1; col++) {
                    float py = row + 0.5f, px = col + 0.5f;
                    float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((py - y0) * dy + (px - x0) * dx) / l2)) : 0f;
                    float ey = y0 + t * dy - py, ex = x0 + t * dx - px;
                    if (ey * ey + ex * ex <= rad * rad) mask[row * cells + col] = true;
                }
            }
        }

        /** Marks the cell's pixels along the segment between local sample positions (r0, c0) and (r1, c1) as seeds of the given value, where none is yet. */
        void markSeeds(int[] seedOf, float r0, float c0, float r1, float c1, int value) {
            float len = (float) Math.hypot(r1 - r0, c1 - c0) * LC;
            int steps = Math.max(1, (int) Math.ceil(len / 0.5f));
            for (int s = 0; s <= steps; s++) {
                float t = s / (float) steps;
                int v = pixelOf(r0 + t * (r1 - r0), c0 + t * (c1 - c0));
                if (seedOf[v] < 0) seedOf[v] = value;
            }
        }

        /**
         * Terrain version 5: the way water takes down the cell's finished ground z from pixel src
         * to the nearest seed (a pixel whose seedOf is 0 or more). A priority flood from the seeds
         * over the pixels not closed, lowest first and across flats and hollows breadth first
         * (Barnes, Lehman and Mulla 2014), reaches every pixel over the lowest pass between it and a
         * seed, from its lowest neighbour; the pixels that reached each one lead from src down to a
         * seed. Returns those pixels, from src to the seed, or null where there is no way; fill
         * takes the height of that pass at each pixel reached on the way.
         */
        /**
         * Relief version 6: how far (pixels) the strip a re-laid course keeps clear of a cell's
         * edge reaches in beyond what its banks need, at world pixel along on the edge at world
         * pixel line across (horizontal edges when axis is 0): 0 to about 13 pixels, swinging over
         * a kilometre or two.
         */
        float edgeSwing(int along, int line, int axis) {
            float n = meander.GetNoise(along / 45f, line / 45f + 97.3f * axis + 503.1f);
            return 13f * Math.max(0f, Math.min(1f, 0.45f + 0.9f * n));
        }

        int[] downhillPath(float[] z, boolean[] closed, int[] seedOf, int src, float[] fill) {
            int cells = HydroNetwork.CELL, nn = cells * cells;
            int[] from = new int[nn];
            Arrays.fill(from, -2);
            Arrays.fill(fill, Float.NEGATIVE_INFINITY);
            long[] heap = new long[nn];
            int[] pit = new int[nn];
            int hn = 0, ph = 0, pt = 0;
            for (int v = 0; v < nn; v++) {
                if (seedOf[v] < 0) continue;
                from[v] = -1;
                fill[v] = z[v];
                hn = heapPush(heap, hn, floodKey(z[v], v));
            }
            // relief version 6: across flats and filled hollows the water is led by a faint
            // undulation of the ground (under a metre) rather than breadth first, which drew it
            // in ruler-straight lines across them
            boolean wander = com.github.xandergos.terraindiffusionmc.world.WorldRelief.valleys();
            int gr0 = grid.ci * cells, gc0 = grid.cj * cells;
            while (ph < pt || hn > 0) {
                int v;
                if (ph < pt) {
                    v = pit[ph++];
                } else {
                    v = (int) heap[0];
                    hn = heapPop(heap, hn);
                }
                int row = v / cells, col = v % cells;
                for (int d = 0; d < 8; d++) {
                    int nr = row + NEIGHBOUR_R[d], nc = col + NEIGHBOUR_C[d];
                    if (nr < 0 || nc < 0 || nr >= cells || nc >= cells) continue;
                    int u = nr * cells + nc;
                    if (from[u] != -2 || closed[u] && u != src) continue;
                    if (wander) {
                        from[u] = v;
                        if (u == src) break;
                        fill[u] = Math.max(z[u], fill[v]);
                        float bump = FLAT_WANDER_M * meander.GetNoise((gr0 + nr) / 9f, wc(gc0 + nc, HydroNetwork.CELL) / 9f + 311.7f);
                        hn = heapPush(heap, hn, floodKey(fill[u] + bump, u));
                        continue;
                    }
                    from[u] = v;
                    if (u == src) {
                        int len = 0;
                        for (int w = src; w >= 0; w = from[w]) len++;
                        int[] path = new int[len];
                        int k = 0;
                        for (int w = src; w >= 0; w = from[w]) path[k++] = w;
                        return path;
                    }
                    if (z[u] <= fill[v]) {
                        fill[u] = fill[v];
                        pit[pt++] = u;
                    } else {
                        fill[u] = z[u];
                        hn = heapPush(heap, hn, floodKey(z[u], u));
                    }
                }
                if (wander && from[src] != -2) {
                    int len = 0;
                    for (int w = src; w >= 0; w = from[w]) len++;
                    int[] path = new int[len];
                    int k = 0;
                    for (int w = src; w >= 0; w = from[w]) path[k++] = w;
                    return path;
                }
            }
            return null;
        }

        /**
         * Terrain version 5: a way from pixel src down to a seed that climbs as little as it can,
         * at most enough (m) where there is one. The way water takes ({@link #downhillPath}) climbs
         * only out of the hollows it crosses (a basin it would fill to its brim); where it climbs
         * more than enough, it is sought again with the deepest parts of those hollows closed
         * (deeper than half the climb below their brim), up to six times, so that it goes round
         * them. Returns the way that climbs least (pixels from src to the seed), or null where there
         * is no way at all.
         */
        int[] lowWay(float[] z, boolean[] closed, int[] seedOf, int src, float enough) {
            float[] fill = new float[z.length];
            int[] best = downhillPath(z, closed, seedOf, src, fill);
            if (best == null) return null;
            float bestClimb = climb(z, best);
            boolean[] shut = closed;
            for (int round = 0; round < 6 && bestClimb > enough; round++) {
                float deep = 0.5f * bestClimb;
                shut = shut.clone();
                for (int v = 0; v < z.length; v++) if (v != src && fill[v] - z[v] > deep) shut[v] = true;
                int[] path = downhillPath(z, shut, seedOf, src, fill);
                if (path == null) break;
                float c = climb(z, path);
                if (c < bestClimb) {
                    best = path;
                    bestClimb = c;
                }
            }
            return best;
        }

        /** How far (m) the ground z rises along pixels path above its lowest point before. */
        float climb(float[] z, int[] path) {
            float low = Float.MAX_VALUE, most = 0f;
            for (int v : path) {
                low = Math.min(low, z[v]);
                most = Math.max(most, z[v] - low);
            }
            return most;
        }

        /** A closed basin in dry country: the river dies away on a salt pan instead of ending in a lake. */
        boolean playa() {
            HydroNetwork.Cell c = hydro.cell(grid.ci, grid.cj);
            boolean dry = HydroNetwork.pet(c.temperature()) / Math.max(1f, c.precipitation()) > 2f;
            // (relief version 5) a river dying away in dry country, its water lost to its bed and the
            // air, ends on a dry flat too, not in a lake
            return dry && (c.is(HydroNetwork.ENDORHEIC) || com.github.xandergos.terraindiffusionmc.world.WorldRelief.basins());
        }

        /**
         * The lakes along the rivers: every basin a river stands in more than
         * {@link #LAKE_MIN_DEPTH} deep, filled to its level. A basin reaching the cell's outermost
         * samples is left to the channel (a shallow pool the route could not lower).
         */
        void collectLakes(float[] lvl, List<Lake> out) {
            int n = CL * CL;
            boolean[] done = new boolean[n];
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            for (Branch b : branches) {
                for (int v : b.path) {
                    if (done[v]) continue;
                    float level = lvl[v];
                    if (level - grid.at(v / CL, v % CL) <= LAKE_MIN_DEPTH) continue;
                    boolean known = false;
                    for (Lake o : out) known |= o.ci == grid.ci && o.cj == grid.cj && o.has(v) && Math.abs(o.basinLevel - level) < 0.5f;
                    if (known) continue;
                    boolean[] mask = new boolean[n];
                    boolean open = false;
                    mask[v] = true;
                    queue.add(v);
                    while (!queue.isEmpty()) {
                        int u = queue.poll();
                        done[u] = true;
                        int ur = u / CL, uc = u % CL;
                        if (ur == 0 || uc == 0 || ur == CL - 1 || uc == CL - 1) open = true;
                        for (int d = 0; d < 8; d++) {
                            int wr = ur + HydroNetwork.DI[d], wc = uc + HydroNetwork.DJ[d];
                            if (wr < 0 || wc < 0 || wr >= CL || wc >= CL) continue;
                            int w = wr * CL + wc;
                            if (!mask[w] && grid.at(wr, wc) < level) {
                                mask[w] = true;
                                queue.add(w);
                            }
                        }
                    }
                    if (open) continue;
                    float lakeLevel = grid.fine != null ? onGround(mask, level) : level;
                    if (Float.isNaN(lakeLevel)) continue;
                    Lake lake = new Lake(grid.ci, grid.cj, lakeLevel, mask);
                    lake.basinLevel = level;
                    out.add(lake);
                }
            }
        }

        /**
         * Terrain version 3: the level a basin's lake can hold in the finished ground, no higher
         * than the lowest ground just outside its samples (so it never stands on a built rim), or
         * NaN where that leaves it shallower than {@link #LAKE_MIN_DEPTH}.
         */
        float onGround(boolean[] mask, float level) {
            float rim = Float.MAX_VALUE, bottom = Float.MAX_VALUE, around = 0.5f * LC;
            for (int u = 0; u < mask.length; u++) {
                if (!mask[u]) continue;
                int ur = u / CL, uc = u % CL;
                bottom = Math.min(bottom, fineAtSample(ur, uc, around));
                for (int d = 0; d < 8; d++) {
                    int wr = ur + HydroNetwork.DI[d], wc = uc + HydroNetwork.DJ[d];
                    if (wr < 0 || wc < 0 || wr >= CL || wc >= CL || mask[wr * CL + wc]) continue;
                    rim = Math.min(rim, fineAtSample(wr, wc, around));
                }
            }
            float lv = Math.min(level, rim);
            return lv - bottom > LAKE_MIN_DEPTH ? lv : Float.NaN;
        }

        /** Lowest finished ground within {@code radius} native pixels of sample (r, c)'s centre. */
        private float fineAtSample(int r, int c, float radius) {
            return grid.fine.minAround((grid.fi * CL + r + 0.5f) * LC, (grid.fj * CL + c + 0.5f) * LC, radius);
        }

        /** Largest terminal lake (pixels of 30 m) a closed basin holds in one cell: about 18 km^2. */
        static final int TERMINAL_MAX_PX = 20000;

        /**
         * Relief version 5: the still lake a river ends in, in a closed basin, filling the hollow of
         * the finished ground around sample node from its lowest point up to the level at which
         * the lake's evaporation takes all that flows in: area = inflow / (lake evaporation - rain)
         * (the steady state of a terminal lake, as Great Salt Lake or Lake Chad stand), or up to
         * where it would spill out of the hollow, reach the cell's edge or another lake. Null where
         * no hollow holds water at least {@link #LAKE_MIN_DEPTH} deep.
         */
        Lake balanceLake(int node, float q, List<Lake> lakes) {
            int cells = HydroNetwork.CELL;
            float[] z = new float[cells * cells];
            FineGround fg = grid.fine;
            int pad = FineGround.PAD;
            for (int row = 0; row < cells; row++) System.arraycopy(fg.g, (row + pad) * fg.n + pad, z, row * cells, cells);
            boolean[] closed = new boolean[cells * cells];
            for (int v = 0; v < closed.length; v++) closed[v] = z[v] < 0f;
            for (Lake lk : lakes) markLake(closed, lk, z);
            // pixels kept dry by the cell's edge, for the lake's banks
            int margin = endPit < 0 ? 12 : Math.max(3, Math.min(12, Math.min(Math.min(endPit / cells, cells - 1 - endPit / cells),
                    Math.min(endPit % cells, cells - 1 - endPit % cells)) - 3));
            for (int row = 0; row < cells; row++) {
                for (int col = 0; col < cells; col++) {
                    if (row < margin || col < margin || row >= cells - margin || col >= cells - margin) closed[row * cells + col] = true;
                }
            }
            // the lowest pixel around the river's end
            int r0 = (node / CL) * LC, c0 = (node % CL) * LC, pit = endPit >= 0 && !closed[endPit] ? endPit : -1;
            for (int row = Math.max(0, r0 - LC); row < Math.min(cells, r0 + 2 * LC) && endPit < 0; row++) {
                for (int col = Math.max(0, c0 - LC); col < Math.min(cells, c0 + 2 * LC); col++) {
                    int v = row * cells + col;
                    if (!closed[v] && (pit < 0 || z[v] < z[pit])) pit = v;
                }
            }
            if (pit < 0) return null;
            HydroNetwork.Cell c = hydro.cell(grid.ci, grid.cj);
            float evap = 1.25f * HydroNetwork.pet(c.temperature()) - c.precipitation();   // mm/yr
            int want = TERMINAL_MAX_PX;
            if (evap > 0f) {
                double area = Math.max(q, 0f) / (evap / 1000.0 / HydroNetwork.YEAR_S);   // m^2
                want = (int) Math.max(1, Math.min(TERMINAL_MAX_PX, area / (RES * RES)));
            }
            // the highest level whose lake stays within the area the inflow keeps (and the hollow)
            float lo = z[pit] + LAKE_MIN_DEPTH + 0.05f, hi = z[pit] + 400f;
            Lake best = tarn(pit, lo, z, closed, want);
            if (best == null) return null;
            for (int it = 0; it < 14 && hi - lo > 0.25f; it++) {
                float mid = 0.5f * (lo + hi);
                Lake lk = tarn(pit, mid, z, closed, want);
                if (lk != null) {
                    best = lk;
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            return best;
        }

        /** The sample row and column (in fractions) a tree ending in a closed basin ends at: where it was run to, or the middle of its node. */
        private float endRow(int node) {
            return endPit >= 0 ? (endPit / HydroNetwork.CELL + 0.5f) / LC : node / CL + 0.5f;
        }

        private float endCol(int node) {
            return endPit >= 0 ? (endPit % HydroNetwork.CELL + 0.5f) / LC : node % CL + 0.5f;
        }

        /** A small round lake where a river ends in a closed basin. */
        Reach lake(int node, float q) {
            float r = endRow(node), c = endCol(node);
            float edge = Math.min(Math.min(r, CL - r), Math.min(c, CL - c)) * SAMPLE_M;
            float radius = Math.min(Math.max(60f, 40f + 18f * (float) Math.sqrt(Math.max(q, 1f))), 400f);
            float bank = bankM(radius * 0.5f);
            radius = Math.min(radius, edge - bank - 20f);
            if (radius < 30f) return null;
            float level = grid.at(node / CL, node % CL);
            if (grid.fine != null) {
                level = Math.min(level, grid.fine.minAround((grid.fi * CL + r) * LC, (grid.fj * CL + c) * LC,
                        radius / RES) - incision(q));
            }
            float lim = edge - 10f;
            float oi = (grid.fi * CL + r) * LC, oj = (grid.fj * CL + c) * LC;
            return new Reach(new float[]{oi, oi + 0.01f}, new float[]{oj, oj}, new float[]{level, level},
                    new float[]{radius, radius}, new float[]{Math.max(3f, radius / 25f), Math.max(3f, radius / 25f)},
                    new float[]{bank, bank}, new float[]{lim, lim}, false);
        }

        /** The level a branch's water has fallen to when it gets to the exit: the lowest ground on its way. */
        float reachedLevel(Branch b, int[] next) {
            float cm = b.startLevel;
            int v = b.start, guard = 0;
            while (v >= 0 && guard++ < CL * CL) {
                cm = Math.min(cm, grid.at(v / CL, v % CL));
                v = next[v];
            }
            return cm;
        }

        /**
         * Spreads the fall to a gorge exit over the stretch where the river runs below the ground
         * (at least {@link #RAPIDS_MIN_SAMPLES} samples), instead of one step at the crossing.
         */
        void rapids(int[] path, float[] lv, float[] plen, float exitLevel) {
            int pl = path.length;
            if (pl < 2) return;
            int g0 = 0;
            for (int k = 0; k < pl; k++) if (grid.at(path[k] / CL, path[k] % CL) <= lv[k] + 1f) g0 = k;
            g0 = Math.min(g0, Math.max(0, pl - 1 - RAPIDS_MIN_SAMPLES));
            float top = lv[g0], len0 = plen[path[g0]];
            if (len0 <= 0f || top <= exitLevel) return;
            for (int k = g0 + 1; k < pl; k++) {
                float t = Math.max(0f, Math.min(1f, plen[path[k]] / len0));
                lv[k] = Math.min(lv[k], exitLevel + (top - exitLevel) * t);
            }
        }

        /** Deepest water the branches would stand in behind the exit sill. */
        float probePond(List<Branch> branches, int[] next, float exitLevel) {
            float pond = 0f;
            for (Branch b : branches) {
                float cm = b.startLevel;
                int v = b.start, guard = 0;
                while (v >= 0 && guard++ < CL * CL) {
                    cm = Math.min(cm, grid.at(v / CL, v % CL));
                    pond = Math.max(pond, exitLevel - cm);
                    v = next[v];
                }
            }
            return pond;
        }

        int argmin() {
            float best = Float.MAX_VALUE;
            int bi = (CL / 2) * CL + CL / 2;
            for (int r = grid.lo; r <= grid.hi; r++)
                for (int c = grid.lo; c <= grid.hi; c++)
                    if (grid.at(r, c) < best) {
                        best = grid.at(r, c);
                        bi = r * CL + c;
                    }
            return bi;
        }

        /** Where a river rising in the cell starts: a valley floor about half a cell above the exit. */
        int spring(float[] plen, float exitLevel) {
            if (headwater) {
                int hv = valleyHead(plen, exitLevel);
                if (hv >= 0) return hv;
            }
            float best = Float.MAX_VALUE;
            int bi = -1;
            float far = -1f;
            int farI = argmin();
            float floor = mode == EDGE && !setExit ? exitLevel + 2f : -Float.MAX_VALUE;
            for (int r = grid.lo; r <= grid.hi; r++)
                for (int c = grid.lo; c <= grid.hi; c++) {
                    int v = r * CL + c;
                    float l = plen[v];
                    if (l > far && grid.at(r, c) >= floor) {
                        far = l;
                        farI = v;
                    }
                    if (l < springRange[0] || l > springRange[1] || grid.at(r, c) < floor) continue;
                    float s = grid.at(r, c) + 6f * hash01(grid.ci * CL + r, wc(grid.cj * CL + c, CL), 11);
                    if (s < best) {
                        best = s;
                        bi = v;
                    }
                }
            return bi >= 0 ? bi : farI;
        }

        /**
         * Where a river rising in the cell starts: the head of the longest valley draining to the
         * exit, a hollow (lower than the ground around it) from which the way down never climbs
         * more than a few metres over a saddle. Real streams begin in such valley heads below the
         * crests, and grow as the slopes around feed them.
         */
        int valleyHead(float[] plen, float exitLevel) {
            float floor = mode == EDGE && !setExit ? exitLevel + 2f : -Float.MAX_VALUE;
            float bestS = -Float.MAX_VALUE;
            int bi = -1;
            for (int r = grid.lo; r <= grid.hi; r++)
                for (int c = grid.lo; c <= grid.hi; c++) {
                    int v = r * CL + c;
                    float l = plen[v], e = grid.at(r, c);
                    if (l < 0.3f * CL || e < floor || next[v] < 0) continue;
                    float around = 0f;
                    for (int d = 0; d < 8; d++) around += grid.at(r + HydroNetwork.DI[d], c + HydroNetwork.DJ[d]);
                    if (around / 8f - e < 1.5f) continue;   // on a slope or a crest, not in a hollow
                    float s = l + 3f * hash01(grid.ci * CL + r, wc(grid.cj * CL + c, CL), 13);
                    if (s <= bestS) continue;
                    // the way down must not climb over a saddle
                    float cm = e, rise = 0f;
                    int u = next[v], guard = 0;
                    while (u >= 0 && guard++ < CL * CL) {
                        float eu = grid.at(u / CL, u % CL);
                        if (eu > cm) rise = Math.max(rise, eu - cm);
                        else cm = eu;
                        u = next[u];
                    }
                    if (rise > 12f) continue;
                    bestS = s;
                    bi = v;
                }
            return bi;
        }

        /**
         * Terrain version 4: small streams rising in the side valleys of the cell and running
         * down into its river (or straight to the sea), so a river gathers streams along its way
         * as real ones do, beside the rivers coming in over the cell's edges. One to three, by how
         * much water the cell's own ground sheds; each starts in a hollow at least about 1.5 km
         * up its valley, keeps away from the river and from the others, and runs down the way the
         * water goes without standing in a pool. Their water is part of what the cell sheds, so
         * the river leaves with the same discharge.
         */
        private void addStreams() {
            float qMax = 0f, qIn = 0f;
            for (Branch b : branches) {
                qMax = Math.max(qMax, b.q);
                qIn += b.q;
            }
            float local = qOut - qIn;
            if (local < 0.6f || qMax <= 0f) return;
            int want = local > 6f ? 3 : local > 2f ? 2 : 1;
            float qs = Math.min(0.25f * qMax, Math.max(0.4f, 0.3f * local / want));
            int n = CL * CL;
            // distance (samples, chessboard) from the river's course
            int[] dist = new int[n];
            Arrays.fill(dist, Integer.MAX_VALUE);
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            for (Branch b : branches) {
                for (int v : trace(b.start, next)) {
                    if (dist[v] != 0) {
                        dist[v] = 0;
                        queue.add(v);
                    }
                }
            }
            boolean[] onRiver = new boolean[n];
            for (int v = 0; v < n; v++) onRiver[v] = dist[v] == 0;
            while (!queue.isEmpty()) {
                int v = queue.poll(), r = v / CL, c = v % CL;
                for (int d = 0; d < 8; d++) {
                    int rr = r + HydroNetwork.DI[d], cc = c + HydroNetwork.DJ[d];
                    if (rr < 0 || cc < 0 || rr >= CL || cc >= CL) continue;
                    int u = rr * CL + cc;
                    if (dist[u] > dist[v] + 1) {
                        dist[u] = dist[v] + 1;
                        queue.add(u);
                    }
                }
            }
            // candidate heads: hollows well up their valleys, away from the river
            List<int[]> cands = new ArrayList<>();
            int lo = Math.max(grid.lo, 3), hi = Math.min(grid.hi, CL - 4);
            for (int r = lo; r <= hi; r++) {
                for (int c = lo; c <= hi; c++) {
                    int v = r * CL + c;
                    float e = grid.at(r, c);
                    if (dist[v] < 5 || next[v] < 0 || e <= 0f || fill[v] > e + 0.5f) continue;
                    float around = 0f;
                    for (int d = 0; d < 8; d++) around += grid.at(r + 2 * HydroNetwork.DI[d], c + 2 * HydroNetwork.DJ[d]);
                    float hollow = around / 8f - e;
                    if (hollow < 1f) continue;
                    float score = hollow + 0.6f * dist[v] + 4f * hash01(grid.ci * CL + r, wc(grid.cj * CL + c, CL), 17);
                    cands.add(new int[]{v, Math.round(score * 100f)});
                }
            }
            cands.sort((x, y) -> y[1] != x[1] ? Integer.compare(y[1], x[1]) : Integer.compare(x[0], y[0]));
            List<Integer> chosen = new ArrayList<>();
            boolean[] taken = new boolean[n];
            for (int[] cand : cands) {
                if (chosen.size() >= want) break;
                int v = cand[0];
                boolean near = false;
                for (int o : chosen) {
                    if (Math.max(Math.abs(o / CL - v / CL), Math.abs(o % CL - v % CL)) < 7) near = true;
                }
                if (near) continue;
                // the way down: no pools, no climb over a saddle, at least six samples before it
                // meets the river or another stream (which it then joins)
                int[] path = trace(v, next);
                int len = 0;
                boolean ok = true;
                float cm = grid.at(v / CL, v % CL);
                for (int u : path) {
                    if (onRiver[u] || taken[u]) break;
                    float eu = grid.at(u / CL, u % CL);
                    if (fill[u] > eu + 1f || eu > cm + 6f) {
                        ok = false;
                        break;
                    }
                    cm = Math.min(cm, eu);
                    len++;
                }
                if (!ok || len < 6) continue;
                for (int k = 0; k < len; k++) taken[path[k]] = true;
                chosen.add(v);
                branches.add(new Branch(v, qs, grid.at(v / CL, v % CL), null));
            }
        }

        int[] trace(int start, int[] next) {
            int[] buf = new int[CL * CL];
            int n = 0, v = start;
            while (v >= 0 && n < buf.length) {
                buf[n++] = v;
                v = next[v];
            }
            return Arrays.copyOf(buf, n);
        }

        /** A polyline in local sample coordinates, with level and discharge per vertex. */
        final class Poly {
            float[] r = new float[64], c = new float[64], lv = new float[64], q = new float[64];
            boolean[] fix = new boolean[64];
            int n;
            int interiorStart, interiorEnd;
            int joins = -1;
            /** Whether its levels were graded to the sea ({@link #gradeToSea}). */
            boolean graded;
            /** How far (m) {@link #gradeToSea} lowered each interior vertex's water, while the planform is laid; else null. */
            float[] incision;
            /** The crossing it comes in by (its first vertex lies on the cell's edge), or null. */
            Crossing entryC;
            /** The crossing it leaves by (its last vertex lies on the cell's edge), or null. */
            Crossing exitC;

            int size() {
                return n;
            }

            void add(float rr, float cc, float l, float qq, boolean f) {
                if (n == r.length) {
                    r = Arrays.copyOf(r, n * 2);
                    c = Arrays.copyOf(c, n * 2);
                    lv = Arrays.copyOf(lv, n * 2);
                    q = Arrays.copyOf(q, n * 2);
                    fix = Arrays.copyOf(fix, n * 2);
                }
                r[n] = rr;
                c[n] = cc;
                lv[n] = l;
                q[n] = qq;
                fix[n] = f;
                n++;
            }

            /**
             * Terrain version 3: makes the course leave (and reach) each crossing's straight
             * corridor along it. The interior's first stretch, about {@link #BEND_IN} samples, is
             * replaced by a curve that starts in the corridor's direction and bends towards the
             * course beyond, so there is no sharp corner where the corridor ends; the smoothing
             * then rounds where the curve meets the course.
             */
            void bendIn() {
                int a = interiorStart, b = interiorEnd;
                if (b - a < 3) return;
                if (exitC != null && b + 2 < n && fix[b + 1] && fix[b + 2]) bend(b, -1, b + 1, b + 2, a);
                if (entryC != null && a >= 2 && fix[a - 1] && fix[a - 2]) bend(interiorStart, 1, interiorStart - 1, interiorStart - 2, interiorEnd);
            }

            /**
             * Replaces the vertices after v (walking by step, +1 or -1) up to about BEND_IN samples
             * along by a quadratic curve from v, leaving it in the direction from vertex far to
             * near (the corridor, near being its inner end, v at it or on its line further in),
             * to the vertex there. Stops short of vertex limit (the interior's other end).
             */
            private void bend(int v, int step, int near, int far, int limit) {
                float dr = r[near] - r[far], dc = c[near] - c[far];
                float len = (float) Math.hypot(dr, dc);
                if (len < 1e-6f) return;
                dr /= len;
                dc /= len;
                // v lies at the corridor's end or on its line further in (the interior keeps a margin from the edge)
                float vr = r[v] - r[near], vc = c[v] - c[near];
                if (Math.abs(vr * dc - vc * dr) > 0.3f || vr * dr + vc * dc < -0.3f) return;
                float total = 0f;
                for (int k = Math.min(v, limit); k < Math.max(v, limit); k++) total += (float) Math.hypot(r[k + 1] - r[k], c[k + 1] - c[k]);
                float want = Math.min(BEND_IN, 0.4f * total);
                int k = v;
                float along = 0f;
                while (along < want && k + step != limit) {
                    along += (float) Math.hypot(r[k + step] - r[k], c[k + step] - c[k]);
                    k += step;
                }
                if (Math.abs(k - v) < 2) return;
                float er = r[k] - r[v], ec = c[k] - c[v];
                float chord = (float) Math.hypot(er, ec);
                if (chord < 1e-3f || (er * dr + ec * dc) / chord < -0.2f) return;   // the course turns back
                float l = 0.5f * chord;
                float cr = r[v] + dr * l, cc = c[v] + dc * l;
                int m = Math.abs(k - v);
                for (int j = 1; j < m; j++) {
                    int idx = v + j * step;
                    float t = j / (float) m, u = 1f - t;
                    r[idx] = u * u * r[v] + 2f * u * t * cr + t * t * r[k];
                    c[idx] = u * u * c[v] + 2f * u * t * cc + t * t * c[k];
                }
            }

            /** Rounds of corner cutting on the interior, keeping its end points and the corridors. */
            void smooth(int rounds) {
                for (int it = 0; it < rounds; it++) {
                    int a = interiorStart, b = interiorEnd;
                    if (b - a < 2) return;
                    Poly o = new Poly();
                    for (int k = 0; k < a; k++) o.add(r[k], c[k], lv[k], q[k], fix[k]);
                    o.interiorStart = o.size();
                    o.add(r[a], c[a], lv[a], q[a], fix[a]);
                    for (int k = a; k < b; k++) {
                        o.add(0.75f * r[k] + 0.25f * r[k + 1], 0.75f * c[k] + 0.25f * c[k + 1],
                                0.75f * lv[k] + 0.25f * lv[k + 1], 0.75f * q[k] + 0.25f * q[k + 1], false);
                        o.add(0.25f * r[k] + 0.75f * r[k + 1], 0.25f * c[k] + 0.75f * c[k + 1],
                                0.25f * lv[k] + 0.75f * lv[k + 1], 0.25f * q[k] + 0.75f * q[k + 1], false);
                    }
                    o.add(r[b], c[b], lv[b], q[b], fix[b]);
                    o.interiorEnd = o.size() - 1;
                    for (int k = b + 1; k < n; k++) o.add(r[k], c[k], lv[k], q[k], fix[k]);
                    copyFrom(o);
                }
            }

            /**
             * Relief version 7: two rounds of smoothing of the interior (each vertex drawn halfway
             * towards the middle of its neighbours), keeping a vertex where it is wherever the move
             * would put it on ground more than {@link #SMOOTH_LIFT_M} above the pixel it was laid on
             * ({@code ground}, by interior vertex), so the course stays on the valley floor.
             */
            void smoothOnGround(float[] ground) {
                int a = interiorStart, b = interiorEnd;
                for (int it = 0; it < 2; it++) {
                    float[] nr = r.clone(), nc = c.clone();
                    for (int k = a + 1; k < b; k++) {
                        float rr = 0.5f * r[k] + 0.25f * (r[k - 1] + r[k + 1]), cc = 0.5f * c[k] + 0.25f * (c[k - 1] + c[k + 1]);
                        float g = grid.fine.at((grid.fi * CL + rr) * LC, (grid.fj * CL + cc) * LC);
                        if (g <= ground[k - a] + SMOOTH_LIFT_M) {
                            nr[k] = rr;
                            nc[k] = cc;
                        }
                    }
                    r = nr;
                    c = nc;
                }
            }

            /**
             * Relief version 7: the course of a stream. A stream is laid pixel by pixel down the 30 m
             * ground (D8), which draws it as straight runs between the pixels' centres: ruler
             * straight down an even slope and off the valley's lowest line wherever that runs
             * between the pixels. Here the interior is smoothed ({@link #smoothOnGround}), resampled
             * to a few metres, and laid in two steps:
             * <ol>
             *   <li>On the thalweg: each point moves across, up to {@link #STREAM_THALWEG_PX}, to
             *       the lowest ground of the blocks' (bicubic) surface, by a small cost per metre
             *       moved ({@link #STREAM_THALWEG_COST}), smoothed along the stream over a quarter
             *       wavelength, so it follows the valley's lowest line between the pixels.</li>
             *   <li>Wandering about it: the direction of the channel follows Ferguson's (1976)
             *       disturbed periodic model of meanders, a second-order autoregression of the
             *       direction angle, theta_k = b1 theta_k-1 + b2 theta_k-2 + e_k with b1 = 2 h
             *       cos(2 pi ds / lambda) and b2 = -h^2 (h = exp(-ds / lambda)): a damped
             *       Langbein and Leopold (1966) sine-generated curve kept going by random
             *       disturbances, so bends are irregular, as small streams' are. The wavelength
             *       lambda is {@link #PLAN_WAVE} channel widths, never under
             *       {@link #STREAM_WAVE_MIN_M}; the spread of the angle gives the stream its
             *       sinuosity (K = 1 / E[cos theta] = exp(sigma^2 / 2) for a Gaussian angle), which
             *       falls with the slope as Rosgen's (1994) stream types do:
             *       K = 1 + ({@link StreamBends#LEVEL_SINUOSITY} - 1) / (1 + S / 0.015): 1.45 on a
             *       flat floor (types C, E), 1.2 at 2 % (B), 1.1 at 5 % and 1.06 at 10 % (A),
             *       so steep mountain streams run nearly straight down their thalweg.</li>
             * </ol>
             * Both fade out over half a wavelength towards the interior's ends (a crossing's
             * corridor, the junction with what it ends on), so the cells either side still meet.
             * A point moves only as far as keeps it on ground no lower than its water (no stream
             * stands perched above the ground) and no more than {@link #STREAM_ALLOW_M} above where
             * it was laid (a low cut bank, never the valley's side), and no nearer the cell's edge.
             * Levels and discharges are interpolated along the laid course, so the water still
             * only falls downstream. A pure function of the cell's ground and the seed: the
             * disturbances hash the stream's head.
             *
             * @param ground the ground of the pixel each interior vertex was laid on (m)
             */
            void streamCourse(float[] ground) {
                smoothOnGround(ground);
                int a = interiorStart, b = interiorEnd, m = b - a + 1;
                if (m < 3 || a < 0 || b >= n || ground.length < m) return;
                FineGround fg = grid.fine;
                float[] s0 = new float[m];
                for (int t = 1; t < m; t++) s0[t] = s0[t - 1] + (float) Math.hypot(r[a + t] - r[a + t - 1], c[a + t] - c[a + t - 1]) * SAMPLE_M;
                float total = s0[m - 1];
                if (total < 2f * RES) return;
                float lamMin = Float.MAX_VALUE;
                for (int t = 0; t < m; t++) lamMin = Math.min(lamMin, streamWave(q[a + t]));
                float ds = Math.max(4.5f, Math.min(15f, lamMin / 10f));
                int N = Math.max(2, (int) Math.ceil(total / ds));
                ds = total / N;
                float[] R = new float[N + 1], C = new float[N + 1], L = new float[N + 1], Q = new float[N + 1], G = new float[N + 1],
                        S = new float[N + 1], lam = new float[N + 1];
                int seg = 0;
                for (int k = 0; k <= N; k++) {
                    float sk = k == N ? total : ds * k;
                    while (seg < m - 2 && s0[seg + 1] < sk) seg++;
                    float f = s0[seg + 1] > s0[seg] ? clamp01((sk - s0[seg]) / (s0[seg + 1] - s0[seg])) : 0f;
                    int u = a + seg, v = a + seg + 1;
                    R[k] = r[u] + f * (r[v] - r[u]);
                    C[k] = c[u] + f * (c[v] - c[u]);
                    L[k] = lv[u] + f * (lv[v] - lv[u]);
                    Q[k] = q[u] + f * (q[v] - q[u]);
                    G[k] = ground[seg] + f * (ground[seg + 1] - ground[seg]);
                    S[k] = sk;
                    lam[k] = streamWave(Q[k]);
                }
                R[0] = r[a];
                C[0] = c[a];
                R[N] = r[b];
                C[N] = c[b];
                // fading out towards the interior's ends
                float[] e = new float[N + 1];
                for (int k = 0; k <= N; k++) {
                    float fade = Math.max(ds, Math.min(0.5f * lam[k], 0.3f * total));
                    e[k] = smoothstep(clamp01(Math.min(S[k], total - S[k]) / fade));
                }
                // 1) the thalweg: the lowest line of the blocks' surface across the course
                float[][] nrm = streamNormals(R, C, ds);
                float[] off = new float[N + 1];
                for (int k = 1; k < N; k++) {
                    if (e[k] <= 0f) continue;
                    float ni = (grid.fi * CL + R[k]) * LC, nj = (grid.fj * CL + C[k]) * LC;
                    float best = Float.MAX_VALUE, bo = 0f;
                    for (int u = -6; u <= 6; u++) {
                        float o = u * STREAM_THALWEG_PX / 6f;
                        float g = fg.atCubic(ni + o * nrm[0][k], nj + o * nrm[1][k]) + STREAM_THALWEG_COST * Math.abs(o) * RES;
                        if (g < best) {
                            best = g;
                            bo = o;
                        }
                    }
                    off[k] = bo;
                }
                float[] offS = gaussAlong(off, S, lam, 0.25f, 15f);
                float[] AR = new float[N + 1], AC = new float[N + 1];
                for (int k = 0; k <= N; k++) {
                    AR[k] = R[k] + e[k] * offS[k] * nrm[0][k] / LC;
                    AC[k] = C[k] + e[k] * offS[k] * nrm[1][k] / LC;
                }
                // 2) the wander about it: Ferguson's disturbed periodic model of the direction
                float[][] an = streamNormals(AR, AC, ds);
                float[] sig = new float[N + 1], wave = new float[N + 1];
                int si = Math.round((grid.ci * CL + r[a]) * LC), sj = Math.round((grid.cj * CL + c[a]) * LC);
                double turn = 0;
                for (int k = 0; k <= N; k++) {
                    // (its bends change in length and swing as it goes)
                    turn += ds / lam[k];
                    wave[k] = lam[k] * (float) Math.exp(STREAM_WAVE_VARY * vary(si, sj, 1, turn / 1.7));
                    float win = Math.max(60f, lam[k]);
                    int k0 = k, k1 = k;
                    while (k0 > 0 && S[k] - S[k0] < win) k0--;
                    while (k1 < N && S[k1] - S[k] < win) k1++;
                    float slope = S[k1] > S[k0] ? Math.max(0f, L[k0] - L[k1]) / (S[k1] - S[k0]) : 0f;
                    sig[k] = (float) Math.sqrt(2.0 * Math.log(StreamBends.sinuosity(slope)))
                            * (STREAM_SWING_LEAST + (1.2f - STREAM_SWING_LEAST) * (0.5f + 0.5f * vary(si, sj, 2, turn / 2.3)));
                }
                int hi = Math.round((grid.ci * CL + r[a]) * LC), hj = Math.round((grid.cj * CL + c[a]) * LC);
                int burn = Math.max(8, Math.round(2f * lam[0] / ds)), steps = 2 * N + 8;
                double[] th = new double[steps];
                double t1 = 0, t2 = 0, sum2 = 0;
                for (int j = -burn; j < steps; j++) {
                    int k = Math.max(0, Math.min(N, j));
                    double h = Math.exp(-ds / wave[k]);
                    double b1 = 2 * h * Math.cos(2 * Math.PI * ds / wave[k]), b2 = -h * h;
                    // (a near-Gaussian disturbance: the sum of three uniform draws)
                    double eps = hash01(hi, hj, 7919 + 3 * (j + burn)) + hash01(hi, hj, 7920 + 3 * (j + burn))
                            + hash01(hi, hj, 7921 + 3 * (j + burn)) - 1.5;
                    double t0 = b1 * t1 + b2 * t2 + eps;
                    t2 = t1;
                    t1 = t0;
                    if (j >= 0) {
                        th[j] = t0;
                        sum2 += t0 * t0;
                    }
                }
                double rms = Math.sqrt(sum2 / steps);
                if (rms < 1e-9) return;
                float[] y = new float[N + 1];
                {
                    double x = 0, yy = 0;
                    int k = 1, j = 0;
                    while (k <= N && j < steps) {
                        int kk = Math.max(0, Math.min(N, k - 1));
                        double ang = Math.max(-1.2, Math.min(1.2, th[j] / rms * sig[kk]));
                        double nx = x + ds * Math.cos(ang), ny = yy + ds * Math.sin(ang);
                        while (k <= N && nx >= S[k]) {
                            y[k] = (float) (yy + (ny - yy) * (S[k] - x) / Math.max(1e-9, nx - x));
                            k++;
                        }
                        x = nx;
                        yy = ny;
                        j++;
                    }
                    for (; k <= N; k++) y[k] = (float) yy;
                }
                // (centred on the thalweg: less its running mean over a wavelength)
                float[] ym = new float[N + 1];
                for (int k = 0; k <= N; k++) {
                    float half = 0.5f * lam[k];
                    double sm = 0;
                    int cnt = 0;
                    for (int u = k; u >= 0 && S[k] - S[u] <= half; u--) {
                        sm += y[u];
                        cnt++;
                    }
                    for (int u = k + 1; u <= N && S[u] - S[k] <= half; u++) {
                        sm += y[u];
                        cnt++;
                    }
                    ym[k] = (float) (y[k] - sm / cnt) * e[k];
                }
                // 3) how far each point may move: on its floor, above its water, off the edges
                float[] TR = new float[N + 1], TC = new float[N + 1], share = new float[N + 1];
                for (int k = 0; k <= N; k++) {
                    TR[k] = AR[k] + ym[k] / SAMPLE_M * an[0][k];
                    TC[k] = AC[k] + ym[k] / SAMPLE_M * an[1][k];
                }
                float[] tryS = {1f, 0.75f, 0.5f, 0.25f};
                for (int k = 1; k < N; k++) {
                    for (float f : tryS) {
                        if (streamFits(R[k] + f * (TR[k] - R[k]), C[k] + f * (TC[k] - C[k]), R[k], C[k], L[k], G[k])) {
                            share[k] = f;
                            break;
                        }
                    }
                }
                // (eased along the stream: the least share over a quarter wavelength each way,
                // smoothed, so the course never jitters from point to point between moving and
                // staying; a point the eased share still does not fit is held back further and
                // the easing done again)
                float[] shareS = share;
                for (int round = 0; round < 4; round++) {
                    float[] shareMin = new float[N + 1];
                    for (int k = 0; k <= N; k++) {
                        float win = 0.25f * lam[k], mn = share[k];
                        for (int u = k; u >= 0 && S[k] - S[u] <= win; u--) mn = Math.min(mn, share[u]);
                        for (int u = k + 1; u <= N && S[u] - S[k] <= win; u++) mn = Math.min(mn, share[u]);
                        shareMin[k] = mn;
                    }
                    shareS = gaussAlong(shareMin, S, lam, 0.12f, 6f);
                    boolean ok = true;
                    for (int k = 1; k < N; k++) {
                        float f = shareS[k];
                        if (f > 0f && !streamFits(R[k] + f * (TR[k] - R[k]), C[k] + f * (TC[k] - C[k]), R[k], C[k], L[k], G[k])) {
                            share[k] = Math.max(0f, Math.min(share[k], f) - 0.25f);
                            ok = false;
                        }
                    }
                    if (ok) break;
                }
                for (int k = 1; k < N; k++) {
                    float f = shareS[k];
                    float nr0 = R[k] + f * (TR[k] - R[k]), nc0 = C[k] + f * (TC[k] - C[k]);
                    if (f <= 0f || !streamFits(nr0, nc0, R[k], C[k], L[k], G[k])) continue;
                    R[k] = nr0;
                    C[k] = nc0;
                }
                // the new interior, without the points a straight line through its neighbours
                // would put within STREAM_SIMPLIFY_M (Douglas and Peucker 1973), so a stream
                // running straight down a steep slope keeps few vertices for the carver
                boolean[] keep = new boolean[N + 1];
                keep[0] = keep[N] = true;
                simplify(R, C, L, 0, N, keep, 1f);
                Poly o = new Poly();
                for (int k = 0; k < a; k++) o.add(r[k], c[k], lv[k], q[k], fix[k]);
                o.interiorStart = o.size();
                for (int k = 0; k <= N; k++) {
                    if (!keep[k]) continue;
                    o.add(R[k], C[k], k == 0 ? lv[a] : k == N ? lv[b] : L[k], k == 0 ? q[a] : k == N ? q[b] : Q[k], k == 0 ? fix[a] : k == N && fix[b]);
                }
                o.interiorEnd = o.size() - 1;
                for (int k = b + 1; k < n; k++) o.add(r[k], c[k], lv[k], q[k], fix[k]);
                copyFrom(o);
            }

            /** The course as {@link StreamBends} laid it, less the points a straight line comes near enough to. */
            private void take(StreamBends.Course a, StreamBends.Look look) {
                int m = a.n;
                float[] R = new float[m], C = new float[m];
                for (int k = 0; k < m; k++) {
                    R[k] = a.y[k] / SAMPLE_M;
                    C[k] = a.x[k] / SAMPLE_M;
                }
                boolean[] keep = new boolean[m];
                keep[0] = keep[m - 1] = true;
                simplify(R, C, a.level, 0, m - 1, keep, look.line() / STREAM_SIMPLIFY_M);
                Poly o = new Poly();
                boolean in = a.corridorIn >= 0f, off = a.corridorOut >= 0f;
                for (int k = 0; k < m; k++) if (keep[k]) o.add(R[k], C[k], a.level[k], a.q[k], a.corridor[k] || k == 0 && in || k == m - 1 && off);
                o.r[0] = r[0];
                o.c[0] = c[0];
                // (an end that was not moved keeps its place to the last bit; a side stream's ends where it now meets its water)
                if (Math.hypot(o.r[o.n - 1] - r[n - 1], o.c[o.n - 1] - c[n - 1]) * SAMPLE_M < 0.05) {
                    o.r[o.n - 1] = r[n - 1];
                    o.c[o.n - 1] = c[n - 1];
                }
                while (o.interiorStart < o.n - 1 && o.fix[o.interiorStart]) o.interiorStart++;
                o.interiorEnd = o.n - 1;
                while (o.interiorEnd > o.interiorStart && o.fix[o.interiorEnd]) o.interiorEnd--;
                copyFrom(o);
            }

            /**
             * Marks in {@code keep} the points between k0 and k1 a course needs (Douglas and
             * Peucker 1973): those further than {@link #STREAM_SIMPLIFY_M} across from the line
             * between the kept points either side, or whose water would stand more than 0.25 m off
             * the level drawn straight between them.
             */
            private void simplify(float[] R, float[] C, float[] L, int k0, int k1, boolean[] keep, float fine) {
                if (k1 - k0 < 2) return;
                float dr = R[k1] - R[k0], dc = C[k1] - C[k0], len = (float) Math.hypot(dr, dc);
                float tol = fine == 1f ? STREAM_SIMPLIFY_M / SAMPLE_M : fine * STREAM_SIMPLIFY_M / SAMPLE_M;
                int worst = -1;
                float most = 0f;
                for (int k = k0 + 1; k < k1; k++) {
                    float d = len > 1e-9f ? Math.abs((R[k] - R[k0]) * dc - (C[k] - C[k0]) * dr) / len
                            : (float) Math.hypot(R[k] - R[k0], C[k] - C[k0]);
                    float u = (k - k0) / (float) (k1 - k0);
                    float dl = Math.abs(L[k] - (L[k0] + u * (L[k1] - L[k0])));
                    float bad = Math.max(d / tol, dl / 0.25f);
                    if (bad > most) {
                        most = bad;
                        worst = k;
                    }
                }
                if (most <= 1f) return;
                keep[worst] = true;
                simplify(R, C, L, k0, worst, keep, fine);
                simplify(R, C, L, worst, k1, keep, fine);
            }

            /** Unit normals (left of the way down, in sample units) of a resampled course, over about 10 m either way. */
            private float[][] streamNormals(float[] R, float[] C, float ds) {
                int N = R.length - 1, j = Math.max(1, Math.round(10f / ds));
                float[][] out = new float[2][N + 1];
                for (int k = 0; k <= N; k++) {
                    int k0 = Math.max(0, k - j), k1 = Math.min(N, k + j);
                    float dr = R[k1] - R[k0], dc = C[k1] - C[k0], dl = (float) Math.hypot(dr, dc);
                    if (dl < 1e-9f) continue;
                    out[0][k] = -dc / dl;
                    out[1][k] = dr / dl;
                }
                return out;
            }

            /** A Gaussian average along a course of v, over share of the local wavelength (at least min m) as one deviation. */
            private float[] gaussAlong(float[] v, float[] S, float[] lam, float share, float min) {
                int N = v.length - 1;
                float[] out = new float[N + 1];
                for (int k = 0; k <= N; k++) {
                    float sg = Math.max(min, share * lam[k]), rad = 3f * sg, sum = 0f, acc = 0f;
                    for (int u = k; u >= 0 && S[k] - S[u] <= rad; u--) {
                        float d = (S[k] - S[u]) / sg, w = (float) Math.exp(-0.5f * d * d);
                        sum += w;
                        acc += w * v[u];
                    }
                    for (int u = k + 1; u <= N && S[u] - S[k] <= rad; u++) {
                        float d = (S[u] - S[k]) / sg, w = (float) Math.exp(-0.5f * d * d);
                        sum += w;
                        acc += w * v[u];
                    }
                    out[k] = acc / sum;
                }
                return out;
            }

            /**
             * Whether a stream's point may move from (r0, c0) (samples) to (rr, cc): onto ground no
             * lower than its water {@code level} and no more than {@link #STREAM_ALLOW_M} above
             * the higher of where it was laid ({@code laid}) and its incision over its water, and
             * no nearer the cell's edges than it was unless a pixel and a half in from them.
             */
            private boolean streamFits(float rr, float cc, float r0, float c0, float level, float laid) {
                float edge0 = Math.min(Math.min(r0, CL - r0), Math.min(c0, CL - c0));
                float edge = Math.min(Math.min(rr, CL - rr), Math.min(cc, CL - cc));
                if (edge < Math.min(edge0, 1.5f / LC)) return false;
                float g = grid.fine.atCubic((grid.fi * CL + rr) * LC, (grid.fj * CL + cc) * LC);
                return g >= level + 0.25f && g <= Math.max(laid, level + incision(0f)) + STREAM_ALLOW_M;
            }

            /**
             * Relief version 7: gives a river the planform of its size. A course laid pixel by
             * pixel down the valley floor turns as tightly as a stream whatever it carries; a
             * river's bends open out with its width (the tightest about two to three widths in
             * radius, most wider) and it meanders with a wavelength of about twelve widths. The
             * interior is smoothed over about a channel width ({@link #PLAN_SIGMA}, a Gaussian
             * whose window shrinks to nothing at the interior's ends, so the corridors at the
             * cell's edges stay where both cells lay them), then wound about that line as a
             * sine-generated curve ({@link #sineMeanders}). Wherever the course would move onto ground more
             * than a cut bank above its water ({@link #planAllow}), out of its valley floor, below
             * its water, or closer to the cell's edges than its channel and banks need, it moves
             * less (a smaller share of the move, by vertex). Last, every bend still tighter than
             * {@link #PLAN_RC} widths in radius is opened out, a vertex at a time drawn towards
             * the middle of its neighbours, wherever that keeps it on the floor; where the valley
             * itself turns tighter the course follows the valley. Courses narrower than
             * {@link #PLAN_MIN_W} keep their tight wiggles.
             *
             * @param ground the ground of the pixel each interior vertex was laid on (m)
             */
            void planform(float[] ground) {
                planform(ground, false);
                incision = null;
            }

            /**
             * @param meandered whether the interior is a meander belt grown by {@link #meanderBelt}
             *                  already (only its bends are then opened out and its wiggles evened)
             */
            private void planform(float[] ground, boolean meandered) {
                int a = interiorStart, b = interiorEnd, len = b - a + 1;
                if (len < 6 || a < 0 || b >= n || ground.length != len) return;
                float wmax = 0f;
                for (int k = a; k <= b; k++) wmax = Math.max(wmax, 2f * halfWidthM(q[k]));
                if (wmax * FORM_MAX < PLAN_MIN_W) return;
                // (the straight run from a corridor's inner end to where the course was laid from,
                // past the strip kept clear along the edges, gets vertices of its own a pixel apart,
                // so the bend there can open out along it)
                if (!meandered) ground = densifyEnds(ground);
                a = interiorStart;
                b = interiorEnd;
                len = b - a + 1;
                float px = 1f / LC;   // samples per native pixel
                float[] s = new float[len], w = new float[len];
                for (int t = 1; t < len; t++) s[t] = s[t - 1] + (float) Math.hypot(r[a + t] - r[a + t - 1], c[a + t] - c[a + t - 1]) * SAMPLE_M;
                // the width its banks give it (channelForm, which changes over kilometres: taken
                // every few vertices and interpolated between)
                int step = 8, prev = 0;
                float fPrev = channelForm(grid.placeI(r[a]), grid.placeJ(c[a]));
                w[0] = 2f * halfWidthM(q[a]) * fPrev;
                for (int t = step; ; t += step) {
                    int u = Math.min(t, len - 1);
                    float f = channelForm(grid.placeI(r[a + u]), grid.placeJ(c[a + u]));
                    for (int v = prev + 1; v <= u; v++) w[v] = 2f * halfWidthM(q[a + v]) * (fPrev + (f - fPrev) * (v - prev) / (float) (u - prev));
                    prev = u;
                    fPrev = f;
                    if (u == len - 1) break;
                }
                if (!meandered) gradeToSea(s, w);
                // 1) smoothed over about a width; the window is symmetric and shrinks at the ends
                float[] sr = new float[len], sc = new float[len];
                for (int t = 0; t < len; t++) {
                    float sig = PLAN_SIGMA * w[t];
                    float rad = Math.min(3f * sig, Math.min(s[t], s[len - 1] - s[t]));
                    if (meandered || sig < 0.5f * RES || rad < 0.5f * RES) {
                        sr[t] = r[a + t];
                        sc[t] = c[a + t];
                        continue;
                    }
                    float sum = 0f, ar = 0f, ac = 0f;
                    for (int u = t; u >= 0 && s[t] - s[u] <= rad; u--) {
                        float d = (s[t] - s[u]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        sum += e;
                        ar += e * r[a + u];
                        ac += e * c[a + u];
                    }
                    for (int u = t + 1; u < len && s[u] - s[t] <= rad; u++) {
                        float d = (s[u] - s[t]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        sum += e;
                        ar += e * r[a + u];
                        ac += e * c[a + u];
                    }
                    sr[t] = ar / sum;
                    sc[t] = ac / sum;
                }
                // (relief version 7 with worldgen.river_meanders) on an alluvial reach the meander
                // belt grows from the smoothed line by migration (MeanderModel); the rest of the
                // planform then only opens out its bends
                if (!meandered && meanders() && meanderBelt(sr, sc, w, ground)) {
                    incision = null;
                    planform(groundUnder(), true);
                    return;
                }
                // where it may lie: on its valley floor ({@link #planAllow}) and off the cell's edges, by vertex
                float[] gmax = new float[len], gmin = new float[len], margin = new float[len];
                for (int t = 0; t < len; t++) {
                    int k = a + t;
                    float hw = 0.5f * w[t];
                    gmax[t] = Math.max(ground[t], lv[k]) + planAllow(q[k], w[t]) + incisionAt(t, len);
                    gmin[t] = Math.min(ground[t], lv[k]) - 0.5f;
                    // (a vertex laid nearer the edge than that, by a crossing's corridor, may still
                    // move as long as it comes no nearer)
                    float e0 = Math.min(Math.min(r[k], CL - r[k]), Math.min(c[k], CL - c[k]));
                    margin[t] = Math.min((hw + bankM(hw) + 30f) / SAMPLE_M, e0 - 1e-3f);
                }
                // 2) meanders: the course winds about the smoothed line as a sine-generated curve
                // ({@link #sineMeanders})
                float[] or = new float[len], oc = new float[len];
                if (!meandered) sineMeanders(sr, sc, s, w, gmin, gmax, margin, or, oc);
                // 3) how far it may move: the largest of a few shares of the move that keeps the
                // course on its valley floor and off the cell's edges, by vertex
                float[] pr = new float[len], pc = new float[len];
                float[] tryS = {1f, 0.8f, 0.6f, 0.4f, 0.2f};
                for (int t = 0; t < len; t++) {
                    int k = a + t;
                    pr[t] = r[k];
                    pc[t] = c[k];
                    if (t == 0 || t == len - 1) continue;
                    float dr = sr[t] + or[t] - r[k], dc = sc[t] + oc[t] - c[k];
                    if (Math.abs(dr) + Math.abs(dc) < 0.05f * px) continue;
                    for (float f : tryS) {
                        float rr = r[k] + f * dr, cc = c[k] + f * dc;
                        if (planFits(rr, cc, margin[t], gmin[t], gmax[t], w[t])) {
                            pr[t] = rr;
                            pc[t] = cc;
                            break;
                        }
                    }
                }
                // 4) the bends opened out to their size: wherever the course turns on a radius
                // under PLAN_RC widths (judged over about a width each way), its vertex is drawn
                // towards the middle of its neighbours, as long as that keeps it on the floor. A
                // crossing's corridor counts as the course's fixed continuation (a few points along
                // it), so the course leaves the corridor's straight stretch on a bend of its size
                // rather than at a kink.
                float mean = Math.max(1e-3f, s[len - 1] / (len - 1)) / SAMPLE_M;   // mean spacing (samples)
                // (a wide river's corridor keeps only its first stretch, about half a width, ruler
                // straight across the edge; its inner vertex swings with the bend, never nearer the
                // edge and never more than CORRIDOR_SWING across per unit along, so the ground at
                // the edge is carved as the cell beside carves it)
                float[] hs = corridorSwing(a - 1, a - 2, w[0]), ts = corridorSwing(b + 1, b + 2, w[len - 1]);
                float[][] head = hs != null ? swingGhosts(hs, mean) : corridorGhosts(a - 1, a - 2, r[a], c[a], mean);
                float[][] tail = ts != null ? swingGhosts(ts, mean) : corridorGhosts(b + 1, b + 2, r[b], c[b], mean);
                int hx = hs != null ? 1 : 0, tx = ts != null ? 1 : 0;
                int pre = (head == null ? 0 : head.length) + hx, post = (tail == null ? 0 : tail.length) + tx, nw = pre + len + post;
                float[] xr = new float[nw], xc = new float[nw], rmin = new float[nw], wn = new float[nw];
                float[] mg = new float[nw], lo = new float[nw], hi = new float[nw];
                int[] span = new int[nw];
                boolean[] free = new boolean[nw];
                for (int g = 0; g < pre - hx; g++) {
                    xr[g] = head[g][0];
                    xc[g] = head[g][1];
                }
                for (int g = 0; g < post - tx; g++) {
                    xr[pre + len + tx + g] = tail[post - tx - 1 - g][0];
                    xc[pre + len + tx + g] = tail[post - tx - 1 - g][1];
                }
                float rmin0 = PLAN_RC / SAMPLE_M;
                for (int t = 0; t < len; t++) {
                    int x = pre + t;
                    xr[x] = pr[t];
                    xc[x] = pc[t];
                    // the interior's ends stay put, unless a corridor carries the course on past them
                    // (and they do not lie on its end)
                    free[x] = t > 0 && t < len - 1
                            || t == 0 && head != null && (hs != null || Math.hypot(r[a] - r[a - 1], c[a] - c[a - 1]) > 0.3f * mean)
                            || t == len - 1 && tail != null && (ts != null || Math.hypot(r[b] - r[b + 1], c[b] - c[b + 1]) > 0.3f * mean);
                    wn[x] = w[t];
                    rmin[x] = rmin0 * w[t] * smoothstep(Math.max(0f, Math.min(1f, (w[t] - PLAN_MIN_W) / PLAN_MIN_W)));
                    mg[x] = margin[t];
                    lo[x] = gmin[t];
                    hi[x] = gmax[t];
                }
                // (a swinging corridor's inner vertex: on the floor, no nearer the edge than laid)
                for (int e = 0; e < 2; e++) {
                    float[] sw = e == 0 ? hs : ts;
                    if (sw == null) continue;
                    int k = e == 0 ? a - 1 : b + 1, t = e == 0 ? 0 : len - 1, x = e == 0 ? pre - 1 : pre + len;
                    xr[x] = r[k];
                    xc[x] = c[k];
                    free[x] = true;
                    wn[x] = w[t];
                    rmin[x] = rmin0 * w[t] * smoothstep(Math.max(0f, Math.min(1f, (w[t] - PLAN_MIN_W) / PLAN_MIN_W)));
                    float g0 = grid.fine.at((grid.fi * CL + r[k]) * LC, (grid.fj * CL + c[k]) * LC);
                    mg[x] = Math.min(Math.min(r[k], CL - r[k]), Math.min(c[k], CL - c[k])) - 1e-3f;
                    lo[x] = Math.min(g0, lv[k]) - 0.5f;
                    hi[x] = Math.max(g0, lv[k]) + planAllow(q[k], w[t]);
                }
                for (int x = 0; x < nw; x++) {
                    if (rmin[x] > 0f) span[x] = Math.max(1, Math.min(Math.min(x, nw - 1 - x), Math.round(0.5f * wn[x] / SAMPLE_M / mean)));
                }
                // (first the wiggles shorter than a few widths that the floor left where it held
                // the smoothed course back are evened out: each vertex drawn half way towards the
                // mean of the course about three quarters of a width either way, wherever that
                // keeps it on the floor; a meander, many widths long, barely changes)
                for (int it = 0; it < PLAN_EVEN; it++) {
                    for (int x = 1; x + 1 < nw; x++) {
                        if (!free[x] || rmin[x] <= 0f) continue;
                        int sp = Math.max(1, Math.min(Math.min(x, nw - 1 - x), Math.round(0.75f * wn[x] / SAMPLE_M / mean)));
                        float mr = 0f, mc = 0f;
                        for (int u = x - sp; u <= x + sp; u++) {
                            mr += xr[u];
                            mc += xc[u];
                        }
                        float bx = xr[x], by = xc[x];
                        float rr = bx + 0.5f * (mr / (2 * sp + 1) - bx), cc = by + 0.5f * (mc / (2 * sp + 1) - by);
                        if (!nodeFits(x, rr, cc, pre, len, hs, ts, mg, lo, hi, wn)) continue;
                        float before = Math.max(turnAt(xr, xc, x, x, bx, by), Math.max(turnAt(xr, xc, x - 1, x, bx, by), turnAt(xr, xc, x + 1, x, bx, by)));
                        float after = Math.max(turnAt(xr, xc, x, x, rr, cc), Math.max(turnAt(xr, xc, x - 1, x, rr, cc), turnAt(xr, xc, x + 1, x, rr, cc)));
                        if (after > Math.max(before, PLAN_CORNER)) continue;
                        xr[x] = rr;
                        xc[x] = cc;
                    }
                }
                float[] tryR = {0.6f, 0.3f};
                for (int it = 0; it < PLAN_RELAX; it++) {
                    boolean moved = false;
                    for (int x = 1; x + 1 < nw; x++) {
                        if (!free[x] || rmin[x] <= 0f) continue;
                        int sp = span[x];
                        float ax = xr[x - sp], ay = xc[x - sp], bx = xr[x], by = xc[x], cx = xr[x + sp], cy = xc[x + sp];
                        float A = (float) Math.hypot(bx - ax, by - ay), B = (float) Math.hypot(cx - bx, cy - by), C = (float) Math.hypot(cx - ax, cy - ay);
                        float cr = Math.abs((bx - ax) * (cy - ay) - (by - ay) * (cx - ax));
                        if (cr * 2f * rmin[x] <= A * B * C) continue;   // radius A*B*C/(2*cr) at least rmin
                        float mr = 0.5f * (xr[x - 1] + xr[x + 1]) - bx, mc = 0.5f * (xc[x - 1] + xc[x + 1]) - by;
                        boolean done = false;
                        for (float f : tryR) {
                            float rr = bx + f * mr, cc = by + f * mc;
                            if (!nodeFits(x, rr, cc, pre, len, hs, ts, mg, lo, hi, wn)) continue;
                            // (where the floor stops a bend opening out, the move must not leave a
                            // sharper corner by it than the sharpest it takes away: the turn is
                            // spread, not pushed along)
                            float before = Math.max(turnAt(xr, xc, x, x, bx, by), Math.max(turnAt(xr, xc, x - 1, x, bx, by), turnAt(xr, xc, x + 1, x, bx, by)));
                            float after = Math.max(turnAt(xr, xc, x, x, rr, cc), Math.max(turnAt(xr, xc, x - 1, x, rr, cc), turnAt(xr, xc, x + 1, x, rr, cc)));
                            if (after > Math.max(before, PLAN_CORNER)) continue;
                            xr[x] = rr;
                            xc[x] = cc;
                            moved = done = true;
                            break;
                        }
                        if (done) continue;
                        // where the floor holds the bend's vertex itself (a spur inside the bend),
                        // its neighbours swing outwards instead, so the turn is shared among them
                        // rather than left as a corner
                        float turn0 = turnAt(xr, xc, x, x, bx, by);
                        for (int y = x - 1; y <= x + 1; y += 2) {
                            if (!free[y]) continue;
                            float yr = xr[y], yc = xc[y], rr = yr - 0.4f * mr, cc = yc - 0.4f * mc;
                            if (!nodeFits(y, rr, cc, pre, len, hs, ts, mg, lo, hi, wn)) continue;
                            float before = Math.max(turnAt(xr, xc, y, y, yr, yc), Math.max(turnAt(xr, xc, y - 1, y, yr, yc), turnAt(xr, xc, y + 1, y, yr, yc)));
                            float after = Math.max(turnAt(xr, xc, y, y, rr, cc), Math.max(turnAt(xr, xc, y - 1, y, rr, cc), turnAt(xr, xc, y + 1, y, rr, cc)));
                            if (after > Math.max(before, PLAN_CORNER) || turnAt(xr, xc, x, y, rr, cc) >= turn0) continue;
                            xr[y] = rr;
                            xc[y] = cc;
                            moved = true;
                        }
                    }
                    if (!moved) break;
                }
                for (int t = 0; t < len; t++) {
                    if (!free[pre + t]) continue;
                    r[a + t] = xr[pre + t];
                    c[a + t] = xc[pre + t];
                }
                // a corridor whose inner vertex swung keeps its straight first stretch as a fixed
                // vertex of its own (the tail first, so the head's indices hold)
                if (ts != null && Math.hypot(xr[pre + len] - r[b + 1], xc[pre + len] - c[b + 1]) > 1e-4f) {
                    r[b + 1] = xr[pre + len];
                    c[b + 1] = xc[pre + len];
                    insertFixed(b + 2, ts[0], ts[1], lv[b + 1], q[b + 1]);
                }
                if (hs != null && Math.hypot(xr[pre - 1] - r[a - 1], xc[pre - 1] - c[a - 1]) > 1e-4f) {
                    r[a - 1] = xr[pre - 1];
                    c[a - 1] = xc[pre - 1];
                    insertFixed(a - 1, hs[0], hs[1], lv[a - 1], q[a - 1]);
                    interiorStart++;
                    interiorEnd++;
                }
            }

            /** Relief version 7 with meanders: the loops this course's meander belt cut off, or null. */
            List<Oxbow> oxbows;
            /** Relief version 7 with meanders: whether the interior is a meander belt ({@link #meanderBelt}). */
            boolean meandered;

            /**
             * Relief version 7 with meanders ({@code worldgen.river_meanders}): grows the interior's
             * meander belt from the smoothed course {@code (sr, sc)} by migration
             * ({@link MeanderModel}, after meanderpy), where the river may meander: wide enough
             * ({@link #PLAN_MIN_W}), gentle enough to keep one channel (well below the slope it
             * braids at for its discharge and banks, and under about 0.3 %), above the sea's level
             * (deltas keep their own form). Its nodes stay on the valley floor (the band
             * {@code planform} allows a course, off the cell's edges) and within
             * {@link #MEANDER_BELT} widths of the smoothed course, so meanders never climb the
             * valley's sides; the interior's ends stay where they are, so the cell beside and the
             * rivers joining meet it as before. Water levels and discharge follow each node's place
             * along the original course, so they keep falling downstream. Loops cut off are kept as
             * {@link #oxbows}.
             *
             * @return whether the interior was replaced by a meander belt
             */
            private boolean meanderBelt(float[] sr, float[] sc, float[] w, float[] ground) {
                int a = interiorStart, b = interiorEnd, len = b - a + 1;
                double[] px = new double[len], py = new double[len], wd = new double[len], mob = new double[len], u1 = new double[len];
                float[] s1 = new float[len];
                for (int t = 0; t < len; t++) {
                    px[t] = sr[t] * SAMPLE_M;
                    py[t] = sc[t] * SAMPLE_M;
                    wd[t] = Math.max(1f, w[t]);
                    if (t > 0) s1[t] = s1[t - 1] + (float) Math.hypot(sr[t] - sr[t - 1], sc[t] - sc[t - 1]) * SAMPLE_M;
                }
                float total = s1[len - 1];
                if (total < 1f) return false;
                double best = 0.0, wsum = 0.0;
                for (int t = 0; t < len; t++) {
                    int k = a + t;
                    u1[t] = s1[t] / total;
                    int t0 = t, t1 = t;
                    // (the reach's slope, over about twenty widths: a riffle or a step in the
                    // routed levels does not make a stretch count as steep)
                    float win = Math.max(500f, 10f * w[t]);
                    while (t0 > 0 && s1[t] - s1[t0] < win) t0--;
                    while (t1 < len - 1 && s1[t1] - s1[t] < win) t1++;
                    float slope = s1[t1] > s1[t0] ? Math.max(0f, lv[a + t0] - lv[a + t1]) / (s1[t1] - s1[t0]) : 0f;
                    if (graded) {
                        // (on a river graded to the sea, the gentler side: the lower course runs
                        // graded right up to the foot of its knickzone)
                        float up = s1[t] > s1[t0] ? Math.max(0f, lv[a + t0] - lv[k]) / (s1[t] - s1[t0]) : slope;
                        float down = s1[t1] > s1[t] ? Math.max(0f, lv[k] - lv[a + t1]) / (s1[t1] - s1[t]) : slope;
                        slope = Math.min(up, down);
                    }
                    // (the banks' share of its width, as reachOf sizes it)
                    float form = Math.max(1f, w[t] / Math.max(1e-3f, 2f * halfWidthM(q[k])));
                    float critical = 0.0125f * (float) Math.pow(Math.max(q[k], 1f), -0.44) / (float) Math.pow(form, 0.8);
                    // (water at sea level does not migrate, unless the river was graded to the sea:
                    // its lower course then runs barely above it and meanders the more)
                    double m = smoothstep(clamp01((w[t] - PLAN_MIN_W) / PLAN_MIN_W))
                            * (1f - smoothstep(clamp01((slope / critical - 0.6f) / 0.6f)))
                            * (1f - smoothstep(clamp01((slope - 0.0015f) / 0.0025f)))
                            * (graded ? 1f : smoothstep(clamp01((lv[k] - 0.5f) / 2f)));
                    if (mode == SEA) {
                        // (a river running to the sea comes in straight over its last few widths,
                        // easing into its bends over as many again, so no loop is squeezed
                        // against its mouth, which stays where it is)
                        float wd0 = Math.max(1f, w[t]);
                        m *= smoothstep(clamp01(((total - s1[t]) / wd0 - MOUTH_STRAIGHT_W) / MOUTH_STRAIGHT_W));
                    }
                    mob[t] = m;
                    best = Math.max(best, m);
                    wsum += w[t];
                }
                // (and enough of it free to meander, about two bends' length: a short gentle stretch
                // between steeper ones grows no bend, and the river would run straight; it then
                // takes the side-to-side swing that follows its valley instead)
                double free = 0.0;
                for (int t = 1; t < len; t++) if (mob[t] >= 0.3 && mob[t - 1] >= 0.3) free += s1[t] - s1[t - 1];
                // (and a stretch free to meander far enough from both ends for the model to judge
                // how far its belt has grown, LOCAL_W widths either way and as far again: on a
                // shorter reach the run stops before its first step and leaves the course as it was
                // nudged)
                boolean judged = false;
                for (int t = 0; t < len && !judged; t++) {
                    judged = mob[t] > 0.5 && Math.min(s1[t], total - s1[t]) > 2.0 * MeanderModel.LOCAL_W * w[t];
                }
                if (best < 0.3 || total < 30.0 * wsum / len || free < MEANDER_MIN_FREE_W * wsum / len || !judged) return false;
                // where a node may lie: the band planform allows by the vertex nearest its place along
                float[] gmax = new float[len], gmin = new float[len], margin = new float[len];
                for (int t = 0; t < len; t++) {
                    int k = a + t;
                    float hw = 0.5f * w[t];
                    gmax[t] = Math.max(ground[t], lv[k]) + planAllow(q[k], w[t]) + incisionAt(t, len);
                    gmin[t] = Math.min(ground[t], lv[k]) - 0.5f;
                    float e0 = Math.min(Math.min(r[k], CL - r[k]), Math.min(c[k], CL - c[k]));
                    margin[t] = Math.min((hw + bankM(hw) + 30f) / SAMPLE_M, e0 - 1e-3f);
                }
                MeanderModel.Floor floor = (x, y, u) -> {
                    int t = nearestIndex(u1, u);
                    return planFits((float) (x / SAMPLE_M), (float) (y / SAMPLE_M), margin[t], gmin[t], gmax[t], w[t]);
                };
                long h = seed ^ 0x3E4A7D1BL;
                h = h * 0x9E3779B97F4A7C15L + Math.round(grid.ci * CL + r[a]);
                h = h * 0x9E3779B97F4A7C15L + wc(Math.round(grid.cj * CL + c[a]), CL);
                h = h * 0x9E3779B97F4A7C15L + Math.round(grid.ci * CL + r[b]) * 31L + wc(Math.round(grid.cj * CL + c[b]), CL);
                double target = 1.35 + 0.4 * ((h >>> 40) * 0x1.0p-24);
                MeanderModel.Result res = MeanderModel.run(px, py, wd, mob, MEANDER_BELT, floor, h, target, MEANDER_STEPS);
                int m = res.x.length;
                if (m < 3 || res.sinuosity < 1.02) return false;
                Poly o = new Poly();
                for (int k = 0; k < a; k++) o.add(r[k], c[k], lv[k], q[k], fix[k]);
                o.interiorStart = o.size();
                for (int i = 0; i < m; i++) {
                    float[] lq = levelAndQ(u1, a, res.u[i]);
                    o.add((float) (res.x[i] / SAMPLE_M), (float) (res.y[i] / SAMPLE_M), lq[0], lq[1], false);
                }
                // (the ends exactly where they were)
                int s0 = o.interiorStart, e0 = o.size() - 1;
                o.r[s0] = r[a];
                o.c[s0] = c[a];
                o.lv[s0] = lv[a];
                o.q[s0] = q[a];
                o.r[e0] = r[b];
                o.c[e0] = c[b];
                o.lv[e0] = lv[b];
                o.q[e0] = q[b];
                o.interiorEnd = e0;
                for (int k = b + 1; k < n; k++) o.add(r[k], c[k], lv[k], q[k], fix[k]);
                // the loops cut off: what lies clear of the channel as it now runs, by stretches
                // of a few nodes or more, the water standing at the river's level by the lower neck
                List<Oxbow> obs = new ArrayList<>();
                for (MeanderModel.Oxbow ob : res.oxbows) {
                    int on = ob.x.length;
                    boolean[] keep = new boolean[on];
                    for (int i = 0; i < on; i++) {
                        double wk = MeanderModel.at(wd, u1, ob.u[i]), lim2 = 1.1 * wk * 1.1 * wk;
                        boolean clear = true;
                        for (int k = 0; k + 1 < m && clear; k++) {
                            double ax = res.x[k], ay = res.y[k], dx = res.x[k + 1] - ax, dy = res.y[k + 1] - ay;
                            if (Math.abs(ax - ob.x[i]) > 3 * wk + Math.abs(dx) || Math.abs(ay - ob.y[i]) > 3 * wk + Math.abs(dy)) continue;
                            double l2 = dx * dx + dy * dy;
                            double tt = l2 > 0 ? Math.max(0, Math.min(1, ((ob.x[i] - ax) * dx + (ob.y[i] - ay) * dy) / l2)) : 0;
                            double ex = ax + tt * dx - ob.x[i], ey = ay + tt * dy - ob.y[i];
                            if (ex * ex + ey * ey < lim2) clear = false;
                        }
                        keep[i] = clear;
                    }
                    float age = (float) Math.max(0.0, Math.min(1.0, 1.0 - ob.step / (double) Math.max(1, res.steps)));
                    float level = levelAndQ(u1, a, ob.u[on - 1])[0] - 0.3f, qq = levelAndQ(u1, a, ob.u[on / 2])[1];
                    for (int i = 0; i < on; ) {
                        if (!keep[i]) {
                            i++;
                            continue;
                        }
                        int j = i;
                        while (j < on && keep[j]) j++;
                        if (j - i >= 5) {
                            float[] rr = new float[j - i], cc = new float[j - i];
                            for (int v = i; v < j; v++) {
                                rr[v - i] = (float) (ob.x[v] / SAMPLE_M);
                                cc[v - i] = (float) (ob.y[v] / SAMPLE_M);
                            }
                            obs.add(new Oxbow(rr, cc, level, qq, age));
                        }
                        i = j;
                    }
                }
                copyFrom(o);
                oxbows = obs.isEmpty() ? null : obs;
                meandered = true;
                return true;
            }

            /** Water level and discharge where the original interior's parameter (u1, by vertex from a) reads u. */
            private float[] levelAndQ(double[] u1, int a, double u) {
                int t = MeanderModel.seg(u1, u), t1 = Math.min(u1.length - 1, t + 1);
                double f = u1[t1] > u1[t] ? Math.max(0.0, Math.min(1.0, (u - u1[t]) / (u1[t1] - u1[t]))) : 0.0;
                return new float[]{(float) (lv[a + t] + f * (lv[a + t1] - lv[a + t])), (float) (q[a + t] + f * (q[a + t1] - q[a + t]))};
            }

            /**
             * Relief version 7 with meanders: the reaches of the loops this course's meander belt
             * cut off: still water at the level of the river by their lower neck, narrower and
             * shallower than the river the older they are (filling in towards a marsh), their ends
             * narrowing to rounded tips.
             */
            void emitOxbows(List<Reach> out) {
                if (oxbows == null) return;
                for (Oxbow ob : oxbows) {
                    int m = ob.r.length;
                    float[] oi = new float[m], oj = new float[m], ol = new float[m], hw = new float[m], dp = new float[m],
                            bk = new float[m], lim = new float[m], along = new float[m], curv = new float[m], braid = new float[m],
                            detail = new float[m];
                    float form = Math.max(1f, Math.min(FORM_MAX, channelForm(grid.placeI(ob.r[m / 2]), grid.placeJ(ob.c[m / 2]))));
                    float h = halfWidthM(ob.q) * form * (0.85f - 0.45f * ob.age);
                    float d = Math.max(0.6f, HydroNetwork.depth(ob.q) * (0.8f - 0.6f * ob.age));
                    for (int k = 0; k < m; k++) {
                        oi[k] = (grid.fi * CL + ob.r[k]) * LC;
                        oj[k] = (grid.fj * CL + ob.c[k]) * LC;
                        if (k > 0) along[k] = along[k - 1] + (float) Math.hypot(ob.r[k] - ob.r[k - 1], ob.c[k] - ob.c[k - 1]) * SAMPLE_M;
                    }
                    float L = along[m - 1];
                    for (int k = 0; k < m; k++) {
                        float end = Math.min(along[k], L - along[k]) / Math.max(1f, 2f * h);
                        float taper = 0.4f + 0.6f * smoothstep(clamp01(end));
                        ol[k] = ob.level;
                        hw[k] = h * taper;
                        dp[k] = d * (0.5f + 0.5f * taper);
                        bk[k] = 0.6f * bankM(hw[k]);
                        float edge = Math.min(Math.min(ob.r[k], CL - ob.r[k]), Math.min(ob.c[k], CL - ob.c[k])) * SAMPLE_M;
                        lim[k] = Math.max(0f, Math.min(hw[k] + bk[k], edge - 10f));
                        detail[k] = 1f;
                    }
                    Reach x = new Reach(oi, oj, ol, hw, dp, bk, lim, false, along, curv, braid, detail);
                    x.kind = OXBOW;
                    x.oxbowAge = ob.age;
                    out.add(x);
                }
            }

            /**
             * Relief version 7: where a river of width w (m) crosses by the corridor whose inner
             * fixed vertex is {@code in} (its end on the edge, {@code edge}), and is wide enough to
             * have a planform, the point about half a width in along it where its straight stretch
             * now ends, and the corridor's direction, inwards: {r, c, dr, dc}; null where it keeps
             * its full straight stretch.
             */
            private float[] corridorSwing(int in, int edge, float w) {
                if (w <= PLAN_MIN_W || in < 0 || edge < 0 || in >= n || edge >= n || !fix[in] || !fix[edge]) return null;
                if (Math.abs(in - edge) != 1) return null;
                float dr = r[in] - r[edge], dc = c[in] - c[edge], l = (float) Math.hypot(dr, dc);
                float d0 = Math.min(0.5f * l, CORRIDOR_KEEP * w / SAMPLE_M);
                if (l - d0 < 0.1f) return null;
                dr /= l;
                dc /= l;
                return new float[]{r[edge] + d0 * dr, c[edge] + d0 * dc, dr, dc, d0};
            }

            /** Points along a swinging corridor's straight first stretch, up to its end. */
            private static float[][] swingGhosts(float[] sw, float mean) {
                float step = Math.min(mean, 0.45f * sw[4]);
                return new float[][]{{sw[0] - 2f * step * sw[2], sw[1] - 2f * step * sw[3]},
                        {sw[0] - step * sw[2], sw[1] - step * sw[3]}, {sw[0], sw[1]}};
            }

            /**
             * Whether node x of a planform's working course may lie at (rr, cc): on the floor and
             * off the edges, and a swinging corridor's inner vertex no nearer its edge than its
             * straight stretch's end and swung across no more than {@link #CORRIDOR_SWING} per
             * unit along from there.
             */
            private boolean nodeFits(int x, float rr, float cc, int pre, int len, float[] hs, float[] ts,
                                     float[] mg, float[] lo, float[] hi, float[] wn) {
                float[] sw = hs != null && x == pre - 1 ? hs : ts != null && x == pre + len ? ts : null;
                if (sw != null) {
                    float vr = rr - sw[0], vc = cc - sw[1];
                    float along = vr * sw[2] + vc * sw[3], across = Math.abs(vr * sw[3] - vc * sw[2]);
                    if (along <= 0f || across > CORRIDOR_SWING * along) return false;
                }
                return planFits(rr, cc, mg[x], lo[x], hi[x], wn[x]);
            }

            /**
             * Relief version 7: splits the interior's first and last stretches, where they run
             * straight on from a crossing's corridor for more than a couple of pixels, into
             * stretches a pixel long (new interior vertices along the same line, levels between
             * those at its ends); returns {@code ground} for the interior as it then lies.
             */
            private float[] densifyEnds(float[] ground) {
                float px = 1f / LC;
                float[] g = ground;
                int b = interiorEnd;
                if (exitC != null && b + 1 < n && fix[b + 1] && b > interiorStart) {
                    float d = (float) Math.hypot(r[b + 1] - r[b], c[b + 1] - c[b]);
                    int m = (int) Math.floor(d / px);
                    if (m >= 3) {
                        float[] ng = Arrays.copyOf(g, g.length + m - 1);
                        float r0 = r[b], c0 = c[b], r1 = r[b + 1], c1 = c[b + 1], l0 = lv[b], l1 = lv[b + 1], qq = q[b];
                        for (int j = 1; j < m; j++) {
                            float t = j / (float) m;
                            float rr = r0 + t * (r1 - r0), cc = c0 + t * (c1 - c0);
                            insertAt(b + j, rr, cc, l0 + t * (l1 - l0), qq, false);
                            ng[g.length + j - 1] = grid.fine.at((grid.fi * CL + rr) * LC, (grid.fj * CL + cc) * LC);
                        }
                        interiorEnd += m - 1;
                        g = ng;
                    }
                }
                int a = interiorStart;
                if (entryC != null && a >= 1 && fix[a - 1] && a < interiorEnd) {
                    float d = (float) Math.hypot(r[a] - r[a - 1], c[a] - c[a - 1]);
                    int m = (int) Math.floor(d / px);
                    if (m >= 3) {
                        float[] ng = new float[g.length + m - 1];
                        System.arraycopy(g, 0, ng, m - 1, g.length);
                        float r0 = r[a - 1], c0 = c[a - 1], r1 = r[a], c1 = c[a], l0 = lv[a - 1], l1 = lv[a], qq = q[a];
                        for (int j = 1; j < m; j++) {
                            float t = j / (float) m;
                            float rr = r0 + t * (r1 - r0), cc = c0 + t * (c1 - c0);
                            insertAt(a + j - 1, rr, cc, l0 + t * (l1 - l0), qq, false);
                            ng[j - 1] = grid.fine.at((grid.fi * CL + rr) * LC, (grid.fj * CL + cc) * LC);
                        }
                        interiorEnd += m - 1;
                        g = ng;
                    }
                }
                return g;
            }

            /** Inserts a fixed vertex before index at (the interior's bounds are the caller's). */
            private void insertFixed(int at, float rr, float cc, float l, float qq) {
                insertAt(at, rr, cc, l, qq, true);
            }

            /** Inserts a vertex before index at (the interior's bounds are the caller's). */
            private void insertAt(int at, float rr, float cc, float l, float qq, boolean f) {
                add(0f, 0f, 0f, 0f, false);
                System.arraycopy(r, at, r, at + 1, n - 1 - at);
                System.arraycopy(c, at, c, at + 1, n - 1 - at);
                System.arraycopy(lv, at, lv, at + 1, n - 1 - at);
                System.arraycopy(q, at, q, at + 1, n - 1 - at);
                System.arraycopy(fix, at, fix, at + 1, n - 1 - at);
                r[at] = rr;
                c[at] = cc;
                lv[at] = l;
                q[at] = qq;
                fix[at] = f;
            }

            /**
             * Points along the corridor that ends at fixed vertex {@code in} (its other end, at
             * the cell's edge, fixed vertex {@code edge}), from about two vertex spacings back
             * along it to its end (left out where the interior's own end lies on it), or null
             * where there is no such corridor.
             */
            private float[][] corridorGhosts(int in, int edge, float r0, float c0, float mean) {
                if (in < 0 || edge < 0 || in >= n || edge >= n || !fix[in] || !fix[edge]) return null;
                float dr = r[in] - r[edge], dc = c[in] - c[edge], l = (float) Math.hypot(dr, dc);
                if (l < 1e-4f) return null;
                dr /= l;
                dc /= l;
                float step = Math.min(mean, 0.45f * l);
                boolean end = Math.hypot(r0 - r[in], c0 - c[in]) > 0.3f * mean;
                float[][] g = new float[end ? 3 : 2][];
                g[0] = new float[]{r[in] - 2f * step * dr, c[in] - 2f * step * dc};
                g[1] = new float[]{r[in] - step * dr, c[in] - step * dc};
                if (end) g[2] = new float[]{r[in], c[in]};
                return g;
            }

            /** 1 - cos of the course's turn at vertex y, with vertex x placed at (mr, mc); 0 at the ends. */
            private static float turnAt(float[] xr, float[] xc, int y, int x, float mr, float mc) {
                if (y <= 0 || y >= xr.length - 1) return 0f;
                float ar = y - 1 == x ? mr : xr[y - 1], ac = y - 1 == x ? mc : xc[y - 1];
                float br = y == x ? mr : xr[y], bc = y == x ? mc : xc[y];
                float cr = y + 1 == x ? mr : xr[y + 1], cc = y + 1 == x ? mc : xc[y + 1];
                float ur = br - ar, uc = bc - ac, vr = cr - br, vc = cc - bc;
                float lu = (float) Math.hypot(ur, uc), lv = (float) Math.hypot(vr, vc);
                if (lu < 1e-6f || lv < 1e-6f) return 0f;
                return 1f - (ur * vr + uc * vc) / (lu * lv);
            }

            /**
             * Relief version 7: the long profile of a river that reaches the sea, graded to it.
             * Water routed over the ground runs as the ground does, and a coastal rise or
             * escarpment leaves it level a long way inland and then falling steeply to the shore.
             * A real river cuts down through such a step from below: its bed erodes at a rate
             * that grows with its discharge and slope (detachment limited stream power, E = K A^m
             * S^n; Whipple and Tucker 1999), so the steep step retreats upstream as a knickzone
             * (Crosby and Whipple 2006), and below it the river settles to the gentle, steady
             * grade at which its discharge just carries its load (a graded river; at steady state
             * Flint's law, S = ks A^-theta, a slope set by the size of the river). Here that grade
             * is {@link #GRADE_SHARE} of the slope at which a river of its discharge and banks
             * braids rather than meanders (the threshold {@link #meanderBelt} uses; Leopold and
             * Wolman 1957, van den Berg 1995), so the lower course is a meandering one, and the
             * river is cut down to it from its mouth up to the knickpoint, then climbs through the
             * knickzone at {@link #KNICK_SLOPE} (rapids, short of the waterfalls of {@code
             * Waterfalls}) until it meets its routed level. The knickpoint has retreated as far
             * upstream as it can while the river is cut no deeper than {@link #OUTLET_MAX_CUT}
             * below its routed level and the knickzone ends inside the cell, so the level where
             * the river comes in stays where the cell beside sets it. Water is only ever lowered.
             * Courses too small for a planform keep their levels: a stream falls to the sea over
             * its cliff.
             *
             * @param s distance (m) of each interior vertex from the interior's start
             * @param w the width each interior vertex's banks give it (m)
             */
            private void gradeToSea(float[] s, float[] w) {
                if (mode != SEA || joins >= 0 || exitC != null || pondEnd || !WorldTerrain.riverHierarchy()) return;
                int a = interiorStart, b = interiorEnd, len = b - a + 1;
                float total = s[len - 1];
                if (len < 3 || total < 1f) return;
                float form = Math.max(1f, w[len - 1] / Math.max(1e-3f, 2f * halfWidthM(q[b])));
                float critical = 0.0125f * (float) Math.pow(Math.max(q[b], 1f), -0.44) / (float) Math.pow(form, 0.8);
                float sg = GRADE_SHARE * critical, base = Math.max(0f, lv[b]);
                float[] nl = new float[len];
                for (int tk = 0; tk < len - 1; tk++) {
                    float gk = base + sg * (total - s[tk]);
                    boolean ok = true, lower = false;
                    for (int t = 0; t < len && ok; t++) {
                        float env = t >= tk ? base + sg * (total - s[t]) : gk + KNICK_SLOPE * (s[tk] - s[t]);
                        nl[t] = Math.min(lv[a + t], env);
                        ok = lv[a + t] - nl[t] <= OUTLET_MAX_CUT;
                        lower |= nl[t] < lv[a + t] - 0.05f;
                    }
                    if (!ok || nl[0] < lv[a] - 1e-3f) continue;
                    if (!lower) return;
                    incision = new float[len];
                    for (int t = 0; t < len; t++) {
                        incision[t] = lv[a + t] - nl[t];
                        lv[a + t] = nl[t];
                    }
                    graded = true;
                    return;
                }
            }

            /**
             * Relief version 7: where the meander belt cannot grow ({@link #meanderBelt}: a reach
             * too short or too steep for it), the course still winds about its smoothed line
             * {@code (sr, sc)} as a sine-generated curve (Langbein and Leopold 1966), the planform
             * that bends least for their length and the commonest form of real meanders: its
             * direction turns from the valley's by theta = omega sin(2 pi s / M) along the channel,
             * here with Kinoshita's skewed and flattened terms (theta + omega^3 (Js cos 3phi - Jf sin
             * 3phi); Kinoshita 1961, Abad and Garcia 2009), so a bend leans downstream and is
             * fuller than a sine. The wavelength down the valley is {@link #PLAN_WAVE} widths (it
             * drifts a little along the river, as does omega, so no two bends are alike). The
             * greatest turn omega goes with the river's regime: {@link #OMEGA_MAX} (about 70
             * degrees, sinuosity about 1.5) on a gentle alluvial reach well below the slope at
             * which it would braid, only {@link #OMEGA_SWING} where it is steep for its size, and
             * less still the steeper it runs (about sinuosity 1.4 under 2 %, 1.2 at 2-4 % and little
             * above, after Rosgen's channel types). It fades in over half a wavelength from the
             * interior's ends, and a river reaching the sea runs straight over its last widths
             * ({@link #MOUTH_STRAIGHT_W}). The curve winds about the belt's axis: the smoothed line
             * smoothed again over about a third of a wavelength where the river winds, moved over
             * to the side with room where a valley side or the cell's edge stands nearer than the
             * bends swing. Wherever the curve would still leave the valley floor, come
             * near the cell's edges, or bend on a radius under {@link #SINE_RC} widths, its turn is
             * eased over about a wavelength there and the curve drawn again, a few times over, so
             * the bends shrink where the valley is narrow rather than kink. The offsets from the
             * smoothed line go into {@code or, oc} (samples).
             */
            private void sineMeanders(float[] sr, float[] sc, float[] s, float[] w, float[] gmin, float[] gmax, float[] margin,
                                      float[] or, float[] oc) {
                int a = interiorStart, len = s.length;
                float total = s[len - 1];
                if (len < 3 || total < 1f) return;
                long h = seed ^ (Math.round(grid.ci * CL + r[a]) * 0x9E3779B97F4A7C15L) ^ (Math.round(grid.cj * CL + c[a]) * 0xC2B2AE3D27D4EB4FL);
                float p0 = (float) (2 * Math.PI * hash01((int) h, (int) (h >>> 32), 29)), p1 = (float) (2 * Math.PI * hash01((int) h, (int) (h >>> 32), 31));
                float[] om = new float[len], lam = new float[len], nr = new float[len], nc = new float[len], red = new float[len];
                boolean any = false;
                for (int t = 0; t < len; t++) {
                    int k = a + t;
                    red[t] = 1f;
                    float lam0 = PLAN_WAVE * w[t];
                    lam[t] = lam0 * (1f + 0.12f * (float) Math.sin(2 * Math.PI * s[t] / (3.3f * lam0) + p1));
                    int t0 = t, t1 = t;
                    while (t0 > 0 && s[t] - s[t0] < 0.25f * w[t]) t0--;
                    while (t1 < len - 1 && s[t1] - s[t] < 0.25f * w[t]) t1++;
                    float dr = sr[t1] - sr[t0], dc = sc[t1] - sc[t0], dl = (float) Math.hypot(dr, dc);
                    if (dl < 1e-6f || w[t] < PLAN_MIN_W) continue;
                    nr[t] = -dc / dl;
                    nc[t] = dr / dl;
                    // the reach's slope, over about twenty widths (on a river graded to the sea the
                    // gentler side, so the lower course winds right up to the knickzone's foot)
                    float win = Math.max(500f, 10f * w[t]);
                    t0 = t;
                    t1 = t;
                    while (t0 > 0 && s[t] - s[t0] < win) t0--;
                    while (t1 < len - 1 && s[t1] - s[t] < win) t1++;
                    float up = s[t] > s[t0] ? Math.max(0f, lv[a + t0] - lv[k]) / (s[t] - s[t0]) : 0f;
                    float down = s[t1] > s[t] ? Math.max(0f, lv[k] - lv[a + t1]) / (s[t1] - s[t]) : 0f;
                    float slope = graded ? Math.min(up, down) : (s[t1] > s[t0] ? Math.max(0f, lv[a + t0] - lv[a + t1]) / (s[t1] - s[t0]) : 0f);
                    float form = Math.max(1f, w[t] / Math.max(1e-3f, 2f * halfWidthM(q[k])));
                    float critical = 0.0125f * (float) Math.pow(Math.max(q[k], 1f), -0.44) / (float) Math.pow(form, 0.8);
                    float alluvial = 1f - smoothstep(clamp01((slope / critical - 0.6f) / 0.6f));
                    float rosgen = 1f / (1f + slope / 0.015f);
                    float ends = smoothstep(clamp01(s[t] / (0.5f * lam0)));
                    ends *= mode == SEA ? smoothstep(clamp01(((total - s[t]) / w[t] - MOUTH_STRAIGHT_W) / MOUTH_STRAIGHT_W))
                            : smoothstep(clamp01((total - s[t]) / (0.5f * lam0)));
                    om[t] = rosgen * (OMEGA_SWING + (OMEGA_MAX - OMEGA_SWING) * alluvial) * ends
                            * smoothstep(clamp01((w[t] - PLAN_MIN_W) / PLAN_MIN_W))
                            * (1f + 0.1f * (float) Math.sin(2 * Math.PI * s[t] / (2.7f * lam0) + 2f * p1));
                    any |= om[t] > 0.05f;
                }
                if (!any) return;
                // the belt's axis: where the river winds, the line smoothed over about a third of a
                // wavelength (the laid course's lesser wiggles are no part of its meanders), easing
                // back to the smoothed line where it barely winds; the normals are taken from it
                float[] ar = new float[len], ac = new float[len];
                for (int t = 0; t < len; t++) {
                    float sig = lam[t] / 6f, rad = Math.min(3f * sig, Math.min(s[t], total - s[t]));
                    float sum = 0f, xr = 0f, xc = 0f;
                    for (int u = t; u >= 0 && s[t] - s[u] <= rad; u--) {
                        float d = (s[t] - s[u]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        sum += e;
                        xr += e * sr[u];
                        xc += e * sc[u];
                    }
                    for (int u = t + 1; u < len && s[u] - s[t] <= rad; u++) {
                        float d = (s[u] - s[t]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        sum += e;
                        xr += e * sr[u];
                        xc += e * sc[u];
                    }
                    float g = smoothstep(clamp01(om[t] / (0.65f * OMEGA_MAX)));
                    ar[t] = sr[t] + g * (xr / sum - sr[t]);
                    ac[t] = sc[t] + g * (xc / sum - sc[t]);
                }
                for (int t = 0; t < len; t++) {
                    int t0 = t, t1 = t;
                    while (t0 > 0 && s[t] - s[t0] < 0.5f * w[t]) t0--;
                    while (t1 < len - 1 && s[t1] - s[t] < 0.5f * w[t]) t1++;
                    float dr = ar[t1] - ar[t0], dc = ac[t1] - ac[t0], dl = (float) Math.hypot(dr, dc);
                    if (dl < 1e-6f) continue;
                    nr[t] = -dc / dl;
                    nc[t] = dr / dl;
                }
                // the belt is centred where it has room: where a valley side or the cell's edge
                // stands nearer than its bends swing (about a quarter of a wavelength at the
                // greatest turn), its axis moves over towards the other side, as far as there is
                // room, eased along the river over a quarter wavelength
                float[] sh = new float[len];
                for (int t = 0; t < len; t++) {
                    float[] rm = new float[2];
                    for (int e = 0; e < 2; e++) {
                        float sg = e == 0 ? 1f : -1f, stp = 0.2f * w[t], d = 0f;
                        while (d < 1.5f * PLAN_MEANDER * w[t]
                                && planFits(ar[t] + sg * (d + stp) / SAMPLE_M * nr[t], ac[t] + sg * (d + stp) / SAMPLE_M * nc[t], margin[t], gmin[t], gmax[t], w[t])) d += stp;
                        rm[e] = d;
                    }
                    float need = (0.25f * Math.min(1f, om[t] / OMEGA_MAX) + 0.03f) * lam[t];
                    sh[t] = rm[0] + rm[1] >= 2f * need ? Math.max(need - rm[1], Math.min(0f, rm[0] - need)) : 0.5f * (rm[0] - rm[1]);
                }
                float[] shs = new float[len];
                for (int t = 0; t < len; t++) {
                    float sig = 0.25f * lam[t], rad = Math.min(3f * sig, Math.min(s[t], total - s[t]));
                    float sum = 0f, v = 0f;
                    for (int u = t; u >= 0 && s[t] - s[u] <= rad; u--) {
                        float d = (s[t] - s[u]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        sum += e;
                        v += e * sh[u];
                    }
                    for (int u = t + 1; u < len && s[u] - s[t] <= rad; u++) {
                        float d = (s[u] - s[t]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        sum += e;
                        v += e * sh[u];
                    }
                    shs[t] = v / sum;
                }
                for (int t = 0; t < len; t++) {
                    ar[t] += shs[t] / SAMPLE_M * nr[t];
                    ac[t] += shs[t] / SAMPLE_M * nc[t];
                }
                float[] y = new float[len], tr = new float[len], tc = new float[len];
                boolean[] bad = new boolean[len];
                for (int it = 0; it < SINE_ROUNDS; it++) {
                    sineCurve(s, om, red, lam, p0, y);
                    for (int t = 0; t < len; t++) {
                        tr[t] = ar[t] + y[t] / SAMPLE_M * nr[t];
                        tc[t] = ac[t] + y[t] / SAMPLE_M * nc[t];
                    }
                    int nb = 0;
                    for (int t = 1; t < len - 1; t++) {
                        bad[t] = false;
                        if (Math.abs(y[t]) < 0.05f * w[t] && Math.hypot(tr[t] - sr[t], tc[t] - sc[t]) < 0.05f * w[t] / SAMPLE_M) continue;
                        boolean b = !planFits(tr[t], tc[t], margin[t], gmin[t], gmax[t], w[t]);
                        if (!b) {
                            int t0 = t, t1 = t;
                            while (t0 > 0 && s[t] - s[t0] < w[t]) t0--;
                            while (t1 < len - 1 && s[t1] - s[t] < w[t]) t1++;
                            float ax = tr[t0], ay = tc[t0], bx = tr[t], by = tc[t], cx = tr[t1], cy = tc[t1];
                            float A = (float) Math.hypot(bx - ax, by - ay), B = (float) Math.hypot(cx - bx, cy - by), C = (float) Math.hypot(cx - ax, cy - ay);
                            float cr = Math.abs((bx - ax) * (cy - ay) - (by - ay) * (cx - ax));
                            b = t0 < t && t1 > t && cr * 2f * SINE_RC * w[t] / SAMPLE_M > A * B * C;
                        }
                        bad[t] = b;
                        if (b) nb++;
                    }
                    if (nb == 0 || it == SINE_ROUNDS - 1) break;
                    float[] red0 = red.clone();
                    for (int t = 1; t < len - 1; t++) {
                        if (!bad[t]) continue;
                        float half = 0.5f * lam[t], rt = red0[t];
                        for (int u = t; u >= 0 && s[t] - s[u] < half; u--) red[u] = Math.min(red[u], ease(rt, (s[t] - s[u]) / half));
                        for (int u = t + 1; u < len && s[u] - s[t] < half; u++) red[u] = Math.min(red[u], ease(rt, (s[u] - s[t]) / half));
                    }
                }
                for (int t = 1; t < len - 1; t++) {
                    or[t] = tr[t] - sr[t];
                    oc[t] = tc[t] - sc[t];
                }
            }

            /** A turn's share eased from 0.7 of {@code red} at a failing vertex back to 1 at distance 1 (a wavelength's half). */
            private float ease(float red, float d) {
                return 1f - (1f - 0.7f * red) * (1f - smoothstep(clamp01(d)));
            }

            /**
             * The sine-generated curve's offset (m) from the valley line at each distance {@code
             * s} down it: integrated along the channel, its phase advancing 2 pi J0(omega) per
             * valley wavelength of channel (a channel M long spans M J0(omega) of valley), less
             * its drift (the mean over a wavelength, the window shrinking to nothing at the ends,
             * which therefore stay on the line).
             */
            private void sineCurve(float[] s, float[] om, float[] red, float[] lam, float p0, float[] y) {
                int len = s.length;
                float total = s[len - 1];
                float[] raw = new float[len];
                double x = 0, yy = 0, phi = p0;
                int t = 1;
                while (t < len) {
                    float f = s[t] > s[t - 1] ? (float) Math.max(0, Math.min(1, (x - s[t - 1]) / (s[t] - s[t - 1]))) : 1f;
                    double o = (om[t - 1] * red[t - 1]) * (1 - f) + (om[t] * red[t]) * f;
                    double l = lam[t - 1] * (1 - f) + lam[t] * f;
                    double st = l / 120.0;
                    double th = o * Math.sin(phi) + o * o * o * (KINOSHITA_JS * Math.cos(3 * phi) - KINOSHITA_JF * Math.sin(3 * phi));
                    double nx = x + st * Math.cos(th), ny = yy + st * Math.sin(th);
                    phi += 2 * Math.PI * besselJ0(o) * st / l;
                    while (t < len && nx >= s[t]) {
                        raw[t] = (float) (yy + (ny - yy) * (s[t] - x) / Math.max(1e-9, nx - x));
                        t++;
                    }
                    x = nx;
                    yy = ny;
                }
                for (int k = 0; k < len; k++) {
                    float half = Math.min(0.5f * lam[k], Math.min(s[k], total - s[k]));
                    double sum = 0, n = 0;
                    for (int u = k; u >= 0 && s[k] - s[u] <= half; u--) {
                        sum += raw[u];
                        n++;
                    }
                    for (int u = k + 1; u < len && s[u] - s[k] <= half; u++) {
                        sum += raw[u];
                        n++;
                    }
                    y[k] = raw[k] - (float) (sum / n);
                }
            }

            /**
             * How much higher ground (m) interior vertex t of a course len vertices long may move
             * onto than the floor alone allows: as far as its river has cut down below where it was
             * laid ({@link #gradeToSea}). A river incised into its valley planes its sides back as
             * its bends sweep to and fro, so its course winds across a floor cut into the higher
             * ground beside it (entrenched meanders), not only across the floor it started on.
             */
            private float incisionAt(int t, int len) {
                return incision != null && incision.length == len ? incision[t] : 0f;
            }

            /** The fine ground (m) under each interior vertex, as the course now lies. */
            float[] groundUnder() {
                int a = Math.max(0, interiorStart), b = Math.max(a, Math.min(n - 1, interiorEnd));
                float[] g = new float[b - a + 1];
                for (int k = a; k <= b; k++) g[k - a] = grid.fine.at((grid.fi * CL + r[k]) * LC, (grid.fj * CL + c[k]) * LC);
                return g;
            }

            /** Whether a river's course may lie at (rr, cc): off the cell's edges and on ground in [lo, hi]. */
            private boolean planFits(float rr, float cc, float margin, float lo, float hi, float w) {
                if (Math.min(Math.min(rr, CL - rr), Math.min(cc, CL - cc)) < margin) return false;
                float fi = (grid.fi * CL + rr) * LC, fj = (grid.fj * CL + cc) * LC;
                float g = grid.fine.at(fi, fj);
                if (g < lo) return false;
                if (g <= hi) return true;
                // a river many pixels wide is held to its valley floor by its channel, not by the
                // pixel under its centre line: its course may move as long as the floor still
                // lies within half its half width of the centre line, so its bends open out to
                // its size over the ground's lesser bumps rather than turn about each of them
                float foot = planFoot(w);
                return foot > 0.25f && grid.fine.minAround(fi, fj, foot) <= hi;
            }

            /**
             * Relief version 7: a tributary whose river has moved ({@link #planform}) ends where it
             * first reaches it: where it crosses the river's centre line or comes within its half
             * width, looking only along its last stretch (as far as the river may have moved).
             */
            void endNearRiver(Poly o) {
                float reachM = 0f;
                float swing = meanders() ? FORM_MAX * (1f + MEANDER_BELT) : 1f + PLAN_MEANDER;
                for (int k = 0; k < o.n; k++) reachM = Math.max(reachM, 2f * halfWidthM(o.q[k]) * swing + 3f * RES);
                float back = 0f;
                int k0 = n - 1;
                while (k0 > interiorStart + 1 && back < 2f * reachM) {
                    back += (float) Math.hypot(r[k0] - r[k0 - 1], c[k0] - c[k0 - 1]) * SAMPLE_M;
                    k0--;
                }
                float lim = reachM * 3f / SAMPLE_M;
                int m0 = o.n, m1 = -1;
                for (int m = 0; m < o.n; m++) {
                    if (Math.abs(o.r[m] - r[n - 1]) + Math.abs(o.c[m] - c[n - 1]) < lim) {
                        m0 = Math.min(m0, m);
                        m1 = Math.max(m1, m);
                    }
                }
                if (m1 < 0) return;
                m0 = Math.max(0, m0 - 1);
                m1 = Math.min(o.n - 1, m1 + 1);
                for (int k = k0 + 1; k < n - 1; k++) {
                    float ar = r[k - 1], ac = c[k - 1], er = r[k] - ar, ec = c[k] - ac;
                    float cross = Float.MAX_VALUE, near = Float.MAX_VALUE, nearQ = 0f;
                    for (int m = m0; m < m1; m++) {
                        float pr0 = o.r[m], pc0 = o.c[m], dr = o.r[m + 1] - pr0, dc = o.c[m + 1] - pc0;
                        float den = er * dc - ec * dr;
                        if (Math.abs(den) > 1e-9f) {
                            float u = ((pr0 - ar) * dc - (pc0 - ac) * dr) / den;
                            float v = ((pr0 - ar) * ec - (pc0 - ac) * er) / den;
                            if (u > 0f && u <= 1f && v >= 0f && v <= 1f) cross = Math.min(cross, u);
                        }
                        float l2 = dr * dr + dc * dc;
                        float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((r[k] - pr0) * dr + (c[k] - pc0) * dc) / l2)) : 0f;
                        float pr = pr0 + t * dr - r[k], pc = pc0 + t * dc - c[k];
                        float d = pr * pr + pc * pc;
                        if (d < near) {
                            near = d;
                            nearQ = o.q[m] + t * (o.q[m + 1] - o.q[m]);
                        }
                    }
                    if (cross <= 1f) {
                        r[k] = ar + cross * er;
                        c[k] = ac + cross * ec;
                        lv[k] = lv[k - 1] + cross * (lv[k] - lv[k - 1]);
                        q[k] = q[k - 1] + cross * (q[k] - q[k - 1]);
                    } else if ((float) Math.sqrt(near) * SAMPLE_M >= halfWidthM(nearQ)) {
                        continue;
                    }
                    n = k + 1;
                    interiorEnd = Math.min(interiorEnd, k);
                    return;
                }
                // (relief version 7 with meanders) the river's meander belt swung away from where
                // the tributary was to join it: the tributary runs on, straight, to the nearest
                // point of the river as it now lies, at its own last level
                if (!meanders() || n < 2) return;
                float er = r[n - 1], ec = c[n - 1], best = Float.MAX_VALUE, br = 0f, bc = 0f, bq = 0f;
                for (int m = 0; m + 1 < o.n; m++) {
                    float pr0 = o.r[m], pc0 = o.c[m], dr = o.r[m + 1] - pr0, dc = o.c[m + 1] - pc0;
                    if (Math.abs(pr0 - er) + Math.abs(pc0 - ec) > lim + Math.abs(dr) + Math.abs(dc)) continue;
                    float l2 = dr * dr + dc * dc;
                    float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((er - pr0) * dr + (ec - pc0) * dc) / l2)) : 0f;
                    float pr = pr0 + t * dr - er, pc = pc0 + t * dc - ec, d = pr * pr + pc * pc;
                    if (d < best) {
                        best = d;
                        br = pr0 + t * dr;
                        bc = pc0 + t * dc;
                        bq = o.q[m] + t * (o.q[m + 1] - o.q[m]);
                    }
                }
                float gap = best == Float.MAX_VALUE ? 0f : (float) Math.sqrt(best) * SAMPLE_M;
                if (best == Float.MAX_VALUE || gap < halfWidthM(bq) || gap > reachM * 3f) return;
                int steps = Math.max(1, (int) Math.ceil(gap / RES));
                float last = lv[n - 1], lq = q[n - 1];
                for (int s = 1; s <= steps; s++) {
                    float f = s / (float) steps;
                    add(er + f * (br - er), ec + f * (bc - ec), last, lq, false);
                }
            }

            private void copyFrom(Poly o) {
                r = o.r;
                c = o.c;
                lv = o.lv;
                q = o.q;
                fix = o.fix;
                n = o.n;
                interiorStart = o.interiorStart;
                interiorEnd = o.interiorEnd;
            }

            /**
             * Bends the interior side to side: amplitude about a channel width (at least 80 m, as
             * small streams wander across their valley floor too), wavelength about twelve widths
             * (as meanders scale with their river), less on steep ground, and never closer to the
             * cell's edges than the river's banks reach.
             */
            void meander() {
                int a = interiorStart, b = interiorEnd;
                if (b - a < 3) return;
                float qmax = 0f;
                for (int k = a; k <= b; k++) qmax = Math.max(qmax, q[k]);
                float widthM = HydroNetwork.width(qmax);
                float lambda = Math.max(300f, Math.min(4000f, 12f * widthM)) / SAMPLE_M;   // samples
                float[] s = new float[n];
                for (int k = 1; k < n; k++) s[k] = s[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]);
                float[] nr = r.clone(), nc = c.clone();
                float taper = 200f / SAMPLE_M;
                for (int k = a + 1; k < b; k++) {
                    float dr = r[k + 1] - r[k - 1], dc = c[k + 1] - c[k - 1];
                    float len = (float) Math.hypot(dr, dc);
                    if (len < 1e-6f) continue;
                    float ds = Math.max(1e-3f, s[k + 1] - s[k - 1]) * SAMPLE_M;
                    float slope = Math.abs(lv[k - 1] - lv[k + 1]) / ds;
                    float flat = Math.max(0.1f, Math.min(1f, 1f - slope / 0.008f));
                    float amp = Math.min(350f, Math.max(80f, 1.2f * widthM + 40f)) * flat / SAMPLE_M;
                    // stay clear of the cell edges by the river's reach
                    float hw = halfWidthM(q[k]);
                    float reach = (hw + bankM(hw)) / SAMPLE_M;
                    float edge = Math.min(Math.min(r[k], CL - r[k]), Math.min(c[k], CL - c[k]));
                    amp = Math.min(amp, Math.max(0f, edge - reach - 30f / SAMPLE_M));
                    // (a river running to the sea comes in straighter over its last widths: no
                    // bend squeezed against its mouth)
                    float ends = Math.min((s[k] - s[a]) / taper, (s[b] - s[k]) / (mode == SEA ? Math.max(taper, MOUTH_STRAIGHT_W * widthM / SAMPLE_M) : taper));
                    amp *= smoothstep(Math.max(0f, Math.min(1f, ends)));
                    double gi = ExactPlaces.of(grid.ci * CL, r[k]) / lambda, gj = wf(ExactPlaces.of(grid.cj * CL, c[k]), CL) / lambda;
                    float off = amp * meander.at(gi, gj);
                    nr[k] = r[k] + off * (-dc / len);
                    nc[k] = c[k] + off * (dr / len);
                }
                r = nr;
                c = nc;
            }

            /**
             * Relief version 7: ends a stream on the stream it joins ({@link #snapTo}), easing the
             * move of its end over its last half wavelength rather than kinking its last segment
             * (the stream it joins has wandered off the pixel it was laid to end on).
             */
            void snapToEased(Poly o) {
                float er = r[n - 1], ec = c[n - 1];
                float[] gap = new float[n];
                for (int k = n - 2; k >= 0; k--) gap[k] = gap[k + 1] + (float) Math.hypot(r[k + 1] - r[k], c[k + 1] - c[k]);
                snapTo(o);
                float dr = r[n - 1] - er, dc = c[n - 1] - ec;
                if (dr == 0f && dc == 0f) return;
                float ease = 0.5f * streamWave(q[n - 1]) / SAMPLE_M;
                for (int k = n - 2; k > interiorStart && !fix[k] && gap[k] < ease; k--) {
                    float w = smoothstep(1f - gap[k] / ease);
                    r[k] += w * dr;
                    c[k] += w * dc;
                }
            }

            /** Ends a tributary on the stream it joins. */
            void snapTo(Poly o) {
                float er = r[n - 1], ec = c[n - 1];
                float best = Float.MAX_VALUE, br = er, bc = ec, bl = lv[n - 1];
                for (int k = 0; k + 1 < o.n; k++) {
                    float ar = o.r[k], ac = o.c[k], dr = o.r[k + 1] - ar, dc = o.c[k + 1] - ac;
                    float l2 = dr * dr + dc * dc;
                    float t = l2 > 0 ? Math.max(0f, Math.min(1f, ((er - ar) * dr + (ec - ac) * dc) / l2)) : 0f;
                    float pr2 = ar + t * dr, pc2 = ac + t * dc;
                    float d = (pr2 - er) * (pr2 - er) + (pc2 - ec) * (pc2 - ec);
                    if (d < best) {
                        best = d;
                        br = pr2;
                        bc = pc2;
                        bl = o.lv[k] + t * (o.lv[k + 1] - o.lv[k]);
                    }
                }
                r[n - 1] = br;
                c[n - 1] = bc;
                lv[n - 1] = Math.min(lv[n - 1], bl);
                for (int k = n - 2; k >= 0 && lv[k] < lv[k + 1]; k--) lv[k] = lv[k + 1];
            }

            /**
             * Terrain version 4: ends a tributary where it first reaches the river it joins as both
             * now lie on the ground ({@link #place} moves each on its own): where its course first
             * crosses the river's centre line, or first comes within the river's half width of it.
             * The router's meeting point may by then lie across the river, and the course on to it
             * would cross the river and run into the far bank before turning back to it.
             * {@link #snapTo} then ends it on the river's centre line.
             */
            void endAtRiver(Poly o) {
                for (int k = interiorStart + 1; k < n; k++) {
                    float ar = r[k - 1], ac = c[k - 1], er = r[k] - ar, ec = c[k] - ac;
                    float cross = Float.MAX_VALUE, near = Float.MAX_VALUE, nearQ = 0f;
                    for (int m = 0; m + 1 < o.n; m++) {
                        float or = o.r[m], oc = o.c[m], dr = o.r[m + 1] - or, dc = o.c[m + 1] - oc;
                        // where this segment crosses the river's segment m, as a fraction along this one
                        float den = er * dc - ec * dr;
                        if (Math.abs(den) > 1e-9f) {
                            float u = ((or - ar) * dc - (oc - ac) * dr) / den;
                            float v = ((or - ar) * ec - (oc - ac) * er) / den;
                            if (u > 0f && u <= 1f && v >= 0f && v <= 1f) cross = Math.min(cross, u);
                        }
                        // vertex k's distance (samples) from the river's centre line, and its water there
                        float l2 = dr * dr + dc * dc;
                        float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((r[k] - or) * dr + (c[k] - oc) * dc) / l2)) : 0f;
                        float pr = or + t * dr - r[k], pc = oc + t * dc - c[k];
                        float d = pr * pr + pc * pc;
                        if (d < near) {
                            near = d;
                            nearQ = o.q[m] + t * (o.q[m + 1] - o.q[m]);
                        }
                    }
                    if (cross <= 1f) {
                        // end where it crosses
                        r[k] = ar + cross * er;
                        c[k] = ac + cross * ec;
                        lv[k] = lv[k - 1] + cross * (lv[k] - lv[k - 1]);
                        q[k] = q[k - 1] + cross * (q[k] - q[k - 1]);
                    } else if ((float) Math.sqrt(near) * SAMPLE_M >= halfWidthM(nearQ)) {
                        continue;
                    }
                    n = k + 1;
                    interiorEnd = Math.min(interiorEnd, k);
                    return;
                }
            }

            /**
             * Terrain version 4: lowers this river where tributary t ends on it to no higher than
             * t's level there, so no tributary meets its river below the river's surface (a wall
             * of water at its mouth). {@link #endAtRiver} ends t where it first reaches the river,
             * which may be above a steep stretch or a fall that the router's meeting point lay
             * below. The river is lowered from a little above t's mouth (t's half width and 15 m)
             * on down to where it falls to that level anyway, so its fall moves up to the
             * confluence. It is never lowered below a lake on its way or below the crossing it
             * leaves the cell by (which the cell beside works out alike); there t may still meet it
             * below its surface.
             */
            void lowerFor(Poly t, List<Lake> lakes) {
                float er = t.r[t.n - 1], ec = t.c[t.n - 1], level = t.lv[t.n - 1];
                float[] along = new float[n];
                for (int k = 1; k < n; k++) along[k] = along[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]);
                // where t ends on this river: the nearest point of its centre line (samples along it)
                float best = Float.MAX_VALUE, at = 0f;
                for (int k = 0; k + 1 < n; k++) {
                    float ar = r[k], ac = c[k], dr = r[k + 1] - ar, dc = c[k + 1] - ac;
                    float l2 = dr * dr + dc * dc;
                    float u = l2 > 0f ? Math.max(0f, Math.min(1f, ((er - ar) * dr + (ec - ac) * dc) / l2)) : 0f;
                    float pr = ar + u * dr - er, pc = ac + u * dc - ec;
                    float d = pr * pr + pc * pc;
                    if (d < best) {
                        best = d;
                        at = along[k] + u * (along[k + 1] - along[k]);
                    }
                }
                // from the last vertex at or above the mouth's upstream edge, so the river beside
                // all of the mouth stands no higher than t
                float above = at - (halfWidthM(t.q[t.n - 1]) + 15f) / SAMPLE_M;
                int from = interiorStart;
                while (from + 1 < n && along[from + 1] <= above) from++;
                // not below a lake on its way nor the crossing it leaves by
                float low = level;
                for (int k = from; k < n && lv[k] > low; k++) {
                    if (fix[k]) {
                        low = lv[k];
                        break;
                    }
                    float ii = ni(k), jj = nj(k);
                    for (Lake lk : lakes) if (lk.level > low && lk.covers(ii, jj)) low = lk.level;
                }
                for (int k = from; k < n; k++) lv[k] = Math.min(lv[k], low);
            }

            /** Terrain version 5: the course ends in a hollow before a sill it cannot cut through, in a pond ({@link Tree#split}). */
            boolean pondEnd;

            /**
             * Terrain version 5: shortens a course ending in a pond ({@link #pondEnd}) back to where
             * there is room for the pond inside the cell, so it never ends dry by the cell's edge.
             */
            void trimForPond() {
                while (n > interiorStart + 3 && pondRadius(this) < 20f) n--;
                interiorEnd = Math.min(interiorEnd, n - 1);
            }

            /** Length (m) of the course from vertex k to its end. */
            float lengthFrom(int k) {
                float s = 0f;
                for (int t = Math.max(0, k); t + 1 < n; t++) s += (float) Math.hypot(r[t + 1] - r[t], c[t + 1] - c[t]);
                return s * SAMPLE_M;
            }

            /** Distance (samples) from a point to the course. */
            float distanceTo(float pr, float pc) {
                float best = Float.MAX_VALUE;
                for (int k = 0; k + 1 < n; k++) {
                    float ar = r[k], ac = c[k], dr = r[k + 1] - ar, dc = c[k + 1] - ac;
                    float l2 = dr * dr + dc * dc;
                    float t = l2 > 0 ? Math.max(0f, Math.min(1f, ((pr - ar) * dr + (pc - ac) * dc) / l2)) : 0f;
                    float er = ar + t * dr - pr, ec = ac + t * dc - pc;
                    best = Math.min(best, er * er + ec * ec);
                }
                if (n == 1) best = (r[0] - pr) * (r[0] - pr) + (c[0] - pc) * (c[0] - pc);
                return (float) Math.sqrt(best);
            }

            /**
             * Terrain version 5: how far (m) the ground under the course at each vertex from a to
             * b rises above the lowest ground under it upstream, beyond what the river can cut
             * there ({@link #maxCut} on level ground, less its {@link #incision}); above 0 the
             * course runs through a sill it cannot cut.
             */
            float[] sillExcess(int a, int b) {
                float[] e = new float[b - a + 1];
                float low = Float.MAX_VALUE;
                for (int k = a; k <= b; k++) {
                    float z = groundUnder(k);
                    low = Math.min(low, z);
                    e[k - a] = z - low - (maxCut(q[k], 0f) - incision(q[k]));
                }
                return e;
            }

            /**
             * Terrain version 5: how far (m) the water of this course would lie below the ground
             * under it at most, beyond what the river can cut on level ground ({@link #maxCut}):
             * the depth of a canyon of its own, through a sill or into the side of a hill. The levels
             * are worked out ({@link #groundLevels}) on a copy; this course is left as it is.
             */
            float trench(List<Lake> lakes) {
                Poly t = new Poly();
                t.copyFrom(this);
                t.lv = Arrays.copyOf(lv, lv.length);
                t.entryC = entryC;
                t.exitC = exitC;
                t.joins = joins;
                t.groundLevels(lakes);
                float most = 0f;
                for (int k = interiorStart; k <= interiorEnd; k++) {
                    // (not on a crossing's corridor, whose level both cells work out alike)
                    if (fix[k]) continue;
                    most = Math.max(most, groundUnder(k) - t.lv[k] - maxCut(q[k], 0f));
                }
                return most;
            }

            /**
             * Terrain version 5: how far (m) the water of this course would stand above the ground
             * under it at most, out of a lake (worked out on a copy, as {@link #trench}).
             */
            float raised(List<Lake> lakes) {
                Poly t = new Poly();
                t.copyFrom(this);
                t.lv = Arrays.copyOf(lv, lv.length);
                t.entryC = entryC;
                t.exitC = exitC;
                t.joins = joins;
                t.groundLevels(lakes);
                float most = 0f;
                for (int k = interiorStart; k <= interiorEnd; k++) {
                    if (fix[k]) continue;
                    float ii = ni(k), jj = nj(k);
                    boolean lake = false;
                    for (Lake lk : lakes) lake |= lk.covers(ii, jj) && t.lv[k] <= lk.level + 0.01f;
                    if (!lake) most = Math.max(most, t.lv[k] - groundUnder(k));
                }
                return most;
            }

            /** Whether the course runs through a lake between vertices a and b. */
            boolean throughLake(List<Lake> lakes, int a, int b) {
                for (int k = a; k <= b; k++) {
                    float ii = ni(k), jj = nj(k);
                    for (Lake lk : lakes) if (lk.covers(ii, jj) && groundUnder(k) < lk.level) return true;
                }
                return false;
            }

            // ---------------- terrain version 3: on the finished ground ----------------

            /** Native row of vertex k, counted from where the cell's positions are ({@link #frame}); its place in the world is {@link Grid#placeI}. */
            float ni(int k) {
                return (grid.fi * CL + r[k]) * LC;
            }

            /** Native column of vertex k, like {@link #ni}. */
            float nj(int k) {
                return (grid.fj * CL + c[k]) * LC;
            }

            /** Lowest finished ground under the channel at vertex k (m). */
            float groundUnder(int k) {
                float hw = halfWidthM(q[k]);
                return grid.fine.minAround(ni(k), nj(k), Math.max(0.5f, 0.8f * hw / RES));
            }

            /** Room (samples) between vertex k and the cell's edges beyond what the river's channel and banks need. */
            float room(int k) {
                float hw = halfWidthM(q[k]);
                float reach = (hw + bankM(hw)) / SAMPLE_M;
                float edge = Math.min(Math.min(r[k], CL - r[k]), Math.min(c[k], CL - c[k]));
                return Math.max(0f, edge - reach - 30f / SAMPLE_M);
            }

            /**
             * Relief version 5: a course held against the limit of the cell's interior (its valley
             * lies just over the cell's edge, where this cell may not carve) would run ruler-straight
             * along it. Within a sample and a half of that limit it is pushed in from the nearest edge
             * by up to about 500 m, by an amount swinging irregularly along the course (over a few
             * kilometres), tapered over its ends and smoothed, so it winds along the valley side.
             */
            void unhug(int salt) {
                int a = interiorStart, b = interiorEnd;
                if (b - a < 4) return;
                float[] s = new float[n], w = new float[n], ir = new float[n], ic = new float[n];
                for (int k = 1; k < n; k++) s[k] = s[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]);
                boolean any = false;
                for (int k = a + 1; k < b; k++) {
                    float top = r[k], bottom = CL - r[k], left = c[k], right = CL - c[k];
                    float m = Math.min(Math.min(top, bottom), Math.min(left, right));
                    // within a sample and a half of the interior's limit (sample centres lie at index + 0.5)
                    w[k] = Math.max(0f, Math.min(1f, 1f - (m - (grid.lo + 0.5f)) / 1.5f));
                    any |= w[k] > 0f;
                    if (m == top) ir[k] = 1f;
                    else if (m == bottom) ir[k] = -1f;
                    else if (m == left) ic[k] = 1f;
                    else ic[k] = -1f;
                }
                if (!any) return;
                for (int it = 0; it < 4; it++) {
                    float[] w2 = w.clone();
                    for (int k = a + 1; k < b; k++) w2[k] = Math.max(w[k], 0.5f * (w[k - 1] + w[k + 1]));
                    w = w2;
                }
                float phase = hash01(grid.ci * 131 + salt, wc(grid.cj, 1) * 137 - salt, 29) * 6.2832f;
                float taper = 1.5f;
                for (int k = a + 1; k < b; k++) {
                    if (fix[k] || w[k] <= 0f) continue;
                    float ends = Math.min(1f, Math.min(s[k] - s[a], s[b] - s[k]) / taper);
                    float wave = 0.6f + 0.55f * meander.GetNoise(s[k] / 9f + 17.3f * phase, 41.7f + salt);
                    float push = 2.5f * w[k] * Math.max(0.15f, Math.min(1f, wave)) * ends * ends * (3f - 2f * ends);
                    if (com.github.xandergos.terraindiffusionmc.world.WorldRelief.valleys() && grid.fine != null) {
                        // version 6: never onto higher ground (into the valley side): the push is
                        // halved until the ground there is no more than 3 m above the course's
                        float rad = Math.max(0.5f, 0.8f * halfWidthM(q[k]) / RES);
                        float g0 = grid.fine.minAround((grid.fi * CL + r[k]) * LC, (grid.fj * CL + c[k]) * LC, rad);
                        for (int t = 0; t < 4 && push > 0.05f; t++) {
                            float g = grid.fine.minAround((grid.fi * CL + r[k] + ir[k] * push) * LC, (grid.fj * CL + c[k] + ic[k] * push) * LC, rad);
                            if (g <= g0 + 3f) break;
                            push = t < 3 ? push * 0.5f : 0f;
                        }
                    }
                    r[k] += ir[k] * push;
                    c[k] += ic[k] * push;
                }
            }

            /**
             * Lays the interior on the valley floor of the finished ground: each vertex moves across
             * the river's way to the lowest ground within reach (moving costs 1.5 m of height per
             * 100 m, so the course keeps its line unless the floor is clearly lower), and the moves
             * are smoothed along the course so the river swings rather than steps. Where the floor
             * is flat the river meanders across it: about a channel width each way (at least 80 m),
             * at a wavelength of about fourteen widths, never sharper than a bend 0.15 wavelengths
             * deep. It never comes closer to the cell's edges than its banks reach.
             */
            void place() {
                FineGround fg = grid.fine;
                int a = interiorStart, b = interiorEnd;
                if (b - a < 3) return;
                float[] s = new float[n];
                for (int k = 1; k < n; k++) s[k] = s[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]);
                float qmax = 0f;
                for (int k = a; k <= b; k++) qmax = Math.max(qmax, q[k]);
                float widthM = HydroNetwork.width(qmax);
                float lambda = Math.max(600f, Math.min(4000f, 14f * widthM)) / SAMPLE_M;   // samples
                float amp = Math.min(Math.min(350f, Math.max(80f, 1.2f * widthM + 40f)) / SAMPLE_M, 0.15f * lambda);
                float[] off = new float[n], flat = new float[n], nr = new float[n], nc = new float[n], room = new float[n];
                float step = 15f / SAMPLE_M;
                for (int k = a + 1; k < b; k++) {
                    float dr = r[k + 1] - r[k - 1], dc = c[k + 1] - c[k - 1];
                    float len = (float) Math.hypot(dr, dc);
                    if (len < 1e-6f) continue;
                    nr[k] = -dc / len;
                    nc[k] = dr / len;
                    float hw = halfWidthM(q[k]);
                    room[k] = room(k);
                    float lim = Math.min(room[k], Math.min(300f, 3f * hw + 90f) / SAMPLE_M);
                    int steps = (int) Math.ceil(lim / step);
                    float foot = Math.max(0.5f, 0.8f * hw / RES);
                    float best = Float.MAX_VALUE, lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                    for (int t = -steps; t <= steps; t++) {
                        float o = steps > 0 ? lim * t / steps : 0f;
                        float z = fg.minAround((grid.fi * CL + r[k] + o * nr[k]) * LC, (grid.fj * CL + c[k] + o * nc[k]) * LC, foot);
                        lo = Math.min(lo, z);
                        hi = Math.max(hi, z);
                        float cost = z + 0.015f * Math.abs(o) * SAMPLE_M;
                        if (cost < best) {
                            best = cost;
                            off[k] = o;
                        }
                    }
                    flat[k] = Math.max(0f, Math.min(1f, 1f - (hi - lo) / 6f));
                }
                for (int it = 0; it < 3; it++) {
                    float[] o2 = off.clone();
                    for (int k = a + 2; k < b - 1; k++) o2[k] = 0.25f * off[k - 1] + 0.5f * off[k] + 0.25f * off[k + 1];
                    off = o2;
                }
                float taper = 200f / SAMPLE_M;
                for (int k = a + 1; k < b; k++) {
                    float ends = Math.min(s[k] - s[a], s[b] - s[k]) / taper;
                    float w = smoothstep(Math.max(0f, Math.min(1f, ends)));
                    double gi = ExactPlaces.of(grid.ci * CL, r[k]) / lambda, gj = wf(ExactPlaces.of(grid.cj * CL, c[k]), CL) / lambda;
                    float o = off[k] + flat[k] * amp * meander.at(gi, gj);
                    o = Math.max(-room[k], Math.min(room[k], o)) * w;
                    r[k] += o * nr[k];
                    c[k] += o * nc[k];
                }
            }

            /**
             * Water levels on the finished ground: {@link #incision} below the lowest ground under the
             * channel, never rising downstream, never below a lake the river flows through nor the
             * level where it leaves the cell. On a cell's edge the level is the crossing's, worked
             * out alike by the cell beyond.
             */
            void groundLevels(List<Lake> lakes) {
                boolean in = entryC != null && fix[0], out = exitC != null && fix[n - 1];
                float cin = in ? crossingAt(entryC, 0) : 0f;
                float cout = out ? crossingAt(exitC, n - 1) : 0f;
                float[] floor = new float[n];
                for (int k = 0; k < n; k++) {
                    float f = out ? cout : -Float.MAX_VALUE;
                    float ii = ni(k), jj = nj(k);
                    for (Lake lk : lakes) if (lk.level > f && lk.covers(ii, jj)) f = lk.level;
                    floor[k] = f;
                }
                for (int k = n - 2; k >= 0; k--) floor[k] = Math.max(floor[k], floor[k + 1]);
                // (terrain version 5) where the course crosses a hollow, its water stands in a pool
                // up to POOL_M deep rather than cut the sill below it deeper than the river can
                float[] hold = null;
                if (fineCourses()) {
                    hold = new float[n];
                    float sill = -Float.MAX_VALUE;
                    for (int k = n - 1; k >= 0; k--) {
                        if (!fix[k]) sill = Math.max(sill, groundUnder(k) - maxCut(q[k], 0f));
                        hold[k] = Math.min(sill, groundUnder(k) + POOL_M);
                    }
                }
                float prev = Float.MAX_VALUE;
                for (int k = 0; k < n; k++) {
                    float level;
                    float want = groundUnder(k) - incision(q[k]);
                    if (hold != null) want = Math.max(want, hold[k]);
                    if (k == 0 && in) level = cin;
                    else if (k == n - 1 && out) level = cout;
                    // (a crossing's corridor: terrain version 5 takes the crossing's level from the
                    // finished ground, not the router's low-frequency level)
                    // (terrain version 5: nor a small river's level elsewhere: the low-frequency ground
                    // may lie far below the finished ground under it)
                    else if (hold != null && (fix[k] && (in || out) || q[k] <= HILL_MAX_Q)) level = Math.max(Math.min(prev, want), floor[k]);
                    else level = Math.max(Math.min(prev, Math.min(lv[k], want)), floor[k]);
                    lv[k] = level;
                    prev = level;
                }
            }

            /**
             * A crossing's level at its vertex k on the cell's edge: where relief version 7 set it
             * on the finished ground, that level; else {@link #crossingLevel}.
             */
            float crossingAt(Crossing x, int k) {
                return x.fine ? x.flevel : crossingLevel(x.level, k);
            }

            /**
             * A crossing's level at its vertex k on the cell's edge: from the valley floor of the
             * finished ground around it (the crossing is placed on the low-frequency ground, which
             * may put it on the valley's side), never above its low-frequency level.
             */
            float crossingLevel(float lowfreq, int k) {
                float floorM = grid.fine.minAround(ni(k), nj(k), CROSSING_FLOOR_M / RES);
                float g = Math.min(groundUnder(k), floorM) - incision(q[k]);
                if (fineCourses() && q[k] <= HILL_MAX_Q) {
                    // (terrain version 5) a small river crosses where the finished ground lets it,
                    // which both cells see alike: down on the valley floor beside it, but no deeper
                    // into the ground under it than it can cut, whatever the low-frequency level
                    return Math.max(groundUnder(k) - maxCut(q[k], 0f), g);
                }
                return Math.max(lowfreq - CROSSING_DROP_MAX, Math.min(lowfreq, g));
            }

            /**
             * Terrain version 3: the reach of this polyline into {@code out}. A river reaching the
             * sea runs on to where the finished ground drops below it; a large one there builds a
             * delta (see {@link #delta}), a smaller one widens into an estuary.
             */
            void toReaches(List<Reach> out) {
                emitOxbows(out);
                int first = out.size();
                toReaches0(out);
                if (meandered) for (int k = first; k < out.size(); k++) out.get(k).meandered = true;
            }

            private void toReaches0(List<Reach> out) {
                FineGround fg = grid.fine;
                if (mode == SEA && joins < 0 && exitC == null && !pondEnd) reachSea();
                if (WorldTerrain.riverHierarchy()) {
                    toReachesV4(out);
                    return;
                }
                int end = -1;
                for (int k = 0; k < n; k++) {
                    if (fg.at(ni(k), nj(k)) < 0f) {
                        end = k;
                        break;
                    }
                }
                boolean mouth = end >= 0;
                if (!mouth) end = n - 1;
                if (end < 1) return;
                if (mouth && q[end] >= DELTA_MIN_Q && hash01(Math.round(grid.ci * CL + r[end]), wc(Math.round(grid.cj * CL + c[end]), CL), 11) < 0.7f) {
                    delta(end, out);
                    return;
                }
                Reach rc = reachOf(end + 1, mouth, mouth, -1);
                if (rc != null) out.add(rc);
            }

            /**
             * Terrain version 4: where the course meets the open sea it ends there, with a delta or
             * an estuary; a patch of low ground below sea level on its way (a marsh, a lagoon, a
             * dip in the finished ground) does not end it, so a river is never cut off to resume
             * further on. A course ends in the sea only if it stays in the sea from there on, and
             * a tributary only where it joins its river at or beyond that river's mouth.
             */
            void toReachesV4(List<Reach> out) {
                mouthAt = -1;
                if (splitAtWater(out)) return;
                // the first vertex from which the course stays below sea level to its end
                int low = n;
                while (low > 0 && grid.fine.at(ni(low - 1), nj(low - 1)) < 0f) low--;
                if (low < n) {
                    // where the open sea begins, if the course gets there; else the low ground
                    int open = n;
                    while (open > low && openSea(open - 1)) open--;
                    // (a course leaving over the cell's edge goes on in the next cell: only the open
                    // sea ends it here, not low ground by the crossing)
                    int end = open < n ? open : exitC != null ? -1 : low;
                    if (joins >= 0 && !joinsInSea(owners.get(joins))) end = -1;
                    mouthAt = end;
                }
                int end = mouthAt;
                if (end == 0) return;   // all of it in the sea
                if (end < 0) {
                    // a river ending in a lake or on a salt pan sometimes spreads into an inland
                    // delta, braided threads fanning out over its last kilometres (rare)
                    if (mode == SINK && joins < 0 && !pondEnd && n > 2 && q[n - 1] >= 15f
                            && hash01(Math.round(grid.ci * CL + r[n - 1]), wc(Math.round(grid.cj * CL + c[n - 1]), CL), 19) < 0.35f) {
                        inlandFan = 1f;
                    }
                    Reach rc = reachOf(n, false, false, -1);
                    if (rc != null) {
                        rc.junction = joins >= 0;
                        out.add(rc);
                    }
                    return;
                }
                if (q[end] >= DELTA_MIN_Q && joins < 0
                        && hash01(Math.round(grid.ci * CL + r[end]), wc(Math.round(grid.cj * CL + c[end]), CL), 11) < 0.7f
                        && (deltas == null || deltas.old(grid.ci, grid.cj))) {
                    delta(end, out);
                    return;
                }
                Reach rc = reachOf(end + 1, true, true, -1);
                if (rc == null) return;
                out.add(rc);
                Reach on = outToSea(end);
                if (on != null) out.add(on);
            }

            /** Vertex where this course meets the sea (terrain version 4), or -1 if it does not. */
            int mouthAt = -1;
            /** How strongly the course spreads into an inland delta at its end, 0 to 1 (terrain version 4). */
            float inlandFan;
            /** The polylines of this tree, in order, to find the river a tributary joins. */
            List<Poly> owners = List.of();
            /** Whether the course ended where it ran into standing water (terrain version 4). */
            boolean endedInWater;
            /** What was cut out of the course where it ran into standing water (terrain version 4), or null. */
            WaterCut cut;

            /**
             * Terrain version 4: a river meeting standing water (a lake, or ground below sea level,
             * which the sea fills) runs into it where it first comes within
             * {@link #SHORE_CONTACT_M} of its channel's edge, and out of it where it last does,
             * instead of along the shore or through the water; a course ending in the water ends
             * where it first meets it, and so does a tributary meeting water its river runs into
             * (a lake has one outlet) or that would join its river there.
             * A river passing close for a short way, never into the water, goes on as before, and
             * so does one reaching the open sea by a coast, whose mouth (delta or estuary) is made
             * as before. The stretches into the water are emitted here as reaches ending in it;
             * this polyline keeps what follows the last outlet.
             *
             * @return whether nothing of the course is left to emit
             */
            boolean splitAtWater(List<Reach> out) {
                if (n < 2) return false;
                Water w = grid.water();
                if (joins >= 0) followIntoWater(owners.get(joins));
                int[] body = new int[n];
                float[] wi = new float[n], wj = new float[n];
                boolean[] wet = new boolean[n];
                boolean any = false;
                for (int k = 0; k < n; k++) {
                    // (the open sea by a coast is left to the river's mouth, delta or estuary, as before)
                    if (contact(w, k, body, wi, wj, wet) && grid.coast && grid.openSea(body[k])) body[k] = 0;
                    any |= body[k] != 0;
                }
                if (!any) return false;
                WaterCut wc = new WaterCut(n, r, c, lv, body, wi, wj, wet);
                int s = 0, from = 0;
                float[] lead = null;                  // where the piece leaves the water it starts in
                float leftLevel = Float.MAX_VALUE;    // that water's level
                while (true) {
                    int f = -1;
                    for (int k = from; k < n && f < 0; k++) if (body[k] != 0) f = k;
                    if (f < 0) break;
                    int b = body[f], l = f;
                    for (int k = n - 1; k > f && l == f; k--) if (body[k] == b) l = k;
                    // a course leaving over the cell's edge ends in the water only where its crossing
                    // stands in it (the cell beyond sees the same); else it comes out again and keeps
                    // the straight stretch to the crossing, which the cell beyond continues. A
                    // tributary ends in water its river runs into, which leaves by that river.
                    boolean ends = (l == n - 1 && (exitC == null || wet[n - 1]))
                            || (joins >= 0 && owners.get(joins).cut != null && owners.get(joins).cut.meets(b));
                    int corridor = exitC != null ? interiorEnd + 1 : n;
                    if (!ends && f >= corridor) {
                        for (int k = f; k < n; k++) if (body[k] == b) body[k] = 0;
                        continue;
                    }
                    if (!ends && l > corridor) {
                        int l2 = f;
                        for (int k = corridor; k > f && l2 == f; k--) if (body[k] == b) l2 = k;
                        l = l2;
                    }
                    if (!ends) {
                        // only passing close for a short way, never into the water: it goes on
                        boolean into = false;
                        float span = 0f;
                        for (int k = f; k <= l; k++) {
                            into |= body[k] == b && wet[k];
                            if (k > f) span += (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]) * SAMPLE_M;
                        }
                        if (!into && span < 4f * (halfWidthM(q[f]) + SHORE_CONTACT_M)) {
                            for (int k = f; k <= l; k++) if (body[k] == b) body[k] = 0;
                            continue;
                        }
                    }
                    // into the water at f, ending in it
                    float lb = w.level[b - 1];
                    Poly head = piece(s, f, lead, leftLevel, wet[f] ? null : new float[]{wi[f], wj[f]}, lb);
                    Reach rc = head.reachOf(head.n, lb <= 0f, false, -1);
                    if (rc != null) out.add(rc);
                    if (ends) {
                        wc.endBody = b;
                        wc.endFrom = f;
                        cut = wc;
                        endedInWater = true;
                        return true;
                    }
                    // and out again where it last meets it
                    wc.drops.add(new int[]{f, l, b});
                    s = l;
                    lead = wet[l] ? null : new float[]{wi[l], wj[l]};
                    leftLevel = lb;
                    from = l + 1;
                }
                if (wc.drops.isEmpty()) return false;
                cut = wc;
                Poly rest = piece(s, n - 1, lead, leftLevel, null, -Float.MAX_VALUE);
                rest.interiorStart = lead != null || s > interiorStart ? 0 : interiorStart - s;
                rest.interiorEnd = Math.max(rest.interiorStart, Math.min(rest.n - 1, interiorEnd - s + (lead != null ? 1 : 0)));
                copyFrom(rest);
                entryC = null;
                return false;
            }

            /**
             * The vertices a..b as a polyline of their own, after a vertex {@code lead} (native
             * position) where it leaves water standing at {@code leftLevel}, and before one
             * {@code post} where it runs into water standing at {@code intoLevel} (either may be
             * null): its water no higher than the first and no lower than the second, except on a
             * crossing's corridor.
             */
            private Poly piece(int a, int b, float[] lead, float leftLevel, float[] post, float intoLevel) {
                Poly p = new Poly();
                if (lead != null) p.add(lead[0] / LC - grid.fi * CL, lead[1] / LC - grid.fj * CL, leftLevel, q[a], false);
                for (int k = a; k <= b; k++) {
                    float l = fix[k] ? lv[k] : Math.max(Math.min(lv[k], leftLevel), intoLevel);
                    p.add(r[k], c[k], l, q[k], fix[k]);
                }
                if (post != null) p.add(post[0] / LC - grid.fi * CL, post[1] / LC - grid.fj * CL, intoLevel, q[b], false);
                p.interiorStart = 0;
                p.interiorEnd = p.n - 1;
                return p;
            }

            /**
             * The body of standing water large enough to run into that comes nearest vertex k,
             * within {@link #SHORE_CONTACT_M} of its channel's edge, and stands no more than
             * {@link #SHORE_RISE_M} below the river's water there (a river passing higher up beside
             * it runs on), into {@code body[k]} (0 for none); where the river runs into it into
             * {@code (wi[k], wj[k])} (native pixel centre): the nearest point where the water is as
             * deep as the river and, in a lake, {@link #SHORE_SHALLOWS_M}, so that its channel
             * crosses the shallows at the shore, else the deepest point within reach; and whether
             * the vertex already stands there into {@code wet[k]}.
             */
            private boolean contact(Water w, int k, int[] body, float[] wi, float[] wj, boolean[] wet) {
                FineGround fg = w.fg;
                float i = ni(k), j = nj(k), hw = halfWidthM(q[k]);
                float rad = (hw + SHORE_CONTACT_M) / RES, big = 1.5f * hw / RES;
                // (a pond smaller than the river is just part of its way)
                int minSize = Math.max(WATER_MIN_PIXELS, Math.round((float) Math.PI * big * big));
                int bb = nearestWater(w, i, j, rad, minSize, 0, Float.MAX_VALUE, lv[k] - SHORE_RISE_M, k, wi, wj);
                body[k] = bb;
                if (bb == 0) return false;
                float level = w.level[bb - 1];
                float deep = level > 0f ? level - Math.max(HydroNetwork.depth(q[k]), SHORE_SHALLOWS_M) : 0f;
                float reach = rad + (2f * hw + 240f) / RES;
                if (nearestWater(w, i, j, reach, minSize, bb, deep, -Float.MAX_VALUE, k, wi, wj) == 0) {
                    // none so deep: the deepest within reach
                    int y0 = Math.max(0, (int) Math.floor(i - reach) - fg.fi), y1 = Math.min(fg.n - 1, (int) Math.floor(i + reach) - fg.fi);
                    int x0 = Math.max(0, (int) Math.floor(j - reach) - fg.fj), x1 = Math.min(fg.n - 1, (int) Math.floor(j + reach) - fg.fj);
                    deep = Float.MAX_VALUE;
                    for (int y = y0; y <= y1; y++) {
                        for (int x = x0; x <= x1; x++) {
                            int p = y * fg.n + x;
                            float dy = fg.fi + y + 0.5f - i, dx = fg.fj + x + 0.5f - j;
                            if (w.body[p] != bb || fg.g[p] >= deep || dy * dy + dx * dx > reach * reach) continue;
                            deep = fg.g[p];
                            wi[k] = fg.fi + y + 0.5f;
                            wj[k] = fg.fj + x + 0.5f;
                        }
                    }
                }
                int y = (int) Math.floor(i) - fg.fi, x = (int) Math.floor(j) - fg.fj;
                wet[k] = w.at(i, j, minSize) == bb && fg.g[y * fg.n + x] <= deep;
                return true;
            }

            /**
             * The body (of at least {@code minSize} pixels, its water standing at least at
             * {@code lowest}; only {@code only} unless 0) whose pixel centre lies nearest native
             * (i, j) within {@code rad} pixels, among pixels whose ground is at most {@code below};
             * that centre into {@code (wi[k], wj[k])}. 0 if none.
             */
            private int nearestWater(Water w, float i, float j, float rad, int minSize, int only, float below, float lowest,
                                     int k, float[] wi, float[] wj) {
                FineGround fg = w.fg;
                int y0 = Math.max(0, (int) Math.floor(i - rad) - fg.fi), y1 = Math.min(fg.n - 1, (int) Math.floor(i + rad) - fg.fi);
                int x0 = Math.max(0, (int) Math.floor(j - rad) - fg.fj), x1 = Math.min(fg.n - 1, (int) Math.floor(j + rad) - fg.fj);
                float best = rad * rad;
                int bb = 0;
                for (int y = y0; y <= y1; y++) {
                    for (int x = x0; x <= x1; x++) {
                        int p = y * fg.n + x, b = w.body[p];
                        if (b == 0 || w.size[b - 1] < minSize || only != 0 && b != only || fg.g[p] > below || w.level[b - 1] < lowest) continue;
                        float dy = fg.fi + y + 0.5f - i, dx = fg.fj + x + 0.5f - j, d2 = dy * dy + dx * dx;
                        if (d2 < best) {
                            best = d2;
                            bb = b;
                            wi[k] = fg.fi + y + 0.5f;
                            wj[k] = fg.fj + x + 0.5f;
                        }
                    }
                }
                return bb;
            }

            /**
             * Terrain version 4: a tributary ending on a stretch of its river that was cut out
             * where the river runs through standing water goes on along that river's way into the
             * water, rather than ending where the river no longer is. A tributary joining a river
             * that ended in the water below where that river's way last meets it (on the lower
             * course left out after the river ended) goes on along that lower course to its end
             * instead, where the river joined its own river.
             */
            private void followIntoWater(Poly o) {
                WaterCut oc = o.cut;
                if (oc == null) return;
                float er = r[n - 1], ec = c[n - 1], best = Float.MAX_VALUE;
                int seg = 0;
                for (int k = 0; k + 1 < oc.n; k++) {
                    float ar = oc.r[k], ac = oc.c[k], dr = oc.r[k + 1] - ar, dc = oc.c[k + 1] - ac;
                    float l2 = dr * dr + dc * dc;
                    float t = l2 > 0 ? Math.max(0f, Math.min(1f, ((er - ar) * dr + (ec - ac) * dc) / l2)) : 0f;
                    float d = (float) Math.hypot(ar + t * dr - er, ac + t * dc - ec);
                    if (d < best) {
                        best = d;
                        seg = k;
                    }
                }
                int b = 0;
                for (int[] d : oc.drops) if (seg >= d[0] && seg < d[1]) b = d[2];
                if (b == 0 && oc.endBody != 0 && seg >= oc.endFrom) b = oc.endBody;
                if (b == 0) return;
                int m = seg + 1;
                while (m < oc.n - 1 && oc.body[m] != b) m++;
                // (joining below the last vertex meeting the water, the scan runs on to the river's
                // end, which does not meet it: no point into the water was found there to run on to)
                boolean meets = oc.body[m] == b;
                float l = lv[n - 1], qq = q[n - 1];
                for (int k = seg + 1; k <= m; k++) {
                    l = Math.min(l, oc.lv[k]);
                    add(oc.r[k], oc.c[k], l, qq, false);
                }
                if (meets && !oc.wet[m]) add(oc.wi[m] / LC - grid.fi * CL, oc.wj[m] / LC - grid.fj * CL, l, qq, false);
                interiorEnd = n - 1;
            }

            /** Whether the open sea lies at vertex k: below sea level here and all around (150 m). */
            boolean openSea(int k) {
                FineGround fg = grid.fine;
                float i = ni(k), j = nj(k);
                return fg.at(i, j) < 0f && (grid.ground(r[k], c[k]) < 0f || fg.maxAround(i, j, 150f / RES) < 0f);
            }

            /** Whether this tributary's end lies on its river at or beyond that river's mouth. */
            boolean joinsInSea(Poly owner) {
                if (owner.mouthAt < 0) return false;
                float er = r[n - 1], ec = c[n - 1];
                for (int k = Math.max(0, owner.mouthAt - 1); k < owner.n; k++) {
                    if (Math.hypot(owner.r[k] - er, owner.c[k] - ec) < 1.5f) return true;
                }
                return false;
            }

            /** Smooth noise, -1 to 1, along the stream starting at pixel (i, j). */
            private float vary(int i, int j, int salt, double x) {
                int a = (int) Math.floor(x);
                float u = smoothstep((float) (x - a));
                float p = hash01(i, j, 40000 * salt + a), q = hash01(i, j, 40000 * salt + a + 1);
                return (p + (q - p) * u) * 2f - 1f;
            }

            /**
             * Runs a river to the sea on its way's last bearing, where the low-frequency coast
             * it was routed to still lies on land in the finished ground; at most 1.5 km. Since
             * relief version 7 it winds there as a tidal channel does, along a sine-generated curve
             * (Langbein and Leopold 1966) about twelve widths long, each bend of its own length and swing.
             */
            void reachSea() {
                FineGround fg = grid.fine;
                boolean v4 = WorldTerrain.riverHierarchy();
                if (n < 2 || (v4 ? openSea(n - 1) : fg.at(ni(n - 1), nj(n - 1)) < 0f)) return;
                float dr = r[n - 1] - r[Math.max(0, n - 4)], dc = c[n - 1] - c[Math.max(0, n - 4)];
                float len = (float) Math.hypot(dr, dc);
                if (len < 1e-6f) return;
                dr /= len;
                dc /= len;
                float step = 30f / SAMPLE_M, l0 = lv[n - 1], qq = q[n - 1];
                int steps = 50;
                // (the funnel to the mouth makes it about half as wide again as the river)
                double bend = Math.max(STREAM_WAVE_MIN_M, 1.5f * PLAN_WAVE * HydroNetwork.width(qq)), phase = 0;
                boolean winds = fineDrainage();
                if (winds) {
                    step = (float) Math.max(6, Math.min(30, bend / 14)) / SAMPLE_M;
                    steps = Math.round(1500f / SAMPLE_M / step);
                }
                int si = Math.round((grid.ci * CL + r[n - 1]) * LC), sj = Math.round((grid.cj * CL + c[n - 1]) * LC);
                double way = Math.atan2(dc, dr), hand = hash01(si, sj, 5) < 0.5f ? -1 : 1;
                for (int t = 1; t <= steps; t++) {
                    if (winds) {
                        int half = (int) Math.floor(phase / Math.PI);
                        double swing = 0.35 + 0.6 * hash01(si, sj, 100 + half);
                        double ang = way + hand * swing * Math.sin(phase);
                        phase += 2 * Math.PI * step * SAMPLE_M / (bend * (0.7 + 0.7 * hash01(si, sj, 300 + half)));
                        dr = (float) Math.cos(ang);
                        dc = (float) Math.sin(ang);
                    }
                    float rr = r[n - 1] + dr * step, cc = c[n - 1] + dc * step;
                    add(rr, cc, Math.max(0f, l0 * (1f - t / (float) steps)), qq, false);
                    if (room(n - 1) <= 0f) {
                        n--;
                        return;
                    }
                    interiorEnd = n - 1;
                    if (v4 ? openSea(n - 1) : fg.at(ni(n - 1), nj(n - 1)) < 0f) return;
                }
            }

            /** Whether a channel {@code wide} times the river's width touches the sea as the blocks are drawn at vertex k ({@link Grid#drawnSea}). */
            private boolean atSea(int k, float wide) {
                float i = ni(k), j = nj(k);
                if (grid.drawnSea(i, j)) return true;
                float hw = wide * halfWidthM(q[k]) / RES;
                if (hw < 0.25f) return false;
                for (int a = 0; a < 8; a++) {
                    if (grid.drawnSea(i + hw * (float) Math.cos(a * Math.PI / 4), j + hw * (float) Math.sin(a * Math.PI / 4))) return true;
                }
                return false;
            }

            /**
             * A course that has come to the coast may still end short of the sea: in a dip there (ground
             * below sea level that no water joins to the sea), or in the head of an inlet so narrow that
             * the smoothed shore closes it ({@link Grid#drawnSea}). It then runs on into the sea in a reach
             * of its own, at sea level and no wider than the stream itself: along its course if that gets
             * there, else down the lowest way over the strip of land before it. Where that strip is higher
             * than a beach ridge ({@link #RIDGE_M}) and than the stream cuts down ({@link #maxCut}), or the
             * sea farther than {@link #STRIP_M}, the course ends where it did, in a pool behind the shore.
             *
             * @return the reach from vertex {@code end} on, or null if the course needs none or finds no way
             */
            private Reach outToSea(int end) {
                int k = end;
                while (k < n && !atSea(k, 1f)) k++;
                // (a river's mouth is three widths wide, see reachOf)
                if (k == end || atSea(end, 3f)) return null;
                Poly on = new Poly();
                if (k < n) for (int t = end; t <= k; t++) on.add(r[t], c[t], 0f, q[end], false);
                else if (!lowWay(end, on)) return null;
                int m = 1;
                while (m < on.n - 1 && !on.atSea(m, 1f)) m++;
                return on.reachOf(m + 1, true, false, -1);
            }

            /** An outlet from a lagoon ({@link LagoonOutlet}) with {@code qq} m^3/s along pixels {@code at} of the cell's square of n x n. */
            Reach outlet(int[] at, int n, float qq) {
                int m = at.length;
                float[] a = new float[m], b = new float[m];
                for (int t = 0; t < m; t++) {
                    a[t] = (at[t] / n - LagoonOutlet.WIDE + 0.5f) / LC;
                    b[t] = (at[t] % n - LagoonOutlet.WIDE + 0.5f) / LC;
                }
                rounded(a, b, 4);
                for (int t = 0; t < m; t++) {
                    if (t > 0) add(0.5f * (a[t - 1] + a[t]), 0.5f * (b[t - 1] + b[t]), 0f, qq, false);
                    add(a[t], b[t], 0f, qq, false);
                }
                Reach o = reachOf(this.n, true, false, -1);
                if (o == null) return null;
                Arrays.fill(o.depth, LagoonOutlet.depth(qq));
                Arrays.fill(o.curvature, 0f);   // (the tide runs both ways: no deep side and shallow side at its bends)
                o.kind = OUTLET;
                return o;
            }

            /** Rounds the corners of a way, its ends kept. */
            private static void rounded(float[] a, float[] b, int times) {
                for (int o = 0; o < times; o++) {
                    float pa = a[0], pb = b[0];
                    for (int t = 1; t < a.length - 1; t++) {
                        float na = 0.25f * pa + 0.5f * a[t] + 0.25f * a[t + 1], nb = 0.25f * pb + 0.5f * b[t] + 0.25f * b[t + 1];
                        pa = a[t];
                        pb = b[t];
                        a[t] = na;
                        b[t] = nb;
                    }
                }
            }

            /** The lowest way from vertex k into the sea as the blocks are drawn, into {@code on}; false if there is none. */
            private boolean lowWay(int k, Poly on) {
                FineGround fg = grid.fine, shore = grid.shore();
                int w = fg.n, from = ((int) Math.floor(ni(k)) - fg.fi) * w + (int) Math.floor(nj(k)) - fg.fj;
                float hw = halfWidthM(q[k]), top = Math.max(RIDGE_M, maxCut(q[k], 0f));
                // the channel and its banks stay inside the cell (as {@link #room})
                int pad = (int) Math.ceil((hw + bankM(hw)) / RES) + 2, lo = FineGround.PAD + pad, hi = FineGround.PAD + HydroNetwork.CELL - 1 - pad;
                float[] cost = new float[w * w];
                int[] back = new int[w * w];
                Arrays.fill(cost, Float.MAX_VALUE);
                PriorityQueue<long[]> pq = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
                cost[from] = 0f;
                back[from] = -1;
                pq.add(new long[]{sortable(0f), from});
                int sea = -1;
                while (!pq.isEmpty()) {
                    long[] e = pq.poll();
                    int p = (int) e[1], y = p / w, x = p % w;
                    if (sortable(cost[p]) != e[0]) continue;
                    if (shore.g[p] < 0f && fg.g[p] < 0f && !grid.dips[p]) {
                        sea = p;
                        break;
                    }
                    for (int d = 0; d < 8; d++) {
                        int yy = y + HydroNetwork.DI[d], xx = x + HydroNetwork.DJ[d], v = yy * w + xx;
                        if (yy < lo || xx < lo || yy > hi || xx > hi || fg.g[v] > top) continue;
                        // (through a dip or a closed inlet for next to nothing, over land the lower the better)
                        float far = (HydroNetwork.DI[d] != 0 && HydroNetwork.DJ[d] != 0 ? 1.41421f : 1f) * RES;
                        float c1 = cost[p] + far * (fg.g[v] < 0f ? 0.1f : 1f + fg.g[v]);
                        if (c1 > STRIP_M || c1 >= cost[v]) continue;
                        cost[v] = c1;
                        back[v] = p;
                        pq.add(new long[]{sortable(c1), v});
                    }
                }
                if (sea < 0) return false;
                int m = 0;
                for (int p = sea; p >= 0; p = back[p]) m++;
                if (m < 2) return false;
                float[] a = new float[m], b = new float[m];
                for (int p = sea, t = m - 1; p >= 0; p = back[p], t--) {
                    a[t] = (fg.i0 - grid.ci * HydroNetwork.CELL + p / w + 0.5f) / LC;
                    b[t] = (fg.j0 - grid.cj * HydroNetwork.CELL + p % w + 0.5f) / LC;
                }
                a[0] = r[k];
                b[0] = c[k];
                rounded(a, b, 2);
                on.add(a[0], b[0], 0f, q[k], false);
                for (int t = 1; t < m; t++) {
                    on.add(0.5f * (a[t - 1] + a[t]), 0.5f * (b[t - 1] + b[t]), 0f, q[k], false);
                    on.add(a[t], b[t], 0f, q[k], false);
                }
                return true;
            }

            /**
             * A delta: the river splits where it nears the sea into two or three distributaries
             * that fan out across the plain to their own mouths, and every mouth runs on into the
             * sea between low banks of its own sediment (a lobe), as the Mississippi's do. Together
             * the mouths carry all of the river's water, however many of them there is room for.
             */
            void delta(int end, List<Reach> out) {
                if (TerrainDiffusionConfig.riverDeltasRcm()) {
                    if (q[end] < DELTA_RCM_Q) {
                        Reach rc = reachOf(end + 1, true, true, -1);
                        if (rc != null) out.add(rc);
                        return;
                    }
                    long t0 = System.nanoTime();
                    boolean done = deltaRcm(end, out);
                    DELTA_NS.addAndGet(System.nanoTime() - t0);
                    DELTA_COUNT.incrementAndGet();
                    if (done) return;
                }
                deltaArms(end, out);
            }

            /**
             * A delta grown by {@link DeltaRCM}: the river ends at its apex and the distributaries the
             * model traces carry its water on to the sea, each with its share and a lobe at its mouth
             * (a channel that finds no way to the sea leaves its share to the others).
             * Returns false (nothing added) if the model found no channel reaching the sea.
             */
            boolean deltaRcm(int end, List<Reach> out) {
                FineGround fg = grid.fine;
                float[] s = new float[n];
                for (int k = 1; k < n; k++) s[k] = s[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]) * SAMPLE_M;
                float qMain = q[end];
                float widthM = HydroNetwork.width(qMain);
                // the delta must fit in this cell (its distributaries end in the sea before the cell's edge)
                float apexDist = Math.max(900f, Math.min(2500f, 8f * widthM));
                int ka = end;
                while (ka > interiorStart + 1 && s[end] - s[ka] < apexDist && !fix[ka - 1]) ka--;
                if (ka >= end - 1) return false;
                int k0 = Math.max(0, ka - 3), k1 = Math.min(end, ka + 3);
                float br = r[k1] - r[k0], bc = c[k1] - c[k0];
                float bl = (float) Math.hypot(br, bc);
                if (bl < 1e-6f) return false;
                br /= bl;
                bc /= bl;
                DeltaRCM.Ground g = (rr, cc) -> fg.at((grid.fi * CL + rr) * LC, (grid.fj * CL + cc) * LC);
                // wave exposure: how much of the sea ahead of the mouth is open and deep
                int deep = 0, all = 0;
                for (int a = -3; a <= 3; a++) {
                    double ang = Math.toRadians(20 * a);
                    float dr = (float) (br * Math.cos(ang) - bc * Math.sin(ang)), dc = (float) (br * Math.sin(ang) + bc * Math.cos(ang));
                    for (int t = 1; t <= 12; t++) {
                        float d = t * 1000f / SAMPLE_M;
                        all++;
                        if (g.at(r[end] + dr * d, c[end] + dc * d) < -20f) deep++;
                    }
                }
                float exposure = deep / (float) all;
                int gi = Math.round(grid.ci * CL + r[ka]), gj = wc(Math.round(grid.cj * CL + c[ka]), CL);
                long mouthSeed = seed ^ (gi * 0x9E3779B97F4A7C15L) ^ (gj * 0xC2B2AE3D27D4EB4FL) ^ 0xDE17AL;
                List<DeltaRCM.Channel> chans = DeltaRCM.grow(r[ka], c[ka], br, bc, 2.2f * apexDist / SAMPLE_M, qMain,
                        exposure, mouthSeed, g);
                float step = 30f / SAMPLE_M;
                List<Poly> found = new ArrayList<>();
                float carried = 0f;
                for (DeltaRCM.Channel ch : chans) {
                    Poly d = new Poly();
                    float share = Math.max(0.05f, ch.share), qq = share * qMain;
                    d.add(ch.r[0], ch.c[0], lv[ka], qq, false);
                    boolean cut = false;
                    for (int k = 1; k < ch.r.length && !cut; k++) {
                        float sr = ch.r[k] - ch.r[k - 1], sc = ch.c[k] - ch.c[k - 1];
                        int m = Math.max(1, Math.round((float) Math.hypot(sr, sc) / step));
                        for (int t = 1; t <= m; t++) {
                            d.add(ch.r[k - 1] + sr * t / m, ch.c[k - 1] + sc * t / m, 0f, qq, false);
                            if (d.room(d.n - 1) <= 0f) {
                                d.n--;
                                cut = true;
                                break;
                            }
                        }
                    }
                    if (d.n < 4) continue;
                    d.interiorStart = 0;
                    d.interiorEnd = d.n - 1;
                    d.lv[d.n - 1] = 0f;
                    d.reachSea();
                    // it must end in the sea: the open sea, or (cut at the cell's edge) water at least
                    if (!(WorldTerrain.riverHierarchy() && d.openSea(d.n - 1)) && fg.at(d.ni(d.n - 1), d.nj(d.n - 1)) >= 0f) continue;
                    int dm = d.n;
                    for (int k = 0; k < dm; k++) d.lv[k] = lv[ka] * (1f - k / (float) (dm - 1));
                    d.interiorEnd = dm - 1;
                    d.smooth(2);
                    carried += share;
                    found.add(d);
                }
                List<Reach> made = new ArrayList<>();
                for (Poly d : found) {
                    for (int k = 0; k < d.n; k++) d.q[k] /= carried;
                    int dEnd = d.n - 1;
                    d.lobe(dEnd, 0.4f + 0.6f * d.q[dEnd] / qMain);
                    Reach rc = d.reachOf(d.n, true, false, dEnd + 1);
                    if (rc != null) made.add(rc);
                }
                DELTA_CHANNELS.addAndGet(chans.size() * 1000L + made.size());
                if (made.isEmpty()) return false;
                Reach main = reachOf(ka + 1, false, false, -1);
                if (main != null) out.add(main);
                out.addAll(made);
                return true;
            }

            void deltaArms(int end, List<Reach> out) {
                float[] s = new float[n];
                for (int k = 1; k < n; k++) s[k] = s[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]) * SAMPLE_M;
                float widthM = HydroNetwork.width(q[end]);
                float apexDist = Math.max(1200f, Math.min(5000f, 18f * widthM));
                int ka = end;
                while (ka > interiorStart + 1 && s[end] - s[ka] < apexDist && !fix[ka - 1]) ka--;
                List<Reach> arms = new ArrayList<>();
                distributaries(end, ka, apexDist, arms);
                // the river past the apex keeps what the arms do not carry: all of it where there was room for none
                float given = ARM_SHARE * arms.size();
                for (int k = ka; k < n; k++) {
                    float u = Math.max(0f, Math.min(1f, (s[k] - s[ka]) / 200f));
                    q[k] *= 1f - given * smoothstep(u);
                }
                lobe(end, 1f);
                Reach main = reachOf(n, true, false, end + 1);
                if (main != null) out.add(main);
                out.addAll(arms);
            }

            /** The distributaries of a delta with its apex at vertex ka, each with {@link #ARM_SHARE} of the water: those that find a way to the sea. */
            private void distributaries(int end, int ka, float apexDist, List<Reach> out) {
                if (ka >= end - 1) return;
                FineGround fg = grid.fine;
                float qMain = q[end];
                // the bearing at the apex
                int k0 = Math.max(0, ka - 2), k1 = Math.min(end, ka + 2);
                float br = r[k1] - r[k0], bc = c[k1] - c[k0];
                float bl = (float) Math.hypot(br, bc);
                if (bl < 1e-6f) return;
                br /= bl;
                bc /= bl;
                int arms = hash01(Math.round(grid.ci * CL + r[ka]), wc(Math.round(grid.cj * CL + c[ka]), CL), 12) < 0.4f ? 1 : 2;
                for (int side = -1; side <= 1; side += 2) {
                    if (arms == 1 && side != (hash01(ka, end, 13) < 0.5f ? -1 : 1)) continue;
                    float ang = side * (float) Math.toRadians(26f + 16f * hash01(Math.round(r[ka] * 7), Math.round(c[ka] * 7), 14 + side));
                    float dr = br * (float) Math.cos(ang) - bc * (float) Math.sin(ang);
                    float dc = br * (float) Math.sin(ang) + bc * (float) Math.cos(ang);
                    Poly d = new Poly();
                    d.add(r[ka], c[ka], lv[ka], ARM_SHARE * qMain, false);
                    float rr = r[ka], cc = c[ka], step = 30f / SAMPLE_M;
                    boolean sea = false;
                    for (int t = 0; t < (int) (3f * apexDist / 30f) && !sea; t++) {
                        // bend gradually down the slope of the plain
                        float gi = fg.at((grid.fi * CL + rr + 0.1f) * LC, (grid.fj * CL + cc) * LC)
                                - fg.at((grid.fi * CL + rr - 0.1f) * LC, (grid.fj * CL + cc) * LC);
                        float gj = fg.at((grid.fi * CL + rr) * LC, (grid.fj * CL + cc + 0.1f) * LC)
                                - fg.at((grid.fi * CL + rr) * LC, (grid.fj * CL + cc - 0.1f) * LC);
                        float gl = (float) Math.hypot(gi, gj);
                        if (gl > 1e-4f) {
                            dr = 0.88f * dr - 0.12f * gi / gl;
                            dc = 0.88f * dc - 0.12f * gj / gl;
                            float dl = (float) Math.hypot(dr, dc);
                            dr /= dl;
                            dc /= dl;
                        }
                        rr += dr * step;
                        cc += dc * step;
                        d.add(rr, cc, 0f, ARM_SHARE * qMain, false);
                        if (d.room(d.n - 1) <= 0f || fg.at(d.ni(d.n - 1), d.nj(d.n - 1)) > lv[ka] + 2f) {
                            d = null;
                            break;
                        }
                        sea = WorldTerrain.riverHierarchy() ? d.openSea(d.n - 1) : fg.at(d.ni(d.n - 1), d.nj(d.n - 1)) < 0f;
                    }
                    if (d == null || !sea || d.n < 4) continue;
                    // its water falls evenly from the apex to the sea
                    int dm = d.n;
                    for (int k = 0; k < dm; k++) d.lv[k] = lv[ka] * (1f - k / (float) (dm - 1));
                    d.interiorStart = 0;
                    d.interiorEnd = dm - 1;
                    d.smooth(2);
                    int dEnd = d.n - 1;
                    d.lobe(dEnd, 0.6f);
                    Reach rc = d.reachOf(d.n, true, false, dEnd + 1);
                    if (rc != null) out.add(rc);
                }
            }

            /**
             * Runs the river on into the sea from its mouth at vertex {@code end} (dropping what
             * follows): straight on, wandering a little, about five widths times {@code size}
             * (250 m to 1.5 km), while the sea is shallow and the cell has room. Its water there is
             * the sea; the carver raises its banks into a lobe of land.
             */
            void lobe(int end, float size) {
                FineGround fg = grid.fine;
                n = end + 1;
                interiorEnd = Math.min(interiorEnd, n - 1);
                if (n < 2) return;
                float dr = r[end] - r[Math.max(0, end - 4)], dc = c[end] - c[Math.max(0, end - 4)];
                float len = (float) Math.hypot(dr, dc);
                if (len < 1e-6f) return;
                dr /= len;
                dc /= len;
                float widthM = HydroNetwork.width(q[end]);
                float length = size * Math.max(250f, Math.min(1500f, 5f * widthM));
                float step = 30f / SAMPLE_M;
                int steps = (int) (length / 30f);
                for (int t = 1; t <= steps; t++) {
                    float wob = 0.35f * meander.at(ExactPlaces.of(grid.ci * CL, r[n - 1]) * 3f, wf(ExactPlaces.of(grid.cj * CL, c[n - 1]), CL) * 3f);
                    float wr = dr - wob * dc, wc = dc + wob * dr;
                    float wl = (float) Math.hypot(wr, wc);
                    add(r[n - 1] + wr / wl * step, c[n - 1] + wc / wl * step, 0f, q[end] * (1f - 0.4f * t / steps), false);
                    if (room(n - 1) <= 0f || fg.at(ni(n - 1), nj(n - 1)) < -25f) {
                        n--;
                        return;
                    }
                }
            }

            /**
             * Relief version 7: a river's width follows what it carries and changes only
             * gradually down it. The share of its discharge's width that its banks and slope give
             * it (loose or cohesive banks, braiding, steepness), and of its depth, and how
             * braided it is, are each averaged along the river over about {@link #WIDTH_EASE}
             * channel widths either way, so no stretch pinches or bulges over a few dozen blocks
             * where the bank material or the slope changes; changes in what the river carries (a
             * tributary joining, an estuary opening out) stay where they are. The average comes
             * back to the share as laid at a crossing's corridor (its banks' share at the crossing,
             * which the cell beside lays alike) over the last {@link #WIDTH_EASE} widths before it.
             */
            private void steadyWidth(int m, float[] along, float[] baseH, float[] baseD, float[] hw, float[] dp, float[] bk,
                                     float[] braid) {
                float[] lh = new float[m], ld = new float[m];
                for (int k = 0; k < m; k++) {
                    lh[k] = (float) Math.log(Math.max(1e-3f, hw[k]) / Math.max(1e-3f, baseH[k]));
                    ld[k] = (float) Math.log(Math.max(1e-3f, dp[k]) / Math.max(1e-3f, baseD[k]));
                }
                // distance (m) to the nearest corridor vertex, and the corridors' own shares,
                // which the vertices near them come back to: between two corridors, a blend of
                // both by how far each lies (taking the nearer one's alone made the width step
                // where the two were equally far, half way along, wherever their shares differ)
                float[] toFix = new float[m], fh = new float[m], fd = new float[m], fb = new float[m];
                float[] upD = new float[m], upH = new float[m], upDp = new float[m], upB = new float[m];
                float last = Float.NaN, lastH = 0f, lastD = 0f, lastB = 0f;
                for (int k = 0; k < m; k++) {
                    if (fix[k]) {
                        last = along[k];
                        lastH = lh[k];
                        lastD = ld[k];
                        lastB = braid[k];
                    }
                    upD[k] = Float.isNaN(last) ? Float.MAX_VALUE : along[k] - last;
                    upH[k] = lastH;
                    upDp[k] = lastD;
                    upB[k] = lastB;
                }
                last = Float.NaN;
                for (int k = m - 1; k >= 0; k--) {
                    if (fix[k]) {
                        last = along[k];
                        lastH = lh[k];
                        lastD = ld[k];
                        lastB = braid[k];
                    }
                    float dn = Float.isNaN(last) ? Float.MAX_VALUE : last - along[k], du = upD[k];
                    toFix[k] = Math.min(du, dn);
                    if (dn == Float.MAX_VALUE || du == 0f) {
                        fh[k] = upH[k];
                        fd[k] = upDp[k];
                        fb[k] = upB[k];
                    } else if (du == Float.MAX_VALUE || dn == 0f) {
                        fh[k] = lastH;
                        fd[k] = lastD;
                        fb[k] = lastB;
                    } else {
                        float u = du / (du + dn);
                        fh[k] = upH[k] + (lastH - upH[k]) * u;
                        fd[k] = upDp[k] + (lastD - upDp[k]) * u;
                        fb[k] = upB[k] + (lastB - upB[k]) * u;
                    }
                }
                float[] sh = new float[m], sd = new float[m], sb = new float[m];
                int lo = 0, hi = 0;
                for (int k = 0; k < m; k++) {
                    float sig = Math.max(60f, WIDTH_EASE * 0.5f * 2f * baseH[k]);
                    float rad = 2f * sig;
                    while (along[k] - along[lo] > rad) lo++;
                    while (hi + 1 < m && along[hi + 1] - along[k] <= rad) hi++;
                    float ws = 0f, ah = 0f, ad = 0f, ab = 0f;
                    for (int u = lo; u <= hi; u++) {
                        if (fix[u]) continue;
                        float x = (along[u] - along[k]) / sig, e = (float) Math.exp(-0.5f * x * x);
                        ws += e;
                        ah += e * lh[u];
                        ad += e * ld[u];
                        ab += e * braid[u];
                    }
                    if (ws <= 0f) {
                        sh[k] = lh[k];
                        sd[k] = ld[k];
                        sb[k] = braid[k];
                        continue;
                    }
                    sh[k] = ah / ws;
                    sd[k] = ad / ws;
                    sb[k] = ab / ws;
                }
                for (int k = 0; k < m; k++) {
                    if (fix[k]) continue;
                    // (over about WIDTH_EASE widths as the river runs there)
                    float span = Math.max(300f, WIDTH_EASE * 2f * baseH[k] * (float) Math.exp(0.5f * (sh[k] + fh[k])));
                    float e = smoothstep(Math.max(0f, Math.min(1f, toFix[k] / span)));
                    hw[k] = baseH[k] * (float) Math.exp(fh[k] + (sh[k] - fh[k]) * e);
                    dp[k] = baseD[k] * (float) Math.exp(fd[k] + (sd[k] - fd[k]) * e);
                    braid[k] = fb[k] + (sb[k] - fb[k]) * e;
                    bk[k] = bankM(hw[k]);
                }
            }

            /**
             * Relief version 7: how much wider its banks make a river on the crossing's corridor
             * that fixed vertex k lies on: {@link #channelForm} at the crossing point on the cell's
             * edge (a function of where that is, so both cells size the corridor alike), held so
             * the channel stays well inside the corridor's reach limit.
             */
            private float corridorForm(int k) {
                int k0 = k, k1 = k;
                while (k0 > 0 && fix[k0 - 1]) k0--;
                while (k1 < n - 1 && fix[k1 + 1]) k1++;
                float best = Float.MAX_VALUE, er = r[k], ec = c[k];
                for (int u = k0; u <= k1; u++) {
                    float dt = r[u], db = CL - r[u], dl = c[u], dg = CL - c[u];
                    float d = Math.min(Math.min(dt, db), Math.min(dl, dg));
                    if (d >= best) continue;
                    best = d;
                    er = d == dt ? 0f : d == db ? CL : r[u];
                    ec = d == dt || d == db ? c[u] : d == dl ? 0f : CL;
                }
                float f = channelForm(grid.placeI(er), grid.placeJ(ec));
                float lim = (band(q[k]) - 0.5f) * SAMPLE_M - 20f;
                return Math.min(f, Math.max(1f, 0.7f * lim / Math.max(1e-3f, halfWidthM(q[k]))));
            }

            /**
             * The reach of vertices 0..m-1 with terrain version 3's hydraulic geometry, arc length,
             * curvature, braiding and room for bed detail.
             *
             * @param mouth   whether it ends in the sea (levels kept at or above sea level)
             * @param estuary whether the channel funnels out over its last kilometres
             * @param lobe    first vertex out in the sea (a delta lobe), or -1
             */
            /**
             * Relief version 7: the first m vertices of a very wide river's course (samples),
             * smoothed along it over half its width (a Gaussian), or null where it is nowhere
             * wider than {@link #WIDE_SMOOTH_W}. A channel hundreds of metres wide does not turn
             * within its own width: natural bends have radii of about two to three widths
             * (Leopold and Wolman 1960, Williams 1986), but a course laid down the pixels of the
             * ground and opened out only where its valley floor let it kept kinks a fraction of
             * its width long, each drawn as a round elbow, so the river read as a chain of
             * blobs. Each vertex moves at most a quarter of the width, so the channel stays
             * over the ground it was laid on; the corridor's vertices at the cell's edges and
             * the course's ends stay put (both cells lay the corridor alike), and the smoothing
             * eases in from {@link #WIDE_SMOOTH_W} to twice that.
             */
            private float[][] wideCourse(int m) {
                float[] w = new float[m];
                boolean any = false;
                for (int k = 0; k < m; k++) {
                    w[k] = 2f * halfWidthM(q[k]);
                    any |= w[k] > WIDE_SMOOTH_W;
                }
                if (!any || m < 5) return null;
                float[] s = new float[m];
                for (int k = 1; k < m; k++) s[k] = s[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]) * SAMPLE_M;
                float[] xr = Arrays.copyOf(r, m), xc = Arrays.copyOf(c, m);
                for (int k = 1; k < m - 1; k++) {
                    float f = smoothstep(clamp01((w[k] - WIDE_SMOOTH_W) / WIDE_SMOOTH_W));
                    if (fix[k] || f <= 0f) continue;
                    float sig = 0.5f * w[k], rad = 2f * sig, ws = 0f, ar = 0f, ac = 0f;
                    for (int u = k; u >= 0 && s[k] - s[u] <= rad; u--) {
                        float d = (s[k] - s[u]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        ws += e;
                        ar += e * r[u];
                        ac += e * c[u];
                    }
                    for (int u = k + 1; u < m && s[u] - s[k] <= rad; u++) {
                        float d = (s[u] - s[k]) / sig, e = (float) Math.exp(-0.5f * d * d);
                        ws += e;
                        ar += e * r[u];
                        ac += e * c[u];
                    }
                    float dr = ar / ws - r[k], dc = ac / ws - c[k];
                    float len = (float) Math.hypot(dr, dc) * SAMPLE_M, cap = 0.25f * w[k];
                    if (len > cap) {
                        dr *= cap / len;
                        dc *= cap / len;
                    }
                    xr[k] = r[k] + f * dr;
                    xc[k] = c[k] + f * dc;
                }
                return new float[][]{xr, xc};
            }

            /**
             * Relief version 7: a river comes down to the sea no deeper in the ground than one of
             * its size cuts ({@link #maxCut}: the power to cut down grows with discharge and slope,
             * E = K Q^m S^n), and falls the rest of the way over its cliff, as streams do on steep
             * coasts, whose valleys hang over the shore. Held to {@link #MOUTH_GRADE} whatever it
             * carried, a brook of 0.05 m^3/s down a steep coast lay in a canyon cut to sea level,
             * up to 148 m deep, with sheer walls round its head.
             *
             * @param run the levels before the fall to the sea
             */
            private void overCliff(int m, float[] oi, float[] oj, float[] ol, float[] run, float[] along, float[] detail) {
                for (int k = 0; k < m - 1; k++) {
                    ol[k] = Math.max(ol[k], run[k] - maxCut(q[k], 0.05f));
                    if (k > 0) ol[k] = Math.min(ol[k], ol[k - 1]);
                }
                // over the last stretch, where the ground may fall away between two vertices, the
                // water keeps to the ground, or it would stand in the air short of the sea
                for (int k = m - 2; k >= 0 && detail[k] > 0f && along[m - 1] - along[k] < 200f; k--) {
                    for (int e = 1; e < 8; e++) {
                        float t = e / 8f, g = Math.max(0f, grid.fine.at(oi[k] + t * (oi[k + 1] - oi[k]), oj[k] + t * (oj[k + 1] - oj[k])));
                        ol[k] = Math.min(ol[k], Math.max(ol[k + 1], (g - t * ol[k + 1]) / (1f - t)));
                    }
                }
            }

            Reach reachOf(int m, boolean mouth, boolean estuary, int lobe) {
                if (m < 2) return null;
                float[] oi = new float[m], oj = new float[m], ol = new float[m], hw = new float[m], dp = new float[m],
                        bk = new float[m], lim = new float[m], along = new float[m], curv = new float[m], braid = new float[m],
                        detail = new float[m];
                // (relief version 7) a very wide river's course turns no tighter than its channel
                // can: smoothed over about its width
                float[][] wide = fineDrainage() ? wideCourse(m) : null;
                float[] r = wide != null ? wide[0] : this.r, c = wide != null ? wide[1] : this.c;
                for (int k = 1; k < m; k++) along[k] = along[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]) * SAMPLE_M;
                // room for detail: none at the cell's edge, full 300 m in from it
                float lastFix = -Float.MAX_VALUE;
                for (int k = 0; k < m; k++) {
                    if (fix[k]) lastFix = along[k];
                    detail[k] = along[k] - lastFix;
                }
                lastFix = Float.MAX_VALUE;
                for (int k = m - 1; k >= 0; k--) {
                    if (fix[k]) lastFix = along[k];
                    detail[k] = smoothstep(Math.max(0f, Math.min(1f, Math.min(detail[k], lastFix - along[k]) / 300f)));
                }
                // curvature, smoothed over a few vertices
                float[] raw = new float[m];
                for (int k = 1; k + 1 < m; k++) {
                    float ai = r[k] - r[k - 1], aj = c[k] - c[k - 1], bi = r[k + 1] - r[k], bj = c[k + 1] - c[k];
                    float la = (float) Math.hypot(ai, aj), lb = (float) Math.hypot(bi, bj);
                    if (la < 1e-6f || lb < 1e-6f) continue;
                    float turn = (ai * bj - aj * bi) / (la * lb);
                    raw[k] = turn / (0.5f * (la + lb) * SAMPLE_M);
                }
                for (int k = 0; k < m; k++) {
                    float sum = 0f, wsum = 0f;
                    for (int d = -2; d <= 2; d++) {
                        int kk = k + d;
                        if (kk < 0 || kk >= m) continue;
                        float w = 3f - Math.abs(d);
                        sum += w * raw[kk];
                        wsum += w;
                    }
                    curv[k] = sum / wsum * detail[k];
                }
                boolean v4 = WorldTerrain.riverHierarchy();
                for (int k = 0; k < m; k++) {
                    oi[k] = (grid.fi * CL + r[k]) * LC;
                    oj[k] = (grid.fj * CL + c[k]) * LC;
                    // since terrain version 4 no river stands below the sea (over low ground on
                    // its way it is at sea level)
                    ol[k] = mouth || v4 ? Math.max(0f, lv[k]) : lv[k];
                    if (lobe >= 0 && k >= lobe) ol[k] = 0f;
                }
                // the levels before the fall to the sea, to judge how steep the river runs
                float[] olRun = ol.clone();
                if (v4 && mouth) {
                    // the water comes down smoothly to the sea over the last few widths, so the
                    // river meets the shore at sea level and needs no bank to hold it there
                    float endAlong = along[lobe >= 0 ? Math.min(lobe, m - 1) : m - 1];
                    for (int k = 0; k < m; k++) {
                        float span = Math.max(200f, 8f * halfWidthM(q[k]));
                        float u = (endAlong - along[k]) / span;
                        // (not on a crossing's corridor, which the cell beside carves at the crossing's level)
                        if (u < 1f) ol[k] = Math.min(ol[k], ol[k] - ol[k] * (1f - smoothstep(Math.max(0f, u))) * detail[k]);
                        // and no steeper than MOUTH_GRADE over the way there: a river held up
                        // behind a coastal rise cuts its valley down through it to the sea rather
                        // than falling to sea level over its last few widths (which made a fall
                        // with a dry trench below sea level beyond it)
                        // (a river graded to the sea is there already, knickzone and all)
                        float cap = Math.max(0f, (endAlong - along[k]) * MOUTH_GRADE);
                        if (ol[k] > cap && !graded) ol[k] -= (ol[k] - cap) * detail[k];
                    }
                    if (!graded && lobe < 0 && fineDrainage()) overCliff(m, oi, oj, ol, olRun, along, detail);
                }
                // (relief version 7) the width and depth each vertex would take from its banks and
                // slope, as a share of what its discharge gives, eased along the river below
                boolean steady = fineDrainage();
                float[] baseH = steady ? new float[m] : null, baseD = steady ? new float[m] : null;
                boolean behind = estuary && laterMouth(grid.ci, grid.cj, q[m - 1]);
                float[] open = estuary ? openings(q, along, detail, m, behind) : null;
                for (int k = 0; k < m; k++) {
                    float h = halfWidthM(q[k]);
                    float d = HydroNetwork.depth(q[k]);
                    if (steady) {
                        baseH[k] = h;
                        baseD[k] = d;
                    }
                    if (estuary && !behind) h *= open[k];
                    // braided where the river is steep for its size (Leopold and Wolman), in stretches
                    int k0 = k, k1 = k;
                    while (k0 > 0 && along[k] - along[k0] < 250f) k0--;
                    while (k1 < m - 1 && along[k1] - along[k] < 250f) k1++;
                    float slope = along[k1] > along[k0] ? Math.max(0f, olRun[k0] - olRun[k1]) / (along[k1] - along[k0]) : 0f;
                    float critical = 0.0125f * (float) Math.pow(Math.max(q[k], 1f), -0.44);
                    // the banks (relief version 4): loose sand and gravel let a river spread wide and
                    // shallow and braid at gentler slopes; cohesive, vegetated banks hold it narrow and deep
                    float form = 1f;
                    if (v4 && com.github.xandergos.terraindiffusionmc.world.WorldRelief.channels()) {
                        if (steady) {
                            // (relief version 7) the banks' share everywhere; on a crossing's
                            // corridor the share at the crossing itself, which the cell beside takes alike
                            // (asked for where the course was drawn, also where a wide mouth's is eased)
                            form = fix[k] ? corridorForm(k) : channelForm(grid.placeI(this.r[k]), grid.placeJ(this.c[k]));
                        } else {
                            form = 1f + (channelForm(grid.placeI(this.r[k]), grid.placeJ(this.c[k])) - 1f) * detail[k];   // as sized at a crossing's corridor
                        }
                        critical /= (float) Math.pow(form, 0.8);
                    }
                    float zone = smoothstep(Math.max(0f, Math.min(1f,
                            (valueNoise(Math.round((grid.ci * CL + r[k]) / 4f), wc(Math.round((grid.cj * CL + c[k]) / 4f), CL / 4)) + 0.1f) / 0.5f)));
                    float bd = smoothstep(Math.max(0f, Math.min(1f, (slope / critical - 1.5f) / 2.5f)))
                            * smoothstep(Math.max(0f, Math.min(1f, (q[k] - 15f) / 30f)))
                            * (1f - smoothstep(Math.max(0f, Math.min(1f, (slope - 0.02f) / 0.02f))))
                            * zone * detail[k];
                    if (lobe >= 0 && k >= lobe) bd = 0f;
                    if (inlandFan > 0f) {
                        float fan = Math.max(800f, 25f * halfWidthM(q[k]));
                        float u = 1f - (along[m - 1] - along[k]) / fan;
                        if (u > 0f) bd = Math.max(bd, inlandFan * smoothstep(Math.min(1f, u)) * detail[k]);
                    }
                    if (v4 && joins >= 0) {
                        // (terrain version 4) a tributary runs into its river in one channel: no
                        // braids over its last 250 m, where its fall takes in the step down to the
                        // river's level, fading in over the 250 m above
                        bd *= smoothstep(Math.max(0f, Math.min(1f, (along[m - 1] - along[k] - 250f) / 250f)));
                    }
                    braid[k] = bd;
                    h *= 1f + 1.5f * bd;
                    d *= 1f - 0.5f * bd;
                    if (form != 1f) {
                        // the same water in a wider bed runs shallower (a little slower, so not quite
                        // the same cross-section); steep mountain streams run shallow and quick
                        h *= form;
                        d /= (float) Math.pow(form, 0.8);
                        // (not on a corridor under relief version 7: its slope is this cell's own)
                        float steep = steady && fix[k] ? 0f : smoothstep(Math.max(0f, Math.min(1f, (slope - 0.008f) / 0.04f)));
                        h *= 1f - 0.15f * steep;
                        d *= 1f - 0.3f * steep;
                    }
                    if (lobe >= 0 && k >= lobe) {
                        float t = (k - lobe + 1f) / Math.max(1f, m - lobe);
                        h *= 1f - 0.4f * t;
                    }
                    hw[k] = h;
                    dp[k] = d;
                    bk[k] = bankM(h);
                    float edge = Math.min(Math.min(r[k], CL - r[k]), Math.min(c[k], CL - c[k])) * SAMPLE_M;
                    lim[k] = fix[k] ? (band(q[k]) - 0.5f) * SAMPLE_M - 20f : Math.max(0f, edge - 10f);
                }
                if (steady) steadyWidth(m, along, baseH, baseD, hw, dp, bk, braid);
                if (behind) for (int k = 0; k < m; k++) bk[k] = bankM(hw[k] *= open[k]);
                if (com.github.xandergos.terraindiffusionmc.world.WorldRelief.valleys() && grid.fine != null) {
                    // relief version 6: where a river still runs well below the ground beside it (a
                    // water gap, a gorge through a spur), its banks reach out as far as the cut is
                    // deep, so its sides slope back as a valley's do rather than stand as the walls
                    // of a slot; held over a few vertices each way so the valley's width changes gently
                    float[] want = new float[m];
                    for (int k = 0; k < m; k++) {
                        float cut = groundUnder(k) - ol[k];
                        want[k] = cut > 15f ? Math.min(VALLEY_BANK_MAX_M, (cut - 10f) / 0.7f) : 0f;
                    }
                    for (int k = 0; k < m; k++) {
                        float w = 0f;
                        for (int d = -3; d <= 3; d++) {
                            int kk = k + d;
                            if (kk >= 0 && kk < m) w = Math.max(w, want[kk] * (1f - 0.12f * Math.abs(d)));
                        }
                        bk[k] = Math.max(bk[k], w);
                    }
                }
                float[] floor = null;
                if (graded && grid.fine != null) {
                    // a river graded to the sea has cut down below the ground it was laid on, and
                    // its bends, sweeping to and fro, plane a valley floor wider than the channel
                    // (an incised river's floodplain, its meander belt) before its valley's sides
                    // rise: the floor reaches beyond each bank about one and a half widths, or as far
                    // as the bends swing from the belt's middle (the course's mean over a
                    // wavelength) if that is further, as far as the river is cut in, and the banks
                    // reach on past it
                    floor = new float[m];
                    float[] want = new float[m], dev = new float[m];
                    for (int k = 0; k < m; k++) {
                        float half = 0.5f * PLAN_WAVE * 2f * hw[k], mr = 0f, mc = 0f;
                        int nn = 0;
                        for (int u = k; u >= 0 && along[k] - along[u] <= half; u--, nn++) {
                            mr += r[u];
                            mc += c[u];
                        }
                        for (int u = k + 1; u < m && along[u] - along[k] <= half; u++, nn++) {
                            mr += r[u];
                            mc += c[u];
                        }
                        dev[k] = (float) Math.hypot(r[k] - mr / nn, c[k] - mc / nn) * SAMPLE_M;
                    }
                    for (int k = 0; k < m; k++) {
                        float half = 0.5f * PLAN_WAVE * 2f * hw[k], belt = 0f;
                        for (int u = k; u >= 0 && along[k] - along[u] <= half; u--) belt = Math.max(belt, dev[u]);
                        for (int u = k + 1; u < m && along[u] - along[k] <= half; u++) belt = Math.max(belt, dev[u]);
                        float cut = groundUnder(k) - ol[k];
                        want[k] = Math.max(3f * hw[k], belt) * smoothstep(clamp01((cut - 2f) / 8f)) * detail[k];
                    }
                    for (int k = 0; k < m; k++) {
                        for (int d = -3; d <= 3; d++) {
                            int kk = k + d;
                            if (kk >= 0 && kk < m) floor[k] = Math.max(floor[k], want[kk] * (1f - 0.12f * Math.abs(d)));
                        }
                        bk[k] += floor[k];
                    }
                }
                Reach made = new Reach(oi, oj, ol, hw, dp, bk, lim, mouth, along, curv, braid, detail);
                made.floor = floor;
                made.discharge = Arrays.copyOf(q, m);
                return made;
            }

            Reach toReach() {
                // ends where it reaches the sea
                int end = n - 1;
                boolean mouth = false;
                for (int k = 0; k < n; k++) {
                    if (grid.ground(r[k], c[k]) < 0f) {
                        end = k;
                        mouth = true;
                        break;
                    }
                }
                if (end < 1) return null;
                int m = end + 1;
                float[] oi = new float[m], oj = new float[m], ol = new float[m], hw = new float[m], dp = new float[m],
                        bk = new float[m], lim = new float[m];
                float[] s = new float[m];
                for (int k = 1; k < m; k++) s[k] = s[k - 1] + (float) Math.hypot(r[k] - r[k - 1], c[k] - c[k - 1]) * SAMPLE_M;
                for (int k = 0; k < m; k++) {
                    oi[k] = (grid.fi * CL + r[k]) * LC;
                    oj[k] = (grid.fj * CL + c[k]) * LC;
                    ol[k] = mouth ? Math.max(0f, lv[k]) : lv[k];
                    float h = halfWidthM(q[k]);
                    if (mouth) {
                        // estuary: the channel funnels out over its last kilometres
                        float e = Math.max(1000f, 8f * 2f * h);
                        float u = Math.max(0f, 1f - (s[m - 1] - s[k]) / e);
                        h *= 1f + 2f * u * u;
                    }
                    hw[k] = h;
                    dp[k] = HydroNetwork.depth(q[k]);
                    bk[k] = bankM(h);
                    float edge = Math.min(Math.min(r[k], CL - r[k]), Math.min(c[k], CL - c[k])) * SAMPLE_M;
                    if (fix[k]) {
                        // corridor: the same on both sides of the crossing
                        lim[k] = (band(q[k]) - 0.5f) * SAMPLE_M - 20f;
                    } else {
                        lim[k] = Math.max(0f, edge - 10f);
                    }
                }
                return new Reach(oi, oj, ol, hw, dp, bk, lim, mouth);
            }
        }
    }

    /**
     * Terrain version 4: where a course runs into standing water, for the tributaries that join
     * it: its vertices (local sample coordinates) and levels as laid on the ground, the water each
     * vertex meets (see {@code Poly.splitAtWater}), the stretches cut out between running into a
     * body of water and out of it again ({from, to, body}), and the body it ends in.
     */
    private static final class WaterCut {
        final int n;
        final float[] r, c, lv, wi, wj;
        final int[] body;
        final boolean[] wet;
        final List<int[]> drops = new ArrayList<>();
        int endBody, endFrom = -1;

        WaterCut(int n, float[] r, float[] c, float[] lv, int[] body, float[] wi, float[] wj, boolean[] wet) {
            this.n = n;
            this.r = Arrays.copyOf(r, n);
            this.c = Arrays.copyOf(c, n);
            this.lv = Arrays.copyOf(lv, n);
            this.body = body;
            this.wi = wi;
            this.wj = wj;
            this.wet = wet;
        }

        /** Whether the course runs into body b of the cell's water. */
        boolean meets(int b) {
            if (endBody == b) return true;
            for (int[] d : drops) if (d[2] == b) return true;
            return false;
        }
    }

    private static final class Branch {
        final int start;
        final float q;
        final float startLevel;
        final Crossing entry;
        int[] path;

        Branch(int start, float q, float startLevel, Crossing entry) {
            this.start = start;
            this.q = q;
            this.startLevel = startLevel;
            this.entry = entry;
        }
    }

    // ------------------------------------------------------------------
    // Small helpers
    // ------------------------------------------------------------------

    private static String b2s(boolean entry) {
        return entry ? "entry" : "lake";
    }

    static float smoothstep(float x) {
        return x * x * (3f - 2f * x);
    }

    /** Bessel function J0 (its series; for the turns of a meander, under 1.5). */
    static double besselJ0(double x) {
        double q = 0.25 * x * x, term = 1, sum = 1;
        for (int k = 1; k < 10; k++) {
            term *= -q / (k * (double) k);
            sum += term;
        }
        return sum;
    }

    static float clamp01(float x) {
        return Math.max(0f, Math.min(1f, x));
    }

    /** Index of the entry of u0 (increasing) nearest to t. */
    static int nearestIndex(double[] u0, double t) {
        int a = MeanderModel.seg(u0, t);
        return a + 1 < u0.length && u0[a + 1] - t < t - u0[a] ? a + 1 : a;
    }

    public static float smoothstepPublic(float x) {
        return smoothstep(x);
    }

    private static long sortable(float f) {
        int bits = Float.floatToIntBits(f);
        bits ^= (bits >> 31) & 0x7fffffff;
        return bits;
    }

    /** Smooth value noise in [-1, 1] over global sample coordinates, about four samples across. */
    /**
     * How much wider (and, for the same water, shallower) than usual a river runs at native pixel
     * (i, j), from its banks: about 0.6 (cohesive clay and silt held by roots: narrow and deep) to
     * 2.2 (sand, gravel or bare dry or frozen ground: wide and shallow, braiding readily). From the
     * rock it drains (averaged over a kilometre so contacts do not jump), the cell's climate
     * (bilinear between cells, so a river crossing a cell edge keeps its width): aridity and frost
     * leave the banks bare, a wet mild climate grows them over, and a slow regional variation.
     */
    private float channelForm(double i, double j) {
        float s = 0f;
        for (int a = 0; a < 5; a++) {
            float di = a == 1 ? -20f : a == 2 ? 20f : 0f, dj = a == 3 ? -20f : a == 4 ? 20f : 0f;
            var prov = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.province(ExactPlaces.of(ExactPlaces.of(j + dj) * RES), ExactPlaces.of(ExactPlaces.of(i + di) * RES));
            s += switch (prov) {
                case SANDSTONE -> 0.3f;        // sand
                case GRANITE -> 0.15f;         // grus and coarse gravel
                case VOLCANIC -> 0.1f;         // ash and cinder
                case LIMESTONE -> -0.15f;      // little load, firm banks
                case SOFT_SEDIMENT -> -0.25f;  // clay and silt
                default -> 0f;
            } / 5f;
        }
        double u = ExactPlaces.of(i / HydroNetwork.CELL - 0.5), v = ExactPlaces.of(j / HydroNetwork.CELL - 0.5);
        int i0 = (int) Math.floor(u), j0 = (int) Math.floor(v);
        float fu = (float) (u - i0), fv = (float) (v - j0), t = 0f, p = 0f;
        for (int a = 0; a < 2; a++) {
            for (int b = 0; b < 2; b++) {
                HydroNetwork.Cell c = hydro.cell(i0 + a, j0 + b);
                float w = (a == 0 ? 1f - fu : fu) * (b == 0 ? 1f - fv : fv);
                t += w * c.temperature();
                p += w * c.precipitation();
            }
        }
        float phi = HydroNetwork.pet(t) / Math.max(p, 1f);
        s += 0.35f * smoothstep(Math.max(0f, Math.min(1f, (phi - 1f) / 2f)));          // dry: sparse riparian cover
        s += 0.35f * smoothstep(Math.max(0f, Math.min(1f, (2f - t) / 6f)));            // frost and glacial outwash
        s -= 0.3f * smoothstep(Math.max(0f, Math.min(1f, (p - 700f) / 900f)))
                * smoothstep(Math.max(0f, Math.min(1f, (t - 2f) / 6f)));               // wet and mild: rooted banks
        s += 0.18f * meander.at(ExactPlaces.of(i / 400.0) + 311.7f, ExactPlaces.of(wf(j, HydroNetwork.CELL) / 400.0) - 97.3f);           // reach to reach (12 km)
        return (float) Math.exp(Math.max(-0.5f, Math.min(0.8f, s)));
    }

    /**
     * A column in units of {@code perCell} per coarse cell moved into a planet's canonical range (unchanged in every
     * other world): the hashes and noises of the river courses repeat with the planet, so a river is drawn the same
     * by the cells on both sides of the seam.
     */
    private static int wc(int j, int perCell) {
        return com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()
                ? com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(j, com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_CELLS * perCell)
                : j;
    }

    /** {@link #wc} for a fractional column. */
    private static double wf(double j, int perCell) {
        return com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()
                ? ExactPlaces.of(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(j, (double) com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_CELLS * perCell))
                : j;
    }

    private float valueNoise(int i, int j) {
        float x = i / 4f, y = j / 4f;
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = smoothstep(x - x0), fy = smoothstep(y - y0);
        float a = hash01(x0, y0, 3), b = hash01(x0 + 1, y0, 3), c = hash01(x0, y0 + 1, 3), d = hash01(x0 + 1, y0 + 1, 3);
        return (a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy) * 2f - 1f;
    }

    private float hash01(int a, int b, int salt) {
        long h = seed ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0xC2B2AE3D27D4EB4FL) ^ (salt * 0x165667B19E3779F9L) ^ 0x7A3F1L;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        h ^= h >>> 31;
        return (h >>> 40) / (float) (1L << 24);
    }
}
