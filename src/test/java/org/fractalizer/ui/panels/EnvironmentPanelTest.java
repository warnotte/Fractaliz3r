package org.fractalizer.ui.panels;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TitledPane;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.Atmosphere;
import org.fractalizer.fractals.MandelbulbParams;
import org.fractalizer.ui.components.EnhancedSlider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** A button for each atmosphere is on the Environment panel; it sets the scene's sun and air, the panel's fog
 *  controls show what it gave, the other panels are told, and one image is asked for. */
class EnvironmentPanelTest {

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
    void eachAtmosphereHasItsButtonAndItDecidesTheScene() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            AbstractFractalParams params = new MandelbulbParams();
            int[] updates = {0}, told = {0};
            EnvironmentPanel panel = new EnvironmentPanel(null, () -> params, () -> updates[0]++);
            panel.setOnSceneChanged(() -> told[0]++);

            TitledPane pane = find(panel, TitledPane.class, t -> "Atmosphere".equals(t.getText()));
            assertNotNull(pane, "its section");
            assertTrue(pane.isExpanded(), "open: it is the first thing to try");
            CheckBox fog = find(panel, CheckBox.class, c -> "Enable Volumetric Fog".equals(c.getText()));
            EnhancedSlider density = find(panel, EnhancedSlider.class, s -> "Fog Density".equals(s.getTitle()));
            EnhancedSlider scattering = find(panel, EnhancedSlider.class, s -> s.getTitle().startsWith("Scattering"));
            assertNotNull(fog); assertNotNull(density); assertNotNull(scattering);
            assertFalse(params.isVolumetricFogEnabled(), "a new scene has clear air");

            for (Atmosphere a : Atmosphere.values()) {
                Button button = find(pane, Button.class, b -> a.label.equals(b.getText()));
                assertNotNull(button, a.label);
                int before = updates[0], toldBefore = told[0];
                button.fire();
                assertEquals(before + 1, updates[0], a.label + " asks for one image");
                assertEquals(toldBefore + 1, told[0], a.label + " tells the other panels");
                assertEquals(!a.clears(), params.isVolumetricFogEnabled(), a.label);
                assertEquals(!a.clears(), fog.isSelected(), a.label + ": the box shows it");
                if (a.clears()) continue;
                assertEquals(a.air, params.getFogDensity(), a.label);
                assertEquals(a.strength, params.getLightIntensity(), a.label);
                assertEquals(a.air, density.getValue(), 1e-4, a.label + ": the slider shows it");
                assertEquals(a.scattering, scattering.getValue(), 1e-4, a.label + ": the slider shows it");
                assertEquals(a.air, params.getFogDensity(), a.label + ": showing it changed nothing");
            }
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }

    /** A film's keyframes may hold an air colour a little past 1 (FILM_RAYS_CATHEDRAL's do), and the panel is refreshed
     *  at every frame of a film that plays: it shows the nearest colour a picker holds and leaves the scene as it is. */
    @Test
    void anAirColourPastWhatAPickerHoldsIsShownNotThrown() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            AbstractFractalParams params = new MandelbulbParams();
            EnvironmentPanel panel = new EnvironmentPanel(null, () -> params, () -> { });
            params.setFogColor(1.028f, 0.93f, 0.8f);        // FILM_RAYS_CATHEDRAL at 10.75 s
            panel.refreshFromParams(true);
            ColorPicker picker = find(panel, ColorPicker.class, c -> Math.abs(c.getValue().getGreen() - 0.93) < 1e-3
                    && Math.abs(c.getValue().getBlue() - 0.8) < 1e-3);
            assertNotNull(picker, "the air's colour, as near as a picker holds it");
            assertEquals(1.0, picker.getValue().getRed(), 1e-9);
            assertEquals(1.028f, params.getFogColor()[0], 1e-6f, "showing it changed nothing");
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }

    /** The water's colour is shown the same way. */
    @Test
    void aWaterColourPastWhatAPickerHoldsIsShownNotThrown() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            AbstractFractalParams params = new MandelbulbParams();
            EnvironmentPanel panel = new EnvironmentPanel(null, () -> params, () -> { });
            params.setOceanColor(-0.2f, 0.37f, 1.3f);
            panel.refreshFromParams(true);
            ColorPicker picker = find(panel, ColorPicker.class, c -> c.getValue().getRed() == 0.0
                    && Math.abs(c.getValue().getGreen() - 0.37) < 1e-3 && c.getValue().getBlue() == 1.0);
            assertNotNull(picker, "the water's colour, as near as a picker holds it");
            assertEquals(-0.2f, params.getOceanColorR(), 1e-6f, "showing it changed nothing");
            assertEquals(1.3f, params.getOceanColorB(), 1e-6f, "showing it changed nothing");
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }
}
