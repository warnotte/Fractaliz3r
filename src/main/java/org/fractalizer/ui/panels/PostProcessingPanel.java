package org.fractalizer.ui.panels;

import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import org.fractalizer.engine.EngravingStyle;
import org.fractalizer.engine.GLSLEngine.PostProcessParams;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.ui.components.EnhancedSlider;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Panel for post-processing settings.
 * Controls bloom, chromatic aberration, vignette, film grain, etc.
 * Uses EnhancedSlider for professional control.
 */
public class PostProcessingPanel extends ScrollPane implements Refreshable {

    private final PostProcessParams params;
    private final Supplier<AbstractFractalParams> fractalParamsSupplier;
    private final Runnable onUpdate;
    private boolean suppressRender = false;

    // Tone mapping
    private ComboBox<String> toneMapCombo;
    private EnhancedSlider exposureSlider;
    private EnhancedSlider saturationSlider;
    
    // Color Grading
    private ComboBox<String> gradingCombo;
    private EnhancedSlider gradingIntensitySlider;

    // Bloom
    private CheckBox bloomCheck;
    private EnhancedSlider bloomIntensitySlider;
    private EnhancedSlider bloomThresholdSlider;
    private EnhancedSlider bloomRadiusSlider;

    // Lens Effects
    private CheckBox lensEffectsCheck;
    private EnhancedSlider lensDirtSlider;
    private EnhancedSlider starburstSlider;

    // Chromatic Aberration
    private CheckBox chromaticCheck;
    private EnhancedSlider chromaticIntensitySlider;

    // Vignette
    private CheckBox vignetteCheck;
    private EnhancedSlider vignetteIntensitySlider;
    private EnhancedSlider vignetteSoftnessSlider;

    // Film Grain
    private CheckBox filmGrainCheck;
    private EnhancedSlider filmGrainIntensitySlider;

    // Sharpening
    private CheckBox sharpenCheck;
    private EnhancedSlider sharpenIntensitySlider;

    // Engraving
    private CheckBox engraveCheck;
    private ColorPicker engraveInkPicker, engravePaperPicker;
    private EnhancedSlider engraveSpacingSlider, engraveInkSlider, engraveContrastSlider, engraveOutlineSlider, engraveReliefSlider, engraveTintSlider, engraveSkySlider;

    public PostProcessingPanel(PostProcessParams params, Supplier<AbstractFractalParams> fractalParamsSupplier, Runnable onUpdate) {
        this.params = params;
        this.fractalParamsSupplier = fractalParamsSupplier;
        this.onUpdate = onUpdate;

        setContent(createContent());
        setFitToWidth(true);
    }

    private VBox createContent() {
        VBox panel = new VBox(5);
        panel.setPadding(new Insets(10));

        TitledPane presetsPane = new TitledPane("Presets", createPresetsSection());
        presetsPane.setExpanded(true);

        TitledPane tonePane = new TitledPane("Tone Mapping & Color", createToneMappingSection());
        tonePane.setExpanded(true);

        TitledPane gradingPane = new TitledPane("Color Grading", createColorGradingSection());
        gradingPane.setExpanded(false);

        TitledPane bloomPane = new TitledPane("Bloom", createBloomSection());
        bloomPane.setExpanded(false);

        TitledPane lensPane = new TitledPane("Lens Effects", createLensEffectsSection());
        lensPane.setExpanded(false);

        TitledPane chromaticPane = new TitledPane("Chromatic Aberration", createChromaticAberrationSection());
        chromaticPane.setExpanded(false);

        TitledPane vignettePane = new TitledPane("Vignette", createVignetteSection());
        vignettePane.setExpanded(false);

        TitledPane grainPane = new TitledPane("Film Grain", createFilmGrainSection());
        grainPane.setExpanded(false);

        TitledPane sharpenPane = new TitledPane("Sharpening", createSharpeningSection());
        sharpenPane.setExpanded(false);

        TitledPane engravePane = new TitledPane("Engraving", createEngravingSection());
        engravePane.setExpanded(false);

        panel.getChildren().addAll(presetsPane, tonePane, gradingPane, bloomPane,
            lensPane, chromaticPane, vignettePane, grainPane, sharpenPane, engravePane);

        return panel;
    }

    private VBox createPresetsSection() {
        VBox section = new VBox(5);

        HBox presetButtons = new HBox(5);
        Button cinematicBtn = new Button("Cinematic");
        cinematicBtn.setOnAction(e -> {
            params.applyCinematicPreset();
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) {
                afp.setVolumetricFogEnabled(true);
                afp.setFogDensity(0.12f);
                afp.setFogColor(0.5f, 0.6f, 0.7f);
                afp.setFogScattering(0.6f);
                afp.setLensEffectsEnabled(true);
                afp.setLensDirtIntensity(params.lensDirtIntensity);
                afp.setStarburstIntensity(params.starburstIntensity);
            }
            refreshUI();
            onUpdate.run();
        });

        Button cleanBtn = new Button("Clean");
        cleanBtn.setOnAction(e -> {
            params.applyCleanPreset();
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) {
                afp.setVolumetricFogEnabled(false);
                afp.setLensEffectsEnabled(false);
                afp.setLensDirtIntensity(0.0f);
                afp.setStarburstIntensity(0.0f);
            }
            refreshUI();
            onUpdate.run();
        });

        Button vibrantBtn = new Button("Vibrant");
        vibrantBtn.setOnAction(e -> {
            params.applyVibrantPreset();
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) {
                afp.setVolumetricFogEnabled(true);
                afp.setFogDensity(0.25f);
                afp.setFogColor(0.8f, 0.6f, 0.4f);
                afp.setFogScattering(0.8f);
                afp.setLensEffectsEnabled(true);
                afp.setLensDirtIntensity(params.lensDirtIntensity);
                afp.setStarburstIntensity(params.starburstIntensity);
            }
            refreshUI();
            onUpdate.run();
        });

        Button resetBtn = new Button("Reset");
        resetBtn.setOnAction(e -> {
            params.reset();
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) {
                afp.setVolumetricFogEnabled(false);
                afp.setLensEffectsEnabled(false);
                afp.setLensDirtIntensity(0.0f);
                afp.setStarburstIntensity(0.0f);
            }
            refreshUI();
            onUpdate.run();
        });

        presetButtons.getChildren().addAll(cinematicBtn, cleanBtn, vibrantBtn, resetBtn);

        section.getChildren().addAll(presetButtons);
        return section;
    }

    private VBox createToneMappingSection() {
        VBox section = new VBox(5);

        // Tone map mode
        HBox toneMapBox = new HBox(10);
        Label modeLabel = new Label("Mode:");
        toneMapCombo = new ComboBox<>();
        toneMapCombo.getItems().addAll("ACES", "Reinhard", "Filmic", "None");
        toneMapCombo.setValue(getToneMapName(params.toneMapMode));
        toneMapCombo.setOnAction(e -> {
            params.toneMapMode = toneMapCombo.getSelectionModel().getSelectedIndex();
            onUpdate.run();
        });
        toneMapBox.getChildren().addAll(modeLabel, toneMapCombo);

        // Exposure
        exposureSlider = new EnhancedSlider("Exposure", 0.1, 3.0, params.exposure, false);
        exposureSlider.setPrecision(2);
        exposureSlider.setOnAction(v -> { params.exposure = v.floatValue(); onUpdate.run(); });

        // Saturation
        saturationSlider = new EnhancedSlider("Saturation", 0.0, 2.0, params.saturation, false);
        saturationSlider.setPrecision(2);
        saturationSlider.setOnAction(v -> { params.saturation = v.floatValue(); onUpdate.run(); });

        section.getChildren().addAll(toneMapBox, exposureSlider, saturationSlider);
        return section;
    }

    private VBox createColorGradingSection() {
        VBox section = new VBox(5);

        // Grading Style
        HBox styleBox = new HBox(10);
        Label styleLabel = new Label("Style:");
        gradingCombo = new ComboBox<>();
        gradingCombo.getItems().addAll("None", "Cinema (Teal/Orange)", "Vintage", "Matrix", "Neon", "Noir (B&W)");
        gradingCombo.getSelectionModel().select(params.colorGradingMode);
        gradingCombo.setOnAction(e -> {
            params.colorGradingMode = gradingCombo.getSelectionModel().getSelectedIndex();
            onUpdate.run();
        });
        styleBox.getChildren().addAll(styleLabel, gradingCombo);

        // Intensity
        gradingIntensitySlider = new EnhancedSlider("Intensity", 0.0, 1.0, params.colorGradingIntensity, false);
        gradingIntensitySlider.setPrecision(2);
        gradingIntensitySlider.setOnAction(v -> { params.colorGradingIntensity = v.floatValue(); onUpdate.run(); });

        section.getChildren().addAll(styleBox, gradingIntensitySlider);
        return section;
    }

    private VBox createBloomSection() {
        VBox section = new VBox(5);

        bloomCheck = new CheckBox("Bloom");
        bloomCheck.setSelected(params.bloomEnabled);
        bloomCheck.setOnAction(e -> {
            params.bloomEnabled = bloomCheck.isSelected();
            onUpdate.run();
        });

        bloomIntensitySlider = new EnhancedSlider("Intensity", 0.0, 2.0, params.bloomIntensity, false);
        bloomIntensitySlider.setPrecision(2);
        bloomIntensitySlider.setOnAction(v -> { params.bloomIntensity = v.floatValue(); onUpdate.run(); });

        bloomThresholdSlider = new EnhancedSlider("Threshold", 0.0, 3.0, params.bloomThreshold, false);
        bloomThresholdSlider.setPrecision(2);
        bloomThresholdSlider.setOnAction(v -> { params.bloomThreshold = v.floatValue(); onUpdate.run(); });

        bloomRadiusSlider = new EnhancedSlider("Radius (Blur Passes)", 1, 8, params.bloomRadius, true);
        bloomRadiusSlider.showTickMarks(true);
        bloomRadiusSlider.setMajorTickUnit(1);
        bloomRadiusSlider.setOnAction(v -> { params.bloomRadius = v.intValue(); onUpdate.run(); });

        section.getChildren().addAll(bloomCheck, bloomIntensitySlider, bloomThresholdSlider, bloomRadiusSlider);
        return section;
    }

    private VBox createLensEffectsSection() {
        VBox section = new VBox(5);

        lensEffectsCheck = new CheckBox("Lens Effects (JJ Abrams Style)");
        lensEffectsCheck.setSelected(params.lensEffectsEnabled);
        lensEffectsCheck.setOnAction(e -> {
            params.lensEffectsEnabled = lensEffectsCheck.isSelected();
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) afp.setLensEffectsEnabled(lensEffectsCheck.isSelected());
            onUpdate.run();
        });

        lensDirtSlider = new EnhancedSlider("Lens Dirt Intensity", 0.0, 2.0, params.lensDirtIntensity, false);
        lensDirtSlider.setPrecision(2);
        lensDirtSlider.setOnAction(v -> {
            params.lensDirtIntensity = v.floatValue();
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) afp.setLensDirtIntensity(v.floatValue());
            onUpdate.run();
        });

        starburstSlider = new EnhancedSlider("Starburst Intensity", 0.0, 1.0, params.starburstIntensity, false);
        starburstSlider.setPrecision(2);
        starburstSlider.setOnAction(v -> {
            params.starburstIntensity = v.floatValue();
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) afp.setStarburstIntensity(v.floatValue());
            onUpdate.run();
        });

        section.getChildren().addAll(lensEffectsCheck, lensDirtSlider, starburstSlider);
        return section;
    }

    private VBox createChromaticAberrationSection() {
        VBox section = new VBox(5);

        chromaticCheck = new CheckBox("Chromatic Aberration");
        chromaticCheck.setSelected(params.chromaticAberrationEnabled);
        chromaticCheck.setOnAction(e -> {
            params.chromaticAberrationEnabled = chromaticCheck.isSelected();
            onUpdate.run();
        });

        chromaticIntensitySlider = new EnhancedSlider("Intensity", 0.0, 0.02, params.chromaticAberrationIntensity, false);
        chromaticIntensitySlider.setPrecision(4);
        chromaticIntensitySlider.setOnAction(v -> { params.chromaticAberrationIntensity = v.floatValue(); onUpdate.run(); });

        section.getChildren().addAll(chromaticCheck, chromaticIntensitySlider);
        return section;
    }

    private VBox createVignetteSection() {
        VBox section = new VBox(5);

        vignetteCheck = new CheckBox("Vignette");
        vignetteCheck.setSelected(params.vignetteEnabled);
        vignetteCheck.setOnAction(e -> {
            params.vignetteEnabled = vignetteCheck.isSelected();
            onUpdate.run();
        });

        vignetteIntensitySlider = new EnhancedSlider("Intensity", 0.0, 1.0, params.vignetteIntensity, false);
        vignetteIntensitySlider.setPrecision(2);
        vignetteIntensitySlider.setOnAction(v -> { params.vignetteIntensity = v.floatValue(); onUpdate.run(); });

        vignetteSoftnessSlider = new EnhancedSlider("Softness", 0.0, 1.0, params.vignetteSoftness, false);
        vignetteSoftnessSlider.setPrecision(2);
        vignetteSoftnessSlider.setOnAction(v -> { params.vignetteSoftness = v.floatValue(); onUpdate.run(); });

        section.getChildren().addAll(vignetteCheck, vignetteIntensitySlider, vignetteSoftnessSlider);
        return section;
    }

    private VBox createFilmGrainSection() {
        VBox section = new VBox(5);

        filmGrainCheck = new CheckBox("Film Grain");
        filmGrainCheck.setSelected(params.filmGrainEnabled);
        filmGrainCheck.setOnAction(e -> {
            params.filmGrainEnabled = filmGrainCheck.isSelected();
            onUpdate.run();
        });

        filmGrainIntensitySlider = new EnhancedSlider("Intensity", 0.0, 0.1, params.filmGrainIntensity, false);
        filmGrainIntensitySlider.setPrecision(3);
        filmGrainIntensitySlider.setOnAction(v -> { params.filmGrainIntensity = v.floatValue(); onUpdate.run(); });

        section.getChildren().addAll(filmGrainCheck, filmGrainIntensitySlider);
        return section;
    }

    private VBox createSharpeningSection() {
        VBox section = new VBox(5);

        sharpenCheck = new CheckBox("Sharpening");
        sharpenCheck.setSelected(params.sharpenEnabled);
        sharpenCheck.setOnAction(e -> {
            params.sharpenEnabled = sharpenCheck.isSelected();
            onUpdate.run();
        });

        sharpenIntensitySlider = new EnhancedSlider("Intensity", 0.0, 1.0, params.sharpenIntensity, false);
        sharpenIntensitySlider.setPrecision(2);
        sharpenIntensitySlider.setOnAction(v -> { params.sharpenIntensity = v.floatValue(); onUpdate.run(); });

        section.getChildren().addAll(sharpenCheck, sharpenIntensitySlider);
        return section;
    }

    private VBox createEngravingSection() {
        VBox section = new VBox(5);

        engraveCheck = new CheckBox("Engraving");
        engraveCheck.setSelected(params.engraveEnabled);
        engraveCheck.setOnAction(e -> {
            params.engraveEnabled = engraveCheck.isSelected();
            onUpdate.run();
        });

        // Ready-made engravings: a button sets every setting below, ink and paper included.
        FlowPane styles = new FlowPane(5, 5);
        for (EngravingStyle style : EngravingStyle.values()) {
            Button button = new Button(style.label);
            button.setOnAction(e -> {
                style.apply(params);
                refreshUI();
                onUpdate.run();
            });
            styles.getChildren().add(button);
        }

        engraveInkPicker = new ColorPicker(color(params.engraveInkColor));
        engraveInkPicker.getStyleClass().add(ColorPicker.STYLE_CLASS_BUTTON);
        engraveInkPicker.setOnAction(e -> { params.engraveInkColor = rgb(engraveInkPicker.getValue()); onUpdate.run(); });
        engravePaperPicker = new ColorPicker(color(params.engravePaperColor));
        engravePaperPicker.getStyleClass().add(ColorPicker.STYLE_CLASS_BUTTON);
        engravePaperPicker.setOnAction(e -> { params.engravePaperColor = rgb(engravePaperPicker.getValue()); onUpdate.run(); });
        HBox colours = new HBox(8, new Label("Ink Colour"), engraveInkPicker, new Label("Paper"), engravePaperPicker);
        colours.setAlignment(javafx.geometry.Pos.CENTER_LEFT);

        engraveSpacingSlider = new EnhancedSlider("Line Spacing", 2.0, 16.0, params.engraveSpacing, false);
        engraveSpacingSlider.setPrecision(1);
        engraveSpacingSlider.setOnAction(v -> { params.engraveSpacing = v.floatValue(); onUpdate.run(); });

        engraveInkSlider = new EnhancedSlider("Ink", 0.2, 2.0, params.engraveInk, false);
        engraveInkSlider.setPrecision(2);
        engraveInkSlider.setOnAction(v -> { params.engraveInk = v.floatValue(); onUpdate.run(); });

        engraveContrastSlider = new EnhancedSlider("Contrast", 0.0, 1.5, params.engraveContrast, false);
        engraveContrastSlider.setPrecision(2);
        engraveContrastSlider.setOnAction(v -> { params.engraveContrast = v.floatValue(); onUpdate.run(); });

        engraveOutlineSlider = new EnhancedSlider("Outline", 0.0, 1.0, params.engraveOutline, false);
        engraveOutlineSlider.setPrecision(2);
        engraveOutlineSlider.setOnAction(v -> { params.engraveOutline = v.floatValue(); onUpdate.run(); });

        engraveReliefSlider = new EnhancedSlider("Follow Relief", 0.0, 2.0, params.engraveRelief, false);
        engraveReliefSlider.setPrecision(2);
        engraveReliefSlider.setOnAction(v -> { params.engraveRelief = v.floatValue(); onUpdate.run(); });

        engraveTintSlider = new EnhancedSlider("Colour Wash", 0.0, 1.0, params.engraveTint, false);
        engraveTintSlider.setPrecision(2);
        engraveTintSlider.setOnAction(v -> { params.engraveTint = v.floatValue(); onUpdate.run(); });

        engraveSkySlider = new EnhancedSlider("Background", 0.0, 1.0, params.engraveSky, false);
        engraveSkySlider.setPrecision(2);
        engraveSkySlider.setOnAction(v -> { params.engraveSky = v.floatValue(); onUpdate.run(); });

        section.getChildren().addAll(engraveCheck, styles, engraveSpacingSlider, engraveInkSlider, engraveContrastSlider, engraveOutlineSlider,
            engraveReliefSlider, engraveTintSlider, engraveSkySlider, colours);
        return section;
    }

    private static Color color(float[] c) {
        return c != null && c.length == 3 ? Color.color(clamp01(c[0]), clamp01(c[1]), clamp01(c[2])) : Color.BLACK;
    }

    private static double clamp01(float v) { return Math.max(0.0, Math.min(1.0, v)); }

    private static float[] rgb(Color c) {
        return new float[]{(float) c.getRed(), (float) c.getGreen(), (float) c.getBlue()};
    }

    private String getToneMapName(int mode) {
        return switch (mode) {
            case 0 -> "ACES";
            case 1 -> "Reinhard";
            case 2 -> "Filmic";
            default -> "None";
        };
    }

    /**
     * Refresh all UI controls from current params.
     */
    @Override
    public void refreshFromParams(boolean suppress) {
        this.suppressRender = suppress;
        try {
            // Sync from AbstractFractalParams to PostProcessParams for lens effects
            AbstractFractalParams afp = fractalParamsSupplier.get();
            if (afp != null) {
                params.lensEffectsEnabled = afp.isLensEffectsEnabled();
                params.lensDirtIntensity = afp.getLensDirtIntensity();
                params.starburstIntensity = afp.getStarburstIntensity();
            }
            refreshUI();
        } finally {
            this.suppressRender = false;
        }
    }

    /**
     * Refresh UI to match current params (after preset change).
     */
    public void refreshUI() {
        toneMapCombo.setValue(getToneMapName(params.toneMapMode));
        exposureSlider.setValue(params.exposure);
        saturationSlider.setValue(params.saturation);
        
        gradingCombo.getSelectionModel().select(params.colorGradingMode);
        gradingIntensitySlider.setValue(params.colorGradingIntensity);

        bloomCheck.setSelected(params.bloomEnabled);
        bloomIntensitySlider.setValue(params.bloomIntensity);
        bloomThresholdSlider.setValue(params.bloomThreshold);
        bloomRadiusSlider.setValue(params.bloomRadius);

        lensEffectsCheck.setSelected(params.lensEffectsEnabled);
        lensDirtSlider.setValue(params.lensDirtIntensity);
        starburstSlider.setValue(params.starburstIntensity);

        chromaticCheck.setSelected(params.chromaticAberrationEnabled);
        chromaticIntensitySlider.setValue(params.chromaticAberrationIntensity);

        vignetteCheck.setSelected(params.vignetteEnabled);
        vignetteIntensitySlider.setValue(params.vignetteIntensity);
        vignetteSoftnessSlider.setValue(params.vignetteSoftness);

        filmGrainCheck.setSelected(params.filmGrainEnabled);
        filmGrainIntensitySlider.setValue(params.filmGrainIntensity);

        sharpenCheck.setSelected(params.sharpenEnabled);
        sharpenIntensitySlider.setValue(params.sharpenIntensity);

        engraveCheck.setSelected(params.engraveEnabled);
        engraveSpacingSlider.setValue(params.engraveSpacing);
        engraveInkSlider.setValue(params.engraveInk);
        engraveContrastSlider.setValue(params.engraveContrast);
        engraveOutlineSlider.setValue(params.engraveOutline);
        engraveReliefSlider.setValue(params.engraveRelief);
        engraveTintSlider.setValue(params.engraveTint);
        engraveSkySlider.setValue(params.engraveSky);
        engraveInkPicker.setValue(color(params.engraveInkColor));
        engravePaperPicker.setValue(color(params.engravePaperColor));
    }

    /**
     * Get current post-process parameters.
     */
    public PostProcessParams getParams() {
        return params;
    }
}