package org.fractalizer.ui.panels;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The application's panels are refreshed together, at every frame of a film that plays and when a scene is
 *  loaded. One that cannot show a value must stop neither the others nor what called them (a film stood still,
 *  a scene would be left half loaded); its failure is told once for each place it comes from, not at every frame. */
class RefreshableTest {

    /** A panel that counts its refreshes, and throws from one of two places when asked to. */
    private static final class Panel implements Refreshable {
        int refreshed;
        int fails;      // 0: works, 1: fails in one place, 2: in another
        @Override public void refreshFromParams(boolean suppressRender) {
            refreshed++;
            if (fails == 1) throw new IllegalArgumentException("a colour no picker holds");
            if (fails == 2) throw new IllegalStateException("a list without that entry");
        }
    }

    @Test
    void aPanelThatThrowsStopsNeitherTheOthersNorTheCaller() {
        Panel first = new Panel(), broken = new Panel(), last = new Panel();
        broken.fails = 1;
        List<String> told = new ArrayList<>();
        Refreshable.refreshAll(List.of(first, broken, last), true, new HashSet<>(), (panel, ex) -> told.add(ex.getMessage()));
        assertEquals(1, first.refreshed);
        assertEquals(1, last.refreshed, "the panel after the one that threw is refreshed too");
        assertEquals(List.of("a colour no picker holds"), told);
    }

    @Test
    void aFailureIsToldOnceForEachPlaceItComesFrom() {
        Panel broken = new Panel();
        broken.fails = 1;
        Set<String> reported = new HashSet<>();
        List<String> told = new ArrayList<>();
        for (int frame = 0; frame < 120; frame++) {
            Refreshable.refreshAll(List.of(broken), true, reported, (panel, ex) -> told.add(ex.getMessage()));
        }
        assertEquals(1, told.size(), "once, not at every frame of a film");

        broken.fails = 2;       // the same panel, another failure: it used to be silent for the rest of the session
        for (int frame = 0; frame < 120; frame++) {
            Refreshable.refreshAll(List.of(broken), true, reported, (panel, ex) -> told.add(ex.getMessage()));
        }
        assertEquals(List.of("a colour no picker holds", "a list without that entry"), told, "another failure is told too");
        assertEquals(240, broken.refreshed, "and the panel is still asked every time");
    }

    @Test
    void aPanelThatWorksIsToldNothingAbout() {
        Panel fine = new Panel();
        Refreshable.refreshAll(List.of(fine), false, new HashSet<>(), (panel, ex) -> fail("nothing to tell"));
        assertEquals(1, fine.refreshed);
    }
}
