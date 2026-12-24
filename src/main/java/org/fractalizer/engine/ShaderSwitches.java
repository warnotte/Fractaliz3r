package org.fractalizer.engine;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which of the raytracer's uniforms are switches, and a shader source with those of one
 * render written as constants.
 *
 * The raytracer holds every feature (two path tracers, classic shading, glass, metal, four
 * skies, fog, an ocean...) and picks among them with uniforms. The compiler cannot drop what
 * a uniform might turn on, so every scene paid for all of it: 11 to 19 s of compile, and two
 * to three times the time per sample the features in use need (docs/SHADER_PIPELINE.md,
 * "Variants"). With the switches written as constants the unused features are dead code. The
 * mathematics that remain are the same.
 *
 * Text in, text out: nothing here knows OpenGL, so another back end can use it as it is.
 */
public final class ShaderSwitches {

    /** On/off settings and choices from a list: constant whatever their value. */
    static final List<String> CHOICES = List.of(
            "probeMode", "pathTracingEnabled", "renderMode", "neeEnabled",
            "erosionEnabled", "crystalEnabled", "mossEnabled", "oceanEnabled",
            "materialType", "dispersionEnabled", "extraLightType",
            "skyType", "useEnvMap", "volumetricFogEnabled", "fogHalo",
            "coloringMode", "trapMode", "paletteIndex",
            "projectionMode", "dofEnabled", "tiltShiftEnabled", "audioEnabled", "adaptiveSampling");

    /** Amounts a slider moves, whose feature is off at zero: constant at zero only, so that
     *  moving the slider never compiles anything but its first step away from zero. */
    static final List<String> AMOUNTS = List.of(
            "oceanClarity", "glassHaze", "sssIntensity", "reflectionIntensity", "emissiveIntensity",
            "stepRelaxation", "refinementSteps");

    /** What a probe's march depends on (raytracer.glsl, main): it returns before any shading,
     *  so a new material or sky must not make it a new program. */
    private static final List<String> PROBE = List.of(
            "erosionEnabled", "crystalEnabled", "mossEnabled", "oceanEnabled",
            "projectionMode", "dofEnabled", "tiltShiftEnabled", "audioEnabled",
            "stepRelaxation", "refinementSteps");

    /** -Dfractalizer.freeze=false: one program with every feature, as before, to compare. */
    private static final boolean ENABLED = !"false".equals(System.getProperty("fractalizer.freeze"));

    /** A render that also writes what its samples landed on: asked for by the presence of
     *  this uniform, a define rather than a constant because it adds outputs. */
    public static final String GUIDE_JITTER = "guideJitter";
    static final String GUIDES = "#define GUIDES";

    /** A render whose alpha counts the samples that met the scene, the others adding nothing:
     *  an image with a transparent background. Asked for as the guides are. */
    public static final String COVERAGE = "coverage";
    static final String COVERAGE_DEFINE = "#define COVERAGE";

    private ShaderSwitches() {}

    /**
     * The constants for a render with {@code uniforms}, by name, as GLSL literals. A switch
     * the map does not hold is left out: it stays a uniform. Two renders with equal results
     * here draw with the same program.
     */
    public static Map<String, String> constants(Map<String, Object> uniforms, boolean envMap, boolean probe) {
        Map<String, String> out = new TreeMap<>();
        if (!probe && uniforms.containsKey(GUIDE_JITTER)) out.put(GUIDES, "");
        if (!probe && uniforms.containsKey(COVERAGE)) out.put(COVERAGE_DEFINE, "");
        if (!ENABLED) return out;
        for (String name : CHOICES) {
            if (probe && !PROBE.contains(name)) continue;
            if (uniforms.get(name) instanceof Integer v) out.put(name, v.toString());
        }
        for (String name : AMOUNTS) {
            if (probe && !PROBE.contains(name)) continue;
            Object v = uniforms.get(name);
            if (v instanceof Float f && f == 0f) out.put(name, "0.0");
            else if (v instanceof Integer i && i == 0) out.put(name, "0");
        }
        out.put("probeMode", probe ? "1" : "0");
        if (!probe) out.put("useEnvMap", envMap ? "1" : "0");
        return out;
    }

    /** Whether these constants ask for outputs the program with every feature does not have. */
    static boolean addsOutputs(Map<String, String> constants) {
        return constants.containsKey(GUIDES) || constants.containsKey(COVERAGE_DEFINE);
    }

    /** {@code source} with each uniform named in {@code constants} declared as a constant. */
    public static String freeze(String source, Map<String, String> constants) {
        for (Map.Entry<String, String> c : constants.entrySet()) {
            if (c.getKey().startsWith("#define ")) {
                int line = source.indexOf('\n') + 1;      // after #version
                source = source.substring(0, line) + c.getKey() + "\n" + source.substring(line);
                continue;
            }
            Matcher m = declaration(c.getKey()).matcher(source);
            if (m.find()) {
                source = source.substring(0, m.start()) + "const " + m.group(1) + " " + c.getKey() + " = " + c.getValue() + ";"
                        + source.substring(m.end());
            }
        }
        return source;
    }

    static Pattern declaration(String name) {
        return Pattern.compile("(?m)^uniform\\s+(int|float)\\s+" + name + "\\s*;");
    }
}
