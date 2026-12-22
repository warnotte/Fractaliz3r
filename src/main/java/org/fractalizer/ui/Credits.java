package org.fractalizer.ui;

import org.fractalizer.engine.RayReconstruction;

/** What the splash screen and Help > About say. NVIDIA's licence asks for its name in both
 *  places when DLSS comes with the application, and for no claim that NVIDIA endorses it. */
public final class Credits {

    private Credits() {}

    /** One line for the splash screen; null without the DLSS files. */
    static String splashLine() { return splashLine(RayReconstruction.installed()); }
    static String splashLine(boolean dlss) {
        return dlss ? "DLSS Ray Reconstruction by NVIDIA, for NVIDIA GeForce RTX\u2122" : null;
    }

    public static String about() { return about(System.getProperty("jpackage.app-version"), RayReconstruction.installed()); }
    static String about(String version, boolean dlss) {
        String text = "Fractaliz3r" + (version == null ? "" : " " + version) + """

                Real-time cinematic 3D fractal renderer
                Copyright \u00a9 2025-2026 Renaud Warnotte
                PolyForm Noncommercial License 1.0.0
                github.com/warnotte/Fractaliz3r""";
        return !dlss ? text : text + """


                DLSS Ray Reconstruction is provided by NVIDIA Corporation, for
                NVIDIA GeForce RTX\u2122 GPUs, under NVIDIA's own licence (the dlss folder).
                This software contains source code provided by NVIDIA Corporation.
                NVIDIA, GeForce RTX and NVIDIA RTX are trademarks of NVIDIA Corporation,
                which neither sponsors nor endorses Fractaliz3r.""";
    }
}
