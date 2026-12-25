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

    /** An atmosphere that changes through a film: the sun's colour and strength and the air are tracks like the others. */
    @Test
    void theSunAndTheAirFollowTheTimeline() throws Exception {
        NodeGraphParams ngp = twistedChain();
        ngp.setLightColor(0.2f, 0.3f, 0.4f);
        ngp.setFogDensity(0.9f);
        ngp.setFogScattering(0.1f);
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24;
        film.tracks.add(colours("lightColor", new double[]{1, 0.8, 0.6}, new double[]{0.5, 0.6, 1}));
        film.tracks.add(colours("fogColor", new double[]{1, 0.9, 0.8}, new double[]{0.6, 0.8, 1}));
        film.tracks.add(colours("lightDir", new double[]{1, 0, 0}, new double[]{0, 1, 0}));
        film.tracks.add(track("lightIntensity", 7, 5));
        film.tracks.add(track("fogDensity", 0.1, 0.3));

        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                m.getTimeline().setCurrentTime(2);
                m.applyTimelineToParams();
                assertEquals(0.75f, ngp.getLightR(), 1e-4);
                assertEquals(0.7f, ngp.getLightG(), 1e-4);
                assertEquals(0.8f, ngp.getLightB(), 1e-4);
                assertArrayEquals(new float[]{0.8f, 0.85f, 0.9f}, ngp.getFogColor(), 1e-4f);
                assertEquals(0.5f, ngp.getLightX(), 1e-4);
                assertEquals(0.5f, ngp.getLightY(), 1e-4);
                assertEquals(6f, ngp.getLightIntensity(), 1e-4);
                assertEquals(0.2f, ngp.getFogDensity(), 1e-4);
                assertEquals(0.1f, ngp.getFogScattering(), 1e-6, "a track without keyframes leaves the scene's own value");

                FractalConfig.AnimationConfig saved = m.exportAnimation();
                assertEquals(5, saved.tracks.size(), "saved with the scene, the tracks that have keyframes only");
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    /** A film that keys the sun's place alone leaves its colour, its strength and the air as the scene has them:
     *  none of the five tracks writes without keyframes. */
    @Test
    void aFilmThatDoesNotKeyTheSunsColourOrTheAirLeavesThemAlone() throws Exception {
        NodeGraphParams ngp = twistedChain();
        ngp.setLightColor(0.2f, 0.3f, 0.4f);
        ngp.setLightIntensity(5.5f);
        ngp.setFogDensity(0.9f);
        ngp.setFogColor(0.1f, 0.2f, 0.3f);
        ngp.setFogScattering(0.1f);
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24;
        film.tracks.add(colours("lightDir", new double[]{1, 0, 0}, new double[]{0, 1, 0}));

        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                m.getTimeline().setCurrentTime(2);
                m.applyTimelineToParams();
                assertEquals(0.5f, ngp.getLightX(), 1e-4, "the film moves what it keys");
                assertEquals(0.2f, ngp.getLightR(), 1e-6);
                assertEquals(0.3f, ngp.getLightG(), 1e-6);
                assertEquals(0.4f, ngp.getLightB(), 1e-6);
                assertEquals(5.5f, ngp.getLightIntensity(), 1e-6);
                assertEquals(0.9f, ngp.getFogDensity(), 1e-6);
                assertArrayEquals(new float[]{0.1f, 0.2f, 0.3f}, ngp.getFogColor(), 1e-6f);
                assertEquals(0.1f, ngp.getFogScattering(), 1e-6);
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    /** Saved with the scene and read back from its file: each of the five tracks with its kind, its values and its curve. */
    @Test
    void theSunAndTheAirComeBackFromAFile() throws Exception {
        NodeGraphParams ngp = twistedChain();
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24;
        film.tracks.add(colours("lightColor", new double[]{1, 0.8, 0.6}, new double[]{0.5, 0.6, 1}));
        film.tracks.add(colours("fogColor", new double[]{1, 0.9, 0.8}, new double[]{0.6, 0.8, 1}));
        film.tracks.add(track("lightIntensity", 7, 5));
        film.tracks.add(track("fogDensity", 0.1, 0.3));
        film.tracks.add(track("fogScattering", 0.8, 0.2));
        film.tracks.get(0).splineInterpolation = true;
        film.tracks.get(3).splineInterpolation = true;

        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                FractalConfig config = FractalConfig.fromParams(ngp);
                config.animation = m.exportAnimation();
                FractalConfig back = org.fractalizer.config.FractalConfigManager.fromJson(
                        org.fractalizer.config.FractalConfigManager.toJson(config));

                Map<String, String> kinds = Map.of("lightColor", "float[]", "fogColor", "float[]",
                        "lightIntensity", "Float", "fogDensity", "Float", "fogScattering", "Float");
                assertEquals(5, back.animation.tracks.size());
                for (FractalConfig.TrackConfig t : back.animation.tracks) {
                    assertEquals(kinds.get(t.name), t.valueType, t.name + " keeps its kind");
                    assertEquals(2, t.keyframes.size(), t.name + " keeps its keyframes");
                    assertEquals(t.name.equals("lightColor") || t.name.equals("fogDensity"), t.splineInterpolation,
                            t.name + " keeps its curve");
                }

                NodeGraphParams other = twistedChain();
                AnimationManager m2 = new AnimationManager(() -> other, () -> { }, null, s -> { });
                m2.onNodeGraphChanged(other);
                m2.importAnimation(back.animation);
                m2.getTimeline().setCurrentTime(4);
                m2.applyTimelineToParams();
                assertEquals(0.5f, other.getLightR(), 1e-5);
                assertEquals(0.6f, other.getLightG(), 1e-5);
                assertEquals(1f, other.getLightB(), 1e-5);
                assertArrayEquals(new float[]{0.6f, 0.8f, 1f}, other.getFogColor(), 1e-5f);
                assertEquals(5f, other.getLightIntensity(), 1e-5);
                assertEquals(0.3f, other.getFogDensity(), 1e-5);
                assertEquals(0.2f, other.getFogScattering(), 1e-5);
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    /** A curve may ask for what the shaders cannot take: the scene gets the nearest value they can (no negative light, a scattering short of 1). */
    @Test
    void whatACurveAsksBeyondTheShadersIsBounded() throws Exception {
        NodeGraphParams ngp = twistedChain();
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24;
        film.tracks.add(colours("lightColor", new double[]{-0.5, 0.8, 0.6}, new double[]{-0.5, 0.8, 0.6}));
        film.tracks.add(colours("fogColor", new double[]{1, -0.2, 0.8}, new double[]{1, -0.2, 0.8}));
        film.tracks.add(track("lightIntensity", -3, -3));
        film.tracks.add(track("fogDensity", -1, -1));
        film.tracks.add(track("fogScattering", 1.5, 1.5));

        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                m.getTimeline().setCurrentTime(2);
                m.applyTimelineToParams();
                assertEquals(0f, ngp.getLightR(), 1e-6);
                assertEquals(0.8f, ngp.getLightG(), 1e-4);
                assertArrayEquals(new float[]{1f, 0f, 0.8f}, ngp.getFogColor(), 1e-4f);
                assertEquals(0f, ngp.getLightIntensity(), 1e-6);
                assertEquals(0f, ngp.getFogDensity(), 1e-6);
                assertEquals(0.95f, ngp.getFogScattering(), 1e-6);
                film.tracks.set(4, track("fogScattering", -1.5, -1.5));
                m.importAnimation(film);
                m.getTimeline().setCurrentTime(2);
                m.applyTimelineToParams();
                assertEquals(-0.95f, ngp.getFogScattering(), 1e-6);
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    /** Add keyframe, with no row selected, keys the sun and the air as it keys the camera: the timeline then holds them. */
    @Test
    void addKeyframeKeysTheSunAndTheAir() throws Exception {
        NodeGraphParams ngp = twistedChain();
        ngp.setLightColor(0.2f, 0.3f, 0.4f);
        ngp.setLightIntensity(3f);
        ngp.setFogDensity(0.4f);
        ngp.setFogColor(0.5f, 0.6f, 0.7f);
        ngp.setFogScattering(0.3f);
        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.getTimeline().setCurrentTime(1);
                m.addKeyframeAtCurrentTime();
                for (String name : List.of("lightColor", "lightIntensity", "fogDensity", "fogColor", "fogScattering"))
                    assertTrue(m.getTimeline().getTrack(name).hasKeyframes(), name);
                ngp.setLightColor(1f, 1f, 1f);
                ngp.setLightIntensity(9f);
                ngp.setFogDensity(0.9f);
                ngp.setFogColor(1f, 1f, 1f);
                ngp.setFogScattering(0.8f);
                m.applyTimelineToParams();
                assertEquals(0.2f, ngp.getLightR(), 1e-6f);
                assertEquals(3f, ngp.getLightIntensity(), 1e-6f);
                assertEquals(0.4f, ngp.getFogDensity(), 1e-6f);
                assertArrayEquals(new float[]{0.5f, 0.6f, 0.7f}, ngp.getFogColor(), 1e-6f);
                assertEquals(0.3f, ngp.getFogScattering(), 1e-6f);
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    /** What the timeline moves, it shows: a track without a row would move the scene with nothing to see, select or delete. */
    @Test
    void everyTrackHasItsRow() throws Exception {
        NodeGraphParams ngp = twistedChain();
        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                List<String> rows = m.getWidget().rowTrackNames();
                List<String> missing = new ArrayList<>();
                for (var track : m.getTimeline().getTracks()) if (!rows.contains(track.getName())) missing.add(track.getName());
                assertEquals(List.of(), missing, "tracks without a row in the timeline");
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    /** A scene's animation is what its file says: the curves of the film loaded before it do not stay on the
     *  tracks it leaves empty, where the next keyframes set by hand would follow them. */
    @Test
    void theCurvesOfTheFilmBeforeDoNotStay() throws Exception {
        NodeGraphParams ngp = twistedChain();
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24;
        FractalConfig.TrackConfig sun = colours("lightColor", new double[]{1, 0.8, 0.6}, new double[]{0.5, 0.6, 1});
        sun.splineInterpolation = true;
        film.tracks.add(sun);
        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                assertTrue(m.getTimeline().getTrack("lightColor").isSplineInterpolation(), "as the film says");
                m.importAnimation(null);        // the next scene has no animation
                assertFalse(m.getTimeline().getTrack("lightColor").isSplineInterpolation(), "back to a straight line");
                assertTrue(m.getTimeline().getTrack("camPos").isSplineInterpolation(), "the camera keeps its own curve");
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    private static FractalConfig.TrackConfig colours(String name, double[] from, double[] to) {
        FractalConfig.TrackConfig t = new FractalConfig.TrackConfig();
        t.name = name; t.valueType = "float[]"; t.defaultValue = List.of(from[0], from[1], from[2]);
        for (int k = 0; k < 2; k++) {
            double[] v = k == 0 ? from : to;
            FractalConfig.KeyframeConfig kf = new FractalConfig.KeyframeConfig();
            kf.time = 4.0 * k; kf.value = List.of(v[0], v[1], v[2]);
            t.keyframes.add(kf);
        }
        return t;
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

    /** A film loaded while another plays goes on playing, from its own beginning: the clock of the film before
     *  must not count against it the time its loading took (it started that many seconds in). */
    @Test
    void aFilmLoadedWhileAnotherPlaysStartsAtItsBeginning() throws Exception {
        NodeGraphParams ngp = twistedChain();
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 8; film.frameRate = 24;
        film.tracks.add(colours("lightDir", new double[]{1, 0, 0}, new double[]{0, 1, 0}));

        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                m.getTimeline().play();
                long second = 1_000_000_000L, start = 50 * second;
                m.updatePlayback(start);
                m.updatePlayback(start + second / 2);
                assertEquals(0.5, m.getTimeline().getCurrentTime(), 1e-6, "the first film, half a second in");

                m.importAnimation(film);                              // another film, loaded while this one plays
                assertTrue(m.isPlaying());
                m.updatePlayback(start + 3 * second + second / 2);    // its loading held the thread three seconds
                assertEquals(0.0, m.getTimeline().getCurrentTime(), 1e-6, "it starts at its beginning");
                m.updatePlayback(start + 4 * second);
                assertEquals(0.5, m.getTimeline().getCurrentTime(), 1e-6, "and runs from there");
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        });
        done.await();
        if (!failures.isEmpty()) throw new AssertionError(failures.get(0));
    }

    /** A scene without a film, loaded while a film plays, has nothing to play: the timeline stops. Left playing,
     *  it ran its ten empty seconds, the viewport kept in its moving preview all that time and the Play button
     *  on Pause. A film loaded while another plays is another matter: the timeline is left as it is. */
    @Test
    void aSceneWithoutAFilmStopsTheFilmThatWasPlaying() throws Exception {
        NodeGraphParams ngp = twistedChain();
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.duration = 4; film.frameRate = 24;
        film.tracks.add(colours("lightDir", new double[]{1, 0, 0}, new double[]{0, 1, 0}));

        List<Throwable> failures = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                AnimationManager m = new AnimationManager(() -> ngp, () -> { }, null, s -> { });
                m.onNodeGraphChanged(ngp);
                m.importAnimation(film);
                m.getTimeline().play();
                m.getTimeline().update(1.0);
                assertTrue(m.isPlaying());

                m.importAnimation(film);          // a film again: the timeline is left as it is
                assertTrue(m.isPlaying(), "a film loaded while another plays leaves the timeline playing");

                m.importAnimation(null);          // a scene that has no animation
                assertFalse(m.isPlaying(), "nothing to play: the timeline stops");
                assertEquals(0.0, m.getTimeline().getCurrentTime(), 1e-9);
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
