package org.fractalizer.engine;

import org.fractalizer.engine.ShadertoyExport.Result;
import org.fractalizer.fractals.FractalType;
import org.fractalizer.fractals.GradientPalette;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.HybridPresets;
import org.fractalizer.render.SceneSnapshot;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A scene as Shadertoy's three tabs. Whether a browser accepts the text and draws the same
 * picture is not for here; what is: that every formula of the app goes through, that nothing
 * is left that Shadertoy does not have, that a tab uses only what it can see, and that a
 * scene that cannot go says why.
 */
class ShadertoyExportTest {

    /** What a render sets, enough of it for the path tracer to be the one that is kept. */
    private static Map<String, Object> settings() {
        Map<String, Object> u = new HashMap<>();
        u.put("pathTracingEnabled", 1); u.put("maxBounces", 4); u.put("maxRaySteps", 160); u.put("epsilon", 0.001f);
        u.put("fov", 60f); u.put("fudgeFactor", 1f); u.put("qualityMultiplier", 1f); u.put("skyIntensity", 1f);
        u.put("lightIntensity", 1f); u.put("lightDir", new float[]{0.5f, 1f, 0.3f}); u.put("lightColor", new float[]{1f, 1f, 1f});
        u.put("camPos", new float[]{0f, 0f, -3f}); u.put("camQuat", new float[]{0f, 0f, 0f, 1f});
        u.put("coneTracingEnabled", 1); u.put("roughness", 0.5f);
        return u;
    }

    private static SceneSnapshot scene(String source, Map<String, Object> u, int photons) {
        return new SceneSnapshot("nodegraph", source, "", u, 0.5f, null, null, 1920, 1080, 0.5f, true, false, 1, 64, photons, List.of());
    }

    private static Result export(String source, Map<String, Object> u, int photons, GLSLEngine.PostProcessParams pp) { return export(source, u, photons, pp, false); }

    private static Result export(String source, Map<String, Object> u, int photons, GLSLEngine.PostProcessParams pp, boolean camera) {
        SceneSnapshot s = scene(source, u, photons);
        return ShadertoyExport.export(s, GLSLEngine.sceneFragment(source, "", false), GLSLEngine.loadResource("/shaders/postprocess.glsl"),
                GLSLEngine.displayUniforms(pp), new GradientPalette(), "a scene", camera);
    }

    /** A custom formula that says what it is made of, asks what ray it is on and names a finer limit. */
    @Test
    void aFormulaWithItsOwnSurfaceGoes() {
        var node = new org.fractalizer.graph.FractalNode(FractalType.CUSTOM_SHADER);
        ((org.fractalizer.fractals.CustomShaderParams) node.getFractalParams()).setShaderSource("""
                // @finest 2e-9
                struct OrbitTrap { float minDist; float planeX; float planeY; float planeZ; int iterations; };
                float ball(vec3 p) { return gRayKind == RAY_TO_SUN && length(gRayFrom) < 0.5 ? 9.0 : length(p) - 1.0; }
                float DE(vec3 pos, out OrbitTrap trap) { trap.minDist = 0.0; trap.planeX = 0.0; trap.planeY = 0.0; trap.planeZ = 0.0; trap.iterations = 1; return ball(pos); }
                float DE_simple(vec3 pos) { return ball(pos); }
                vec3 getFactors(OrbitTrap trap) { return vec3(0.0); }
                void surface(vec3 pos, vec3 normal, inout vec3 color, inout vec3 glow, inout float roughness, inout float metallic) {
                    color = 0.5 + 0.5 * normal; metallic = pos.x > 0.0 ? 1.0 : 0.0; roughness = 0.2; glow = vec3(0.0, 0.0, max(pos.y, 0.0));
                }
                """);
        String source = new org.fractalizer.graph.GraphCompiler().compile(node);
        Result r = export(source);
        sound(r, "a formula with its own surface");
        assertTrue((r.common() + r.bufferA()).contains("n0_surface("), "its surface is kept");
        sound(moving(source), "the same with a moving camera");
        Map<String, Object> night = settings();
        night.put("skyType", 6); night.put("skyTime", 4f); night.put("skySpeed", 1f); night.put("cloudDensity", 0.5f);
        Result aurora = export(source, night, 0, new GLSLEngine.PostProcessParams());
        sound(aurora, "under the aurora");
        assertTrue((aurora.common() + aurora.bufferA()).contains("renderAurora("), "the sky it was drawn under");
    }

    private static Result moving(String source) { return export(source, settings(), 0, new GLSLEngine.PostProcessParams(), true); }

    private static Result export(String source) { return export(source, settings(), 0, new GLSLEngine.PostProcessParams()); }

    private static final Pattern FUNCTION = Pattern.compile("(?m)^\\w+ (\\w+)\\([^;{]*\\) ?\\{");
    private static final Set<String> LANGUAGE = Set.of("if", "for", "while", "switch", "return",
            "radians", "degrees", "sin", "cos", "tan", "asin", "acos", "atan", "sinh", "cosh", "tanh", "pow", "exp", "log", "exp2", "log2", "sqrt", "inversesqrt",
            "abs", "sign", "floor", "trunc", "round", "ceil", "fract", "mod", "min", "max", "clamp", "mix", "step", "smoothstep", "isnan", "isinf",
            "floatBitsToInt", "floatBitsToUint", "intBitsToFloat", "uintBitsToFloat", "length", "distance", "dot", "cross", "normalize", "reflect", "refract",
            "transpose", "inverse", "determinant", "lessThan", "greaterThan", "lessThanEqual", "greaterThanEqual", "equal", "notEqual", "any", "all", "not",
            "texelFetch", "texture", "float", "int", "uint", "bool");

    /** What must hold of any export. */
    private static void sound(Result r, String what) {
        assertNull(r.problem(), what);
        String all = r.common() + r.bufferA() + r.image();
        for (String gone : List.of("#", "uniform ", "paletteTexture", "blueNoiseTex", "sampler2D", "dvec", "double ", "layout", "accumTexture"))
            assertFalse(all.contains(gone), what + " still has " + gone);
        String common = r.common().replaceAll("(?m)//.*$", "");
        for (String screen : List.of("iResolution", "iFrame", "iChannel", "iTime", "iMouse", "gl_FragCoord", "mainImage"))
            assertFalse(common.contains(screen), what + ": Common cannot see " + screen);
        for (String tab : List.of(r.bufferA(), r.image())) {
            assertEquals(2, tab.split("void mainImage\\(", -1).length, what + ": one mainImage per tab");
            Set<String> defined = new HashSet<>();
            String text = common + tab.replaceAll("(?m)//.*$", "");
            Matcher structs = Pattern.compile("struct (\\w+)").matcher(text);
            while (structs.find()) defined.add(structs.group(1));
            // Line by line, since a function must be defined above the line that calls it.
            for (String line : text.split("\n")) {
                Matcher f = FUNCTION.matcher(line);
                if (f.find()) defined.add(f.group(1));
                Matcher call = Pattern.compile("(?<![\\w.])([A-Za-z_]\\w*) ?\\(").matcher(line);
                while (call.find()) {
                    String n = call.group(1);
                    assertTrue(defined.contains(n) || LANGUAGE.contains(n) || n.matches("[iub]?vec[234]|mat[234](x[234])?"), what + " calls " + n + " before it exists: " + line.strip());
                }
            }
        }
    }

    @Test
    void everyBuiltInFormulaGoes() {
        for (FractalType type : FractalType.values()) {
            if (type == FractalType.NODE_GRAPH || type == FractalType.CUSTOM_SHADER) continue;
            String source = new NodeGraphParams(type).recompile();
            for (boolean camera : new boolean[]{false, true}) {
                Result r = camera ? moving(source) : export(source);
                sound(r, type.toString());
                assertTrue(r.fits(), type + ": " + r.common().length() + ", " + r.bufferA().length());
                assertEquals(camera, r.camera(), type + " has room for a camera");
            }
        }
    }

    @Test
    void everyChainGoes() {
        for (HybridPresets.Preset p : HybridPresets.all()) {
            String source = HybridPresets.toFreshParams(p).recompile();
            for (boolean camera : new boolean[]{false, true}) {
                Result r = camera ? moving(source) : export(source);
                sound(r, p.name());
                assertTrue(r.fits(), p.name() + ": " + r.common().length() + ", " + r.bufferA().length());
                assertEquals(camera, r.camera(), p.name() + " has room for a camera");
            }
        }
    }

    @Test
    void whatTheSceneDoesNotUseIsNotThere() {
        String bulb = new NodeGraphParams(FractalType.MANDELBULB).recompile();
        Map<String, Object> u = settings();
        Result matte = export(bulb, u, 0, new GLSLEngine.PostProcessParams());
        assertFalse((matte.common() + matte.bufferA()).contains("refractRay("), "glass code in a matte scene");
        u.put("materialType", 2); u.put("ior", 1.5f);
        Result glass = export(bulb, u, 0, new GLSLEngine.PostProcessParams());
        sound(glass, "in glass");
        assertTrue((glass.common() + glass.bufferA()).contains("refractRay("));
        u.put("pathTracingEnabled", 0);
        Result classic = export(bulb, u, 0, new GLSLEngine.PostProcessParams());
        sound(classic, "classic shading");
        assertFalse((classic.common() + classic.bufferA()).contains("randomCosineHemisphere("), "the path tracer in a classic scene");
    }

    @Test
    void theDisplayPassFollowsItsSettings() {
        String bulb = new NodeGraphParams(FractalType.MANDELBULB).recompile();
        GLSLEngine.PostProcessParams pp = new GLSLEngine.PostProcessParams();
        pp.vignetteEnabled = false; pp.filmGrainEnabled = false; pp.bloomEnabled = false; pp.lensEffectsEnabled = false;
        Result off = export(bulb, settings(), 0, pp);
        assertFalse(off.image().toLowerCase(Locale.ROOT).contains("vignette"));
        assertFalse(off.image().contains("iTime"));
        assertEquals(List.of(), off.notes());
        pp.vignetteEnabled = true; pp.vignetteIntensity = 0.7f; pp.filmGrainEnabled = true; pp.filmGrainIntensity = 0.1f; pp.bloomEnabled = true;
        Result on = export(bulb, settings(), 0, pp);
        sound(on, "with a vignette and grain");
        assertTrue(on.image().toLowerCase(Locale.ROOT).contains("vignette"));
        assertTrue(on.image().contains("iTime"), "the grain moves");
        assertEquals(List.of("The bloom is left out."), on.notes());
    }

    /** The engraving needs the depth beside the image: the export says it leaves it out, and none of it is in the tabs. */
    @Test
    void theEngravingIsLeftOutAndSaidSo() {
        GLSLEngine.PostProcessParams pp = new GLSLEngine.PostProcessParams();
        pp.engraveEnabled = true;
        Result on = export(new NodeGraphParams(FractalType.MANDELBULB).recompile(), settings(), 0, pp);
        sound(on, "with the engraving ticked");
        assertEquals(List.of("The engraving is left out."), on.notes());
        assertFalse(on.image().contains("engrave"), "nothing of it in the image tab");
    }

    /** A setting postprocess.glsl reads and displayUniforms forgets would be zero there. */
    @Test
    void everyDisplaySettingIsListed() {
        Set<String> read = new TreeSet<>();
        Matcher m = Pattern.compile("(?m)^uniform \\w+ (\\w+)").matcher(GLSLEngine.loadResource("/shaders/postprocess.glsl"));
        while (m.find()) read.add(m.group(1));
        read.removeAll(Set.of("accumTexture", "bloomTexture", "varianceTex", "lensDirtTexture", "sampleCount", "renderMode", "resolution", "filmGrainTime", "adaptiveSampling",
                "imageOrigin", "imageHeight", "guideDepthTex", "guidedDepth", "guideTanHalfFov"));   // the pass's own, as the others here
        assertEquals(read, new TreeSet<>(GLSLEngine.displayUniforms(new GLSLEngine.PostProcessParams()).keySet()));
    }

    @Test
    void whatCannotGoSaysWhy() {
        String bulb = new NodeGraphParams(FractalType.MANDELBULB).recompile();
        GLSLEngine.PostProcessParams pp = new GLSLEngine.PostProcessParams();
        Map<String, Object> u = settings();
        assertTrue(export(bulb, u, 100000, pp).problem().contains("caustics"));
        u.put("deepPrecision", 1);
        assertTrue(export(bulb, u, 0, pp).problem().contains("Deep Precision"));
        u.remove("deepPrecision");
        u.put("renderMode", 3);
        assertTrue(export(bulb, u, 0, pp).problem().contains("control pass"));
        assertEquals("", export(bulb, u, 0, pp).common());
    }

    /** The place, the turn and the mouse live in the buffer; the starting view is the scene's,
     *  and the bottom row that holds them is never shown. */
    @Test
    void theCameraCanBeLeftToTheViewer() {
        String bulb = new NodeGraphParams(FractalType.MANDELBULB).recompile();
        Result fixed = export(bulb), free = moving(bulb);
        assertFalse(fixed.camera());
        assertFalse((fixed.common() + fixed.bufferA() + fixed.image()).matches("(?s).*(iMouse|iChannel1|start_).*"), "nothing of it in a fixed view");
        assertTrue(fixed.common().contains("const vec3 camPos = vec3(0.0, 0.0, -3.0);"));
        String all = free.common() + free.bufferA();
        assertTrue(all.contains("const vec3 start_camPos = vec3(0.0, 0.0, -3.0);"), "it starts from the scene's camera");
        assertTrue(all.contains("\nvec3 camPos;") && all.contains("\nvec4 camQuat;"), "and then moves");
        for (String s : List.of("iMouse", "iChannel1", "iTimeDelta")) assertTrue(free.bufferA().contains(s), s);
        assertFalse(all.contains("focalDistance"), "no focus without a lens");
        assertTrue(free.image().contains("max(gl_FragCoord.xy / iResolution.xy, vec2(0.0, 1.5 / iResolution.y))"), free.image());
        assertTrue(free.image().contains("ivec2(max(p, vec2(0.0, 1.5)))"));
        Map<String, Object> u = settings();
        u.put("dofEnabled", 1); u.put("aperture", 0.02f); u.put("focalDistance", 2.5f);
        Result lens = export(bulb, u, 0, new GLSLEngine.PostProcessParams(), true);
        sound(lens, "with a lens");
        assertTrue((lens.common() + lens.bufferA()).contains("const float start_focalDistance = 2.5;"));
    }

    /** No room left: the scene still goes, as it did, and the reason is given. */
    @Test
    void aLongSceneKeepsItsFixedCamera() {
        org.fractalizer.graph.GraphNode g = null;
        for (int i = 0; i < 40; i++) {
            NodeGraphParams p = new NodeGraphParams(FractalType.values()[i % 3]);
            g = g == null ? p.getGraphRoot() : new org.fractalizer.graph.CSGNode(org.fractalizer.graph.CSGNode.Op.UNION, g, p.getGraphRoot());
            NodeGraphParams all = new NodeGraphParams(FractalType.MANDELBULB);
            all.setGraphRoot(g);
            String source = all.recompile();
            Result r = moving(source);
            assertNull(r.problem());
            if (r.camera()) { assertTrue(r.fits()); continue; }
            assertTrue(r.notes().get(0).contains("it stays fixed"), r.notes().toString());
            Result fixed = export(source);
            assertEquals(fixed.bufferA(), r.bufferA());
            return;
        }
        fail("forty formulas cannot fit");
    }

    /** The one thing known to bring a browser's tab down is announced. */
    @Test
    void theEffectsAreAnnounced() {
        NodeGraphParams p = new NodeGraphParams(FractalType.MENGER_SPONGE);
        assertEquals(List.of(), export(p.recompile()).notes());
        p.setGraphRoot(new org.fractalizer.graph.EffectNode(p.getGraphRoot(), org.fractalizer.graph.EffectNode.EffectType.EROSION));
        Result r = export(p.recompile());
        sound(r, "with an effect");
        assertTrue(r.notes().stream().anyMatch(n -> n.contains("Erosion")), r.notes().toString());
    }

    /** The export writes these two functions its own way (ONE_CALL): when the raytracer's
     *  change, that text must follow, and this one after it. */
    @Test
    void theRewrittenFunctionsAreStillTheRaytracers() {
        String r = GLSLEngine.loadResource("/shaders/raytracer.glsl").replaceAll("//[^\n\r]*", "").replaceAll("\\s+", "");
        assertTrue(r.contains("floatlo=hitDist-lastStep;floathi=hitDist;floatdHi=sceneDE_simple(ro+rd*hi);if(dHi<0.0){for(inti=0;i<refinementSteps;i++){"
                + "floatmid=(lo+hi)*0.5;floatd=sceneDE_simple(ro+rd*mid);if(d<0.0){hi=mid;}else{lo=mid;}}}else{for(inti=0;i<refinementSteps;i++){"
                + "floatm1=lo+(hi-lo)/3.0;floatm2=hi-(hi-lo)/3.0;floatd1=sceneDE_simple(ro+rd*m1);floatd2=sceneDE_simple(ro+rd*m2);"
                + "if(d1<d2){hi=m2;}else{lo=m1;}}}returnro+rd*((lo+hi)*0.5);}"), "refineSurface changed");
        assertTrue(r.contains("constvec3k1=vec3(1.0,-1.0,-1.0);constvec3k2=vec3(-1.0,-1.0,1.0);constvec3k3=vec3(-1.0,1.0,-1.0);constvec3k4=vec3(1.0,1.0,1.0);"
                + "floatdistToCamera=length(pos-camPos);floate;if(pixelRadius>0.0){e=max(MIN_EPSILON,pixelRadius*distToCamera*0.5);}else{"
                + "floatqualityEpsilon=baseEpsilon/max(1.0,qualityMultiplier);e=max(qualityEpsilon,distToCamera*0.00005);}"), "calcNormal changed");
        assertTrue(r.contains("returnnormalFrom(k1*sceneDE_simple(pos+k1*e)+k2*sceneDE_simple(pos+k2*e)+k3*sceneDE_simple(pos+k3*e)+k4*sceneDE_simple(pos+k4*e),pos);}"), "calcNormal changed");
    }

    @Test
    void theGradientIsAShortTable() {
        String t = ShadertoyExport.table(new GradientPalette());
        Matcher m = Pattern.compile("GRADIENT\\[(\\d+)\\] = ").matcher(t);
        assertTrue(m.find());
        int n = Integer.parseInt(m.group(1));
        assertTrue(n >= 2 && n < 40, n + " points");
        assertTrue(t.contains(", 0.0000)") && t.contains(", 1.0000)"), "from one end to the other");
    }

    @Test
    void tightKeepsTheMeaning() {
        assertEquals("float a=b- -c;\nreturn x;\n", ShadertoyExport.tight("\tfloat a = b - -c;\n\n\treturn x;\n"));
        assertEquals("// a note, as it is\n", ShadertoyExport.tight("// a note, as it is\n"));
        assertEquals("a+ +b;\n", ShadertoyExport.tight("a + +b;"));
    }
}
