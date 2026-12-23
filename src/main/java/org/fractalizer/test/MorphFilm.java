package org.fractalizer.test;

import org.fractalizer.engine.Camera;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.ui.GLSLFractalizerController;

import javafx.application.Platform;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.util.Locale;

/**
 * A scene as a film in which the formula itself moves: the camera swings around the scene's
 * centre while parameters of its fractal leaves go from one value to another and back
 * (uniforms, so nothing recompiles), every frame a still export, FFmpeg makes the MP4.
 *
 * Usage: scene outDir WxH samples seconds fps swingDegrees [key=from..to ...]
 *   key is a setter of the fractal leaf's parameters (power, juliaCx, scale...). The swing
 *   and the parameters follow one cosine over the film, so the last frame meets the first.
 *   "target=x,y,z" is what the camera turns around and looks at (the origin otherwise).
 *   The camera moves by the same rules: orbit (degrees around the target), dolly (the distance,
 *   1 = the scene's own, even to the eye), lift (height), roll (degrees), fov. "name=NAME" names
 *   the preset; "cut" is a shot of a montage, that does not loop: it ends where its moves end.
 */
public class MorphFilm {

    /** One number that moves: "power=5..9" goes there and comes back, "oceanTime=0:12" goes one way.
     *  The key is a parameter's name (every node that has it) or a whole track name ("Hybrid.juliaCx"). */
    record Move(String key, double from, double to, boolean oneWay) {
        static Move parse(String arg) {
            String[] kv = arg.split("=", 2);
            boolean back = kv[1].contains("..");
            String[] ft = kv[1].split(back ? "\\.\\." : ":");
            return new Move(kv[0], Double.parseDouble(ft[0]), Double.parseDouble(ft[1]), !back);
        }
    }

    private static final Set<String> CAMERA = Set.of("orbit", "dolly", "lift", "roll");

    /** Where a move of the camera is, {@code t} of the way through the film; {@code rest} without one. */
    private static double at(Move m, double t, double rest) {
        if (m == null) return rest;
        double u = m.oneWay() ? t : 0.5 - 0.5 * Math.cos(2 * Math.PI * t);
        return m.key().equals("dolly") ? m.from() * Math.pow(m.to() / m.from(), u) : m.from() + (m.to() - m.from()) * u;
    }

    /** Looking from the eye to the target, the picture turned by {@code roll} radians. */
    private static float[] look(float[] eye, float[] target, double roll) {
        if (roll == 0) return CameraUtils.lookAt(eye, target);
        double fx = target[0] - eye[0], fz = target[2] - eye[2], l = Math.max(1e-9, Math.hypot(fx, fz));
        double s = Math.sin(roll);       // the horizontal right of the view is (fz, 0, -fx) / l
        double fy = target[1] - eye[1], n = Math.sqrt(l * l + fy * fy), c = Math.cos(roll);
        return CameraUtils.lookAt(eye, target, new float[]{(float) (s * fz / l - c * fx * fy / (l * n)),
                (float) (c * l / n), (float) (-s * fx / l - c * fz * fy / (l * n))});
    }

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {   // JavaFX keeps the JVM alive: a failure must end the harness
            t.printStackTrace();
            System.exit(1);
        }
    }

    static void run(String[] args) throws Exception {
        String spec = args.length > 0 ? args[0] : "presets/PRISM_GEM.frac";
        File outDir = new File(args.length > 1 ? args[1] : "out/morph");
        String[] res = (args.length > 2 ? args[2] : "960x540").split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]);
        int samples = args.length > 3 ? Integer.parseInt(args[3]) : 32;
        double seconds = args.length > 4 ? Double.parseDouble(args[4]) : 10;
        int fps = args.length > 5 ? Integer.parseInt(args[5]) : 30;
        double swing = Math.toRadians(args.length > 6 ? Double.parseDouble(args[6]) : 30);
        List<Move> moves = new ArrayList<>();
        double[] centre = {0, 0, 0};
        Map<String, Move> camera = new HashMap<>();
        String name = spec;
        boolean loops = true;
        for (int k = 7; k < args.length; k++) {
            if (args[k].startsWith("target=")) {
                String[] c = args[k].substring(7).split(",");
                for (int i = 0; i < 3; i++) centre[i] = Double.parseDouble(c[i]);
            } else if (args[k].startsWith("name=")) name = args[k].substring(5);
            else if (args[k].equals("cut")) loops = false;
            else {
                Move m = Move.parse(args[k]);
                if (CAMERA.contains(m.key())) camera.put(m.key(), m);
                else moves.add(m);
            }
        }
        outDir.mkdirs();

        GLSLFractalizerController controller = PrecisionLab.start(w, h);
        FocusPickProbe.loadScene(controller, spec);
        Camera cam = ((AbstractFractalParams) controller.getParams()).getCamera();
        double[] eye0 = cam.getPositionD();
        double dx = eye0[0] - centre[0], dz = eye0[2] - centre[2];
        double radius = Math.hypot(dx, dz), angle0 = Math.atan2(dx, dz);
        float[] look = {(float) centre[0], (float) centre[1], (float) centre[2]};

        int frames = Math.max(2, (int) Math.round(seconds * fps));
        System.out.printf(Locale.ROOT, "=== MorphFilm: %s, %d frames at %d fps, swing %.0f deg, %s ===%n",
                spec, frames, fps, Math.toDegrees(swing), moves);
        FilmPreset film = new FilmPreset(controller, frames, fps, loops);
        for (double t : film.keys()) {
            double phase = 2 * Math.PI * t;
            double a = angle0 + swing * Math.sin(phase)        // left, right and back
                    + Math.toRadians(at(camera.get("orbit"), t, 0));
            double far = at(camera.get("dolly"), t, 1);
            float[] eye = {(float) (centre[0] + far * radius * Math.sin(a)),
                    (float) (centre[1] + far * (eye0[1] - centre[1]) + at(camera.get("lift"), t, 0)),
                    (float) (centre[2] + far * radius * Math.cos(a))};
            film.camera(t, new double[]{eye[0], eye[1], eye[2]}, look(eye, look, Math.toRadians(at(camera.get("roll"), t, 0))));
            film.move(t, moves, 0.5 - 0.5 * Math.cos(phase));  // 0 -> 1 -> 0, eased at both ends
        }
        int code = PresetFilm.render(controller, film.save(outDir, name), outDir, w, h, samples, 1, 0);
        controller.close();
        Platform.exit();
        System.exit(code);
    }
}
