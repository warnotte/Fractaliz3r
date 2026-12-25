package org.fractalizer.test;

import javafx.application.Platform;
import org.fractalizer.engine.Camera;
import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.ui.GLSLFractalizerController;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * A shot from one view, as a path for {@link RaysFilm}: the scene's own camera is where it starts (the
 * middle of the arc, for an orbit), and
 * the probe (the scene's own program asked where rays land) says how far the space is free ahead, to the
 * sides, above and below. The camera goes a share of that way in a straight line, checked to stay clear of
 * the surface all along, while it keeps looking at the point it looked at; the sun turns by so many
 * degrees about an axis of the view, from one side of where the scene has it to the other.
 *
 * Usage: scene.frac path.txt [forward=0.3] [right=0.15] [up=0] [sweep=20] [axis=up|forward|right]
 *                            [points=3] [words=...] [orbit=30 [pivot=x,y,z] [dolly=0.85] [lift=0.1]]
 *                            [eye=x,y,z [target=x,y,z]]
 *   orbit: instead of the straight move, an arc about the pivot (the point looked at when none is given), its
 *   middle centre= degrees to the side of the scene's view; roll= rolls the camera by so much over the shot;
 *   suntilt= turns the sun by so many degrees about the camera's right first (higher, when it is in front);
 *   forward, right, up: shares of the free distance that way; negative goes the other way.
 *   words: what to write on the first line after the scene's own sun and air (a comma for each space, a
 *   semicolon for a comma inside a word), e.g. words=atmo=GOLDEN_HOUR,air=0.3 ; an atmo= among them replaces
 *   the scene's sun colour, strength and air whole; the sun's turn is written after them, so it stays the shot's.
 * A move or an arc that cannot be made clear of the surface, however short, is an error: no path is written.
 * Prints what it measured; the path file is all it writes.
 */
public class RaysShot {

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {   // JavaFX keeps the JVM alive: a failure must end the harness
            t.printStackTrace();
            System.exit(1);
        }
    }

    static GLSLFractalizerController controller;

    static void run(String[] args) throws Exception {
        String spec = args[0];
        File out = new File(args[1]);
        double forward = 0.3, right = 0.15, up = 0, sweep = 20, orbit = 0, dolly = 1, lift = 0, middle = 0, roll = 0, sunTilt = 0;
        double[] pivot = null, eyeAt = null, lookAt = null;
        String axis = "up", words = "";
        int points = 3;
        for (int k = 2; k < args.length; k++) {
            String[] kv = args[k].split("=", 2);
            switch (kv[0]) {
                case "forward" -> forward = Double.parseDouble(kv[1]);
                case "right" -> right = Double.parseDouble(kv[1]);
                case "up" -> up = Double.parseDouble(kv[1]);
                case "sweep" -> sweep = Double.parseDouble(kv[1]);
                case "axis" -> axis = kv[1];
                case "points" -> points = Math.max(2, Integer.parseInt(kv[1]));
                case "orbit" -> orbit = Double.parseDouble(kv[1]);
                case "dolly" -> dolly = Double.parseDouble(kv[1]);
                case "lift" -> lift = Double.parseDouble(kv[1]);
                case "centre" -> middle = Double.parseDouble(kv[1]);
                case "roll" -> roll = Double.parseDouble(kv[1]);
                case "suntilt" -> sunTilt = Double.parseDouble(kv[1]);
                case "pivot" -> pivot = triple(kv[1]);
                case "eye" -> eyeAt = triple(kv[1]);
                case "target" -> lookAt = triple(kv[1]);
                case "words" -> words = kv[1].replace(',', ' ').replace(';', ',');
                default -> throw new IllegalArgumentException(args[k]);
            }
        }
        controller = PrecisionLab.start(320, 180);
        FocusPickProbe.loadScene(controller, spec);
        AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
        controller.renderStill(64, 36, 1, () -> false);     // compiles the scene: the probe needs its program
        Camera cam = params.getCamera();
        if (eyeAt != null) {            // another view than the scene's own
            double[] to = lookAt != null ? lookAt : new double[]{0, 0, 0};
            cam.setPosition(eyeAt[0], eyeAt[1], eyeAt[2]);
            float[] q = CameraUtils.lookAt(new float[]{(float) eyeAt[0], (float) eyeAt[1], (float) eyeAt[2]},
                    new float[]{(float) to[0], (float) to[1], (float) to[2]});
            cam.setQuaternion(q[0], q[1], q[2], q[3]);
        }
        double[] eye = cam.getPositionD().clone();
        double[] f = d(cam.getForwardVector()), r = d(cam.getRightVector()), u = d(cam.getUpVector());

        // how far the space is free: ahead, behind, right, left, above, below
        double[][] dirs = {f, neg(f), r, neg(r), u, neg(u), unit(add(f, r)), unit(sub(f, r))};
        Probe here = probe(eye, dirs);
        if (here == null) throw new IllegalStateException("the probe gave no answer for the scene's camera");
        if (here.clearance <= 0) throw new IllegalStateException("the scene's camera is in the solid");
        double known = 0; int n = 0;
        for (double v : here.dist) if (v > 0) { known += v; n++; }
        double typical = n > 0 ? known / n : 1;
        double[] free = new double[6];
        for (int i = 0; i < 6; i++) free[i] = here.dist[i] > 0 ? here.dist[i] : 4 * typical;   // the sky: four times the place
        double look = here.dist[0] > 0 ? here.dist[0] : 2 * typical;
        double[] target = add(eye, scale(f, look));
        System.out.printf(Locale.ROOT, "eye %s  forward %s%n", s(eye), s(f));
        System.out.printf(Locale.ROOT, "free: ahead %.4f behind %.4f right %.4f left %.4f up %.4f down %.4f  clearance %.4f%n",
                here.dist[0], here.dist[1], here.dist[2], here.dist[3], here.dist[4], here.dist[5], here.clearance);

        double[] move = add(add(scale(f, forward * free[forward >= 0 ? 0 : 1]), scale(r, right * free[right >= 0 ? 2 : 3])),
                scale(u, up * free[up >= 0 ? 4 : 5]));
        // the whole line must stay clear of the surface: a quarter of the room there is at the start, at least
        double need = 0.25 * here.clearance, share = 1;
        boolean cleared = false;
        for (int attempt = 0; attempt < 12 && !cleared; attempt++) {
            boolean clear = true;
            for (int i = 1; i <= 10 && clear; i++) {
                Probe p = probe(add(eye, scale(move, share * i / 10.0)), new double[][]{f});
                if (p == null || p.clearance < need) clear = false;
            }
            if (clear) cleared = true; else share *= 0.7;
        }
        if (!cleared && orbit == 0) throw new IllegalStateException("no straight move from this view stays clear of the surface");
        move = scale(move, share);
        System.out.printf(Locale.ROOT, "move %s (length %.4f, %.0f%% of what was asked)%n", s(move), norm(move), share * 100);

        double[] sun = unit(new double[]{params.getLightX(), params.getLightY(), params.getLightZ()});
        if (sunTilt != 0) sun = turn(sun, r, Math.toRadians(-sunTilt));     // the sun higher (or lower) than the scene has it
        double[] about = axis.equals("forward") ? f : axis.equals("right") ? r : u;
        float[] lc = {params.getLightR(), params.getLightG(), params.getLightB()}, fc = params.getFogColor();
        // an orbit instead: around a pivot (the point looked at unless given), so many degrees from one side of the
        // view to the other about the camera's up, the distance going to dolly times what it was, the camera
        // rising by lift times that distance; shortened until the whole arc is clear of the surface
        double[] centre = pivot != null ? pivot : target;
        double[] arm = sub(eye, centre);
        if (orbit != 0) {
            target = centre;
            cleared = false;
            for (int attempt = 0; attempt < 12 && !cleared; attempt++) {
                boolean clear = true;
                for (int i = 0; i <= 24 && clear; i++) {
                    Probe p = probe(onOrbit(centre, arm, u, orbit, dolly, lift, i / 24.0, middle), new double[][]{f});
                    if (p == null || p.clearance < need) clear = false;
                }
                if (clear) cleared = true;
                else { orbit *= 0.75; dolly = 1 + (dolly - 1) * 0.75; lift *= 0.75; }
            }
            if (!cleared) throw new IllegalStateException("no arc about this pivot stays clear of the surface");
            System.out.printf(Locale.ROOT, "orbit %.1f degrees, dolly %.3f, lift %.3f about %s%n", orbit, dolly, lift, s(centre));
        }
        List<String> lines = new ArrayList<>();
        lines.add("# " + new File(spec).getName() + ": a shot from its own view (RaysShot)");
        for (int i = 0; i < points; i++) {
            double t = points == 1 ? 0 : (double) i / (points - 1);
            double[] e = orbit != 0 ? onOrbit(centre, arm, u, orbit, dolly, lift, t, middle) : add(eye, scale(move, t));
            double[] sn = turn(sun, about, Math.toRadians(sweep * (t - 0.5)));
            String line = String.format(Locale.ROOT, "%.5f %.5f %.5f  %.5f %.5f %.5f ", e[0], e[1], e[2], target[0], target[1], target[2]);
            if (i == 0) {
                line += String.format(Locale.ROOT, " suncol=%.3f,%.3f,%.3f strength=%.3f air=%.4f scatter=%.3f aircol=%.3f,%.3f,%.3f %s",
                        lc[0], lc[1], lc[2], params.getLightIntensity(), params.getFogDensity(), params.getFogScattering(),
                        fc[0], fc[1], fc[2], words);
            }
            line += String.format(Locale.ROOT, " sunw=%.5f,%.5f,%.5f", sn[0], sn[1], sn[2]);
            if (roll != 0) line += String.format(Locale.ROOT, " roll=%.3f", roll * t);
            lines.add(line);
        }
        if (out.getParentFile() != null) out.getParentFile().mkdirs();
        Files.write(out.toPath(), lines, StandardCharsets.UTF_8);
        System.out.println("path: " + out.getPath() + " (" + points + " waypoints)");
        controller.close();
        Platform.exit();
        System.exit(0);
    }

    record Probe(double[] dist, double clearance) {}

    /** What rays from a point find: the distance to the surface along each (negative: the sky), and the room there is at the point. */
    static Probe probe(double[] at, double[][] dirs) throws Exception {
        AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
        params.getCamera().setPosition(at[0], at[1], at[2]);
        double[] dist = new double[dirs.length];
        double clearance = 0;
        for (int start = 0; start < dirs.length; start += GLSLEngine.PROBE_RAYS) {
            float[] rays = new float[GLSLEngine.PROBE_RAYS * 4];
            for (int i = 0; i < GLSLEngine.PROBE_RAYS; i++) {
                double[] dd = dirs[Math.min(start + i, dirs.length - 1)];
                rays[4 * i] = (float) dd[0]; rays[4 * i + 1] = (float) dd[1]; rays[4 * i + 2] = (float) dd[2]; rays[4 * i + 3] = 1f;
            }
            CompletableFuture<GLSLEngine.ProbeHit[]> answer = new CompletableFuture<>();
            controller.probeRays(rays, answer::complete);
            GLSLEngine.ProbeHit[] hits = answer.get(60, TimeUnit.SECONDS);
            if (hits == null) return null;
            for (int i = 0; i < GLSLEngine.PROBE_RAYS && start + i < dirs.length; i++) {
                dist[start + i] = hits[i].hit() ? Math.max(1e-6, hits[i].distance()) : -1;
            }
            clearance = hits[0].clearance();
        }
        return new Probe(dist, clearance);
    }

    /** A point of the orbit, t from 0 to 1: the arm turned from -half to +half the angle about the axis. */
    static double[] onOrbit(double[] centre, double[] arm, double[] axisUp, double degrees, double dolly, double lift, double t, double middle) {
        double len = norm(arm);
        double[] a = scale(turn(arm, axisUp, Math.toRadians(middle + degrees * (t - 0.5))), len * (1 + (dolly - 1) * t));
        return add(add(centre, a), scale(axisUp, lift * len * t));
    }

    static double[] triple(String list) {
        String[] v = list.split(",");
        return new double[]{Double.parseDouble(v[0]), Double.parseDouble(v[1]), Double.parseDouble(v[2])};
    }

    /** v turned by an angle about an axis (Rodrigues). */
    static double[] turn(double[] v, double[] k, double a) {
        double c = Math.cos(a), sn = Math.sin(a), kv = k[0] * v[0] + k[1] * v[1] + k[2] * v[2];
        double[] x = {k[1] * v[2] - k[2] * v[1], k[2] * v[0] - k[0] * v[2], k[0] * v[1] - k[1] * v[0]};
        return unit(new double[]{v[0] * c + x[0] * sn + k[0] * kv * (1 - c), v[1] * c + x[1] * sn + k[1] * kv * (1 - c),
                v[2] * c + x[2] * sn + k[2] * kv * (1 - c)});
    }

    static double[] d(float[] v) { return new double[]{v[0], v[1], v[2]}; }
    static double[] neg(double[] v) { return new double[]{-v[0], -v[1], -v[2]}; }
    static double[] add(double[] a, double[] b) { return new double[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static double[] scale(double[] a, double k) { return new double[]{a[0] * k, a[1] * k, a[2] * k}; }
    static double norm(double[] a) { return Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); }
    static double[] unit(double[] a) { double l = Math.max(1e-12, norm(a)); return scale(a, 1 / l); }
    static String s(double[] v) { return String.format(Locale.ROOT, "%.4f %.4f %.4f", v[0], v[1], v[2]); }
}
