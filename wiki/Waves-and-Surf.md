# Waves and Surf

The sea's waves come from the weather: the wind over the water makes them, distant storms send their swell, and at the
shore they slow, stand up, break and run up the sand. The water blocks stay where they are. The open sea's waves are drawn
by the patched Photon (see [[Shaders and Photon]]); the surf is drawn by the mod itself and also shows without a shader
pack.

On this page:

- [The open sea](#the-open-sea)
- [Swell from distant storms](#swell-from-distant-storms)
- [How waves come in](#how-waves-come-in)
- [Breakers](#breakers)
- [On the beach and on rocks](#on-the-beach-and-on-rocks)
- [The sound of a breaker](#the-sound-of-a-breaker)
- [What the surf does to you](#what-the-surf-does-to-you)
- [How it is drawn](#how-it-is-drawn)
- [Settings](#settings)
- [Known limits](#known-limits)
- [Sources](#sources)

## The open sea

The server's weather gives the wind sea at every place from the wind, the open water it has blown over (the fetch) and the
depth. The client keeps a memory of it: a sea grows with the hours the wind blows, turns after the wind slowly, and
becomes swell when the wind drops or turns away. Waves run where the wind drives them.

**Whitecaps.** Waves of every size break, not only the longest: most of the work is done by those that run at about
0.6 of the longest waves' speed, a third as long (Gemmrich, Banner and Garrett 2008). So each octave or two of lengths breaks by
itself, where a group of its waves is high and the longer waves press it together, and the caps range from a hand's breadth on a
ripple to a front of tens of metres. The foam stands along the crest, thick at its front; the wave runs on and leaves it
behind, lace first, then threads. They cover the share of the sea measured at sea for the wind (Monahan and O'Muircheartaigh
1980): 0.6 % in a fresh breeze, 4 % at 15 m/s, and less where the waves are still young or have little open water behind them
(Zhao and Toba 2001). From about 7 m/s on some of the foam gathers in lines along the wind, as rolling currents under
the surface do it (Langmuir circulation; Leibovich 1983), most of all in gales.

**Hills of water.** Outside the surf the sea's surface is flat in the game. With the patched Photon every point of it asks where your line of
sight meets the waves above it, so that crests hide the troughs behind them and you see more of the slopes that face you. A
crest higher than your eye cannot be shown that way: with your eyes just over the water the hills are lower than they are. From
60 blocks above the sea on they fade out, from 110 there are none: seen from up there no crest hides anything.

**All sizes at once, none of them twice.** A real sea has no wave trains and no pattern: it is the sum of countless waves of
every length and direction. Here each octave or two of lengths, from 870 m down to 2 cm, is the sum of some thousand waves of
random phase, each at its own speed, worked out anew for every frame as a small picture. The shader lays the picture over the
water in triangles whose corners show it from random places, turned and mirrored (Heitz and Neyret 2018), so that no picture
is seen twice and none has an edge; the triangles run on at the speed at which groups of waves travel. A check in the source code
(`SeaPatternCheck`) looks for anything that comes back over 4096 blocks and thirty minutes, near the origin and 1.8
million blocks from it. The strongest likeness of two places it finds is 5.6 standard deviations of what chance gives; in truly random
seas with the same waves it is 5.3. (The sum of 48 wave trains per pixel that the mod drew before reached 35 to 330 in windows of 512 blocks and more.)

**How high each size is.** The waves that carry the sea's energy follow the JONSWAP spectrum for the height and period the
weather gives. From about three times the peak's wavenumber down to the capillaries the waves are in balance with the
wind of the moment, gusts included (Elfouhaily and others 1997), so ripples and cat's-paws come and go within seconds, and below
1 to 2 m/s the water is glassy. Together their slopes are those Cox and Munk measured in the sun's glitter (1954).
Short waves ride on the longer ones, which carry them to and fro, closer together on the crests and wider apart in the
troughs.

**From near and far.** A wave has the same height whoever looks at it. What a pixel cannot show any more, first the waves
that run towards you and away, later those across your view, becomes roughness: it widens the sun's glitter, and
because you see the slopes that face you and not those behind them, the far sea mirrors the sky well above the horizon and is darker than
the sky it meets.

**Light on the bed.** With Photon's *Water Caustics* on, the net of light on the bed comes from the waves above it. A wave
bends the sun's rays towards its crest, and they meet `4 / (a k^2)` below it (`a` its height above the mean, `k` its
wavenumber): ripples of a few centimetres focus within a hand's breadth, waves of a metre some metres down. Each spot of the bed asks where its rays
came from, for the depth the water really has there; waves that have met and parted again above the bed only blur the net,
and it is never sharper than the sun's disc allows (0.53 degrees, 9 mm of blur for each metre of water). The light is only moved about: a
bright line has its dark field beside it, and the bed as a whole is as bright as without.

**Waves on a current.** On a river or in a river's mouth the wind's ripples ride on the water. Running with it they are
longer and lower; against it shorter and steeper, by the conservation of wave action (`c = c0 (1 + sqrt(1 + 4 U / c0)) / 2`,
Longuet-Higgins and Stewart 1961), and those slower than four times the current cannot come up it at all. Where a river at
the sea's height runs out into it, as the arms of a delta do, its look goes over into the sea's within its last twelve blocks.

**Behind land.** The weather's cells are 64 blocks wide, wider than many an inlet. Around you (256 × 256 blocks) the mod
therefore looks from every 4 blocks of water over 11 directions what land stands in the waves' way: a cove or an inlet gets
only the share of the sea's waves that finds in, and the ripples the wind raises there itself over a short fetch. Such short
waves hardly break: the cover of whitecaps goes with `(u*² / (ν ωp))^1.09` (Zhao and Toba 2001).

## Swell from distant storms

Two things bring long waves on days without wind:

- the **storms of the region**, within about 300 km: from 16 directions the sea is followed upwind over open water and the
  energy the simulated winds put into it adds up;
- **storms beyond it**, 1500 to 6000 km away. One is born about every two days. Its waves arrive sorted by their period:
  the longest first, low, some days after the storm; then higher and shorter ones until it has passed (Barber and Ursell
  1948; Snodgrass and others 1966). All players of a world see the same.

Swell only comes over open water. A sea with land all round has none, and behind an island or a headland there is little:
the waves' directions spread about 15°, so the lee fills in again further off.

## How waves come in

Near a shore the mod follows the waves over the sea floor around you (256 × 256 blocks, worked out anew when you have moved
some way or the sea has changed):

- **Depth.** The ground as generated, but no deeper than the profile a sandy shore takes on, `h = A d^(2/3)` at the
  distance d from the shore line (Bruun 1954; Dean 1977). Where the ground really falls off, as under a cliff, that limit
  lifts. A varies along the shore, as bars and rips make it, so a wave breaks here before it breaks beside.
- **Refraction.** Waves slow in shallow water. The travel time of the crests solves the eikonal equation
  `|grad T| = 1 / c(h)` (fast sweeping method, Zhao 2005): crests turn towards the shore and bend round headlands. Before
  they get to the part of the sea that is worked out they have run over a bottom that falls off from the shore already: they
  come in over its border turned by Snell's law, `sin a / c = sin a0 / c0`. Waves that run along a coast therefore still
  turn in, and break from one end of the beach to the other.
- **One shore for each place.** Where two shores face each other the waves of each run out to the middle between them, the
  ridge of the distance to the shore (Blum 1967), so that no two sheets lie in the same water. Water narrower than about 40
  blocks, and water that hardly any wave gets to (under about 0.15 m), has no surf: it keeps the sea's own look, and that
  of the wind on the water there. Rocks of fewer than 40 blocks do not hold the waves up.
- **Height.** Where their paths come together the waves are higher (headlands), where they part lower (bays); they grow as
  they slow, `H = H0 Ks Kr`. Land in the way takes the part of the waves that comes from there.
- **Short crests.** Waves of a spread of directions add up to crests that end: high in one place, running out in another,
  bent, each wave otherwise than the one before. How long they are follows from the period and the spread; the higher parts
  break first and further out, and the break runs from there to both sides.
- **Sets.** Heights follow each other in groups: a Markov chain with the correlation measured in swell and wind sea (Kimura
  1980; Goda 2010). Between the sets it is quieter.

## Breakers

A wave breaks where it is about 0.8 of the depth. How it breaks follows from the **Iribarren number**, the slope of the
bottom over the square root of the wave's steepness (Battjes 1974). The slope is the ground's own, from the shore to
beyond the breakers, together with that of the smooth profile the waves feel: a flat beach spills, a steep one or a long swell plunges. On a very
flat shore (under about 1 in 40) the waves break a hundred blocks out and roll in from there as rows of white water, several
behind one another, each about half as high as the water is deep.

| | Iribarren number | Where | What you see |
|---|---|---|---|
| Spilling | under 0.3 to 0.4 | flat beaches, short wind waves | white water starts at the crest and slides down the face |
| Plunging | up to 2 | steeper beaches, long swell | the face stands up, the crest throws a lip that comes down ahead of the wave and closes a tube |
| Surging | over 2 | very steep shores, rocks | the wave does not break but runs up |

The plunging wave's shape is a simulation: the full, nonlinear flow of a wave that shoals and overturns
(`tools/surf/breaking_wave.py`, a boundary-element method after Longuet-Higgins and Cokelet 1976, Vinje and Brevig 1981
and Grilli and others 1997), stored at 19 moments from the first steepening to the lip's touch-down. Each wave breaks at
another place on every path, so the break runs along the crest. It spreads sideways, too, about as fast as the wave runs,
where the wave is near its breaking (from seven tenths of that height on): no crest stands for long beside white water. A
spilling wave whitens slowly, from a little at the crest to its foot over some seconds; a thrown lip turns the front white
where it lands.

**Wind on the breakers.** The wind that is felt at the shore, behind hills and round headlands, measured by the wave's own
speed, changes how the wave ends. Its pressure acts on the wave's back or its face for the seconds in which it stands on the edge:

- **Off the land** it holds the face up. The wave runs on into shallower water, rather plunges, and throws its lip a little
  further over a larger tube; the thin edge of the lip tears off and blows back over the crest as a plume of spray.
- **Onto the land** it pushes the crest over. The wave breaks earlier, further out in deeper water, and more often spills;
  its face is rough with the wind's own short waves and the lip falls closer to it.
- **No wind** changes nothing.

In the laboratory the zone of breaking waves was up to twice as wide in the strongest wind onto the land as in one off it,
while the breakers' height stayed nearly the same, and the wind changed most what stood between two kinds of breaking
(Douglass and Weggel 1988; Douglass 1990; King and Baker 1996). So the depth at breaking changes here by a factor of up to
1.4 to either side and the Iribarren number by the same; the height only as the shoaling to the new place makes it. In a
wave basin the shape of the tube answered to winds of about 0.7 of the wave's speed and more, larger with the wind off the
land, smaller and narrower with a wind onto it (Feddersen and others 2023); there the effect here is a third of its largest.
For a wave of 1.5 m that is a wind of 4 m/s; a breeze does little.

After the lip has come down the wave goes on as a **bore**, a heap of tumbling foam that sinks within one and a half to two
seconds to about 0.4 of the depth (Dally and others 1985) and thins out towards its ragged lower edge. The heap
is made of clods from two steps wide down to a hand, which break its outline and lie in each other's shade, with dark hollows
between them whichever way the sun stands. The smaller ones near the player tumble from the top down the front and are drawn
one by one. Its lower edge is torn, here ahead, there behind. What flies off it is of every size, from rags of water a hand long to drops so fine
that they are only a haze. Its froth travels with it as one body; the foam it leaves lies on the water behind it: a white sheet at first, then torn lace round growing holes,
then threads. Most of it is gone after some three seconds, the rest after some thirteen, so that the next wave still finds
part of it; high waves stir bubbles deeper, and their foam lasts up to twice as long. The water under it stays full of
bubbles, pale and green. In the shade white water is grey, not blue: the sun's light goes through the froth and from one
heap to the next.
Its front is steep; its back runs out long and low, over about nine times its height, and along its crest it swells and sinks by
up to a third within some metres (both numbers are our choice).

Old foam goes with the water it lies on. A wave carries the water forward by its volume over the depth (the solitary wave of
Munk 1949), and once it has broken, up to a few blocks further. Until the next wave all of it runs back, faster and
faster: the foam slides seaward and is drawn out into streaks, then goes up the new wave's face in thin threads. In the last
metre of water each wave stirs up sand, in clouds that drift and thin out again; between them the ground shows.

## On the beach and on rocks

- **Foam on the sand.** Dense behind the front, it breaks up into soft patches as it gets older. They slide up and back
  with the water, which draws them out into streaks. The thin sheet of water that carries them mirrors the sky. The foam that the
  last waves left on the sea goes up the sand with the water too, here further, there less far (about a third of the way before
  it has thinned out to a third; chosen by us), so that it does not end in a line where the sea does.
- **Swash.** The front of each wave runs up the sand and back like something thrown up a slope (Shen and Meyer 1963), to
  the run-up height of Stockdon and others (2006). It ends in a thin line of white froth, drawn out into rounded tongues some
  blocks wide with smaller ones on them, and every wave's line is another one: broad and broken while the water runs up, a
  thread when it comes to rest. Running back, the water leaves its edge last: it thins out into a wedge, and before it lies the wet sand, dark, and
  shining only where the water has just left it. A new wave that comes up through what still runs back of the last one is seen
  in it as a white front. The water lies on the blocks themselves,
  on their tops and on the sides of the steps it gets over: at each step it waits until it stands high enough, then runs on; a
  step too high for it ends it. The run starts when the foot of the white front reaches the shore line, some tenths of a second before
  the crest; where the shore begins with a step the white water rises against it first, level with its top just as it runs over, and
  only then does water lie on the step, thin at first. As far as a middling wave comes the sand stays wet from one wave to the next.
  Between two waves the water still laps over the lowest sand: breaking waves hold the sea at the shore a little higher than
  it is outside (the set-up). There sea and film are one surface, so that no edge of a block shows along the line.
- **Grass on a flat shore** brakes the water, by Manning's friction with a roughness of 0.046 (Bretschneider 1980, measured
  over a grassy knoll) against 0.020 for sand; plants that stand on the ground brake it more (0.1, chosen by us). What
  would run 20 blocks up bare sand comes 7 blocks over grass and 2 through plants, for waves of a metre and more.
- **Rocks and walls.** Where the shore stands up from the water the wave stands up against it. The water climbs the rock,
  here half the wave's height and there twice as high, but no higher than the rock itself, and drains back down it in white streaks; what is
  torn off flies up as spray, up to 2.6 times the wave's height. Foam lies along the whole foot, and each wave stirs it up
  again. The rock stays wet and dark, the upper part for about a quarter of a minute. A part of the wave runs back out and meets the next.

## The sound of a breaker

What you hear comes from the waves you see, at the place where the lip comes down, and goes along the crest with it as the
wave peels, to the left or to the right. Up to three breaking sections are heard at once, the ones that are loudest at your
ear; each is a roar and a hiss that rise and fall with the wave, and short sounds on top.

| Stage | What you hear | How it is set |
|---|---|---|
| The lip is thrown | a tearing hiss | from the moment it hangs over until it lands |
| It lands and shuts the air in | a thump | the lowest note of the plume of air and bubbles beaten under, 33 Hz for a wave of 1 m, 17 Hz for one of 2 m, with the two notes above it |
| The air breaks up | the roar | its power grows as the wave's height to the power of 2.6: 18 dB from 0.4 m to 2 m |
| The foam dies | a fizz | longer after high waves |
| A long piece of a tube shuts beside an open one | the spit: air and spray out of the open end | only tubes of more than about 0.4 m radius |
| A spilling wave | only a rushing hiss, no thump and no spit | |
| A wave against rock | the clap of the shut-in air, the sheet of water going up, drops falling back, the water draining | |

**Inside a tube**, between the face and the lip, what comes from outside gets duller and quieter the more of the sky the
water shuts out. The wave's own roar is all round you, and the air in the tube rings like a pipe of its radius (168 Hz for
0.6 m, higher in a smaller one). It ends at once when the tube shuts.

The sound falls with the distance as it does in open air, the hiss a little faster than the roar (ISO 9613-1). A dune, a wall or
a hill between you and the wave holds the hiss back twice as much as the roar, so behind the dunes only the low rumble is
left. In small surf there is no more than a slap and a short hiss. With your head in a wave you hear it as from under water. Shores further off than the surf is drawn
keep their simpler sound, a roar for each wave, with the sea's distant rumble and the wash on the sand. All of
it obeys the setting **Surf** under the ambient sounds (see [[HUD Settings and Maps]]). All samples are made by the mod's own script
(`scripts/generate_ambient_sounds.py`); nothing is recorded.

### The water's edge

Within about 16 blocks of the edge of the water you also hear the thin sheet that runs up the shore and back, from where the
drawn edge is at that moment, on your left and on your right apart. It is much softer than the breaking wave and is lost under
high surf.

| The edge | What you hear |
|---|---|
| Runs up | a soft hiss, as loud as the edge is fast, and small laps |
| Turns | almost nothing |
| Drains back | trickling: single bubbles of 1 to 3 mm, each with the note of its size (3.3 kHz for a radius of 1 mm, Minnaert 1933) |

On sand the sheet fizzes as it sinks in; gravel rattles on the way back; at rock, quays and walls the water slaps and gurgles
in the joints; ice and snow muffle it. When each lap, bubble and stone comes, and which, is drawn by chance.

Still water has its edge too: lakes, ponds, harbours and the side of a boat, with waves of a few centimetres. How high they are
follows from the wind and the free water it blows over from there (the effective fetch of Saville 1954), so the shore the wind
blows on laps and the one in its lee is still. In a dead calm there is no sound. At a river of up to 1.3 m/s the current adds ripples of its own (half the height that
its speed could lift the water); faster water drowns them.

Between two waves you hear the rest of the shore: a soft roar from both sides that follows the height of the waves and rises
and falls slowly by chance.

The levels of the breakers follow what was measured in the air beside breaking waves (Bolin and Abom 2010), the thump the theory of a plume that
swings as one body (Carey and others 1993; Loewen and Melville 1994; the single bubble's note is Minnaert's of 1933). At
such depths most loudspeakers play only the upper notes of a big wave's thump.

## What the surf does to you

A wave takes you towards the shore under its crest and roller; the water it brought runs back out until the next one comes
(the undertow), and waves that come in at an angle push along the shore (Longuet-Higgins 1970). It is the same drag as in rivers (see
[[Rivers and Lakes]]): in small surf you stand; in high surf you lose your footing in the breakers.

A wave also lifts you. Its water is higher than the still sea, so a crest that closes over you floats you up off the bottom,
and where it runs up over a step of the sea floor it takes you along over it, up to one block. So a broken wave of 1.6 m carries
you some blocks nearer to the beach, and the undertow brings back a part of them. Swim against it, or hold sneak to stay down;
between the waves you sink as in any water. It never throws you into the air and does no harm.

`water.surf_push` in the config sets its strength (1 as described, 0 off, up to 2). In multiplayer the server's value counts.

## How it is drawn

The surf is a sheet of triangles the mod lays over the water from about 100 blocks out to the top of the swash, made anew
for every frame on its own thread. Two other ways were weighed: raising the water's surface as a height field cannot
overhang, so it has no lip and no tube; marching rays through a wave inside the water's shader can, but only within the
pixels the flat water covers, and a breaker stands above them against the sky and the beach.

- **Without a shader pack** it is drawn with the mod's own small shader in the game's own style: the game's water texture,
  darker on the waves' faces and greener where they are thin, and foam in pixels of a sixteenth of a block, lit by the
  world's light and fog. The foam's patterns are made once as a texture.
- **With the patched Photon** the sheet goes through Photon's water, with its reflections, refraction and light, and the
  mod's foam and the light that shines through thin crests on top. The water's colour follows its depth evenly, although
  the ground under it goes down in steps of a block. The shallow bed is drawn evenly as well, in the colour of the blocks
  there: each line of sight is bent by the waves (index of refraction 1.33) and shows the place of the slope where it comes
  down, with ripple marks in the sand and, with *Water Caustics* on, the net of light. The steps' shaded sides would show as
  dark bands along the shore. Whatever stands or swims in the water is drawn as it is. Through the thrown lip you see the wave
  behind it, in the shade of the tube. Photon lights water as a stuff like wax: half of the sun's light on its surface and
  a lot that shines through it. On the bed, the sand and the foam that the sheet shows, this made everything milky white, so
  there the surf takes ordinary light; what shines through a wave is worked out from its thickness. Photon also looks for what
  the water mirrors among the solid blocks only: a wave's steep face would mirror the bed under the water before it, in full
  sun, so what lies below the face is not mirrored. **Other packs do not get it**: their shores stay as they are.
- **Inland** nothing is worked out and nothing drawn.

The sheet runs out into the still water at its seaward end and where chunks are not loaded, and over the last 24 blocks (Low: 16)
of the surf's range, in height, colour and foam: with the patched Photon what is left of it there is the sea beside it, with the
same waves, whitecaps and colour. The sea beside it shows the bed by the same reckoning: the light comes up through the water
bent, so steeply that shallow water stays clear however flat you look over it, and what it comes up from is the bed the surf draws,
evened out and in the colour of the real blocks: sand makes turquoise water, rock and mud dark water, a reef a chequered one. This drawn bed
fades between 64 and 100 blocks from you, and with the depth between 5 and 12 blocks (chosen by us): beyond, you see the ground itself, as far as
it can be seen, and where the water is deep nothing changes. Distant Horizons' water takes the light's bent way and mirrors
the sky as the near sea does. Without all this the end of the surf's range stood out as a ring round you, turquoise inside and
dark outside. Without a pack the sheet
grows clearer from 20 to 56 blocks from you, until the ground shows through it as it does through the game's own water round it. In a sea of less than about 0.3 m it carries the less the lower the waves are, and
under 0.08 m there is none. The wet sand's edge and the line of froth are worked out for each pixel from the distance to them.

Two checks in the source code go over what no one could look at by hand: `SurfShoreCheck` (28 made-up shores, from inlets of 12
blocks to a wild coast: no folded or doubled sheets) and `SurfSeasCheck` (seas from 0.2 to 10 m on three coasts: every mesh can be
made). Should a sheet fail all the same, it is left out, the log says for which sea, at most once a minute, and the next is tried.

**What it costs.** Counted in the test scenes (a beach seen from its top and from above, a rock coast; 854 × 480, without a
shader pack), so not dependent on the computer:

| Breaking Waves | Vertices | Triangles | Sent to the graphics card per rebuild |
|---|---|---|---|
| Low | 2500 to 5000 | 3500 to 5200 | 180 to 320 kB |
| Medium | 4800 to 9300 | 7000 to 10100 | 340 to 590 kB |
| High | 8600 to 16900 | 11200 to 18600 | 610 to 1080 kB |

- The sheet lies over 50 % of the screen for a player on the beach who looks at the sea, and each of its pixels is worked out
  once (1.0 to 1.15 times). A pixel reads the water's texture once and the foam's patterns up to six times; a river's
  surface reads them up to twelve times.
- It is rebuilt at most 75 times a second, on its own thread (1 to 6 ms), and not at all while nothing moves. Paths out of
  view are left out, and paths further off have fewer points.
- *Off* works nothing out, sends nothing and draws nothing.

## Settings

In **Mod Menu → Terrain Diffusion → Clouds & Shader Packs**, section **Waves** (see [[HUD Settings and Maps]]):

| Setting | Config key | Default | What it does |
|---|---|---|---|
| Ocean Waves | `ocean_waves` | Medium | The open sea's waves in the patched Photon: Off (Photon's own waves), Low, Medium, High. |
| Whitecaps and Foam | `wave_foam` | on | Whitecaps in strong wind and the surf's foam. |
| Breaking Waves | `surf` | Medium | The surf within 48 (Low), 72 (Medium) or 104 blocks (High) round you, the finer the higher; Off: none. |
| Wakes in Rivers | `river_wakes` | Near | Waves, foam and eddies behind rocks, piers and walls in rivers within 28 (Near), 38 (Medium) or 56 blocks (Far) round you, in the patched Photon (see [[Rivers and Lakes]]); Off: none. |
| Waves Sized to the Player | `waves_player_scale` | on | A metre of wave is a block, whatever the world's scale. Off: waves have the terrain's scale, about four times smaller at scale 8. |

## Known limits

- The surf follows the shore line in blocks, smoothed. At the ends of a stretch of shore, for example where a river comes
  in, waves fade out. In a bay the waves of its two sides fade out towards the middle.
- Behind a rock that stands alone in the sea the waves close again by their spread of directions, not by true
  diffraction.
- The sheet does not cast shadows, and Distant Horizons' water, further off than the surf reaches, stays flat.
- With the patched Photon the bed drawn near you goes over into the ground seen through the water further out between 64 and 100 blocks
  from you, and the two do not match to the last. Photon shows sand under water brighter than our reckoning, so sand is drawn 1.9 times as
  bright (one number, measured in the game on one stretch of sea). What is left: in water one block deep the near part is 5 to 16 % darker
  on the screen than the far one, at four blocks up to 15 % brighter; deeper it was not measured. Red sand goes without this number, as the
  mesh cannot tell it from dirt.
- A front of water that had to wait before a step runs on at up to three times its speed until it is where it would have been without it.

## Planned: the long waves as real hills

Crests above the horizon in a storm, and boats that ride the waves, need the sea's surface itself to rise and sink. What it would take:

- **The net.** A net of triangles round the camera out to about 200 blocks, 8,000 to 24,000 points, raised by the six longest bands of the
  waves (over 5 m); the pixels go on drawing the shorter ones. About 430,000 readings of the waves' pictures a frame, estimated at 1 to 2 % of
  what the sea's pixels read at 1920 x 1080, and the drawing of the net. Not measured yet.
- **The game's own water** under the net has to go, without a gap where the net ends.
- **Shores and surf.** The net's waves fade out from a depth of four to two wave heights, and over 16 blocks under the surf's sheet.
- **Boats, swimmers, the camera** have to be lifted on the screen by the same waves, worked out once more by the client; whether the eye
  is under water has to follow the raised surface. This is the hardest part, so it comes first, alone: the camera and one boat on the
  same waves, and the water's edge across the screen.
- **Further off** than 200 blocks, and on Distant Horizons' water, the sea stays as it is now.

## Sources

Of the papers below on breaking waves, run-up, foam and the sound of the surf, Gemmrich and others (2008), Leibovich
(1983), Pitman (2014), Stockdon and others (2006) and Zhao and Toba (2001) were looked up, as far as a web search shows
them; of Bretschneider (1980) only a search summary was read, the paper was not opened. For Stockdon that is what the
set-up and the run-up depend on; the factors before them are from memory. How wide the tongues of the run-up are is our
own choice. The following are quoted from memory, and neither their formulas nor their numbers have been compared with the
papers: Battjes, Blum, Bolin and Abom, Carey and others, Loewen and Melville, Minnaert, Deane and Stokes, Means and
Heitmeyer, Douglass and Weggel, Douglass, King and Baker, Feddersen and others, Longuet-Higgins (1970), Munk, Saville,
Shen and Meyer, Whitlock and others.

- Barber, N.F. and Ursell, F. (1948), *The generation and propagation of ocean waves and swell*, Philosophical Transactions
  of the Royal Society A 240, 527-560.
- Battjes, J.A. (1974), *Surf similarity*, Proceedings of the 14th Coastal Engineering Conference, 466-480.
- Blum, H. (1967), *A transformation for extracting new descriptors of shape*, in: Models for the Perception of Speech and
  Visual Form, MIT Press, 362-380.
- Bolin, K. and Abom, M. (2010), *Air-borne sound generated by sea waves*, Journal of the Acoustical Society of America
  127(5), 2771-2779.
- Bretschneider, C.L. (1980), *Tsunami prone friction factors from wind measurements*, Proceedings of the 17th Coastal
  Engineering Conference, chap. 42, 674-676 ([text](https://icce-ojs-tamu.tdl.org/icce/article/download/3465/3145/14743);
  how rough grass is to water that runs over it; from a search summary, the paper was not opened).
- Bruun, P. (1954), *Coast erosion and the development of beach profiles*, Beach Erosion Board Technical Memorandum 44;
  Dean, R.G. (1977), *Equilibrium beach profiles: U.S. Atlantic and Gulf coasts*, University of Delaware Ocean Engineering
  Report 12.
- Carey, W.M., Fitzgerald, J.W., Monahan, E.C. and Wang, Q. (1993), *Measurement of the sound produced by a tipping trough
  with fresh and salt water*, Journal of the Acoustical Society of America 93(6), 3178-3192; Loewen, M.R. and Melville, W.K.
  (1994), *An experimental investigation of the collective oscillations of bubble plumes entrained by breaking waves*, Journal
  of the Acoustical Society of America 95(3), 1329-1343; Minnaert, M. (1933), *On musical air-bubbles and the sounds of
  running water*, Philosophical Magazine 16, 235-248.
- Dally, W.R., Dean, R.G. and Dalrymple, R.A. (1985), *Wave height variation across beaches of arbitrary profile*, Journal of
  Geophysical Research 90(C6), 11917-11927.
- Cox, C. and Munk, W. (1954), *Measurement of the roughness of the sea surface from photographs of the sun's glitter*,
  Journal of the Optical Society of America 44(11), 838-850.
- Elfouhaily, T., Chapron, B., Katsaros, K. and Vandemark, D. (1997), *A unified directional spectrum for long and short
  wind-driven waves*, Journal of Geophysical Research 102(C7), 15781-15796.
- Gemmrich, J.R., Banner, M.L. and Garrett, C. (2008), *Spectrally resolved energy dissipation rate and momentum flux of
  breaking waves*, Journal of Physical Oceanography 38(6), 1296-1312.
- Deane, G.B. and Stokes, M.D. (2002), *Scale dependence of bubble creation mechanisms in breaking waves*, Nature 418,
  839-844; Means, S.L. and Heitmeyer, R.M. (2002), *Surf-generated noise signatures: a comparison of plunging and spilling
  breakers*, Journal of the Acoustical Society of America 112(2), 481-488.
- Douglass, S.L. and Weggel, J.R. (1988), *Laboratory experiments on the influence of wind on nearshore wave breaking*,
  Proceedings of the 21st Coastal Engineering Conference, 632-643; Douglass, S.L. (1990), *Influence of wind on breaking
  waves*, Journal of Waterway, Port, Coastal, and Ocean Engineering 116(6), 651-663; King, D.M. and Baker, C.J. (1996),
  *Changes to wave parameters in the surf zone due to wind effects*, Journal of Hydraulic Research 34(1), 55-76.
- Feddersen, F. and others (2023), *Cross-shore wind-induced changes to field-scale overturning wave shape*, Journal of
  Fluid Mechanics 958, A4.
- Goda, Y. (2010), *Random Seas and Design of Maritime Structures*, 3rd edition, World Scientific; Kimura, A. (1980),
  *Statistical properties of random wave groups*, Proceedings of the 17th Coastal Engineering Conference, 2955-2973.
- Grilli, S.T., Svendsen, I.A. and Subramanya, R. (1997), *Breaking criterion and characteristics for solitary waves on
  slopes*, Journal of Waterway, Port, Coastal, and Ocean Engineering 123(3), 102-112; Longuet-Higgins, M.S. and Cokelet,
  E.D. (1976), *The deformation of steep surface waves on water I*, Proceedings of the Royal Society A 350, 1-26; Vinje, T.
  and Brevig, P. (1981), *Numerical simulation of breaking waves*, Advances in Water Resources 4(2), 77-82.
- Heitz, E. and Neyret, F. (2018), *High-performance by-example noise using a histogram-preserving blending operator*,
  Proceedings of the ACM on Computer Graphics and Interactive Techniques 1(2), 31.
- Leibovich, S. (1983), *The form and dynamics of Langmuir circulations*, Annual Review of Fluid Mechanics 15, 391-427.
- Longuet-Higgins, M.S. (1970), *Longshore currents generated by obliquely incident sea waves*, Journal of Geophysical
  Research 75(33), 6778-6789.
- Longuet-Higgins, M.S. and Stewart, R.W. (1961), *The changes in amplitude of short gravity waves on steady non-uniform
  currents*, Journal of Fluid Mechanics 10(4), 529-549; Peregrine, D.H. (1976), *Interaction of water waves and currents*,
  Advances in Applied Mechanics 16, 9-117.
- Monahan, E.C. and O'Muircheartaigh, I. (1980), *Optimal power-law description of oceanic whitecap coverage dependence on
  wind speed*, Journal of Physical Oceanography 10(12), 2094-2099.
- Munk, W.H. (1949), *The solitary wave theory and its application to surf problems*, Annals of the New York Academy of
  Sciences 51, 376-424.
- Pitman, S.J. (2014), *Methods for field measurement and remote sensing of the swash zone*, in: Geomorphological Techniques,
  British Society for Geomorphology, chap. 3, sec. 2.6 ([text](https://eprints.soton.ac.uk/364270/1/3.2.6_swashdynamics.pdf);
  how the edge of the water stays while the water behind it already runs back).
- Saville, T. (1954), *The effect of fetch width on wave generation*, Beach Erosion Board, Technical Memorandum 70.
- Shen, M.C. and Meyer, R.E. (1963), *Climb of a bore on a beach. Part 3: run-up*, Journal of Fluid Mechanics 16(1),
  113-125.
- Snodgrass, F.E. and others (1966), *Propagation of ocean swell across the Pacific*, Philosophical Transactions of the
  Royal Society A 259, 431-497.
- Stockdon, H.F., Holman, R.A., Howd, P.A. and Sallenger, A.H. (2006), *Empirical parameterization of setup, swash, and
  runup*, Coastal Engineering 53(7), 573-588 ([abstract](https://pubs.usgs.gov/publication/70030520)).
- Whitlock, C.H., Bartlett, D.S. and Gurganus, E.A. (1982), *Sea foam reflectance and influence on optimum wavelength for
  remote sensing of ocean aerosols*, Geophysical Research Letters 9(6), 719-722 (how bright the foam is in Photon).
- Zhao, H. (2005), *A fast sweeping method for eikonal equations*, Mathematics of Computation 74, 603-627.
- Zhao, D. and Toba, Y. (2001), *Dependence of whitecap coverage on wind and wind-wave properties*, Journal of Oceanography
  57(5), 603-616.
