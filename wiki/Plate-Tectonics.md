# Plate Tectonics

Kinematic plate tectonics on **planet worlds** (Supercontinent and Earth presets), in the style of
Cortial et al. 2019 (Procedural Tectonic Planets) and the GeoGenesis engine. It is **off by
default** and experimental.

Related pages: [[Terrain and Scales]] · [[Geology]] · [[Erosion]]

Contents:
- [Switching it on](#switching-it-on)
- [The model](#the-model)
- [Isostasy and flexure](#isostasy-and-flexure)
- [Known limitations](#known-limitations)

---

## Switching it on

Set `worldgen.planet_tectonics=true` in `config/terrain-diffusion-mc.properties` **before creating
the planet world**, and restart the game. The choice is stored in the world like the other terrain
features: only planet worlds **created** while it is on get plate tectonics, and those worlds keep
it even if you switch it off later. Endless worlds are unaffected.

The first construction of a planet's hint costs about a second; it is then kept for the world.

## The model

The planet's sphere is covered by a equirectangular grid, and every cell belongs to one of a
handful of **plates** (a spherical Voronoi diagram of plate seeds). Each plate has a **rotation
pole** and an **angular velocity**; its velocity at a point is `v = ω R (pole × r)`. Where two
plates meet, their relative velocity across the boundary gives:

- **Convergent boundaries** — an **orogenic belt** along the boundary (height follows the
  convergence rate and a smooth along-strike variation), and a **trench** on the subducting side
  (the slower plate, a simplification for want of crust age);
- **Divergent boundaries** — a **mid-ocean ridge** with an axial rift valley;
- **Transform boundaries** — small **fault scarps**.

Plates have moved for a configurable geological time (default 200 Myr). Fixed mantle **plumes**
leave **hotspot chains**: as a plate moves over a plume, it leaves a line of volcanoes whose height
fades with age, so the chain youngs toward the plume.

## Isostasy and flexure

Orogeny thickens the crust. The surface expression of a thickening `Θ` is `Θ − w`, where the
deflection `w` (the root) solves the elastic-plate equation

```
D ∇⁴w + ρ_m g w = ρ_c g Θ
```

on the grid (anisotropic 13-point biharmonic stencil, Jacobi-preconditioned conjugate gradients).
Locally this is Airy isostasy: the surface rises by `Θ (ρ_m − ρ_c) / ρ_m` and the root is
`Θ ρ_c / ρ_m`. Away from the belt the deflection leaves **foreland basins**. Trenches, ridges,
scarps and hotspot chains are added directly as surface features, because their buoyancy is thermal
or dynamic rather than Airy. The along-strike variation of a belt is smoothed over half a belt
width, as real ranges vary over hundreds of kilometres rather than cell by cell.

## Known limitations

- **Plates are a Voronoi partition, not a conserved crust**: plates do not grow or shrink, and
  subduction does not consume crust; the model authorizes a tectonic *history* rather than
  simulating one.
- **The subducting plate is the slower one**, a simplification for want of crust age or density.
- **Ridges and hotspot chains are direct surface features**, not isostatically adjusted.
- **Flexure near the poles** uses the local Airy response on the edge rows of the grid.
- It is **off by default and experimental**: expect to tune plate count, speeds and belt heights
  (in `tectonic/PlateTectonics.java`) to taste.
