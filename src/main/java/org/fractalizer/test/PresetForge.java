package org.fractalizer.test;

import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.FractalType;
import org.fractalizer.graph.GraphNode;
import org.fractalizer.graph.HybridNode;
import org.fractalizer.graph.HybridNode.DEMode;
import org.fractalizer.graph.HybridNode.Step;
import org.fractalizer.graph.HybridNode.StepType;
import org.fractalizer.ui.GLSLFractalizerController;

import javafx.application.Platform;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

/**
 * Builds demo presets and renders a preview for each, so a candidate can be judged
 * before it is kept.
 *
 * Cameras come from FractalNavigator sweet spots (see out/nav/detail_scenes.txt and the
 * traveller logs) rather than default global framings — the point of a demo preset is
 * the fine detail, which default cameras do not show.
 *
 * Usage:
 *   -Dexec.args="&lt;outDir&gt; &lt;previewDir&gt; &lt;WxH&gt; &lt;samples&gt;"
 *   -Dexec.args="presets out/presets_preview 640x360 24"
 */
public class PresetForge {

    /** Julia Mandelbulb constant validated for deep-zoom detail (see docs/RENDERING.md). */
    private static final double JCX = 0.42, JCY = 0.18, JCZ = -0.31;

    // Palette gradients — {position, r, g, b}. The gradient is what colours the
    // fractal; paletteIndex does not feed the palette texture.
    private static final float[][] AMBER = {
        {0.00f, 0.00f, 0.00f, 0.04f}, {0.25f, 0.35f, 0.00f, 0.15f},
        {0.50f, 0.90f, 0.30f, 0.00f}, {0.75f, 1.00f, 0.85f, 0.20f}, {1.00f, 1.00f, 1.00f, 0.85f}};
    private static final float[][] ICE = {
        {0.00f, 0.01f, 0.03f, 0.09f}, {0.35f, 0.06f, 0.30f, 0.55f},
        {0.65f, 0.40f, 0.78f, 0.95f}, {1.00f, 0.92f, 0.99f, 1.00f}};
    /** Clear glass: a near-white palette, so the prism presets tint nothing themselves and
     *  every colour on them comes from dispersion. */
    private static final float[][] CRYSTAL = {
        {0.00f, 0.90f, 0.94f, 1.00f}, {0.50f, 0.97f, 0.98f, 1.00f}, {1.00f, 1.00f, 1.00f, 1.00f}};
    private static final float[][] VIOLET = {
        {0.00f, 0.03f, 0.00f, 0.10f}, {0.30f, 0.32f, 0.04f, 0.45f},
        {0.60f, 0.85f, 0.25f, 0.62f}, {1.00f, 1.00f, 0.86f, 0.96f}};
    private static final float[][] SPECTRUM = {
        {0.00f, 0.08f, 0.12f, 0.47f}, {0.25f, 0.08f, 0.67f, 0.75f},
        {0.50f, 0.94f, 0.78f, 0.24f}, {0.75f, 0.86f, 0.24f, 0.24f}, {1.00f, 0.59f, 0.16f, 0.67f}};
    /** Albedo 0.39's palette. No surface uses it (every material is solid): it colours
     *  the silhouette glow, pale blue at the limb fading to deep blue, and the night sky. */
    private static final float[][] ATMOSPHERE = {
        {0.00f, 0.62f, 0.80f, 1.00f}, {0.15f, 0.22f, 0.50f, 0.98f},
        {0.45f, 0.05f, 0.12f, 0.40f}, {1.00f, 0.01f, 0.02f, 0.06f}};
    /** Albedo 0.39's sun: low, from the side, so the terminator crosses the disc. The
     *  night half-space of the city lights is turned to face away from it. */
    private static final float[] SUN = {2.6f, 0.7f, 0.5f};
    private static final float[][] EMERALD = {
        {0.00f, 0.01f, 0.05f, 0.03f}, {0.35f, 0.04f, 0.33f, 0.20f},
        {0.70f, 0.45f, 0.85f, 0.38f}, {1.00f, 0.95f, 1.00f, 0.78f}};

    // --- Hybrid chains: several formulas composed inside one iteration loop. No CSG
    // combination of two finished distance fields can reach these shapes. ---

    private static Step bulbStep(float power) {
        Step s = new Step(StepType.BULB);
        s.setPower(power);
        return s;
    }

    private static Step boxFoldStep(float scale, float minR, float fixedR, float limit) {
        Step s = new Step(StepType.BOX_FOLD);
        s.setScale(scale); s.setMinRadius(minR); s.setFixedRadius(fixedR); s.setFoldLimit(limit);
        return s;
    }

    private static Step rotateStep(float rx, float ry, float rz) {
        Step s = new Step(StepType.ROTATE);
        s.setRotX(rx); s.setRotY(ry); s.setRotZ(rz);
        return s;
    }

    static Map<String, Supplier<SceneBuilder>> presets() {
        Map<String, Supplier<SceneBuilder>> p = new LinkedHashMap<>();

        // --- Julia Mandelbulb: fractal at every scale, unlike the Mandelbrot form ---
        p.put("JULIA_BULB_OVERVIEW", () -> SceneBuilder.mandelbulb()
                .param("maxIterations", 20)
                .param("juliaCx", JCX).param("juliaCy", JCY).param("juliaCz", JCZ)
                .camera(0f, 0.30f, -2.30f).lookAt(0f, 0.30f, 0f).fov(45)
                .gradient(SPECTRUM).coloringMode(10)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.14f, 0.22f, 0.62f, 1.0f)
                .lightDir(2, 3, -2).lightIntensity(1.3f)
                .ambientColor(0.10f, 0.14f, 0.22f).ambientIntensity(0.35f)
                .palette(2).colorStrength(0.9f)
                .metalness(0.25f).roughness(0.45f));

        p.put("JULIA_BULB_SWEETSPOT", () -> SceneBuilder.mandelbulb()
                .param("maxIterations", 20)
                .param("juliaCx", JCX).param("juliaCy", JCY).param("juliaCz", JCZ)
                .camera(0f, 0.319f, -1.461f).lookAt(0f, 0.457f, -0.793f).fov(45)
                .gradient(VIOLET)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.10f, 0.48f, 0.50f, 1.0f)
                .lightDir(2.5f, 2.0f, -1.5f).lightIntensity(1.6f)
                .ambientColor(0.07f, 0.08f, 0.13f).ambientIntensity(0.18f)
                .palette(5).colorStrength(1.0f)
                .metalness(0.15f).roughness(0.45f));

        p.put("JULIA_BULB_ABYSS", () -> SceneBuilder.mandelbulb()
                .param("maxIterations", 20)
                .param("juliaCx", JCX).param("juliaCy", JCY).param("juliaCz", JCZ)
                .camera(0f, 0.450f, -0.827f).lookAt(0f, 0.457f, -0.793f).fov(45)
                .detailLOD(2f, 24)
                .gradient(SPECTRUM).coloringMode(9)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.18f, 0.16f, 0.60f, 1.0f)
                .lightDir(2f, 1.5f, -2f).lightIntensity(1.4f)
                .ambientColor(0.16f, 0.12f, 0.10f).ambientIntensity(0.45f)
                .palette(1).colorStrength(1.1f)
                .metalness(0.35f).roughness(0.30f));

        p.put("JULIA_BULB_CORAL", () -> SceneBuilder.mandelbulb()
                .param("maxIterations", 20).param("power", 8.0)
                .param("juliaCx", -0.15).param("juliaCy", 0.55).param("juliaCz", 0.20)
                .camera(0f, 0f, -2.40f).lookAt(0f, 0f, 0f).fov(45)
                .gradient(ICE)
                .pathTracing(true).rimIntensity(0.03f).skyType(2)
                .lightDir(-2f, 2.5f, -2f).lightIntensity(1.4f)
                .ambientColor(0.10f, 0.16f, 0.20f).ambientIntensity(0.35f)
                .palette(4).colorStrength(0.8f)
                .metalness(0.4f).roughness(0.3f));

        // --- Found by JuliaProspector, not by hand: constants sitting on the Mandelbulb
        // boundary whose Julia sets branch instead of closing into a ball. ---
        p.put("JULIA_FOUND_BRANCH", () -> SceneBuilder.mandelbulb()
                .param("maxIterations", 20)
                .param("juliaCx", -0.2422).param("juliaCy", 0.9995).param("juliaCz", 0.2219)
                .camera(1.20f, 0.85f, -1.85f).lookAt(0f, 0f, 0f).fov(50)
                .gradient(SPECTRUM).coloringMode(9)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.42f, 0.14f, 0.52f, 1.0f)
                .lightDir(2f, 2.5f, -2f).lightIntensity(1.4f)
                .ambientColor(0.09f, 0.14f, 0.18f).ambientIntensity(0.32f)
                .colorStrength(0.9f).metalness(0.35f).roughness(0.35f));

        p.put("JULIA_FOUND_CLUSTER", () -> SceneBuilder.mandelbulb()
                .param("maxIterations", 20)
                .param("juliaCx", 0.7126).param("juliaCy", 0.7796).param("juliaCz", 0.2602)
                .camera(1.20f, 0.85f, -1.85f).lookAt(0f, 0f, 0f).fov(50)
                .gradient(SPECTRUM).coloringMode(9)
                .pathTracing(true).rimIntensity(0.03f).skyType(2)
                .lightDir(-1.8f, 2.2f, -2f).lightIntensity(1.4f)
                .ambientColor(0.12f, 0.10f, 0.18f).ambientIntensity(0.34f)
                .colorStrength(0.9f).metalness(0.3f).roughness(0.4f));

        p.put("HYBRID_BOXBULB", () -> SceneBuilder.nodeGraph(new HybridNode(
                    java.util.List.of(bulbStep(8f), boxFoldStep(1.2f, 0.5f, 1f, 1f),
                                      new Step(StepType.ADD_C)),
                    12, 8f, DEMode.LOG))
                .camera(1.26f, 0.90f, -2.55f).lookAt(0f, 0f, 0f).fov(50)
                .gradient(SPECTRUM).coloringMode(10)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.16f, 0.20f, 0.72f, 1.0f)
                .lightDir(2f, 3f, -2f).lightIntensity(1.3f)
                .ambientColor(0.10f, 0.13f, 0.20f).ambientIntensity(0.33f)
                .colorStrength(1.0f).paletteOffset(0.05f)
                .metalness(0.35f).roughness(0.35f));

        p.put("HYBRID_ROTOBOX", () -> SceneBuilder.nodeGraph(new HybridNode(
                    java.util.List.of(bulbStep(6f), rotateStep(24f, 37f, 0f),
                                      boxFoldStep(1.3f, 0.5f, 1f, 1f), new Step(StepType.ADD_C)),
                    12, 8f, DEMode.LOG))
                .camera(1.26f, 0.90f, -2.55f).lookAt(0f, 0f, 0f).fov(50)
                .gradient(SPECTRUM).coloringMode(11)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.10f, 0.52f, 0.55f, 1.0f)
                .lightDir(-1.8f, 2.4f, -2f).lightIntensity(1.4f)
                .ambientColor(0.09f, 0.13f, 0.20f).ambientIntensity(0.33f)
                .colorStrength(1.0f).paletteOffset(0.45f).metalness(0.4f).roughness(0.3f));

        // --- Mandelbox: self-similar, holds detail at any zoom; LOD earns its cost here ---
        p.put("MANDELBOX_DEEP", () -> SceneBuilder.mandelbox()
                .param("scale", 2.0).param("minRadius", 0.25)
                .camera(-1.4863f, 1.4465f, -6.0484f).lookAt(-1.45361f, 1.45941f, -6.01285f).fov(45)
                .detailLOD(2f, 24)
                .gradient(SPECTRUM).coloringMode(10)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.16f, 0.20f, 0.72f, 1.0f)
                .lightDir(2, 3, -1).lightIntensity(1.9f)
                .ambientColor(0.12f, 0.16f, 0.22f).ambientIntensity(0.55f)
                .palette(3).colorStrength(0.85f)
                .metalness(0.5f).roughness(0.25f));

        p.put("MANDELBOX_LEDGE", () -> SceneBuilder.mandelbox()
                .param("scale", 2.0).param("minRadius", 0.25)
                .camera(-1.5518f, 1.4207f, -6.1194f).lookAt(-1.45361f, 1.45941f, -6.01285f).fov(45)
                .detailLOD(2f, 24)
                .gradient(VIOLET)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.12f, 0.45f, 0.48f, 1.0f)
                .lightDir(-1.5f, 2.5f, -2f).lightIntensity(1.4f)
                .ambientColor(0.10f, 0.12f, 0.18f).ambientIntensity(0.30f)
                .palette(0).colorStrength(1.0f)
                .metalness(0.2f).roughness(0.5f));

        // --- Detail camera from the traveller manifest ---
        p.put("MENGER_WALL", () -> SceneBuilder.menger()
                .camera(-0.21993f, 1.03134f, -2.08363f).lookAt(-0.57876f, -0.08390f, -0.96397f).fov(50)
                .gradient(SPECTRUM).coloringMode(9)
                .pathTracing(true).rimIntensity(0.03f).skyType(1)
                .nebula(0.62f, 0.30f, 0.10f, 1.0f)
                .lightDir(2, 3, -2).lightIntensity(1.3f)
                .ambientColor(0.12f, 0.14f, 0.20f).ambientIntensity(0.35f)
                .palette(4).colorStrength(0.9f)
                .metalness(0.4f).roughness(0.35f));

        // --- The Labyrinth: a world to walk, not a view. An infinite stone maze (the
        // Menger sponge, from inside) whose central junction is Jareth's Escher room:
        // three staircases, each climbing under its own gravity, and the crystal ball.
        // Walk with the arrow keys; the lantern is on the camera.
        p.put("LABYRINTH", () -> SceneBuilder.nodeGraph(labyrinthWorld())
                .camera(0f, -0.21f, -0.92f).lookAt(0f, -0.14f, 0f).fov(62)
                .moveSpeed(0.02f)
                .maxRaySteps(400)
                .gradient(STONE).coloringMode(0)
                .pathTracing(true).rimIntensity(0.0f).skyType(1)
                .nebula(0.05f, 0.04f, 0.10f, 1.0f)
                .lightDir(0.4f, 1.0f, -0.3f).lightIntensity(0.35f)
                .ambientColor(0.42f, 0.36f, 0.30f).ambientIntensity(0.38f)
                .lantern(4.0f, 2.0f, 1.0f, 0.82f, 0.62f)
                .fog(0.10f).fogColor(0.30f, 0.24f, 0.18f)
                .colorStrength(0.8f).metalness(0.05f).roughness(0.8f));

        p.put("CATHEDRAL", () -> SceneBuilder.nodeGraph(cathedral())
                .camera(1.25f, 0f, 0f).lookAt(2.0f, 0f, 0f).fov(70)
                .moveSpeed(0.02f)
                .maxRaySteps(400)
                .gradient(SANDSTONE).coloringMode(10)
                .pathTracing(true).maxBounces(8).rimIntensity(0.0f).skyType(0).skyIntensity(1.0f)
                .lightDir(1.0f, 0.45f, -0.5f).lightColor(1.0f, 0.84f, 0.62f).lightIntensity(7.0f)
                .ambientColor(0.30f, 0.36f, 0.50f).ambientIntensity(0.3f)
                .colorStrength(0.75f).metalness(0.0f).roughness(0.75f));

        // --- Albedo 0.39: a world seen from orbit at dawn. The overview effect, the thing
        // astronauts come back with: one sphere, no borders. Continents are a sphere carved
        // by the engine's fractal noise, the sea a smooth sphere underneath, so every
        // coastline is an iso-line of fbm; snow above one radius, ice beyond one latitude;
        // a single low sun draws the terminator; the rim light is the atmosphere.
        p.put("ALBEDO_039", () -> SceneBuilder.nodeGraph(blueWorld())
                .camera(1.0f, 0.6f, -2.55f).lookAt(0.02f, 0.0f, 0.08f).fov(48)
                .moveSpeed(0.05f)
                .maxRaySteps(300)
                .gradient(ATMOSPHERE).coloringMode(0)
                .pathTracing(false).rimIntensity(0.45f).skyType(1)
                .nebula(0.02f, 0.03f, 0.09f, 0.5f)
                .lightDir(SUN[0], SUN[1], SUN[2]).lightColor(1.0f, 0.92f, 0.80f).lightIntensity(2.3f)
                .ambientColor(0.16f, 0.28f, 0.60f).ambientIntensity(0.07f)
                .glowIntensity(0.25f)
                .specular(1.0f, 90f)
                .colorStrength(1.0f).metalness(0.0f).roughness(0.7f));

        // --- Prisms: the demo scenes for spectral dispersion. A fractal made of glass is a
        // poor prism: light entering its folds crosses surface after surface and the path is
        // exhausted before it comes out (the first two attempts, a glass Mandelbulb and a
        // glass Menger sponge, rendered black). So the gem is a convex primitive of glass,
        // and the fractal is what is seen through it, refracted and dispersed. Dispersion
        // is set high enough to read at a glance (flint glass is 0.013).
        p.put("PRISM_GEM", () -> prismGemScene(org.fractalizer.graph.PrimitiveNode.PrimitiveType.OCTAHEDRON, 0.5f, 1.7f));

        // --- Caustics: the sun through the glass, onto what is seen (docs/RENDERING.md,
        // Caustics). The lens in front of the fractal, the sun from the side so its focus
        // lands beside the ball on the fractal, in view; and the textbook case, a glass
        // ball on a slab, the bright crescent under it rimmed by the dispersion.
        p.put("CAUSTIC_LENS", () -> SceneBuilder.nodeGraph(lensOnBulb())
                .camera(0f, 0.2f, -3.0f).lookAt(0f, 0f, 0f).fov(40)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).ior(1.5f).dispersion(0.030f).roughness(0.5f)
                .pathTracing(true).maxBounces(8).rimIntensity(0.0f).skyType(1)
                .nebula(0.02f, 0.02f, 0.05f, 0.3f)
                .lightDir(1.5f, 0.8f, -1.2f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(3.5f)
                .ambientColor(0.4f, 0.45f, 0.55f).ambientIntensity(0.25f)
                .caustics(2.5f).causticPhotons(512)
                .colorStrength(1.0f).metalness(0.0f));

        // --- The beam: the additional light as a cylinder fixed in the world (a laser), here
        // across a dim slab onto a matte block: the disc it paints, the shadow behind.
        p.put("BEAM_SLAB", () -> SceneBuilder.nodeGraph(SceneBuilder.union(SceneBuilder.slab(2.6f), matteBlock()))
                .camera(0f, 1.6f, -3.2f).lookAt(0f, 0.3f, 0f).fov(42)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).roughness(0.6f)
                .pathTracing(true).maxBounces(4).rimIntensity(0.0f).skyType(3)
                .lightDir(0.3f, 1.0f, -0.4f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(0.15f)
                .ambientColor(0.5f, 0.55f, 0.65f).ambientIntensity(0.05f)
                .beam(-2.5f, 0.6f, 0.0f, 1.0f, -0.15f, 0.0f, 0.12f, 6.0f, 1.0f, 0.97f, 0.9f, 12.0f)
                .colorStrength(1.0f).metalness(0.0f));

        // The acceptance scene of one light transport: a white beam, a glass prism, the fog.
        // The beam enters the left face, disperses, leaves the right face as a fan of colour
        // seen in the air (photons scattering in the fog past the glass) and lands as a
        // spectrum on a screen (a caustic). Nothing else lights the scene.
        // Seen from the front and a little to the left, as the album cover: the beam comes in
        // from the left, the fan leaves to the right. A faint gradient sky gives the glass
        // something to reflect (in a black room a prism is invisible), the beam's glow in the
        // fog is what its faces show of it, and bloom is the halo a bright beam has on film.
        p.put("PRISM_BEAM", () -> prismBeam().camera(-0.4f, 1.3f, -2.6f).lookAt(0.7f, 0.4f, 0f));
        p.put("LASER_SPONGE", () -> laserFractal().camera(-1.5f, 1.35f, -2.1f).lookAt(0.25f, 0.5f, 0.05f).fov(46).dof(3.0f, 0.015f));
        p.put("LASER_TABLE", () -> laserTable().camera(-1.0f, 2.0f, -3.7f).lookAt(-0.6f, 0.3f, -0.1f).fov(54).dof(4.6f, 0.02f));

        // The beam in fog onto a glass ball: the beam seen in the air (the camera rays' march),
        // the ball's caustic and the beam's light through the ball seen in the air (photons).
        p.put("BEAM_FOG", () -> SceneBuilder.nodeGraph(SceneBuilder.union(SceneBuilder.slab(2.6f), SceneBuilder.glassBall(0.4f, 1.5f, 0.02f)))
                .camera(0.6f, 1.4f, -3.0f).lookAt(0f, 0.35f, 0f).fov(42)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).ior(1.5f).dispersion(0.02f).roughness(0.6f)
                .pathTracing(true).maxBounces(6).rimIntensity(0.0f).skyType(3)
                .lightDir(0.3f, 1.0f, -0.4f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(0.1f)
                .ambientColor(0.5f, 0.55f, 0.65f).ambientIntensity(0.03f)
                .beam(-2.5f, 0.55f, 0.0f, 1.0f, -0.05f, 0.0f, 0.1f, 6.0f, 1.0f, 0.97f, 0.9f, 14.0f)
                .fog(0.25f).fogColor(0.8f, 0.85f, 0.9f)
                .caustics(3.0f).causticPhotons(512)
                .colorStrength(1.0f).metalness(0.0f));

        p.put("CAUSTIC_BALL", () -> SceneBuilder.nodeGraph(SceneBuilder.union(SceneBuilder.glassBall(0.5f, 1.5f, 0.02f), SceneBuilder.slab(2.6f)))
                .camera(0f, 1.7f, -3.4f).lookAt(0f, 0.35f, 0f).fov(42)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).ior(1.5f).dispersion(0.030f).roughness(0.6f)
                .pathTracing(true).maxBounces(6).rimIntensity(0.0f).skyType(3)
                .lightDir(1.1f, 0.9f, -0.6f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(3.0f)
                .ambientColor(0.5f, 0.55f, 0.65f).ambientIntensity(0.15f)
                .caustics(3.0f).causticPhotons(512)
                .colorStrength(1.0f).metalness(0.0f));

        // A test scene for reflection and refraction: a mirror ball and a glass ball on a
        // matte slab, a Mandelbulb behind them, a cloudy sky. One look says whether the
        // mirror shows the bulb and the sky, and whether the glass shows them upside down.
        p.put("MIRROR_GLASS", () -> SceneBuilder.nodeGraph(mirrorAndGlass())
                .camera(0f, 0.55f, -2.4f).lookAt(0f, 0.3f, 0.3f).fov(45)
                .gradient(SPECTRUM).coloringMode(9)
                .materialType(0).ior(1.5f).roughness(0.5f)
                .pathTracing(true).maxBounces(8).rimIntensity(0.0f).skyType(0)
                .lightDir(1.2f, 2.0f, -1.5f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(3.0f)
                .ambientColor(0.5f, 0.55f, 0.65f).ambientIntensity(0.2f)
                .colorStrength(1.0f).metalness(0.0f)
                .description("Test scene for reflection and refraction: a mirror ball and a glass ball on a slab, a Mandelbulb behind them. "
                        + "Path tracing on; in classic shading the mirror shows as a dark ball and the glass as an opaque one."));

        // The same fractal behind a glass sphere: a lens, the detail magnified and fringed.
        p.put("PRISM_LENS", () -> SceneBuilder.nodeGraph(prismGem(org.fractalizer.graph.PrimitiveNode.PrimitiveType.SPHERE, 0.55f, 1.5f))
                .camera(0f, 0.2f, -3.0f).lookAt(0f, 0f, 0f).fov(40)
                .gradient(SPECTRUM).coloringMode(9)
                .materialType(0).ior(1.5f).dispersion(0.030f).roughness(0.5f)
                .pathTracing(true).maxBounces(8).rimIntensity(0.0f).skyType(1)
                .nebula(0.02f, 0.02f, 0.05f, 0.3f)
                .lightDir(1.5f, 2.5f, -2.5f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(3.0f)
                .ambientColor(0.4f, 0.45f, 0.55f).ambientIntensity(0.25f)
                .colorStrength(1.0f).metalness(0.0f));

        p.putAll(TestScenes.all());       // one scene per side of the engine
        return p;
    }

    /** The prism gem scene: a glass octahedron in front of a near-white Mandelbulb, the sun
     *  behind the camera. */
    private static SceneBuilder prismGemScene(org.fractalizer.graph.PrimitiveNode.PrimitiveType shape, float radius, float ior) {
        return SceneBuilder.nodeGraph(prismGem(shape, radius, ior))
                .camera(0f, 0.2f, -3.0f).lookAt(0f, 0f, 0f).fov(40)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).ior(ior).dispersion(0.030f).roughness(0.5f)
                .pathTracing(true).maxBounces(8).rimIntensity(0.0f).skyType(1)
                .nebula(0.02f, 0.02f, 0.05f, 0.3f)
                .lightDir(1.5f, 2.5f, -2.5f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(3.0f)
                .ambientColor(0.4f, 0.45f, 0.55f).ambientIntensity(0.25f)
                .colorStrength(1.0f).metalness(0.0f);
    }

    /** A polished metal ball left, a clear glass ball right (radius 0.35, resting on the
     *  slab), a Mandelbulb standing behind them. */
    static org.fractalizer.graph.GraphNode mirrorAndGlass() {
        org.fractalizer.graph.PrimitiveNode ball = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.SPHERE);
        ball.setSizeX(0.35f);
        org.fractalizer.graph.MaterialNode mirror = material(SceneBuilder.translate(ball, -0.45f, 0.35f, 0f), 0.95f, 0.95f, 0.97f, 0.0f, 0f);
        mirror.setMaterialType(org.fractalizer.graph.MaterialNode.TYPE_METALLIC);
        mirror.setMetallic(1f);
        mirror.setName("Mirror ball");
        org.fractalizer.graph.GraphNode glass = SceneBuilder.translate(SceneBuilder.glassBall(0.35f, 1.5f, 0.02f), 0.45f, -0.084f, 0f);
        glass.setName("Glass ball");
        org.fractalizer.graph.GraphNode bulb = SceneBuilder.translate(SceneBuilder.scale(SceneBuilder.fractal(org.fractalizer.fractals.FractalType.MANDELBULB), 0.55f), 0f, 0.62f, 1.3f);
        bulb.setName("Mandelbulb");
        return SceneBuilder.union(SceneBuilder.union(mirror, glass), SceneBuilder.union(bulb, SceneBuilder.slab(3.0f)));
    }

    /** A matte block standing on the slab, a little to the right, turned a bit. */
    static org.fractalizer.graph.GraphNode matteBlock() {
        org.fractalizer.graph.PrimitiveNode block = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.BOX);
        block.setSizeX(0.35f); block.setSizeY(0.4f); block.setSizeZ(0.35f);
        org.fractalizer.graph.MaterialNode m = material(SceneBuilder.translate(SceneBuilder.rotate(block, 0f, 20f, 0f), 0.4f, 0.4f, 0.1f), 0.85f, 0.35f, 0.3f, 0.6f, 0f);
        m.setMaterialType(0);
        return m;
    }

    /** A small glass ball off to the side in front of the Mandelbulb, a lens: with the sun
     *  from the right its focus lands on the fractal beside the ball, in view. */
    static org.fractalizer.graph.GraphNode lensOnBulb() {
        org.fractalizer.graph.PrimitiveNode ball = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.SPHERE);
        ball.setSizeX(0.35f);
        org.fractalizer.graph.MaterialNode glass = material(ball, 1f, 1f, 1f, 0.02f, 0f);
        glass.setMaterialType(2);
        glass.setIor(1.5f);
        org.fractalizer.graph.GraphNode lens = SceneBuilder.translate(glass, 0.55f, 0.15f, -0.9f);
        org.fractalizer.graph.GraphNode bulb = SceneBuilder.translate(SceneBuilder.scale(SceneBuilder.fractal(org.fractalizer.fractals.FractalType.MANDELBULB), 1.15f), 0f, 0f, 0.9f);
        return SceneBuilder.union(lens, bulb);
    }

    /** A glass primitive in front of a matte Mandelbulb: the fractal seen through a prism,
     *  refracted and dispersed, with the rest of it visible around the glass. */
    static org.fractalizer.graph.GraphNode prismGem(org.fractalizer.graph.PrimitiveNode.PrimitiveType shape, float radius, float ior) {
        org.fractalizer.graph.PrimitiveNode gem = new org.fractalizer.graph.PrimitiveNode(shape);
        gem.setSizeX(radius);
        org.fractalizer.graph.MaterialNode glass = material(SceneBuilder.rotate(gem, 0.35f, 0.6f, 0.15f), 1f, 1f, 1f, 0.02f, 0f);
        glass.setMaterialType(2);
        glass.setIor(ior);
        org.fractalizer.graph.GraphNode gemInFront = SceneBuilder.translate(glass, 0.15f, -0.05f, -1.0f);
        org.fractalizer.graph.GraphNode bulb = SceneBuilder.translate(SceneBuilder.scale(SceneBuilder.fractal(org.fractalizer.fractals.FractalType.MANDELBULB), 1.15f), 0f, 0f, 0.9f);
        return SceneBuilder.union(gemInFront, bulb);
    }

    /**
     * The blue world. Radii: sea 1.00; land 1.022 carved down by fractal noise, so the
     * basins fall below the sea and the plateaus stay above it; green to 1.013, brown to
     * 1.019, snow above; ice caps beyond |y| ~ 0.83, their edge carved by the same noise;
     * city lights on the night side; a moon, cratered by the same noise, far enough away
     * that the silhouette glow is a line on it and not an atmosphere.
     */
    static org.fractalizer.graph.GraphNode blueWorld() {
        // The graph is a tree, not a DAG: every branch builds its own copy of the land.
        // A node used twice is serialized twice anyway, and the compiler would emit it twice.
        org.fractalizer.graph.GraphNode temperate = SceneBuilder.subtract(colouredGlobe(), polarCaps());
        temperate.setName("Temperate");
        org.fractalizer.graph.GraphNode ice = material(SceneBuilder.intersect(globeShape(), polarCaps()), 0.92f, 0.96f, 1.0f, 0.6f, 0f);
        ice.setName("Ice");
        org.fractalizer.graph.GraphNode planet = SceneBuilder.union(temperate, ice);
        planet.setName("Planet");

        // No clouds: a shell carved by fbm gives plates with smooth edges (ice floes), and
        // the moss effect only fuzzes a surface it cannot open. A distance field has no
        // soft edge to offer. No glass atmosphere either: a black disc under path tracing,
        // a white ball under classic shading. The halo is the rim light.
        org.fractalizer.graph.GraphNode world = SceneBuilder.union(SceneBuilder.union(planet, cityLights()), moon());
        world.setName("Albedo 0.39");
        return world;
    }

    /** Land relief: sea level is radius 1. */
    private static final float LAND_R = 1.022f;

    /**
     * The carved land on a base sphere of radius {@code r}. Two passes of the erosion
     * effect, both position-based, so the same carve lands on any base radius: thermal
     * noise at scale 2 for the continents (carve = fbm * 0.056), fine signed weathering
     * for the mountains. Half the relief of the first passes: at 0.112 the coasts were
     * 280 km cliffs at Earth scale, and drew themselves as black shadow bands on the sea
     * at dawn and as grey rim-lit lines on the night side. A third pass at a middle scale was tried for hill ranges and
     * drew concentric rings around the night pole: out. The sea (radius 1) shows where
     * the carve exceeds r - 1.
     */
    private static org.fractalizer.graph.GraphNode land(float r) {
        org.fractalizer.graph.GraphNode land = SceneBuilder.erode(sphere(r), 0.4f, 4.0f, 2.0f, 2);   // continents
        land = SceneBuilder.erode(land, 0.45f, 4.0f, 0.5f, 3);                                       // mountains
        land.setName("Land");
        return land;
    }

    /** Land and sea, bare geometry. */
    private static org.fractalizer.graph.GraphNode globeShape() {
        return SceneBuilder.union(land(LAND_R), sphere(1.0f));
    }

    /**
     * Land and sea with their colours. The land is one eroded sphere cut into altitude
     * bands by spheres: green up to 1.013, brown to 1.019, snow above.
     * The sea is cut in two by the land raised 0.0007 (0.0015 at twice the relief): where that raised land reaches the
     * sea surface the water is shallow, turquoise; elsewhere deep blue. Every band is a
     * disjoint piece, so no two materials compete for one surface point.
     */
    private static org.fractalizer.graph.GraphNode colouredGlobe() {
        org.fractalizer.graph.GraphNode lowland = material(SceneBuilder.intersect(land(LAND_R), sphere(1.013f)), 0.16f, 0.34f, 0.13f, 0.85f, 0f);
        lowland.setName("Lowland");
        org.fractalizer.graph.GraphNode highland = material(SceneBuilder.intersect(SceneBuilder.subtract(land(LAND_R), sphere(1.013f)), sphere(1.019f)), 0.50f, 0.40f, 0.26f, 0.9f, 0f);
        highland.setName("Highland");
        org.fractalizer.graph.GraphNode snow = material(SceneBuilder.subtract(land(LAND_R), sphere(1.019f)), 0.93f, 0.95f, 0.98f, 0.8f, 0f);
        snow.setName("Snow");
        org.fractalizer.graph.GraphNode landBands = SceneBuilder.union(lowland, SceneBuilder.union(highland, snow));

        org.fractalizer.graph.GraphNode shallow = material(SceneBuilder.intersect(sphere(1.0f), land(LAND_R + 0.0007f)), 0.12f, 0.40f, 0.50f, 0.15f, 0f);
        shallow.setName("Shallows");
        org.fractalizer.graph.GraphNode deep = material(SceneBuilder.subtract(sphere(1.0f), land(LAND_R + 0.0007f)), 0.03f, 0.10f, 0.30f, 0.10f, 0f);
        deep.setName("Ocean");
        return SceneBuilder.union(landBands, SceneBuilder.union(shallow, deep));
    }

    /**
     * Two slabs whose bottom face starts at |y| = 0.80; what they cut out of the globe is
     * polar ice. The face is carved by the continents' thermal noise at scale 0.5, up to
     * 0.15 deep (K = 0.35 x 20 x 1 x 0.5 x 0.05), so the edge of the ice wanders between
     * |y| = 0.80 and 0.95 in about nine lobes around the cap, with a fine weathering pass
     * on top: a fractal line, not the lid a flat cut gave. A first try at 0.06 deep read
     * as a straight line from orbit; the carve only recedes, so the slab starts low.
     */
    private static org.fractalizer.graph.GraphNode polarCaps() {
        return SceneBuilder.union(polarCap(1f), polarCap(-1f));
    }

    private static org.fractalizer.graph.GraphNode polarCap(float sign) {
        org.fractalizer.graph.GraphNode slab = SceneBuilder.erode(box(2.0f, 0.40f, 2.0f), 1.0f, 20.0f, 0.5f, 2);
        slab = SceneBuilder.erode(slab, 0.9f, 4.0f, 0.15f, 3);
        return SceneBuilder.translate(slab, 0f, sign * 1.20f, 0f);
    }

    /**
     * City lights. A skin 0.003 thick on the land (the land raised 0.003, minus the land)
     * kept where three masks agree, then lit. The fine mask is the land itself carved by
     * the signed weathering noise at scale 0.10 (+-0.009): where the noise is below its
     * zero the mask surface rises above the land and the skin survives, as blobs a few
     * hundredths wide with the irregular outlines of towns, about four tenths of the
     * ground; a lattice of spheres tried first read as a grid. The coarse mask is a sphere
     * of radius 1.05 carved by the thermal noise at scale 0.7, 0.10 deep (K = 0.35 x 8 x 1
     * x 0.7 x 0.05): clusters, and more of them in the lowlands, since its surface is
     * above the low ground far more often than above the plateaus (a 0.15 carve left one
     * town in a hundred). The third is the night side of the terminator. Above the sea,
     * and emissive sodium orange, so the dark half of the world is not empty.
     */
    private static org.fractalizer.graph.GraphNode cityLights() {
        org.fractalizer.graph.GraphNode skin = SceneBuilder.subtract(land(LAND_R + 0.003f), land(LAND_R));
        org.fractalizer.graph.GraphNode towns = SceneBuilder.erode(land(LAND_R), 1.0f, 20.0f, 0.10f, 3);
        org.fractalizer.graph.GraphNode clusters = SceneBuilder.erode(sphere(1.05f), 1.0f, 8.0f, 0.7f, 2);
        org.fractalizer.graph.GraphNode lights = SceneBuilder.intersect(skin, towns);
        lights = SceneBuilder.intersect(lights, clusters);
        lights = SceneBuilder.intersect(lights, nightSide(0.10f));
        lights = SceneBuilder.subtract(lights, sphere(1.0015f));
        lights = material(lights, 1.0f, 0.45f, 0.12f, 0.5f, 1.0f);
        lights.setName("City lights");
        return lights;
    }

    /**
     * The half-space {@code dot(p, sun) < -margin}: a box of half-size 2 whose local +x
     * axis is turned onto the sun direction, pushed 2 + margin away from it. The transform
     * node rotates the position about X, then Y, then Z, so the local x axis in world
     * space is (cz*cy, -sz, cz*sy): ry = atan2(sun.z, sun.x), rz = -asin(sun.y).
     */
    private static org.fractalizer.graph.GraphNode nightSide(float margin) {
        double len = Math.sqrt(SUN[0] * SUN[0] + SUN[1] * SUN[1] + SUN[2] * SUN[2]);
        double lx = SUN[0] / len, ly = SUN[1] / len, lz = SUN[2] / len;
        float ry = (float) Math.toDegrees(Math.atan2(lz, lx));
        float rz = (float) Math.toDegrees(-Math.asin(ly));
        org.fractalizer.graph.GraphNode half = SceneBuilder.translate(box(2f, 3f, 3f), -(2f + margin), 0f, 0f);
        return SceneBuilder.rotate(half, 0f, ry, rz);
    }

    /**
     * The moon, on the same line of sight from the shipped camera as before but five
     * times farther and five times larger, so it keeps its size in the frame while the
     * silhouette glow, a fixed width in world units, shrinks from an atmosphere it has
     * no right to into a thin line. Craters by the weathering noise, scaled with it.
     */
    private static org.fractalizer.graph.GraphNode moon() {
        float k = 5f;
        org.fractalizer.graph.GraphNode ball = SceneBuilder.erode(sphere(0.27f * k), 1.0f, 6.0f, 0.4f * k, 3);
        // camera (1.0, 0.6, -2.55) -> old moon (-1.55, 0.95, -0.55), extended k times
        org.fractalizer.graph.GraphNode moon = material(SceneBuilder.translate(ball,
                1.0f + k * (-1.55f - 1.0f), 0.6f + k * (0.95f - 0.6f), -2.55f + k * (-0.55f + 2.55f)),
                0.30f, 0.29f, 0.28f, 0.95f, 0f);
        moon.setName("Moon");
        return moon;
    }

    private static org.fractalizer.graph.PrimitiveNode sphere(float radius) {
        org.fractalizer.graph.PrimitiveNode s = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.SPHERE);
        s.setSizeX(radius);
        return s;
    }

    private static org.fractalizer.graph.PrimitiveNode box(float hx, float hy, float hz) {
        org.fractalizer.graph.PrimitiveNode b = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.BOX);
        b.setSizeX(hx); b.setSizeY(hy); b.setSizeZ(hz);
        return b;
    }

    /** Warm sandstone, for the parts of the labyrinth that keep the palette. */
    /** Pale stone, gilding, rose and a little glass blue: the cathedral's. */
    private static final float[][] SANDSTONE = {
        {0.00f, 0.90f, 0.84f, 0.72f}, {0.30f, 0.96f, 0.80f, 0.50f},
        {0.55f, 0.88f, 0.62f, 0.50f}, {0.78f, 0.60f, 0.70f, 0.86f}, {1.00f, 0.96f, 0.93f, 0.86f}};
    private static final float[][] STONE = {
        {0.00f, 0.22f, 0.17f, 0.12f}, {0.45f, 0.55f, 0.46f, 0.34f},
        {0.80f, 0.72f, 0.64f, 0.50f}, {1.00f, 0.86f, 0.80f, 0.66f}};

    /**
     * The labyrinth's node graph. The maze is a Menger sponge of side 2, so its
     * corridors are 2/3 wide and its central junction (|x|,|y|,|z| < 1/3) is a room with
     * six doorways. The staircases live in that room: each is a box step repeated along
     * a diagonal — a rotation, a 1D repetition along X, and the inverse rotation, so the
     * steps stay axis-aligned while their line climbs — clipped to the room by an
     * intersection. The same staircase turned about Z climbs under a sideways gravity,
     * turned about X under a third; that is the Escher room. The crystal is an emissive
     * sphere at the centre.
     */
    static org.fractalizer.graph.GraphNode labyrinthWorld() {
        org.fractalizer.graph.FractalNode menger = SceneBuilder.fractal(FractalType.MENGER_SPONGE);
        org.fractalizer.fractals.MengerSpongeParams mp = (org.fractalizer.fractals.MengerSpongeParams) menger.getFractalParams();
        mp.setMaxIterations(6);
        mp.setScale(3f);
        mp.setOffset(1f, 1f, 1f);
        org.fractalizer.graph.GraphNode walls = SceneBuilder.erode(menger, 0.02f, 1.5f, 2.5f);
        walls = material(walls, 0.56f, 0.47f, 0.36f, 0.85f, 0f);
        walls.setName("Stone maze");

        org.fractalizer.graph.GraphNode stairsA = staircase();                     // climbs +Y along +X
        stairsA = SceneBuilder.translate(stairsA, 0f, 0f, -0.16f);
        org.fractalizer.graph.GraphNode stairsB = SceneBuilder.rotate(staircase(), 0f, 0f, 90f);   // gravity +X
        stairsB = SceneBuilder.translate(stairsB, 0f, 0f, 0.16f);
        org.fractalizer.graph.GraphNode stairsC = SceneBuilder.rotate(staircase(), 90f, 0f, 0f);   // gravity -Z
        stairsC = SceneBuilder.translate(stairsC, 0.18f, 0f, 0f);
        org.fractalizer.graph.GraphNode stairs = SceneBuilder.union(SceneBuilder.union(stairsA, stairsB), stairsC);
        stairs = material(stairs, 0.74f, 0.68f, 0.56f, 0.7f, 0f);
        stairs.setName("Escher stairs");

        org.fractalizer.graph.PrimitiveNode orb = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.SPHERE);
        orb.setSizeX(0.07f);
        org.fractalizer.graph.GraphNode crystal = SceneBuilder.translate(orb, 0f, 0.10f, 0f);
        crystal = material(crystal, 1.0f, 0.93f, 0.80f, 0.2f, 9f);
        crystal.setName("Crystal");

        // The plain the labyrinth stands on: walk out of any corridor and the whole
        // building is there behind you, under the space sky. A plane sits at y = sizeX,
        // and sizeX cannot go below 0.01, so it is pushed down by a translation.
        org.fractalizer.graph.PrimitiveNode plain = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.PLANE);
        plain.setSizeX(0.01f);
        org.fractalizer.graph.GraphNode ground = SceneBuilder.translate(plain, 0f, -1.012f, 0f);
        ground = material(ground, 0.34f, 0.29f, 0.22f, 0.95f, 0f);
        ground.setName("Plain");

        org.fractalizer.graph.GraphNode world = SceneBuilder.union(
                SceneBuilder.union(SceneBuilder.union(walls, stairs), crystal), ground);
        world.setName("Labyrinth");
        return world;
    }

    /** The nave: a Pseudo-Kleinian, whose folds make vaults and columns without end. */
    static org.fractalizer.graph.GraphNode cathedral() {
        org.fractalizer.graph.FractalNode box = SceneBuilder.fractal(FractalType.MANDELBOX);
        ((org.fractalizer.fractals.MandelboxParams) box.getFractalParams()).setScale(3f);
        box.setName("Nave");
        return box;
    }

    /** Ten axis-aligned steps climbing the diagonal of the junction room, from its floor
     *  at y = -1/3 up to y = +0.27, 0.2 wide. */
    private static org.fractalizer.graph.GraphNode staircase() {
        float rise = 0.06f, run = 0.06f;
        float theta = (float) Math.toDegrees(Math.atan2(rise, run));
        float period = (float) Math.sqrt(rise * rise + run * run);
        org.fractalizer.graph.PrimitiveNode step = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.BOX);
        step.setSizeX(run * 0.5f);
        step.setSizeY(rise);          // twice the rise: each box overlaps the one below, a solid flight
        step.setSizeZ(0.13f);
        org.fractalizer.graph.GraphNode line = SceneBuilder.rotate(step, 0f, 0f, theta);          // inverse rotation: steps stay level
        line = SceneBuilder.repeat1D(line, 0, period);                                            // along X
        line = SceneBuilder.rotate(line, 0f, 0f, -theta);                                          // the line of steps climbs
        org.fractalizer.graph.PrimitiveNode region = new org.fractalizer.graph.PrimitiveNode(org.fractalizer.graph.PrimitiveNode.PrimitiveType.BOX);
        region.setSizeX(0.30f);
        region.setSizeY(0.30f);
        region.setSizeZ(0.14f);
        org.fractalizer.graph.GraphNode clipped = SceneBuilder.intersect(SceneBuilder.translate(region, 0f, -0.03f, 0f), line);
        return clipped;
    }

    private static org.fractalizer.graph.MaterialNode material(org.fractalizer.graph.GraphNode child,
                                                               float r, float g, float b, float roughness, float emission) {
        org.fractalizer.graph.MaterialNode m = new org.fractalizer.graph.MaterialNode(child);
        m.setColorMode(org.fractalizer.graph.MaterialNode.COLOR_SOLID);
        m.setColorR(r); m.setColorG(g); m.setColorB(b);
        m.setRoughness(roughness);
        m.setMetallic(0f);
        m.setEmission(emission);
        return m;
    }

    /** The optical table: a thin white laser zigzags on two mirrors into a prism whose fan
     *  lands on the table as a spectrum; thin fog, bloom, a faint sky for the reflections. */
    private static SceneBuilder laserTable() {
        GraphNode table = SceneBuilder.breadboard(4.0f, 0.33f, 0.125f, 0.014f);
        GraphNode m1 = SceneBuilder.mountedMirror(1.2f, -1.2f, 135f, 0.26f, 0.3f, 0.14f);   // +X in, +Z out
        GraphNode m2 = SceneBuilder.mountedMirror(1.2f, 0.6f, 45f, 0.26f, 0.3f, 0.14f);     // +Z in, -X out
        GraphNode prism = SceneBuilder.glassPrismAt(0.9f, 0.4f, 1.55f, -0.3f, 0.6f);
        GraphNode laser = SceneBuilder.laserModule(-2.75f, 0.5f, -1.2f, 0f, 0.05f, 0.45f);
        GraphNode all = SceneBuilder.union(SceneBuilder.union(SceneBuilder.union(SceneBuilder.union(table, m1), m2), prism), laser);
        return SceneBuilder.nodeGraph(all)
                .fov(48)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).ior(1.55f).dispersion(0.045f).roughness(0.6f)
                .pathTracing(true).maxBounces(8).rimIntensity(0.0f).skyType(0).skyIntensity(0.16f)
                .lightDir(0.3f, 1.0f, -0.4f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(0.0f)
                .ambientColor(0.5f, 0.55f, 0.65f).ambientIntensity(0.02f)
                .beam(-2.75f, 0.5f, -1.2f, 1.0f, 0.0f, 0.0f, 0.015f, 12.0f, 1.0f, 1.0f, 1.0f, 3000.0f)
                .glassHaze(0.4f)      // a slightly hazy prism: the beam and its fan are seen inside it
                .fog(0.12f).fogColor(0.8f, 0.82f, 0.88f).fogHalo(true)
                .caustics(3.0f).causticPhotons(1024)
                .bloom(0.8f, 0.6f)
                .colorStrength(1.0f).metalness(0.0f);
    }

    /** A laser through a glass fractal: the beam enters a slightly hazy glass Menger sponge,
     *  is seen inside it, and what comes out lands on a screen as a spot in a glow of
     *  scattered light. The sponge needs many bounces to read as glass: a glass fractal is
     *  black when its paths run out of bounces inside it. */
    private static SceneBuilder laserFractal() {
        GraphNode table = SceneBuilder.breadboard(4.0f, 0.33f, 0.125f, 0.014f);
        GraphNode sponge = SceneBuilder.glassFractal(FractalType.MENGER_SPONGE, 2, 0.5f, 1.5f, 0f, 0.5f, 0f);
        GraphNode wall = SceneBuilder.screen(1.8f, 1.2f, 1.6f, 0.85f);
        GraphNode laser = SceneBuilder.laserModule(-2.4f, 0.5f, 0f, 0f, 0.05f, 0.45f);
        GraphNode all = SceneBuilder.union(SceneBuilder.union(SceneBuilder.union(table, sponge), wall), laser);
        return SceneBuilder.nodeGraph(all)
                .fov(50)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).ior(1.5f).dispersion(0.02f).roughness(0.6f)
                .pathTracing(true).maxBounces(24).rimIntensity(0.0f).skyType(0).skyIntensity(0.12f)
                .lightDir(0.3f, 1.0f, -0.4f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(0.0f)
                .ambientColor(0.5f, 0.55f, 0.65f).ambientIntensity(0.02f)
                .beam(-2.4f, 0.5f, 0f, 1.0f, 0.0f, 0.0f, 0.08f, 10.0f, 1.0f, 1.0f, 1.0f, 800.0f)
                .glassHaze(0.25f)
                .fog(0.1f).fogColor(0.8f, 0.82f, 0.88f).fogHalo(true)
                .caustics(3.0f).causticPhotons(1024)
                .bloom(0.8f, 0.6f)
                .colorStrength(1.0f).metalness(0.0f);
    }

    /** The prism scene without its camera: a white beam, a glass prism, the fog, bloom. */
    private static SceneBuilder prismBeam() {
        return SceneBuilder.nodeGraph(SceneBuilder.union(SceneBuilder.slab(3.0f, 0.4f), SceneBuilder.glassPrism(0.9f, 0.5f, 1.55f)))
                .fov(44)
                .gradient(CRYSTAL).coloringMode(0)
                .materialType(0).ior(1.55f).dispersion(0.045f).roughness(0.6f)
                .pathTracing(true).maxBounces(6).rimIntensity(0.0f).skyType(0).skyIntensity(0.12f)
                .lightDir(0.3f, 1.0f, -0.4f).lightColor(1.0f, 0.98f, 0.95f).lightIntensity(0.0f)
                .ambientColor(0.5f, 0.55f, 0.65f).ambientIntensity(0.02f)
                // horizontal into the left face near the angle of minimum deviation: the fan
                // leaves the right face downward and lands on the slab as a spectrum
                .beam(-3.0f, 0.6f, 0.0f, 1.0f, 0.0f, 0.0f, 0.07f, 8.0f, 1.0f, 1.0f, 1.0f, 600.0f)
                .glassHaze(0.3f)      // a slightly hazy prism: the beam and its fan are seen inside it
                .fog(0.35f).fogColor(0.8f, 0.82f, 0.88f).fogHalo(true)
                .caustics(3.5f).causticPhotons(1024)
                .bloom(0.8f, 0.6f)
                .colorStrength(1.0f).metalness(0.0f);
    }

    public static void main(String[] args) throws Exception {
        String outDir = args.length > 0 ? args[0] : "presets";
        String previewDir = args.length > 1 ? args[1] : "out/presets_preview";
        String[] res = (args.length > 2 ? args[2] : "640x360").split("x");
        int W = Integer.parseInt(res[0]), H = Integer.parseInt(res[1]);
        int samples = args.length > 3 ? Integer.parseInt(args[3]) : 24;
        // Optional 5th arg: only the presets whose name contains it are written and
        // rendered. Presets on disk may have been tuned by hand since they were forged;
        // rebuilding one should not silently rewrite the others.
        String only = args.length > 4 ? args[4] : null;

        new File(outDir).mkdirs();
        boolean previews = !previewDir.equals("-");   // "-": write the .frac files only
        if (previews) new File(previewDir).mkdirs();

        Map<String, Supplier<SceneBuilder>> specs = presets();
        List<String> written = new ArrayList<>();
        for (var e : specs.entrySet()) {
            if (only != null && !e.getKey().contains(only)) continue;
            e.getValue().get().writeTo(new File(outDir, e.getKey() + ".frac"));
            written.add(e.getKey());
        }
        System.out.printf("wrote %d presets to %s%n", written.size(), new File(outDir).getAbsolutePath());
        if (!previews) return;   // render them with ShaderCompileProbe --render, which skips the built-in shaders

        CountDownLatch latch = new CountDownLatch(1);
        Platform.startup(latch::countDown);
        latch.await();

        GLSLFractalizerController controller = new GLSLFractalizerController();
        controller.loadAllShaders((m, p) -> {});

        System.out.printf("%n=== previews (%dx%d, %d spp) ===%n", W, H, samples);
        for (String name : written) {
            File frac = new File(outDir, name + ".frac");
            FractalConfig cfg = FractalConfigManager.load(frac);
            FractalType type = cfg.getFractalTypeEnum();
            controller.setFractalType(type);
            AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
            cfg.applyTo(params);
            // The gradient only reaches the GPU through this call; without it every
            // render comes out monochrome regardless of the stops in the preset.
            controller.updatePaletteTexture(params.getCustomGradient());

            controller.setExportSize(W, H);
            long t0 = System.nanoTime();
            controller.exportToPNG(new File(previewDir, name + ".png"), samples, p -> {}, () -> false).get();
            System.out.printf("  %-22s %-22s %6d ms%n", name, type, (System.nanoTime() - t0) / 1_000_000);
            System.out.flush();
        }
        System.out.println();
        System.out.println("previews -> " + new File(previewDir).getAbsolutePath());
        System.exit(0);
    }
}
