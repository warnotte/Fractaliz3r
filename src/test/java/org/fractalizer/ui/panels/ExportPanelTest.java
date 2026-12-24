package org.fractalizer.ui.panels;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TitledPane;
import org.fractalizer.export.ImageOptions;
import org.fractalizer.ui.RenderController;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The boxes of the image export are on the panel, and say to the export what they show. */
class ExportPanelTest {

    @BeforeAll
    static void toolkit() throws InterruptedException {
        try {
            CountDownLatch started = new CountDownLatch(1);
            Platform.startup(started::countDown);
            assertTrue(started.await(30, TimeUnit.SECONDS));
        } catch (IllegalStateException running) { /* started by another test */ }
        Platform.setImplicitExit(false);
    }

    private static CheckBox box(Node n, String text) {
        if (n instanceof CheckBox c && text.equals(c.getText())) return c;
        if (n instanceof TitledPane t) return t.getContent() == null ? null : box(t.getContent(), text);
        if (n instanceof javafx.scene.control.ScrollPane s) return s.getContent() == null ? null : box(s.getContent(), text);
        if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) {
            CheckBox found = box(c, text);
            if (found != null) return found;
        }
        return null;
    }

    @Test
    void theBoxesAreThereAndDecideTheImage() throws Exception {
        RenderController none = (RenderController) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{RenderController.class},
                (p, m, a) -> m.getReturnType() == int.class ? (Object) 640 : null);
        FutureTask<Void> work = new FutureTask<>(() -> {
            ExportPanel panel = new ExportPanel(none, () -> { }, p -> { }, s -> { });
            panel.setSceneText(() -> "the scene");
            CheckBox keep = box(panel, "Keep the scene in the image"), clear = box(panel, "Transparent background"), deep = box(panel, "16 bits per channel");
            assertNotNull(keep); assertNotNull(clear); assertNotNull(deep);
            assertEquals(new ImageOptions(false, false, "the scene"), panel.imageOptions(), "the picture as before, and its scene");
            keep.setSelected(false); clear.setSelected(true);
            assertEquals(new ImageOptions(true, false, null), panel.imageOptions());
            deep.setSelected(true);
            assertEquals(new ImageOptions(true, true, null), panel.imageOptions());
            return null;
        });
        Platform.runLater(work);
        work.get(30, TimeUnit.SECONDS);
    }
}
