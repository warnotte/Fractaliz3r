package org.fractalizer.fractals;

import org.fractalizer.engine.Camera;

/**
 * Ready-made atmospheres. One sets, at once, the sun where the camera sees its light come through the
 * scene (in front of it, off to a side and above), its colour and strength, and the air that shows its
 * rays (the volumetric fog); the sliders stay free afterwards. The sun is placed from the camera as it
 * stands when the button is pressed, so the same button gives another light from another view. The scene
 * then keeps its air in the fast preview: the light of an atmosphere is in its air, and an image that
 * lost it while the camera moves would be another picture.
 *
 * <p>It is a light for a camera inside a structure with openings, which keeps most of the air in the
 * shade: around an object under an open sky the air is lit everywhere and the picture is a veil
 * (docs/RENDERING.md, Sun rays). Air densities stay within the panel's slider; the sun's strength is
 * that of the shipped scenes with rays, above what the Lighting panel's slider shows.
 */
public enum Atmosphere {
    //                             sun, from the camera     its colour            strength  air   forward  the air's colour
    SUN_RAYS("Sun rays",           0.585f, 0.60f, 1.00f,   1.00f, 0.86f, 0.62f,   7.0f,   0.30f, 0.80f,   1.00f, 0.93f, 0.80f),
    LIGHT_AIR("Light air",         0.585f, 0.60f, 1.00f,   1.00f, 0.86f, 0.62f,   7.0f,   0.12f, 0.80f,   1.00f, 0.93f, 0.80f),
    GOLDEN_HOUR("Golden hour",     0.650f, 0.28f, 1.00f,   1.00f, 0.68f, 0.36f,   7.0f,   0.22f, 0.80f,   1.00f, 0.82f, 0.58f),
    SUNSET("Sunset",              -0.450f, 0.14f, 1.00f,   1.00f, 0.42f, 0.22f,   7.0f,   0.25f, 0.80f,   1.00f, 0.62f, 0.46f),
    MOONLIGHT("Moonlight",        -0.550f, 0.45f, 1.00f,   0.55f, 0.70f, 1.00f,   5.0f,   0.25f, 0.80f,   0.70f, 0.82f, 1.00f),
    UNDERWATER("Underwater",       0.150f, 1.00f, 0.55f,   0.50f, 0.90f, 1.00f,   6.0f,   0.40f, 0.60f,   0.30f, 0.74f, 0.86f),
    /** The way back: the air is cleared, the sun stays where it is. */
    CLEAR("Clear air",             0f, 0f, 0f,             0f, 0f, 0f,            0f,     0f,    0f,      0f, 0f, 0f);

    /** The name on the atmosphere's button. */
    public final String label;
    /** Where the sun is, along the camera's right, up and forward axes. */
    public final float right, up, forward;
    public final float strength, air, scattering;
    private final float[] sunColor, airColor;

    Atmosphere(String label, float right, float up, float forward, float sunR, float sunG, float sunB,
               float strength, float air, float scattering, float airR, float airG, float airB) {
        this.label = label;
        this.right = right; this.up = up; this.forward = forward;
        this.strength = strength; this.air = air; this.scattering = scattering;
        this.sunColor = new float[]{sunR, sunG, sunB};
        this.airColor = new float[]{airR, airG, airB};
    }

    public float[] sunColor() { return sunColor.clone(); }
    public float[] airColor() { return airColor.clone(); }

    /** Whether this one only clears the air. */
    public boolean clears() { return air <= 0f; }

    /** The direction of the sun for a camera: this atmosphere's offsets along its axes, of length 1. */
    public float[] sunDirection(Camera camera) {
        float[] r = camera.getRightVector(), u = camera.getUpVector(), f = camera.getForwardVector();
        float x = r[0] * right + u[0] * up + f[0] * forward;
        float y = r[1] * right + u[1] * up + f[1] * forward;
        float z = r[2] * right + u[2] * up + f[2] * forward;
        float len = (float) Math.sqrt(x * x + y * y + z * z);
        return len < 1e-6f ? f.clone() : new float[]{x / len, y / len, z / len};
    }

    /** Sets the scene's sun and air to this atmosphere, from where its camera stands; nothing else changes. */
    public void apply(AbstractFractalParams p) {
        if (clears()) {
            p.setVolumetricFogEnabled(false);
            p.setPreviewFog(false);
            return;
        }
        float[] d = sunDirection(p.getCamera());
        p.setLightDirection(d[0], d[1], d[2]);
        p.setLightColor(sunColor[0], sunColor[1], sunColor[2]);
        p.setLightIntensity(strength);
        p.setVolumetricFogEnabled(true);
        p.setPreviewFog(true);
        p.setFogDensity(air);
        p.setFogScattering(scattering);
        p.setFogColor(airColor[0], airColor[1], airColor[2]);
    }
}
