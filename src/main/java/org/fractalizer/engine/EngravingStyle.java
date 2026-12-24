package org.fractalizer.engine;

import org.fractalizer.engine.GLSLEngine.PostProcessParams;

/**
 * Ready-made engravings. A style sets every setting of the engraving at once, its ink and its paper
 * included, and switches it on; the sliders stay free afterwards. The first one is the engraving of a
 * new scene. An ink lighter than its paper draws the lights instead of the shadows (postprocess.glsl).
 * Values stay within the panel's sliders and their precision, so the panel shows a style as it is.
 */
public enum EngravingStyle {
    //                               spacing ink  contrast outline relief wash  background  ink colour             paper
    COPPERPLATE("Copperplate",        5.0f, 1.00f, 0.80f, 0.70f, 0.30f, 0.00f, 0.00f, 0.160f, 0.110f, 0.080f, 0.955f, 0.925f, 0.845f),
    HAND_COLOURED("Hand-coloured",    5.0f, 0.90f, 0.80f, 0.70f, 0.30f, 0.80f, 0.00f, 0.160f, 0.110f, 0.080f, 0.960f, 0.930f, 0.840f),
    BANKNOTE("Banknote",              3.2f, 1.00f, 1.00f, 0.50f, 0.90f, 0.00f, 0.35f, 0.060f, 0.240f, 0.170f, 0.930f, 0.950f, 0.870f),
    SANGUINE("Sanguine",              6.0f, 1.00f, 0.60f, 0.45f, 0.30f, 0.00f, 0.00f, 0.560f, 0.170f, 0.100f, 0.950f, 0.890f, 0.780f),
    WOODCUT("Woodcut",               11.0f, 1.50f, 1.30f, 1.00f, 0.70f, 0.00f, 0.00f, 0.050f, 0.040f, 0.040f, 0.930f, 0.890f, 0.800f),
    PENCIL("Pencil",                  4.0f, 0.90f, 1.00f, 0.50f, 0.00f, 0.00f, 0.00f, 0.220f, 0.220f, 0.250f, 0.975f, 0.975f, 0.965f),
    BLUEPRINT("Blueprint",            6.0f, 0.90f, 1.00f, 1.00f, 0.20f, 0.00f, 0.00f, 0.860f, 0.930f, 1.000f, 0.070f, 0.210f, 0.460f),
    SCRATCHBOARD("Scratchboard",      4.5f, 1.00f, 1.00f, 0.60f, 0.30f, 0.00f, 0.00f, 0.970f, 0.960f, 0.920f, 0.035f, 0.035f, 0.040f),
    NEON("Neon",                      5.0f, 1.10f, 1.00f, 0.80f, 0.30f, 1.00f, 0.00f, 1.000f, 1.000f, 1.000f, 0.020f, 0.020f, 0.035f);

    /** The name on the style's button. */
    public final String label;
    public final float spacing, ink, contrast, outline, relief, tint, sky;
    private final float[] inkColor, paperColor;

    EngravingStyle(String label, float spacing, float ink, float contrast, float outline, float relief, float tint, float sky,
                   float inkR, float inkG, float inkB, float paperR, float paperG, float paperB) {
        this.label = label;
        this.spacing = spacing; this.ink = ink; this.contrast = contrast; this.outline = outline;
        this.relief = relief; this.tint = tint; this.sky = sky;
        this.inkColor = new float[]{inkR, inkG, inkB};
        this.paperColor = new float[]{paperR, paperG, paperB};
    }

    public float[] inkColor() { return inkColor.clone(); }
    public float[] paperColor() { return paperColor.clone(); }

    /** Switches the engraving on with this style's settings; nothing else of the display changes. */
    public void apply(PostProcessParams p) {
        p.engraveEnabled = true;
        p.engraveSpacing = spacing; p.engraveInk = ink; p.engraveContrast = contrast; p.engraveOutline = outline;
        p.engraveRelief = relief; p.engraveTint = tint; p.engraveSky = sky;
        p.engraveInkColor = inkColor();
        p.engravePaperColor = paperColor();
    }
}
