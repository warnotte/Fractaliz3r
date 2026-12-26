package org.fractalizer.ui;

import javafx.application.Platform;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import org.fractalizer.engine.ShaderSwitches;
import org.fractalizer.export.ExportImage;
import org.fractalizer.export.ImageOptions;
import org.fractalizer.engine.Camera;
import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.engine.ShaderPreprocessor;
import org.fractalizer.fractals.*;
import org.fractalizer.graph.GraphCompiler;
import org.fractalizer.render.ExportSampler;
import org.fractalizer.render.SceneSnapshot;
import org.fractalizer.render.ViewportEvent;
import org.fractalizer.render.ViewportScheduler;
import org.fractalizer.util.ImageWriterHelper;

import org.fractalizer.fractals.GradientPalette;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * GLSL-based controller for fractal rendering.
 * Uses progressive rendering with accumulation for high quality output.
 *
 * This controller implements RenderController for UI compatibility
 * and uses GLSLEngine instead of OpenCL for rendering.
 */
public class GLSLFractalizerController implements RenderController {

    private final GLSLEngine engine;
    /** Draws every export and in-memory render in steps the driver's watchdog cannot trip on. */
    private final ExportSampler sampler;
    // The viewport: requests in, images and status out. See docs/INTERACTIVE_RENDER.md.
    private final ViewportScheduler viewport;

    private final Map<FractalType, FractalParams> paramsCache = new HashMap<>();
    private FractalParams currentParams;
    private FractalType currentFractalType = FractalType.MANDELBULB;

    // Viewport size (for preview rendering - matches UI)
    private int viewportWidth = 960;
    private int viewportHeight = 540;

    // Export size (for final render and PNG export)
    private int exportWidth = 1920;
    private int exportHeight = 1080;

    private int previewSamples = 4;
    private int fullSamples = 64;

    // Audio panel reference (optional, for audio-reactive uniforms)
    private org.fractalizer.ui.panels.AudioPanel audioPanel;

    // Boolean operations shader state
    private String currentBooleanProgramKey = null;
    private final Map<String, String> preprocessedCache = new HashMap<>();

    public GLSLFractalizerController() throws IOException {
        this.engine = new GLSLEngine(viewportWidth, viewportHeight);
        this.sampler = new ExportSampler(engine);
        this.viewport = new ViewportScheduler(engine, r -> {
            try { Platform.runLater(r); }
            catch (IllegalStateException e) { r.run(); }   // no toolkit (headless harness)
        });
    }

    public void setAudioPanel(org.fractalizer.ui.panels.AudioPanel panel) {
        this.audioPanel = panel;
    }

    /**
     * Bring the engine to a renderable state: the initial scene (a Mandelbulb node graph)
     * is compiled here so the splash screen covers it. That is the only shader compiled at
     * startup. Every fractal type renders through the node graph, so the fifteen stand-alone
     * kernel programs are not needed unless a graph fails to compile; they are built on demand
     * by {@link #ensureBuiltinShader} in that case. Compiling them eagerly cost two minutes
     * on an NVIDIA driver and fifteen minutes plus twelve gigabytes under Mesa's d3d12
     * driver in WSL, for programs that were never activated.
     */
    public void loadAllShaders(java.util.function.BiConsumer<String, Double> progressCallback) {
        if (progressCallback != null) {
            progressCallback.accept("Compiling the Mandelbulb scene...", 0.2);
        }
        setFractalType(FractalType.MANDELBULB);
        activateCurrentProgram();   // the params exist now: compile the scene shader
        if (progressCallback != null) {
            progressCallback.accept("Ready", 1.0);
        }
    }

    /**
     * Compile every stand-alone kernel shader, in enum order, reporting each by name. Not
     * called at startup any more; ShaderCompileProbe uses it to time the built-ins.
     */
    public void loadBuiltinShaders(java.util.function.BiConsumer<String, Double> progressCallback) {
        FractalType[] types = FractalType.values();
        for (int i = 0; i < types.length; i++) {
            FractalType type = types[i];
            if (!hasBuiltinShader(type)) continue;
            if (progressCallback != null) {
                progressCallback.accept("Compiling " + type.getDisplayName() + "...", (double) i / types.length);
            }
            ensureBuiltinShader(type);
        }
        if (progressCallback != null) {
            progressCallback.accept("Ready", 1.0);
        }
    }

    private static boolean hasBuiltinShader(FractalType type) {
        return type != FractalType.CUSTOM_SHADER && type != FractalType.NODE_GRAPH; // no resource file
    }

    /** Compile the stand-alone kernel program of a type if it is not loaded yet. */
    private void ensureBuiltinShader(FractalType type) {
        if (!hasBuiltinShader(type)) return;
        String name = type.getKernelName();
        if (engine.hasProgram(name)) return;
        long t0 = System.nanoTime();
        engine.loadFractalShader(name, "/shaders/fractals/" + name + ".glsl");
        System.out.printf("Built-in shader %s compiled in %d ms%n", name, (System.nanoTime() - t0) / 1_000_000);
    }

    private void loadAllShaders() {
        loadAllShaders(null);
    }

    /**
     * Switch to a different fractal type.
     */
    @Override
    public void setFractalType(FractalType type) {
        if (type == currentFractalType && currentParams != null) return;

        AbstractFractalParams oldParams = (currentParams instanceof AbstractFractalParams afp) ? afp : null;
        
        this.currentFractalType = type;

        // Try to get from cache
        currentParams = paramsCache.get(type);

        if (currentParams == null) {
            switch (type) {
                // All types route through NodeGraphParams with single FractalNode
                case MANDELBULB, MANDELBOX, MENGER_SPONGE, KALEIDOSCOPIC_IFS,
                     POLYHEDRAL_IFS, SIERPINSKI, PSEUDO_KLEINIAN, APOLLONIAN,
                     BRISTORBROT, MANDELORUS, QUATERNION_JULIA_4D, MENGER_ADVANCED,
                     MENGER_SPONGE_TEST, SPHEREFLAKE, KOCH_SURFACE, CUSTOM_SHADER ->
                    this.currentParams = new NodeGraphParams(type);
                case NODE_GRAPH -> this.currentParams = new NodeGraphParams();
            }
            paramsCache.put(type, currentParams);
        }

        // Sync common settings (Path Tracing, Camera, Lighting, Palette) from old state
        if (oldParams != null && currentParams instanceof AbstractFractalParams newParams) {
            oldParams.copyCommonParams(newParams);
        }
    }

    /**
     * Activate the correct shader program (boolean or normal).
     */
    /**
     * Make the engine's active program the one for the current scene, compiling it if the
     * engine does not hold it. Synchronous: this is the path of exports, stills and
     * harnesses, which run off the JavaFX thread. The viewport never calls it: its
     * scheduler compiles from a {@link SceneSnapshot} on the GL thread.
     */
    private void activateCurrentProgram() {
        if (currentParams instanceof NodeGraphParams ngp) {
            String glsl = nodeGraphSource(ngp);
            if (glsl != null) {
                String err = engine.ensureProgram("nodegraph", glsl, nodeGraphDefines(ngp), buildUniforms());
                for (String next : deepFallbacks(ngp, glsl)) {
                    if (err == null) break;
                    // Deep precision: the program does not compile; the deep entry in double,
                    // then the scene in float.
                    System.err.println(SceneSnapshot.isDeep(next)
                            ? "Deep precision in double for this scene (its float-float program does not compile): " + err
                            : "Deep precision is not available for this scene, rendering in float: " + err);
                    glsl = next;
                    err = engine.ensureProgram("nodegraph", glsl, nodeGraphDefines(ngp), buildUniforms());
                }
                if (err != null) System.err.println("Node graph shader error: " + err);
            }
            engine.updateMaterialSSBO(ngp.getMaterialSSBOData());
            engine.updateLightSSBO(lightTable(ngp).data());
            if (engine.hasProgram("nodegraph")) {
                engine.setActiveProgram("nodegraph");
                currentBooleanProgramKey = null;
                activateCaustics("nodegraph", glsl, nodeGraphDefines(ngp));
                return;
            }
            // The graph failed to compile: fall back to the stand-alone kernel below.
        }

        if (currentParams == null) return;   // startup, before any params exist: nothing to show yet

        if (currentParams instanceof AbstractFractalParams afp
                && afp.isBooleanEnabled()
                && afp.getBoolSecondaryType() != null) {
            ensureBooleanShader(afp.getBoolSecondaryType());
            String key = currentFractalType.getKernelName() + "+" + afp.getBoolSecondaryType();
            if (engine.hasProgram(key)) {
                engine.setActiveProgram(key);
                currentBooleanProgramKey = key;
                engine.setCausticPhotons(0);      // the legacy boolean assembly has no photon variant
                return;
            }
        }
        currentBooleanProgramKey = null;
        String key = currentFractalType.getKernelName();
        AbstractFractalParams afp = currentParams instanceof AbstractFractalParams a ? a : null;
        String defines = afp != null ? builtinDefines(afp) : "";
        String source = hasBuiltinShader(currentFractalType) ? engine.loadShaderSource("/shaders/fractals/" + key + ".glsl") : null;
        if (source != null && !defines.isEmpty()) {
            // a define changes the program: built like a graph scene, once per source
            String err = engine.ensureProgram(key, source, defines, buildUniforms());
            if (err != null) System.err.println("Scene shader error: " + err);
        } else {
            ensureBuiltinShader(currentFractalType);
        }
        if (afp != null) engine.updateLightSSBO(lightTable(afp).data());
        if (engine.hasProgram(key)) {
            engine.setActiveProgram(key);
            activateCaustics(key, source, defines);
        }
    }

    /** Caustics need the scene's photon program: compiled when they are on (once per source,
     *  like the scene program), and the engine told how many photons follow each sample. */
    private void activateCaustics(String key, String source, String defines) {
        if (!(currentParams instanceof AbstractFractalParams p) || !causticsActive(p)) {
            engine.setCausticPhotons(0);
            return;
        }
        String err = engine.ensurePhotonProgram(key, source, defines, buildUniforms());
        if (err != null) {
            System.err.println("Photon shader error: " + err);
            engine.setCausticPhotons(0);
            return;
        }
        engine.setCausticPhotons(p.getCausticPhotons());
    }

    /** Caustics are a path-tracing term: on only with path tracing. */
    private static boolean causticsActive(AbstractFractalParams p) {
        return p.isCausticsEnabled() && p.isPathTracingEnabled();
    }

    /** Deep-zoom LOD is compiled in only when enabled: the mutable global it needs is
     *  otherwise read inside every DE loop and blocks constant folding. Emitter sampling
     *  (lights.glsl) only when the graph has an emitter the list can describe. BIDIR, the
     *  photon pass and the path tracer's weights against it, only with caustics on: the
     *  program of a scene without them is what it always was. */
    /**
     * The graph's source as its program is built: the compiled GLSL and, with deep precision
     * on, the scene's double entry after it (DeepSource derives it from the scene's own
     * DE_simple, whatever the graph holds). Null when the graph does not compile. The viewport
     * and the exports both build from here, so a still is the scene the viewport showed.
     */
    private String nodeGraphSource(NodeGraphParams ngp) {
        String glsl = ngp.isDirty() || ngp.getCompiledGLSL() == null ? ngp.recompile() : ngp.getCompiledGLSL();
        if (glsl == null || !ngp.isDeepPrecision()) return glsl;
        String deep = deepEntry(glsl);
        return deep == null ? glsl : glsl + "\n" + deep;
    }

    private String deepFrom, deepBlock, deepDoubleBlock;   // the last translations and the source they came from

    /** The deep entry of a scene source (float-float when it translates, else double),
     *  translated once per source (the snapshot asks every frame). */
    private synchronized String deepEntry(String glsl) {
        if (!glsl.equals(deepFrom)) {
            String common = engine.loadShaderSource("/shaders/common.glsl");
            deepBlock = org.fractalizer.engine.DeepSource.entry(common, glsl);
            // the double entry too when that one is float-float: what is compiled if the driver refuses it
            deepDoubleBlock = deepBlock != null && deepBlock.contains("DE_simple_ff(")
                    ? org.fractalizer.engine.DeepSource.build(common, glsl) : null;
            deepFrom = glsl;
        }
        return deepBlock;
    }

    /**
     * What to compile instead of a deep program the driver refuses, in order: the deep entry
     * in double when the program has it in float-float, then the scene in float. Empty when
     * the program has no deep entry.
     */
    private List<String> deepFallbacks(NodeGraphParams ngp, String program) {
        String floatGlsl = ngp.getCompiledGLSL();
        if (program == null || program.equals(floatGlsl)) return List.of();
        List<String> out = new ArrayList<>();
        String doubleBlock;
        synchronized (this) { doubleBlock = floatGlsl.equals(deepFrom) ? deepDoubleBlock : null; }
        if (doubleBlock != null) out.add(floatGlsl + "\n" + doubleBlock);
        out.add(floatGlsl);
        return out;
    }

    private static String nodeGraphDefines(NodeGraphParams ngp) {
        return (ngp.getDetailLOD() > 0f ? "#define DETAIL_LOD\n" : "")
             + (org.fractalizer.render.LightList.hasEmitters(ngp.getGraphRoot()) ? "#define HAS_EMITTERS\n" : "")
             + builtinDefines(ngp);
    }

    /** The defines every scene may carry: BIDIR with caustics, EXTRA_BEAM when the additional
     *  light is a beam (its draw and its glow in the fog cost a few seconds of compile, so
     *  only a scene with a beam pays them). Nothing otherwise. */
    private static String builtinDefines(AbstractFractalParams p) {
        return (causticsActive(p) ? "#define BIDIR\n" : "")
             + (p.getExtraLightType() == AbstractFractalParams.EXTRA_LIGHT_BEAM ? "#define EXTRA_BEAM\n" : "");
    }

    /** The scene's light table: the graph's emitters, and with caustics on the sun and the
     *  beam the photon pass draws from. */
    private org.fractalizer.render.LightList.Table lightTable(AbstractFractalParams p) {
        org.fractalizer.graph.GraphNode root = p instanceof NodeGraphParams ngp ? ngp.getGraphRoot() : null;
        float[] quat = p.getCamera().getQuaternion();
        return org.fractalizer.render.LightList.build(p, p.getCamera().getPosition(), quat, root, causticsActive(p));
    }

    /** The uniform map a render of the current scene would use, program activated. For
     *  harnesses that drive the engine directly (BandedSampleProbe). */
    public Map<String, Object> buildUniformsForProbe() {
        activateCurrentProgram();
        return buildUniforms();
    }

    private void ensureBooleanShader(String secondaryKernelName) {
        String key = currentFractalType.getKernelName() + "+" + secondaryKernelName;
        if (engine.hasProgram(key)) return;

        // Get preprocessed secondary source (cached)
        String preprocessed = preprocessedCache.computeIfAbsent(secondaryKernelName, k -> {
            String rawSource = engine.loadShaderSource("/shaders/fractals/" + k + ".glsl");
            String stripped = rawSource.replaceAll("#version\\s+\\d+\\s+\\w+", "").trim();
            return ShaderPreprocessor.renameLocalSymbols(stripped, "b_");
        });

        String primaryPath = "/shaders/fractals/" + currentFractalType.getKernelName() + ".glsl";
        engine.loadBooleanFractalShader(key, primaryPath, preprocessed);
    }

    @Override
    public String compileCustomShader(String source) {
        String error = engine.loadCustomFractalShader("customshader", source, buildUniforms());
        if (error == null) {
            engine.setActiveProgram("customshader");
            engine.resetAccumulation();
        }
        return error;
    }

    @Override
    public FractalType getFractalType() {
        return currentFractalType;
    }

    // ------------------------------------------------------------------------------------
    // The viewport. The scene is frozen into a snapshot here, on the caller's thread (the
    // JavaFX thread in the app), and everything after that happens on the GL thread inside
    // the scheduler: compile if needed, a preview sized to the budget, then the refinement.
    // ------------------------------------------------------------------------------------

    /**
     * The current scene, frozen for the scheduler. Null when the scene has no program
     * source at all (a node graph whose code generation failed and no kernel to fall back
     * to), in which case there is nothing to draw.
     */
    public SceneSnapshot snapshot() {
        if (!(currentParams instanceof AbstractFractalParams params)) return null;
        String key, source, defines = "";
        List<String> fallbacks = List.of();
        float[] ssbo = null, lights = null;
        if (params instanceof NodeGraphParams ngp) {
            String glsl = nodeGraphSource(ngp);
            if (glsl != null) {
                key = "nodegraph"; source = glsl; defines = nodeGraphDefines(ngp);
                fallbacks = deepFallbacks(ngp, glsl);
                ssbo = ngp.getMaterialSSBOData();
                lights = lightTable(ngp).data();
            } else if (hasBuiltinShader(currentFractalType)) {
                key = currentFractalType.getKernelName();
                source = engine.loadShaderSource("/shaders/fractals/" + key + ".glsl");
                defines = builtinDefines(params);
            } else {
                return null;
            }
        } else {
            key = currentFractalType.getKernelName();
            if (!hasBuiltinShader(currentFractalType)) return null;
            source = engine.loadShaderSource("/shaders/fractals/" + key + ".glsl");
            defines = builtinDefines(params);
        }
        if (lights == null) lights = lightTable(params).data();
        Map<String, Object> uniforms = buildUniforms();
        uniforms.remove("pixelRadius");   // follows the rendered height: SceneSnapshot.uniformsFor
        float coneTan = params.isConeTracingEnabled() ? (float) Math.tan(params.getFov() * 0.5) : 0f;
        return new SceneSnapshot(key, source, defines, uniforms, coneTan, ssbo, lights,
                viewportWidth, viewportHeight, params.getPreviewScale(), params.isPreviewFastShading(),
                params.isPreviewFog(), previewSamples, fullSamples, causticsActive(params) ? params.getCausticPhotons() : 0, fallbacks);
    }

    /** The scene as it stands now, frozen, to be written as Shadertoy's three tabs by whoever
     *  calls the result, with the camera left to the viewer or not: up to a second of text
     *  work, no GPU. */
    public java.util.function.Function<Boolean, org.fractalizer.engine.ShadertoyExport.Result> shadertoy(String title) {
        SceneSnapshot scene = snapshot();
        var gradient = currentParams instanceof AbstractFractalParams p && p.getCustomGradient() != null ? p.getCustomGradient().copy() : null;
        return camera -> engine.shadertoy(scene, gradient, title, camera);
    }

    /** Whether the engine holds the program of the scene as it stands now (compiled, and
     *  compiled without error): false after a failed compile, or before any. */
    public boolean holdsSceneProgram() {
        SceneSnapshot s = snapshot();
        return s != null && engine.hasProgram(s.programKey(), s.programSource(), s.programDefines());
    }

    /** Which program the engine holds for the scene: "float-float" (its deep entry in
     *  float-float, with the double one for the frames past it), "double" (the double entry
     *  alone), "float" (none, or a fallback after the deep ones were refused), "none". */
    public String heldProgramKind() {
        SceneSnapshot s = snapshot();
        if (s == null) return "none";
        for (SceneSnapshot k = s; ; k = k.next()) {
            if (engine.hasProgram(k.programKey(), k.programSource(), k.programDefines())) {
                String src = k.programSource();
                return src.contains("DE_simple_ff(") ? "float-float" : src.contains("DE_simple_dp(") ? "double" : "float";
            }
            if (!k.hasFallback()) return "none";
        }
    }

    /** The scene changed: show it. Never blocks. */
    public void requestRender() {
        SceneSnapshot scene = snapshot();
        if (scene != null) viewport.request(scene);
    }

    /** Refine the scene on screen now, without the idle delay (Space). */
    public void refineNow() { viewport.refineNow(); }

    /**
     * The environment map a scene names, or none: a bare name is looked for in the hdri
     * folder next to the app (the release ships it), an absolute path is taken as is; a
     * missing file clears the map and says so, so a preset never keeps the map the scene
     * before it loaded.
     *
     * @return false when the scene names a map that is not there
     */
    public boolean applyEnvironmentMap(String name) {
        if (name == null || name.isBlank()) { engine.clearEnvironmentMap(); return true; }
        java.io.File f = new java.io.File(name);
        if (!f.isAbsolute() || !f.exists()) {
            java.io.File inHdri = new java.io.File(org.fractalizer.config.DataDirs.of("hdri"), name);
            if (inHdri.exists()) f = inHdri;
        }
        if (f.exists()) { engine.loadEnvironmentMap(f.getAbsolutePath()); return true; }
        System.err.println("Environment map not found: " + name);
        engine.clearEnvironmentMap();
        return false;
    }

    /** The name a loaded environment map is saved under: its file name when it lives in the
     *  hdri folder next to the app, else its absolute path; null when none is loaded. */
    public String environmentMapName() {
        String path = engine.getEnvironmentMapPath();
        if (path == null) return null;
        java.io.File f = new java.io.File(path);
        java.io.File hdri = org.fractalizer.config.DataDirs.of("hdri");
        if (f.getParentFile() != null && hdri.isDirectory() && f.getParentFile().getAbsoluteFile().equals(hdri.getAbsoluteFile())) return f.getName();
        return f.getAbsolutePath();
    }

    /** Stop the viewport while something else uses the engine (an export, a search);
     *  nestable. {@link #resumeViewport} puts the scene back. */
    public void pauseViewport() { viewport.pause(); }
    public void resumeViewport() { viewport.resume(); }

    public void setViewportListener(ViewportEvent.Listener listener) { viewport.setListener(listener); }

    public ViewportScheduler getViewport() { return viewport; }

    @Override
    public CompletableFuture<Void> exportToPNG(File file, Consumer<Double> onProgress) {
        return exportToPNG(file, fullSamples * 2, onProgress);
    }

    @Override
    public CompletableFuture<Void> exportToPNG(File file, int samples, Consumer<Double> onProgress) {
        return exportToPNG(file, samples, onProgress, () -> false);
    }

    @Override
    public CompletableFuture<Void> exportToPNG(File file, int samples, Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        return exportImage(file, samples, ImageOptions.PLAIN, onProgress, cancelCheck);
    }

    @Override
    public CompletableFuture<Void> exportImage(File file, int samples, ImageOptions asked, Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        ImageOptions options = asked.in(file);
        viewport.pause();
        CompletableFuture<Void> export = (exportWidth > MAX_TILE_SIZE || exportHeight > MAX_TILE_SIZE)
                ? exportTiledToPNG(file, samples, options, onProgress, cancelCheck)
                : exportSingleToPNG(file, samples, options, onProgress, cancelCheck);
        return export.whenComplete((v, e) -> viewport.resume());
    }

    private static final int MAX_TILE_SIZE = 4096;

    // Every export and in-memory render draws its samples through the ExportSampler: steps
    // of at most ~300 ms of GPU work (whole samples, or strips of one that is dearer), each
    // waited for before the next. Eight whole samples per GL task, as before, could hold the
    // GPU for seconds on a deep path-traced view and reset the display driver (its watchdog
    // is two seconds). Waiting on every step also keeps the progress bar on the work done:
    // without the wait the loop outran the GPU by the depth of the driver queue and the bar
    // reached 100% almost at once. Steps are long enough that the wait costs ~1-3 %.

    private CompletableFuture<Void> exportSingleToPNG(File file, int samples, ImageOptions options, Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        return CompletableFuture.runAsync(() -> {
            try {
                engine.resize(exportWidth, exportHeight);
                activateCurrentProgram();
                engine.resetAccumulation();

                Map<String, Object> uniforms = buildUniforms();
                if (options.transparent()) uniforms.put(ShaderSwitches.COVERAGE, 1);

                int exportSamples = Math.max(1, samples);
                sampler.render(uniforms, exportWidth, exportHeight, exportSamples, false, done -> {
                    if (onProgress != null) {
                        double progress = done / exportSamples;
                        Platform.runLater(() -> onProgress.accept(progress));
                    }
                }, cancelCheck::get);

                // Cancelled after loop
                if (cancelCheck.get()) {
                    engine.resize(viewportWidth, viewportHeight);
                    return;
                }

                // Read pixels
                ExportImage image = new ExportImage(exportWidth, exportHeight, options);
                image.put(engine.readImage(options.transparent(), options.deep()), 0, 0, exportWidth, exportHeight);

                // Check for 360 mode
                boolean is360 = false;
                if (currentParams instanceof AbstractFractalParams afp) {
                    is360 = (afp.getProjectionMode() == AbstractFractalParams.PROJECTION_360_EQUIRECTANGULAR);
                }

                // Use helper to write with optional metadata
                ImageWriterHelper.writeImage(image.image(), file, is360, options.scene());

            } catch (Exception e) {
                throw new RuntimeException("Failed to export image", e);
            }
        });
    }

    private CompletableFuture<Void> exportTiledToPNG(File file, int samples, ImageOptions options, Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        return CompletableFuture.runAsync(() -> {
            try {

                int fullW = exportWidth;
                int fullH = exportHeight;
                float fullWf = (float) fullW;
                float fullHf = (float) fullH;

                int tilesX = (fullW + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;
                int tilesY = (fullH + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;
                int totalTiles = tilesX * tilesY;
                int exportSamples = Math.max(1, samples);

                ExportImage fullImage = new ExportImage(fullW, fullH, options);

                for (int ty = 0; ty < tilesY; ty++) {
                    for (int tx = 0; tx < tilesX; tx++) {
                        int tileIndex = ty * tilesX + tx;

                        int tileX = tx * MAX_TILE_SIZE;
                        int tileY = ty * MAX_TILE_SIZE;
                        int tileW = Math.min(MAX_TILE_SIZE, fullW - tileX);
                        int tileH = Math.min(MAX_TILE_SIZE, fullH - tileY);

                        engine.resize(tileW, tileH);
                        activateCurrentProgram();
                        engine.resetAccumulation();

                        Map<String, Object> uniforms = buildUniforms();
                        if (options.transparent()) uniforms.put(ShaderSwitches.COVERAGE, 1);
                        uniforms.put("tileOffset", new float[]{tileX / fullWf, (fullH - tileY - tileH) / fullHf});
                        uniforms.put("tileScale", new float[]{tileW / fullWf, tileH / fullHf});
                        uniforms.put("fullResolution", new float[]{fullWf, fullHf});
                        // Correct pixelRadius for full image height (not tile height)
                        if (currentParams instanceof AbstractFractalParams afp2 && afp2.isConeTracingEnabled()) {
                            uniforms.put("pixelRadius", (float) Math.tan(afp2.getFov() * 0.5) / (fullHf * 0.5f));
                        }

                        sampler.render(uniforms, tileW, tileH, exportSamples, false, done -> {
                            if (onProgress != null) {
                                double progress = (tileIndex * exportSamples + done) / (totalTiles * exportSamples);
                                Platform.runLater(() -> onProgress.accept(progress));
                            }
                        }, cancelCheck::get);

                        if (cancelCheck.get()) {
                            engine.resize(viewportWidth, viewportHeight);
                            return;
                        }

                        // Read tile pixels and copy into full image
                        fullImage.put(engine.readImage(options.transparent(), options.deep()), tileX, tileY, tileW, tileH);
                    }
                }

                // Check for 360 mode
                boolean is360 = false;
                if (currentParams instanceof AbstractFractalParams afp) {
                    is360 = (afp.getProjectionMode() == AbstractFractalParams.PROJECTION_360_EQUIRECTANGULAR);
                }

                ImageWriterHelper.writeImage(fullImage.image(), file, is360, options.scene());

            } catch (Exception e) {
                throw new RuntimeException("Failed to export tiled image", e);
            } finally {
                engine.resize(viewportWidth, viewportHeight);
            }
        });
    }

    /**
     * Export a single animation frame to a file (synchronous).
     * Uses viewport size for faster export.
     *
     * @param file The file to save the frame to
     * @param samples Number of samples per frame (lower = faster)
     */
    public void exportAnimationFrame(File file, int samples) {
        exportAnimationFrame(file, viewportWidth, viewportHeight, samples);
    }

    /**
     * Export a single animation frame to a file at a specific resolution (synchronous).
     * Returns the rendered image for visual feedback.
     *
     * @param file The file to save the frame to
     * @param width Export width
     * @param height Export height
     * @param samples Number of samples per frame (lower = faster)
     * @return The rendered image for display
     */
    public WritableImage exportAnimationFrame(File file, int width, int height, int samples) {
        return exportAnimationFrame(file, width, height, samples, null, null);
    }

    /**
     * Export a single animation frame with per-sample progress and cancel support.
     *
     * @param file The file to save the frame to
     * @param width Export width
     * @param height Export height
     * @param samples Number of samples per frame
     * @param onProgress Called after each sample with progress 0.0-1.0
     * @param cancelCheck Checked each sample; if true, stops early and writes partial result
     * @return The rendered image for display
     */
    public WritableImage exportAnimationFrame(File file, int width, int height, int samples,
                                               Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        viewport.pause();
        try { return exportAnimationFrameNow(file, width, height, samples, onProgress, cancelCheck); }
        finally { viewport.resume(); }
    }

    private WritableImage exportAnimationFrameNow(File file, int width, int height, int samples,
                                               Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        if (width > MAX_TILE_SIZE || height > MAX_TILE_SIZE) {
            return exportAnimationFrameTiled(file, width, height, samples, onProgress, cancelCheck);
        }
        return exportAnimationFrameSingle(file, width, height, samples, onProgress, cancelCheck);
    }

    /** A finished frame to its file, and as the image to show. */
    private WritableImage writeFrame(float[] pixels, File file, int width, int height) throws java.io.IOException {
        // Create BufferedImage for file export
        BufferedImage bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        // Create WritableImage for display
        WritableImage fxImage = new WritableImage(width, height);
        int[] intPixels = new int[width * height];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = (y * width + x) * 4;
                int r = Math.max(0, Math.min(255, (int) (pixels[idx] * 255)));
                int g = Math.max(0, Math.min(255, (int) (pixels[idx + 1] * 255)));
                int b = Math.max(0, Math.min(255, (int) (pixels[idx + 2] * 255)));
                int rgb = (r << 16) | (g << 8) | b;
                bufferedImage.setRGB(x, y, rgb);
                intPixels[y * width + x] = 0xFF000000 | rgb; // Add alpha for JavaFX
            }
        }

        // Write to file (detect format from extension)
        boolean is360 = (currentParams instanceof AbstractFractalParams afp) &&
                        (afp.getProjectionMode() == AbstractFractalParams.PROJECTION_360_EQUIRECTANGULAR);
        ImageWriterHelper.writeImage(bufferedImage, file, is360);

        // Write to JavaFX image
        fxImage.getPixelWriter().setPixels(0, 0, width, height,
            PixelFormat.getIntArgbInstance(), intPixels, 0, width);
        return fxImage;
    }

    /**
     * Whether the frames of an animation are cleaned by DLSS Ray Reconstruction as they are
     * exported ({@link org.fractalizer.render.CleanFilm}): a few samples each, the frames before
     * them and the motion blur making up for the rest. Set before the first frame of a film,
     * even when it is on already: the frames before are forgotten. Needs an RTX GPU
     * ({@link org.fractalizer.engine.RayReconstruction#installed}); a view it cannot take
     * (360, a control view, over 4096 pixels) is exported as without it.
     */
    public void setFilmCleaning(boolean on) { setFilmCleaning(on, 1f); }

    /** @param scale the size the samples are drawn at, as a part of the frame's, from a half to 1 */
    public void setFilmCleaning(boolean on, float scale) {
        filmCleaning = on;
        filmScale = scale;
        if (cleanFilm != null) { cleanFilm.close(); cleanFilm = null; }
    }
    private volatile boolean filmCleaning;
    private volatile float filmScale = 1f;
    private org.fractalizer.render.CleanFilm cleanFilm;

    private boolean cleansFrames() {
        return filmCleaning && currentParams instanceof AbstractFractalParams p && p.getProjectionMode() == 0 && p.getRenderMode() == 0;
    }

    /** @param timeApplier null for a frame with no motion blur, at the instant the parameters are at */
    private WritableImage exportCleanFrame(File file, int width, int height, int samples,
                                           double frameTime, double fps, float shutterAngle, Consumer<Double> timeApplier,
                                           Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        try {
            engine.resize(width, height);
            activateCurrentProgram();
            if (cleanFilm == null) cleanFilm = new org.fractalizer.render.CleanFilm(engine, filmScale);
            int passes = org.fractalizer.render.CleanFilm.passesFor(samples), each = Math.max(1, Math.round((float) samples / passes));
            int open = timeApplier == null || shutterAngle <= 0 ? passes : Math.max(1, Math.round(passes * shutterAngle / 360f));
            boolean whole = cleanFilm.draw(p -> {
                if (timeApplier != null && shutterAngle > 0) {
                    // the shutter's passes, the last ones, are centred on the frame's time
                    timeApplier.accept(frameTime + ((p + 0.5 + open / 2.0) / passes - 1) / fps);
                    activateCurrentProgram();
                }
                return buildUniforms();
            }, passes, open, each, width, height, (float) (1000.0 / (fps * passes)),
                    done -> { if (onProgress != null) onProgress.accept(done); }, () -> cancelCheck != null && cancelCheck.get());
            WritableImage fxImage = whole ? writeFrame(engine.readImage(), file, width, height) : null;
            engine.resize(viewportWidth, viewportHeight);
            return fxImage;
        } catch (Exception e) {
            engine.resize(viewportWidth, viewportHeight);
            throw new RuntimeException("Failed to export animation frame", e);
        }
    }

    private WritableImage exportAnimationFrameSingle(File file, int width, int height, int samples,
                                                      Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        if (cleansFrames()) return exportCleanFrame(file, width, height, samples, 0, 30, 0, null, onProgress, cancelCheck);
        try {
            // Resize engine to export dimensions
            engine.resize(width, height);
            activateCurrentProgram();
            engine.resetAccumulation();

            Map<String, Object> uniforms = buildUniforms();

            // Render with specified samples (a cancel keeps what is done: a sample in strips is finished)
            sampler.render(uniforms, width, height, samples, true,
                    done -> { if (onProgress != null) onProgress.accept(done / samples); },
                    () -> cancelCheck != null && cancelCheck.get());

            // Read pixels
            float[] pixels = engine.readImage();

            WritableImage fxImage = writeFrame(pixels, file, width, height);

            // Restore viewport size
            engine.resize(viewportWidth, viewportHeight);

            return fxImage;

        } catch (Exception e) {
            // Restore viewport size on error
            engine.resize(viewportWidth, viewportHeight);
            throw new RuntimeException("Failed to export animation frame", e);
        }
    }

    private WritableImage exportAnimationFrameTiled(File file, int width, int height, int samples,
                                                     Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        try {
            float fullWf = (float) width;
            float fullHf = (float) height;

            int tilesX = (width + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;
            int tilesY = (height + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;
            int totalTiles = tilesX * tilesY;

            BufferedImage bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            int[] intPixels = new int[width * height];

            for (int ty = 0; ty < tilesY; ty++) {
                for (int tx = 0; tx < tilesX; tx++) {
                    int tileIndex = ty * tilesX + tx;

                    int tileX = tx * MAX_TILE_SIZE;
                    int tileY = ty * MAX_TILE_SIZE;
                    int tileW = Math.min(MAX_TILE_SIZE, width - tileX);
                    int tileH = Math.min(MAX_TILE_SIZE, height - tileY);

                    engine.resize(tileW, tileH);
                    activateCurrentProgram();
                    engine.resetAccumulation();

                    Map<String, Object> uniforms = buildUniforms();
                    uniforms.put("tileOffset", new float[]{tileX / fullWf, (height - tileY - tileH) / fullHf});
                    uniforms.put("tileScale", new float[]{tileW / fullWf, tileH / fullHf});
                    uniforms.put("fullResolution", new float[]{fullWf, fullHf});
                    // Correct pixelRadius for full image height (not tile height)
                    if (currentParams instanceof AbstractFractalParams afp2 && afp2.isConeTracingEnabled()) {
                        uniforms.put("pixelRadius", (float) Math.tan(afp2.getFov() * 0.5) / (fullHf * 0.5f));
                    }

                    sampler.render(uniforms, tileW, tileH, samples, false, done -> {
                        if (onProgress != null) onProgress.accept((tileIndex * samples + done) / (totalTiles * samples));
                    }, () -> cancelCheck != null && cancelCheck.get());
                    if (cancelCheck != null && cancelCheck.get()) {
                        engine.resize(viewportWidth, viewportHeight);
                        return null;
                    }

                    // Read tile pixels and copy into full image
                    float[] pixels = engine.readImage();
                    for (int py = 0; py < tileH; py++) {
                        for (int px = 0; px < tileW; px++) {
                            int idx = (py * tileW + px) * 4;
                            int r = Math.max(0, Math.min(255, (int) (pixels[idx] * 255)));
                            int g = Math.max(0, Math.min(255, (int) (pixels[idx + 1] * 255)));
                            int b = Math.max(0, Math.min(255, (int) (pixels[idx + 2] * 255)));
                            int rgb = (r << 16) | (g << 8) | b;
                            bufferedImage.setRGB(tileX + px, tileY + py, rgb);
                            intPixels[(tileY + py) * width + (tileX + px)] = 0xFF000000 | rgb;
                        }
                    }
                }
            }

            // Write to file
            boolean is360 = (currentParams instanceof AbstractFractalParams afp) &&
                            (afp.getProjectionMode() == AbstractFractalParams.PROJECTION_360_EQUIRECTANGULAR);
            ImageWriterHelper.writeImage(bufferedImage, file, is360);

            // Create WritableImage for display
            WritableImage fxImage = new WritableImage(width, height);
            fxImage.getPixelWriter().setPixels(0, 0, width, height,
                PixelFormat.getIntArgbInstance(), intPixels, 0, width);

            engine.resize(viewportWidth, viewportHeight);
            return fxImage;

        } catch (Exception e) {
            engine.resize(viewportWidth, viewportHeight);
            throw new RuntimeException("Failed to export tiled animation frame", e);
        }
    }

    /**
     * Export a single animation frame with motion blur support.
     * Renders samples at different time offsets to simulate camera shutter blur.
     *
     * @param file The file to save the frame to
     * @param width Export width
     * @param height Export height
     * @param samples Number of samples per frame
     * @param frameTime Current frame time in seconds
     * @param fps Frames per second (for shutter duration calculation)
     * @param shutterAngle Shutter angle in degrees (0 = no blur, 180 = half frame, 360 = full frame)
     * @param timeApplier Callback to apply animation parameters at a given time
     * @return The rendered image for display
     */
    public WritableImage exportAnimationFrameWithMotionBlur(
            File file, int width, int height, int samples,
            double frameTime, double fps, float shutterAngle,
            Consumer<Double> timeApplier) {
        return exportAnimationFrameWithMotionBlur(file, width, height, samples,
                frameTime, fps, shutterAngle, timeApplier, null, null);
    }

    /**
     * Export a single animation frame with motion blur, per-sample progress and cancel support.
     */
    public WritableImage exportAnimationFrameWithMotionBlur(
            File file, int width, int height, int samples,
            double frameTime, double fps, float shutterAngle,
            Consumer<Double> timeApplier,
            Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        viewport.pause();
        try { return exportAnimationFrameWithMotionBlurNow(file, width, height, samples, frameTime, fps, shutterAngle, timeApplier, onProgress, cancelCheck); }
        finally { viewport.resume(); }
    }

    private WritableImage exportAnimationFrameWithMotionBlurNow(
            File file, int width, int height, int samples,
            double frameTime, double fps, float shutterAngle,
            Consumer<Double> timeApplier,
            Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        if (width > MAX_TILE_SIZE || height > MAX_TILE_SIZE) {
            return exportAnimationFrameWithMotionBlurTiled(file, width, height, samples,
                    frameTime, fps, shutterAngle, timeApplier, onProgress, cancelCheck);
        }
        return exportAnimationFrameWithMotionBlurSingle(file, width, height, samples,
                frameTime, fps, shutterAngle, timeApplier, onProgress, cancelCheck);
    }

    private WritableImage exportAnimationFrameWithMotionBlurSingle(
            File file, int width, int height, int samples,
            double frameTime, double fps, float shutterAngle,
            Consumer<Double> timeApplier,
            Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        if (cleansFrames()) return exportCleanFrame(file, width, height, samples, frameTime, fps, shutterAngle, timeApplier, onProgress, cancelCheck);
        try {
            // Resize engine to export dimensions
            engine.resize(width, height);
            activateCurrentProgram();
            engine.resetAccumulation();

            // Calculate shutter window
            // Shutter angle 180 = shutter open for half the frame duration
            double frameDuration = 1.0 / fps;
            double shutterDuration = frameDuration * (shutterAngle / 360.0);

            Random random = new Random();

            // Render samples with time jittering for motion blur: each sample's uniforms are
            // built just before it is drawn, at its own instant of the shutter
            sampler.render(i -> {
                // Jitter time within shutter window (centered on frame time)
                double jitteredTime;
                if (shutterAngle > 0) {
                    jitteredTime = frameTime + (random.nextDouble() - 0.5) * shutterDuration;
                } else {
                    jitteredTime = frameTime;
                }

                // Apply animation parameters at the jittered time
                timeApplier.accept(jitteredTime);

                // Rebuild uniforms with the new parameters
                return buildUniforms();
            }, width, height, samples, true,
                    done -> { if (onProgress != null) onProgress.accept(done / samples); },
                    () -> cancelCheck != null && cancelCheck.get());

            // Read pixels
            float[] pixels = engine.readImage();

            WritableImage fxImage = writeFrame(pixels, file, width, height);

            // Restore viewport size
            engine.resize(viewportWidth, viewportHeight);

            return fxImage;

        } catch (Exception e) {
            engine.resize(viewportWidth, viewportHeight);
            throw new RuntimeException("Failed to export animation frame with motion blur", e);
        }
    }

    private WritableImage exportAnimationFrameWithMotionBlurTiled(
            File file, int width, int height, int samples,
            double frameTime, double fps, float shutterAngle,
            Consumer<Double> timeApplier,
            Consumer<Double> onProgress, Supplier<Boolean> cancelCheck) {
        try {
            float fullWf = (float) width;
            float fullHf = (float) height;

            int tilesX = (width + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;
            int tilesY = (height + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;
            int totalTiles = tilesX * tilesY;

            double frameDuration = 1.0 / fps;
            double shutterDuration = frameDuration * (shutterAngle / 360.0);

            BufferedImage bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            int[] intPixels = new int[width * height];

            for (int ty = 0; ty < tilesY; ty++) {
                for (int tx = 0; tx < tilesX; tx++) {
                    int tileIndex = ty * tilesX + tx;

                    int tileX = tx * MAX_TILE_SIZE;
                    int tileY = ty * MAX_TILE_SIZE;
                    int tileW = Math.min(MAX_TILE_SIZE, width - tileX);
                    int tileH = Math.min(MAX_TILE_SIZE, height - tileY);

                    engine.resize(tileW, tileH);
                    activateCurrentProgram();
                    engine.resetAccumulation();

                    Random random = new Random(tileIndex); // Consistent per-tile seed

                    sampler.render(i -> {
                        double jitteredTime;
                        if (shutterAngle > 0) {
                            jitteredTime = frameTime + (random.nextDouble() - 0.5) * shutterDuration;
                        } else {
                            jitteredTime = frameTime;
                        }

                        timeApplier.accept(jitteredTime);

                        Map<String, Object> uniforms = buildUniforms();
                        uniforms.put("tileOffset", new float[]{tileX / fullWf, (height - tileY - tileH) / fullHf});
                        uniforms.put("tileScale", new float[]{tileW / fullWf, tileH / fullHf});
                        uniforms.put("fullResolution", new float[]{fullWf, fullHf});
                        // Correct pixelRadius for full image height (not tile height)
                        if (currentParams instanceof AbstractFractalParams afp2 && afp2.isConeTracingEnabled()) {
                            uniforms.put("pixelRadius", (float) Math.tan(afp2.getFov() * 0.5) / (fullHf * 0.5f));
                        }
                        return uniforms;
                    }, tileW, tileH, samples, false, done -> {
                        if (onProgress != null) onProgress.accept((tileIndex * samples + done) / (totalTiles * samples));
                    }, () -> cancelCheck != null && cancelCheck.get());
                    if (cancelCheck != null && cancelCheck.get()) {
                        engine.resize(viewportWidth, viewportHeight);
                        return null;
                    }

                    // Read tile pixels and copy into full image
                    float[] pixels = engine.readImage();
                    for (int py = 0; py < tileH; py++) {
                        for (int px = 0; px < tileW; px++) {
                            int idx = (py * tileW + px) * 4;
                            int r = Math.max(0, Math.min(255, (int) (pixels[idx] * 255)));
                            int g = Math.max(0, Math.min(255, (int) (pixels[idx + 1] * 255)));
                            int b = Math.max(0, Math.min(255, (int) (pixels[idx + 2] * 255)));
                            int rgb = (r << 16) | (g << 8) | b;
                            bufferedImage.setRGB(tileX + px, tileY + py, rgb);
                            intPixels[(tileY + py) * width + (tileX + px)] = 0xFF000000 | rgb;
                        }
                    }
                }
            }

            // Write to file
            boolean is360 = (currentParams instanceof AbstractFractalParams afp) &&
                            (afp.getProjectionMode() == AbstractFractalParams.PROJECTION_360_EQUIRECTANGULAR);
            ImageWriterHelper.writeImage(bufferedImage, file, is360);

            // Create WritableImage for display
            WritableImage fxImage = new WritableImage(width, height);
            fxImage.getPixelWriter().setPixels(0, 0, width, height,
                PixelFormat.getIntArgbInstance(), intPixels, 0, width);

            engine.resize(viewportWidth, viewportHeight);
            return fxImage;

        } catch (Exception e) {
            engine.resize(viewportWidth, viewportHeight);
            throw new RuntimeException("Failed to export tiled animation frame with motion blur", e);
        }
    }

    // ========================================================================
    // AOV Export (Depth / Normal passes)
    // ========================================================================

    /**
     * Export an AOV pass (depth or normals) to a PNG file.
     * AOV data is deterministic — only 1 sample is needed.
     *
     * @param file       Output PNG file
     * @param renderMode 1 = Normals (RGB), 2 = Depth (16-bit grayscale)
     */
    public void exportAOV(File file, int renderMode) {
        viewport.pause();
        try { exportAOVNow(file, renderMode); }
        finally { viewport.resume(); }
    }

    private void exportAOVNow(File file, int renderMode) {
        if (exportWidth > MAX_TILE_SIZE || exportHeight > MAX_TILE_SIZE) {
            exportTiledAOV(file, renderMode);
        } else {
            exportSingleAOV(file, renderMode);
        }
    }

    // ------------------------------------------------------------------------
    // In-memory renders at an arbitrary size, for the Explore dialog: the same
    // calls as the file exports, without the file. The engine is left at that
    // size; call restoreViewportSize() when done.
    // ------------------------------------------------------------------------

    /** Depth AOV of the current scene, one value per pixel in [0, 1], row-major. */
    public float[] renderDepthAOV(int width, int height) {
        viewport.pause();
        try { return renderDepthAOVNow(width, height); }
        finally { viewport.resume(); }
    }

    private float[] renderDepthAOVNow(int width, int height) {
        engine.resize(width, height);
        activateCurrentProgram();
        engine.resetAccumulation();
        Map<String, Object> uniforms = buildUniforms();
        uniforms.put("renderMode", 2);
        sampler.render(uniforms, width, height, 1, false, null, null);
        float[] pixels = engine.readImage();
        float[] depth = new float[width * height];
        for (int i = 0; i < depth.length; i++) depth[i] = pixels[i * 4];
        return depth;
    }

    /** Colour render of the current scene; null if {@code cancelCheck} turned true. */
    public BufferedImage renderStill(int width, int height, int samples, Supplier<Boolean> cancelCheck) {
        viewport.pause();
        try { return renderStillNow(width, height, samples, cancelCheck); }
        finally { viewport.resume(); }
    }

    private BufferedImage renderStillNow(int width, int height, int samples, Supplier<Boolean> cancelCheck) {
        engine.resize(width, height);
        activateCurrentProgram();
        engine.resetAccumulation();
        Map<String, Object> uniforms = buildUniforms();
        int n = Math.max(1, samples);
        sampler.render(uniforms, width, height, n, false, null, () -> cancelCheck != null && cancelCheck.get());
        if (cancelCheck != null && cancelCheck.get()) return null;
        float[] pixels = engine.readImage();
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = (y * width + x) * 4;
                int r = Math.max(0, Math.min(255, (int) (pixels[idx] * 255)));
                int g = Math.max(0, Math.min(255, (int) (pixels[idx + 1] * 255)));
                int b = Math.max(0, Math.min(255, (int) (pixels[idx + 2] * 255)));
                image.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        return image;
    }

    /** The viewport's longest GPU step since the last call (ViewportDiveProbe), null if none. */
    public org.fractalizer.render.ViewportScheduler.StepRecord takeLongestViewportStep() { return viewport.takeLongestStep(); }

    /** What the last export or in-memory render did, step by step (ExportWatchdogProbe). */
    public ExportSampler.Stats lastRenderStats() { return sampler.lastStats(); }

    /** Put the framebuffer back at viewport size after in-memory renders. */
    public void restoreViewportSize() {
        engine.resize(viewportWidth, viewportHeight);
    }

    private void exportSingleAOV(File file, int renderMode) {
        try {
            engine.resize(exportWidth, exportHeight);
            activateCurrentProgram();
            engine.resetAccumulation();

            Map<String, Object> uniforms = buildUniforms();
            uniforms.put("renderMode", renderMode);

            // 1 sample is sufficient — AOV data is deterministic
            sampler.render(uniforms, exportWidth, exportHeight, 1, false, null, null);

            float[] pixels = engine.readImage();

            if (renderMode == 2) {
                // Depth: 16-bit grayscale
                BufferedImage image = new BufferedImage(exportWidth, exportHeight, BufferedImage.TYPE_USHORT_GRAY);
                short[] raster = ((java.awt.image.DataBufferUShort) image.getRaster().getDataBuffer()).getData();
                for (int y = 0; y < exportHeight; y++) {
                    for (int x = 0; x < exportWidth; x++) {
                        int idx = (y * exportWidth + x) * 4;
                        float lum = pixels[idx]; // Depth is in R channel
                        raster[y * exportWidth + x] = (short) Math.max(0, Math.min(65535, (int) (lum * 65535)));
                    }
                }
                ImageIO.write(image, "png", file);
            } else {
                // Normals: 8-bit RGB
                BufferedImage image = new BufferedImage(exportWidth, exportHeight, BufferedImage.TYPE_INT_RGB);
                for (int y = 0; y < exportHeight; y++) {
                    for (int x = 0; x < exportWidth; x++) {
                        int idx = (y * exportWidth + x) * 4;
                        int r = Math.max(0, Math.min(255, (int) (pixels[idx] * 255)));
                        int g = Math.max(0, Math.min(255, (int) (pixels[idx + 1] * 255)));
                        int b = Math.max(0, Math.min(255, (int) (pixels[idx + 2] * 255)));
                        image.setRGB(x, y, (r << 16) | (g << 8) | b);
                    }
                }
                ImageIO.write(image, "png", file);
            }
        } catch (Exception e) {
            System.err.println("AOV export failed: " + e.getMessage());
        } finally {
            engine.resize(viewportWidth, viewportHeight);
        }
    }

    private void exportTiledAOV(File file, int renderMode) {
        try {
            int fullW = exportWidth;
            int fullH = exportHeight;
            float fullWf = (float) fullW;
            float fullHf = (float) fullH;

            int tilesX = (fullW + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;
            int tilesY = (fullH + MAX_TILE_SIZE - 1) / MAX_TILE_SIZE;

            BufferedImage fullImage;
            short[] depthRaster = null;
            if (renderMode == 2) {
                fullImage = new BufferedImage(fullW, fullH, BufferedImage.TYPE_USHORT_GRAY);
                depthRaster = ((java.awt.image.DataBufferUShort) fullImage.getRaster().getDataBuffer()).getData();
            } else {
                fullImage = new BufferedImage(fullW, fullH, BufferedImage.TYPE_INT_RGB);
            }

            for (int ty = 0; ty < tilesY; ty++) {
                for (int tx = 0; tx < tilesX; tx++) {
                    int tileX = tx * MAX_TILE_SIZE;
                    int tileY = ty * MAX_TILE_SIZE;
                    int tileW = Math.min(MAX_TILE_SIZE, fullW - tileX);
                    int tileH = Math.min(MAX_TILE_SIZE, fullH - tileY);

                    engine.resize(tileW, tileH);
                    activateCurrentProgram();
                    engine.resetAccumulation();

                    Map<String, Object> uniforms = buildUniforms();
                    uniforms.put("renderMode", renderMode);
                    uniforms.put("tileOffset", new float[]{tileX / fullWf, (fullH - tileY - tileH) / fullHf});
                    uniforms.put("tileScale", new float[]{tileW / fullWf, tileH / fullHf});
                    uniforms.put("fullResolution", new float[]{fullWf, fullHf});
                    // Correct pixelRadius for full image height (not tile height)
                    if (currentParams instanceof AbstractFractalParams afp2 && afp2.isConeTracingEnabled()) {
                        uniforms.put("pixelRadius", (float) Math.tan(afp2.getFov() * 0.5) / (fullHf * 0.5f));
                    }

                    sampler.render(uniforms, tileW, tileH, 1, false, null, null);

                    float[] pixels = engine.readImage();
                    for (int py = 0; py < tileH; py++) {
                        for (int px = 0; px < tileW; px++) {
                            int idx = (py * tileW + px) * 4;
                            if (renderMode == 2) {
                                float lum = pixels[idx];
                                depthRaster[(tileY + py) * fullW + (tileX + px)] =
                                    (short) Math.max(0, Math.min(65535, (int) (lum * 65535)));
                            } else {
                                int r = Math.max(0, Math.min(255, (int) (pixels[idx] * 255)));
                                int g = Math.max(0, Math.min(255, (int) (pixels[idx + 1] * 255)));
                                int b = Math.max(0, Math.min(255, (int) (pixels[idx + 2] * 255)));
                                fullImage.setRGB(tileX + px, tileY + py, (r << 16) | (g << 8) | b);
                            }
                        }
                    }
                }
            }

            ImageIO.write(fullImage, "png", file);
        } catch (Exception e) {
            System.err.println("AOV tiled export failed: " + e.getMessage());
        } finally {
            engine.resize(viewportWidth, viewportHeight);
        }
    }


    // ========================================================================
    // Uniform building from FractalParams
    // ========================================================================

    /**
     * Build uniform map from current parameters.
     */
    private Map<String, Object> buildUniforms() {
        Map<String, Object> uniforms = new HashMap<>();

        if (currentParams instanceof AbstractFractalParams params) {
            // Camera
            Camera camera = params.getCamera();
            float[] pos = camera.getPosition();
            double[] posD = camera.getPositionD();
            float[] quat = camera.getQuaternion(); // Returns [w, x, y, z]
            uniforms.put("camPos", new float[]{pos[0], pos[1], pos[2]});
            // The same camera without the float rounding, for a march formed in double.
            uniforms.put("camPosD", new double[]{posD[0], posD[1], posD[2]});
            // GLSL expects vec4(x, y, z, w), so reorder from Java's [w, x, y, z]
            uniforms.put("camQuat", new float[]{quat[1], quat[2], quat[3], quat[0]});
            uniforms.put("fov", (float) Math.toDegrees(params.getFov()));
            uniforms.put("tanHalfFov", (float) Math.tan(params.getFov() * 0.5));
            uniforms.put("projectionMode", params.getProjectionMode());

            // Quality
            uniforms.put("qualityMultiplier", params.getQualityMultiplier());
            uniforms.put("maxRaySteps", params.getMaxRaySteps());
            uniforms.put("baseEpsilon", params.getEpsilon());

            // Raymarcher improvements
            // pixelRadius: cone tracing pixel footprint (overridden by tiled export paths with full height)
            if (params.isConeTracingEnabled()) {
                float fovRad = params.getFov();
                float halfHeight = (float) engine.getHeight() * 0.5f;
                uniforms.put("pixelRadius", (float) Math.tan(fovRad * 0.5) / halfHeight);
            } else {
                uniforms.put("pixelRadius", 0.0f);
            }
            uniforms.put("fudgeFactor", params.getFudgeFactor());
            uniforms.put("refinementSteps", params.getRefinementSteps());
            uniforms.put("stepRelaxation", params.getStepRelaxation());
            uniforms.put("detailLOD", params.getDetailLOD());
            uniforms.put("detailLODMax", params.getDetailLODMax());
            uniforms.put("deepPrecision", params.isDeepPrecision() ? 1 : 0);

            // Lighting
            uniforms.put("lightDir", new float[]{
                params.getLightX(), params.getLightY(), params.getLightZ()
            });
            uniforms.put("lightColor", new float[]{
                params.getLightR(), params.getLightG(), params.getLightB()
            });
            uniforms.put("lightIntensity", params.getLightIntensity());
            uniforms.put("ambientColor", new float[]{
                params.getAmbientR(), params.getAmbientG(), params.getAmbientB()
            });
            uniforms.put("ambientIntensity", params.getAmbientIntensity());
            uniforms.put("extraLightType", params.getExtraLightType());
            uniforms.put("extraLightAttachToCamera", params.isExtraLightAttachToCamera() ? 1 : 0);
            uniforms.put("extraLightPos", new float[]{
                params.getExtraLightX(), params.getExtraLightY(), params.getExtraLightZ()
            });
            uniforms.put("extraLightDir", new float[]{
                params.getExtraLightDirX(), params.getExtraLightDirY(), params.getExtraLightDirZ()
            });
            uniforms.put("extraLightColor", new float[]{
                params.getExtraLightR(), params.getExtraLightG(), params.getExtraLightB()
            });
            uniforms.put("extraLightIntensity", params.getExtraLightIntensity());
            uniforms.put("extraLightRange", params.getExtraLightRange());
            uniforms.put("extraLightAreaRadius", params.getExtraLightAreaRadius());
            uniforms.put("extraLightConeAngle", params.getExtraLightConeAngle());
            uniforms.put("extraLightConeSoftness", params.getExtraLightConeSoftness());

            // Material
            uniforms.put("baseHue", new float[]{
                params.getHueR(), params.getHueG(), params.getHueB()
            });
            uniforms.put("paletteIndex", params.getPaletteIndex());
            uniforms.put("colorStrength", params.getColorStrength());
            uniforms.put("paletteOffset", params.getPaletteOffset());
            uniforms.put("coloringMode", params.getColoringMode());
            uniforms.put("trapMode", params.getTrapMode());

            // Effects
            uniforms.put("shadowSoftness", params.getShadowSoftness());
            uniforms.put("shadowSteps", params.getShadowSteps());
            uniforms.put("aoSteps", params.getAoSteps());
            uniforms.put("aoIntensity", params.getAoIntensity());
            uniforms.put("glowIntensity", params.getGlowIntensity());
            uniforms.put("rimIntensity", params.getRimIntensity());
            uniforms.put("specularIntensity", params.getSpecularIntensity());
            uniforms.put("specularPower", params.getSpecularPower());

            // DoF
            uniforms.put("dofEnabled", params.isDofEnabled() ? 1 : 0);
            uniforms.put("focalDistance", params.getFocalDistance());
            uniforms.put("aperture", params.getAperture());
            uniforms.put("dofSamples", params.getDofSamples());
            uniforms.put("anamorphicRatio", params.getAnamorphicRatio());
            uniforms.put("bokehBlades", params.getBokehBlades());
            uniforms.put("bokehRotation", params.getBokehRotation());
            uniforms.put("opticalVignettingStrength", params.getOpticalVignettingStrength());
            uniforms.put("tiltShiftEnabled", params.isTiltShiftEnabled() ? 1 : 0);
            uniforms.put("tiltAngleX", params.getTiltAngleX());
            uniforms.put("tiltAngleY", params.getTiltAngleY());
            uniforms.put("dofChromaticStrength", params.getDofChromaticStrength());

            // Path Tracing
            uniforms.put("pathTracingEnabled", params.isPathTracingEnabled() ? 1 : 0);
            uniforms.put("neeEnabled", params.isNeeEnabled() ? 1 : 0);
            uniforms.put("maxBounces", params.getMaxBounces());
            // The light table (lights.glsl): its size and the powers, for the draws
            org.fractalizer.render.LightList.Table lights = lightTable(params);
            uniforms.put("lightCount", lights.count());
            uniforms.put("emitterPower", lights.emitterPower());
            uniforms.put("lightPowerTotal", lights.powerTotal());
            // Caustics (photon.glsl): the emitting disk; the photon count is engine state
            uniforms.put("causticRadius", params.getCausticRadius());
            uniforms.put("causticCenter", params.getCausticCenter());
            uniforms.put("causticDebug", 0);
            // The gather's radius at the first pass: a share of the distance to the caustic
            // centre, so it scales with the scene; the engine shrinks it pass by pass.
            {
                float[] cc = params.getCausticCenter();
                float[] cp = params.getCamera().getPosition();
                float dx = cc[0] - cp[0], dy = cc[1] - cp[1], dz = cc[2] - cp[2];
                float sceneD = Math.max((float) Math.sqrt(dx * dx + dy * dy + dz * dz), 0.1f);
                uniforms.put("mergeRadius0", causticsActive(params) ? 0.02f * sceneD : 0f);
            }
            uniforms.put("emitterDebug", 0);
            uniforms.put("roughness", params.getRoughness());
            uniforms.put("skyIntensity", params.getSkyIntensity());
            uniforms.put("indirectMultiplier", params.getIndirectMultiplier());

            // Sky
            uniforms.put("skyType", params.getSkyType());
            uniforms.put("cloudDensity", params.getCloudDensity());
            uniforms.put("nebulaColor", params.getNebulaColor());
            uniforms.put("nebulaTint", params.getNebulaTint());
            uniforms.put("skySpeed", params.getSkySpeed());
            uniforms.put("skyTime", params.getSkyTime());
            uniforms.put("skyParallax", params.getSkyParallax());

            // Volumetric Fog
            uniforms.put("volumetricFogEnabled", params.isVolumetricFogEnabled() ? 1 : 0);
            uniforms.put("fogDensity", params.getFogDensity());
            uniforms.put("fogColor", params.getFogColor().clone());   // the scene's own array is written in place (a film's track)
            uniforms.put("fogScattering", params.getFogScattering());
            uniforms.put("fogSteps", params.getFogSteps());
            uniforms.put("fogHalo", params.isFogHalo() ? 1 : 0);

            // Material System
            uniforms.put("materialType", params.getMaterialType());
            uniforms.put("metalness", params.getMetalness());
            uniforms.put("ior", params.getIor());
            uniforms.put("dispersionEnabled", params.isDispersionEnabled() ? 1 : 0);
            uniforms.put("dispersion", params.getDispersion());
            uniforms.put("glassHaze", params.getGlassHaze());

            // Advanced Effects
            uniforms.put("reflectionIntensity", params.getReflectionIntensity());
            uniforms.put("emissiveIntensity", params.getEmissiveIntensity());
            uniforms.put("sssIntensity", params.getSssIntensity());
            uniforms.put("sssRadius", params.getSssRadius());
            uniforms.put("sssColor", params.getSssColor());

            // Render mode
            uniforms.put("renderMode", params.getRenderMode());
        }

        // Fractal-specific parameters
        if (currentParams instanceof NodeGraphParams ngp) {
            // Always refresh uniforms from current graph tree (picks up slider changes)
            ngp.updateUniforms();
            uniforms.putAll(ngp.getUniformValues());
        } else {
            // Legacy type: CUSTOM_SHADER only
            if (currentParams instanceof CustomShaderParams csp) {
                uniforms.putAll(csp.getUniformValues());
            }
        }

        // Tiled rendering defaults (identity: full image = single tile)
        uniforms.put("tileOffset", new float[]{0.0f, 0.0f});
        uniforms.put("tileScale", new float[]{1.0f, 1.0f});
        uniforms.put("fullResolution", new float[]{
            (float) engine.getWidth(), (float) engine.getHeight()});

        // Adaptive sampling
        if (currentParams instanceof AbstractFractalParams afp) {
            // Caustics splat into every sample; a pixel that stopped sampling would keep
            // receiving them and divide by too few, so the two exclude each other.
            boolean adaptive = afp.isAdaptiveSampling() && !causticsActive(afp);
            uniforms.put("adaptiveSampling", adaptive ? 1 : 0);
            uniforms.put("varianceThreshold", afp.getVarianceThreshold());
            uniforms.put("minAdaptiveSamples", afp.getMinAdaptiveSamples());
            engine.setAdaptiveSamplingEnabled(adaptive);

            // Erosion / Crystal / Moss — disabled globally, use EffectNode in node graph
            uniforms.put("erosionEnabled", 0);
            uniforms.put("erosionStrength", 0f);
            uniforms.put("erosionTime", 0f);
            uniforms.put("erosionScale", 1f);
            uniforms.put("erosionType", 0);

            uniforms.put("crystalEnabled", 0);
            uniforms.put("crystalStrength", 0f);
            uniforms.put("crystalTime", 0f);
            uniforms.put("crystalScale", 1f);
            uniforms.put("crystalSharpness", 2f);

            uniforms.put("mossEnabled", 0);
            uniforms.put("mossStrength", 0f);
            uniforms.put("mossTime", 0f);
            uniforms.put("mossScale", 1f);
            uniforms.put("mossColor", new float[]{0.15f, 0.35f, 0.08f});
            uniforms.put("mossNormalThreshold", 0.3f);

            // Boolean Operations
            if (afp.isBooleanEnabled() && afp.getBoolSecondaryType() != null && currentBooleanProgramKey != null) {
                uniforms.put("boolOp", afp.getBooleanOp());
                uniforms.put("boolOffset", new float[]{afp.getBoolOffsetX(), afp.getBoolOffsetY(), afp.getBoolOffsetZ()});
                uniforms.put("boolScale", afp.getBoolScale());
                uniforms.put("boolBlend", afp.getBoolBlend());
                uniforms.put("boolRotation", new float[]{
                    (float) Math.toRadians(afp.getBoolRotX()),
                    (float) Math.toRadians(afp.getBoolRotY()),
                    (float) Math.toRadians(afp.getBoolRotZ())
                });
                uniforms.put("nestThreshold", afp.getNestThreshold());
                uniforms.put("nestRepeatScale", afp.getNestRepeatScale());
                uniforms.put("nestRotation", (float) Math.toRadians(afp.getNestRotation()));
                uniforms.put("nestMix", afp.getNestMix());
                buildSecondaryUniforms(uniforms, afp.getBoolSecondaryType());
            }

            // Ocean & Floor
            uniforms.put("oceanEnabled", afp.isOceanEnabled() ? 1 : 0);
            uniforms.put("oceanHeight", afp.getOceanHeight());
            uniforms.put("oceanColor", new float[]{afp.getOceanColorR(), afp.getOceanColorG(), afp.getOceanColorB()});
            uniforms.put("oceanWaveScale", afp.getOceanWaveScale());
            uniforms.put("oceanWaveHeight", afp.getOceanWaveHeight());
            uniforms.put("oceanSpeed", afp.getOceanSpeed());
            uniforms.put("oceanTime", afp.getOceanTime());
            uniforms.put("oceanClarity", afp.getOceanClarity());
        }

        // Audio-reactive uniforms + fractal parameter modulation
        if (audioPanel != null && audioPanel.isAudioPlaying()) {
            var data = audioPanel.getAudioData();
            float morph = audioPanel.getReactMorph();
            float[] bands = data.bands();

            // Bass energy for fractal morphing (sub-bass + bass bands)
            float bassEnergy = (bands[0] + bands[1]) * 0.5f;
            // Mid energy for secondary modulations
            float midEnergy = (bands[2] + bands[3]) * 0.5f;

            uniforms.put("audioEnabled", 1);
            uniforms.put("audioLevel", data.level());
            uniforms.put("audioBeat", data.beat());
            uniforms.put("audioOnset", data.onset());
            uniforms.put("audioBands", bands);
            uniforms.put("audioReactPower", morph);
            uniforms.put("audioReactColor", audioPanel.getReactColor());
            uniforms.put("audioReactGlow", audioPanel.getReactGlow());
            uniforms.put("audioReactFOV", audioPanel.getReactFOV());
            uniforms.put("audioReactOnset", audioPanel.getReactOnset());
            uniforms.put("audioReactFog", audioPanel.getReactFog());

            // New dynamic visual reaction uniforms
            uniforms.put("audioReactShake", audioPanel.getReactShake());
            uniforms.put("audioReactWarp", audioPanel.getReactWarp());
            uniforms.put("audioReactPaletteJump", audioPanel.getReactPaletteJump());
            uniforms.put("audioFrameIndex", audioPanel.getAudioFrameIndex());

            // Post-process pump: modulate exposure/vignette/CA/saturation
            float pump = audioPanel.getReactPump();
            GLSLEngine.PostProcessParams pp = engine.getPostProcessParams();
            if (pump > 0.01f) {
                float beat = data.beat();
                float level = data.level();
                pp.audioDeltaExposure = beat * pump * 0.8f;
                pp.audioDeltaSaturation = level * pump * 0.5f;
                if (beat * pump > 0.1f) {
                    pp.audioForceCA = true;
                    pp.audioDeltaCA = beat * pump * 0.015f;
                    pp.audioForceVignette = true;
                    pp.audioDeltaVignette = beat * pump * 0.4f;
                } else {
                    pp.audioForceCA = false;
                    pp.audioDeltaCA = 0f;
                    pp.audioForceVignette = false;
                    pp.audioDeltaVignette = 0f;
                }
            } else {
                pp.audioDeltaExposure = 0f;
                pp.audioDeltaSaturation = 0f;
                pp.audioDeltaCA = 0f;
                pp.audioDeltaVignette = 0f;
                pp.audioForceCA = false;
                pp.audioForceVignette = false;
            }

            // ============================================================
            // Java-side fractal parameter modulation (overwrites uniforms)
            // This is where the geometry actually transforms with the music
            // ============================================================
            if (morph > 0.01f) {
                applyAudioMorphing(uniforms, bassEnergy, midEnergy, data.beat(), morph);
            }
        } else {
            uniforms.put("audioEnabled", 0);
            uniforms.put("audioLevel", 0.0f);
            uniforms.put("audioBeat", 0.0f);
            uniforms.put("audioOnset", 0.0f);
            uniforms.put("audioBands", new float[8]);
            uniforms.put("audioReactPower", 0.0f);
            uniforms.put("audioReactColor", 0.0f);
            uniforms.put("audioReactGlow", 0.0f);
            uniforms.put("audioReactFOV", 0.0f);
            uniforms.put("audioReactOnset", 0.0f);
            uniforms.put("audioReactFog", 0.0f);
            uniforms.put("audioReactShake", 0.0f);
            uniforms.put("audioReactWarp", 0.0f);
            uniforms.put("audioReactPaletteJump", 0.0f);
            uniforms.put("audioFrameIndex", 0);

            // Reset post-process pump deltas
            GLSLEngine.PostProcessParams pp = engine.getPostProcessParams();
            pp.audioDeltaExposure = 0f;
            pp.audioDeltaSaturation = 0f;
            pp.audioDeltaCA = 0f;
            pp.audioDeltaVignette = 0f;
            pp.audioForceCA = false;
            pp.audioForceVignette = false;
        }

        return uniforms;
    }

    /**
     * Helper to create a 3x3 rotation matrix from Euler angles (XYZ order).
     */
    private float[] createRotationMatrix(float x, float y, float z) {
        float cx = (float) Math.cos(Math.toRadians(x));
        float sx = (float) Math.sin(Math.toRadians(x));
        float cy = (float) Math.cos(Math.toRadians(y));
        float sy = (float) Math.sin(Math.toRadians(y));
        float cz = (float) Math.cos(Math.toRadians(z));
        float sz = (float) Math.sin(Math.toRadians(z));

        // Combined rotation matrix R = Rz * Ry * Rx
        return new float[] {
            cy*cz, -cy*sz, sy,
            sx*sy*cz + cx*sz, -sx*sy*sz + cx*cz, -sx*cy,
            -cx*sy*cz + sx*sz, cx*sy*sz + sx*cz, cx*cy
        };
    }

    /**
     * Emit uniforms for the secondary (boolean) fractal with b_ prefix.
     * Delegates to {@link GraphCompiler#emitFractalUniforms} for the actual emission.
     */
    private void buildSecondaryUniforms(Map<String, Object> uniforms, String kernelName) {
        FractalType secType = null;
        for (FractalType ft : FractalType.values()) {
            if (ft.getKernelName().equals(kernelName)) { secType = ft; break; }
        }
        if (secType == null) return;
        GraphCompiler.emitFractalUniforms(uniforms, secType, "b_");
    }

    /**
     * Apply audio-reactive morphing to fractal uniforms.
     * Modulates the actual geometry parameters (power, scale, folds, juliaC...)
     * so the fractal visibly transforms with the music.
     *
     * @param uniforms  The uniform map to modify in-place
     * @param bass      Smoothed bass energy [0..~1]
     * @param mid       Smoothed mid energy [0..~1]
     * @param beat      Beat pulse [0..1]
     * @param morph     User morph amount slider [0..1]
     */
    private void applyAudioMorphing(Map<String, Object> uniforms, float bass, float mid, float beat, float morph) {
        // Extract the actual fractal params (may be inside a NodeGraphParams wrapper)
        AbstractFractalParams morphTarget;
        if (currentParams instanceof NodeGraphParams ngp) {
            morphTarget = ngp.getRootFractalParams();
        } else if (currentParams instanceof AbstractFractalParams afp) {
            morphTarget = afp;
        } else {
            return;
        }
        if (morphTarget == null) return;

        FractalType morphType = morphTarget.getType();
        switch (morphType) {
            case MANDELBULB -> {
                MandelbulbParams p = (MandelbulbParams) morphTarget;
                // Power: base ± up to 4.0 driven by bass (e.g. 8 → 4..12+)
                float powerDelta = bass * morph * 4.0f;
                // Beat adds sharp spikes
                powerDelta += beat * morph * 2.0f;
                // Mid adds gentle modulation
                powerDelta += mid * morph * 1.0f;
                uniforms.put("power", p.getPower() + powerDelta);
                // Bailout modulation — makes bulbs grow/shrink
                uniforms.put("bailout", p.getBailout() + bass * morph * 1.5f);
            }
            case MANDELBOX -> {
                MandelboxParams p = (MandelboxParams) morphTarget;
                // Scale: base ± 0.8 driven by bass (very sensitive parameter)
                float scaleDelta = bass * morph * 0.8f;
                scaleDelta += beat * morph * 0.3f;
                uniforms.put("scale", p.getScale() + scaleDelta);
                // FoldingLimit modulated by mid
                float foldDelta = mid * morph * 0.5f;
                uniforms.put("foldingLimit", p.getFoldingLimit() + foldDelta);
            }
            case MENGER_SPONGE -> {
                MengerSpongeParams p = (MengerSpongeParams) morphTarget;
                // Scale modulation
                float scaleDelta = bass * morph * 0.5f;
                uniforms.put("scale", p.getScale() + scaleDelta);
                // Offset wobble driven by mid
                float wobble = mid * morph * 0.3f;
                uniforms.put("offset", new float[]{
                    p.getOffsetX() + wobble,
                    p.getOffsetY() + wobble * 0.7f,
                    p.getOffsetZ() + beat * morph * 0.2f
                });
            }
            case KALEIDOSCOPIC_IFS -> {
                KaleidoscopicIFSParams p = (KaleidoscopicIFSParams) morphTarget;
                // Scale modulation ±0.6
                float scaleDelta = bass * morph * 0.6f + beat * morph * 0.2f;
                uniforms.put("scale", p.getScale() + scaleDelta);
                // Fold angles: VERY visible on KIFS — kaleidoscope rotation
                float angleModX = bass * morph * 30.0f + beat * morph * 15.0f;
                float angleModY = mid * morph * 25.0f;
                uniforms.put("foldAngleX", (float) Math.toRadians(p.getFoldAngleX() + angleModX));
                uniforms.put("foldAngleY", (float) Math.toRadians(p.getFoldAngleY() + angleModY));
                // Offset modulation
                uniforms.put("ifsOffset", p.getOffsetX() + mid * morph * 0.5f);
            }
            case POLYHEDRAL_IFS -> {
                PolyhedralIFSParams p = (PolyhedralIFSParams) morphTarget;

                // Scale: ±0.6 — makes structure expand/contract visibly
                float scaleDelta = bass * morph * 0.6f + beat * morph * 0.25f;
                uniforms.put("scale", p.getScale() + scaleDelta);

                // Offset: the fold center — bass moves it, very geometric effect
                float offMod = bass * morph * 0.4f;
                uniforms.put("offset", new float[]{
                    p.getOffsetX() + offMod,
                    p.getOffsetY() + mid * morph * 0.3f,
                    p.getOffsetZ() + beat * morph * 0.2f
                });

                // Shift: displacement — mid-frequency driven
                float shiftMod = mid * morph * 0.35f;
                uniforms.put("shift", new float[]{
                    p.getShiftX() + shiftMod,
                    p.getShiftY() + bass * morph * 0.25f,
                    p.getShiftZ() + beat * morph * 0.2f
                });

                // Rotation 1: DRAMATIC — bass rotates the fractal (kaleidoscopic twisting)
                float rot1Mod = bass * morph * 25.0f; // up to 25 degrees
                float rot1Beat = beat * morph * 12.0f;
                uniforms.put("fractalRotation1", createRotationMatrix(
                    p.getRot1X() + rot1Mod,
                    p.getRot1Y() + mid * morph * 15.0f,
                    p.getRot1Z() + rot1Beat
                ));

                // Rotation 2: secondary twist — mid frequencies
                float rot2Mod = mid * morph * 20.0f;
                uniforms.put("fractalRotation2", createRotationMatrix(
                    p.getRot2X() + rot2Mod * 0.7f,
                    p.getRot2Y() + bass * morph * 10.0f,
                    p.getRot2Z() + beat * morph * 8.0f
                ));
            }
            case SIERPINSKI -> {
                SierpinskiParams p = (SierpinskiParams) morphTarget;
                float scaleDelta = bass * morph * 0.3f;
                uniforms.put("scale", p.getScale() + scaleDelta);
            }
            case PSEUDO_KLEINIAN -> {
                PseudoKleinianParams p = (PseudoKleinianParams) morphTarget;
                // CSize modulation — very responsive to changes
                float mod = bass * morph * 0.15f;
                uniforms.put("CSize", new float[]{
                    p.getCSizeX() + mod,
                    p.getCSizeY() + mid * morph * 0.1f,
                    p.getCSizeZ() + beat * morph * 0.08f
                });
                uniforms.put("Size", p.getSize() + bass * morph * 0.1f);
            }
            case APOLLONIAN -> {
                ApollonianParams p = (ApollonianParams) morphTarget;
                float scaleDelta = bass * morph * 0.3f;
                uniforms.put("scale", p.getScale() + scaleDelta);
                float foldDelta = mid * morph * 0.2f;
                uniforms.put("foldRadius", p.getFoldRadius() + foldDelta);
            }
            case BRISTORBROT -> {
                BristorbrotParams p = (BristorbrotParams) morphTarget;
                float cx = bass * morph * 0.2f;
                float cy = mid * morph * 0.15f;
                uniforms.put("juliaC", new float[]{
                    p.getJuliaCx() + cx,
                    p.getJuliaCy() + cy,
                    p.getJuliaCz()
                });
            }
            case QUATERNION_JULIA_4D -> {
                QuaternionJulia4DParams p = (QuaternionJulia4DParams) morphTarget;
                float cxMod = bass * morph * 0.2f;
                float cyMod = mid * morph * 0.15f;
                uniforms.put("juliaC", new float[]{
                    p.getJuliaCx() + cxMod,
                    p.getJuliaCy() + cyMod,
                    p.getJuliaCz(),
                    p.getJuliaCw()
                });
                uniforms.put("sliceW", p.getSliceW() + mid * morph * 0.3f);
                uniforms.put("rotXW", (float) Math.toRadians(p.getRotXW() + beat * morph * 15.0f));
                uniforms.put("rotYW", (float) Math.toRadians(p.getRotYW() + bass * morph * 10.0f));
                uniforms.put("rotZW", (float) Math.toRadians(p.getRotZW() + mid * morph * 8.0f));
            }
            default -> {
                // No morphing for this type
            }
        }
    }

    // ========================================================================
    // API compatibility with FractalizerController
    // ========================================================================

    @Override
    public void setParams(FractalParams params) {
        this.currentParams = params;
        if (params instanceof AbstractFractalParams afp) {
            setFractalType(afp.getType());
        }
    }

    /**
     * Make {@code fresh} the scene, replacing whatever the cache held for its type. This
     * is what loading a file or a chain means: the previous state of that type is gone,
     * not blended in. ({@link #setParams} keeps the cached instance when the type changes,
     * which is right for the panels and wrong for a load.)
     */
    public void replaceParams(AbstractFractalParams fresh) {
        this.currentFractalType = fresh.getType();
        this.currentParams = fresh;
        paramsCache.put(fresh.getType(), fresh);
    }

    /**
     * A scene file made the scene, as File &gt; Load does it: fresh parameters, the file's display settings (the
     * default ones when it carries none), its sky, its palette. Nothing of the scene before is left. The application
     * and every tool that shows a scene go through here: the tools used to repeat these steps, and each copy lacked
     * whichever of them the application had gained since (fresh parameters, the default display, the sky), so that a
     * scene rendered after another came out under its neighbour's exposure and bloom.
     *
     * @return false when the scene names a sky that is not there
     */
    public boolean loadScene(org.fractalizer.config.FractalConfig config) {
        AbstractFractalParams fresh = config.toFreshParams();
        replaceParams(fresh);
        config.applyPostProcessTo(engine.getPostProcessParams());
        boolean skyFound = applyEnvironmentMap(config.effects.envMap);
        updatePaletteTexture(fresh.getCustomGradient());
        return skyFound;
    }

    @Override
    public FractalParams getParams() {
        return currentParams;
    }

    @Override
    public void setViewportSize(int width, int height) {
        this.viewportWidth = Math.max(1, width);
        this.viewportHeight = Math.max(1, height);
    }

    @Override
    public int getViewportWidth() {
        return viewportWidth;
    }

    @Override
    public int getViewportHeight() {
        return viewportHeight;
    }

    @Override
    public void setExportSize(int width, int height) {
        this.exportWidth = Math.max(1, width);
        this.exportHeight = Math.max(1, height);
    }

    @Override
    public int getExportWidth() {
        return exportWidth;
    }

    @Override
    public int getExportHeight() {
        return exportHeight;
    }

    public void setPreviewSamples(int samples) {
        this.previewSamples = Math.max(1, samples);
    }

    public void setFullSamples(int samples) {
        this.fullSamples = Math.max(1, samples);
    }

    public int getFullSamples() {
        return fullSamples;
    }

    @Override
    public String getDeviceName() {
        return engine.getRenderer();
    }

    @Override
    public String getDeviceType() {
        return "GPU (OpenGL)";
    }

    public String getGLVersion() {
        return engine.getGLVersion();
    }

    public String getGLSLVersion() {
        return engine.getGLSLVersion();
    }

    /**
     * Ask the current scene where rays from the camera land: the scene's own program run on
     * the GL thread for these rays only (GLSLEngine.probe), so the answer holds for any
     * fractal, graph, hybrid chain or custom shader, at the precision the view itself has.
     * Never blocks: the result comes to {@code onResult} on the GL thread, null when the
     * scene's program is not compiled yet (a compile is pending) or there is no scene.
     *
     * @param uv screen points as (x, y) pairs in [-1, 1], y up, at most GLSLEngine.PROBE_RAYS
     */
    public void probe(float[] uv, java.util.function.Consumer<GLSLEngine.ProbeHit[]> onResult) {
        float[] rays = new float[uv.length * 2];
        for (int i = 0; i < uv.length / 2; i++) System.arraycopy(GLSLEngine.screenRay(uv[2 * i], uv[2 * i + 1]), 0, rays, 4 * i, 4);
        probeRays(rays, onResult);
    }

    /** The distance from the camera along a world direction (where it is about to move), as
     *  {@link #probe}: one hit, or null. */
    public void probeAlong(double[] direction, java.util.function.Consumer<GLSLEngine.ProbeHit[]> onResult) {
        probeRays(GLSLEngine.directionRay(direction), onResult);
    }

    /** {@link #probe} for rays already packed (GLSLEngine.screenRay / directionRay). */
    public void probeRays(float[] rays, java.util.function.Consumer<GLSLEngine.ProbeHit[]> onResult) {
        SceneSnapshot scene = snapshot();
        if (scene == null) { onResult.accept(null); return; }
        Map<String, Object> uniforms = scene.uniformsFor(scene.viewportHeight(), false);
        engine.enqueue(() -> {
            GLSLEngine.ProbeHit[] hits = null;
            try {
                if (engine.hasProgram(scene.programKey(), scene.programSource(), scene.programDefines())) {
                    hits = engine.probe(scene.programKey(), uniforms, scene.viewportWidth(), scene.viewportHeight(), rays);
                }
            } finally {
                onResult.accept(hits);        // always answered: a caller may be waiting on it
            }
        });
    }

    /** The screen point (x, y in [-1, 1], y up) at the centre of viewport pixel (x, y). */
    public float[] screenPoint(double x, double y) {
        return new float[]{ (float) ((x + 0.5) / viewportWidth * 2.0 - 1.0), (float) (1.0 - (y + 0.5) / viewportHeight * 2.0) };
    }

    /**
     * Pick the focal distance at a viewport pixel: the probe's distance along the ray
     * through that pixel, which is what the depth of field focuses on (common.glsl puts the
     * focal point on each pixel's own ray). Exact at the pixel's centre, whatever the image
     * has accumulated so far, an edge included.
     *
     * @param x X coordinate in viewport space (0 = left)
     * @param y Y coordinate in viewport space (0 = top)
     * @param onResult called on the JavaFX thread with the picked distance (-1 when there is
     *                 no surface under the pixel) and how long the answer took, in milliseconds
     */
    public void pickFocalDistance(int x, int y, java.util.function.ObjDoubleConsumer<Float> onResult) {
        long asked = System.nanoTime();
        probe(screenPoint(x, y), hits -> {
            double tookMs = (System.nanoTime() - asked) / 1e6;
            float d = hits != null && hits[0].hit() ? hits[0].distance() : -1.0f;
            System.out.printf(java.util.Locale.ROOT, "[focus] pixel (%d,%d) distance %.6g, answered in %.0f ms%n", x, y, d, tookMs);
            Platform.runLater(() -> {
                if (d > 0 && currentParams instanceof AbstractFractalParams params) {
                    params.setFocalDistance(d);
                    onResult.accept(d, tookMs);
                } else {
                    onResult.accept(-1.0f, tookMs);
                }
            });
        });
    }

    /**
     * Upload a custom gradient palette to the GPU texture.
     */
    public void updatePaletteTexture(GradientPalette gradient) {
        int resolution = 256;
        float[] rgbData = gradient.toTextureData(resolution);
        engine.updatePaletteTexture(rgbData, resolution);
    }

    /**
     * Get underlying engine for advanced use.
     */
    public GLSLEngine getEngine() {
        return engine;
    }

    /**
     * Get progressive renderer for advanced use.
     */

    @Override
    public void prepareGPUEvaluator() {
        if (currentParams instanceof AbstractFractalParams afp) {
            String shaderPath = "/shaders/fractals/" + afp.getType().getKernelName() + ".glsl";
            engine.loadEvaluatorShader(shaderPath);
        }
    }

    @Override
    public float[] evaluateGPUSlice(float zPos, float boundsHalf, int resolution) {
        Map<String, Object> uniforms = buildUniforms();
        return engine.evaluateSlice(uniforms, zPos, boundsHalf, resolution);
    }

    @Override
    public void close() {
        viewport.close();
        setFilmCleaning(false);
        engine.close();
    }
}
