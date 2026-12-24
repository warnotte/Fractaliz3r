package org.fractalizer.export;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.InflaterInputStream;

/**
 * The scene an exported PNG carries: the text of a .frac file, compressed, in an iTXt chunk of
 * its own, where every image program lets it be. Many sites and messengers write the pictures
 * they are sent again, and the scene is lost there.
 *
 * The chunks are read here rather than through ImageIO, which cuts a long text short.
 */
public final class SceneInImage {

    public static final String KEYWORD = "Fractaliz3r scene";

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    /** More than any scene: a file that claims more is not one of ours. */
    private static final int LIMIT = 64 << 20;

    private SceneInImage() {}

    public static boolean isPng(File file) throws IOException {
        try (InputStream in = Files.newInputStream(file.toPath())) { return Arrays.equals(in.readNBytes(PNG.length), PNG); }
    }

    /** The scene's text, or null when the image holds none. */
    public static String read(File png) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(png.toPath())))) {
            if (!Arrays.equals(in.readNBytes(PNG.length), PNG)) return null;
            while (true) {
                int length = in.readInt();
                String type = new String(in.readNBytes(4), StandardCharsets.ISO_8859_1);
                if (type.equals("IEND") || length < 0) return null;
                if (type.equals("iTXt") && length <= LIMIT) {
                    String scene = text(in.readNBytes(length));
                    if (scene != null) return scene;
                    in.skipNBytes(4);
                } else {
                    in.skipNBytes(length + 4L);     // and the chunk's checksum
                }
            }
        } catch (EOFException cut) {
            return null;
        }
    }

    /** An iTXt chunk's text when it is a scene: keyword, 0, compressed or not, method, language, 0, translated keyword, 0, text. */
    private static String text(byte[] chunk) throws IOException {
        byte[] key = (KEYWORD + "\0").getBytes(StandardCharsets.ISO_8859_1);
        if (chunk.length < key.length + 4 || !Arrays.equals(chunk, 0, key.length, key, 0, key.length)) return null;
        boolean compressed = chunk[key.length] == 1;
        int at = key.length + 2;
        for (int zeros = 0; zeros < 2; at++) {
            if (at >= chunk.length) return null;
            if (chunk[at] == 0) zeros++;
        }
        InputStream text = new ByteArrayInputStream(chunk, at, chunk.length - at);
        if (compressed) text = new InflaterInputStream(text);
        byte[] all = text.readNBytes(LIMIT + 1);
        return all.length > LIMIT ? null : new String(all, StandardCharsets.UTF_8);
    }

    /** A file's name without the folders before it, Windows' or not: an image is made to be
     *  given away, and a path tells whose machine it comes from. */
    public static String nameOnly(String path) {
        return path == null ? null : path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
    }
}
