package org.fractalizer.render;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** When DLSS's history may go on, and at what size its sample is drawn. No GPU. */
class ReconstructionTest {

    private static Map<String, Object> view(double x) {
        Map<String, Object> u = new HashMap<>();
        u.put("renderMode", 0);
        u.put("projectionMode", 0);
        u.put("deepPrecision", 0);
        u.put("camPos", new float[]{(float) x, 0, 0});
        u.put("camPosD", new double[]{x, 0, 0});
        u.put("camQuat", new float[]{0, 0, 0, 1});
        u.put("tanHalfFov", 0.5f);
        u.put("roughness", 0.3f);
        u.put("extraLightAttachToCamera", 0);
        u.put("dofEnabled", 1);
        return u;
    }
    private static SceneSnapshot scene(Map<String, Object> u, float[] lights) {
        return new SceneSnapshot("nodegraph", "source", "", u, 0.5f, null, lights, 1920, 1080, 0.5f, true, false, 1, 64, 0, List.of());
    }

    @Test
    void movingTheCameraKeepsTheHistoryAndASliderDoesNot() {
        SceneSnapshot a = scene(view(0), null);
        assertTrue(Reconstruction.sameScene(a, scene(view(1), null)));
        Map<String, Object> slider = view(1);
        slider.put("roughness", 0.4f);
        assertFalse(Reconstruction.sameScene(a, scene(slider, null)));
        assertFalse(Reconstruction.sameScene(null, a));
    }

    @Test
    void lightsThatMoveStartAgainUnlessTheCameraCarriesThem() {
        float[] here = {1, 2}, there = {1, 3};
        assertFalse(Reconstruction.sameScene(scene(view(0), here), scene(view(0), there)));
        Map<String, Object> u = view(0), v = view(1);
        u.put("extraLightAttachToCamera", 1);
        v.put("extraLightAttachToCamera", 1);
        assertTrue(Reconstruction.sameScene(scene(u, here), scene(v, there)));
    }

    @Test
    void thePanoramaAndTheDebugViewsKeepTheOrdinaryPreview() {
        assertTrue(Reconstruction.takes(scene(view(0), null)));
        for (String name : List.of("projectionMode", "renderMode")) {
            Map<String, Object> u = view(0);
            u.put(name, 1);
            assertFalse(Reconstruction.takes(scene(u, null)), name);
        }
    }

    @Test
    void theSampleIsDrawnAsLargeAsItsCostAllows() {
        double pixels = 1920 * 1080;
        assertEquals(0, Reconstruction.chooseScale(0, 1920, 1080, 2), "unknown: the smallest");
        assertEquals(2, Reconstruction.chooseScale(5e6 / pixels, 1920, 1080, 0));
        assertEquals(1, Reconstruction.chooseScale(80e6 / pixels, 1920, 1080, 0));
        assertEquals(0, Reconstruction.chooseScale(300e6 / pixels, 1920, 1080, 1));
        assertEquals(-1, Reconstruction.chooseScale(5000e6 / pixels, 1920, 1080, 0), "too heavy to move in");
        // between the two thresholds a size is kept, whichever it is: it does not flicker
        assertEquals(1, Reconstruction.chooseScale(130e6 / pixels, 1920, 1080, 1));
        assertEquals(0, Reconstruction.chooseScale(130e6 / pixels, 1920, 1080, 0));
    }

    @Test
    void theSampleHasNoDepthOfFieldAndCountsNothingPerPixel() {
        Map<String, Object> u = Reconstruction.uniforms(scene(view(0), null), 960, 540);
        assertEquals(0, u.get("dofEnabled"));
        assertEquals(0, u.get("adaptiveSampling"));
        assertArrayEquals(new float[]{960, 540}, (float[]) u.get("fullResolution"));
    }

    @Test
    void raysStopWithinAPixelOfTheImageShownNotOfTheSmallOne() {
        SceneSnapshot s = scene(view(0), null);
        assertEquals(s.uniformsFor(1080, false).get("pixelRadius"), Reconstruction.uniforms(s, 640, 360).get("pixelRadius"));
    }

    @Test
    void theLensComesAfterAndTouchingItKeepsTheHistory() {
        Map<String, Object> u = view(0), v = view(0);
        u.put("aperture", 0f);
        assertFalse(Reconstruction.lens(scene(u, null)), "a closed lens blurs nothing");
        for (String n : org.fractalizer.engine.GLSLEngine.LENS_UNIFORMS) v.put(n, 0.2f);
        assertTrue(Reconstruction.lens(scene(v, null)));
        assertTrue(Reconstruction.sameScene(scene(u, null), scene(v, null)));
        v.put("dofEnabled", 0);
        assertFalse(Reconstruction.lens(scene(v, null)));
    }
}
