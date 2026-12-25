package org.fractalizer.render;

import org.fractalizer.config.FractalConfig;
import org.fractalizer.fractals.MandelbulbParams;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** What the moving preview draws of a scene. The fast one drops path tracing and cuts the steps; it drops the air
 *  too unless the scene keeps it (the scenes with the sun's rays do: without their air they are another picture).
 *  The full render gets the scene as it is. */
class SceneSnapshotTest {

    private static SceneSnapshot scene(boolean fast, boolean keepsAir, int air, List<String> fallbacks) {
        Map<String, Object> u = new HashMap<>();
        u.put("pathTracingEnabled", 1);
        u.put("volumetricFogEnabled", air);
        u.put("fogSteps", 32);
        u.put("maxRaySteps", 400);
        u.put("shadowSteps", 64);
        return new SceneSnapshot("nodegraph", "source", "", u, 0.5f, null, null, 1920, 1080, 0.5f, fast, keepsAir,
                1, 64, 0, fallbacks);
    }

    @Test
    void theFastPreviewLeavesTheAirOutOfASceneThatDoesNotKeepIt() {
        Map<String, Object> u = scene(true, false, 1, null).uniformsFor(540, true);
        assertEquals(0, u.get("volumetricFogEnabled"), "no air");
        assertEquals(0, u.get("pathTracingEnabled"), "classic shading");
    }

    @Test
    void aSceneThatKeepsItsAirHasItInTheFastPreview() {
        Map<String, Object> u = scene(true, true, 1, null).uniformsFor(540, true);
        assertEquals(1, u.get("volumetricFogEnabled"), "the air stays");
        assertEquals(32, u.get("fogSteps"), "as the scene has it");
        assertEquals(0, u.get("pathTracingEnabled"), "still classic shading");
        assertEquals(200, u.get("maxRaySteps"), "still the fast preview's steps");
    }

    @Test
    void keepingTheAirGivesNoneToASceneWithoutIt() {
        assertEquals(0, scene(true, true, 0, null).uniformsFor(540, true).get("volumetricFogEnabled"));
    }

    @Test
    void theFullRenderAndThePathTracedPreviewAreTheSceneAsItIs() {
        for (boolean keeps : new boolean[]{false, true}) {
            Map<String, Object> full = scene(true, keeps, 1, null).uniformsFor(1080, false);
            assertEquals(1, full.get("volumetricFogEnabled"));
            assertEquals(1, full.get("pathTracingEnabled"));
            assertEquals(400, full.get("maxRaySteps"));
            Map<String, Object> traced = scene(false, keeps, 1, null).uniformsFor(540, true);
            assertEquals(1, traced.get("volumetricFogEnabled"));
            assertEquals(1, traced.get("pathTracingEnabled"));
        }
    }

    @Test
    void theSettingFollowsTheSceneToItsNextProgram() {
        assertTrue(scene(true, true, 1, List.of("another program")).next().previewFog());
        assertFalse(scene(true, false, 1, List.of("another program")).next().previewFog());
    }

    @Test
    void aNewSceneAndAFileFromBeforeTheSettingLeaveTheAirOutAsBefore() {
        assertFalse(new MandelbulbParams().isPreviewFog(), "a new scene");
        assertFalse(new FractalConfig.RenderingConfig().previewFog, "a file that does not say");
    }
}
