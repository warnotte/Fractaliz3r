package org.fractalizer.ui.components;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.input.Clipboard;
import org.fractalizer.engine.ShadertoyExport;
import org.fractalizer.engine.ShadertoyExport.Result;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** The export window: each Copy button puts its own tab on the clipboard, a tab over the
 *  limit is in red, a scene that cannot go leaves nothing to copy and says why. */
class ShadertoyDialogTest {

    private interface Work { void run() throws Exception; }

    @BeforeAll
    static void startToolkit() throws InterruptedException {
        try {
            CountDownLatch started = new CountDownLatch(1);
            Platform.startup(started::countDown);
            assertTrue(started.await(30, TimeUnit.SECONDS), "JavaFX toolkit did not start");
        } catch (IllegalStateException alreadyRunning) {
            // another test class started it in this JVM
        }
    }

    private static void onFx(Work work) throws Exception {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Platform.runLater(() -> { try { work.run(); done.complete(null); } catch (Throwable t) { done.completeExceptionally(t); } });
        done.get(30, TimeUnit.SECONDS);
    }

    private static ShadertoyDialog dialog() {
        return new ShadertoyDialog(null, new ShadertoyDialog.Host() {
            @Override public Function<Boolean, Result> scene() { return camera -> null; }
            @Override public void openPage(String url) { }
        });
    }

    private static <T extends Node> List<T> all(Parent root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Node n : root.getChildrenUnmodifiable()) {
            if (type.isInstance(n)) out.add(type.cast(n));
            else if (n instanceof Parent p) out.addAll(all(p, type));
        }
        return out;
    }

    private static List<Button> copies(ShadertoyDialog d) { return all(d.root(), Button.class).stream().filter(b -> b.getText().startsWith("Cop")).toList(); }

    @Test
    void eachButtonCopiesItsTab() throws Exception {
        onFx(() -> {
            ShadertoyDialog d = dialog();
            assertTrue(copies(d).stream().allMatch(Node::isDisabled), "nothing to copy yet");
            d.show(new Result("the common", "the buffer", "the image", List.of("The bloom is left out."), null, false));
            List<Button> b = copies(d);
            assertEquals(3, b.size());
            String[] texts = {"the common", "the buffer", "the image"};
            for (int i = 0; i < 3; i++) {
                assertFalse(b.get(i).isDisabled());
                b.get(i).fire();
                assertEquals(texts[i], Clipboard.getSystemClipboard().getString());
                assertEquals("Copied ✓", b.get(i).getText());
            }
            assertEquals("Copy", b.get(0).getText(), "only the last one copied is marked");
            assertTrue(all(d.root(), Label.class).stream().anyMatch(l -> l.getText().contains("The bloom is left out.")));
        });
    }

    @Test
    void aTabOverTheLimitIsRed() throws Exception {
        onFx(() -> {
            ShadertoyDialog d = dialog();
            d.show(new Result("x".repeat(ShadertoyExport.TAB_LIMIT + 1), "y".repeat(ShadertoyExport.TAB_LIMIT), "z", List.of(), null, false));
            List<Label> sizes = all(d.root(), Label.class).stream().filter(l -> l.getStyleClass().contains("status-chip")).toList();
            assertEquals("20 011 / 20 010", sizes.get(0).getText());
            assertTrue(sizes.get(0).getStyleClass().contains("tone-error"));
            assertTrue(sizes.get(1).getStyleClass().contains("tone-ok"));
            assertTrue(all(d.root(), Label.class).stream().anyMatch(l -> l.getText().contains("too long")));
        });
    }

    @Test
    void aSceneThatCannotGoSaysWhy() throws Exception {
        onFx(() -> {
            ShadertoyDialog d = dialog();
            d.show(new Result("", "", "", List.of(), "It uses caustics.", false));
            assertTrue(copies(d).stream().allMatch(Node::isDisabled));
            assertTrue(all(d.root(), Label.class).stream().anyMatch(l -> l.getText().contains("It uses caustics.")));
        });
    }

    @Test
    void theFilesAreTheTabs(@TempDir File dir) throws Exception {
        onFx(() -> {
            ShadertoyDialog d = dialog();
            d.show(new Result("a", "b", "c", List.of(), null, false));
            assertTrue(d.saveTo(dir).startsWith("Saved"));
            assertEquals("a", Files.readString(new File(dir, "1_Common.glsl").toPath()));
            assertEquals("c", Files.readString(new File(dir, "3_Image.glsl").toPath()));
            assertTrue(d.saveTo(new File(dir, "nowhere")).startsWith("Could not"));
        });
    }

    /** The box decides, the same frozen scene is written again, and what is to be connected
     *  follows what was made: a scene with no room for the camera says it is fixed. */
    @Test
    void theBoxLeavesTheCameraToTheViewer() throws Exception {
        List<Boolean> asked = new CopyOnWriteArrayList<>();
        int[] taken = {0};
        ShadertoyDialog[] d = new ShadertoyDialog[1];
        onFx(() -> {
            d[0] = new ShadertoyDialog(null, new ShadertoyDialog.Host() {
                @Override public Function<Boolean, Result> scene() { taken[0]++; return camera -> { asked.add(camera); return new Result("a", "b", "c", List.of(), null, camera); }; }
                @Override public void openPage(String url) { }
            });
            d[0].refresh();
        });
        CheckBox[] box = new CheckBox[1];
        waitFor(() -> says(d[0], "iChannel1 to Keyboard") && says(d[0], "Drag to look around") && !copies(d[0]).get(0).isDisabled());
        onFx(() -> { box[0] = all(d[0].root(), CheckBox.class).get(0); assertTrue(box[0].isSelected()); box[0].fire(); });
        waitFor(() -> says(d[0], "The camera is fixed.") && !says(d[0], "Keyboard") && !copies(d[0]).get(0).isDisabled());
        assertEquals(List.of(true, false), asked);
        assertEquals(1, taken[0], "the scene is taken once");
        onFx(() -> { box[0].setSelected(true); d[0].show(new Result("a", "b", "c", List.of("No room."), null, false)); assertFalse(says(d[0], "Keyboard"), "nothing to connect for a camera that is not there"); });
    }

    private static boolean says(ShadertoyDialog d, String text) { return all(d.root(), Label.class).stream().anyMatch(l -> l.getText().contains(text)); }

    private static void waitFor(java.util.function.BooleanSupplier done) throws Exception {
        for (int i = 0; i < 200; i++) {
            boolean[] yes = {false};
            onFx(() -> yes[0] = done.getAsBoolean());
            if (yes[0]) return;
            Thread.sleep(20);
        }
        fail("the window never showed it");
    }
}
