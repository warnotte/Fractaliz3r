package org.fractalizer.fractals;

import org.fractalizer.config.FractalConfig;
import org.fractalizer.test.CameraUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** An atmosphere puts the sun in front of the camera, wherever it looks, and lights the air; its values are
 *  ones the panels can show; clearing the air leaves the sun alone; a scene keeps it through a file. */
class AtmosphereTest {

    private static float ahead(AbstractFractalParams p) {
        float[] f = p.getCamera().getForwardVector();
        return p.getLightX() * f[0] + p.getLightY() * f[1] + p.getLightZ() * f[2];
    }

    private static void look(AbstractFractalParams p, float[] eye, float[] target) {
        float[] q = CameraUtils.lookAt(eye, target);
        p.getCamera().setPosition(eye[0], eye[1], eye[2]);
        p.getCamera().setQuaternion(q[0], q[1], q[2], q[3]);
    }

    @Test
    void theSunIsInFrontOfTheCameraWhereverItLooks() {
        float[][][] views = {
                {{0f, 0f, -3f}, {0f, 0f, 0f}}, {{2f, 1f, 0.5f}, {0f, 0f, 0f}}, {{0.3f, -2f, 0.2f}, {0.1f, 0f, 0f}}};
        for (Atmosphere a : Atmosphere.values()) {
            if (a.clears()) continue;
            float[] first = null;
            for (float[][] view : views) {
                MandelbulbParams p = new MandelbulbParams();
                look(p, view[0], view[1]);
                a.apply(p);
                double len = Math.sqrt(p.getLightX() * p.getLightX() + p.getLightY() * p.getLightY() + p.getLightZ() * p.getLightZ());
                assertEquals(1.0, len, 1e-4, a + ": a direction");
                assertTrue(ahead(p) > 0.4f, a + ": the sun is in front, " + ahead(p));
                assertTrue(ahead(p) < 0.999f, a + ": off the axis, or it is a white disc in the middle");
                float[] now = {p.getLightX(), p.getLightY(), p.getLightZ()};
                if (first == null) first = now;
                else assertTrue(Math.abs(first[0] - now[0]) + Math.abs(first[1] - now[1]) + Math.abs(first[2] - now[2]) > 0.1f,
                        a + ": the sun follows the camera");
            }
        }
    }

    @Test
    void itsValuesAreOnesThePanelsShow() {
        for (Atmosphere a : Atmosphere.values()) {
            assertFalse(a.label.isBlank());
            if (a.clears()) continue;
            MandelbulbParams p = new MandelbulbParams();
            a.apply(p);
            assertTrue(p.isVolumetricFogEnabled(), a + ": the air is lit");
            assertEquals(a.air, p.getFogDensity(), a + ": density");
            assertTrue(a.air > 0f && a.air <= 1f, a + ": within the Fog Density slider");
            assertTrue(a.scattering >= -0.9f && a.scattering <= 0.9f, a + ": within the Scattering slider");
            assertEquals(a.scattering, p.getFogScattering());
            assertEquals(a.strength, p.getLightIntensity());
            assertArrayEquals(a.sunColor(), new float[]{p.getLightR(), p.getLightG(), p.getLightB()});
            assertArrayEquals(a.airColor(), p.getFogColor());
            for (float c : a.sunColor()) assertTrue(c >= 0f && c <= 1f, a + ": a colour");
            for (float c : a.airColor()) assertTrue(c >= 0f && c <= 1f, a + ": a colour");
        }
    }

    /** The light of an atmosphere is in its air: a moving image without it would be another picture, so the fast
     *  preview keeps the air of a scene an atmosphere was given. */
    @Test
    void itsAirStaysWhileTheCameraMoves() {
        assertFalse(new MandelbulbParams().isPreviewFog(), "a scene without an atmosphere: the fast preview as it was");
        for (Atmosphere a : Atmosphere.values()) {
            MandelbulbParams p = new MandelbulbParams();
            if (a.clears()) Atmosphere.SUN_RAYS.apply(p);
            a.apply(p);
            assertEquals(!a.clears(), p.isPreviewFog(), a + ": the air in the fast preview");
        }
    }

    @Test
    void clearingTheAirLeavesTheSunWhereItIs() {
        MandelbulbParams p = new MandelbulbParams();
        Atmosphere.GOLDEN_HOUR.apply(p);
        float x = p.getLightX(), y = p.getLightY(), z = p.getLightZ(), strength = p.getLightIntensity();
        Atmosphere.CLEAR.apply(p);
        assertFalse(p.isVolumetricFogEnabled(), "the air is clear");
        assertEquals(x, p.getLightX()); assertEquals(y, p.getLightY()); assertEquals(z, p.getLightZ());
        assertEquals(strength, p.getLightIntensity());
        assertEquals(1, java.util.Arrays.stream(Atmosphere.values()).filter(Atmosphere::clears).count(), "one way back");
    }

    @Test
    void aSceneKeepsItsAtmosphereThroughAFile() {
        MandelbulbParams p = new MandelbulbParams();
        look(p, new float[]{2f, 1f, 0.5f}, new float[]{0f, 0f, 0f});
        Atmosphere.MOONLIGHT.apply(p);
        AbstractFractalParams back = FractalConfig.fromParams(p).toFreshParams();
        assertEquals(p.getLightX(), back.getLightX(), 1e-6f); assertEquals(p.getLightY(), back.getLightY(), 1e-6f);
        assertEquals(p.getLightZ(), back.getLightZ(), 1e-6f);
        assertEquals(p.getLightIntensity(), back.getLightIntensity());
        assertArrayEquals(new float[]{p.getLightR(), p.getLightG(), p.getLightB()}, new float[]{back.getLightR(), back.getLightG(), back.getLightB()});
        assertTrue(back.isVolumetricFogEnabled());
        assertEquals(p.getFogDensity(), back.getFogDensity()); assertEquals(p.getFogScattering(), back.getFogScattering());
        assertArrayEquals(p.getFogColor(), back.getFogColor());
    }
}
