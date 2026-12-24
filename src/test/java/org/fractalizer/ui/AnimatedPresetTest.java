package org.fractalizer.ui;

import javafx.application.Platform;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.fractals.AnimatableParameter;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.GraphCompiler;
import org.fractalizer.graph.GraphNodeNamer;
import org.fractalizer.graph.HybridNode;
import org.fractalizer.graph.HybridNode.Step;
import org.fractalizer.graph.HybridNode.StepType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;

/** An animation is part of its preset: loading the file is enough to play and export it again. */
class AnimatedPresetTest {

    @BeforeAll
    static void toolkit() throws Exception {
        CountDownLatch up = new CountDownLatch(1);
        try { Platform.startup(up::countDown); } catch (IllegalStateException already) { up.countDown(); }
        up.await();
    }

    private static NodeGraphParams twistedChain() {
        HybridNode hn = new HybridNode();
        hn.getSteps().clear();
        Step twist = new Step(StepType.TWIST);
        twist.setRotX(0f);
        hn.getSteps().add(twist);
        hn.getSteps().add(new Step(StepType.QUAT_SQUARE));
        hn.getSteps().add(new Step(StepType.ADD_C));
        NodeGraphParams ngp = new NodeGraphParams();
        ngp.setGraphRoot(hn);
        GraphNodeNamer.ensureAllNamed(hn);
        return ngp;
    }

    private static FractalConfig.TrackConfig track(String name, double from, double to) {
        FractalConfig.TrackConfig t = new FractalConfig.TrackConfig();
        t.name = name; t.valueType = "Float"; t.defaultValue = from;
        for (int k = 0; k < 2; k++) {
            FractalConfig.KeyframeConfig kf = new FractalConfig.KeyframeConfig();
            kf.time = 4.0 * k; kf.value = k == 0 ? from : to;
            t.keyframes.add(kf);
        }
        return t;
    }

    /** Every number a step reads is a track, writes through, and reaches the shader as a uniform. */
    @Test
    void everyNumberOfAChainMovesWithoutANewShader() {
        for (StepType type : StepType.values()) {
            HybridNode hn = new HybridNode();
            hn.getSteps().clear();
            hn.getSteps().add(new Step(type));
            hn.getSteps().add(new Step(StepType.ADD_C));
            for (AnimatableParameter ap : hn.getAnimatableParameters()) {
                Map<String, Object> before = GraphCompiler.collectUniformsStatic(hn);
                float v = ((Number) ap.getter().get()).floatValue(), moved = v + 0.125f;
                ap.setter().accept(moved);
                assertEquals(moved, ((Number) ap.getter().get()).floatValue(), 1e-6, type + " " + ap.name());
                Map<String, Object> after = GraphCompiler.collectUniformsStatic(hn);
                assertEquals(before.keySet(), after.keySet());
                assertTrue(before.keySet().stream().anyMatch(k -> !same(before.get(k), after.get(k))),
                        type + " " + ap.name() + " moves no uniform");
                ap.setter().accept(v);
            }
        }
    }

    private static boolean same(Object a, Object b) {
        return a instanceof float[] x && b instanceof float[] y ? java.util.Arrays.equals(x, y) : a.equals(b);
    }

    /** A float a custom formula declares with @param is a track too, from the value it starts at. */
    @Test
    void theSlidersOfACustomFormulaMoveWithTheTimeline() throws Exception {
        NodeGraphParams ngp = new NodeGraphParams(org.fractalizer.fractals.FractalType.CUSTOM_SHADER);
        GraphNodeNamer.ensureAllNamed(ngp.getGraphRoot());
        var formula = (org.fractalizer.fractals.CustomShaderParams) ngp.getRootFractalParams();
        formula.setShaderSource("uniform float girth; // @param min:0 max:3 default:2\nuniform float plain;\n"
                + "uniform int count; // @param min:1 max:9 default:4\n" + formula.getShaderSource());
        List<AnimatableParameter> found = formula.getAnimatableParameters();
        assertTrue(found.stream().anyMatch(a -> a.name().equals("girth")), "the @param is found");
        assertTrue(found.stream().noneMatch(a -> a.name().equals("plain") || a.name().equals("count")), "and nothing else");
        AnimatableParameter girth = found.stream().filter(a -> a.name().equals("girth")).findFirst().orElseThrow();
        assertEquals(2f, girth.getter().get());
        ngp.recompile();

        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24;
        film.tracks.add(track(ngp.getGraphRoot().getName() + ".girth", 1, 3));
        java.util.concurrent.CompletableFuture<Object> at = new java.util.concurrent.CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                m.getTimeline().setCurrentTime(1);
                m.applyTimelineToParams();
                at.complete(ngp.getUniformValues().entrySet().stream().filter(e -> e.getKey().endsWith("girth"))
                        .findFirst().orElseThrow().getValue());
            } catch (Throwable t) { at.completeExceptionally(t); }
        });
        assertEquals(1.5f, ((Number) at.get(30, java.util.concurrent.TimeUnit.SECONDS)).floatValue(), 1e-5);
    }

    @Test
    void aPresetsAnimationPlaysAsSavedAndTheNextSceneDoesNotInheritIt() throws Exception {
        NodeGraphParams ngp = twistedChain();
        HybridNode hn = (HybridNode) ngp.getGraphRoot();
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24; film.looping = true;
        film.tracks.add(track(hn.getName() + ".step1.rotX", 0, 40));
        film.tracks.add(track(hn.getName() + ".juliaCy", 0.6, 0.8));
        film.tracks.add(track("skyTime", 0, 10));
        film.tracks.add(track("oceanTime", 0, 20));

        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                m.getTimeline().setCurrentTime(2);
                m.applyTimelineToParams();
                assertEquals(20f, hn.getSteps().get(0).getRotX(), 1e-3);
                assertEquals(0.7f, hn.getJuliaCy(), 1e-5);
                assertEquals(5f, ngp.getSkyTime(), 1e-4);
                assertEquals(10f, ngp.getOceanTime(), 1e-4);

                FractalConfig.AnimationConfig saved = m.exportAnimation();
                assertEquals(4, saved.tracks.size());
                assertEquals(24, saved.frameRate);
                assertTrue(saved.looping);

                m.importAnimation(null);          // a scene that has no animation
                assertFalse(m.hasKeyframes(), "the keyframes of the scene before must not stay");
                assertNull(m.exportAnimation(), "nor be saved with the new one");
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }
}
