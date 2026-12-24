package org.fractalizer.export;

import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.*;

class ExportImageTest {

    private static int[] pixel(ExportImage image, int x, int y) { return image.image().getRaster().getPixel(x, y, (int[]) null); }

    @Test
    void coloursAreCutAndAlphaIsRounded() {
        float[] one = {0.5f, 1.2f, -1f, 0.999f};
        ExportImage plain = new ExportImage(1, 1, ImageOptions.PLAIN);
        plain.put(one, 0, 0, 1, 1);
        assertArrayEquals(new int[]{127, 255, 0}, pixel(plain, 0, 0));

        ExportImage clear = new ExportImage(1, 1, new ImageOptions(true, false, null));
        clear.put(one, 0, 0, 1, 1);
        assertArrayEquals(new int[]{127, 255, 0, 255}, pixel(clear, 0, 0));

        ExportImage deep = new ExportImage(1, 1, new ImageOptions(true, true, null));
        deep.put(one, 0, 0, 1, 1);
        assertArrayEquals(new int[]{32767, 65535, 0, 65469}, pixel(deep, 0, 0));
    }

    @Test
    void tilesLandWhereTheyBelong() {
        for (boolean deep : new boolean[]{false, true}) {
            ExportImage image = new ExportImage(3, 2, new ImageOptions(false, deep, null));
            image.put(new float[]{1, 0, 0, 1, 0, 1, 0, 1}, 1, 1, 2, 1);
            int max = deep ? 65535 : 255;
            assertArrayEquals(new int[]{0, 0, 0}, pixel(image, 0, 1));
            assertArrayEquals(new int[]{max, 0, 0}, pixel(image, 1, 1));
            assertArrayEquals(new int[]{0, max, 0}, pixel(image, 2, 1));
        }
    }

    @Test
    void aJpegTakesNoneOfIt() {
        ImageOptions all = new ImageOptions(true, true, "{}");
        assertSame(ImageOptions.PLAIN, all.in(new File("a.JPG")));
        assertSame(ImageOptions.PLAIN, all.in(new File("a.jpeg")));
        assertSame(all, all.in(new File("a.png")));
    }
}
