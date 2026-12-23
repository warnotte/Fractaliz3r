package org.fractalizer.ui.components;

import org.fractalizer.render.ViewportEvent.Dlss;
import org.fractalizer.render.ViewportEvent.Frame;
import org.fractalizer.render.ViewportEvent.Precision;
import org.fractalizer.render.ViewportEvent.Status;
import org.fractalizer.ui.components.StatusBar.Tone;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The bar tells what was done, not what was asked for. */
class StatusBarTest {

    private static Frame frame(boolean traced, Dlss dlss, String note, Precision p) {
        return new Frame(640, 360, 1920, 1080, traced, true, dlss, note, p);
    }

    @Test
    void aFeatureHeldBackSaysWhy() {
        var c = StatusBar.dlssChip(frame(false, Dlss.PAUSED, "view too heavy", Precision.DEEP), true, null);
        assertEquals("DLSS paused: view too heavy", c.text());
        assertEquals(Tone.WARN, c.tone());
        assertEquals(Tone.WARN, StatusBar.lightChip(frame(false, Dlss.PAUSED, "", Precision.FLOAT)).tone());
        assertEquals(Tone.ERROR, StatusBar.deepChip(frame(false, Dlss.OFF, null, Precision.DEEP_UNAVAILABLE)).tone());
    }

    @Test
    void whatWorksIsGreenAndWhatIsOffGrey() {
        Frame f = frame(true, Dlss.ACTIVE, null, Precision.DEEP);
        assertEquals(Tone.OK, StatusBar.dlssChip(f, true, null).tone());
        assertEquals("640×360 → 1920×1080", StatusBar.sizeChip(f).text());
        assertEquals("Path tracing", StatusBar.lightChip(f).text());
        assertEquals("Deep on", StatusBar.deepChip(f).text());
        assertEquals(Tone.OFF, StatusBar.dlssChip(null, true, null).tone());
        assertEquals("DLSS not installed", StatusBar.dlssChip(f, false, null).text());
        assertEquals(Tone.ERROR, StatusBar.dlssChip(f, true, "no RTX GPU").tone());
    }

    @Test
    void theRateIsWhatWasShown() {
        assertEquals("30 img/s", StatusBar.rateChip(31, 1.0).text());
        assertEquals(Tone.WARN, StatusBar.rateChip(12, 1.0).tone());
        assertEquals(Tone.OFF, StatusBar.rateChip(1, 0).tone());
        assertEquals(Tone.OFF, StatusBar.rateChip(4, 0.004).tone(), "a burst is not a rate");
    }

    @Test
    void theRefinementSaysWhatIsLeft() {
        assertEquals("Refining 16/64 · 6.0 s left", StatusBar.stateChip(Status.refining(16, 64), 2).text());
        assertEquals("Refining 0/64 · 2.0 s", StatusBar.stateChip(Status.refining(0, 64), 2).text());
        assertEquals("1 min 05 s", StatusBar.time(65));
    }
}
