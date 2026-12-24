package org.fractalizer.engine;

import org.fractalizer.engine.GLSLEngine.PostProcessParams;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** The engraving's settings: each one reaches the display pass under a name the shader declares,
 *  follows a copy of the settings, and Reset takes the engraving away. Its styles: the first is
 *  the engraving of a new scene, each is one of its own, none can be changed through the settings
 *  it gave. */
class EngravingTest {

    private static PostProcessParams changed() throws Exception {
        PostProcessParams p = new PostProcessParams();
        float v = 0.11f;
        for (Field f : PostProcessParams.class.getFields()) {
            if (!f.getName().startsWith("engrave")) continue;
            if (f.getType() == boolean.class) f.setBoolean(p, true);
            else if (f.getType() == float[].class) f.set(p, new float[]{v += 0.07f, v += 0.07f, v += 0.07f});
            else f.setFloat(p, v += 0.07f);
        }
        return p;
    }

    /** Two values of one setting are the same; a colour must be the same numbers in an array of its own. */
    private static void same(Object expected, Object actual, String what) {
        if (expected instanceof float[] e) {
            assertArrayEquals(e, (float[]) actual, what);
            assertNotSame(expected, actual, what + " is a copy");
        } else {
            assertEquals(expected, actual, what);
        }
    }

    @Test
    void everySettingReachesTheShaderUnderANameItDeclares() throws Exception {
        String shader;
        try (InputStream in = getClass().getResourceAsStream("/shaders/postprocess.glsl")) {
            assertNotNull(in);
            shader = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        PostProcessParams p = changed();
        Map<String, Object> sent = GLSLEngine.displayUniforms(p);
        int settings = 0;
        for (Field f : PostProcessParams.class.getFields()) {
            if (!f.getName().startsWith("engrave")) continue;
            settings++;
            assertTrue(sent.containsKey(f.getName()), f.getName() + " is sent to the display pass");
            Object value = sent.get(f.getName());
            if (f.getType() == boolean.class) assertEquals(1, value, f.getName());
            else if (f.getType() == float[].class) assertArrayEquals((float[]) f.get(p), (float[]) value, f.getName());
            else assertEquals(f.getFloat(p), (Float) value, 0f, f.getName());
        }
        assertEquals(10, settings, "the box, its seven sliders, the ink and the paper");
        for (String name : sent.keySet()) {
            assertTrue(Pattern.compile("uniform\\s+\\w+\\s+" + name + "\\s*;").matcher(shader).find(), name + " is a uniform of postprocess.glsl");
        }
    }

    @Test
    void aCopyCarriesThemAndResetTakesTheEngravingAway() throws Exception {
        PostProcessParams p = changed(), copy = p.copy(), into = new PostProcessParams();
        into.copyFrom(p);
        for (Field f : PostProcessParams.class.getFields()) {
            if (!f.getName().startsWith("engrave")) continue;
            same(f.get(p), f.get(copy), "copy: " + f.getName());
            same(f.get(p), f.get(into), "copyFrom: " + f.getName());
        }
        PostProcessParams fresh = new PostProcessParams();
        assertFalse(fresh.engraveEnabled, "off in a new scene");
        p.reset();
        for (Field f : PostProcessParams.class.getFields()) {
            if (f.getName().startsWith("engrave")) same(f.get(fresh), f.get(p), "reset: " + f.getName());
        }
    }

    @Test
    void aColourTheFileDoesNotHoldIsTheDefaultOne() {
        PostProcessParams fresh = new PostProcessParams(), p = new PostProcessParams();
        p.engraveInkColor = null;
        p.engravePaperColor = new float[]{1f};
        Map<String, Object> sent = GLSLEngine.displayUniforms(p);
        assertArrayEquals(fresh.engraveInkColor, (float[]) sent.get("engraveInkColor"), "no ink given");
        assertArrayEquals(fresh.engravePaperColor, (float[]) sent.get("engravePaperColor"), "a paper that is not three numbers");
        PostProcessParams copy = p.copy();
        assertArrayEquals(fresh.engraveInkColor, copy.engraveInkColor, "and a copy is whole again");
        assertArrayEquals(fresh.engravePaperColor, copy.engravePaperColor);
    }

    @Test
    void theFirstStyleIsTheEngravingOfANewScene() throws Exception {
        PostProcessParams fresh = new PostProcessParams(), styled = new PostProcessParams();
        EngravingStyle.values()[0].apply(styled);
        assertTrue(styled.engraveEnabled, "a style switches the engraving on");
        for (Field f : PostProcessParams.class.getFields()) {
            if (f.getName().startsWith("engrave") && f.getType() != boolean.class) same(f.get(fresh), f.get(styled), f.getName());
        }
    }

    @Test
    void eachStyleIsOneOfItsOwnAndKeepsItsColours() throws Exception {
        Set<String> seen = new HashSet<>(), labels = new HashSet<>();
        for (EngravingStyle style : EngravingStyle.values()) {
            PostProcessParams p = new PostProcessParams();
            p.bloomEnabled = !p.bloomEnabled;
            boolean bloom = p.bloomEnabled;
            style.apply(p);
            assertEquals(bloom, p.bloomEnabled, style.label + " leaves the rest of the display alone");
            StringBuilder all = new StringBuilder();
            for (Field f : PostProcessParams.class.getFields()) {
                if (!f.getName().startsWith("engrave")) continue;
                Object v = f.get(p);
                all.append(v instanceof float[] a ? Arrays.toString(a) : String.valueOf(v)).append(' ');
            }
            assertTrue(seen.add(all.toString()), style.label + " differs from the styles before it");
            assertTrue(labels.add(style.label) && !style.label.isBlank(), style.label + " has a name of its own");

            float ink = p.engraveInkColor[0], paper = p.engravePaperColor[0];
            p.engraveInkColor[0] = 9f;
            p.engravePaperColor[0] = 9f;
            assertEquals(ink, style.inkColor()[0], style.label + " keeps its ink");
            assertEquals(paper, style.paperColor()[0], style.label + " keeps its paper");
        }
    }
}
