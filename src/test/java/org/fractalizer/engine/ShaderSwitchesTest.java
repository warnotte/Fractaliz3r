package org.fractalizer.engine;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** The switches written as constants: a misspelt or renamed one would silently stay a
 *  uniform and bring the slow program back, so each is checked against the shaders. */
class ShaderSwitchesTest {

    private static String shaders() throws Exception {
        StringBuilder b = new StringBuilder();
        for (String f : new String[]{"common", "lights", "raytracer", "photon"}) {
            try (InputStream in = ShaderSwitchesTest.class.getResourceAsStream("/shaders/" + f + ".glsl")) {
                b.append(new String(in.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
            }
        }
        return b.toString().replace("\r\n", "\n");
    }

    private static Map<String, Object> scene() {
        Map<String, Object> u = new HashMap<>();
        for (String c : ShaderSwitches.CHOICES) u.put(c, 1);
        for (String a : ShaderSwitches.AMOUNTS) u.put(a, a.equals("refinementSteps") ? (Object) 0 : (Object) 0f);
        return u;
    }

    @Test
    void everySwitchIsDeclaredOnceInTheShaders() throws Exception {
        String src = shaders();
        for (String name : Stream.concat(ShaderSwitches.CHOICES.stream(), ShaderSwitches.AMOUNTS.stream()).toList()) {
            Matcher m = ShaderSwitches.declaration(name).matcher(src);
            assertTrue(m.find(), name + " is not a uniform of the shaders");
            assertFalse(m.find(), name + " is declared twice");
        }
    }

    @Test
    void freezingLeavesNoSwitchAsAUniform() throws Exception {
        String out = ShaderSwitches.freeze(shaders(), ShaderSwitches.constants(scene(), true, false));
        for (String name : Stream.concat(ShaderSwitches.CHOICES.stream(), ShaderSwitches.AMOUNTS.stream()).toList()) {
            assertFalse(ShaderSwitches.declaration(name).matcher(out).find(), name);
        }
        assertTrue(out.contains("const int useEnvMap = 1;"));
        assertTrue(out.contains("const float glassHaze = 0.0;"));
        assertTrue(out.contains("uniform float roughness;"), "a look is not a switch");
    }

    @Test
    void aSliderAwayFromZeroKeepsOneProgram() {
        Map<String, Object> a = scene(), b = scene();
        a.put("sssIntensity", 0.2f);
        b.put("sssIntensity", 0.7f);
        assertEquals(ShaderSwitches.constants(a, false, false), ShaderSwitches.constants(b, false, false));
        assertNotEquals(ShaderSwitches.constants(scene(), false, false), ShaderSwitches.constants(a, false, false));
    }

    @Test
    void aSwitchTheRenderDoesNotSetStaysAUniform() {
        Map<String, Object> u = scene();
        u.remove("skyType");
        assertFalse(ShaderSwitches.constants(u, false, false).containsKey("skyType"));
    }

    @Test
    void theProbeKeepsItsProgramWhenTheLookChanges() {
        Map<String, Object> glass = scene();
        glass.put("materialType", 2);
        glass.put("skyType", 3);
        glass.put("pathTracingEnabled", 0);
        assertEquals(ShaderSwitches.constants(scene(), false, true), ShaderSwitches.constants(glass, true, true));
        glass.put("oceanEnabled", 0);
        assertNotEquals(ShaderSwitches.constants(scene(), false, true), ShaderSwitches.constants(glass, true, true));
        assertEquals("1", ShaderSwitches.constants(glass, false, true).get("probeMode"));
    }

    @Test
    void askingForGuidesAddsTheirOutputsRightAfterTheVersion() throws Exception {
        Map<String, Object> u = scene();
        assertFalse(ShaderSwitches.freeze(shaders(), ShaderSwitches.constants(u, false, false)).contains("#define GUIDES"));
        u.put(ShaderSwitches.GUIDE_JITTER, new float[]{0, 0});
        String out = ShaderSwitches.freeze("#version 430 core\n" + shaders(), ShaderSwitches.constants(u, false, false));
        assertTrue(out.startsWith("#version 430 core\n#define GUIDES\n"));
        assertFalse(ShaderSwitches.constants(u, false, true).containsKey("#define GUIDES"), "the probe has none");
    }

    @Test
    void aTransparentBackgroundIsAnotherProgramAndNothingElseChanges() throws Exception {
        Map<String, Object> u = scene();
        var plain = ShaderSwitches.constants(u, false, false);
        assertFalse(ShaderSwitches.addsOutputs(plain));
        u.put(ShaderSwitches.COVERAGE, 1);
        var asked = ShaderSwitches.constants(u, false, false);
        assertTrue(ShaderSwitches.addsOutputs(asked), "the program with every feature cannot stand in for it");
        assertTrue(ShaderSwitches.freeze("#version 430 core\n" + shaders(), asked).startsWith("#version 430 core\n#define COVERAGE\n"));
        asked.remove("#define COVERAGE");
        assertEquals(plain, asked);
        assertFalse(ShaderSwitches.addsOutputs(ShaderSwitches.constants(u, false, true)), "the probe has none");
    }
}
