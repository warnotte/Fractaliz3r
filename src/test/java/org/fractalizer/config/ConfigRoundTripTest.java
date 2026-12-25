package org.fractalizer.config;

import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.fractals.MandelbulbParams;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every setting a .frac is supposed to carry, written and read back.
 *
 * Two settings had silently failed to persist (coloringMode, the whole post-processing
 * chain): the value lived somewhere the serializer never looked, so choosing it in the UI
 * and saving the scene lost it with no warning. Nothing in the source makes that visible,
 * the field is simply absent from the file, so it is checked here rather than by reading.
 * No GPU is involved: this is purely about what reaches the JSON and comes back.
 */
class ConfigRoundTripTest {

    static MandelbulbParams written;
    static String envMapReloaded;
    static MandelbulbParams reloaded;
    static GLSLEngine.PostProcessParams ppWritten;
    static GLSLEngine.PostProcessParams ppReloaded;

    @BeforeAll
    static void saveAndReload() throws Exception {
        written = new MandelbulbParams();
        // Deliberately non-default everywhere, so a value that fails to round-trip cannot
        // be mistaken for one that happened to match the default.
        written.setRimIntensity(0.037f);
        written.setColoringMode(10);
        written.setTrapMode(3);
        written.setDetailLOD(2.5f);
        written.setDetailLODMax(19);
        written.setDeepPrecision(true);
        written.setOceanClarity(0.37f);
        // A deep-zoom camera: the float copy of this position is 1e-7 off.
        written.getCamera().setPosition(1.000000012345678, -0.5000000098765432, 0.25000000123);
        written.setPreviewScale(0.31f);
        written.setPreviewFastShading(false);
        written.setPreviewFog(true);
        written.setNebulaColor(0.11f, 0.22f, 0.33f);
        written.setNebulaTint(0.77f);
        written.setJuliaCx(0.41f);
        written.setJuliaCy(-0.19f);
        written.setJuliaCz(0.28f);
        written.setMaterialType(2);
        written.setIor(1.62f);
        written.setDispersionEnabled(true);
        written.setDispersion(0.017f);
        written.setGlassHaze(0.35f);
        written.setFogHalo(true);
        written.setExtraLightType(org.fractalizer.fractals.AbstractFractalParams.EXTRA_LIGHT_BEAM);
        written.setExtraLightAttachToCamera(false);
        written.setCausticsEnabled(true);
        written.setCausticPhotons(256);
        written.setCausticRadius(4.5f);
        written.setCausticCenter(0.5f, -0.25f, 1.5f);

        FractalConfig config = FractalConfig.fromParams(written);

        ppWritten = new GLSLEngine.PostProcessParams();
        ppWritten.toneMapMode = 2;
        ppWritten.exposure = 1.37f;
        ppWritten.saturation = 1.42f;
        ppWritten.bloomEnabled = true;
        ppWritten.bloomIntensity = 0.61f;
        ppWritten.bloomThreshold = 0.83f;
        ppWritten.bloomRadius = 5;
        ppWritten.vignetteEnabled = true;
        ppWritten.vignetteIntensity = 0.29f;
        ppWritten.filmGrainEnabled = true;
        ppWritten.sharpenEnabled = true;
        ppWritten.sharpenIntensity = 0.23f;
        ppWritten.engraveEnabled = true;
        ppWritten.engraveSpacing = 7.5f; ppWritten.engraveInk = 1.3f; ppWritten.engraveContrast = 0.9f; ppWritten.engraveOutline = 0.4f;
        ppWritten.engraveRelief = 1.2f; ppWritten.engraveTint = 0.6f; ppWritten.engraveSky = 0.3f;
        ppWritten.engraveInkColor = new float[]{0.1f, 0.25f, 0.4f}; ppWritten.engravePaperColor = new float[]{0.9f, 0.8f, 0.7f};
        ppWritten.colorGradingMode = 4;
        ppWritten.colorGradingIntensity = 0.66f;
        ppWritten.audioDeltaExposure = 999f;   // transient: must NOT reach the file
        config.postProcess = ppWritten;
        config.effects.envMap = "studio_small_08_1k.hdr";

        File tmp = File.createTempFile("roundtrip_", ".frac");
        try {
            FractalConfigManager.save(config, tmp);
            FractalConfig back = FractalConfigManager.load(tmp);
            reloaded = new MandelbulbParams();
            back.applyTo(reloaded);
            ppReloaded = back.postProcess;
            envMapReloaded = back.effects.envMap;
        } finally {
            tmp.delete();
        }
    }

    @Test
    void renderingSettingsSurvive() {
        assertEquals(written.getRimIntensity(), reloaded.getRimIntensity(), "rimIntensity");
        assertEquals(written.getColoringMode(), reloaded.getColoringMode(), "coloringMode");
        assertEquals(written.getTrapMode(), reloaded.getTrapMode(), "trapMode");
        assertEquals(written.getDetailLOD(), reloaded.getDetailLOD(), "detailLOD");
        assertEquals(written.getDetailLODMax(), reloaded.getDetailLODMax(), "detailLODMax");
        assertTrue(reloaded.isDeepPrecision(), "deepPrecision");
        assertEquals(0.37f, reloaded.getOceanClarity(), 1e-6f, "oceanClarity");
        assertEquals(written.getPreviewScale(), reloaded.getPreviewScale(), "previewScale");
        assertEquals(written.isPreviewFastShading(), reloaded.isPreviewFastShading(), "previewFastShading");
        assertTrue(reloaded.isPreviewFog(), "previewFog");
        assertEquals(written.getMaterialType(), reloaded.getMaterialType(), "materialType");
        assertEquals(written.getIor(), reloaded.getIor(), "ior");
        assertEquals(written.isDispersionEnabled(), reloaded.isDispersionEnabled(), "dispersionEnabled");
        assertEquals(written.getDispersion(), reloaded.getDispersion(), "dispersion");
        assertEquals(written.getGlassHaze(), reloaded.getGlassHaze(), "glassHaze");
        assertEquals(written.isFogHalo(), reloaded.isFogHalo(), "fogHalo");
        assertEquals(written.getExtraLightType(), reloaded.getExtraLightType(), "extraLightType");
        assertEquals(written.isExtraLightAttachToCamera(), reloaded.isExtraLightAttachToCamera(), "extraLightAttachToCamera");
        assertEquals(written.isCausticsEnabled(), reloaded.isCausticsEnabled(), "causticsEnabled");
        assertEquals(written.getCausticPhotons(), reloaded.getCausticPhotons(), "causticPhotons");
        assertEquals(written.getCausticRadius(), reloaded.getCausticRadius(), "causticRadius");
        assertArrayEquals(written.getCausticCenter(), reloaded.getCausticCenter(), "causticCenter");
    }

    @Test
    void cameraPositionSurvivesAtDoublePrecision() {
        assertArrayEquals(written.getCamera().getPositionD(), reloaded.getCamera().getPositionD(), 0.0,
                "camera position at double precision");
    }

    /** A tool that moves `position` in a loaded file without knowing `positionD` (SceneBuilder
     *  writes it directly) must be obeyed: the stale double copy no longer rounds to it. */
    @Test
    void editedFloatPositionWinsOverAStaleDoubleCopy() {
        FractalConfig config = FractalConfig.fromParams(written);
        config.camera.position = new float[]{0.5f, 0.25f, -4f};
        MandelbulbParams p = new MandelbulbParams();
        config.applyTo(p);
        assertArrayEquals(new double[]{0.5, 0.25, -4.0}, p.getCamera().getPositionD(), 0.0);
    }

    /** A file written before positionD existed loads its float position as it always did. */
    @Test
    void fileWithoutDoublePositionLoadsTheFloatOne() {
        FractalConfig config = FractalConfig.fromParams(written);
        config.camera.positionD = null;
        MandelbulbParams p = new MandelbulbParams();
        config.applyTo(p);
        assertArrayEquals(written.getCamera().getPosition(), p.getCamera().getPosition(), 0f);
    }

    @Test
    void environmentAndJuliaSettingsSurvive() {
        assertEquals(written.getNebulaTint(), reloaded.getNebulaTint(), "nebulaTint");
        assertArrayEquals(written.getNebulaColor(), reloaded.getNebulaColor(), "nebulaColor");
        assertEquals(written.getJuliaCx(), reloaded.getJuliaCx(), "juliaCx");
        assertEquals(written.getJuliaCy(), reloaded.getJuliaCy(), "juliaCy");
        assertEquals(written.getJuliaCz(), reloaded.getJuliaCz(), "juliaCz");
    }

    @Test
    void environmentMapNameSurvives() {
        assertEquals("studio_small_08_1k.hdr", envMapReloaded, "effects.envMap");
    }

    @Test
    void postProcessingChainSurvives() {
        assertNotNull(ppReloaded, "the post-processing chain is absent from the file");
        assertEquals(ppWritten.toneMapMode, ppReloaded.toneMapMode, "toneMapMode");
        assertEquals(ppWritten.exposure, ppReloaded.exposure, "exposure");
        assertEquals(ppWritten.saturation, ppReloaded.saturation, "saturation");
        assertEquals(ppWritten.bloomEnabled, ppReloaded.bloomEnabled, "bloomEnabled");
        assertEquals(ppWritten.bloomIntensity, ppReloaded.bloomIntensity, "bloomIntensity");
        assertEquals(ppWritten.bloomThreshold, ppReloaded.bloomThreshold, "bloomThreshold");
        assertEquals(ppWritten.bloomRadius, ppReloaded.bloomRadius, "bloomRadius");
        assertEquals(ppWritten.vignetteEnabled, ppReloaded.vignetteEnabled, "vignetteEnabled");
        assertEquals(ppWritten.vignetteIntensity, ppReloaded.vignetteIntensity, "vignetteIntensity");
        assertEquals(ppWritten.filmGrainEnabled, ppReloaded.filmGrainEnabled, "filmGrainEnabled");
        assertEquals(ppWritten.sharpenEnabled, ppReloaded.sharpenEnabled, "sharpenEnabled");
        assertEquals(ppWritten.sharpenIntensity, ppReloaded.sharpenIntensity, "sharpenIntensity");
        assertEquals(ppWritten.engraveEnabled, ppReloaded.engraveEnabled, "engraveEnabled");
        assertEquals(ppWritten.engraveSpacing, ppReloaded.engraveSpacing, "engraveSpacing");
        assertEquals(ppWritten.engraveInk, ppReloaded.engraveInk, "engraveInk");
        assertEquals(ppWritten.engraveContrast, ppReloaded.engraveContrast, "engraveContrast");
        assertEquals(ppWritten.engraveOutline, ppReloaded.engraveOutline, "engraveOutline");
        assertEquals(ppWritten.engraveRelief, ppReloaded.engraveRelief, "engraveRelief");
        assertEquals(ppWritten.engraveTint, ppReloaded.engraveTint, "engraveTint");
        assertEquals(ppWritten.engraveSky, ppReloaded.engraveSky, "engraveSky");
        assertArrayEquals(ppWritten.engraveInkColor, ppReloaded.engraveInkColor, "engraveInkColor");
        assertArrayEquals(ppWritten.engravePaperColor, ppReloaded.engravePaperColor, "engravePaperColor");
        assertEquals(ppWritten.colorGradingMode, ppReloaded.colorGradingMode, "colorGradingMode");
        assertEquals(ppWritten.colorGradingIntensity, ppReloaded.colorGradingIntensity, "colorGradingIntensity");
    }

    @Test
    void liveAudioStateDoesNotReachTheFile() {
        assertNotNull(ppReloaded);
        // Session state, not scene content: it must come back at the default.
        assertEquals(0f, ppReloaded.audioDeltaExposure, "audioDeltaExposure");
    }

    /**
     * A new scene starts with the weak rim light of the shipped chains: at 0.15 its classic
     * image, the one shown while the camera moves, was whiter than the still one it turned into.
     * A file saved before the slider existed carries no value and was drawn with 0.15: it must
     * still load so.
     */
    @Test
    void newSceneHasAWeakRimAndAFileWithoutOneKeepsTheOld() {
        assertEquals(0.03f, new MandelbulbParams().getRimIntensity(), "a new scene");
        String json = FractalConfigManager.toJson(FractalConfig.fromParams(written));
        String old = json.replaceAll("\\s*\"rimIntensity\": [^,}\\n]*,?", "");
        assertNotEquals(json, old, "the value was in the file to take out");
        MandelbulbParams p = new MandelbulbParams();
        FractalConfigManager.fromJson(old).applyTo(p);
        assertEquals(0.15f, p.getRimIntensity(), "a file without the value");
    }

    @Test
    void jsonFormIsStableAcrossOneMoreCycle() throws Exception {
        FractalConfig config = FractalConfig.fromParams(written);
        String json1 = FractalConfigManager.toJson(config);
        FractalConfig again = FractalConfigManager.fromJson(json1);
        MandelbulbParams p2 = new MandelbulbParams();
        again.applyTo(p2);
        String json2 = FractalConfigManager.toJson(FractalConfig.fromParams(p2));
        // The save timestamp is the one field that legitimately differs between two saves.
        json1 = json1.replaceAll("\"timestamp\": \"[^\"]*\"", "\"timestamp\": \"-\"");
        json2 = json2.replaceAll("\"timestamp\": \"[^\"]*\"", "\"timestamp\": \"-\"");
        if (!json1.equals(json2)) {
            // Leave both forms on disk so the drifting key can be read off a diff.
            java.nio.file.Path dir = java.nio.file.Path.of("target", "roundtrip");
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.writeString(dir.resolve("first_save.json"), json1);
            java.nio.file.Files.writeString(dir.resolve("second_save.json"), json2);
            fail("a second save of a reloaded scene is not byte-identical; see target/roundtrip/");
        }
    }
}
