package org.fractalizer.ui.panels;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TitledPane;
import javafx.scene.paint.Color;
import org.fractalizer.engine.EngravingStyle;
import org.fractalizer.engine.GLSLEngine.PostProcessParams;
import org.fractalizer.ui.components.EnhancedSlider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/** The engraving is on the Post-Processing panel, its box and each of its sliders, and they decide the settings;
 *  so is a button for each of its styles, and the panel shows the style a button gave. */
class PostProcessingPanelTest {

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
    void theEngravingIsOnThePanelAndDecidesTheSettings() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            PostProcessParams params = new PostProcessParams();
            int[] updates = {0};
            PostProcessingPanel panel = new PostProcessingPanel(params, () -> null, () -> updates[0]++);

            CheckBox box = find(panel, CheckBox.class, c -> "Engraving".equals(c.getText()));
            assertNotNull(box, "the box");
            assertFalse(box.isSelected(), "off until it is asked for");
            box.fire();
            assertTrue(params.engraveEnabled, "the box switches it on");
            assertEquals(1, updates[0], "and asks for an image");

            Map<String, Supplier<Float>> sliders = new LinkedHashMap<>();
            sliders.put("Line Spacing", () -> params.engraveSpacing);
            sliders.put("Ink", () -> params.engraveInk);
            sliders.put("Contrast", () -> params.engraveContrast);
            sliders.put("Outline", () -> params.engraveOutline);
            sliders.put("Follow Relief", () -> params.engraveRelief);
            sliders.put("Colour Wash", () -> params.engraveTint);
            sliders.put("Background", () -> params.engraveSky);
            TitledPane pane = find(panel, TitledPane.class, t -> "Engraving".equals(t.getText()));
            assertNotNull(pane, "its section");
            for (var e : sliders.entrySet()) {
                EnhancedSlider slider = find(pane, EnhancedSlider.class, s -> e.getKey().equals(s.getTitle()));
                assertNotNull(slider, e.getKey());
                double to = 0.25 * slider.getSlider().getMin() + 0.75 * slider.getSlider().getMax();
                int before = updates[0];
                slider.setValue(to);
                assertEquals(to, e.getValue().get(), 1e-4, e.getKey());
                assertEquals(before + 1, updates[0], e.getKey() + " asks for an image");
            }

            params.reset();
            panel.refreshUI();
            assertFalse(box.isSelected(), "Reset takes it away");
            assertFalse(params.engraveEnabled);
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }

    private static boolean shows(ColorPicker picker, float[] rgb) {
        Color c = picker.getValue();
        return Math.abs(c.getRed() - rgb[0]) < 1e-4 && Math.abs(c.getGreen() - rgb[1]) < 1e-4 && Math.abs(c.getBlue() - rgb[2]) < 1e-4;
    }

    @Test
    void aStyleButtonGivesItsStyleAndThePanelShowsIt() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            PostProcessParams params = new PostProcessParams();
            int[] updates = {0};
            PostProcessingPanel panel = new PostProcessingPanel(params, () -> null, () -> updates[0]++);
            TitledPane pane = find(panel, TitledPane.class, t -> "Engraving".equals(t.getText()));
            assertNotNull(pane, "its section");
            CheckBox box = find(pane, CheckBox.class, c -> "Engraving".equals(c.getText()));

            for (EngravingStyle style : EngravingStyle.values()) {
                Button button = find(pane, Button.class, b -> style.label.equals(b.getText()));
                assertNotNull(button, style.label + " has its button");
                int before = updates[0];
                button.fire();
                assertTrue(updates[0] > before, style.label + " asks for an image");
                assertTrue(params.engraveEnabled && box.isSelected(), style.label + " switches the engraving on");

                PostProcessParams want = new PostProcessParams();
                style.apply(want);
                Map<String, float[]> sliders = new LinkedHashMap<>();
                sliders.put("Line Spacing", new float[]{want.engraveSpacing, params.engraveSpacing});
                sliders.put("Ink", new float[]{want.engraveInk, params.engraveInk});
                sliders.put("Contrast", new float[]{want.engraveContrast, params.engraveContrast});
                sliders.put("Outline", new float[]{want.engraveOutline, params.engraveOutline});
                sliders.put("Follow Relief", new float[]{want.engraveRelief, params.engraveRelief});
                sliders.put("Colour Wash", new float[]{want.engraveTint, params.engraveTint});
                sliders.put("Background", new float[]{want.engraveSky, params.engraveSky});
                for (var e : sliders.entrySet()) {
                    String what = style.label + ", " + e.getKey();
                    assertEquals(e.getValue()[0], e.getValue()[1], 1e-5f, what);
                    EnhancedSlider slider = find(pane, EnhancedSlider.class, s -> e.getKey().equals(s.getTitle()));
                    assertEquals(e.getValue()[0], slider.getSlider().getValue(), 1e-4, what + " on its slider");
                }
                assertArrayEquals(want.engraveInkColor, params.engraveInkColor, 1e-6f, style.label + ", ink");
                assertArrayEquals(want.engravePaperColor, params.engravePaperColor, 1e-6f, style.label + ", paper");
                assertNotNull(find(pane, ColorPicker.class, p -> shows(p, want.engraveInkColor)), style.label + ": a picker shows its ink");
                assertNotNull(find(pane, ColorPicker.class, p -> shows(p, want.engravePaperColor)), style.label + ": a picker shows its paper");
            }

            // The pickers decide the two colours.
            ColorPicker ink = find(pane, ColorPicker.class, p -> shows(p, params.engraveInkColor));
            int before = updates[0];
            ink.setValue(Color.color(0.2, 0.4, 0.6));
            ink.fireEvent(new javafx.event.ActionEvent());
            assertArrayEquals(new float[]{0.2f, 0.4f, 0.6f}, params.engraveInkColor, 1e-6f, "the ink picker sets the ink");
            assertEquals(before + 1, updates[0], "and asks for an image");
            ColorPicker paper = find(pane, ColorPicker.class, p -> p != ink);
            assertNotNull(paper, "the paper picker");
            paper.setValue(Color.color(0.9, 0.7, 0.5));
            paper.fireEvent(new javafx.event.ActionEvent());
            assertArrayEquals(new float[]{0.9f, 0.7f, 0.5f}, params.engravePaperColor, 1e-6f, "the paper picker sets the paper");
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }
}
