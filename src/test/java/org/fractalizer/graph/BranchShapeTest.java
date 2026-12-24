package org.fractalizer.graph;

import org.fractalizer.graph.HybridNode.Step;
import org.fractalizer.graph.HybridNode.StepType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The numbers the Branches step hands to its shader. */
class BranchShapeTest {

    private static Step step(int count, float size, float spacing, float lean, float twist, float curl) {
        Step s = new Step(StepType.BRANCHES);
        s.setCount(count); s.setScale(size); s.setFoldLimit(spacing);
        s.setRotZ(lean); s.setRotY(twist); s.setRotX(curl);
        return s;
    }

    @Test
    void withoutCurlTheStemIsStraightUp() {
        BranchShape b = new BranchShape(step(6, 0.4f, 0.78f, 75f, 30f, 0f));
        assertArrayEquals(new float[]{0f, 1f, 0f}, new float[]{b.stem[0], b.stem[1], b.stem[2]}, 1e-6f);
        assertEquals(0f, b.side[3], "a twist alone does not curl the stem");
        assertEquals(Math.toRadians(30), b.turn[3], 1e-6);
        assertEquals(0f, b.bend[1], 0.12f, "a straight shape has a straight hull");
    }

    @Test
    void aCurlWindsTheStemAboutX() {
        BranchShape b = new BranchShape(step(2, 0.3f, 0.94f, 90f, 0f, 17f));
        assertEquals(1f, b.side[3]);
        assertArrayEquals(new float[]{1f, 0f, 0f}, new float[]{b.turn[0], b.turn[1], b.turn[2]}, 1e-6f);
        assertEquals(Math.toRadians(17), b.turn[3], 1e-6);
        assertEquals(1.0, Math.hypot(b.stem[1], b.stem[2]), 1e-6);
        assertEquals(0f, b.stem[0], 1e-6f, "the stem stays in its plane");
    }

    @Test
    void aFrondIsFlatAndAFirIsRound() {
        BranchShape frond = new BranchShape(step(2, 0.42f, 0.84f, 62f, 0f, 9f)), fir = new BranchShape(step(6, 0.4f, 0.78f, 75f, 30f, 0f));
        assertTrue(frond.hull[2] < 0.6f * frond.hull[0], "a frond's hull is thin");
        assertEquals(1.0, fir.hull[2] / fir.hull[0], 0.15, "a fir's hull is round");
        assertTrue(fir.hull[1] < 0.1f, "and ends in a point");
    }

    @Test
    void everyValueIsFiniteAtTheEndsOfTheSliders() {
        for (int count : new int[]{1, 2, 3, 24}) for (float size : new float[]{0.05f, 0.9f}) for (float spacing : new float[]{0.3f, 0.96f})
            for (float lean : new float[]{0f, 170f}) for (float twist : new float[]{-180f, 0f, 180f}) for (float curl : new float[]{-90f, 0f, 90f}) {
                BranchShape b = new BranchShape(step(count, size, spacing, lean, twist, curl));
                for (String name : new String[]{"turn", "stem", "side", "limb", "whorl", "hull", "bend"}) {
                    for (float v : b.value(name)) assertTrue(Float.isFinite(v), name + " at " + count + " " + size + " " + spacing + " " + lean + " " + twist + " " + curl);
                }
                for (float v : b.hull) assertTrue(v > 0, "the hull has a width everywhere");
            }
    }

    @Test
    void theSameShapeIsWorkedOutTheSameWayTwice() {
        Step s = step(5, 0.42f, 0.72f, 60f, 36f, 0f);
        assertArrayEquals(new BranchShape(s).hull, new BranchShape(s).hull);
    }
}
