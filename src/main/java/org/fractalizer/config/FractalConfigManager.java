package org.fractalizer.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.fractalizer.export.SceneInImage;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Manages save/load of fractal configurations.
 * Uses Gson for clean JSON serialization.
 */
public class FractalConfigManager {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .serializeNulls()
            .create();

    /**
     * Save configuration to a file.
     *
     * @param config The configuration to save
     * @param file   The target file
     * @throws IOException If writing fails
     */
    public static void save(FractalConfig config, File file) throws IOException {
        String json = GSON.toJson(config);
        Files.writeString(file.toPath(), json, StandardCharsets.UTF_8);
    }

    /**
     * Load configuration from a file: a .frac, or an image exported with its scene inside.
     *
     * @param file The source file
     * @return The loaded configuration
     * @throws IOException If reading fails, or the image holds no scene
     */
    public static FractalConfig load(File file) throws IOException {
        if (SceneInImage.isPng(file)) {
            String scene = SceneInImage.read(file);
            if (scene == null) throw new IOException("this image does not hold its scene. Only a PNG exported with \"Keep the scene in the image\" does, "
                    + "and sites or messengers that write the picture again remove it.");
            FractalConfig config = GSON.fromJson(scene, FractalConfig.class);
            // An image comes from anywhere: it may name an environment map, not point at a place on this machine or a network.
            if (config != null && config.effects != null) config.effects.envMap = SceneInImage.nameOnly(config.effects.envMap);
            return config;
        }
        String json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        return GSON.fromJson(json, FractalConfig.class);
    }

    /** The text an exported image keeps of a scene: the .frac's, but for the environment map,
     *  of which it keeps the name and not the folder. */
    public static String toImageText(FractalConfig config) {
        String full = config.effects.envMap;
        config.effects.envMap = SceneInImage.nameOnly(full);
        try { return GSON.toJson(config); }
        finally { config.effects.envMap = full; }
    }

    /**
     * Convert configuration to JSON string.
     */
    public static String toJson(FractalConfig config) {
        return GSON.toJson(config);
    }

    /**
     * Parse configuration from JSON string.
     */
    public static FractalConfig fromJson(String json) {
        return GSON.fromJson(json, FractalConfig.class);
    }

    /**
     * Get the recommended file extension.
     */
    public static String getFileExtension() {
        return ".frac";
    }

    /**
     * Get file filter description for dialogs.
     */
    public static String getFileFilterDescription() {
        return "Fractal Configuration (*.frac)";
    }
}
