# Interactive rendering: the viewport scheduler

How the viewport is rendered while the user works: what runs on which thread, what a
request is, how a heavy scene stays interruptible, and how the preview picks its size.
Exports and harnesses do not go through this; they use the synchronous engine calls.

## The problem it solves

The viewport has two jobs that fight each other: show *something* within a frame of every
input, and refine to full quality when the user stops. Before 3.2.2 the two were spread
over three threads and a set of flags (a shared `cancelled`, `rendering`, `needsRender`,
`isHighQualityActive`, "skip the completion check on the first iteration because the
sample count is only cleared on the GL thread"), a fixed-rate scheduler, and calls from the
JavaFX thread that waited on the GL thread. The fluidity work of 2026-09-11 made it fast
but added heuristics on top (a per-run cancel flag next to the shared one, a first-image
rule, a threshold of two slices, strip probes). This design replaces all of it with one
owner and one policy.

## Threads

| thread | does | never does |
|---|---|---|
| JavaFX | builds a `SceneSnapshot` from the params and posts it; receives `ViewportEvent`s | wait for the GL thread |
| GL (`GLSLEngine-Thread`) | every GL call; runs the scheduler's steps as short tasks between other GL work | anything longer than one step without yielding |
| callers of exports and harnesses | `renderStill`, `exportToPNG`, ... : synchronous engine calls, as before | run while the scheduler is not paused |

The scheduler does not own a thread. Each step is one task submitted to the GL executor,
and the step reschedules the next one. Synchronous GL work from other threads (an export,
a harness, a resize) interleaves between steps and waits at most one step. There is no
`ProgressiveRenderer` thread and no cross-thread `.get()` on the interactive path.

The step reschedules itself with `GLSLEngine.enqueue`, never with `post`: `post` runs its
task inline when called from the GL thread, and until 2026-11-09 the next step therefore
ran inside the one before it. A whole preview and refinement was one executor task; the
pending request is checked at every step, so camera moves and sliders still preempted at
once, but anything else posted to the GL thread waited for the end of the job: a Ctrl+click
focus pick during a refinement read its depth seconds late (`FocusPickProbe`: ~725 ms on a
light scene, the length of the refinement on a heavy one), and a `pause()` before an
export waited the same. A probe (below) is such a task: it waits at most one step. At most one step is ever queued (`stepQueued`, an `AtomicBoolean`
shared by requests, the step itself, the refine timer and `resume`), so a request does not
start a second chain of steps.

## Vocabulary

- **SceneSnapshot**: everything a render needs, frozen on the JavaFX thread: program key,
  program source and defines (the engine compiles only if it does not hold exactly that
  source), the uniform map without the size-dependent `pixelRadius` (derived from the
  height actually rendered), the material SSBO data, the viewport size, the scene's
  preview ceiling (`previewScale`) and fast-shading flag, the sample targets, and with deep
  precision the programs to compile instead when that one does not (`fallbacks`: the deep
  entry in double when the program has it in float-float, then the scene in float).
  Immutable.
- **Request**: "the scene is now this snapshot; show it". `ViewportScheduler.request()` is
  the only entry point from the UI. The latest request wins; earlier unstarted ones are
  dropped (coalescing).
- **Job**: the work for one request, as a sequence of bounded **steps** (about
  `STEP_BUDGET_NS`, 30 ms, of GPU work each):
  - `CompileJob`: waits for the preview's program, in 2 ms steps: the driver compiles on its
    own threads (docs/SHADER_PIPELINE.md, Variants). The refinement's program and the
    probe's are started at the same time; a `RefineJob` waits for its own the same way,
    with the preview on screen.
  - `PreviewJob`: renders `previewSamples` samples at the size the cost model chooses
    for the budget, first image after the first step.
  - `RefineJob`: renders `fullSamples` samples at the full viewport size and full quality;
    an image every `IMAGE_INTERVAL_NS` (200 ms) and at the end.
- **Policy**, in one place (`ViewportScheduler.step`):
  1. a newer request preempts a `RefineJob` at any step boundary;
  2. it preempts a `PreviewJob` only once that job has emitted its first image, so a
     stream of requests faster than one sample still shows images instead of cancelling
     every sample before it lands;
  3. it preempts a `CompileJob` at any step: the driver goes on with the build, which is
     found done or under way when a request needs it;
  4. when a `PreviewJob` completes and no request arrives for `REFINE_DELAY_NS` (400 ms),
     a `RefineJob` for the same snapshot starts; `refineNow()` skips the wait (Space). Asked
     while a compile or a preview runs, the request is kept and the refinement follows that
     preview at once: it used to be dropped, which left a heavy scene (the labyrinth, whose
     preview alone takes a second) on its preview when Space came too early and auto full
     quality was off;
  5. `pause()` drops the current job and ignores requests until `resume()`, which replays
     the last request. Exports and the explorers pause the scheduler.

## Steps and the cost model

`CostModel` keeps, per program key, two nanoseconds-per-pixel estimates: one for preview
shading and one for full quality, exponentially averaged from every completed step; at
full quality it also fits the last eight steps as `latency + pixels * perPixel` (below). It
answers three questions:

- **Preview size**: the largest scale, at most the scene's `previewScale`, whose one
  sample fits the budget. Quantised to 1/32 of the viewport with a dead band so
  consecutive frames share a framebuffer.
- **Samples per step**: how many whole samples fit the budget (at most 8).
- **Rows per strip**: when one sample exceeds the budget, how many rows of it fit, never
  more than twice the previous strip (the rows at the top of an image are sky and say
  nothing about the fractal below: a first strip of 16 sky rows once sized the next one
  at the whole remaining frame), and never fewer than carry the strip's latency's worth
  of work (below).

Estimates are keyed by program name plus a hash of the program source: every node graph
is compiled under the same name, and keying by name alone made a heavy scene inherit the
estimate of the light one it replaced.

Every GPU submission also costs a fixed round trip (`STEP_OVERHEAD_NS`, ~2.5 ms measured:
107 strips of a 60 ms sample took 345 ms), so the planner aims at `budget - overhead` and
never cuts a strip below `MIN_STRIP_WORK_NS` unless a single row is dearer than that.

**A strip also costs a latency that does not shrink with its size.** A strip lasts as long
as its slowest ray, and on the labyrinth at 1080p that is about 100 ms whatever the strip
(`StripCostProbe`: the whole 1080-row sample 6.9 s, 5.2 s without the crystal's emitter
sampling; as 12 fenced strips 7.2 s, as 36 strips 10.4 s). Planned from a per-pixel cost
alone the scene was cut into strips of a few rows, each paying the latency for a few
milliseconds of work, and a sample took over 300 s instead of 7 (`ResponsivenessProbe`: not
one sample in 600 s): the labyrinth "never converged", and until its first sample landed
the viewport kept the preview (2026-09-12, reported as "stuck on the preview"; the first
version's answer, one row as the floor because "a ray costs what it costs", was the wrong
one). So the full-quality cost is fitted as `latency + pixels * perPixel` by least squares
over the last eight steps (a fit holds once the window spans two sizes and the cost grows
with the size; until then, a strip that stayed within the slice doubles so the fit gets its
second size), and a scene whose fitted latency is a quarter of the slice or more is
*latency-bound*: its strips are planned to `STRIP_CEILING_NS` (five slices, 300 ms) instead
of the slice, with hysteresis so the fit's drift does not flap the plan. On the labyrinth at
1080p a strip then carries about 30 rows, a sample costs about 11 s instead of over 300, and
300 ms is what a camera move waits for while the scene refines. Two things were tried and
are not it: a floor of one latency's worth of work per strip gave 200 ms strips and 16 s
per sample, because on this scene a strip's tail grows with its size (the slowest of more
rays), so the fit made from small strips reads a small latency and the floor was satisfied
by small strips; and taking the fitted latency out of the slice's budget cost Albedo 0.39
(about 5 ms of latency, 280-300 ms per sample) 7 % for nothing, so the slice's work is
still planned as before and a throughput-bound scene keeps its 60 ms strips.
`CostModelTest` simulates both scenes; the trace of the plan is
`-Dfractalizer.debugRender=true` on `ResponsivenessProbe`.

**A camera that dives makes every estimate stale (2026-11-12).** The owner zoomed into a
Mandelbulb with deep precision and the display driver reset (its two-second watchdog,
`nvlddmkm` event 153), taking the application with it. Down a dive the cost grows fast and
in jumps: past ~1e-10 the deep estimate goes from float-float to double (several times the
cost), and past what double resolves the rays stop converging and take all their steps. The
full-quality estimate dates from the last refinement that finished, maybe decades higher,
and the latency fit mixes steps taken at different depths. `ViewportDiveProbe` drives the
real scheduler down a ladder of cameras (a request, then the refinement's first steps) and
reports each rung's longest step against its plan. Before: whole samples planned within the
60 ms slice ran 2-5 times it at 320x180 by 1e-8, and the probe itself reset the driver a
rung later. Now:
- a step that cost more than twice its prediction resets the estimate to it
  (`CostModel.record`, `JUMP`), preview and full quality alike, the fit window included;
- each refinement draws its first sample in strips, the first 1/64 of the frame, whatever
  the estimate says, and whole samples only once a sample was measured;
- no strip is planned past what the dearest row seen in the job allows in
  `STRIP_CEILING_NS`: rows differ (sky, surface, rays that never converge), and strips
  planned on the frame's average ran 7 times the slice.

Down to 1e-15 at 320x180 the longest step is now 294 ms (4.9 times the slice), path traced
at 160x90 164 ms; what is left is the latency of the slowest pixel (a first strip of two rows
already costs 200-300 ms past 1e-9), which does not grow with the viewport. The preview is
left as it was: its estimate is the previous frame's, and the largest jump between two
frames, the switch to double, is about six times its 30 ms. The refinement on Albedo 0.39 is
unchanged (`ResponsivenessProbe` 1280x720: 127-130 ms a sample against 135-137 before).

## The engine's part

`GLSLEngine` gains a small sample-slicing API used only on the GL thread:

- `beginSample(uniforms)` opens a sample and fixes its per-sample uniforms (the `time`
  uniform included, so every strip belongs to the same sample);
- `drawRows(y, h)` draws a scissored band of the open sample. The strips of one sample
  are separate GL tasks and a readback or a resize may run between two of them, so the
  engine tracks whether the pass is still bound (`touchGLState()` in every other pass)
  and binds it again only then: the first version assumed the state survived and drew its
  strips into the default framebuffer, the second bound the pass before every strip and
  paid 2-4 ms of GPU time each for it (`StripCostProbe`);
- `commitSample()` counts the sample; `discardSample()` marks the accumulation for a
  clear (a partial sample must never be shown, and the viewport only reads frames between
  samples for the same reason). Both disable the strips' scissor whatever `passBound`
  says: a GL task posted between the last strip and the discard (a palette upload on a
  preset load, an SSBO update) clears `passBound`, and a scissor left on clipped every
  clear and every whole sample after it to the last strip's rectangle. That was the
  "bands after a preset load" of 2026-09-11; `bindAccumPass` and `clearAccumulation`
  disable it too, and `BandedSampleProbe` has the case;
- `fence()` returns a `GpuFence` whose `await()` drains the GPU up to it, and `timer()` a
  `GpuTimer` (a `GL_TIME_ELAPSED` query) that gives the GPU time of a step for the cost
  model. Every step waits for its own fence. **A sync between two draws costs the tail of
  the draw before it**, 5 to 10 ms on a heavy scene: `StripCostProbe` on Albedo 0.39 at
  1080p draws a 190 ms sample as 36 fenced strips in 380 ms, and keeping one or two strips
  in flight, with or without a flush, changes nothing, while 36 strips in one submission
  cost the same as the whole sample. So the price of interruptibility is one tail per
  sync, and the slice length is what bounds both that price and the resume latency:
  previews use `STEP_BUDGET_NS` (30 ms), the refinement `REFINE_SLICE_NS` (60 ms, about
  10-20 % on the heaviest scene, where 30 ms cost up to 60 %).
- `probe(programKey, uniforms, w, h, rays)` asks the scene's own program where up to eight
  rays from the camera land: the distance along each ray, and the scene's estimate at the
  camera (its clearance). A ray is either the view's ray through a screen point
  (`screenRay`) or a world direction (`directionRay`). It is the one source of every
  distance the app needs:
  - the focus pick: the ray through the clicked pixel;
  - the auto speed (`DiveSpeed`): the ray along the move (nothing crossed) and the centre
    ray (the pace: backing out climbs as fast as diving in descends, not by the free space
    behind).

  A copy of the estimator on the CPU would hold for one fractal type at a time; the probe
  holds for any fractal, graph, hybrid chain or custom shader. In the shader
  (`raytracer.glsl`, `main`), `probeMode` swaps the pixel's ray for `probeRay[i]`, skips
  adaptive sampling and path tracing, and leaves right after the view's own primary march,
  writing `(distance or -1, clearance, steps, hit)`. The clearance is the march's first estimate, at the camera (`gMarchStartDE`). The
  probe takes the same path as the view rather than calling the march or the estimator once
  more, because each call site is another copy of it for the compiler
  (`ShaderCompileProbe`: the 15 built-ins 163.4 s against 163.3 s). The read is synchronous and costs about
  0.3 ms. That is not a frame of latency, because every viewport step awaits its fence, so
  the GPU is idle when the probe runs. A probe may land between two strips. It calls
  `touchGLState()` and resets `probeMode`, so the rest of the sample is drawn as before
  (`BandedSampleProbe`). The controller's `probe(uv, onResult)` freezes a snapshot and
  answers null while the scene's program is not compiled yet. The probe has a program of its
  own, built ahead by the scheduler; asked before it is done, the probe waits for it.
- `readDepthAt` (now only for the harnesses: the reference depth of the image) may land
  between two strips of a sample. It calls `touchGLState()` like every other pass, or the
  rest of the sample was drawn into the default framebuffer (`BandedSampleProbe` has the
  case). With adaptive sampling a converged pixel stops drawing, so the depth comes from the
  variance image (`.a` the drawn samples' depth sum, `.b` their count), not from the
  accumulation's alpha over the global sample count. That read 75 % short late in a
  refinement, and the focus pick used it until 2026-11-09.
- `readViewportFrame()` runs the post-process and returns a `ViewportFrame` (BGRA bytes,
  size, sample count), converted to a JavaFX image by the listener on the JavaFX thread.
  Read as bytes straight from the display framebuffer (8 ms at 1080p; the float readback
  plus two passes over two million pixels was 40-70). The refinement reads a frame every
  200 ms or five readbacks' worth, whichever is longer, and only between samples.
- `ensureProgram(key, source, defines, uniforms)` compiles only if the engine does not already
  hold exactly that source under that key with the variant that draws `uniforms`, so the editor and the startup task asking for the
  same scene compile it once.
- `ensurePhotonProgram(key, source, defines, uniforms)` and `setCausticPhotons(side)`: with caustics
  on, the snapshot carries the photons per sample, the compile job builds the scene's
  photon program next to the scene program, and the engine follows every sample (whole,
  in `renderSamples`, or sliced, at `commitSample`) with one photon pass and its splat into
  the accumulation (docs/RENDERING.md, Caustics). A preview scales the count with its size
  and skips it when it drops path tracing.

The accumulation state (`sampleCount`, `needsReset`) is touched on the GL thread only.
`renderSamples` (whole samples in one call) stays for exports, through `ExportSampler`, which
uses it and the same slicing in steps of ~300 ms waited for one by one (docs/EXPORT.md).

## DLSS while moving

Optional, off by default (Quality panel, "DLSS while moving (RTX)"). With it on, a request is
answered by a `ReconstructJob` instead of the ordinary preview: one noisy sample of the final
render, drawn small (a third, half or two thirds of the viewport's side), which DLSS Ray
Reconstruction cleans and enlarges to the viewport's size. When the camera rests the
refinement takes over, and its images are held back until 32 samples, when they are cleaner
than the one on screen. Exports never use it.

- **The program** is the scene's own under `#define GUIDES` (`ShaderSwitches.GUIDE_JITTER` among
  the uniforms asks for it): beside the colour it writes the normal and roughness, the diffuse
  and specular albedo, the depth and the motion of each pixel since the previous image. While
  it compiles, the ordinary preview is shown.
- **The bridge**: `engine/RayReconstruction` calls `dlss/fzdlss.dll` (`native/dlss`), which hands
  the OpenGL textures to CUDA and to NVIDIA's library. `fzdlss.dll` is in git
  (`native/dlss/README.md` says how to build it again: Visual Studio and the CUDA toolkit, the
  rest is downloaded; it needs no Visual C++ runtime); NVIDIA's `nvngx_dlssd.dll` is not, and `native/dlss/fetch.ps1`
  downloads it (`dlss/README.md` says why). Without either the checkbox is greyed and nothing
  else changes.
- **The history** goes on while only the camera moves (`Reconstruction.sameScene`); any other
  change starts it again, so a slider leaves no trail, and shows a first image each time.
- **The size** follows the measured cost (`Reconstruction.chooseScale`). The first sample is drawn
  in 16 strips, each waited for, only to know that a whole one is safe: its time is not taken
  for the cost, since waiting after every strip multiplies it (352 ms for a sample of 33 in the
  Cathedral, which was then judged too heavy and never reconstructed).
- **Its rays** stop within a pixel of the image shown, not of the small one they are drawn in
  (`pixelRadius` for the viewport's height). With the small one's pixel, shapes swelled and fine
  relief was never reached: 3 to 5 dB further from the full render, to save 0 to 15 % of the time.
- **The depth of field** comes after: a denoiser wants every pixel sharp, so the sample is drawn
  through a pinhole and `lens.glsl` (`GLSLEngine.applyLens`) blurs the result from the depth
  guide, with the scene's own lens: aperture, focus, blades, squeeze, cat's eye, colour fringe,
  tilt. What is seen in a mirror or through glass is blurred as the surface in front of it is.
  Touching the lens keeps the history, so a focus is pulled live.
- **Every other effect** goes through unchanged; `EffectParityProbe` holds that: each effect on
  and off, what it changes in the moving image against what it changes in the full render.
- **What keeps the ordinary preview**: panoramas, the debug views, and a view whose sample takes
  over 150 ms even at a third of the size; the status bar then says that DLSS is paused.
- **Deep precision** works with it: the motion of a point is made of its distance from the camera
  and of the camera's move, both small numbers, never of positions, so it stays exact however
  deep (measured down to 1e-13). Depths are given as they are: multiplying them back to about one
  changed nothing. A path-traced sample costs far more down there (the Cathedral 11 images/s at
  1e-6, a Mandelbox about 7, a Julia bulb too heavy); classic shading stays at 20 to 38. A jump
  longer than the view's depth is drawn in strips again, since the cost may be a hundred times
  what it was (`ReconstructionProbe ... at=3..1e-6 jump`: 420 ms at worst).
- **What it costs in fidelity**: the finest grain. Glass is blurred, most of all while a slider
  moves, since what is seen through it has no guides of its own.

`ReconstructionProbe` drives all this as the app does and compares each image with a still.

## The status bar

Every image carries a `ViewportEvent.Frame`: the size it was drawn at, whether it is path traced
and whether the scene is, what DLSS did, the precision it was made with. `ui/components/StatusBar`
shows that, so it tells what was done and not what is ticked: "DLSS paused: view too heavy",
"Path tracing at rest only", "Deep unavailable". Green works, amber is held back, red failed,
grey is off; the tooltips say more. The images per second are counted, over the last second.

## Events

`ViewportListener` receives, on the JavaFX thread:

- `onImage(ViewportImage)`;
- `onStatus(ViewportStatus)`: `COMPILING`, `PREVIEW`, `REFINING(samples, target)`,
  `DONE(samples, elapsed)`, `ERROR(message)`, `PAUSED`.

Nothing is stringly typed; the status bar renders these.

## What the app keeps

An `AnimationTimer` still runs, because some producers are per frame: keyboard navigation,
a camera flight, timeline playback, the turntable, the audio-reactive uniforms, the HUD.
Each of them changes the params and calls `requestRender()`, which now builds a snapshot
and posts it; nothing polls a `needsRender` flag or a `lastRenderTime`.

## What is deleted

`ProgressiveRenderer`, `RenderProgress`, `renderSampleBanded`, the controller's
`renderPreview` / `renderFull` / `cancelRender` / `isRendering`, `deferForCompile`, the
`SceneCompile` thread, `compileNodeGraphAsync`, the compile listener and its strings,
`adaptivePreviewScale`, `lastMaterialSSBO`, `lastNodeGraphSource`, the app's `needsRender`
/ `lastRenderTime` / `isHighQualityActive` / `RENDER_DELAY_MS` / `HQ_DELAY_MS`, and the
node editor's own GPU compile (it generates the GLSL for its label, marks the scene dirty
and requests; the `CompileJob` compiles once and a driver error reaches the editor's label
through `showGpuError`).

Exports, stills and the mesh evaluator pause the viewport around their engine use
(`pauseViewport` / `resumeViewport`, nestable), which also closes a race the old loop had:
a still export ran while the preview loop kept resizing the engine.

## Proof

- `NavigationFluidityProbe` and `DeferredCompileProbe` drive the new API (docs/RENDERING.md
  § Since 3.2.2 for the numbers); `SliderFluidityProbe` drives it through the app's own
  panels, in a window.
- `BandedSampleProbe` checks the slicing API: strips give the same sample to the bit, a
  discarded sample leaves nothing behind, a depth read or a probe between two strips loses
  nothing.
- `FocusPickProbe` checks the probe:
  - on a sphere, against the exact intersection: hit or miss right on every ray, within
    0.31 of a pixel's footprint of the surface, clearance exact to 4e-8;
  - on a scene, against the depth its own image accumulated: median 0.01 %;
  - its cost: 0.3 ms idle;
  - a pick made during a refinement comes back in 18-35 ms.
- `DiveProbe`: a dive with the auto speed on any scene at 60 frames a second, the probe's
  readings logged, a still at each decade. It never crosses the surface, and at a dial of
  0.1 it closes a decade every 60 frames down to 1e-6 on the Julia bulb, the Mandelbox
  (detail camera) and the Labyrinth. Below that the float camera position stops following
  the double one and the dive slows, safely; double precision in the shader is § 4.2 of
  docs/DEEP_ZOOM_HANDOFF.md. The speed follows the free distance along the move, not the
  estimate at the camera. That estimate is a lower bound, 3800 times too low at the
  Mandelbox's default camera, and a speed tied to it froze the camera there.
- `RenderRegression check`, `ExportAfterPreviewProbe`: exports unchanged to the bit.
- `ResponsivenessProbe`: the refinement's throughput and image cadence.
- `StripCostProbe`: what a sample costs as strips against whole, on the GPU, per sync
  pattern; the measurement behind the slice lengths.
