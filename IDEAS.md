# Ideas

Creative feature ideas for Fractaliz3r. Status: IDEA (not started), IN PROGRESS, DONE, REJECTED.

---

## Completed

| # | Feature | Notes |
|---|---------|-------|
| 1 | Unified Node Graph UI | Primary interface, replaced FractalPanel sliders |
| 3 | Erosion Simulation | Per-node via EffectNode (cracks, hydraulic, thermal) |
| 4 | Boolean Operations (CSG) | Union/Intersect/Subtract/Morph in CSGNode |
| 5 | Moss / Lichen Growth | Per-node via EffectNode |
| 6 | Multi-Fractal Nesting | CSG operation in CSGNode |
| 7 | Crystallization | Per-node via EffectNode (Voronoi) |
| 8 | Primitive SDF Nodes | 11 primitives as PrimitiveNode in graph |
| 9 | Domain Distortions | 7 modes in TransformNode |
| 10 | Cone Tracing | Pixel-aware adaptive epsilon |
| 11 | Per-Node Materials | MaterialNode with SSBO, per-node PBR overrides (color, roughness, metallic, IOR, emission) |
| 12 | IFS Base Primitive | 5 shapes (Sphere, Box, Octahedron, Torus, Rounded Box) |
| 23 | Spectral dispersion through glass | One wavelength per path, Cauchy index, CIE tint; off by default and bit-exact when off. Presets PRISM_GEM and PRISM_LENS. See docs/RENDERING.md § Spectral dispersion |
| 25 | Caustics from the sun | The scene compiled once more as a photon tracer, one photon pass per sample splatted into the accumulation, emission importance-sampled from a map of where the glass is; off by default and bit-exact when off. Presets CAUSTIC_BALL and CAUSTIC_LENS. See docs/RENDERING.md § Caustics |
| 30 | One small program per variant | The raytracer's switches written as constants: scenes open in seconds, same image. See docs/SHADER_PIPELINE.md § Variants |
| 31 | DLSS while moving | Optional, RTX and Windows: the final light during a move, with depth of field and deep precision. See docs/INTERACTIVE_RENDER.md |
| 32 | A status bar about the image on screen | What was drawn, and why something is held back, rather than what is ticked |
| 33 | Films as presets | Nineteen animated `FILM_*` scenes in their own tab, played and exported by the app. See docs/EXPORT.md § Animated Presets |
| 36 | Export to Shadertoy | Any scene but caustics, HDRI and deep precision, as three tabs to paste, with a camera the viewer moves. See docs/EXPORT.md § Shadertoy |
| 38 | Curved space and solids in the loop | Ten steps: honeycombs of the 3-sphere and of hyperbolic space (120-cell, 600-cell, {5,3,4}, {6,3,3}), Kleinian groups, spherical mirrors, shells, tiles, a smooth box fold, an inversion anywhere, and a ball, a pipe or a box added at every pass. Fifteen chains, nine scenes. See docs/NODE_GRAPH.md § Shapes in the loop |
| 37 | What a PNG can hold | Its own scene (drop the image on the window to get it back), a transparent background, 16 bits per channel. See docs/EXPORT.md § What a PNG Can Hold |
| 39 | Films cleaned by DLSS | Every frame of an exported animation cleaned with what the frames before it saw, at its size or drawn at half of it. See docs/EXPORT.md § Films Cleaned by DLSS |
| 40 | A formula that says what it is made of | `surface()` in a custom formula: colour, light given off, roughness and metal point by point; `gRayKind`, `// @finest`. See docs/FEATURES.md § Custom Shader Editor |
| 41 | The aurora | A sixth computed sky, animated. See docs/RENDERING.md § Cinematic Rendering Pipeline |
| 42 | The sliders of a formula in the timeline | Each `float` a custom formula declares with `@param` is a track, and a number Variations may nudge. `FILM_NOEL_MAKING` grows its fir with one. See docs/FEATURES.md § Custom Shader Editor |
| 43 | Branches | A step whose every branch is the whole shape again: firs, ferns, horns, ammonites, garlands, snow crystals, by its curl. Six chains, a recipe of its own in Discoveries. See docs/NODE_GRAPH.md § Branches |

## Rejected

| # | Feature | Reason |
|---|---------|--------|
| 2 | Fractal Portals | Implemented and reverted — visually uninteresting |
| 20 | Raymarched Reflections | Already covered by path tracing |
| 28 | Careful march steps ("Thin Detail") | A surface that frays into streaks of sky up close is the march jumping thin blades (measured, 2026-11-13: the step ignores the hit test's width and a fractal's estimate is steeper than a distance beside a blade). A careful step within a few pixel footprints of a surface, as a Quality checkbox, gave the surface back and was reverted the same day at the owner's request: twice the time in classic shading, one more option, and the viewport's path-traced refinement stopped arriving. **Lowering the fudge factor is the answer.** Do not re-suggest a change to the march step, nor extending a ray's step budget |
| 15 | Droste Effect | Implemented as a post-process (fb9e3f9, 2026-09-11), judged and reverted the same day: a picture-in-picture spiral is a gimmick that adds nothing to a fractal renderer. Do not re-suggest |
| 34 | Moving the engine from OpenGL to Vulkan (or CUDA) | Measured on 2026-12-22 on one path-traced BoxBulb kernel, RTX 5070 Ti, 1920x1080: Vulkan compiles it in 67-81 ms and draws a sample in 3.2 ms, CUDA in 571-576 ms and 9.5 ms (189-215 and 4.1 with fast math), and OpenGL compiles the same kernel in about 100 ms. So the long compiles were this project's shader, not OpenGL: cured in 4.0.0 (`ShaderSwitches`). DLSS works from OpenGL through CUDA. If the question returns, Vulkan is the one to try; measure again with the cards and drivers of the day. The bench, a small throw-away Rust program running one Slang kernel on both, was not kept |

---

## Open Ideas

### 27. Colour that holds through a zoom (the owner's request, 2026-11-13: the next subject)

In the owner's words: zooming in or out gives more colour, or none, or one ugly flat colour.
He does not like how colouring works so far. Nothing has been changed yet.

What is known (docs/RENDERING.md, "Coloring Modes" and "Why a frame reads as a single tone";
`ColorDemo`, `ColorProbe`): modes 0 to 8 colour from orbit traps and put one hue on an object;
modes 9 to 12 are scale-invariant and put several. The scene he was looking at
(a Mandelbulb, mode 0) is in the first group. An orbit trap is a quantity of the whole orbit:
across a view a thousand times smaller it barely varies, so the palette lookup lands on one
entry.

**Measured, 2026-12-11 (`ColorZoomLab`, his Mandelbulb scene, mode 0, 1920x1080, a ladder
from 10 down to 1e-5): the last sentence of the paragraph above is wrong.** The view spans about half the palette
at every rung (52 % at the whole object, 46 % at a zoom of a million). What happens instead:

- the lookup moves by 7 to 12 % of the palette from a pixel to its neighbour, at every zoom
  and at 144p, 720p and 1080p alike: the colour is noise at the pixel's scale, and the eye
  reads the mean of half the palette, an olive beige;
- the colour is read at the ray's hit point, and how near the set that point is changes
  with the zoom: the orbit escapes after 3 iterations of 15 at the whole object, 10 up
  close. Mode 0 darkens with that count and whitens with the point trap, so the whole
  object is pale and a detail darker;
- the rim light at 0.15 (the scene's value, 0.03 in the shipped presets) takes a fifth to
  nearly half of the saturation.

Tried and ruled out: laying the palette over what the view spans (existing Color Strength
and Palette Shift, the sheet's last row) lowers the saturation. Tried as a temporary patch,
removed: reading the colour two pixel footprints before the surface halves the
pixel-to-pixel step at middle zooms and leaves the saturation where it was; alone it is
not enough, and it changes every image of modes 0 to 8, so it could only be an option.
Not tried: a fourteenth mode that keeps of the orbit the iterations whose pattern is the
size of the view. The report shown to him: claude.ai/artifact/MDeJcpXe4dHisvFPVNNmTM. He
has to say whether a place should keep its colour through a zoom or every view be coloured,
and whether the new mode is worth a prototype. He also asked that whatever is built be
judged on large images, not thumbnails. Do not build before he has answered.

**2026-12-25: he allowed work on colours again and asked for a prototype on the Mandelbulb.**
Tried and dropped: a fourteenth mode that reads the traps in front of the surface, at 4 %,
15 % or 50 % of the view's half height back along the ray (`ColorZoomLab`, his scene,
1920x1080, three distances, classic shading: see below). The colour step between neighbouring pixels falls by 25 to
42 % and the patches of colour grow a little, but the picture stays pastel: the final
saturation does not rise, up close the view turns one pale green, and at the strongest
setting the whole object loses nearly all its colour. Not worth a mode; do not build it
again as it was.

What the same run showed again is the rim light: from 0.15 to 0.03 the final saturation
goes from 0.21 to 0.31 at a middle distance and from 0.19 to 0.31 up close, and the shadows
come back. A new scene now starts at 0.03 (`AbstractFractalParams.NEW_SCENE_RIM`; 74 of the
80 shipped presets are at 0 or 0.03, and a `.frac` without the value still loads at 0.15).

**All of that is classic shading, and it was presented to him as more than it is.**
`ColorZoomLab` switches path tracing off, and the rim light exists in `shade()` only. His
scene is path traced, as every new scene is: rendered as the app shows it (`GalleryRender`),
it is the same image to the pixel at a rim of 0.15 and of 0.03. So every figure of this
section, those of 2026-12-11 included, describes the classic image, the one the app shows
while the camera moves, and not the still image he judges. What the new starting value does
for a path-traced scene is bring the moving image nearer the still one; nothing more.

**The path-traced image is another picture, and it has not been studied.** His scene path
traced is dark, in olive and brown-pink bands with large black areas, at a mean saturation
of 0.55 where it is lit; the classic image of the same camera is pale pastel at 0.2. Before
anything else is tried on colour: render the image as the app shows it, say in which
shading every picture was made, and look at the light (sky brightness, exposure) before the
palette. Not tried: the whitening in modes 0 to 5 (`applyMaterial` mixes the palette colour
toward a highlight by `structural * 0.9`, nearly half way on his scene), which the path
tracer's albedo goes through as well.

### 29. The README's pictures (the owner, 2026-11-13: "a bit rotten, we will redo them")

Seven new worlds were added on 2026-12-23 (coral, bones, nautilus, rings, jade, nova, caged star);
the older pictures are still to redo, after the colouring (§ 27), since they show it. They come from
`GalleryRender` (`docs/gallery/*.jpg`, 1280x720, 256 spp). Ask him which ones he finds poor
before rendering: no showcase on the prism, and he does not want to be asked for an artistic
direction, so propose a set and show it.

### 35. Autofocus, as in the Shadertoy export (the owner, 2026-12-24: "to think about")
**Status:** IDEA

On Shadertoy the focus follows the surface in the middle of the view while the camera moves, and
the aperture follows that distance so the blur keeps its look (`CAMERA` in `ShadertoyExport`). The
owner liked it there and may want it in the app.

An autofocus with an f-number was tried here once and rejected: aiming at a hole moved the focus
(docs/DEEP_ZOOM_HANDOFF.md). So it would have to be a box, off by default, that a hole in the
middle of the view does not fool: several rays around the centre through the probe and the nearest
group of them kept, a focus that glides to its new distance instead of jumping, and the last one
kept when nothing is in front. Ctrl+click and the sliders stay as they are.

### 14. New Fractal Formulas
**Status:** MOSTLY DONE — Mandelorus done; the rest of the list that could be written as a
sequence of maps now lives in the hybrid step library (39 step types, HybridPresets), reachable
without writing a formula. Amazing Surf, Benesi (T1 fold and mag transform), Kaliset,
Pseudo-Kleinian, Riemann Sphere, octahedral and icosahedral KIFS, the cosine bulb, per-iteration
rotation, twist, plane and kaleidoscope folds, and per-step iteration gating came in the same
batch. Still needing real new maths: Phoenix needs the previous z (the chain state is one
vector), MandelBolic / Appell / Borromean new step types.

Exotic fractal types to expand the formula library:
- ~~Mandelorus~~ — DONE
- ~~**Buffalo**~~ — DONE as a hybrid chain (Bulb -> Abs Fold -> Add Seed), no shader needed
- ~~**BoxBulb**~~ — DONE as a hybrid chain (Bulb -> Box Fold -> Add Seed); also ships as presets/HYBRID_BOXBULB.frac
- ~~**Tetrabrot**~~ — its 3D section is the `QUAT_SQUARE` step (Quaternion Julia chain); the
  bicomplex 4th component is dropped, so the full 4D set is not it
- **Phoenix** — Phoenix Julia set in 3D
- ~~**MarbleMarcher**~~ — DONE as a hybrid chain (Menger Fold -> Rotate), no shader needed
- **MandelBolic** — Hyperbolic 3-space extension (Poincaré-Ahlfors)
- **Appell** — Appell Polynomials / Clifford Analysis, skeleton-like patterns
- **Borromean** — 3 interlocking complex planes, tetrahedral symmetries
- ~~**JuliaMorph**~~ — DONE as a hybrid chain (Complex Power -> Twist -> Add Seed, Julia mode)

### 16. Procedural Texturing
**Status:** IDEA

UV mapping for fractals with multiple modes: Orbit Trap, Iterations, Radial, Z-Depth, Angle, Normal, Decomposition, Potential Log-Log, Green's Flow. Multiple layers with blend modes. Big scope — would replace the current coloring system.

### 17. Sonification
**Status:** IDEA

Generate sound from fractal geometry. Logarithmic spiral probe sampling, maps distance field to frequency/harmonics. Niche — inverse of the existing audio-reactive system.

### 18. Parameter Modulation (LFOs)
**Status:** IDEA

Internal LFOs to modulate any parameter in real-time. Sine/triangle/square/noise waveforms with rate, gain, offset. Independent from audio-reactive system. Relatively simple — similar to existing animation track system but free-running.

### 19. Drawing / Measurement Tools
**Status:** IDEA

2D overlay for measuring distances, circles, rectangles on the fractal surface. Useful for understanding scale and structure. Niche.

### 21. Camera Collision (Surface Avoidance)
**Status:** IDEA

Prevent the camera from entering the fractal surface during navigation. Evaluate DE at the camera position each frame (GPU readback or CPU-side approximation) and clamp movement so the camera stays outside the surface. Could work as a toggle: "Collision Mode" checkbox. Useful for cinematic fly-throughs where accidentally going inside the fractal breaks the view.

Approaches:
- **GPU readback**: Render a 1-pixel DE query at camera pos, read back with `glReadPixels` — accurate but 1-frame latency
- **CPU-side DE**: Re-implement a simplified DE on CPU — fast but must stay in sync with GPU shader
- **Raycast ahead**: March a short ray in the movement direction, stop before hitting surface — natural "sliding" along the surface

### 22. Discoveries Tab Follow-ups
**Status:** IDEA (parked 2026-09-11; the tab itself, Prospect and Breed, shipped in 3.2.0)

What the Discoveries tab of the Presets & Chains browser still lacks, in the order to do them:

1. **Save from the tab.** A discovery only survives by being loaded, then saved as the scene.
   A button on the tile that writes the `.frac` straight into a discoveries folder, with its
   thumbnail.
2. **Name discoveries.** They are FOUND_01, CHILD_03. A readable name derived from the chain
   (its step types), editable by the user, written into the `.frac` and shown on the tile.
3. **Lineage history.** Keep the successive generations of a breeding run, know which parents a
   child came from, go back to an earlier generation. Turns Breed from a draw into a selection
   tool.
4. **IFS recipe.** The recipe without a seed rarely renders anything visible (the per-recipe
   count says so on every run). Fix in the grammar, not in the score.
5. **Novelty.** The rule "canonical signature = fold and power steps only" lets variants of
   known families through. Refine once the rest is there.

Do 1 and 2 together: small, and without them discoveries are lost.

### 23b. The Labyrinth preset, as judged

The user's verdict (2026-09-12), kept so it is not re-argued: the labyrinth is far too heavy
for what it shows ("elle n'en vaut pas la peine, elle n'est pas extraordinaire comme je
l'avais espérée, ça ne ressemble en fait à rien"), and it stays shipped for now. It is the
heaviest preset by far (6.9 s a sample at 1080p, 5.2 s without the crystal's emitter
sampling; 400 ray steps through a Menger maze with staircases and a crystal), and it is what
exposed the viewport's two defects with heavy scenes (docs/INTERACTIVE_RENDER.md). If it is
reworked, the brief comes first: a feeling, one visual reference, what the viewer does in it.

Measured in December 2026 (one sample at 320x180): 117 ms as shipped, 31 ms without the erosion of
the walls, 9 ms without the erosion and the three staircases. The erosion is also what makes its
grain change with the last bit of a float. While moving it keeps the ordinary preview, being too
heavy for DLSS. The owner asked to rework it or remove it; the proposal is no erosion and cheaper
stairs with the same look, and to remove it if DLSS still cannot follow. Not started.

### 24. One Material Model (global material = the default material)
**Status:** IDEA (parked 2026-09-11, raised by the user; a large reflection, not to be started on the side)

Properties added since, global for lack of the unified model, to move over when it comes:
the spectral dispersion (2026-09-11) and the glass's haze (2026-09-12), both in the Material
panel next to the IOR.

Today a scene has two material vocabularies: the global material of the Material panel (the
surfaces with no node, `matId` −1) and the `MaterialNode` of the graph (overrides per subtree
through the SSBO, a sentinel for "inherit"). The model is sound as long as both sides carry the
same properties, and they drift: IOR is per node, spectral dispersion (added the same day) is
global only, so its checkbox lives in the global panel while the glass of the prism presets is
a node. The user looked for it in the node.

Rule until then: a new material property exists on both sides (global + node with an inherit
sentinel) or is clearly global by nature.

Direction when it is opened: the global material becomes literally a *default material*, the
same record and the same editor component as a `MaterialNode`, one list of fields for the UI,
the `.frac` and the SSBO (the default material could be slot 0). Then a property cannot exist on
one side only, by construction.

### 26. Caustics Follow-ups, and one light transport for every light
**Status:** IN PROGRESS (the photon pass shipped after 3.2.2; the light list and emitter
sampling followed, see docs/RENDERING.md § Emitters sampled directly)

The direction decided on 2026-09-11: caustics must work from any light, the sun, a beam, the
extra light, an emissive primitive, and the split rules (a photon lands only after glass, metal
below roughness 0.1, direct light by the path tracer and light after glass by the photons) are
to be replaced by MIS between the path tracer and the light tracer, both drawing from one
light list, media included; then merging (VCM) for caustics seen through glass. The
acceptance scene is a white beam through a prism fanning into a spectrum. Everything
bidirectional compiles in under its own define: the fast path stays byte-identical. Steps:

1. the light list and emitter sampling with MIS in the path tracer (done);
2. a beam light (a directional light confined to a cylinder), and the additional light
   fixable in the world (done);
3. the photon pass emitting from every light of the list, with MIS weights in both tracers
   in place of the split rules (done; BidirProbe is the proof);
4. the medium: the beam scattered along camera rays, photons scattering in the fog past a
   glass (done; see docs/RENDERING.md § The medium);
5. a triangular prism primitive and the beam-through-prism preset (done: PRISM_BEAM, the
   acceptance scene, see docs/RENDERING.md § The acceptance scene).

Done since: the gather for a caustic seen through glass (a hash grid over the pass's photon
vertices, gathered at the first matte vertex reached through glass; BidirProbe's window scene),
photons from the point and spot lights, and (2026-09-12, the prism judged unreal) the beam's
glow seen by every path segment after a bounce (the prism's faces reflect and refract the
beam, the slab glows next to it) with the beam fading along its way in the fog; then, the
same night, the beam's path following perfect mirrors analytically (the photon pass hands
that light over) and the glass's haze, which shows the beam and its fan inside the prism
(docs/RENDERING.md § The glass's haze), and the beam's halo, the second scattering in the
fog, unbiased with equiangular sampling (§ The halo). Still open: the emitters' light in
the fog before a glass, photons from the sky (not needed), and the emission square's
extent and centre by hand.

The follow-ups the photon pass alone leaves open (kept for the record):

1. **Seen through glass.** A photon lands only where the camera sees it directly, so the
   focus of a lens right behind it is hidden. The fix is a gather: keep the landed photons in
   a spatial structure and let the path tracer's diffuse vertices reached through glass read
   them (a photon map, with its radius and its bias). Large.
2. **The extra light.** Photons leave the sun only. The spot or area light needs its own
   emission (a cone, a disk) and the same bookkeeping.
3. **The metal threshold.** Below roughness 0.1 the photons reflect, above it the path tracer's
   NEE stands; between 0.1 and 0.3 that NEE is partly clamped, so smooth-but-not-mirror metal is
   under-lit either way. A MIS-style split by roughness instead of a threshold.
4. **The emission square.** Extent and centre are set by hand. The bounds of the specular
   nodes of the graph would set them.

