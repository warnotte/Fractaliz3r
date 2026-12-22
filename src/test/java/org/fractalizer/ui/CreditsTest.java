package org.fractalizer.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** NVIDIA is named on the splash screen and in About when DLSS is there, and only then. */
class CreditsTest {

    @Test
    void nvidiaIsNamedWhenItsLibraryIsThere() {
        assertTrue(Credits.splashLine(true).contains("NVIDIA GeForce RTX\u2122"));
        String about = Credits.about("3.4.0", true);
        assertTrue(about.startsWith("Fractaliz3r 3.4.0\n"));
        assertTrue(about.contains("This software contains source code provided by NVIDIA Corporation."));
    }

    @Test
    void andNotOtherwise() {
        assertNull(Credits.splashLine(false));
        assertFalse(Credits.about(null, false).contains("NVIDIA"));
        assertTrue(Credits.about(null, false).startsWith("Fractaliz3r\n"));
    }
}
