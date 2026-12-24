package org.fractalizer.graph;

import org.fractalizer.fractals.CustomShaderParams;
import org.fractalizer.fractals.FractalType;
import org.fractalizer.fractals.MandelbulbParams;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The graph compiler turns a node tree into one GLSL distance estimator. These check the
 * shape of what it emits (prefixes, composite functions, CSG operators, transform
 * corrections) and the uniform map that must accompany it, without touching a GPU.
 */
class GraphCompilerTest {

    static float f(Map<String, Object> u, String key) {
        assertTrue(u.containsKey(key), "uniform " + key + " missing; have " + u.keySet());
        return ((Number) u.get(key)).floatValue();
    }

    @Test
    void singleFractalGetsPrefixedSourceAndCompositeEntryPoints() {
        GraphNode root = new FractalNode(FractalType.MANDELBULB);
        GraphCompiler compiler = new GraphCompiler();
        String glsl = compiler.compile(root);
        Map<String, Object> uniforms = compiler.getUniforms(root);

        assertTrue(glsl.contains("n0_DE("), "preprocessed DE");
        assertTrue(glsl.contains("n0_DE_simple("), "preprocessed DE_simple");
        assertTrue(glsl.contains("n0_getFactors("), "preprocessed getFactors");
        assertTrue(glsl.contains("n0_OrbitTrap"), "preprocessed OrbitTrap");
        assertTrue(glsl.contains("struct OrbitTrap"), "composite OrbitTrap");
        assertTrue(glsl.contains("float DE(vec3 pos, out OrbitTrap trap)"), "composite DE");
        assertTrue(glsl.contains("float DE_simple(vec3 pos)"), "composite DE_simple");
        assertTrue(glsl.contains("vec3 getFactors(OrbitTrap trap)"), "composite getFactors");
        assertFalse(glsl.contains("smin_graph"), "no smooth-min for a single leaf");

        assertTrue(uniforms.containsKey("n0_power"));
        assertTrue(uniforms.containsKey("n0_maxIterations"));
        assertTrue(uniforms.containsKey("n0_bailout"));
    }

    private static FractalNode custom(String extra) {
        FractalNode node = new FractalNode(FractalType.CUSTOM_SHADER);
        ((CustomShaderParams) node.getFractalParams()).setShaderSource("""
                struct OrbitTrap { float minDist; float planeX; float planeY; float planeZ; int iterations; };
                float ball(vec3 p) { return length(p) - 1.0; }
                float DE(vec3 pos, out OrbitTrap trap) { trap.minDist = 0.0; trap.planeX = 0.0; trap.planeY = 0.0; trap.planeZ = 0.0; trap.iterations = 1; return ball(pos); }
                float DE_simple(vec3 pos) { return ball(pos); }
                vec3 getFactors(OrbitTrap trap) { return vec3(0.0); }
                """ + extra);
        return node;
    }

    @Test
    void aFormulaThatSaysWhatItIsMadeOfIsAsked() {
        String surface = "void surface(vec3 pos, vec3 normal, inout vec3 color, inout vec3 glow, inout float roughness, inout float metallic) { color = vec3(1.0); }\n";
        String plain = new GraphCompiler().compile(custom("")), own = new GraphCompiler().compile(custom(surface));
        assertFalse(plain.contains("HAS_SURFACE") || plain.contains("leafPos"), "a formula that says nothing costs nothing");
        assertTrue(own.contains("#define HAS_SURFACE") && own.contains("void n0_surface("));
        assertTrue(own.contains("void surface(OrbitTrap trap, vec3 pos, vec3 normal,"), "the composite the raytracer calls");

        // next to another shape, the one that was hit answers, at the point in its own space
        String two = new GraphCompiler().compile(new CSGNode(CSGNode.Op.UNION, new FractalNode(FractalType.MANDELBULB), custom(surface), 0f));
        assertTrue(two.contains("trap.leaf == 1") && two.contains("n1_surface(trap.leafPos, normal,"), two.substring(two.indexOf("Composite surface")));
        assertFalse(two.contains("n0_surface("));
    }

    @Test
    void aFormulaIsToldTheKindOfRayAndMayNameAFinerLimit() {
        String plain = new GraphCompiler().compile(custom(""));
        assertFalse(plain.contains("RAY_KINDS") || plain.contains("#define MIN_EPSILON"));
        assertTrue(new GraphCompiler().compile(custom("float far() { return gRayKind == RAY_TO_SUN ? 1.0 : 0.0; }\n")).contains("#define RAY_KINDS"));
        String fine = new GraphCompiler().compile(custom("// @finest 2e-10\n"));
        assertTrue(fine.stripTrailing().endsWith("#define MIN_EPSILON float(2.0E-10)"), "after everything that is the engine's or the formula's");
    }

    @Test
    void unionOfTwoFractalsUsesSmoothMinAndABlendUniform() {
        GraphNode root = new CSGNode(CSGNode.Op.UNION,
                new FractalNode(FractalType.MANDELBULB),
                new FractalNode(FractalType.MENGER_SPONGE), 0.1f);
        GraphCompiler compiler = new GraphCompiler();
        String glsl = compiler.compile(root);
        Map<String, Object> uniforms = compiler.getUniforms(root);

        assertTrue(glsl.contains("n0_DE("));
        assertTrue(glsl.contains("n1_DE("));
        assertTrue(glsl.contains("smin_graph("), "smooth min for UNION");
        assertTrue(glsl.contains("n0_getFactors(") && glsl.contains("n1_getFactors("));
        assertTrue(glsl.contains("uniform float c0_blend"), "blend is a uniform, not a literal");

        assertTrue(uniforms.containsKey("n0_power"));
        assertTrue(uniforms.containsKey("n1_maxIterations"));
        assertTrue(uniforms.containsKey("n1_scale"));
        assertEquals(0.1f, f(uniforms, "c0_blend"));
    }

    @Test
    void transformNodeEmitsAFunctionAndItsUniforms() {
        GraphNode root = new CSGNode(CSGNode.Op.UNION,
                new FractalNode(FractalType.MANDELBULB),
                new TransformNode(new FractalNode(FractalType.MENGER_SPONGE),
                        new float[]{2.0f, 0.0f, 0.0f}, new float[]{0, 0, 0}, 1.0f),
                0.1f);
        GraphCompiler compiler = new GraphCompiler();
        String glsl = compiler.compile(root);
        Map<String, Object> uniforms = compiler.getUniforms(root);

        assertTrue(glsl.contains("applyTransform_t0("), "transform function");
        assertTrue(glsl.contains("t0_offset") && glsl.contains("t0_scale"));
        assertTrue(glsl.contains("pos_t0"), "transformed position variable");

        assertArrayEquals(new float[]{2, 0, 0}, (float[]) uniforms.get("t0_offset"));
        assertEquals(1.0f, f(uniforms, "t0_scale"));
    }

    @Test
    void nestedCsgSubtractsWithNegatedRightSideAndTracksTheWinner() {
        GraphNode root = new CSGNode(CSGNode.Op.SUBTRACT,
                new CSGNode(CSGNode.Op.UNION,
                        new FractalNode(FractalType.MANDELBULB),
                        new FractalNode(FractalType.MENGER_SPONGE), 0.05f),
                new FractalNode(FractalType.SIERPINSKI), 0.0f);
        GraphCompiler compiler = new GraphCompiler();
        String glsl = compiler.compile(root);
        Map<String, Object> uniforms = compiler.getUniforms(root);

        assertTrue(glsl.contains("n0_DE(") && glsl.contains("n1_DE(") && glsl.contains("n2_DE("));
        assertTrue(glsl.contains("smin_graph("), "inner UNION");
        assertTrue(glsl.contains("smax_graph("), "outer SUBTRACT");
        assertTrue(glsl.contains("-n2_d"), "subtract negates the right side");
        assertTrue(glsl.contains("== 0)") && glsl.contains("== 1)"), "winner checks per leaf");

        assertTrue(uniforms.containsKey("n0_power"));
        assertTrue(uniforms.containsKey("n1_scale"));
        assertTrue(uniforms.containsKey("n2_maxIterations"));
    }

    @Test
    void uniformsCanBeRefreshedWithoutRecompiling() {
        CSGNode root = new CSGNode(CSGNode.Op.UNION,
                new FractalNode(FractalType.MANDELBULB),
                new TransformNode(new FractalNode(FractalType.MENGER_SPONGE), new float[]{2, 0, 0}),
                0.1f);
        new GraphCompiler().compile(root);   // assigns ids

        root.setBlend(0.5f);
        Map<String, Object> refreshed = GraphCompiler.collectUniformsStatic(root);
        assertEquals(0.5f, f(refreshed, "c0_blend"));
        assertTrue(refreshed.containsKey("n0_power"));
        assertTrue(refreshed.containsKey("t0_offset"));
    }

    @Test
    void perNodeFractalParamsReachTheUniforms() {
        FractalNode fn = new FractalNode(FractalType.MANDELBULB);
        ((MandelbulbParams) fn.getFractalParams()).setPower(12.0f);
        GraphCompiler compiler = new GraphCompiler();
        compiler.compile(fn);
        assertEquals(12.0f, f(compiler.getUniforms(fn), "n0_power"));

        ((MandelbulbParams) fn.getFractalParams()).setPower(5.0f);
        assertEquals(5.0f, f(GraphCompiler.collectUniformsStatic(fn), "n0_power"));
    }

    @Test
    void mirrorIsIsometricAndCarriesNoRotation() {
        TransformNode mirror = new TransformNode(new FractalNode(FractalType.MANDELBULB), new float[]{0.5f, 0, 0});
        mirror.setMode(TransformNode.Mode.MIRROR);
        mirror.setAxis(0);
        GraphCompiler compiler = new GraphCompiler();
        String glsl = compiler.compile(mirror);
        Map<String, Object> uniforms = compiler.getUniforms(mirror);

        assertTrue(glsl.contains("t0_mirrorAxis") && glsl.contains("t0_mirrorOffset"));
        assertTrue(glsl.contains("applyTransform_t0"));
        assertFalse(glsl.contains("t0_rotX"), "no rotation uniforms for a mirror");
        assertTrue(glsl.contains("float d_t0 = n0_d;"), "no distance correction: a mirror is isometric");

        assertArrayEquals(new float[]{1, 0, 0}, (float[]) uniforms.get("t0_mirrorAxis"));
        assertEquals(0.5f, f(uniforms, "t0_mirrorOffset"));
    }

    @Test
    void twistIsNonIsometricAndGetsADistanceCorrection() {
        TransformNode twist = new TransformNode(new FractalNode(FractalType.MENGER_SPONGE), new float[]{0, 0, 0});
        twist.setMode(TransformNode.Mode.TWIST);
        twist.setAxis(1);
        twist.setScale(0.8f);   // strength
        GraphCompiler compiler = new GraphCompiler();
        String glsl = compiler.compile(twist);
        Map<String, Object> uniforms = compiler.getUniforms(twist);

        assertTrue(glsl.contains("uniform int t0_axis;"), "twist axis uniform");
        assertTrue(glsl.contains("uniform float t0_strength;"), "twist strength uniform");
        assertTrue(glsl.contains("uniform float t0_frequency;"), "twist frequency uniform");
        assertTrue(glsl.contains("float deCorr_t0(vec3 pos)"), "a distance correction function is emitted");
        assertTrue(glsl.contains("float d_t0 = n0_d * corr_t0;"), "the child's distance is scaled by it");

        assertEquals(1, ((Number) uniforms.get("t0_axis")).intValue());
        assertEquals(0.8f, f(uniforms, "t0_strength"));
    }

    @Test
    void repetitionUsesModAndAPeriodVector() {
        TransformNode rep = new TransformNode(new FractalNode(FractalType.SIERPINSKI), new float[]{3, 3, 3});
        rep.setMode(TransformNode.Mode.REPETITION);
        GraphCompiler compiler = new GraphCompiler();
        String glsl = compiler.compile(rep);
        Map<String, Object> uniforms = compiler.getUniforms(rep);

        assertTrue(glsl.contains("t0_period"));
        assertTrue(glsl.contains("mod(pos"), "domain repetition is a mod()");
        assertArrayEquals(new float[]{3, 3, 3}, (float[]) uniforms.get("t0_period"));
    }

    @Test
    void everyFractalTypeWithAShaderCompilesAsALeaf() {
        for (FractalType type : FractalType.values()) {
            if (type == FractalType.NODE_GRAPH || type == FractalType.CUSTOM_SHADER) continue;
            if (GraphCompilerTest.class.getResourceAsStream("/shaders/fractals/" + type.getKernelName() + ".glsl") == null) continue;
            FractalNode leaf = new FractalNode(type);
            GraphCompiler compiler = new GraphCompiler();
            String glsl = assertDoesNotThrow(() -> compiler.compile(leaf), type.name());
            assertTrue(glsl.contains("float DE(vec3 pos, out OrbitTrap trap)"), type + " has a composite DE");
            assertFalse(compiler.getUniforms(leaf).isEmpty(), type + " exposes uniforms");
        }
    }
}
