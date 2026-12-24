package org.fractalizer.engine;

import java.util.*;
import java.util.function.UnaryOperator;

import org.fractalizer.engine.FloatFloatSource.*;
import org.fractalizer.engine.ShaderReducer.*;
import org.fractalizer.engine.ShaderReducer.Fn;
import org.fractalizer.fractals.GradientPalette;
import org.fractalizer.render.SceneSnapshot;

/**
 * A scene as the three tabs Shadertoy takes: Common (the formula and what does not depend on
 * the screen), Buffer A (one more sample per frame, added to the ones before) and Image (the
 * average, through the app's display pass). Buffer A must be iChannel0 of both Buffer A and
 * Image.
 *
 * The program is the app's own, reduced to what the scene uses (ShaderReducer) with its
 * settings written as constants, and written in WebGL's language (EsslWriter). Two textures
 * have no place there: the gradient becomes a short table of its points, the blue noise a
 * hash of the pixel.
 *
 * The camera can be left to whoever looks (CAMERA): it is then kept in the first three pixels
 * of Buffer A, and the picture starts again each time it moves.
 */
public final class ShadertoyExport {

    /** Characters Shadertoy takes in one tab. */
    public static final int TAB_LIMIT = 20010;

    /**
     * @param problem why the scene cannot be exported, or null; the tabs are then empty
     * @param notes   what the picture there will not have
     * @param camera  whether the mouse and the keys move the camera there
     */
    public record Result(String common, String bufferA, String image, List<String> notes, String problem, boolean camera) {
        static Result refused(String why) { return new Result("", "", "", List.of(), why, false); }
        /** Whether every tab fits. */
        public boolean fits() { return common.length() <= TAB_LIMIT && bufferA.length() <= TAB_LIMIT && image.length() <= TAB_LIMIT; }
    }

    private static final Map<String, String> HOST = Map.of("iResolution", "vec3", "iFrame", "int", "iTime", "float", "iTimeDelta", "float", "iMouse", "vec4",
            "iChannel0", "sampler2D", "iChannel1", "sampler2D", "gl_FragCoord", "vec4");
    private static final Ex RESOLUTION = new Member(new Id("iResolution"), "xy");
    private static final Ex PIXEL_UV = new Bin("/", new Member(new Id("gl_FragCoord"), "xy"), RESOLUTION);

    private ShadertoyExport() {}

    /**
     * @param fragment the scene's program as the engine assembles it (GLSLEngine.sceneFragment)
     * @param display  the display pass, postprocess.glsl
     * @param show     its settings (GLSLEngine.displayUniforms)
     * @param camera   the mouse and the keys move the camera; a scene with no room left for it
     *                 keeps the fixed one, and a note says so
     */
    static Result export(SceneSnapshot scene, String fragment, String display, Map<String, Object> show, GradientPalette gradient, String title, boolean camera) {
        Result r = tabs(scene, fragment, display, show, gradient, title, camera);
        if (!camera || r.problem() != null || r.fits()) return r;
        r = tabs(scene, fragment, display, show, gradient, title, false);
        r.notes().add(0, "The scene is long: there is no room left for a moving camera, it stays fixed.");
        return r;
    }

    private static Result tabs(SceneSnapshot scene, String fragment, String display, Map<String, Object> show, GradientPalette gradient, String title, boolean camera) {
        Map<String, Object> u = new HashMap<>(scene.uniformsFor(450, false));    // the height of Shadertoy's own view
        String problem = problem(scene, u);
        if (problem != null) return Result.refused(problem);
        u.put("adaptiveSampling", 0);
        try {
            // The tile is the whole image, and the alpha that carries the depth for the app's
            // focus pick carries the number of samples here.
            String source = swap(swap(fragment, "tileOffset + tileUV * tileScale", "tileUV"), "FragColor = vec4(color, depth)", "FragColor = vec4(color, 1.0)");
            source = swap(source, "void main()", "void renderSample()");
            Set<String> live = new HashSet<>(Set.of("FragColor"));
            if (camera) {
                live.addAll(Set.of("camPos", "camQuat"));
                if (on(u, "dofEnabled")) live.addAll(Set.of("focalDistance", "aperture"));
                for (String s : List.of("camPos", "camQuat", "focalDistance", "aperture")) u.put("start_" + s, u.get(s));
            }
            ShaderReducer r = new ShaderReducer(source, u, live, Set.of("iFrame"));
            if (scene.materialSSBO() != null && r.structs.containsKey("MaterialData")) r.table("MaterialData", "materials", scene.materialSSBO());
            if (scene.lightSSBO() != null && r.structs.containsKey("LightData")) r.table("LightData", "lights", scene.lightSSBO());
            r.functions.keySet().removeAll(Set.of("refineSurface", "calcNormal"));
            r.add(HELPERS + ONE_CALL + table(gradient) + (camera ? CAMERA : STILL));
            boolean ocean = on(u, "oceanEnabled");
            r.rewrite(e -> !ocean && e instanceof Bin b && b.op().equals("==") && b.b().equals(new Id("MAT_OCEAN")) ? new Id("false") : host(e), Map.of("resolution", RESOLUTION, "fullResolution", RESOLUTION, "sampleIndex", new Id("iFrame"),
                    "fragCoord", new Bin("-", new Bin("*", PIXEL_UV, new Lit("2.0")), new Lit("1.0")), "uv", PIXEL_UV));
            r.reduce();
            for (Global g : r.globals.values()) if (g.type().contains("sampler") || g.type().contains("image")) return Result.refused("It reads a texture (" + g.name() + ") Shadertoy does not have.");

            List<String> notes = new ArrayList<>();
            if (r.functions.keySet().stream().anyMatch(n -> n.matches("get(Erosion|Crystal|Moss)DisplacementP")))
                notes.add("It uses Erosion, Crystal or Moss: the browser may need a minute or more to compile them, and its tab can crash.");
            Map<String, Object> d = new HashMap<>(show);
            if (on(d, "bloomEnabled")) { d.put("bloomEnabled", 0); notes.add("The bloom is left out."); }
            // the engraving reads the depth beside the image, which the buffer here does not keep
            if (on(d, "engraveEnabled")) { d.put("engraveEnabled", 0); notes.add("The engraving is left out."); }
            if (on(d, "lensEffectsEnabled")) { d.put("lensEffectsEnabled", 0); notes.add("The lens dirt and the starburst are left out."); }
            d.put("adaptiveSampling", 0);
            d.put("renderMode", 0);
            ShaderReducer i = new ShaderReducer(display, d, Set.of("FragColor", "sampleCount"), Set.of());
            i.rewrite(camera ? ShadertoyExport::aboveTheCamera : ShadertoyExport::host, Map.of("resolution", RESOLUTION, "uv", PIXEL_UV, "accumTexture", new Id("iChannel0"), "filmGrainTime", new Id("iTime")));
            i.reduce();
            Result out = write(r, i, notes, title, camera);
            if (!out.fits()) {
                notes.add("The scene is long: its numbers are written where they are used, not listed at the top.");
                out = write(r.inline(), i, notes, title, camera);
            }
            if (!out.fits()) out = new Result(tight(out.common()), tight(out.bufferA()), out.image(), notes, null, camera);
            return out;
        } catch (FloatFloatSource.Unsupported | IllegalStateException | IndexOutOfBoundsException e) {
            return Result.refused("Something in it could not be translated: " + e.getMessage());
        }
    }

    private static String problem(SceneSnapshot scene, Map<String, Object> u) {
        if (on(u, "deepPrecision") || SceneSnapshot.isDeep(scene.programSource())) return "It uses Deep Precision, and WebGL has no double numbers. Turn it off in the Quality panel and try again.";
        if (scene.causticPhotons() > 0) return "It uses caustics, which need a pass Shadertoy does not have. Turn them off and try again.";
        if (u.get("renderMode") instanceof Integer m && m != 0) return "The view shows a control pass, not the picture. Choose the final image and try again.";
        return null;
    }

    /** The same text without the spaces the language does not need: line breaks stay. */
    static String tight(String s) {
        StringBuilder b = new StringBuilder();
        for (String line : s.split("\n")) {
            if (line.startsWith("//")) { b.append(line).append('\n'); continue; }
            String l = line.strip();
            if (l.isEmpty()) continue;
            for (int i = 0; i < l.length(); i++) {
                char c = l.charAt(i);
                if (c == ' ') {
                    char x = l.charAt(i - 1), y = l.charAt(i + 1);
                    boolean words = word(x) && word(y), signs = x == y && (x == '-' || x == '+');
                    if (!words && !signs) continue;
                }
                b.append(c);
            }
            b.append('\n');
        }
        return b.toString();
    }

    private static boolean word(char c) { return Character.isLetterOrDigit(c) || c == '_' || c == '.'; }

    private static boolean on(Map<String, Object> u, String name) { return u.get(name) instanceof Number n && n.intValue() != 0; }

    private static String swap(String s, String a, String b) {
        if (!s.contains(a)) throw new FloatFloatSource.Unsupported("the main function (" + a + ")");
        return s.replace(a, b);
    }

    // =====================================================================================
    // What stands in for the app's textures
    // =====================================================================================

    private static final String HELPERS = """
            vec2 pixelNoise(ivec2 p) {
                uvec2 q = uvec2(p) * uvec2(1597334677u, 3812015801u);
                uint h = (q.x ^ q.y) * 1597334677u;
                return vec2(h & 0xffffu, h >> 16) / 65535.0;
            }
            """;

    /**
     * The raytracer's refineSurface and calcNormal with the same arithmetic and one call to the
     * scene's estimate instead of four each. A browser on Windows compiles through Direct3D,
     * which copies a function at every call: 28 copies of the formula became 10, a compile
     * of 45 s one of 17, and scenes whose tab crashed now open. A loop from min(iFrame, 0)
     * is one the compiler cannot unroll.
     */
    static final String ONE_CALL = """
            vec3 refineSurface(vec3 ro, vec3 rd, float hitDist, float lastStep) {
                float lo = hitDist - lastStep;
                float hi = hitDist;
                bool inside = false;
                float m1 = hi;
                float m2 = hi;
                float d1 = 0.0;
                for (int i = min(iFrame, 0); i <= 2 * refinementSteps; i++) {
                    float d = sceneDE_simple(ro + rd * (i % 2 == 1 ? m1 : m2));
                    if (i == 0) {
                        inside = d < 0.0;
                    } else if (inside) {
                        if (d < 0.0) { hi = m2; } else { lo = m2; }
                        if (i == refinementSteps) { break; }
                    } else if (i % 2 == 1) {
                        d1 = d;
                        continue;
                    } else if (d1 < d) {
                        hi = m2;
                    } else {
                        lo = m1;
                    }
                    m1 = inside ? (lo + hi) * 0.5 : lo + (hi - lo) / 3.0;
                    m2 = inside ? m1 : hi - (hi - lo) / 3.0;
                }
                return ro + rd * ((lo + hi) * 0.5);
            }
            vec3 calcNormal(vec3 pos) {
                float distToCamera = length(pos - camPos);
                float e;
                if (pixelRadius > 0.0) {
                    e = max(MIN_EPSILON, pixelRadius * distToCamera * 0.5);
                } else {
                    float qualityEpsilon = baseEpsilon / max(1.0, qualityMultiplier);
                    e = max(qualityEpsilon, distToCamera * 0.00005);
                }
                vec3 g = vec3(0.0);
                for (int i = min(iFrame, 0); i < 4; i++) {
                    vec3 k = i == 0 ? vec3(1.0, -1.0, -1.0) : i == 1 ? vec3(-1.0, -1.0, 1.0) : i == 2 ? vec3(-1.0, 1.0, -1.0) : vec3(1.0);
                    g += k * sceneDE_simple(pos + k * e);
                }
                return normalFrom(g, pos);
            }
            """;

    /** A frame of a camera that does not move: one more sample. */
    private static final String STILL = """
            void main(out vec4 o, in vec2 p) {
                renderSample();
                vec4 before = iFrame == 0 ? vec4(0.0) : texelFetch(iChannel0, ivec2(p), 0);
                o = before + FragColor;
            }
            """;

    /**
     * The app's own navigation (NavigationController, Camera, DiveSpeed) for a page that keeps
     * nothing but its last picture. The first three pixels of the bottom row hold the camera:
     * where it is and whether it just moved; how it is turned; the mouse, the size of the view
     * (positive while the button is down) and the focus. A frame draws with what the one
     * before left there, and those pixels work out the next.
     *
     * A key covers a share of the free distance per second, along the move and in front, as the
     * auto speed does: the surface comes closer without being crossed, down to CLOSEST,
     * where a float has no digits left for a pixel. With a lens the focus follows what is in
     * front and the aperture its distance, so the blur keeps its look. The same pixels keep
     * the camera when the view changes size, and the picture starts again.
     */
    static final String CAMERA = """
            uniform vec3 start_camPos;
            uniform vec4 start_camQuat;
            uniform float start_focalDistance;
            uniform float start_aperture;
            const float SPEED = 1.5;
            const float CLOSEST = 0.0002;
            float keys(int less, int more) {
                return step(0.5, texelFetch(iChannel1, ivec2(more, 0), 0).x) - step(0.5, texelFetch(iChannel1, ivec2(less, 0), 0).x);
            }
            vec2 freeDistance(vec3 move) {
                vec2 free = vec2(0.0);
                for (int k = min(iFrame, 0); k < 2; k++) {
                    vec3 dir = k == 0 ? rotateByQuaternion(vec3(0.0, 0.0, 1.0), camQuat) : move;
                    float t = 0.0;
                    for (int i = 0; i < 200; i++) {
                        float d = sceneDE_simple(camPos + dir * t) * fudgeFactor;
                        if (d < 0.000001 + 0.0005 * t || t > 100.0) { break; }
                        t += d;
                    }
                    if (k == 0) { free.x = t; } else { free.y = t; }
                }
                return free;
            }
            vec4 nextCamera(int pixel) {
                vec4 last = texelFetch(iChannel0, ivec2(2, 0), 0);
                float size = length(iResolution.xy) * (iMouse.z > 0.0 ? 1.0 : -1.0);
                float moved = iFrame != 0 && abs(size) != abs(last.z) ? 1.0 : 0.0;
                vec3 pos = camPos;
                vec4 turn = camQuat;
                float focus = dofEnabled != 0 ? focalDistance : 0.0;
                float dt = min(iTimeDelta, 0.1);
                vec2 drag = size > 0.0 && last.z > 0.0 ? (iMouse.xy - last.xy) * 1.6 / iResolution.y : vec2(0.0);
                float roll = keys(81, 69) * dt;
                vec3 way = vec3(keys(37, 39), keys(34, 33), keys(40, 38));
                if (drag != vec2(0.0) || roll != 0.0 || way != vec3(0.0)) {
                    moved = 1.0;
                    way = rotateByQuaternion(way / max(length(way), 1.0), camQuat);
                    vec2 free = freeDistance(way);
                    float gap = min(min(free.x + CLOSEST, 2.5), max(free.y - CLOSEST, 0.0));
                    if (free.x + free.y == 0.0) { gap = 0.1; }
                    pos += way * gap * (1.0 - exp(-SPEED * dt));
                    turn = quaternionMultiply(turn, quaternionFromAxisAngle(vec3(1.0, 0.0, 0.0), -drag.y));
                    turn = quaternionMultiply(turn, quaternionFromAxisAngle(vec3(0.0, 0.0, 1.0), roll));
                    turn = normalize(quaternionMultiply(quaternionFromAxisAngle(vec3(0.0, 1.0, 0.0), drag.x), turn));
                    if (dofEnabled != 0) { focus = max(free.x, CLOSEST); }
                }
                if (keys(0, 82) > 0.0) {
                    moved = 1.0;
                    pos = start_camPos;
                    turn = start_camQuat;
                    if (dofEnabled != 0) { focus = start_focalDistance; }
                }
                return pixel == 0 ? vec4(pos, moved) : pixel == 1 ? turn : vec4(iMouse.xy, size, focus);
            }
            void main(out vec4 o, in vec2 p) {
                camPos = start_camPos;
                camQuat = start_camQuat;
                if (dofEnabled != 0) { focalDistance = start_focalDistance; aperture = start_aperture; }
                vec4 place = texelFetch(iChannel0, ivec2(0, 0), 0);
                vec4 turn = texelFetch(iChannel0, ivec2(1, 0), 0);
                bool again = iFrame == 0 || dot(turn, turn) < 0.5;
                if (!again) {
                    camPos = place.xyz;
                    camQuat = turn;
                    again = place.w > 0.0;
                    if (dofEnabled != 0) {
                        focalDistance = texelFetch(iChannel0, ivec2(2, 0), 0).w;
                        aperture = start_aperture * focalDistance / start_focalDistance;
                    }
                }
                if (p.y < 1.0 && p.x < 3.0) {
                    o = nextCamera(int(p.x));
                } else {
                    renderSample();
                    vec4 before = again ? vec4(0.0) : texelFetch(iChannel0, ivec2(p), 0);
                    o = before + FragColor;
                }
            }
            """;

    /** The display pass over a buffer whose bottom row holds the camera: the row above is shown
     *  in its place. */
    private static Ex aboveTheCamera(Ex e) {
        if (e instanceof Call c && c.name().equals("texture") && c.args().size() == 2) {
            Ex row = new Bin("/", new Lit("1.5"), new Member(new Id("iResolution"), "y"));
            return new Call("texture", List.of(c.args().get(0), new Call("max", List.of(c.args().get(1), new Call("vec2", List.of(new Lit("0.0"), row))))));
        }
        return host(e);
    }

    /** The two lookups, wherever they are written: {@code texelFetch(blueNoiseTex, p, 0).rg}
     *  and {@code texture(paletteTexture, vec2(t, 0.5)).rgb}. */
    private static Ex host(Ex e) {
        if (e instanceof Member m && m.e() instanceof Call c && !c.args().isEmpty() && c.args().get(0) instanceof Id s) {
            if (s.name().equals("blueNoiseTex") && c.name().equals("texelFetch") && m.field().equals("rg")) return new Call("pixelNoise", List.of(c.args().get(1)));
            if (s.name().equals("paletteTexture") && c.args().get(1) instanceof Call v && m.field().equals("rgb")) return new Call("gradientAt", List.of(v.args().get(0)));
        }
        return e;
    }

    /** The gradient as the few points that matter: straight lines between them stay within
     *  1/160 of the texture the app samples. */
    static String table(GradientPalette gradient) {
        final int n = 256;
        float[] p = (gradient == null ? new GradientPalette() : gradient).toTextureData(n);
        List<Integer> keep = new ArrayList<>(List.of(0));
        while (keep.get(keep.size() - 1) < n - 1) {
            int a = keep.get(keep.size() - 1), b = n - 1;
            while (b > a + 1 && !straight(p, a, b)) b--;
            keep.add(b);
        }
        List<String> rows = new ArrayList<>();
        for (int k : keep) rows.add(String.format(Locale.ROOT, "vec4(%.3f, %.3f, %.3f, %.4f)", p[k * 3], p[k * 3 + 1], p[k * 3 + 2], k / (n - 1f)));
        int size = rows.size();
        return "const vec4 GRADIENT[" + size + "] = vec4[" + size + "](" + String.join(", ", rows) + ");\n"
                + "vec3 gradientAt(float t) {\n    float x = clamp(t, 0.0, 1.0);\n    int i = 0;\n"
                + "    while (i < " + (size - 2) + " && x > GRADIENT[i + 1].w) i++;\n    vec4 a = GRADIENT[i];\n    vec4 b = GRADIENT[i + 1];\n"
                + "    return mix(a.rgb, b.rgb, (x - a.w) / (b.w - a.w));\n}\n";
    }

    private static boolean straight(float[] p, int a, int b) {
        for (int k = a + 1; k < b; k++) for (int c = 0; c < 3; c++) {
            float line = p[a * 3 + c] + (p[b * 3 + c] - p[a * 3 + c]) * (k - a) / (b - a);
            if (Math.abs(line - p[k * 3 + c]) > 0.006f) return false;
        }
        return true;
    }

    // =====================================================================================
    // The tabs
    // =====================================================================================

    private static final String SHOW = """

            void mainImage(out vec4 o, in vec2 p) {
            	sampleCount = int(texelFetch(iChannel0, ivec2(p), 0).a);
            	display();
            	o = FragColor;
            }
            """;

    private static Result write(ShaderReducer r, ShaderReducer image, List<String> notes, String title, boolean camera) {
        EsslWriter w = new EsslWriter(r, HOST);
        StringBuilder common = new StringBuilder("// " + title.replaceAll("[\\r\\n]", " ") + ", made with Fractaliz3r\n// Tabs: Common, Buffer A, Image. iChannel0 = Buffer A in both Buffer A and Image"
                + (camera ? ", iChannel1 = Keyboard in Buffer A" : "") + ".\n\n");
        StringBuilder buffer = new StringBuilder("// iChannel0 = Buffer A" + (camera ? ", iChannel1 = Keyboard" : "") + ". One more sample per frame.\n"
                + (camera ? "// Click the picture, then: drag to look, arrows to move, Page Up / Page Down to rise and sink, Q / E to roll, R to go back.\n" : "") + "\n");
        Set<String> structsDone = new HashSet<>();
        for (Struct s : r.structs.values()) struct(s, r, w, structsDone, common);
        for (Global g : r.globals.values()) if (g.constant()) constant(g, r, w, structsDone, common);
        common.append('\n');

        // Functions, callees first: into Common while it is the shorter half, unless they ask
        // for the screen, which only the other tabs have.
        List<Fn> fs = r.ordered();
        List<String> texts = new ArrayList<>();
        int total = common.length() + buffer.length();
        for (Fn f : fs) { String t = w.function(f, f.name().equals("main") ? "mainImage" : f.name()); texts.add(t); total += t.length() + 1; }
        Set<String> late = new HashSet<>();
        StringBuilder a = new StringBuilder(), b = new StringBuilder();
        Set<String> commonNames = new HashSet<>();
        for (int k = 0; k < fs.size(); k++) {
            Fn f = fs.get(k);
            boolean[] here = {f.name().equals("main") || common.length() + a.length() + texts.get(k).length() > total / 2};
            ShaderReducer.walk(f.body(), e -> {
                if (e instanceof Id i && HOST.containsKey(i.name())) here[0] = true;
                if (e instanceof Call c && late.contains(c.name())) here[0] = true;
            });
            if (here[0]) late.add(f.name()); else commonNames.add(f.name());
            (here[0] ? b : a).append(texts.get(k)).append('\n');
        }
        // A variable goes where the functions that use it are.
        for (Global g : r.globals.values()) {
            if (g.constant()) continue;
            boolean[] early = {false};
            for (Fn f : fs) if (!late.contains(f.name())) ShaderReducer.walk(f.body(), e -> { if (e instanceof Id i && i.name().equals(g.name())) early[0] = true; });
            (early[0] ? common : buffer).append(w.global(g));
            if (early[0]) commonNames.add(g.name());
        }
        common.append(a);
        buffer.append('\n').append(b.toString().stripTrailing()).append('\n');

        // The display pass sees Common too: a name it shares with it takes another.
        for (Global g : r.globals.values()) if (g.constant()) commonNames.add(g.name());
        commonNames.addAll(r.structs.keySet());
        image.rename(n -> commonNames.contains(n) && !n.endsWith("_image") ? n + "_image" : n);
        EsslWriter v = new EsslWriter(image, HOST);
        StringBuilder img = new StringBuilder("// iChannel0 = Buffer A. The average so far, as Fractaliz3r shows it.\n\n");
        for (Global g : image.globals.values()) img.append(v.global(g));
        img.append('\n');
        for (Fn f : image.ordered()) img.append(v.function(f, f.name().equals("main") ? "display" : f.name())).append('\n');
        String shown = img.toString().stripTrailing() + "\n" + SHOW;
        if (camera) shown = shown.replace("ivec2(p), 0).a", "ivec2(max(p, vec2(0.0, 1.5))), 0).a");
        if (!image.globals.containsKey("sampleCount")) shown = shown.replaceAll("(?m)^\\tsampleCount = .*\\n", "");
        return new Result(common.toString().stripTrailing() + "\n", buffer.toString(), shown, notes, null, camera);
    }

    private static void struct(Struct s, ShaderReducer r, EsslWriter w, Set<String> done, StringBuilder out) {
        if (!done.add(s.name())) return;
        for (Decl d : s.fields()) if (r.structs.containsKey(d.type())) struct(r.structs.get(d.type()), r, w, done, out);
        for (Decl d : s.fields()) for (Dcl v : d.vars()) if (v.size() instanceof Id i && r.globals.containsKey(i.name())) constant(r.globals.get(i.name()), r, w, done, out);
        out.append(w.struct(s));
    }

    /** A constant after the ones its value is made of. */
    private static void constant(Global g, ShaderReducer r, EsslWriter w, Set<String> done, StringBuilder out) {
        if (!done.add(g.name())) return;
        UnaryOperator<Ex> first = e -> {
            ShaderReducer.walk(e, x -> { if (x instanceof Id i && r.globals.containsKey(i.name())) constant(r.globals.get(i.name()), r, w, done, out); });
            return e;
        };
        if (g.init() != null) first.apply(g.init());
        if (g.array() != null) first.apply(g.array());
        out.append(w.global(g));
    }
}
