package org.fractalizer.ui.panels;

import javafx.geometry.Insets;
import org.fractalizer.config.DataDirs;
import javafx.scene.control.*;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.Atmosphere;
import org.fractalizer.ui.components.EnhancedSlider;

import java.io.File;
import java.util.function.Supplier;

/**
 * Panel for environment map settings.
 * Allows loading HDRI images or configuring a dynamic procedural sky.
 */
public class EnvironmentPanel extends ScrollPane implements Refreshable {

    private final GLSLEngine engine;
    private final Supplier<AbstractFractalParams> paramsSupplier;
    private final Runnable onUpdate;
    private boolean suppressRender = false;
    private Runnable onSceneChanged;

    private Label statusLabel;
    private EnhancedSlider rotationSlider;
    private EnhancedSlider lightingMixSlider;
    
    // Procedural Sky controls
    private ComboBox<String> skyTypeCombo;
    private EnhancedSlider cloudDensitySlider;
    private EnhancedSlider skySpeedSlider; // Variation
    private EnhancedSlider skyTimeSlider;
    private EnhancedSlider skyParallaxSlider;
    
    // Volumetric Fog controls
    private CheckBox fogEnabledCheck;
    private EnhancedSlider fogDensitySlider;
    private ColorPicker fogColorPicker;
    private EnhancedSlider fogScatteringSlider;
    private EnhancedSlider fogStepsSlider;
    private CheckBox fogHaloCheck;

    // Ocean controls
    private CheckBox oceanEnabledCheck;
    private EnhancedSlider oceanHeightSlider;
    private ColorPicker oceanColorPicker;
    private EnhancedSlider oceanWaveScaleSlider;
    private EnhancedSlider oceanWaveHeightSlider;
    private EnhancedSlider oceanSpeedSlider;
    private EnhancedSlider oceanTimeSlider;
    private EnhancedSlider oceanClaritySlider;

    public EnvironmentPanel(GLSLEngine engine, Supplier<AbstractFractalParams> paramsSupplier, Runnable onUpdate) {
        this.engine = engine;
        this.paramsSupplier = paramsSupplier;
        this.onUpdate = onUpdate;

        setContent(createContent());
        setFitToWidth(true);
    }

    private VBox createContent() {
        VBox panel = new VBox(10);
        panel.setPadding(new Insets(10));

        // Status
        statusLabel = new Label("Using procedural sky");
        statusLabel.setStyle("-fx-font-style: italic;");

        Button loadButton = new Button("Load HDRI...");
        loadButton.setMaxWidth(Double.MAX_VALUE);
        loadButton.setOnAction(e -> loadEnvironmentMap());

        Button clearButton = new Button("Use Procedural Sky");
        clearButton.setMaxWidth(Double.MAX_VALUE);
        clearButton.setOnAction(e -> {
            engine.clearEnvironmentMap();
            statusLabel.setText("Using procedural sky");
            onUpdate.run();
        });

        HBox buttonBox = new HBox(5, loadButton, clearButton);

        rotationSlider = new EnhancedSlider("HDRI Rotation", 0, 360, 0, true);
        rotationSlider.showTickMarks(true);
        rotationSlider.setMajorTickUnit(90);
        rotationSlider.setOnAction(v -> {
            engine.setEnvRotation((float) Math.toRadians(v));
            onUpdate.run();
        });

        lightingMixSlider = new EnhancedSlider("Lighting Mix %", 0, 100, 50, true);
        lightingMixSlider.showTickMarks(true);
        lightingMixSlider.setMajorTickUnit(25);
        lightingMixSlider.setOnAction(v -> {
            engine.setEnvLightingMix((float) (v / 100.0));
            onUpdate.run();
        });

        // Procedural Sky Section

        // Sky Type
        HBox typeBox = new HBox(10);
        Label typeLabel = new Label("Type:");
        skyTypeCombo = new ComboBox<>();
        skyTypeCombo.getItems().addAll("Clouds", "Deep Space (Legacy)", "Ocean", "Studio", "Deep Space (Cinematic)", "Deep Space (Ultra)", "Aurora");
        skyTypeCombo.setValue("Deep Space (Legacy)");
        skyTypeCombo.setMaxWidth(Double.MAX_VALUE);
        skyTypeCombo.setOnAction(e -> {
            if (!suppressRender) {
                getParams().setSkyType(skyTypeCombo.getSelectionModel().getSelectedIndex());
                onUpdate.run();
            }
        });
        typeBox.getChildren().addAll(typeLabel, skyTypeCombo);

        cloudDensitySlider = new EnhancedSlider("Density", 0, 1, 0.5, false);
        cloudDensitySlider.setPrecision(2);
        cloudDensitySlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setCloudDensity(v.floatValue());
                onUpdate.run();
            }
        });

        skySpeedSlider = new EnhancedSlider("Variation Scale", 0.1, 5.0, 1.0, false);
        skySpeedSlider.setPrecision(2);
        skySpeedSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setSkySpeed(v.floatValue());
                onUpdate.run();
            }
        });
        
        skyTimeSlider = new EnhancedSlider("Time (Animation)", 0, 100, 0.0, false);
        skyTimeSlider.setPrecision(2);
        skyTimeSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setSkyTime(v.floatValue());
                onUpdate.run();
            }
        });

        skyParallaxSlider = new EnhancedSlider("Parallax Strength", 0, 1, 0.25, false);
        skyParallaxSlider.setPrecision(2);
        skyParallaxSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setSkyParallax(v.floatValue());
                onUpdate.run();
            }
        });

        // Volumetric Fog Section
        
        fogEnabledCheck = new CheckBox("Enable Volumetric Fog");
        fogEnabledCheck.getStyleClass().add("bold-label");
        fogEnabledCheck.setOnAction(e -> {
            if (!suppressRender) {
                getParams().setVolumetricFogEnabled(fogEnabledCheck.isSelected());
                onUpdate.run();
            }
        });
        
        fogDensitySlider = new EnhancedSlider("Fog Density", 0, 1, 0.15, false);
        fogDensitySlider.setPrecision(2);
        fogDensitySlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setFogDensity(v.floatValue());
                onUpdate.run();
            }
        });
        
        HBox fogColorBox = new HBox(10);
        Label colorLabel = new Label("Fog Color:");
        fogColorPicker = new ColorPicker(javafx.scene.paint.Color.rgb(128, 153, 178));
        fogColorPicker.setMaxWidth(Double.MAX_VALUE);
        fogColorPicker.setOnAction(e -> {
            if (!suppressRender) {
                javafx.scene.paint.Color c = fogColorPicker.getValue();
                getParams().setFogColor((float) c.getRed(), (float) c.getGreen(), (float) c.getBlue());
                onUpdate.run();
            }
        });
        fogColorBox.getChildren().addAll(colorLabel, fogColorPicker);
        
        fogScatteringSlider = new EnhancedSlider("Scattering (Anisotropy)", -0.9, 0.9, 0.5, false);
        fogScatteringSlider.setPrecision(2);
        fogScatteringSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setFogScattering(v.floatValue());
                onUpdate.run();
            }
        });
        
        // The beam's halo: its light scattered by the fog scattered once more (path tracing)
        fogHaloCheck = new CheckBox("Beam halo (second scattering, path tracing)");
        fogHaloCheck.setOnAction(e -> {
            if (!suppressRender) {
                getParams().setFogHalo(fogHaloCheck.isSelected());
                onUpdate.run();
            }
        });

        fogStepsSlider = new EnhancedSlider("Quality (Samples)", 8, 64, 32, true);
        fogStepsSlider.showTickMarks(true);
        fogStepsSlider.setMajorTickUnit(8);
        fogStepsSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setFogSteps(v.intValue());
                onUpdate.run();
            }
        });

        // Ocean Section
        oceanEnabledCheck = new CheckBox("Enable Physical Ocean");
        oceanEnabledCheck.getStyleClass().add("bold-label");
        oceanEnabledCheck.setOnAction(e -> {
            if (!suppressRender) {
                getParams().setOceanEnabled(oceanEnabledCheck.isSelected());
                onUpdate.run();
            }
        });

        oceanHeightSlider = new EnhancedSlider("Water Height", -5, 5, -1, false);
        oceanHeightSlider.setPrecision(2);
        oceanHeightSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setOceanHeight(v.floatValue());
                onUpdate.run();
            }
        });

        HBox oceanColorBox = new HBox(10);
        oceanColorPicker = new ColorPicker(javafx.scene.paint.Color.rgb(13, 38, 77));
        oceanColorPicker.setMaxWidth(Double.MAX_VALUE);
        oceanColorPicker.setOnAction(e -> {
            if (!suppressRender) {
                javafx.scene.paint.Color c = oceanColorPicker.getValue();
                getParams().setOceanColor((float) c.getRed(), (float) c.getGreen(), (float) c.getBlue());
                onUpdate.run();
            }
        });
        oceanColorBox.getChildren().addAll(new Label("Water Color:"), oceanColorPicker);

        oceanWaveScaleSlider = new EnhancedSlider("Wave Scale", 0.1, 10, 2, false);
        oceanWaveScaleSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setOceanWaveScale(v.floatValue());
                onUpdate.run();
            }
        });

        oceanWaveHeightSlider = new EnhancedSlider("Wave Height", 0, 1, 0.1, false);
        oceanWaveHeightSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setOceanWaveHeight(v.floatValue());
                onUpdate.run();
            }
        });

        oceanSpeedSlider = new EnhancedSlider("Wave Speed", 0, 5, 1, false);
        oceanSpeedSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setOceanSpeed(v.floatValue());
                onUpdate.run();
            }
        });

        oceanTimeSlider = new EnhancedSlider("Wave Time (Anim)", 0, 100, 0, false);
        oceanTimeSlider.setPrecision(3);
        oceanTimeSlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setOceanTime(v.floatValue());
                onUpdate.run();
            }
        });

        oceanClaritySlider = new EnhancedSlider("Water Clarity", 0, 2, 0, false);
        oceanClaritySlider.setPrecision(3);
        javafx.scene.control.Tooltip.install(oceanClaritySlider, new javafx.scene.control.Tooltip(
            "How far light travels in the water before it is scattered (world units).\n"
            + "0 = opaque water, a tinted surface. Above 0 the path tracer refracts into the water\n"
            + "and sees what is under it; classic shading still draws the surface only."));
        oceanClaritySlider.setOnAction(v -> {
            if (!suppressRender) {
                getParams().setOceanClarity(v.floatValue());
                onUpdate.run();
            }
        });

        // Info
        Label infoLabel = new Label(
            "Procedural sky uses FBM noise clouds.\n" +
            "Volumetric fog creates rays of light (God Rays)."
        );
        infoLabel.getStyleClass().add("info-label");

        VBox hdriBox = new VBox(5, statusLabel, buttonBox, rotationSlider, lightingMixSlider);
        TitledPane hdriPane = new TitledPane("HDRI Environment Map", hdriBox);
        hdriPane.setExpanded(true);

        VBox skyBox = new VBox(5, typeBox, cloudDensitySlider, skySpeedSlider, skyTimeSlider, skyParallaxSlider);
        TitledPane skyPane = new TitledPane("Dynamic Procedural Sky", skyBox);
        skyPane.setExpanded(false);

        VBox oceanBox = new VBox(5, oceanEnabledCheck, oceanHeightSlider, oceanColorBox,
            oceanWaveScaleSlider, oceanWaveHeightSlider, oceanSpeedSlider, oceanTimeSlider, oceanClaritySlider);
        TitledPane oceanPane = new TitledPane("Physical Ocean (Raymarched)", oceanBox);
        oceanPane.setExpanded(false);

        VBox fogBox = new VBox(5, fogEnabledCheck, fogDensitySlider, fogColorBox,
            fogScatteringSlider, fogStepsSlider, fogHaloCheck, infoLabel);
        TitledPane fogPane = new TitledPane("Volumetric Fog & God Rays", fogBox);
        fogPane.setExpanded(false);

        // Ready-made atmospheres: a button places the sun in front of the camera, where it stands
        // now, and fills the air that shows its rays; the sliders below and the Lighting panel stay free.
        FlowPane atmospheres = new FlowPane(5, 5);
        for (Atmosphere atmosphere : Atmosphere.values()) {
            Button button = new Button(atmosphere.label);
            button.setOnAction(e -> {
                atmosphere.apply(getParams());
                refreshFog();
                if (onSceneChanged != null) onSceneChanged.run();
                onUpdate.run();
            });
            atmospheres.getChildren().add(button);
        }
        Label atmosphereInfo = new Label(
            "The sun goes in front of the camera and the air shows its rays.\n" +
            "For a camera inside a structure with openings; from outside the air is a veil."
        );
        atmosphereInfo.getStyleClass().add("info-label");
        TitledPane atmospherePane = new TitledPane("Atmosphere", new VBox(5, atmospheres, atmosphereInfo));
        atmospherePane.setExpanded(true);

        panel.getChildren().addAll(atmospherePane, hdriPane, skyPane, oceanPane, fogPane);

        return panel;
    }

    private void loadEnvironmentMap() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Load Environment Map");
        fileChooser.getExtensionFilters().addAll(
            new FileChooser.ExtensionFilter("Image Files", "*.png", "*.jpg", "*.jpeg", "*.hdr"),
            new FileChooser.ExtensionFilter("All Files", "*.*")
        );
        File hdri = DataDirs.of("hdri");
        if (hdri.isDirectory()) fileChooser.setInitialDirectory(hdri);

        File file = fileChooser.showOpenDialog(getScene().getWindow());
        if (file != null) {
            engine.loadEnvironmentMap(file.getAbsolutePath());
            statusLabel.setText("Loaded: " + file.getName());
            onUpdate.run();
        }
    }

    private AbstractFractalParams getParams() {
        return paramsSupplier.get();
    }

    /** What an atmosphere changes that other panels show (the sun, on the Lighting panel): told here. */
    public void setOnSceneChanged(Runnable onSceneChanged) {
        this.onSceneChanged = onSceneChanged;
    }

    /** The fog's controls as the scene has them. */
    private void refreshFog() {
        boolean before = suppressRender;
        suppressRender = true;
        try {
            AbstractFractalParams p = getParams();
            fogEnabledCheck.setSelected(p.isVolumetricFogEnabled());
            fogDensitySlider.setValue(p.getFogDensity());
            float[] fc = p.getFogColor();
            fogColorPicker.setValue(Refreshable.shown(fc[0], fc[1], fc[2]));
            fogScatteringSlider.setValue(p.getFogScattering());
        } finally {
            suppressRender = before;
        }
    }

    @Override
    public void refreshFromParams(boolean suppress) {
        this.suppressRender = suppress;
        try {
            AbstractFractalParams p = getParams();
            skyTypeCombo.getSelectionModel().select(p.getSkyType());
            cloudDensitySlider.setValue(p.getCloudDensity());
            skySpeedSlider.setValue(p.getSkySpeed());
            skyTimeSlider.setValue(p.getSkyTime());
            skyParallaxSlider.setValue(p.getSkyParallax());
            
            fogEnabledCheck.setSelected(p.isVolumetricFogEnabled());
            fogDensitySlider.setValue(p.getFogDensity());
            float[] fc = p.getFogColor();
            fogColorPicker.setValue(Refreshable.shown(fc[0], fc[1], fc[2]));
            fogScatteringSlider.setValue(p.getFogScattering());
            fogStepsSlider.setValue(p.getFogSteps());
            fogHaloCheck.setSelected(p.isFogHalo());

            oceanEnabledCheck.setSelected(p.isOceanEnabled());
            oceanHeightSlider.setValue(p.getOceanHeight());
            oceanColorPicker.setValue(Refreshable.shown(p.getOceanColorR(), p.getOceanColorG(), p.getOceanColorB()));
            oceanWaveScaleSlider.setValue(p.getOceanWaveScale());
            oceanWaveHeightSlider.setValue(p.getOceanWaveHeight());
            oceanSpeedSlider.setValue(p.getOceanSpeed());
            oceanTimeSlider.setValue(p.getOceanTime());
            oceanClaritySlider.setValue(p.getOceanClarity());

            // Re-sync engine state if needed (a panel built without an engine, as the tests build it, has no map to show)
            if (engine != null) {
                rotationSlider.setValue(Math.toDegrees(engine.getEnvRotation()));
                lightingMixSlider.setValue(engine.getEnvLightingMix() * 100.0);

                if (engine.isEnvMapLoaded()) {
                    statusLabel.setText("HDRI map loaded");
                } else {
                    statusLabel.setText("Using procedural sky");
                }
            }
        } finally {
            this.suppressRender = false;
        }
    }
}