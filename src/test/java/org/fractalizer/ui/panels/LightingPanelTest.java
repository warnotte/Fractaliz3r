package org.fractalizer.ui.panels;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TitledPane;
import javafx.scene.paint.Color;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.MandelbulbParams;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** The Lighting panel shows any sun a scene can have. A film's keyframes may hold a sun's colour a little past 1
 *  (FILM_RAYS_CATHEDRAL's do), and the panels are refreshed at every frame of a film that plays: a colour no picker
 *  holds must be shown as the nearest one, and the scene left as it is. */
class LightingPanelTest {

    @BeforeAll
    static void toolkit() throws InterruptedException {
        try {
            CountDownLatch started = new CountDownLatch(1);
            Platform.startup(started::countDown);
            assertTrue(started.await(30, TimeUnit.SECONDS));
        } catch (IllegalStateException running) { /* started by another test */ }
        Platform.setImplicitExit(false);
    }

    private static void pickers(Node n, List<ColorPicker> found) {
        if (n instanceof ColorPicker c) found.add(c);
        else if (n instanceof TitledPane t) { if (t.getContent() != null) pickers(t.getContent(), found); }
        else if (n instanceof ScrollPane s) { if (s.getContent() != null) pickers(s.getContent(), found); }
        else if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) pickers(c, found);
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

    /** The additional light of the laser scenes is a beam. The panel's list has the beam, and the panel showed
     *  "Off" with the beam's sliders greyed: the scene kept its beam, the panel said there was no light. */
    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void theAdditionalLightIsShownAsWhatItIs() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            MandelbulbParams params = new MandelbulbParams();
            LightingPanel panel = new LightingPanel(() -> params, () -> { });
            ComboBox type = find(panel, ComboBox.class, c -> c.getItems().contains("Beam"));
            assertNotNull(type, "the list of the additional light's types");
            int[] types = {AbstractFractalParams.EXTRA_LIGHT_OFF, AbstractFractalParams.EXTRA_LIGHT_POINT,
                    AbstractFractalParams.EXTRA_LIGHT_SPOT, AbstractFractalParams.EXTRA_LIGHT_BEAM};
            String[] shown = {"Off", "Point (Omni)", "Spot", "Beam"};
            for (int i = 0; i < types.length; i++) {
                params.setExtraLightType(types[i]);
                panel.refreshFromParams();
                assertEquals(shown[i], type.getSelectionModel().getSelectedItem(), "the list shows the scene's light");
                assertEquals(types[i], params.getExtraLightType(), "and the scene keeps it");
            }
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }

    /** The scenes with the sun's rays hold a sun stronger than the slider goes (7 against 3). Switching the light
     *  off and on again gives that sun back: the slider shows its end and writes nothing. */
    @Test
    void aSunStrongerThanTheSliderComesBackWhenTheLightIsSwitchedOffAndOn() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            AbstractFractalParams params = new MandelbulbParams();
            LightingPanel panel = new LightingPanel(() -> params, () -> { });
            params.setLightIntensity(7f);                   // Atmosphere.SUN_RAYS
            panel.refreshFromParams(true);
            CheckBox sun = find(panel, CheckBox.class, c -> "Directional Light".equals(c.getText()));
            assertNotNull(sun, "the sun's box is on the panel");
            assertTrue(sun.isSelected(), "a scene with a sun shows it switched on");
            assertEquals(7f, params.getLightIntensity(), 1e-6f, "showing it changed nothing");
            sun.fire();
            assertEquals(0f, params.getLightIntensity(), 1e-6f, "switched off");
            sun.fire();
            assertEquals(7f, params.getLightIntensity(), 1e-6f, "switched on again: the sun it had");
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }

    /** The ambient light and the second light are shown the same way. */
    @Test
    void anAmbientOrSecondLightPastWhatAPickerHoldsIsShownNotThrown() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            AbstractFractalParams params = new MandelbulbParams();
            LightingPanel panel = new LightingPanel(() -> params, () -> { });
            params.setAmbientColor(1.2f, -0.1f, 0.5f);
            params.setExtraLightColor(0.3f, 1.4f, 0.2f);
            panel.refreshFromParams(true);

            List<ColorPicker> found = new ArrayList<>();
            pickers(panel, found);
            boolean ambient = false, second = false;
            for (ColorPicker c : found) {
                Color v = c.getValue();
                ambient |= v.getRed() == 1.0 && v.getGreen() == 0.0 && Math.abs(v.getBlue() - 0.5) < 1e-3;
                second |= Math.abs(v.getRed() - 0.3) < 1e-3 && v.getGreen() == 1.0 && Math.abs(v.getBlue() - 0.2) < 1e-3;
            }
            assertTrue(ambient, "the ambient light, as near as a picker holds it");
            assertTrue(second, "the second light, as near as a picker holds it");
            assertEquals(1.2f, params.getAmbientR(), 1e-6f, "showing it changed nothing");
            assertEquals(-0.1f, params.getAmbientG(), 1e-6f, "showing it changed nothing");
            assertEquals(1.4f, params.getExtraLightG(), 1e-6f, "showing it changed nothing");
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }

    @Test
    void aSunPastWhatAPickerHoldsIsShownNotThrown() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            AbstractFractalParams params = new MandelbulbParams();
            LightingPanel panel = new LightingPanel(() -> params, () -> { });
            params.setLightColor(1.028f, 0.8f, 0.66f);      // FILM_RAYS_CATHEDRAL at 5.25 s
            panel.refreshFromParams(true);

            List<ColorPicker> found = new ArrayList<>();
            pickers(panel, found);
            boolean shown = false;
            for (ColorPicker c : found) {
                Color v = c.getValue();
                shown |= v.getRed() == 1.0 && Math.abs(v.getGreen() - 0.8) < 1e-3 && Math.abs(v.getBlue() - 0.66) < 1e-3;
            }
            assertTrue(shown, "the sun's colour, as near as a picker holds it");
            assertEquals(1.028f, params.getLightR(), 1e-6f, "showing it changed nothing");
            return null;
        });
        Platform.runLater(work);
        work.get(60, TimeUnit.SECONDS);
    }
}
