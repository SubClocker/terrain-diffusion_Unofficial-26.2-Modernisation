# Earth's rotation in your world: what we decided and why (2026-12-08)

## The short version
- You asked for the Earth's rotation effect (Coriolis) to change with a "latitude", for both air and sea, so that real ocean gyres, Gulf-Stream-like currents and Earth-like storm tracks can form. **This is now the plan.**
- The latitude cannot be read from your world's climate. It has to be **imposed as a smooth band**: a "north-south" coordinate along the world's z axis that repeats every 16,384 km (about 4.4 million blocks).
- Rotation alone does not create storm tracks or gyres. Two other things are needed:
  - a large-scale temperature difference between "polar" and "warm" parts of the world;
  - oceans several thousand kilometres wide.
  The default world type has neither, which is why one choice is left for you (at the end).
- **The next test jar (J1: the sun and the ground-level air column) needs no change.** It ships as it is.

## What the band is
- Along z, the rotation effect moves smoothly from "70° latitude" (strong, like Scandinavia) to "25° latitude" (weak, like the Sahara's edge) and back again, every 16,384 km.
- It never falls to zero and never reverses, so lows turn anticlockwise everywhere. There are still no hemispheres, as you decided earlier.
- Your spawn sits in the middle of the band, at about 43°, where the effect changes fastest. That is where storm tracks and jets would form.
- The setting is chosen when a world is created and saved with it. It never changes afterwards.
- Every world created before this ships, including your test world, keeps the current uniform rotation. Its weather is not affected.

## Why not use the climate as the latitude?
We measured it, using your world's seed:
- **The warm and cold regions are too small and patchy.** Over thousands of kilometres the climate has almost no overall warm-to-cold direction: about 0.05 °C, against the roughly 40 °C of Earth's equator-to-pole difference. A "latitude" taken from it would be about 100 times weaker than Earth's.
- **It forms closed rings around cold mountains.** These act like fake islands of rotation. In tests they halved the storms and let the oceans spin up without limit.
- **"Equators" drawn between warm and cold areas do not fit together.** About a third of them cannot decide which side is north.

So the climate does not set the latitude. The band is a plain geometric pattern instead, and it is the only design that keeps rotation positive everywhere, has no fake islands, repeats seamlessly and has Earth-like strength.

## What you will see in game

**In every world:**
- **Day-to-day weather is unchanged.** Fog, inversions, cold valleys and thunderstorms come from the ground-level physics, and rotation hardly affects them.
- **Cold coastal upwelling.** Where the wind blows along a coast in the right direction, cold deep water comes up. That gives sea fog and low cloud decks off those coasts, like California or Namibia. This only needs rotation to be positive, so it works in every world.

**In worlds with the band:**
- **Ground-level air depends on band latitude.** The night-time cold layer and morning fog are somewhat deeper at "low latitudes" and shallower at "high" ones, by about ±20 % across your normal play area.
- **The night-time low-level wind speed-up changes timing with band latitude**, as it does on Earth.

**In "latitude worlds" with large oceans:**
- **Weather systems arrive in waves along storm tracks.** Lows and fronts march in from the west.
- **A jet stream forms** at about 30 m/s at altitude.
- **Ocean gyres form**, with a warm current hugging the western coast of each ocean, like the Gulf Stream, and cool currents and upwelling on the eastern side. These shape sea fog, cloud decks and sea-effect snow.

## What is not possible, and why
- **No trade-wind belt with tropical rain bands, no monsoon reversal and no hurricanes.** These need a real equator, where rotation falls to zero and changes sign: in other words, hemispheres. Our large-scale weather model also cannot run at an equator.
- **Two "seam lines" per band period.** The band has a strongest-rotation line and a weakest-rotation line, and winds on either side of each line blow in opposite directions. Depending on conditions, a seam line is either a calm belt or a strip of strong shear winds. Earth has nothing like it.
  - Each line is about 1.1 million blocks from spawn.
  - The plan contains tests that limit how strong these strips can become, and a pre-agreed fix if they fail.
- **On the far side of each seam line, the prevailing winds blow from the other direction.** This is correct for that half of the band, since it is a mirror-turned copy of the home half. Weather there arrives from the sunrise side.
- **The "planet" is shaped like a cylinder, not a sphere.** Cold, high-latitude areas take up as much room as warm ones.
- **Ocean modelling is limited.**
  - Currents are steady, average patterns, with no swirling ocean eddies.
  - Warm currents come out a bit wider than Earth's.
  - The climate maps stay in charge: ocean effects are only added where the maps do not already contain them.
- **Gyres need ocean basins at least about 600 km wide**, and the default continent setting has no seas that wide. Even with the band, default worlds get only coastal upwelling, not gyres.

## The open choice for you
**Do you want "latitude worlds"?** This would be a new world-creation option. It makes the terrain model's climate cooler toward the band's "pole" lines and warmer toward its "pseudo-equator", lined up with the rotation band.
- **Yes:**
  - This is the only route to Earth-like storm tracks, jet streams and (with the Earth continent setting) real ocean gyres.
  - It changes terrain and biomes, so it applies to new worlds only. Existing seeds, including your test world, would look different under it.
  - We would first measure how well the terrain model follows such a climate before offering the option.
- **No (the default until you decide):**
  - Rotation stays uniform by default, and the band becomes an optional world setting.
  - Large-scale weather stays mild and driven by mountains, land and sea. Local physics, convection and coastal upwelling still work fully.

One more thing that would help: **which continent size setting does your test world use?** If it is the default, gyres are not possible in that world whatever you choose. That is a fact we would check, not a choice.
