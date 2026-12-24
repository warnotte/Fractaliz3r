package org.fractalizer.export;

import java.io.File;
import java.util.Locale;

/**
 * What an exported image holds beyond its colours. Only a PNG can hold any of it.
 *
 * @param transparent the scene alone: no sky, alpha is the part of each pixel it covers
 * @param deep        16 bits per channel in place of 8
 * @param scene       the scene to keep in the file ({@link SceneInImage}), or null for none
 */
public record ImageOptions(boolean transparent, boolean deep, String scene) {

    public static final ImageOptions PLAIN = new ImageOptions(false, false, null);

    /** These options as far as the format of {@code file} goes: a JPEG has none of them. */
    public ImageOptions in(File file) { return isJpeg(file) ? PLAIN : this; }

    public static boolean isJpeg(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".jpg") || name.endsWith(".jpeg");
    }
}
