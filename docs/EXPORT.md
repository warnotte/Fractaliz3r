# Export & VR Features

Detailed documentation of all export capabilities in Fractaliz3r.

---

## VR & 360 Export

- **360 Equirectangular Projection**: Render full spherical panoramas compatible with VR headsets.
- **Automatic Metadata Injection**:
    - **Photos**: Injects Google Photo Sphere (XMP) tags into JPEG and PNG files via `ImageWriterHelper`.
    - **Videos**:
        - Uses **ExifTool** (if available in PATH) to automatically inject spherical metadata into MP4 files.
        - Provides a fallback guidance system with links to official Google tools if ExifTool is missing.
        - Includes a silent audio track to ensure YouTube/Facebook VR processing.
- **Multi-format Export**: Support for high-quality PNG and JPEG (95% quality).
- **Standard VR Presets**: 2048x1024 (2K) and 4096x2048 (4K) 2:1 aspect ratio presets.

---

## What a PNG Can Hold

Three boxes under *Export Image…*, for the image export only (an animation's frames are plain
images). `ImageOptions` carries them to `RenderController.exportImage`; `exportToPNG` is the same
export with none of them. A JPEG can hold none, and the end of the export says so when
transparency or 16 bits had been asked for.

**Keep the scene in the image** (ticked at the start). The PNG carries the text File > Save writes,
animation included, compressed in an `iTXt` chunk of its own (`SceneInImage`, keyword
`Fractaliz3r scene`), a few kilobytes that no image program shows. File > Load takes such a PNG, and
a `.frac` or a PNG dropped on the window loads the same way (`FractalConfigManager.load` looks at
the file's first bytes, not at its name).

- Sites and messengers often write the pictures they are sent again, and the scene is lost: the file
  itself has to be given. An image without a scene is refused with that explanation.
- The image gives its scene to whoever has the file. Untick the box to give the picture alone.
- An environment map is named, without its folder, both when writing (a path tells whose machine it
  was) and when reading (an image from a stranger must not choose a place on this machine or on a
  network). If the file is not in the `hdri` folder, the status bar names it.
- The chunks are read by `SceneInImage`, not by ImageIO, which cuts a long text short.

**Transparent background.** A sample whose camera ray meets nothing adds nothing, and alpha is the
part of the pixel's samples that met the scene, so an edge, a thin branch or a blur of the lens is
as soft as in the ordinary image. The colour is the scene's alone (straight alpha, what PNG
expects): no trace of the sky on the edges, on any new background.

- `ShaderSwitches.COVERAGE` in the render's uniforms adds `#define COVERAGE` to the program;
  `postprocess.glsl` divides by the samples that met the scene (`transparentBackground`). Ordinary
  programs do not change.
- What is a surface stays: the sea, a floor. The sky, and the light in the empty air (fog, beams,
  the glow of bloom outside the object) go. Glass stays opaque, with the sky seen through it.
- Where the scene covers the whole pixel, the colour is the ordinary image's.

**16 bits per channel.** 65536 levels in place of 256, for retouching without bands; the file is two
to five times larger. The dither follows (1/65535 in place of 1/255).

`ImageOptionsProbe` checks all of it on the GPU, on any scene, tiles and panoramas included.

---

## Tiled Rendering

Automatic tile-based rendering for exports exceeding 4096px in any dimension. The image is split into MAX_TILE_SIZE (4096px) tiles, each rendered independently with proper UV remapping via `tileOffset`, `tileScale`, and `fullResolution` shader uniforms, then assembled CPU-side. Transparent to the user — same export UI, progress bar spans all tiles linearly. Presets up to 16K (15360x8640) and 360 8K (8192x4096). Bloom may have minor seams at tile boundaries (invisible at 4096px tiles).

---

## Depth/Normal AOV Export

Export auxiliary render passes (AOVs) for compositing in After Effects, Nuke, etc.

- **Render modes** already exist in shader: `RENDER_MODE_NORMALS` (1) and `RENDER_MODE_DEPTH` (2).
- **postprocess.glsl**: Early return for `renderMode != 0` — raw data passes through without any post-processing.
- **Export**: `RenderController.exportAOV(File, int renderMode)` — 1 sample only (deterministic), supports tiled rendering.
  - Depth (mode 2): 16-bit grayscale PNG (`TYPE_USHORT_GRAY`)
  - Normals (mode 1): 8-bit RGB PNG
- **UI**: "Depth Map" and "Normal Map" checkboxes in ExportPanel. Files saved as `{name}_depth.png` / `{name}_normal.png`.
- **Animation**: Per-frame AOV passes exported alongside beauty frames (`frame_00000_depth.png`, etc.).

---

## GPU-Accelerated 3D Mesh Export

Export fractal geometry as 3D meshes (OBJ, glTF/GLB, PLY) using GPU-accelerated distance field evaluation. Uses the same GLSL fractal shaders as the renderer — 100% fidelity, zero CPU DE code.

- **Architecture**: `evaluator.glsl` renders each Z-slice as a fullscreen quad, outputting `vec4(color, distance)` per grid point. Colors are computed GPU-side via `applyMaterial(factors, pos, normal, rayDir)` — same palette/coloring pipeline as the renderer (all 13 coloring modes available; geometry-based modes 9–12 use dummy normal/ray in evaluator context). `MarchingCubes.java` processes slices via a `SliceProvider` functional interface.
- **Grid alignment**: `evaluator.glsl` uses `gl_FragCoord` integer coordinates with a `gridResolution` uniform to map pixels to exact grid positions (`i/(gridResolution-1)`), matching the Marching Cubes grid formula.
- **Normals from distance grid**: Computed via central differences on already-evaluated distance values (4-slice sliding window: z-1, z, z+1, z+2). No CPU DE calls.
- **Colors**: Vertex colors computed entirely GPU-side (palette lookup + coloring modes in `evaluator.glsl`). Interpolated between cube corners in `MarchingCubes.java`. Zero CPU coloring code.
- **Formats**: OBJ (vertex colors), glTF 2.0 binary (.glb), PLY binary (point cloud, 28 bytes/vertex).
- **Adding a new fractal**: GPU mesh export works automatically — no Java code needed. `FractalEvaluator.java` has been deleted.

---

## Shadertoy

**File > Export to Shadertoy…** writes the scene as the three texts Shadertoy takes, each with
its Copy button and how full its tab would be (Shadertoy takes 20 010 characters in a tab):

| Tab | Holds | iChannel0 |
|-----|-------|-----------|
| Common | the formula, the settings as constants, what does not depend on the screen | |
| Buffer A | the render: one more sample per frame, added to the ones before | Buffer A |
| Image | the average so far, through the app's own display pass | Buffer A |

With the moving camera (the box at the top of the window, on by default), Buffer A also takes
**Keyboard** in iChannel1. Without it the mouse still turns the camera.

**It is the app's program, not another one.** `ShadertoyExport` takes the text the engine
compiles, and three classes do the work without a GPU or an outside tool:

- `ShaderReducer` parses it, writes the uniforms as constants, cuts the branches they close,
  and keeps what `main` reaches: 220 000 characters become 17 000 to 38 000, names unchanged. A
  scene still too long has its numbers written in place, its operations that do nothing
  removed, and its spaces.
- `EsslWriter` writes the result in GLSL ES 3.00 (WebGL 2), with the conversions that language
  asks for.
- Two textures have no place there: the gradient becomes a table of the points that matter,
  the blue noise a hash of the pixel.

The material and light tables (SSBO) become constant arrays. The display pass goes through the
same reducer, so exposure, tone map, saturation, grading, vignette, grain and sharpening
follow; bloom and the lens dirt are left out, and the window says so.

**Refused, with the reason:** caustics (a second pass over the scene), Deep Precision (no
doubles in WebGL), an HDRI sky, a control view (normals, depth...), a custom shader (it is GLSL
already). A film exports the frame on screen.

**The camera there** (`CAMERA` in `ShadertoyExport`) is the app's: drag to look, arrows, Page Up /
Page Down, Q / E, and R to come back to the exported view. Shadertoy keeps nothing between two frames but
the last picture, so the first three pixels of Buffer A's bottom row hold it: the place and whether it
just moved, the turn, then the mouse, the size of the view and the focus. The Image tab shows the row above
in their place. Each move starts the average again, so the picture is grainy while it moves.
A key covers a share per second of the free distance along the move and in front of the view (the scene's
own estimate marched from the camera), so it slows down near the surface and does not cross it; it stops
0.0002 away, where a float has no digits left for a pixel. With a lens the focus follows what is in front
and the aperture its distance. The camera stays when the view changes size. A scene with no room left for all
this (`LABYRINTH`, `TEST_TILT_SHIFT`) keeps the fixed camera, and the window says so.

**Compile time is the browser's.** On Windows it goes through Direct3D, which copies a function at
every place it is called. The raytracer calls the scene's estimate from 17 to 29 places;
`refineSurface` and `calcNormal` are therefore written another way in the export (`ONE_CALL`), the
same arithmetic with one call in a loop. **When these two change in `raytracer.glsl`, that text must
follow**: a test fails until it does. The Erosion, Crystal and Moss effects stay the slow ones, and the window says so.

Measured in Chrome on Windows (2026-12-24, 800x450, RTX 5070 Ti, a cold cache), the 40 presets that go, the films
aside: 38 draw the app's picture, within the grain where no bloom is left out; 32 of them compile in under 6 s, the
nautilus in 18 s, `TEST_EFFECTS` (the three effects) in 53 s, and most draw a sample in 1 to 30 ms. `ALBEDO_039`
(59 calls to the erosion) and `LABYRINTH` crash the tab.

`ShaderReducerTest` and `ShadertoyExportTest` export every built-in formula and every hybrid chain
and check the text; the browser itself is not part of the tests.

## Video Encoding

Automatic MP4 creation via FFmpeg (H.265 HEVC) with `+faststart` for web optimization.

## Animated Presets (the Films tab)

A film is a preset: a `.frac` whose `animation` block holds the timeline. The shipped ones are named
`FILM_*` and have their own tab in Presets & Chains (Ctrl+B): click one, press Play in the timeline,
export it from the Export tab. Loading a scene without an animation empties the timeline, and so does
loading a chain or a discovery, which have no film of their own (the film of the scene before stayed on
them: its camera path, its sun, and it was saved with them); keyframes set by hand go the same way, and the
status bar says that the timeline was emptied. A scene without a film also stops the film that was playing,
which has nothing left to play; a film loaded while another plays goes on playing, from its own beginning.
Play at the end of a film that does not loop starts it again, and the Play button follows the timeline
whatever stopped it (a film that ended by itself left it on Pause). A panel that cannot show a value of the
scene is named once in the status bar and the others are refreshed all the same (`Refreshable.refreshAll`):
its exception used to leave a film's frame before it was drawn, at every frame, and would have left a scene
half loaded, the film before it still on the timeline.

- **No film without its preset.** The film harnesses (`DiveFilm`, `MorphFilm`, `FlightFilm`, `RaysFilm`, `LaserSweep`)
  write the preset first, then render from it; `PresetFilm` renders any animated `.frac` the way the
  Export tab does. The application's export and the harness give the same pixels.
- `FILM_REEL_*` are the shots of the social-network reel, `_V` the vertical ones: export those at
  "1080x1920 (Vertical)", the others at 1920x1080. The field of view is vertical, which is why the two
  formats need their own framing.
- `tools/reel/montage.py framesDir outDir` cuts the exported shots together, with titles and a
  soundtrack synthesised by `tools/reel/music.py`: French and English, with and without music.
- `FILM_RAYS_*` are the shots of the film of the sun's rays: a day inside the Cathedral (56 s, from dawn
  to moonrise, the sun, its colour and the air moving on the timeline) and seven other worlds, each against
  its own sun. 60 frames a second; export them at 2560x1440 with DLSS cleaning, 4 samples (without the
  cleaning the air stays grainy). They play in the viewport as they are, with their rays: they are saved with
  *Keep the air in the fast preview* (Quality), classic shading with the air, on any card. *DLSS while moving*
  gives the path-traced image of the video instead; the coral star is too heavy for it and stays in its fast
  preview, and so does the Endless Vault in a large viewport (see docs/RENDERING.md, *What plays in the
  viewport*). `tools/reel/rays_montage.py out.mp4 fr|en|none shotDir[@first-last][#KEY] ...`
  cuts their frames together: a dissolve between shots, a title, each world named once, the signature at
  the end. `music=yes` has `tools/reel/rays_music.py` write the soundtrack (synthesised: a drone, a chord for
  each shot that changes on the cut, bells picked from it), a `.wav` given instead is taken as it is, and
  without either the film is silent. The run ends with the encoder's exit code.

---

## Films Cleaned by DLSS

*DLSS cleaning* (Export tab, Animation; an RTX card on Windows, off by default) has DLSS Ray Reconstruction
clean every frame of a film with what the frames before it saw (`render/CleanFilm`). Four to eight samples per
pixel then do what took hundreds, and the image does not boil from one frame to the next.

- **A frame is several passes** spread over its time (samples / 2, at most 8). Each averages a few samples through
  one point of the pixel, is cleaned, and the passes the shutter is open for are averaged: the motion blur is made
  of clean images. The lens is applied after the cleaning, as in the viewport. Twelve passes come before the first
  frame, which has none to learn from.
- **Drawn at half size**, DLSS brings the picture to the whole from the passes' different points of the pixels: a
  3840x2160 film for the samples of a 1920x1080 one. Compared on the same frames, it holds more detail than the
  1920x1080 film cleaned at its own size.
- **What it does not take**: 360 views, control views and frames over 4096 pixels are exported without it. It loses
  the finest grain, as in the viewport; a still is better served by its samples.
- `PresetFilm preset.frac outDir 3840x2160 4 clean=0.5 shutter=360` does the same from the command line; `from=`
  and `to=` draw a part, which may start a few frames early for DLSS to know the movement when the part begins.
- **To stop `PresetFilm`**, put a file named `STOP` in its output folder: it finishes the frame it is on, lets go of the
  GPU and says which `from=` goes on. Do not kill it, nor run two at once: the display driver may not survive it.

---

## Export Steps (the driver's watchdog, and why a bar can lie)

Every export and in-memory render (stills, tiles, animation frames, motion blur, AOVs,
`renderStill`, the depth AOV the explorer reads) draws its samples through
`render/ExportSampler`, in **steps of at most ~300 ms of GPU work**, each waited for before
the next is sent:

- whole samples, as many as fit the step, when a sample is cheaper than the step;
- otherwise one **strip** of rows of a sample (the viewport's slicing:
  `GLSLEngine.beginSample` / `drawRows` / `commitSample`, the same sample to the bit, which
  `BandedSampleProbe` checks);
- the cost is learned as the render goes: the first sample is cut into strips from 1/64 of
  the image, doubling, never past what the dearest row seen so far allows (the top rows are
  often sky); each strip leaves its cost per row, so the next sample is cut where its rows
  add up to the step; once a whole sample fits, samples go whole;
- a render of the same program at the same size may start from the last one's cost per
  sample, only when that was under 1/16 of the step, and for one sample before measuring
  again (the uniforms may have changed everything: path tracing on, a camera gone deep).

**Why.** Windows resets the display driver when the GPU does not answer within two seconds
(TDR, `nvlddmkm` event 153), and an application drawing on the GPU at that moment may not
survive it. Exports used to hand the GPU eight whole samples per GL task with no wait. At
depth in double that is seconds: PrecisionLab reset the driver nine times in three minutes on
path-traced rungs (320x180 at 6+ spp), and the same Mandelbulb at 1e-6 in classic shading,
960x540 at 4 spp (0.95 s a sample, four in one task), reset it twice in two runs of the old
code; through the sampler the same export is 20 steps, the longest 300 ms, and no reset.
`ExportWatchdogProbe` exports a scene (colour and normals) and prints what the sampler did:
steps, strips, the longest step. Do not test a change to the sampler on something whose
whole sample takes seconds: if the cutting is broken, that is what resets the driver.

**Why a bar can lie.** `engine.renderSamples()` issues GL commands and returns;
`runOnGLThread` waits for them to be **issued**, not for the GPU to finish. Left alone, an
export loop pushes every batch into the driver queue far faster than it drains, so progress
reports submissions rather than work: on a 2600x1600, 128-sample export the bar reached 100%
after 0.07 s of a 26 s render. The old loops waited only when `width x height x samples` was
large, so a small but expensive export still lied (ALBEDO_039 at 1080p, 16 samples: 100% at
0.06 s of 3.0 s). Every step now ends in a wait, and the progress is the work done, rows of a
sample in strips included: 100% at 2.98 s of 3.15 s.

**What the waits cost.** A sync costs ~2.5 ms plus the tail of the draw before it. Against
300 ms steps that is ~4% on ALBEDO_039 at 1080p (190 ms a sample, so one per step; 3.02 s
before, 3.15 s now) and nothing measurable on the 480x270 benchmark (`RenderRegression
bench`: 390 ms before, 337 ms after, the order of the runs is the difference). A
latency-bound scene pays more per strip (the labyrinth at 1080p, ~100 ms of tail per strip,
INTERACTIVE_RENDER.md), the price of never holding the GPU for seconds.

`test/ExportProgressProbe` measures the gap between the first 100% report and the moment the
export actually completes, for both the still and the animation-frame paths.

---

## Visual Regression Test

A headless rendering test (`TiledRenderTest.java`) that exports the same Mandelbulb scene at multiple resolutions. **Run this after any shader or rendering pipeline change** to verify no visual regression.

```bash
mvn compile exec:java -Dexec.mainClass="org.fractalizer.test.TiledRenderTest"
```

Outputs PNGs to `out/test_output/` (gitignored). After running, **read the images with the Read tool** to visually verify:
- `01_1920x1080_reference.png` — baseline, no tiling
- `02_4096x4096_boundary.png` — boundary case (exactly MAX_TILE_SIZE)
- `03_5000x2000_2x1tiles.png` — 2x1 tiles (X exceeds threshold)
- `04_8192x4096_2x1tiles.png` — 2x1 tiles (360 8K preset size)
- `05_7680x4320_8K.png` — 2x2 tiles (8K preset)

What to check: fractal centered, correct aspect ratio, no tile seams, no Y-flip, background continuous across tiles.

---

## Building a Release

Three layers, each on top of the previous one.

### 1. jlink image

```bash
mvn -Prelease clean javafx:jlink package -DskipTests
```

Creates a self-contained runtime in `target/image/` with the launcher script `bin/fractaliz3r.bat`.
The `release` profile adds two steps to `package`: it extracts the LWJGL native DLLs (glfw.dll,
lwjgl.dll, lwjgl_opengl.dll, lwjgl_stb.dll) from their classifier jars into `bin/`, and patches the
launcher to pass `-Dorg.lwjgl.librarypath`. Without them the image works on the build machine
(LWJGL finds its DLLs in the temp cache left by earlier runs) and crashes on any machine that never
ran LWJGL. The steps live in a profile because they assume the image exists: bound unconditionally,
a plain `mvn package` failed on the missing launcher script.

Zipping `target/image/` is already a portable distribution; no Java needed on the target.

### 2. jpackage: portable folders and the Windows installer

`jpackage` (part of the JDK) wraps the image in a native launcher with the icon, a version, and
either a plain folder or an `.msi`. The data folders the app reads from disk, `hdri/` and
`presets/`, are handed to it as `--input`: they land next to the launcher config (`app/` on
Windows, `lib/app/` on Linux) and the app finds them through `-Dfractalizer.data=$APPDIR`
(`org.fractalizer.config.DataDirs`; a folder in the working directory still wins, which is what a
checkout relies on).

```bash
mkdir -p target/extras && cp -r hdri presets target/extras/
# Windows only: DLSS while moving (NVIDIA's library is downloaded, not in git)
powershell -ExecutionPolicy Bypass -File native/dlss/fetch.ps1 && cp -r dlss target/extras/

# Windows, portable folder: target/portable/Fractaliz3r/Fractaliz3r.exe — no extra tools needed
jpackage --type app-image --dest target/portable \
  --name Fractaliz3r --app-version 4.3.0 --vendor "Renaud Warnotte" \
  --description "Real-time cinematic 3D fractal renderer" \
  --runtime-image target/image --module Fractaliz3r/org.fractalizer.Launcher \
  --icon src/main/resources/icons/fractaliz3r.ico --input target/extras \
  --java-options '-Dorg.lwjgl.librarypath=$ROOTDIR\runtime\bin' \
  --java-options '-Dfractalizer.data=$APPDIR'

# Windows installer: same command with --type msi, --license-file LICENSE and the Windows
# options; needs WiX 3 (candle/light) on the PATH
#   --win-menu --win-shortcut --win-dir-chooser --win-per-user-install

# Linux, portable folder: target/portable/Fractaliz3r/bin/Fractaliz3r (the image was built on Linux,
# so the release profile copied the .so files instead of the DLLs)
jpackage --type app-image --dest target/portable \
  --name Fractaliz3r --app-version 4.3.0 --vendor "Renaud Warnotte" \
  --description "Real-time cinematic 3D fractal renderer" \
  --runtime-image target/image --module Fractaliz3r/org.fractalizer.Launcher \
  --icon src/main/resources/icons/fractaliz3r_512.png --input target/extras \
  --java-options '-Dorg.lwjgl.librarypath=$ROOTDIR/lib/runtime/bin' \
  --java-options '-Dfractalizer.data=$APPDIR'
```

Things to know about the result:

- `dlss/` travels with its `README.md` and NVIDIA's licence, which is what that licence asks for,
  along with NVIDIA's name on the splash screen and in Help > About (`ui/Credits`). A commercial
  release would have to be announced to NVIDIA first.
- The runtime image is copied whole into `runtime/` (Windows) or `lib/runtime/` (Linux), natives
  included, so the LWJGL library path must point there. `$ROOTDIR` and `$APPDIR` are expanded by
  the launcher; the launcher script's `%~dp0` trick from step 1 does not apply because the native
  launcher never runs it.
- `--license-file` is an installer option: jpackage refuses it for `--type app-image`.
- The launcher reads `app/Fractaliz3r.cfg` (`lib/app/` on Linux); if a start-up option ever needs
  changing after the fact, that file is where it lives.
- A version for the MSI is three numbers with the last one below 65536; a date does not fit.

### 3. GitHub release

`.github/workflows/release.yml` runs the two steps above on a Windows runner and on a Linux runner
when a `v*` tag is pushed (WiX is installed with Chocolatey on Windows), then a third job attaches
`Fractaliz3r-<version>-windows.zip`, `Fractaliz3r-<version>.msi` and
`Fractaliz3r-<version>-linux.tar.gz` to the release for that tag:

```bash
git tag v4.3.0
git push origin v4.3.0
```

Before the tag, the version goes in `pom.xml` and in the README's badge.

The tag is the version. A manual run of the workflow (`workflow_dispatch`) builds the same files
with version `0.0.<run number>` and keeps them as workflow artifacts instead of publishing a
release; that is how a change to the build is checked before a tag. Before pushing a tag, the
PowerShell step can be parsed locally
(`[System.Management.Automation.Language.Parser]::ParseFile`) and the portable build run against
`target/image`; both take seconds, a failed run on GitHub takes minutes.

### 4. The Linux build under WSL2: a smoke test, not a workstation

Measured on 2026-09-10 (Windows 11, RTX 5070 Ti, driver 616.56, WSL 2.9.8 / WSLg 1.0.79,
Ubuntu 24.04 with its Mesa 25.2 packages), with the tarball of a manual release run.

- **Launch it with `GALLIUM_DRIVER=d3d12 ./bin/Fractaliz3r`.** Left to itself, Mesa 25 under
  WSLg picks llvmpipe (software GL): `glxinfo -B` says `llvmpipe`, the app compiles one shader
  per 65 s on the CPU and keeps about 1.2 GB per program. With the variable, `glxinfo -B`
  says `D3D12 (NVIDIA GeForce RTX 5070 Ti)`, OpenGL 4.6.
- **Rendering on the GPU is as fast as on Windows.** `RenderRegression bench` through the
  bundled runtime (`lib/runtime/bin/java -Dorg.lwjgl.librarypath=lib/runtime/bin
  -Dfractalizer.data=lib/app -m Fractaliz3r/org.fractalizer.test.RenderRegression bench`,
  from a folder where `out/` may be written): Mandelbulb 25 ms against 15 ms native,
  path-traced Mandelbulb 77 against 120, Menger 20 against 19, Mandelbox 31 against 33.
- **Every shader compile costs about 50 s** (GLSL to DXIL in Mesa, then the NVIDIA D3D12
  compiler) where the NVIDIA OpenGL driver on Windows takes 7-10 s cold and 30 ms from its
  disk cache. Up to 3.2.1 the fifteen kernel programs compiled at startup: fifteen minutes,
  twelve gigabytes, and an OOM kill in a 32 GB VM that also hosted a GitLab container.
  Startup now compiles the initial scene only.
- **The first draw of a program costs up to 90 s more.** `ResponsivenessProbe` at 1280x720,
  24 samples, path traced: longest tick 88 s, then a mean of about 300 ms per batch,
  against 126 ms and 97 ms on Windows. The D3D12 pipeline state is built at first use.
  So every structural change to a scene (a preset, a graph edit, a chain) is followed by
  two to three minutes of black viewport.
- **JavaFX falls back to its software pipeline** ("System GPU doesn't meet the es2 pipe
  requirement", seen with `JAVA_TOOL_OPTIONS=-Dprism.verbose=true`): the UI and the viewport
  image are composited on the CPU, QuantumRenderer at 70 % of a core.
- **Resizing the window from the Windows side killed the process** with glibc's
  "double free or corruption (!prev)", inside the Mesa/GTK stack, not in Java.
- Framebuffer reallocation (`ResizeProbe`) is fine: 3 ms either way, same as Windows.

Verdict: WSL2 proves the tarball launches, compiles and renders on the GPU; it cannot judge
interactivity. Validate that on a native Linux box with an NVIDIA or AMD driver.
