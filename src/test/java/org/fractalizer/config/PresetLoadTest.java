package org.fractalizer.config;

import org.fractalizer.engine.GLSLEngine.PostProcessParams;
import org.fractalizer.fractals.FractalType;
import org.fractalizer.fractals.MandelbulbParams;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.HybridNode;
import org.fractalizer.graph.HybridPresets;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Loading a preset must give the preset, whatever was loaded before it. The bug this
 * guards: a single-type file applied onto a node graph whose root was a hybrid chain
 * found no fractal node to write into and dropped its Julia constant without a word —
 * the thumbnail forge shipped every Julia preset as a picture of the last chain.
 */
class PresetLoadTest {

    @Test
    void aJuliaPresetOnFreshParamsKeepsItsConstant() throws Exception {
        FractalConfig cfg = FractalConfigManager.load(new File("presets/JULIA_BULB_CORAL.frac"));
        NodeGraphParams fresh = cfg.toFreshParams();
        assertEquals(FractalType.MANDELBULB, fresh.getRootFractalType());
        MandelbulbParams mb = assertInstanceOf(MandelbulbParams.class, fresh.getRootFractalParams());
        assertEquals(-0.15f, mb.getJuliaCx(), 1e-6f, "the file's Julia constant is on the fresh scene");
        assertTrue(mb.getJuliaCx() != 0 || mb.getJuliaCy() != 0 || mb.getJuliaCz() != 0, "Julia mode");
    }

    /** The old path, kept as a statement of the failure mode: no fractal node, no values. */
    @Test
    void applyingASingleTypeFileOntoAHybridRootLosesItsFractalParams() throws Exception {
        FractalConfig cfg = FractalConfigManager.load(new File("presets/JULIA_BULB_CORAL.frac"));
        NodeGraphParams polluted = new NodeGraphParams();
        HybridNode chain = new HybridNode();
        HybridPresets.apply(chain, HybridPresets.all().get(3));
        polluted.setGraphRoot(chain);

        cfg.applyTo(polluted);
        assertInstanceOf(HybridNode.class, polluted.getGraphRoot(), "the chain is still the root");
        assertNull(polluted.getRootFractalParams(), "so there is nowhere for the Julia constant to go");

        // and the same file through toFreshParams() is immune to what came before
        assertNotNull(cfg.toFreshParams().getRootFractalParams());
    }

    @Test
    void everyShippedPresetLoadsOntoFreshParamsWithTheRootItDeclares() throws Exception {
        File[] files = new File("presets").listFiles((d, n) -> n.endsWith(".frac"));
        assertNotNull(files);
        Arrays.sort(files);
        assertTrue(files.length >= 10);
        for (File f : files) {
            FractalConfig cfg = FractalConfigManager.load(f);
            NodeGraphParams fresh = cfg.toFreshParams();
            assertNotNull(fresh.getGraphRoot(), f.getName() + " has a graph root");
            FractalType type = cfg.getFractalTypeEnum();
            if (type != FractalType.NODE_GRAPH) {
                assertEquals(type, fresh.getRootFractalType(), f.getName());
                assertNotNull(fresh.getRootFractalParams(), f.getName() + " keeps its fractal params");
            }
            // the camera is the file's, not the type's default
            float[] filePos = cfg.camera.position;
            assertArrayEquals(filePos, fresh.getCamera().getPosition(), 1e-6f, f.getName() + " camera");
        }
    }

    @Test
    void aChainLoadsAsAFreshSceneFramedLikeItsThumbnail() {
        HybridPresets.Preset p = HybridPresets.all().get(5);
        NodeGraphParams fresh = HybridPresets.toFreshParams(p);
        HybridNode root = assertInstanceOf(HybridNode.class, fresh.getGraphRoot());
        assertEquals(p.steps().size(), root.getSteps().size());
        assertArrayEquals(HybridPresets.previewEye(p), fresh.getCamera().getPosition(), 1e-6f);
        assertFalse(fresh.isPathTracingEnabled(), "thumbnails are classic-shaded, so is the load");
        assertNotNull(root.getName(), "nodes are named, for the editor and the animation tracks");
        // Not the monochrome defaults: a chain on coloring mode 0 with the stock gradient
        // renders silver, which is what the first browser shipped.
        assertEquals(10, fresh.getColoringMode(), "a multi-hue coloring mode");
        assertEquals(5, fresh.getCustomGradient().getStops().size(), "the showcase gradient");
        assertEquals(1, fresh.getSkyType(), "space sky with its own nebula tint");
    }

    /**
     * The display (exposure, bloom, grain, grading, engraving) is part of "whatever was loaded before". A file
     * written by a harness carries no display settings, as about half of the shipped presets: a load that only
     * copies the settings a file has leaves such a scene under those of the scene before it. The gallery tool did,
     * and its pictures depended on the order they were rendered in.
     */
    @Test
    void aFileWithoutDisplaySettingsKeepsNothingOfTheSceneBefore() throws Exception {
        FractalConfig file = savedAndLoaded(null);
        assertNull(file.postProcess, "the file under test carries no display settings");

        PostProcessParams live = displayOfTheSceneBefore();
        file.applyPostProcessTo(live);

        PostProcessParams aNewSessionReset = new PostProcessParams();
        aNewSessionReset.reset();
        for (Field f : PostProcessParams.class.getFields()) same(f.get(aNewSessionReset), f.get(live), f.getName());
    }

    @Test
    void aFileWithDisplaySettingsIsShownWithItsOwn() throws Exception {
        PostProcessParams saved = new PostProcessParams();
        saved.exposure = 0.7f; saved.toneMapMode = 2; saved.saturation = 1.42f;
        saved.bloomEnabled = true; saved.bloomIntensity = 0.61f; saved.bloomRadius = 5;
        saved.colorGradingMode = 3; saved.colorGradingIntensity = 0.66f;
        saved.engraveEnabled = true; saved.engraveSpacing = 7.5f; saved.engraveInkColor = new float[]{0.1f, 0.2f, 0.9f};
        FractalConfig file = savedAndLoaded(saved);

        PostProcessParams live = displayOfTheSceneBefore();
        file.applyPostProcessTo(live);

        for (Field f : PostProcessParams.class.getFields()) {
            if (Modifier.isTransient(f.getModifiers())) continue;    // the audio's deltas belong to the session, not to a file
            same(f.get(saved), f.get(live), f.getName());
        }
    }

    /** A scene through a real file, with these display settings or without any. */
    private static FractalConfig savedAndLoaded(PostProcessParams display) throws Exception {
        FractalConfig config = FractalConfig.fromParams(new MandelbulbParams());
        config.postProcess = display;
        File tmp = File.createTempFile("display_", ".frac");
        try {
            FractalConfigManager.save(config, tmp);
            return FractalConfigManager.load(tmp);
        } finally {
            tmp.delete();
        }
    }

    /** Every display setting moved away from a new session's, so that none can pass for a default by chance;
     *  a setting added later is moved too. */
    private static PostProcessParams displayOfTheSceneBefore() throws Exception {
        PostProcessParams p = new PostProcessParams();
        for (Field f : PostProcessParams.class.getFields()) {
            Object v = f.get(p);
            if (v instanceof Boolean b) f.set(p, !b);
            else if (v instanceof Integer i) f.set(p, i + 1);
            else if (v instanceof Float x) f.set(p, x + 0.25f);
            else if (v instanceof float[] a) {
                float[] moved = a.clone();
                for (int k = 0; k < moved.length; k++) moved[k] += 0.25f;
                f.set(p, moved);
            } else fail("a display setting of a kind this test does not move: " + f.getName());
        }
        return p;
    }

    private static void same(Object expected, Object actual, String name) {
        if (expected instanceof float[] e) assertArrayEquals(e, (float[]) actual, name);
        else assertEquals(expected, actual, name);
    }
}
