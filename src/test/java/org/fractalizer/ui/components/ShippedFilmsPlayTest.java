package org.fractalizer.ui.components;

import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.GraphNode;
import org.fractalizer.graph.NodeGraphAnimationHelper;
import org.fractalizer.ui.AnimationManager;
import org.fractalizer.ui.panels.EnvironmentPanel;
import org.fractalizer.ui.panels.FractalPanel;
import org.fractalizer.ui.panels.LightingPanel;
import org.fractalizer.ui.panels.MaterialPanel;
import org.fractalizer.ui.panels.PostProcessingPanel;
import org.fractalizer.ui.panels.QualityPanel;
import org.fractalizer.ui.panels.Refreshable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every shipped film, played through the panels the application refreshes at each frame of a film that plays.
 *
 * A film may give the scene a value a control cannot show. A sun's colour of 1.03, held by the keyframes of
 * FILM_RAYS_CATHEDRAL (its builder draws a smooth curve through the waypoints of the flight), made the colour
 * pickers throw at every frame: in the application the film stood still for seconds at a time, and no harness
 * saw it, none having panels. Here each film is stepped eight times a second, on its keyframes and between
 * them, the six panels refreshed at each step as the application refreshes them; no step may throw. The node a
 * film moves is selected in the editor first, as someone watching its sliders would have it: its detail panel is
 * then rebuilt from the scene at every step too.
 */
class ShippedFilmsPlayTest {

    @BeforeAll
    static void startToolkit() throws InterruptedException {
        UiWiringTest.startToolkit();
    }

    /** The scenes with the sun's rays are their light in the air. A fast preview without it is another picture, and
     *  the path-traced preview they were first saved with is grain: they keep the fast preview and their air in
     *  it, so a film of them plays as itself in the viewport, on any card, with nothing to tick. */
    @Test
    void theScenesWithTheSunsRaysKeepTheirAirWhileTheyMove() throws Exception {
        File[] scenes = new File("presets").listFiles(
                (d, n) -> (n.contains("RAYS") || n.equals("CATHEDRAL_CROSS.frac")) && n.endsWith(".frac"));
        assertTrue(scenes != null && scenes.length >= 8, "the scenes with the sun's rays are in presets/");
        Arrays.sort(scenes);
        for (File scene : scenes) {
            FractalConfig cfg = FractalConfigManager.load(scene);
            assertTrue(cfg.effects.volumetricFogEnabled, scene.getName() + " has its air");
            assertTrue(cfg.rendering.previewFastShading, scene.getName() + " moves in the fast preview");
            assertTrue(cfg.rendering.previewFog, scene.getName() + " keeps its air in it");
        }
        FractalConfig plain = FractalConfigManager.load(new File("presets/CATHEDRAL.frac"));
        assertFalse(plain.rendering.previewFog, "a scene without the sun's rays: the fast preview as it was");
    }

    @Test
    void everyShippedFilmPlaysThroughThePanels() throws Exception {
        File[] films = new File("presets").listFiles((d, n) -> n.startsWith("FILM_") && n.endsWith(".frac"));
        assertTrue(films != null && films.length > 0, "the shipped films are in presets/");
        Arrays.sort(films);
        for (File film : films) {
            FractalConfig cfg = FractalConfigManager.load(film);
            assertNotNull(cfg.animation, film.getName() + " carries its animation");
            NodeGraphParams params = cfg.toFreshParams();
            String failed = UiWiringTest.onFxThread(() -> {
                AnimationManager m = new AnimationManager(() -> params, () -> { }, null, s -> { });
                m.onNodeGraphChanged(params);
                m.importAnimation(cfg.animation);
                FractalPanel fractal = new FractalPanel(new UiWiringTest.StubController(), params, () -> { });
                GraphNode moved = params.getGraphRoot();
                for (var info : NodeGraphAnimationHelper.discoverAnimatableParameters(params.getGraphRoot())) {
                    for (var parameter : info.parameters()) {
                        var track = m.getTimeline().getTrack(info.nodeName() + "." + parameter.name());
                        if (track != null && track.hasKeyframes()) moved = info.node();
                    }
                }
                fractal.getNodeGraphEditor().selectNode(moved);
                List<Refreshable> panels = List.of(
                        fractal,
                        new LightingPanel(() -> params, () -> { }),
                        new MaterialPanel(() -> params, () -> { }),
                        new QualityPanel(() -> params, () -> { }, on -> { }),
                        new PostProcessingPanel(new GLSLEngine.PostProcessParams(), () -> params, () -> { }),
                        new EnvironmentPanel(null, () -> params, () -> { }));
                m.setOnParamsApplied(() -> { for (Refreshable p : panels) p.refreshFromParams(true); });
                double length = m.getTimeline().getDuration();
                for (double t = 0; t <= length; t += 0.125) {
                    m.getTimeline().setCurrentTime(t);
                    try {
                        m.applyTimelineToParams();
                    } catch (Throwable e) {
                        return String.format(Locale.ROOT, "throws at %.3f s: %s", t, e);
                    }
                }
                return null;
            });
            assertNull(failed, film.getName() + " " + failed);
        }
    }
}
