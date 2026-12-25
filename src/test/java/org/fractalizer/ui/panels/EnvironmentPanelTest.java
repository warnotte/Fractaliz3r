package org.fractalizer.ui.panels;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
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
}
