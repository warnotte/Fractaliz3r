package org.fractalizer.test;

import org.fractalizer.config.FractalConfig;
import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.FractalType;
import org.fractalizer.graph.CSGNode;
import org.fractalizer.graph.EffectNode;
import org.fractalizer.graph.FractalNode;
import org.fractalizer.graph.GraphNode;
import org.fractalizer.graph.MaterialNode;
import org.fractalizer.graph.PrimitiveNode;
import org.fractalizer.graph.PrimitiveNode.PrimitiveType;
import org.fractalizer.graph.TransformNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The TEST_ presets: one scene per side of the engine that the other presets leave aside,
 * arranged so that a fault is seen at a glance (what is missing, flat, or in the wrong place).
 * Written by {@link PresetForge} with the others; {@link EffectParityProbe}'s "scenes" mode
 * compares what each shows while moving with its full render.
 */
final class TestScenes {

    private TestScenes() {}

    private static final float[][] RAINBOW = {
            {0.00f, 0.85f, 0.16f, 0.14f}, {0.25f, 0.95f, 0.62f, 0.12f}, {0.50f, 0.25f, 0.68f, 0.32f},
            {0.75f, 0.12f, 0.46f, 0.82f}, {1.00f, 0.55f, 0.22f, 0.70f}};
    private static final float[][] BRONZE = {
            {0.00f, 0.10f, 0.05f, 0.03f}, {0.40f, 0.55f, 0.28f, 0.12f}, {0.75f, 0.92f, 0.66f, 0.34f}, {1.00f, 1.00f, 0.92f, 0.75f}};

    static Map<String, Supplier<SceneBuilder>> all() {
        Map<String, Supplier<SceneBuilder>> p = new LinkedHashMap<>();
        p.put("TEST_LENS", TestScenes::lens);
        p.put("TEST_TILT_SHIFT", TestScenes::tiltShift);
        p.put("TEST_MATERIALS", TestScenes::materials);
        p.put("TEST_PRIMITIVES", TestScenes::primitives);
        p.put("TEST_CSG", TestScenes::csg);
        p.put("TEST_TRANSFORMS", TestScenes::transforms);
        p.put("TEST_EFFECTS", TestScenes::effects);
        p.put("TEST_SPOTLIGHT", TestScenes::spotlight);
        p.put("TEST_WATER_FOG", TestScenes::waterAndFog);
        p.put("TEST_DISPLAY", TestScenes::display);
        return p;
    }

    /** Depth of field and everything its lens can do: a row of balls going away, the third in
     *  focus, small lamps far behind for the shape of the blur (six blades, squeezed, cat's
     *  eye at the edges, a coloured fringe). */
    private static SceneBuilder lens() {
        GraphNode all = floor(14f, 0.32f);
        for (int i = 0; i < 7; i++) {
            float[] c = hue(i / 7f);
            all = SceneBuilder.union(all, solid(at(ball(0.42f), -2.1f + 0.75f * i, 0.42f, -1.6f + 1.25f * i), c[0], c[1], c[2], 0.35f));
        }
        for (int i = 0; i < 9; i++) {
            float[] c = hue(i / 9f + 0.06f);
            MaterialNode lamp = solid(at(ball(0.07f), -6.2f + 1.7f * i, 1.2f + 1.0f * (i * 5 % 4), 10f), c[0], c[1], c[2], 1f);
            lamp.setEmission(14f);
            all = SceneBuilder.union(all, lamp);
        }
        SceneBuilder b = base(all).camera(-1.6f, 1.25f, -5.2f).lookAt(0.0f, 0.75f, 1.0f).fov(42)
                .skyType(3).skyIntensity(0.25f).lightIntensity(1.1f)
                .dof(6.3f, 0.11f);
        FractalConfig.EffectsConfig e = b.config().effects;
        e.bokehBlades = 6; e.anamorphicRatio = 0.75f; e.opticalVignettingStrength = 0.35f; e.dofChromaticStrength = 0.03f;
        return b;
    }

    /** A toy town: blocks as far as one sees, the focal plane laid along the ground's slope. */
    private static SceneBuilder tiltShift() {
        GraphNode town = null;
        float[] heights = {0.55f, 0.28f, 0.80f, 0.40f, 0.34f, 1.05f, 0.24f, 0.62f, 0.46f};
        for (int i = 0; i < 9; i++) {
            float[] c = hue(i / 9f);
            GraphNode h = solid(at(box(0.26f, heights[i] / 2, 0.26f), (i % 3 - 1) * 0.9f, heights[i] / 2, (i / 3 - 1) * 0.9f),
                    0.35f + 0.6f * c[0], 0.35f + 0.6f * c[1], 0.35f + 0.6f * c[2], 0.6f);
            town = town == null ? h : SceneBuilder.union(town, h);
        }
        GraphNode all = floor(30f, 0.38f);
        for (int x = -2; x <= 2; x++) for (int z = 0; z <= 2; z++) {
            if (x == 0 && z == 0) continue;
            float[] c = hue((x + 2) / 5f + z / 7f);
            float height = 0.3f + 0.25f * ((x * 7 + z * 5 + 14) % 4);
            all = SceneBuilder.union(all, solid(at(box(0.8f, height / 2, 0.8f), x * 2.9f, height / 2, z * 2.9f), c[0], c[1], c[2], 0.6f));
        }
        SceneBuilder b = base(SceneBuilder.union(all, town)).camera(0f, 4.2f, -6.0f).lookAt(0f, 0.2f, 0.8f).fov(40)
                .skyType(3).lightIntensity(1.5f).dof(7.6f, 0.16f);
        b.config().effects.tiltShiftEnabled = true;
        b.config().effects.tiltAngleX = 0.75f;
        return b;
    }

    /** One ball per material under a photographed sky: matte, tinted palette, satin and mirror
     *  metal, glass, and one that shines. */
    private static SceneBuilder materials() {
        GraphNode all = floor(14f, 0.42f);
        GraphNode[] m = new GraphNode[7];
        m[0] = solid(ball(0.5f), 0.85f, 0.32f, 0.22f, 0.9f);
        MaterialNode tint = solid(fractal(FractalType.MENGER_SPONGE, 0.5f), 1f, 0.85f, 0.55f, 0.5f);
        tint.setColorMode(MaterialNode.COLOR_TINT);
        m[1] = tint;
        m[2] = metal(ball(0.5f), 0.95f, 0.72f, 0.36f, 0.35f);
        m[3] = metal(ball(0.5f), 0.96f, 0.96f, 0.98f, 0.02f);
        m[4] = SceneBuilder.glassBall(0.5f, 1.5f, 0.02f);
        m[5] = solid(ball(0.5f), 0.20f, 0.45f, 0.85f, 0.08f);
        MaterialNode lamp = solid(ball(0.5f), 1f, 0.62f, 0.30f, 1f);
        lamp.setEmission(3f);
        m[6] = lamp;
        for (int i = 0; i < 7; i++) all = SceneBuilder.union(all, at(m[i], (i - 3) * 1.25f, i == 4 ? 0f : 0.5f, 0.25f * (i % 2))   /* glassBall stands on the floor already */);
        return base(all).camera(0f, 1.7f, -7.4f).lookAt(0f, 0.55f, 0f).fov(48)
                .envMap("kloppenheim_06_puresky_1k.hdr").lightIntensity(1.2f).maxBounces(10);
    }

    /** The twelve shapes a graph can start from, in three rows. */
    private static SceneBuilder primitives() {
        GraphNode all = floor(14f, 0.36f);
        PrimitiveType[] types = PrimitiveType.values();
        int k = 0;
        for (PrimitiveType t : types) {
            if (t == PrimitiveType.PLANE) continue;      // the floor's job
            PrimitiveNode n = new PrimitiveNode(t);
            switch (t) {
                case BOX -> size(n, 0.36f, 0.36f, 0.36f);
                case ROUNDED_BOX -> { size(n, 0.30f, 0.30f, 0.30f); n.setRounding(0.1f); }
                case TORUS -> size(n, 0.32f, 0.12f, 0.12f);
                case CYLINDER, CAPSULE -> size(n, 0.24f, 0.32f, 0.32f);
                case CONE, HEX_PRISM, TRIANGULAR_PRISM -> size(n, 0.34f, 0.36f, 0.36f);
                case PYRAMID -> size(n, 0.8f, 0.8f, 0.8f);
                default -> size(n, 0.42f, 0.42f, 0.42f);
            }
            float[] c = hue(k / 11f);
            int row = k / 4, col = k % 4;
            all = SceneBuilder.union(all, solid(at(n, (col - 1.5f + (row == 2 ? 0.5f : 0f)) * 1.25f, 0.5f, row * 1.4f - 1.2f), c[0], c[1], c[2], 0.45f));
            k++;
        }
        return base(all).camera(0f, 2.9f, -5.6f).lookAt(0f, 0.35f, 0.1f).fov(46).skyType(3).lightIntensity(1.4f);
    }

    /** The four ways to combine two shapes, on the same box and ball: union, intersection,
     *  subtraction, morph; the second row does it with a fractal. */
    private static SceneBuilder csg() {
        GraphNode all = floor(14f, 0.36f);
        CSGNode.Op[] ops = CSGNode.Op.values();
        for (int i = 0; i < ops.length; i++) {
            float[] a = hue(i / 4f), b = hue(i / 4f + 0.45f);
            float blend = ops[i] == CSGNode.Op.MORPH ? 0.5f : 0f;
            GraphNode plain = new CSGNode(ops[i], solid(box(0.4f, 0.4f, 0.4f), a[0], a[1], a[2], 0.5f),
                    solid(at(ball(0.46f), 0.16f, 0.16f, -0.16f), b[0], b[1], b[2], 0.3f), blend);
            GraphNode carved = new CSGNode(ops[i], solid(ball(0.55f), b[0], b[1], b[2], 0.4f),
                    solid(fractal(FractalType.MENGER_SPONGE, 0.45f), a[0], a[1], a[2], 0.6f), blend);
            all = SceneBuilder.union(all, SceneBuilder.union(at(plain, (i - 1.5f) * 1.5f, 0.45f, -0.9f), at(carved, (i - 1.5f) * 1.5f, 0.6f, 0.9f)));
        }
        return base(all).camera(1.2f, 2.6f, -5.4f).lookAt(0f, 0.4f, 0f).fov(46).skyType(3).lightIntensity(1.4f);
    }

    /** Twist, taper, bend, mirror, and a repeated column behind. */
    private static SceneBuilder transforms() {
        GraphNode all = floor(14f, 0.36f);
        TransformNode twist = shaped(box(0.3f, 0.8f, 0.3f), TransformNode.Mode.TWIST, 1, 0.9f, 1.0f);
        TransformNode taper = shaped(box(0.35f, 0.8f, 0.35f), TransformNode.Mode.TAPER, 1, 0.35f, 1.0f);
        TransformNode bend = shaped(box(0.2f, 0.8f, 0.2f), TransformNode.Mode.BEND, 1, 0.35f, 1.0f);
        TransformNode mirror = new TransformNode(at(cone(0.3f, 0.5f), 0.42f, 0f, 0f), new float[]{0f, 0f, 0f});
        mirror.setMode(TransformNode.Mode.MIRROR);
        mirror.setAxis(0);
        GraphNode[] row = {twist, taper, bend, mirror};
        for (int i = 0; i < row.length; i++) {
            float[] c = hue(i / 4f);
            all = SceneBuilder.union(all, solid(at(row[i], (i - 1.5f) * 1.45f, 0.85f, 0f), c[0], c[1], c[2], 0.45f));
        }
        PrimitiveNode column = new PrimitiveNode(PrimitiveType.CYLINDER);
        size(column, 0.14f, 1.1f, 0.14f);
        GraphNode columns = new CSGNode(CSGNode.Op.INTERSECT, SceneBuilder.repeat1D(column, 0, 0.8f), box(4.4f, 2f, 1f));
        all = SceneBuilder.union(all, solid(at(columns, 0f, 1.1f, 2.6f), 0.82f, 0.80f, 0.74f, 0.7f));
        return base(all).camera(-1.0f, 2.0f, -5.6f).lookAt(0f, 0.8f, 0.3f).fov(48).skyType(3).lightIntensity(1.4f);
    }

    /** Erosion, crystal and moss, each on a plain shape that shows them. */
    private static SceneBuilder effects() {
        GraphNode all = floor(14f, 0.30f);
        EffectNode eroded = new EffectNode(box(0.55f, 0.55f, 0.55f), EffectNode.EffectType.EROSION);
        eroded.setStrength(0.5f); eroded.setTime(6f); eroded.setScale(1.2f);
        EffectNode crystal = new EffectNode(ball(0.6f), EffectNode.EffectType.CRYSTAL);
        crystal.setStrength(0.35f); crystal.setTime(5f); crystal.setScale(1.6f); crystal.setSharpness(2f);
        PrimitiveNode ring = new PrimitiveNode(PrimitiveType.TORUS);
        size(ring, 0.42f, 0.2f, 0.2f);
        EffectNode moss = new EffectNode(ring, EffectNode.EffectType.MOSS);
        moss.setStrength(1f); moss.setTime(12f); moss.setScale(1.2f);      // relief only: the green is the material's
        all = SceneBuilder.union(all, solid(at(eroded, -1.7f, 0.56f, 0f), 0.80f, 0.66f, 0.48f, 0.9f));
        all = SceneBuilder.union(all, solid(at(crystal, 0f, 0.75f, 0f), 0.42f, 0.62f, 0.92f, 0.15f));
        all = SceneBuilder.union(all, solid(at(moss, 1.7f, 0.25f, 0f), 0.16f, 0.36f, 0.09f, 0.95f));
        return base(all).camera(0f, 2.0f, -4.4f).lookAt(0f, 0.45f, 0f).fov(46).skyType(3).lightIntensity(1.5f);
    }

    /** A spotlight through a little fog on a glossy fractal, in the dark: the cone, its soft
     *  edge, the shadow it throws; subsurface light on the ball beside it. */
    private static SceneBuilder spotlight() {
        GraphNode all = floor(14f, 0.55f);
        all = SceneBuilder.union(all, at(metal(fractal(FractalType.MENGER_SPONGE, 0.6f), 0.95f, 0.74f, 0.42f, 0.25f), -0.55f, 0.6f, 0f));
        all = SceneBuilder.union(all, solid(at(ball(0.38f), 0.85f, 0.38f, -0.25f), 0.86f, 0.40f, 0.34f, 0.6f));
        SceneBuilder b = base(all).camera(0.3f, 1.5f, -4.6f).lookAt(0f, 0.75f, 0f).fov(46)
                .skyType(3).skyIntensity(0.06f).lightIntensity(0f).ambientIntensity(0.03f)
                .fog(0.06f).fogColor(0.75f, 0.82f, 0.95f).sss(0.8f, 0.2f);
        FractalConfig.LightingConfig l = b.config().lighting;
        l.extraType = AbstractFractalParams.EXTRA_LIGHT_SPOT;
        l.extraAttachToCamera = false;
        l.extraPosition = new float[]{1.6f, 3.4f, -1.4f};
        l.extraDirection = new float[]{-1.6f, -3.1f, 1.4f};
        l.extraColor = new float[]{1f, 0.93f, 0.82f};
        l.extraIntensity = 30f; l.extraRange = 9f; l.extraAreaRadius = 0.06f;
        l.extraConeAngle = 24f; l.extraConeSoftness = 0.35f;
        return b;
    }

    /** Clear water over a sunken Bristorbrot, haze above it. */
    private static SceneBuilder waterAndFog() {
        GraphNode rock = solid(at(fractal(FractalType.BRISTORBROT, 0.9f), 0f, 0.05f, 0f), 0.86f, 0.70f, 0.52f, 0.8f);
        GraphNode bed = solid(at(box(12f, 0.1f, 12f), 0f, -1.5f, 0f), 0.80f, 0.74f, 0.58f, 1f);
        SceneBuilder b = base(SceneBuilder.union(bed, rock)).camera(0.6f, 1.15f, -4.2f).lookAt(0f, -0.05f, 0f).fov(48)
                .skyType(3).lightIntensity(1.6f).fog(0.05f).fogColor(0.78f, 0.86f, 0.95f).maxBounces(8);
        FractalConfig.EffectsConfig e = b.config().effects;
        e.oceanEnabled = true; e.oceanHeight = -0.25f; e.oceanWaveHeight = 0.05f; e.oceanWaveScale = 2f; e.oceanClarity = 1.5f;
        e.oceanColor = new float[]{0.05f, 0.32f, 0.38f};
        return b;
    }

    /** Every pass of the FX panel at once, on a dark Sierpinski with lamps inside: bloom, lens
     *  dirt, starburst, vignette, colour fringes, grading, sharpening, grain. */
    private static SceneBuilder display() {
        GraphNode shape = metal(fractal(FractalType.SIERPINSKI, 1.0f), 0.85f, 0.52f, 0.30f, 0.3f);
        MaterialNode lamp = solid(ball(0.16f), 1f, 0.55f, 0.22f, 1f);
        lamp.setEmission(12f);
        GraphNode all = SceneBuilder.union(SceneBuilder.union(floor(14f, 0.22f), at(shape, 0f, 1.0f, 0f)), at(lamp, 0f, 0.75f, -0.9f));
        SceneBuilder b = base(all).gradient(BRONZE).camera(1.1f, 1.7f, -4.4f).lookAt(0f, 0.85f, 0f).fov(48)
                .skyType(1).lightIntensity(0.8f).bloom(0.7f, 0.7f);
        GLSLEngine.PostProcessParams p = b.config().postProcess;
        p.toneMapMode = 2;
        p.lensEffectsEnabled = true; p.lensDirtIntensity = 0.5f; p.starburstIntensity = 0.4f;
        p.vignetteEnabled = true; p.vignetteIntensity = 0.45f;
        p.chromaticAberrationEnabled = true; p.chromaticAberrationIntensity = 0.004f;
        p.colorGradingMode = 1; p.colorGradingIntensity = 0.5f;
        p.sharpenEnabled = true; p.sharpenIntensity = 0.4f;
        p.filmGrainEnabled = true; p.filmGrainIntensity = 0.02f;
        return b;
    }

    // ---- the pieces ----------------------------------------------------------------------

    private static SceneBuilder base(GraphNode root) {
        return SceneBuilder.nodeGraph(root).gradient(RAINBOW).coloringMode(9)
                .materialType(0).roughness(0.6f).metalness(0f).ior(1.5f)
                .pathTracing(true).maxBounces(5).rimIntensity(0f)
                .lightDir(-1.2f, 2.2f, -1.4f).lightColor(1f, 0.96f, 0.90f)
                .ambientColor(0.55f, 0.62f, 0.75f).ambientIntensity(0.2f).colorStrength(1f);
    }

    private static GraphNode at(GraphNode n, float x, float y, float z) { return SceneBuilder.translate(n, x, y, z); }

    private static void size(PrimitiveNode n, float x, float y, float z) { n.setSizeX(x); n.setSizeY(y); n.setSizeZ(z); }

    private static PrimitiveNode ball(float r) {
        PrimitiveNode n = new PrimitiveNode(PrimitiveType.SPHERE);
        n.setSizeX(r);
        return n;
    }
    private static PrimitiveNode box(float x, float y, float z) {
        PrimitiveNode n = new PrimitiveNode(PrimitiveType.BOX);
        size(n, x, y, z);
        return n;
    }
    private static PrimitiveNode cone(float r, float h) {
        PrimitiveNode n = new PrimitiveNode(PrimitiveType.CONE);
        size(n, r, h, r);
        return n;
    }
    private static GraphNode floor(float half, float grey) {
        return solid(at(box(Math.min(half, 10f), 0.1f, Math.min(half, 10f)), 0f, -0.1f, 0f), grey, grey, grey * 1.04f, 0.8f);
    }
    private static GraphNode fractal(FractalType type, float scale) {
        return new TransformNode(new FractalNode(type), new float[3], new float[3], scale);
    }
    private static TransformNode shaped(GraphNode child, TransformNode.Mode mode, int axis, float strength, float frequency) {
        TransformNode t = new TransformNode(child, new float[3], new float[3], strength);
        t.setMode(mode);
        t.setAxis(axis);
        t.setFrequency(frequency);
        return t;
    }
    private static MaterialNode solid(GraphNode child, float r, float g, float b, float roughness) {
        MaterialNode m = new MaterialNode(child);
        m.setMaterialType(0);
        m.setColorMode(MaterialNode.COLOR_SOLID);
        m.setColorR(r); m.setColorG(g); m.setColorB(b);
        m.setRoughness(roughness);
        m.setMetallic(0f);
        return m;
    }
    private static MaterialNode metal(GraphNode child, float r, float g, float b, float roughness) {
        MaterialNode m = solid(child, r, g, b, roughness);
        m.setMaterialType(1);
        m.setMetallic(1f);
        return m;
    }
    /** A saturated, not too dark colour around the wheel. */
    private static float[] hue(float t) {
        int rgb = java.awt.Color.HSBtoRGB(t, 0.78f, 0.88f);
        float[] c = {(rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f};
        for (int i = 0; i < 3; i++) c[i] = (float) Math.pow(c[i], 2.2);
        return c;
    }
}
