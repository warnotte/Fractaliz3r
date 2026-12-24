package org.fractalizer.export;

import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferUShort;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;

/**
 * The picture an export fills, whole or tile by tile, from the display pass's floats: 8 or 16
 * bits per channel, with or without alpha. Colours are cut, not rounded, since the display pass
 * dithers for that; alpha is rounded, it is not dithered.
 */
public final class ExportImage {

    private final BufferedImage image;
    private final int width, bands;
    private final boolean alpha;
    private final short[] deep;     // the 16-bit image's own samples, null in 8 bits

    public ExportImage(int width, int height, ImageOptions options) {
        this.width = width;
        this.alpha = options.transparent();
        this.bands = alpha ? 4 : 3;
        if (options.deep()) {
            WritableRaster raster = Raster.createInterleavedRaster(DataBuffer.TYPE_USHORT, width, height, bands, null);
            image = new BufferedImage(new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), alpha, false,
                    alpha ? Transparency.TRANSLUCENT : Transparency.OPAQUE, DataBuffer.TYPE_USHORT), raster, false, null);
            deep = ((DataBufferUShort) raster.getDataBuffer()).getData();
        } else {
            image = new BufferedImage(width, height, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
            deep = null;
        }
    }

    /** Copy a {@code w x h} tile of RGBA floats, top row first, to (left, top). */
    public void put(float[] rgba, int left, int top, int w, int h) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = (y * w + x) * 4;
                if (deep != null) {
                    int o = ((top + y) * width + left + x) * bands;
                    for (int c = 0; c < 3; c++) deep[o + c] = (short) level(rgba[i + c], 65535, 0f);
                    if (alpha) deep[o + 3] = (short) level(rgba[i + 3], 65535, 0.5f);
                } else {
                    int rgb = level(rgba[i], 255, 0f) << 16 | level(rgba[i + 1], 255, 0f) << 8 | level(rgba[i + 2], 255, 0f);
                    image.setRGB(left + x, top + y, alpha ? level(rgba[i + 3], 255, 0.5f) << 24 | rgb : rgb);
                }
            }
        }
    }

    private static int level(float v, int max, float round) { return Math.max(0, Math.min(max, (int) (v * max + round))); }

    public BufferedImage image() { return image; }
}
