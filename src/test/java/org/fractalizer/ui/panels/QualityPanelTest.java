package org.fractalizer.ui.panels;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TitledPane;
import org.fractalizer.fractals.MandelbulbParams;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** The box that keeps the air in the fast preview is on the Quality panel, decides the scene's setting, asks for
 *  an image, and shows what a loaded scene says. */
class QualityPanelTest {

    @BeforeAll
    static void toolkit() throws InterruptedException {
        try {
            CountDownLatch started = new CountDownLatch(1);
            Platform.startup(started::countDown);
            assertTrue(started.await(30, TimeUnit.SECONDS));
        } catch (IllegalStateException running) { /* started by another test */ }
        Platform.setImplicitExit(false);
    }

    private static <T extends Node> T find(Node n, Class<T> type, Predicate<T> which) {
        if (type.isInstance(n) && which.test(type.cast(n))) return type.cast(n);
        if (n instanceof TitledPane t) return t.getContent() == null ? null : find(t.getContent(), type, which);
        if (n instanceof ScrollPane s) return s.getContent() == null ? null : find(s.getContent(), type, which);
        if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) {
            T found = find(c, type, which);
            if (found != null) return found;
        }
        return null;
    }

    @Test
    void theBoxThatKeepsTheAirInTheFastPreviewDecidesTheScene() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            MandelbulbParams params = new MandelbulbParams();
            int[] asked = {0};
            QualityPanel panel = new QualityPanel(() -> params, () -> asked[0]++, on -> { });
            CheckBox box = find(panel, CheckBox.class, c -> c.getText().equals("Keep the air in the fast preview"));
            assertNotNull(box, "the box is on the panel");
            assertFalse(box.isSelected(), "a new scene leaves the air out while it moves");

            box.fire();
            assertTrue(params.isPreviewFog(), "ticked: the scene keeps its air");
            assertTrue(asked[0] > 0, "and an image is asked for");
            box.fire();
            assertFalse(params.isPreviewFog(), "unticked: it does not");

            params.setPreviewFog(true);
            int before = asked[0];
            panel.refreshFromParams();
            assertTrue(box.isSelected(), "a loaded scene's setting is shown");
            assertTrue(params.isPreviewFog(), "and left as it is");
            assertEquals(before, asked[0], "showing it asks for nothing");
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }
}
