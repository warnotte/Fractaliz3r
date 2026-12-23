package org.fractalizer.engine;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** A program cut down to what its settings leave of it, and written for WebGL. */
class ShaderReducerTest {

    private static String text(ShaderReducer r) {
        EsslWriter w = new EsslWriter(r, Map.of());
        StringBuilder b = new StringBuilder();
        r.structs.values().forEach(s -> b.append(w.struct(s)));
        r.globals.values().forEach(g -> b.append(w.global(g)));
        r.ordered().forEach(f -> b.append(w.function(f, f.name())));
        return b.toString();
    }

    private static ShaderReducer reducer(String source, Map<String, Object> u) { return new ShaderReducer(source, u, Set.of("o", "p"), Set.of()); }

    private static String reduce(String source, Map<String, Object> u) { return text(reducer(source, u).reduce()); }

    @Test
    void aClosedBranchGoesWithWhatOnlyItUsed() {
        String s = """
                uniform int on; uniform float k; in float p; out float o;
                float costly(float x) { return sin(x) * 3.0; }
                void main() { float v = p * k; if (on == 1) v = costly(v); else v += 1.0; o = v; }
                """;
        String off = reduce(s, Map.of("on", 0, "k", 2f)), on = reduce(s, Map.of("on", 1, "k", 2f));
        assertFalse(off.contains("costly"), off);
        assertFalse(off.contains("if"), off);
        assertTrue(on.contains("costly(v)"), on);
        assertFalse(on.contains("+= 1.0"), on);
    }

    @Test
    void whatIsNeverEvaluatedDoesNotKeepItsCondition() {
        String t = reduce("""
                uniform int glass; in float p; out float o; float seed;
                float next() { seed += 1.0; return fract(seed); }
                void main() { seed = p; o = 0.0; if (glass == 1 && next() < 0.5) o = 1.0; if (glass == 0 || next() < 0.5) o += 2.0; }
                """, Map.of("glass", 0));
        assertFalse(t.contains("next"), t);
        assertTrue(t.contains("o += 2.0"), t);
    }

    /** next() moves the seed: the second value depends on the first call having been made. */
    @Test
    void aCallWithAnEffectIsKept() {
        String t = reduce("""
                in float p; out float o; float seed;
                float next() { seed += 1.0; return fract(seed); }
                void main() { seed = p; float unused = next(); o = next(); }
                """, Map.of());
        assertEquals(3, t.split("next\\(\\)", -1).length - 1, "defined once, called twice: " + t);
    }

    @Test
    void aVariableAssignedOnceIsDeclaredThere() {
        String t = reduce("""
                uniform int kind; in float p; out float o;
                void main() { int k; float e; k = kind; e = p * 2.0; if (k == 2) e = 0.0; o = e; }
                """, Map.of("kind", 1));
        assertFalse(t.contains("if"), t);
        assertFalse(t.contains("float e;"), t);
    }

    @Test
    void nothingIsKeptAfterAReturn() {
        String t = reduce("""
                uniform int m; in float p; out float o;
                float f(float x) { if (m == 0) { float y = x; return y * 2.0; } return cos(x); }
                void main() { o = f(p); }
                """, Map.of("m", 0));
        assertFalse(t.contains("cos"), t);
    }

    @Test
    void twinsBecomeOne() {
        String t = reduce("""
                in float p; out float o;
                struct A { float d; }; struct B { float d; };
                float fa(float x) { A a; a.d = x * 2.0; return a.d; }
                float fb(float x) { B a; a.d = x * 2.0; return a.d; }
                void main() { o = fa(p) + fb(p + 1.0); }
                """, Map.of());
        assertFalse(t.contains("fb"), t);
        assertFalse(t.contains("struct B"), t);
        assertTrue(t.contains("fa(p) + fa(p + 1.0)"), t);
    }

    @Test
    void operationsThatDoNothingGoOnlyWhenAsked() {
        String s = """
                uniform float a; uniform float k; in float p; out float o;
                void main() { float c = cos(a), z = sin(a); o = (c * p - z * p) * k + p; }
                """;
        Map<String, Object> u = Map.of("a", 0f, "k", 1f);
        assertTrue(reduce(s, u).contains("cos(a)"), "readable by default: the setting keeps its name");
        String t = text(reducer(s, u).reduce().inline());
        assertFalse(t.contains("cos"), t);
        assertFalse(t.contains("* 1.0"), t);
    }

    @Test
    void conversionsWebGlAsksForAreWritten() {
        String t = reduce("""
                in float p; out float o;
                void main() { float h = 0.0; for (int i = 0; i < 4; i++) h += i * 2 + p * i; float one = 1; o = h * one + 3; }
                """, Map.of());
        assertTrue(t.contains("float(i)"), t);
        assertTrue(t.contains("3.0"), "an integer added to a float: " + t);
    }

    @Test
    void theConditionsOfThePreprocessorChoose() {
        String t = reduce("""
                #define TWICE(x) ((x) * 2.0)
                #ifdef GPU
                void broken(
                #elif defined(OTHER) || 1
                float f(float x) { return TWICE(x); }
                #endif
                in float p; out float o;
                void main() { o = f(p); }
                """, Map.of());
        assertTrue(t.contains("x * 2.0"), t);
    }
}
