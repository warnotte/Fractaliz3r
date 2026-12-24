package org.fractalizer.test;

import javafx.application.Platform;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.export.ImageOptions;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.ui.GLSLFractalizerController;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;

/**
 * What an exported PNG can hold beyond its colours, on the GPU. For each scene: the ordinary
 * image; the same with a transparent background (where the scene covers the whole pixel, the
 * colour must be the ordinary one); the same in 16 bits (its high part must be the 8-bit image);
 * and the scene read back from the image and exported again (must be the same image).
 *
 *   -Dexec.args="out/imageoptions 960x540 32 presets/HYBRID_BOXBULB.frac presets/CORAL.frac"
 *   Before the scenes: "adaptive" keeps adaptive sampling as the preset has it on, "360" exports
 *   panoramas. Over 4096 pixels the image is made of tiles, the same check then covers them.
 *
 * The film grain follows the clock and is switched off. Pixels within three of the cut-out's edge
 * or of the image's border are left out of the colour comparison: sharpening and the colour fringe
 * read their neighbours, sky in one image and nothing in the other. One level of difference is let
 * through when a scene is exported again: photons are added in an order the GPU chooses.
 */
public class ImageOptionsProbe {

    public static void main(String[] a) throws Exception {
        File out = new File(a.length > 0 ? a[0] : "out/imageoptions");
        String[] size = (a.length > 1 ? a[1] : "960x540").split("x");
        int samples = a.length > 2 ? Integer.parseInt(a[2]) : 32;
        out.mkdirs();
        CountDownLatch up = new CountDownLatch(1);
        Platform.startup(up::countDown);
        up.await();
        GLSLFractalizerController c = new GLSLFractalizerController();
        c.setExportSize(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
        boolean ok = true;
        java.util.List<String> scenes = new java.util.ArrayList<>(java.util.Arrays.asList(a).subList(Math.min(3, a.length), a.length));
        adaptive = scenes.remove("adaptive");
        panorama = scenes.remove("360");
        if (scenes.isEmpty()) scenes.add("presets/HYBRID_BOXBULB.frac");
        for (String path : scenes) {
            File preset = new File(path);
            String name = preset.getName().replace(".frac", "");
            String scene = FractalConfigManager.toImageText(show(c, preset));
            File plain = export(c, out, name + "_plain", samples, new ImageOptions(false, false, scene));
            File clear = export(c, out, name + "_transparent", samples, new ImageOptions(true, false, null));
            File deep = export(c, out, name + "_16bit", samples, new ImageOptions(false, true, null));
            export(c, out, name + "_transparent_16bit", samples, new ImageOptions(true, true, null));
            show(c, plain);
            File again = export(c, out, name + "_again", samples, new ImageOptions(false, false, scene));

            Raster p = ImageIO.read(plain).getRaster(), g = ImageIO.read(again).getRaster();
            BufferedImage t = ImageIO.read(clear), d = ImageIO.read(deep);
            int w = p.getWidth(), h = p.getHeight(), full = 0, empty = 0, worst = 0, off = 0, worst16 = 0, other = 0;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int alpha = t.getRaster().getSample(x, y, 3);
                if (alpha == 0) empty++;
                if (alpha == 255) full++;
                int diff = 0;
                boolean whole = alpha == 255 && inside(t.getRaster(), x, y);
                for (int b = 0; b < 3; b++) {
                    int v = p.getSample(x, y, b);
                    if (whole) diff = Math.max(diff, Math.abs(v - t.getRaster().getSample(x, y, b)));
                    worst16 = Math.max(worst16, Math.abs(v - (d.getRaster().getSample(x, y, b) >> 8)));
                    if (Math.abs(v - g.getSample(x, y, b)) > 1) other++;
                }
                if (diff > 1) off++;
                worst = Math.max(worst, diff);
            }
            boolean good = off == 0 && worst16 <= 2 && other == 0;
            ok &= good;
            System.out.printf(Locale.ROOT, "%-22s %s  covered %.1f%%, empty %.1f%%, edges %.1f%% | whole pixels off by more than 1: %d (worst %d) | 16 bits against 8: %d | from its own image: %d values differ | KB %d, %d, %d%n",
                    name, good ? "PASS" : "FAIL", 100.0 * full / (w * h), 100.0 * empty / (w * h), 100.0 * (w * h - full - empty) / (w * h), off, worst, worst16, other,
                    plain.length() >> 10, clear.length() >> 10, deep.length() >> 10);
        }
        System.out.println("RESULT: " + (ok ? "ALL PASS" : "FAIL") + "  -> " + out.getAbsolutePath());
        System.exit(ok ? 0 : 1);
    }

    private static boolean adaptive, panorama;

    /** Whether the scene covers every pixel within three of this one. */
    private static boolean inside(Raster cut, int x, int y) {
        if (x < 3 || y < 3 || x >= cut.getWidth() - 3 || y >= cut.getHeight() - 3) return false;
        for (int j = -3; j <= 3; j++) for (int i = -3; i <= 3; i++) if (cut.getSample(x + i, y + j, 3) != 255) return false;
        return true;
    }

    private static FractalConfig show(GLSLFractalizerController c, File file) throws Exception {
        FractalConfig config = FractalConfigManager.load(file);
        if (config.postProcess != null) config.postProcess.filmGrainEnabled = false;
        AbstractFractalParams params = config.toFreshParams();
        if (!adaptive) params.setAdaptiveSampling(false);
        else { params.setAdaptiveSampling(true); params.setMinAdaptiveSamples(8); }
        if (panorama) params.setProjectionMode(AbstractFractalParams.PROJECTION_360_EQUIRECTANGULAR);
        c.replaceParams(params);
        c.updatePaletteTexture(params.getCustomGradient());
        c.applyEnvironmentMap(config.effects.envMap);
        if (config.postProcess != null) c.getEngine().getPostProcessParams().copyFrom(config.postProcess);
        else c.getEngine().getPostProcessParams().reset();
        return config;
    }

    private static File export(GLSLFractalizerController c, File out, String name, int samples, ImageOptions options) throws Exception {
        File file = new File(out, name + ".png");
        c.exportImage(file, samples, options, p -> { }, () -> false).get();
        return file;
    }
}
