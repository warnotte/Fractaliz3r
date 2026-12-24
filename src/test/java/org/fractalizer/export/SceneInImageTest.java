package org.fractalizer.export;

import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.util.ImageWriterHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** An exported PNG gives its scene back whole, and gives away nothing but the scene. */
class SceneInImageTest {

    @TempDir Path dir;

    private File png(String name, String scene, boolean is360, ImageOptions options) throws IOException {
        File file = dir.resolve(name).toFile();
        ExportImage image = new ExportImage(8, 4, options);
        float[] pixels = new float[8 * 4 * 4];
        Arrays.fill(pixels, 0.5f);
        image.put(pixels, 0, 0, 8, 4);
        ImageWriterHelper.writeImage(image.image(), file, is360, scene);
        return file;
    }

    @Test
    void everyShippedPresetComesBackFromItsImage() throws Exception {
        File[] presets = new File("presets").listFiles((d, n) -> n.endsWith(".frac"));
        assertNotNull(presets);
        assertTrue(presets.length > 60);
        for (File preset : presets) {
            FractalConfig config = FractalConfigManager.load(preset);
            String text = FractalConfigManager.toImageText(config);
            File file = png(preset.getName() + ".png", text, false, ImageOptions.PLAIN);
            assertEquals(text, SceneInImage.read(file), preset.getName());
            assertEquals(FractalConfigManager.toJson(config), FractalConfigManager.toJson(FractalConfigManager.load(file)), preset.getName());
        }
    }

    @Test
    void aLongSceneIsNotCut() throws Exception {
        StringBuilder long1 = new StringBuilder("{\"note\":\"é→");
        for (int i = 0; i < 200_000; i++) long1.append(i);
        String scene = long1.append("\"}").toString();
        assertEquals(scene, SceneInImage.read(png("long.png", scene, false, ImageOptions.PLAIN)));
    }

    @Test
    void itSitsBesideThe360TextAndInEveryKindOfPng() throws Exception {
        File pano = png("pano.png", "{}", true, ImageOptions.PLAIN);
        assertEquals("{}", SceneInImage.read(pano));
        assertTrue(new String(Files.readAllBytes(pano.toPath()), StandardCharsets.ISO_8859_1).contains("equirectangular"));
        for (boolean transparent : new boolean[]{false, true}) for (boolean deep : new boolean[]{false, true}) {
            File file = png("k" + transparent + deep + ".png", "{}", false, new ImageOptions(transparent, deep, "{}"));
            assertEquals("{}", SceneInImage.read(file));
            BufferedImage back = ImageIO.read(file);
            assertEquals(transparent, back.getColorModel().hasAlpha());
            assertEquals(deep ? 16 : 8, back.getColorModel().getComponentSize(0));
        }
    }

    @Test
    void anImageWithoutASceneSaysSo() throws Exception {
        File bare = png("bare.png", null, true, ImageOptions.PLAIN);
        assertNull(SceneInImage.read(bare));
        String said = assertThrows(IOException.class, () -> FractalConfigManager.load(bare)).getMessage();
        assertTrue(said.contains("does not hold its scene"), said);

        byte[] whole = Files.readAllBytes(png("cut.png", "{}", false, ImageOptions.PLAIN).toPath());
        Path cut = dir.resolve("cut2.png");
        for (int length : new int[]{8, 11, 30, 45, 60}) {
            Files.write(cut, Arrays.copyOf(whole, length));
            assertNull(SceneInImage.read(cut.toFile()), "a file cut at " + length);
        }
    }

    @Test
    void theImageNamesTheSkyAndNotTheFolderItIsIn() throws Exception {
        FractalConfig config = FractalConfigManager.load(new File("presets/CORAL.frac"));
        config.effects.envMap = "C:\\Users\\someone\\Pictures\\dusk.hdr";
        String text = FractalConfigManager.toImageText(config);
        assertFalse(text.contains("someone"));
        assertTrue(text.contains("dusk.hdr"));
        assertEquals("C:\\Users\\someone\\Pictures\\dusk.hdr", config.effects.envMap, "the scene itself is left as it was");

        // and one that someone else made cannot send this machine to a place of its choosing
        File other = png("other.png", FractalConfigManager.toJson(config).replace("C:\\\\Users", "\\\\\\\\host"), false, ImageOptions.PLAIN);
        assertEquals("dusk.hdr", FractalConfigManager.load(other).effects.envMap);
        assertEquals("a.hdr", SceneInImage.nameOnly("/home/x/a.hdr"));
        assertNull(SceneInImage.nameOnly(null));
    }
}
