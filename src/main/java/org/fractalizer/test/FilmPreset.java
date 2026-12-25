package org.fractalizer.test;

import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.AnimatableParameter;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.NodeGraphAnimationHelper;
import org.fractalizer.ui.GLSLFractalizerController;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A film written into its scene: the movement a film maker computes (a dive, a flight, a
 * formula that moves) becomes keyframes on the tracks of the application's own timeline, and
 * the scene is saved with them. The film is then rendered from that file ({@link PresetFilm}),
 * so there is no film the application cannot play, change and export again: loading the
 * preset is enough.
 *
 * <p>Keyframes are four a second, evenly spaced, on spline tracks: close enough to follow any
 * of these movements, few enough to be edited by hand. Times are given as a fraction of the
 * film, 0 at its first frame and 1 at its last (for a film that loops, at the frame after it,
 * which is the first again).
 */
final class FilmPreset {

    private static final double KEYS_PER_SECOND = 4;

    private final GLSLFractalizerController controller;
    private final AbstractFractalParams params;
    private final int frames, fps;
    private final boolean looping;
    private final double span;      // seconds from fraction 0 to fraction 1
    private final Map<String, FractalConfig.TrackConfig> tracks = new LinkedHashMap<>();
    private float[] lastQuat;

    /** A film of the scene the controller holds. */
    FilmPreset(GLSLFractalizerController controller, int frames, int fps, boolean looping) {
        this.controller = controller;
        this.params = (AbstractFractalParams) controller.getParams();
        this.frames = frames;
        this.fps = fps;
        this.looping = looping;
        this.span = (looping ? frames : Math.max(1, frames - 1)) / (double) fps;
    }

    /** Where the keyframes go. */
    double[] keys() { return evenly(Math.max(2, (int) Math.ceil(span * KEYS_PER_SECOND))); }

    /** One keyframe per frame, for a film of stills. */
    double[] keysPerFrame() { return evenly(Math.max(1, frames - 1)); }

    private static double[] evenly(int intervals) {
        double[] t = new double[intervals + 1];
        for (int k = 0; k <= intervals; k++) t[k] = (double) k / intervals;
        return t;
    }

    void camera(double at, double[] eye, float[] quaternion) {
        float[] q = quaternion.clone();
        // q and -q are one orientation, but the way from one to the other is not a rest
        if (lastQuat != null && q[0] * lastQuat[0] + q[1] * lastQuat[1] + q[2] * lastQuat[2] + q[3] * lastQuat[3] < 0) {
            for (int i = 0; i < 4; i++) q[i] = -q[i];
        }
        lastQuat = q;
        put("camPos", "double[]", at, List.of(eye[0], eye[1], eye[2]));
        put("camQuat", "float[]", at, List.of((double) q[0], (double) q[1], (double) q[2], (double) q[3]));
    }

    /** Where the sun stands (the direction toward it), on the timeline's own track. */
    void sun(double at, double[] direction) {
        put("lightDir", "float[]", at, List.of(direction[0], direction[1], direction[2]));
    }

    /** A colour on the track of that name ("lightColor", "fogColor"). */
    void colour(String track, double at, double[] rgb) {
        put(track, "float[]", at, List.of(rgb[0], rgb[1], rgb[2]));
    }

    /** A number on the track of that name ("Hybrid.step1.scale", "skyTime"...). */
    void key(String track, double at, double value) { put(track, "Float", at, value); }

    /** Every number that moves: a fraction u of its way there and back, or the film's own fraction one way. */
    void move(double at, List<MorphFilm.Move> moves, double u) {
        for (MorphFilm.Move m : moves) {
            double v = m.from() + (m.to() - m.from()) * (m.oneWay() ? at : u);
            for (String track : tracksOf(params, m.key())) key(track, at, v);
        }
    }

    /** The timeline tracks a parameter name means: a whole track name, or the parameter of every node that has it. */
    static List<String> tracksOf(AbstractFractalParams params, String key) {
        List<String> out = new ArrayList<>();
        if (params instanceof NodeGraphParams ngp) {
            for (var info : NodeGraphAnimationHelper.discoverAnimatableParameters(ngp.getGraphRoot())) {
                for (AnimatableParameter ap : info.parameters()) {
                    String track = info.nodeName() + "." + ap.name();
                    if (track.equalsIgnoreCase(key) || ap.name().equalsIgnoreCase(key)) out.add(track);
                }
            }
        } else {
            for (AnimatableParameter ap : params.getAnimatableParameters()) {
                if (ap.name().equalsIgnoreCase(key)) out.add(ap.trackName(params.getKernelName()));
            }
        }
        if (out.isEmpty() && List.of("oceanTime", "skyTime", "fov", "focalDistance", "aperture", "erosionTime",
                "crystalTime", "mossTime", "extraLightIntensity", "lightIntensity", "fogDensity", "fogScattering").contains(key)) out.add(key);
        if (out.isEmpty()) throw new IllegalArgumentException("nothing in the scene has a parameter " + key);
        return out;
    }

    private void put(String track, String type, double at, Object value) {
        FractalConfig.TrackConfig t = tracks.computeIfAbsent(track, n -> {
            FractalConfig.TrackConfig c = new FractalConfig.TrackConfig();
            c.name = n;
            c.valueType = type;
            c.defaultValue = value;
            c.splineInterpolation = true;
            return c;
        });
        FractalConfig.KeyframeConfig k = new FractalConfig.KeyframeConfig();
        k.time = at * span;
        k.value = value;
        t.keyframes.add(k);
    }

    /** The scene and its film as FILM_&lt;scene&gt;.frac in the directory, as the application saves one. */
    File save(File dir, String scene) throws Exception {
        FractalConfig.AnimationConfig film = new FractalConfig.AnimationConfig();
        film.frameRate = fps;
        film.duration = frames / (double) fps;
        if ((int) Math.ceil(film.duration * fps) != frames) film.duration = (frames - 0.5) / fps;
        film.looping = looping;
        film.tracks.addAll(tracks.values());

        FractalConfig.TrackConfig eye = tracks.get("camPos"), look = tracks.get("camQuat");
        if (eye != null) {      // the scene opens on the film's first frame
            double[] p = doubles(eye.keyframes.get(0).value), q = doubles(look.keyframes.get(0).value);
            params.getCamera().setPosition(p[0], p[1], p[2]);
            params.getCamera().setQuaternion((float) q[0], (float) q[1], (float) q[2], (float) q[3]);
        }
        String name = new File(scene).getName().replaceAll("(?i)\\.frac$", "").replaceAll("^FILM_", "");
        FractalConfig config = FractalConfig.fromParams(params);
        config.name = "FILM_" + name;
        config.animation = film;
        config.postProcess = controller.getEngine().getPostProcessParams().copy();
        config.effects.envMap = controller.environmentMapName();
        dir.mkdirs();
        File file = new File(dir, config.name + ".frac");
        FractalConfigManager.save(config, file);
        System.out.printf(Locale.ROOT, "preset: %s (%d tracks, %.1f s)%n", file.getPath(), film.tracks.size(), film.duration);
        return file;
    }

    private static double[] doubles(Object list) {
        return ((List<?>) list).stream().mapToDouble(v -> ((Number) v).doubleValue()).toArray();
    }
}
