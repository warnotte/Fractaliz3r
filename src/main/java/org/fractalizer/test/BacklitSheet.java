package org.fractalizer.test;

import javafx.application.Platform;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.engine.Camera;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.Atmosphere;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.HybridPresets;
import org.fractalizer.ui.GLSLFractalizerController;

import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;

/**
 * Which chains take the sun's rays from outside: every chain of the library seen against the light, the
 * camera close to the form and in its shadow, the sun right behind it (straight behind, and a little to the
 * right and up), the air filled. One small picture per chain, distance, sun and air, each with its .frac;
 * labels.txt names them in the order drawn. Forms that are pierced (lattices, shells, branches) show shafts
 * of light; solid ones stay dark. The worlds of the FILM_RAYS_ presets were chosen on its sheet; the classic
 * shading draws it, so it takes seconds a chain.
 *
 *   outDir WxH spp [only=Name;Name] [dist=0.5] [air=0.3,0.6]
 *   dist: the camera's distance as a share of the chain's preview distance; air: how much light the air
 *   takes between the camera and the form (the density follows from the distance).
 */
public class BacklitSheet {

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {   // JavaFX keeps the JVM alive: a failure must end the harness
            t.printStackTrace();
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        File out = new File(args[0]);
        String[] res = args[1].split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]), spp = Integer.parseInt(args[2]);
        List<String> only = new ArrayList<>();
        double[] dists = {0.5}, airs = {0.3, 0.6};
        for (int i = 3; i < args.length; i++) {
            String[] kv = args[i].split("=", 2);
            switch (kv[0]) {
                case "only" -> only.addAll(List.of(kv[1].split(";")));
                case "dist" -> dists = numbers(kv[1]);
                case "air" -> airs = numbers(kv[1]);
                default -> throw new IllegalArgumentException(args[i]);
            }
        }
        out.mkdirs();
        CountDownLatch fx = new CountDownLatch(1);
        Platform.startup(fx::countDown);
        fx.await();
        GLSLFractalizerController controller = new GLSLFractalizerController();
        controller.loadAllShaders((m, p) -> {});
        int index = 0;
        try (PrintWriter labels = new PrintWriter(new File(out, "labels.txt"), StandardCharsets.UTF_8)) {
            for (HybridPresets.Preset chain : HybridPresets.all()) {
                String key = HybridPresets.key(chain);
                if (!only.isEmpty() && !only.contains(key)) continue;
                long t0 = System.currentTimeMillis();
                NodeGraphParams p = HybridPresets.toFreshParams(chain);
                controller.replaceParams(p);
                controller.applyEnvironmentMap(null);
                controller.getEngine().getPostProcessParams().reset();
                controller.updatePaletteTexture(p.getCustomGradient());
                controller.setViewportSize(w, h);
                controller.renderStill(64, 36, 1, () -> false);
                float[] e0 = HybridPresets.previewEye(chain);
                double far = Math.sqrt(e0[0] * e0[0] + e0[1] * e0[1] + e0[2] * e0[2]);
                double[] dir = {e0[0] / far, e0[1] / far, e0[2] / far};          // from the form to the camera
                for (double dist : dists) {
                    float[] eye = {(float) (dir[0] * far * dist), (float) (dir[1] * far * dist), (float) (dir[2] * far * dist)};
                    Camera cam = p.getCamera();
                    cam.setPosition(eye[0], eye[1], eye[2]);
                    float[] q = CameraUtils.lookAt(eye, new float[]{0, 0, 0});
                    cam.setQuaternion(q[0], q[1], q[2], q[3]);
                    float[] r = cam.getRightVector(), u = cam.getUpVector();
                    double[][] offsets = {{0.0, 0.12}, {0.35, 0.25}};            // the sun right and up of straight behind the form
                    for (double[] o : offsets) {
                        for (double air : airs) {
                            Atmosphere.SUN_RAYS.apply(p);
                            p.setLightDirection((float) (-dir[0] + r[0] * o[0] + u[0] * o[1]), (float) (-dir[1] + r[1] * o[0] + u[1] * o[1]),
                                    (float) (-dir[2] + r[2] * o[0] + u[2] * o[1]));
                            p.setFogSteps(32);
                            p.setVolumetricFogEnabled(true);
                            p.setDofEnabled(false);
                            p.setFogDensity((float) (air / (far * dist)));       // the same share of light lost from camera to form
                            String base = String.format(Locale.ROOT, "frame_%05d", index++);
                            controller.setExportSize(w, h);
                            controller.exportToPNG(new File(out, base + ".png"), spp, v -> {}, () -> false).get();
                            FractalConfigManager.save(FractalConfig.fromParams(p), new File(out, base + ".frac"));
                            labels.println(String.format(Locale.ROOT, "%s d%.2f sun %.2f,%.2f air %.2f", key, dist, o[0], o[1], air));
                            labels.flush();
                        }
                    }
                }
                System.out.printf(Locale.ROOT, "%-28s %d s%n", key, (System.currentTimeMillis() - t0) / 1000);
            }
        }
        controller.close();
        Platform.exit();
        System.exit(0);
    }

    private static double[] numbers(String list) {
        String[] v = list.split(",");
        double[] o = new double[v.length];
        for (int i = 0; i < v.length; i++) o[i] = Double.parseDouble(v[i]);
        return o;
    }
}
