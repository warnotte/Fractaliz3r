# Fractaliz3r

**Fractaliz3r** is a real-time, cinematic 3D fractal explorer and renderer. Scenes are built in a
node graph, compiled into a single GLSL shader and rendered on the GPU with progressive
raymarching, path tracing and a full post-processing chain.

[![CI](https://github.com/warnotte/Fractaliz3r/actions/workflows/ci.yml/badge.svg)](https://github.com/warnotte/Fractaliz3r/actions/workflows/ci.yml)
![Version](https://img.shields.io/badge/version-4.2.0-blue)
![Java](https://img.shields.io/badge/Java-21+-orange)
![OpenGL](https://img.shields.io/badge/OpenGL-4.3-5586A4)
[![License](https://img.shields.io/badge/license-PolyForm%20Noncommercial%201.0.0-red)](LICENSE)

[![A golden fir in a clearing under green northern lights, in a forest of firs under snow; each of its branches is a small fir with its own baubles and star](docs/gallery/noel.jpg)](https://www.youtube.com/watch?v=0pHJqAxTUvQ)

A frame of the Christmas film: every branch of this fir is a fir, and a bauble deep inside holds the forest
the film started from. No 3D model, no texture: one formula. **[Watch it on YouTube](https://www.youtube.com/watch?v=0pHJqAxTUvQ)**
(50 seconds, with how the tree grows), or play it in the app: [`FILM_NOEL.frac`](presets/FILM_NOEL.frac).

---

## Gallery

Every image below is a shipped preset: open it from `presets/` and you are looking at the same
scene, live. All were rendered by the app at 1280×720 with 256 samples per pixel (the glass sponge with 512).

| | | |
|:---:|:---:|:---:|
| ![Hybrid chain: bulb power map with a box fold inside the loop](docs/gallery/hybrid_boxbulb.jpg) | ![Julia Mandelbulb at its detail sweet spot](docs/gallery/julia_bulb_sweetspot.jpg) | ![Julia Mandelbulb over a procedural ocean](docs/gallery/julia_bulb_coral.jpg) |
| **Hybrid chain** — Bulb → Box Fold → Seed<br>[`HYBRID_BOXBULB.frac`](presets/HYBRID_BOXBULB.frac) | **Julia Mandelbulb**, fine detail<br>[`JULIA_BULB_SWEETSPOT.frac`](presets/JULIA_BULB_SWEETSPOT.frac) | **Julia Mandelbulb**, ocean environment<br>[`JULIA_BULB_CORAL.frac`](presets/JULIA_BULB_CORAL.frac) |
| ![Menger sponge wall against a procedural sky](docs/gallery/menger_wall.jpg) | ![Cornell box built from primitive nodes with per-node materials and a fractal inside](docs/gallery/node_cornel.jpg) | ![Julia constant found by the autonomous prospector](docs/gallery/julia_found_cluster.jpg) |
| **Menger sponge**, cone tracing<br>[`MENGER_WALL.frac`](presets/MENGER_WALL.frac) | **Node graph**: primitives + materials + path tracing<br>[`NODE_CORNEL.frac`](presets/NODE_CORNEL.frac) | **Found by the prospector**, not by hand<br>[`JULIA_FOUND_CLUSTER.frac`](presets/JULIA_FOUND_CLUSTER.frac) |

### Worlds

![An orange coral, a Benesi pine tree, standing on a calm sea at night with its reflection and the stars](docs/gallery/coral.jpg)

| | | |
|:---:|:---:|:---:|
| ![A tree of bone in a storm, warm light on one side and blue on the other](docs/gallery/bones.jpg) | ![A striped shell on a dark sea, islands behind it](docs/gallery/nautilus.jpg) | ![Rings of green stone around a small planet, shattering into debris](docs/gallery/rings.jpg) |
| **Bones** — Benesi Mag Bulb<br>[`BONES.frac`](presets/BONES.frac) | **Nautilus** — Quaternion Julia<br>[`NAUTILUS.frac`](presets/NAUTILUS.frac) | **Rings** — Kali Bulb<br>[`RINGS.frac`](presets/RINGS.frac) |
| ![Green stone lace seen very close, light coming through it](docs/gallery/jade.jpg) | ![A shape half smooth and golden, half bursting into pink needles](docs/gallery/nova.jpg) | ![The inside of a golden Menger sponge around a bright star](docs/gallery/caged_star.jpg) |
| **Jade** — Mandelbulb, very close<br>[`JADE.frac`](presets/JADE.frac) | **Nova** — Riemann Sphere<br>[`NOVA.frac`](presets/NOVA.frac) | **Caged star** — hollowed Menger sponge<br>[`CAGED_STAR.frac`](presets/CAGED_STAR.frac) |

The coral is [`CORAL.frac`](presets/CORAL.frac). In these seven the sky, the sea and the haze are
computed like the rest, with no photograph behind; they were rendered in 4K and reduced. The coral,
the bones, the nautilus, the rings and the nova also move: see *Films* below.

### The Christmas film

| | | |
|:---:|:---:|:---:|
| ![A blue fir standing on a branch of the golden one, and a pink fir on a branch of the blue one](docs/gallery/noel_firs.jpg) | ![A golden bauble hanging in a green fir, with the forest of the first frame inside it](docs/gallery/noel_bauble.jpg) | ![The fir growing in the clearing: a trunk and its first bare branches](docs/gallery/noel_growing.jpg) |
| **Firs in firs**: a blue one on a branch of the golden one, a pink one on the blue | **The bauble** holds the forest of the first frame, 143,000 times smaller | **How it grows**, from a bare trunk<br>[`FILM_NOEL_MAKING.frac`](presets/FILM_NOEL_MAKING.frac) |

[`FILM_NOEL.frac`](presets/FILM_NOEL.frac) is a film of 32 seconds that loops: the camera enters the great fir, goes from a
branch to the fir standing on it, reaches a bauble that holds the forest it left, and comes out where it started.
The forest, the firs, the baubles and the snow are one formula, written in a *Custom Shader* node, which also says what
each point is made of; the northern lights are the app's *Aurora* sky. **[The film on YouTube](https://www.youtube.com/watch?v=0pHJqAxTUvQ)** is followed by
how the tree grows and by the scene as the engine computes it. These frames come from it: 2560×1440 at 60 frames per
second, drawn at half that size with four samples per pixel and brought to the whole by DLSS.

![Albedo 0.39: a blue planet at dawn seen from orbit, green continents with fractal coastlines and turquoise shallows, polar ice, city lights on the night side, a blue atmospheric halo, a moon](docs/gallery/albedo_039.jpg)

**Albedo 0.39** — [`ALBEDO_039.frac`](presets/ALBEDO_039.frac) — a world seen from orbit at dawn, the
way astronauts describe it: one sphere, no borders. It is nothing but the engine's own pieces. The
continents are a sphere carved by the fractal noise of the erosion effect, the sea a smooth sphere
underneath, so every coastline is an iso-line of fBm and detailed at every zoom; shallows fringe
the coasts, the plateaus climb through green and brown to snow, the poles are ice with a fractal
edge; a single low sun draws the terminator, and on the night side the cities are lit; the rim
light is the atmosphere; a cratered moon, the same noise again. You are in orbit, free to circle
it, descend to a coast, or back away until it is a point. Named after the Vangelis album, which
is named after the Earth's albedo.

![The Labyrinth: a stone corridor of the Menger maze opening on the Escher room, three staircases climbing under three gravities around a glowing crystal](docs/gallery/labyrinth.jpg)

![The Cathedral: the nave of a Mandelbox at scale 3, a coffered portal between colonnades of pale gold stone, daylight and blue sky through the openings](docs/gallery/cathedral.jpg)

**The Cathedral** — `presets/CATHEDRAL.frac` — is a Mandelbox at scale 3, where the formula
builds colonnades, coffered vaults and rose windows open to the sky, path traced in daylight.
[`docs/gallery/cathedral.mp4`](docs/gallery/cathedral.mp4) is a flight into it and what follows:
the camera comes from outside along a curve that a shortest-path search found through the free
space of the estimator, stops in the nave, and the formula's scale then moves, so the building
opens to the sky and closes again (`FlightFilm`, one still export per frame).
Two more presets stand inside it with the sun in front of the camera and the air made visible, so
the light comes through the openings in rays: [`CATHEDRAL_RAYS.frac`](presets/CATHEDRAL_RAYS.frac)
and [`CATHEDRAL_CROSS.frac`](presets/CATHEDRAL_CROSS.frac). The Environment panel's **Atmosphere**
buttons give any view such a light in one click (Sun rays, Golden hour, Sunset, Moonlight,
Underwater), and a lamp can light a scene without being drawn (*Hide from the camera* on a
Material node).

![A white beam entering a glass prism in fog and leaving it as a fan of colour that lands on the floor as a spectrum](docs/gallery/prism_beam.jpg)

**The prism** — [`PRISM_BEAM.frac`](presets/PRISM_BEAM.frac) — is one light transport at work: a
beam fixed in the world, a glass prism with dispersion, fog. The beam is seen in the air by the
camera rays' march; past the glass its light is the photon pass's, weighted against the path
tracer so that nothing is counted twice: the fan of colour in the air, the spectrum on the floor,
the Fresnel reflection going up. Everything of it compiles in only for the scenes that use it;
a scene without caustics renders with the program it always had, byte for byte.

![An optical table: a thin laser zigzagging on two mirrors into a prism, its spectrum landing on the table](docs/gallery/laser_table.jpg)

**The optical table** — [`LASER_TABLE.frac`](presets/LASER_TABLE.frac) — is the same transport
with mirrors: a thin laser zigzags on two front-surface mirrors into the prism, in a thin fog.
The first segment is lit by the camera rays' march; everything after the first mirror, the
reflected segments, the fan, the spectrum, is carried by photons and sharpens as the samples
accumulate.

![A laser through a glass Menger sponge: the beam seen inside the hazy glass, a spot and a glow of scattered light on the screen behind](docs/gallery/laser_sponge.jpg)

**The glass sponge** — [`LASER_SPONGE.frac`](presets/LASER_SPONGE.frac) — is a fractal in glass:
a Menger sponge of two iterations, slightly hazy, so the laser is seen crossing it, with the
light it scatters landing on the screen behind as a spot in a glow. A glass fractal renders
black unless its paths are given the bounces its cavities take; this one has twenty-four.

![The laser sweep: the second mirror of the optical table turns a few degrees back and forth and the spectrum slides over the table](docs/gallery/laser_sweep.gif)

**The sweep** — [`docs/gallery/laser_sweep.mp4`](docs/gallery/laser_sweep.mp4) — is the table in
motion: the second mirror turns three degrees either side, the beam it sends sweeps across the
prism, and the spectrum slides over the table and vanishes when the beam misses the glass.
Ninety-six stills of the scene at 96 spp (`test/LaserSweep`), nothing recompiles between two,
FFmpeg makes the film.

**The Labyrinth** — [`LABYRINTH.frac`](presets/LABYRINTH.frac) — is not a view but a place. The maze is a
Menger sponge seen from inside: corridors two thirds wide, doorways at every scale, and it goes
on. At its heart, Jareth's Escher room: three staircases, each climbing under its own gravity,
around a crystal that lights the hall. Outside, a plain under the space sky, with the whole
building behind you. Open it from *Presets & Chains* and walk — arrow keys, mouse to look, the
lantern is on the camera — or press *Explore* and let the app find the views. The whole world is
one node graph: a fractal leaf, boxes repeated along a diagonal (a rotation, a 1D repetition,
the inverse rotation, so the steps stay level while their line climbs), an emissive sphere, a
plane, four materials.

---

## What sets it apart

- **Composition, not a formula list.** Fractals, SDF primitives, CSG operations, domain transforms,
  surface effects and per-node materials are nodes in a tree. The whole tree compiles to one shader.
- **Hybrid chains.** Several formulas composed *inside* one iteration loop (`HybridNode`), which CSG
  cannot express. 39 step types (power maps, folds, transforms, solids) with per-step iteration gating, and a
  library of 52 chains: Buffalo, BoxBulb, Marble Marcher, Amazing Surf, Benesi Pine Tree, Pseudo-Kleinian,
  Kaliset, Riemann Sphere, JuliaMorph and the rest ship as chains, not as hand-written shaders.
- **Curved space, in the same loop.** Steps that are mirrors, plane or spherical, and solids carried by
  every pass: the 120-cell and the 600-cell of four dimensions, endless hyperbolic honeycombs seen from
  inside, Kleinian limit sets, sphere packings. And they mix with everything else: twist a honeycomb,
  hang pipes in a Mandelbox, carve a Menger sponge with a spherical mirror.
- **Shapes made of themselves.** One step grows a stem whose every branch is the whole shape again. Its curl
  takes it from a fir to a fern, a horn, an ammonite or spirals that carry spirals; six of them ship as chains.
- **Cinematic quality in real time.** Monte Carlo path tracing with NEE + MIS and a GGX BRDF,
  HDRI or procedural environments, volumetric fog, depth of field with nine bokeh models, and a
  grading chain, all interactive on a single GPU.
- **The final light while you move.** With an NVIDIA RTX card on Windows, *DLSS while moving* (Quality
  panel, off by default) answers a move with a sample of the final render cleaned by DLSS Ray
  Reconstruction, path traced light included, instead of a simplified preview. It works with depth
  of field and with *Deep Precision*. At rest and in exports the ordinary render does the work, and
  without such a card nothing changes.
- **Scenes open in seconds.** Each scene gets a small program holding only the options it uses:
  0.5 to 3 s to compile for most scenes where one program with everything took 12 to 23 s, and
  samples 1.1 to 2.9 times faster, for the same image (measured on the development machine).
- **The software explores for you.** An *Explore* button looks for detailed views from wherever
  the camera is and shows them as scored thumbnails; click one to fly there, explore again to go
  deeper. Its *Variations* tab nudges the scene's parameters instead and ranks the results.
  Behind both, a navigator travels from the global view to a fine-detail framing on any
  fractal, and a prospector searches Julia-constant space and scores what it finds. Several of
  the presets above were found this way. A *Presets & Chains* browser shows every shipped scene
  and every hybrid chain as a picture; click to load. Its *Discoveries* tab (the *Discover*
  button) goes further: the app draws random chains of the 28 hybrid steps, compiles and
  renders them while you wait, leaves out the empty and the already-known, and shows the rest
  best first, formulas nobody has made; click one to make it the scene.
- **Deep zoom on any scene.** Past about 1e-4 from a surface a float position runs out of digits
  and the image turns to blocks. *Deep Precision* (Quality panel) rewrites the scene's own distance
  estimator, whatever the graph holds, into float-float arithmetic (two floats per number, about
  14 digits), 3 to 5 times faster than double on a consumer GPU, and takes double for the frames
  past what float-float resolves. All fifteen built-in formulas have it. Dives to 1e-12 on the
  Mandelbox and the Mandelbulb; shadows,
  occlusion, reflections and path-traced bounces follow.
- **Measured, not eyeballed.** Bit-exact golden-image regression, deep-zoom detail metrics, colour
  probes per shading pass, and probes that catch a control missing from the UI or a setting missing
  from the save file. Rendering claims in the docs come with the harness that proved them.
- **Audio-reactive.** Spectrum analysis, beat and onset detection drive any parameter, live or as an
  offline export synchronised to the track.

---

## Features

### Node graph compositor

- **Node types:** fractal leaves, 12 SDF primitives, hybrid chains, CSG (union, intersect, subtract,
  morph, nesting), 7 transform modes (translate/rotate/scale, mirror, twist, bend, taper, repetition,
  1D repetition), 3 surface effects (erosion, crystallisation, moss), per-node materials.
- **Per-node parameters** with their own animation tracks.
- **Visual editor** with drag, zoom, context menus, undo/redo, and a chain library for hybrids.
- **One shader.** `GraphCompiler` turns the tree into a single distance estimator; changing a value
  updates a uniform and never recompiles. Turning an option on for the first time (glass, another
  sky...) builds a small program in the background, then kept.

### Fractal library

Mandelbulb, Mandelbox, Menger Sponge (plus an advanced variant), Kaleidoscopic IFS, Quaternion
Julia 4D, Polyhedral IFS (octahedral, dodecahedral, icosahedral, tetrahedral), Sierpinski,
Pseudo-Kleinian, Apollonian, Bristorbrot, Mandelorus, Sphereflake, Koch surface, and a **custom
GLSL** node with `@param` annotations that become sliders, whose formula can say point by point what
it is made of: colour, light given off, roughness, metal. IFS types accept a configurable base
primitive. Julia mode is available where the formula has a seed.

### Rendering

- Cone tracing with a pixel-aware epsilon: stable detail at every resolution, no flicker on distant
  structure, deep-zoom LOD.
- Deep precision: the estimator of any scene translated at compile time to float-float, with a
  per-frame relay to double; an auto speed that slows with the distance to the surface; a manual
  focus pick (Ctrl + click).
- Path tracing (NEE + MIS, GGX), Lambertian / metallic / glass materials with spectral
  dispersion, caustics from every light (a photon pass per sample, weighted against the
  path tracer), emissive primitives sampled directly, subsurface scattering, 13 colouring
  modes (9 orbit-trap, 4 scale-invariant), adaptive sampling.
- Lights: key light, an additional light with spot cone and area radius, HDRI maps, procedural
  environments (clouds, deep space, ocean, studio, aurora).
- A status bar that describes the image on screen rather than the boxes ticked: images per second,
  computed and displayed size, lighting, DLSS and deep precision, and why one of them is held back.
- Volumetric fog and god rays (Henyey-Greenstein), depth of field with 9 bokeh presets, anamorphic
  flares, lens dirt, starbursts, bloom, tone mapping, colour grading LUTs, vignette, film grain.
- Engraving: any scene drawn as ink on paper, with hatching that follows the light and the relief,
  contours from the depth, the sky left as bare paper and an optional wash of the scene's colours.
  Nine styles one click away (copperplate, hand-coloured, banknote, sanguine, woodcut, pencil,
  blueprint, scratchboard, neon), or any ink on any paper.

### Animation and audio

- Timeline with keyframe tracks, easing curves and Catmull-Rom camera splines.
- `@Animatable` fields become tracks automatically, node graph parameters and the settings of
  hybrid chains included. The camera is keyed in double precision, so a deep dive can be animated.
- **Films.** A scene file carries its animation. The *Films* tab of *Presets & Chains* (Ctrl+B)
  lists twenty-two animated presets: load one, press Play, change its keyframes, export it.
- **DLSS on export** (RTX card, optional): every frame of a film cleaned with what the frames before it
  saw. A path-traced 4K film from four samples a pixel.
- Motion blur on export. Audio-reactive mappings in real time and in offline export.

### Export

- Tiled rendering up to 16K, PNG/JPEG, depth and normal AOVs, VR/360 equirectangular with metadata.
- **An image that remembers its scene**: an exported PNG carries every setting. Drop it on the window
  (or File > Load) and the scene is back, camera, colours and animation included.
- **Transparent background** (the fractal alone, cleanly cut out) and **16 bits per channel** for
  retouching, both in PNG.
- **Shadertoy**: any scene without caustics or *Deep Precision* as the three tabs to paste there,
  written from the app's own shader, with a camera the viewer moves with the mouse and the keys
  (File > Export to Shadertoy…).
- H.265 video via FFmpeg. Mesh export (GPU marching cubes) to glTF, OBJ and PLY.
- Exports are drawn in steps of at most 300 ms of GPU work, so a heavy frame cannot trip the
  display driver's watchdog, and the progress bar follows the work done.

---

## Getting started

### Requirements

| | |
|---|---|
| **GPU** | OpenGL 4.3 or newer (any recent NVIDIA, AMD or Intel GPU). |
| **OS** | Windows or Linux. macOS is not supported: Apple stopped OpenGL at 4.1 and the renderer needs 4.3 features (SSBOs). |
| **To run a release** | Nothing else: the Windows and Linux builds ship their own Java runtime. |
| **To build** | JDK 24 (JavaFX 26 ships Java 24 class files; the bytecode target stays 21), Maven. |
| **For DLSS** | Windows and an NVIDIA RTX card. Optional; everything else runs without it. |
| **Optional** | FFmpeg on the PATH for video export and audio pre-analysis; ExifTool for 360 metadata. |

### Install (Windows)

Download the portable build for your system from the [Releases page](https://github.com/warnotte/Fractaliz3r/releases):
`Fractaliz3r-<version>-windows.zip` (unzip, run `Fractaliz3r.exe`) or `Fractaliz3r-<version>-linux.tar.gz`
(untar, run `bin/Fractaliz3r`). A Windows `.msi` installer of the same build is published next to
them. The `hdri/` and `presets/` folders travel with the app.

### Run from source

```bash
git clone https://github.com/warnotte/Fractaliz3r.git
cd Fractaliz3r
mvn javafx:run
```

DLSS from source needs NVIDIA's library, which is not in this repository. Once, on Windows:

```powershell
powershell -ExecutionPolicy Bypass -File native\dlss\fetch.ps1
```

### Test

```bash
mvn test
```

The unit suite runs without a GPU (graph compiler output, save/reload round trips, camera and
animation maths, the node graph panel built with a stub controller) and is what CI runs on every
push. The rendering harnesses need a GPU and are listed in
[docs/RENDERING.md](docs/RENDERING.md#test-harnesses-regression-benchmark-traveller).

### Build the release image

```bash
mvn -Prelease clean javafx:jlink package -DskipTests
```

Produces a self-contained runtime in `target/image/` (no Java needed on the target machine).
The installer on top of it is built by `jpackage`; see [docs/EXPORT.md](docs/EXPORT.md#building-a-release).

---

## Controls

| Input | Action |
| :--- | :--- |
| **Arrow Keys** | Move Forward / Backward / Strafe |
| **Mouse Drag** | Look Around |
| **Q / E** | Roll Camera |
| **Page Up / Down** | Move Up / Down |
| **Space** | Render Full Quality |
| **R** | Reset Camera |
| **Scroll Wheel** | Adjust Movement Speed |
| **Middle Click / Ctrl+Click** | Pick Focal Distance (DoF) |
| **F11** | Toggle Fullscreen |
| **F1** | Keyboard Shortcuts |
| **Alt + Scroll** | Adjust slider (normal) |
| **Shift + Scroll** | Adjust slider (fine, 10x slower) |
| **Ctrl + Scroll** | Adjust slider (fast, 10x faster) |

---

## Architecture

```
User → NodeGraphEditor → GraphCompiler → Composite GLSL
                                              ↓
                              GLSLEngine (compile + cache)
                                              ↓
                              GPU (raymarching + path tracing)
                                              ↓
                              Viewport / Export Pipeline
```

Shaders are assembled at runtime from modular sources; the node tree becomes one fragment shader
that defines the distance estimator. Raymarching, lighting, path tracing and post-processing are
all GPU-side. Java 21 (JPMS), JavaFX for the UI, LWJGL 3 for OpenGL, Gson for `.frac` files.

---

## Documentation

- **[docs/SHADER_PIPELINE.md](docs/SHADER_PIPELINE.md)** — How GLSL shaders are assembled and sent to the GPU
- **[docs/NODE_GRAPH.md](docs/NODE_GRAPH.md)** — Node graph system: node types, hybrid chains, compiler, animation, serialization
- **[docs/RENDERING.md](docs/RENDERING.md)** — Cone tracing, adaptive sampling, cinematic pipeline, colouring, deep zoom and deep precision (float-float), and the test harnesses
- **[docs/INTERACTIVE_RENDER.md](docs/INTERACTIVE_RENDER.md)** — The viewport scheduler: bounded steps, the cost model, what a dive does to it
- **[docs/FEATURES.md](docs/FEATURES.md)** — EnhancedSlider, dice randomizer, morph crossfade, custom shader editor, boolean ops
- **[docs/EXPORT.md](docs/EXPORT.md)** — VR/360, tiled rendering, AOV export, mesh export, video encoding, release build
- **[docs/AUDIO_REACTIVE.md](docs/AUDIO_REACTIVE.md)** — Spectrum analysis, beat detection, mappings, offline export
- **[IDEAS.md](IDEAS.md)** — Roadmap and the ideas that were tried and rejected

---

## License

Fractaliz3r is released under the
[PolyForm Noncommercial License 1.0.0](LICENSE): free to use, study, modify and share for any
noncommercial purpose. Commercial use requires a separate license from the author.

NVIDIA's DLSS library, and the part of its SDK linked into `dlss/fzdlss.dll`, are not covered by
that license: NVIDIA's own applies ([dlss/README.md](dlss/README.md)).
