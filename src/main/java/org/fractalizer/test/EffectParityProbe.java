package org.fractalizer.test;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.engine.Camera;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.render.ViewportEvent;
import org.fractalizer.ui.GLSLFractalizerController;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Does an effect survive DLSS? Each one is switched on over the same scene, and what it changes
 * in the image shown while moving is compared with what it changes in the full render of the
 * same camera. "kept" is how much of that change is there (1 all of it, 0 none), "alike" how
 * much the two changes look like each other. An effect dropped on the way shows as 0, whoever
 * dropped it; one that DLSS does not take is shown by the ordinary preview, and said so.
 *
 * <pre>mvn compile exec:java -Dexec.mainClass="org.fractalizer.test.EffectParityProbe" \
 *     -Dexec.args="presets/HYBRID_BOXBULB.frac out/parity 960x540 64 traced"</pre>
 * (scene outDir WxH samples traced|classic|asis ["name=key:value;key:value" ...]). Without cases, all of
 * them. With "scenes" for the light, the first argument is a folder and the last ones parts of
 * names: each preset as saved, what a move shows of it against its full render, both written whole
 * beside the sheets, and the images shown per second. A key is a parameter's setter, "post.x" a display effect's field, "env" a file of hdri/;
 * "focus" sets the focal distance to so many times the distance of the surface in the centre.
 */
public class EffectParityProbe {

    /** Every effect the panels offer, each strong enough to be measured. */
    private static final String[] CASES = {
            "depth of field=dofEnabled:true;aperture:0.06;focus:1",
            "focus elsewhere=dofEnabled:true;aperture:0.06;focus:1.8",
            "DoF blades + squeeze=dofEnabled:true;aperture:0.08;focus:1.8;bokehBlades:5;anamorphicRatio:0.5",
            "DoF cat's eye=dofEnabled:true;aperture:0.08;focus:1.8;opticalVignettingStrength:0.8",
            "DoF colour fringe=dofEnabled:true;aperture:0.06;focus:1;dofChromaticStrength:0.1",
            "tilt-shift=dofEnabled:true;aperture:0.06;focus:1;tiltShiftEnabled:true;tiltAngleX:1.0",
            "volumetric fog=volumetricFogEnabled:true;fogDensity:0.3",
            "metal=materialType:1;metalness:1;roughness:0.1",
            "glass=materialType:2",
            "glass dispersion=materialType:2;dispersionEnabled:true;dispersion:0.05",
            "caustics=materialType:2;causticsEnabled:true",
            "reflections=reflectionIntensity:0.8",
            "emission=emissiveIntensity:1.5",
            "subsurface=sssIntensity:1.5",
            "glow=glowIntensity:0.8",
            "rim light=rimIntensity:0.6",
            "ambient occlusion=aoIntensity:0",
            "ocean=oceanEnabled:true;oceanHeight:-0.6",
            "clear ocean=oceanEnabled:true;oceanHeight:-0.6;oceanClarity:2",
            "moss=mossEnabled:true;mossStrength:1;mossTime:8;mossNormalThreshold:0",
            "erosion=erosionEnabled:true;erosionStrength:0.12;erosionTime:4",
            "crystal=crystalEnabled:true;crystalStrength:0.5;crystalTime:4",
            "sky 0=skyType:0", "sky 2=skyType:2", "sky 3=skyType:3", "sky 4=skyType:4",
            "environment map=env:moonlit_golf_1k.hdr",
            "directional light=extraLightType:1;extraLightIntensity:3",
            "point light=extraLightType:2;extraLightIntensity:6;extraLightRange:5",
            "spot light=extraLightType:3;extraLightIntensity:8;extraLightRange:5",
            "laser beam=extraLightType:4;extraLightIntensity:8",
            "palette colouring=coloringMode:2",
            "palette offset=paletteOffset:0.5",
            "detail LOD=detailLOD:4",
            "field of view=fovDegrees:90",
            "adaptive sampling=adaptiveSampling:true",
            "bloom=post.bloomEnabled:true;post.bloomIntensity:1;post.bloomThreshold:0.4",
            "tone mapping=post.toneMapMode:2", "exposure=post.exposure:1.8", "saturation=post.saturation:0.3",
            "colour grading=post.colorGradingMode:1", "vignette=post.vignetteEnabled:true;post.vignetteIntensity:0.8",
            "chromatic aberration=post.chromaticAberrationEnabled:true;post.chromaticAberrationIntensity:0.02",
            "sharpening=post.sharpenEnabled:true;post.sharpenIntensity:1",
            "engraving=post.engraveEnabled:true",
            "lens dirt=post.bloomEnabled:true;post.bloomThreshold:0.4;post.lensEffectsEnabled:true;post.lensDirtIntensity:1",
            "360 projection=projectionMode:1", "normals view=renderMode:1",
    };

    private static final AtomicReference<ViewportEvent.ViewportImage> last = new AtomicReference<>();
    private static volatile String error;
    private static volatile ViewportEvent.Phase phase;
    private static GLSLFractalizerController controller;
    private static FractalConfig config;
    private static String light;
    private static int w, h, samples;

    private record Pair(BufferedImage moving, BufferedImage truth, String how, double rate) {}
    private static final java.util.concurrent.atomic.AtomicInteger shownCount = new java.util.concurrent.atomic.AtomicInteger();

    public static void main(String[] args) throws Exception {
        String[] res = args[2].split("x");
        w = Integer.parseInt(res[0]); h = Integer.parseInt(res[1]);
        samples = Integer.parseInt(args[3]);
        light = args[4];
        File out = new File(args[1]);
        out.mkdirs();
        List<String> cases = new ArrayList<>(args.length > 5 ? List.of(args).subList(5, args.length) : List.of(CASES));

        CountDownLatch started = new CountDownLatch(1);
        Platform.startup(started::countDown);
        started.await();
        controller = new GLSLFractalizerController();
        controller.setViewportSize(w, h);
        boolean scenes = light.equals("scenes");
        if (!scenes) config = FractalConfigManager.load(new File(args[0]));
        controller.getViewport().setAutoRefine(false);
        controller.setViewportListener(new ViewportEvent.Listener() {
            @Override public void onImage(ViewportEvent.ViewportImage img) { last.set(img); shownCount.incrementAndGet(); }
            @Override public void onStatus(ViewportEvent.Status st) {
                phase = st.phase();
                if (phase == ViewportEvent.Phase.ERROR) error = st.message();
            }
        });
        CountDownLatch answered = new CountDownLatch(1);
        controller.getViewport().setReconstruction(true, e -> { error = e; answered.countDown(); });
        answered.await();
        if (error != null) { System.out.println("DLSS not available: " + error); System.exit(1); }

        if (scenes) { scenes(new File(args[0]), cases, args.length > 5, out); return; }
        String name = new File(args[0]).getName().replace(".frac", "") + "_" + light;
        System.out.printf(Locale.ROOT, "=== %s %dx%d%n%-24s %6s %6s %6s  %s%n", name, w, h, "effect", "size", "kept", "alike", "shown by");
        Pair base = measure("");
        int bad = 0;
        List<BufferedImage> rows = new ArrayList<>();
        rows.add(row("without effect", base));
        for (String c : cases) {
            String what = c.substring(0, c.indexOf('=')), set = c.substring(c.indexOf('=') + 1);
            Pair p;
            try { p = measure(set); } catch (IllegalArgumentException e) { System.out.printf("%-24s %s%n", what, e.getMessage()); continue; }
            double[] full = change(p.truth(), base.truth()), shown = change(p.moving(), base.moving());
            double ff = 0, ss = 0, fs = 0;
            for (int i = 0; i < full.length; i++) { ff += full[i] * full[i]; ss += shown[i] * shown[i]; fs += full[i] * shown[i]; }
            double size = Math.sqrt(ff / full.length), kept = fs / Math.max(1e-9, ff), alike = fs / Math.max(1e-9, Math.sqrt(ff * ss));
            boolean measurable = size >= 1.5, ok = !measurable || kept > 0.7 && alike > 0.7;
            if (!ok) bad++;
            System.out.printf(Locale.ROOT, "%-24s %6.1f %6.2f %6.2f  %s%s%n", what, size, kept, alike, p.how(),
                    !measurable ? "   (changes nothing here)" : ok ? "" : "   <-- LOST");
            rows.add(row(what + (measurable ? String.format(Locale.ROOT, "   kept %.2f, alike %.2f", kept, alike) : "   (nothing)"), p));
        }
        sheets(rows, out, name);
        System.out.println(bad == 0 && error == null ? "PASS" : "FAIL: " + bad + " effects lost" + (error == null ? "" : ", " + error));
        System.out.flush();
        controller.close();
        System.exit(bad == 0 && error == null ? 0 : 1);
    }

    /** Every preset of a folder: moving against full, over 3x3 blocks, in 255ths. */
    private static void scenes(File dir, List<String> parts, boolean some, File out) throws Exception {
        File[] files = dir.listFiles((d, n) -> n.endsWith(".frac") && (!some || parts.stream().anyMatch(n::contains)));
        java.util.Arrays.sort(files);
        light = "asis";
        List<BufferedImage> rows = new ArrayList<>();
        int bad = 0;
        System.out.printf("%-24s %8s %8s %8s  %s%n", "scene", "off by", "drift", "images/s", "shown by");
        for (File f : files) {
            config = FractalConfigManager.load(f);
            Pair p = measure("");
            double[] d = change(p.moving(), p.truth());
            double sum = 0, mean = 0;
            for (double v : d) { sum += v * v; mean += v; }
            double rms = Math.sqrt(sum / d.length);
            mean /= d.length;
            boolean dlss = p.how().startsWith("DLSS"), ok = !dlss || rms < 14 && Math.abs(mean) < 4;
            if (!ok) bad++;
            String n = f.getName().replace(".frac", "");
            System.out.printf(Locale.ROOT, "%-24s %8.1f %8.1f %8.1f  %s%s%n", n, rms, mean, p.rate(), p.how(), ok ? "" : "   <-- LOOK");
            System.out.flush();
            ImageIO.write(p.moving(), "png", new File(out, n + "_moving.png"));
            ImageIO.write(p.truth(), "png", new File(out, n + "_full.png"));
            rows.add(row(String.format(Locale.ROOT, "%s   off by %.1f", n, rms), p));
        }
        sheets(rows, out, "scenes" + (some ? "_" + parts.get(0) : ""));
        System.out.println(bad == 0 && error == null ? "PASS" : "LOOK AT " + bad + (error == null ? "" : ", " + error));
        System.out.flush();
        controller.close();
        System.exit(bad == 0 && error == null ? 0 : 1);
    }

    private static void sheets(List<BufferedImage> rows, File out, String name) throws Exception {
        for (int page = 0; page * 12 < rows.size(); page++) {
            List<BufferedImage> r = rows.subList(page * 12, Math.min(rows.size(), page * 12 + 12));
            BufferedImage sheet = new BufferedImage(r.get(0).getWidth() * 2, r.get(0).getHeight() * ((r.size() + 1) / 2), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = sheet.createGraphics();
            for (int i = 0; i < r.size(); i++) g.drawImage(r.get(i), i % 2 * r.get(i).getWidth(), i / 2 * r.get(i).getHeight(), null);
            g.dispose();
            ImageIO.write(sheet, "png", new File(out, name + "_" + (page + 1) + ".png"));
        }
    }

    /** The scene as saved with {@code set} on top: what a move shows, and the full render there. */
    private static Pair measure(String set) throws Exception {
        controller.setFractalType(config.getFractalTypeEnum());       // fresh parameters: nothing of the case before
        AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
        config.applyTo(params);
        DeepZoomLab.params = params;
        var post = controller.getEngine().getPostProcessParams();
        post.copyFrom(new org.fractalizer.engine.GLSLEngine.PostProcessParams());
        post.copyFrom(config.postProcess);
        controller.updatePaletteTexture(params.getCustomGradient());
        if (!light.equals("asis")) params.setPathTracingEnabled(light.equals("traced"));
        String env = config.effects.envMap;
        for (String kv : set.isEmpty() ? new String[0] : set.split(";")) {
            String key = kv.substring(0, kv.indexOf(':')), value = kv.substring(kv.indexOf(':') + 1);
            if (key.equals("env")) env = value;
            else if (key.equals("focus")) params.setFocalDistance((float) (Double.parseDouble(value) * surface()));
            else if (key.startsWith("post.")) {
                Field f = post.getClass().getField(key.substring(5));
                if (f.getType() == boolean.class) f.setBoolean(post, Boolean.parseBoolean(value));
                else if (f.getType() == int.class) f.setInt(post, Integer.parseInt(value));
                else f.setFloat(post, Float.parseFloat(value));
            } else DeepZoomLab.applyVariant(key, value);
        }
        controller.applyEnvironmentMap(env);

        Camera cam = params.getCamera();
        float[] q = cam.getQuaternion().clone();
        Pair p = shoot(cam, q);
        // a program still being built when the look around ended: once more, now that it is there
        for (int i = 0; i < 3 && p.how().contains("compiling"); i++) p = shoot(cam, q);
        return p;
    }

    private static Pair shoot(Camera cam, float[] q) throws Exception {
        controller.getEngine().postAndWait(() -> { });       // an image of the case before may be on its way
        CountDownLatch passed = new CountDownLatch(1);
        Platform.runLater(passed::countDown);
        passed.await();
        last.set(null);
        long t0 = System.nanoTime();
        while (System.nanoTime() - t0 < 25e9) {          // its programs, as the app builds them
            Platform.runLater(controller::requestRender);
            Thread.sleep(120);
            var i = last.get();
            if (i != null && phase != ViewportEvent.Phase.COMPILING && i.frame().dlss() != ViewportEvent.Dlss.OFF
                    && !(i.frame().dlss() == ViewportEvent.Dlss.PAUSED && i.frame().dlssNote().startsWith("compiling"))) break;
        }
        CountDownLatch done = new CountDownLatch(1);
        shownCount.set(0);
        long start = System.nanoTime();
        Platform.runLater(() -> new AnimationTimer() {   // a look around that ends where it began
            @Override public void handle(long now) {
                double t = (System.nanoTime() - start) / 0.9e9;
                cam.setQuaternion(q[0], q[1], q[2], q[3]);
                if (t < 1) cam.rotate((float) (4 * (1 - t)), 0f);
                controller.requestRender();
                if (t >= 1) { stop(); done.countDown(); }
            }
        }.start());
        done.await(20, TimeUnit.SECONDS);
        double rate = shownCount.get() / ((System.nanoTime() - start) / 1e9);
        Thread.sleep(450);
        var img = last.get();
        BufferedImage truth = controller.renderStill(w, h, samples, () -> false);
        controller.restoreViewportSize();
        var f = img.frame();
        String how = f.dlss() == ViewportEvent.Dlss.ACTIVE ? "DLSS from " + f.width() + "x" + f.height() : "ordinary preview (" + f.dlssNote() + ")";
        BufferedImage shown = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        byte[] b = img.bgra();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = 4 * (y * img.height() / h * img.width() + x * img.width() / w);
            shown.setRGB(x, y, (b[i + 2] & 255) << 16 | (b[i + 1] & 255) << 8 | b[i] & 255);
        }
        return new Pair(shown, truth, how, rate);
    }

    private static double surface = -1;
    private static double surface() throws Exception {
        if (surface <= 0) {
            controller.renderStill(32, 18, 1, () -> false);
            controller.restoreViewportSize();
            surface = PrecisionLab.centreDistance(controller);
            if (!(surface > 0)) surface = 2;
        }
        return surface;
    }

    /** a - b, averaged over 3x3 blocks: the noise of a few samples is no effect. */
    private static double[] change(BufferedImage a, BufferedImage b) {
        int W = w / 3, H = h / 3;
        double[] d = new double[W * H * 3];
        for (int y = 0; y < H * 3; y++) for (int x = 0; x < W * 3; x++) {
            int p = a.getRGB(x, y), q = b.getRGB(x, y), i = (y / 3 * W + x / 3) * 3;
            for (int c = 0; c < 3; c++) d[i + c] += ((p >> 8 * c & 255) - (q >> 8 * c & 255)) / 9.0;
        }
        return d;
    }

    private static BufferedImage row(String text, Pair p) {
        int W = 480, H = W * h / w;
        BufferedImage r = new BufferedImage(2 * W + 12, H + 26, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = r.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(p.moving(), 0, 22, W, H, null);
        g.drawImage(p.truth(), W + 4, 22, W, H, null);
        g.setColor(Color.WHITE);
        g.drawString(text + "   |  left: shown while moving (" + p.how() + "), right: full render", 4, 15);
        g.dispose();
        return r;
    }
}
