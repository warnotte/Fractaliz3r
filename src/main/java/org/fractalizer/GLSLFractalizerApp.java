package org.fractalizer;

import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.StrokeType;
import javafx.geometry.Orientation;
import javafx.util.Duration;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.concurrent.Task;
import org.fractalizer.config.DataDirs;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.engine.Camera;
import org.fractalizer.engine.GLSLEngine.PostProcessParams;
import org.fractalizer.fractals.*;
import org.fractalizer.ui.AnimationManager;
import org.fractalizer.ui.DiveSpeed;
import org.fractalizer.ui.GLSLFractalizerController;
import org.fractalizer.ui.NavigationController;
import org.fractalizer.ui.SplashScreen;
import org.fractalizer.ui.ViewportHUD;
import org.fractalizer.ui.panels.*;
import org.fractalizer.ui.timeline.TimelineWidget;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * GLSL-based JavaFX application for Fractaliz3r.
 * Uses progressive rendering with OpenGL shaders.
 */
public class GLSLFractalizerApp extends Application {

    // Core components
    private GLSLFractalizerController controller;
    private NavigationController navigation;
    private ViewportHUD viewportHUD;
    private Stage primaryStage;

    // UI components
    private ImageView imageView;
    private Circle focusRing;
    private org.fractalizer.ui.components.StatusBar statusBar;
    private long renderStartTime;
    private StackPane imageContainer;
    private SplitPane verticalSplit;
    private SplitPane horizontalSplit;

    // File handling
    private File currentConfigFile;
    private final FileChooser fileChooser = new FileChooser();
    private final FileChooser.ExtensionFilter sceneFiles = new FileChooser.ExtensionFilter(
            FractalConfigManager.getFileFilterDescription(), "*" + FractalConfigManager.getFileExtension());
    private final FileChooser.ExtensionFilter scenesAndImages = new FileChooser.ExtensionFilter(
            "Scenes, and images that hold one (*.frac, *.png)", "*" + FractalConfigManager.getFileExtension(), "*.png");
    private final FileChooser.ExtensionFilter allFiles = new FileChooser.ExtensionFilter("All Files", "*.*");

    // Panels
    private FractalPanel fractalPanel;
    private LightingPanel lightingPanel;
    private MaterialPanel materialPanel;
    private QualityPanel qualityPanel;
    private ExportPanel exportPanel;
    private GLSLDevicePanel devicePanel;
    private PostProcessingPanel postProcessPanel;
    private EnvironmentPanel environmentPanel;
    private AudioPanel audioPanel;

    // List of panels that need refreshing when config changes
    private final List<Refreshable> refreshablePanels = new ArrayList<>();
    /** What the panels could not show (Refreshable.refreshAll): each failure is said once. */
    private final java.util.Set<String> panelFailuresTold = new java.util.HashSet<>();

    // Animation manager (handles timeline and keyframes)
    private AnimationManager animationManager;

    // Rendering: the viewport scheduler owns the preview-then-refine policy
    // (docs/INTERACTIVE_RENDER.md); the app posts requests and shows what comes back.
    private volatile boolean exportingAnimation = false;

    // Explore: the search drives the scene camera and the engine size on its own thread,
    // so the preview loop and keyboard navigation stand down while it runs.
    private volatile boolean exploring = false;
    private org.fractalizer.ui.components.ExploreDialog exploreDialog;
    private org.fractalizer.ui.components.ShadertoyDialog shadertoyDialog;
    private org.fractalizer.ui.components.SceneBrowser sceneBrowser;
    // An eased flight to a chosen view, stepped by the render loop; any key press lands it.
    private org.fractalizer.explore.CameraFlight flight;
    private static final double FLIGHT_SECONDS = 1.2;
    
    // Eye Candy state
    private boolean turntableMode = false;
    private float turntableSpeed = 0.5f;

    @Override
    public void start(Stage primaryStage) {
        this.primaryStage = primaryStage;
        
        // Show Splash Screen first
        SplashScreen splash = new SplashScreen();
        splash.show();

        // Perform initialization in background thread
        Task<Void> initTask = new Task<>() {
            @Override
            protected Void call() throws Exception {
                updateMessage("Initializing OpenGL...");
                updateProgress(0, 100);
                
                controller = new GLSLFractalizerController();
                
                // Load shaders one by one and report progress
                controller.loadAllShaders((status, progress) -> {
                    updateMessage(status);
                    updateProgress(progress * 100, 100);
                });
                
                return null;
            }
        };

        // Sync splash screen with task progress
        initTask.messageProperty().addListener((obs, old, msg) -> splash.update(msg, initTask.getProgress()));
        initTask.progressProperty().addListener((obs, old, prog) -> splash.update(initTask.getMessage(), prog.doubleValue()));

        initTask.setOnSucceeded(e -> {
            splash.hide();
            setupMainApp();
        });

        initTask.setOnFailed(e -> {
            splash.hide();
            Throwable ex = initTask.getException();
            ex.printStackTrace();
            showError("Initialization Failed", ex.getMessage());
            Platform.exit();
        });

        new Thread(initTask).start();
    }

    private void setupMainApp() {
        // Use the params already created by loadAllShaders() → setFractalType()
        AbstractFractalParams initialParams = (AbstractFractalParams) controller.getParams();

        primaryStage.setTitle("Fractaliz3r GLSL - 3D Fractal Renderer");
        var iconStream = getClass().getResourceAsStream("/icons/fractaliz3r.png");
        if (iconStream != null) {
            primaryStage.getIcons().add(new Image(iconStream));
        }

        // Initialize file chooser
        fileChooser.setTitle("Fractal Configuration");
        fileChooser.getExtensionFilters().addAll(sceneFiles, allFiles);

        // Center: Image view - fills available space dynamically
        imageView = new ImageView();
        imageView.setPreserveRatio(false);
        imageView.setSmooth(true);
        imageView.setCache(true);
        imageView.setManaged(false); // Exclude from layout calculations

        imageContainer = new StackPane(imageView);
        imageContainer.setStyle("-fx-background-color: black;");
        imageContainer.setMinSize(0, 0); // Allow SplitPane to resize freely

        // Initialize Focus Ring (Cyber Overlay)
        focusRing = new Circle(30);
        focusRing.setFill(Color.TRANSPARENT);
        focusRing.setStroke(Color.CYAN);
        focusRing.setStrokeWidth(2);
        focusRing.setStrokeType(StrokeType.INSIDE);
        focusRing.setOpacity(0);
        focusRing.setMouseTransparent(true); // Don't block clicks
        focusRing.setManaged(false); // Manually positioned
        
        // Initialize Viewport HUD (Orientation Cube + Speed Meter)
        viewportHUD = new ViewportHUD(960, 540);
        
        imageContainer.getChildren().addAll(focusRing, viewportHUD.getCanvas());

        // Left: Controls
        TabPane controlTabs = createControlTabs(initialParams);
        controlTabs.setMinWidth(280);
        controlTabs.setPrefWidth(380);

        // Bottom: Timeline
        TimelineWidget timelineWidget = createTimelinePanel();

        // Wire node graph structural changes (node add/remove/type change)
        fractalPanel.getNodeGraphEditor().setOnGraphStructureChanged(() -> {
            if (controller.getParams() instanceof org.fractalizer.fractals.NodeGraphParams ngp) {
                animationManager.onNodeGraphChanged(ngp);
            }
        });
        // Initial sync: register with animation manager
        if (initialParams instanceof org.fractalizer.fractals.NodeGraphParams ngp) {
            animationManager.onNodeGraphChanged(ngp);
        }

        // Refresh all UI panel sliders when timeline applies values (scrub/playback)
        // Skip during animation export to avoid unnecessary UI updates
        animationManager.setOnParamsApplied(() -> {
            if (!exportingAnimation) {
                // A panel that cannot show a value the timeline gave the scene must not stop the film: its
                // exception would leave the frame before it is drawn, at every frame, with nothing on screen
                // to say so (a sun's colour past 1 did that). Said once, and the film goes on.
                refreshPanels();
            }
        });

        // Layout with SplitPanes
        horizontalSplit = new SplitPane();
        horizontalSplit.getItems().addAll(imageContainer, controlTabs);
        horizontalSplit.setDividerPositions(0.75);

        verticalSplit = new SplitPane();
        verticalSplit.setOrientation(Orientation.VERTICAL);
        verticalSplit.getItems().addAll(horizontalSplit, timelineWidget);
        verticalSplit.setDividerPositions(0.85);

        // Prevent timeline from disappearing
        horizontalSplit.setMinHeight(150);
        // When window resizes, extra space goes to the viewport, not timeline/params
        SplitPane.setResizableWithParent(timelineWidget, false);
        SplitPane.setResizableWithParent(controlTabs, false);

        // Status bar - always at bottom, outside SplitPane
        statusBar = createStatusBar();

        // Create menu bar
        MenuBar menuBar = createMenuBar();

        // Main layout
        BorderPane root = new BorderPane();
        root.setPadding(new Insets(0, 5, 0, 5));  // No top/bottom padding
        root.setTop(menuBar);
        root.setCenter(verticalSplit);
        root.setBottom(statusBar);

        Scene scene = new Scene(root, 1400, 850);
        
        // Apply Modern Dark Theme
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());

        acceptDroppedScenes(scene);

        // Setup navigation controller
        navigation = new NavigationController(
            imageContainer,
            () -> fractalPanel.getCamera(),
            this::requestRender,
            this::renderFull,
            this::resetCamera,
            newSpeed -> {
                fractalPanel.setSpeedSliderValue(newSpeed);
                if (viewportHUD != null) viewportHUD.updateSpeed(newSpeed);
            }
        );

        // Auto speed: the step follows the distance to the surface in front, bounded by the
        // free distance along the move, both measured on the scene itself by the probe (any
        // fractal, graph or shader), so diving in and backing out keep the same pace at every
        // depth and the wheel dial is the fraction of the gap a frame covers.
        DiveSpeed diveSpeed = DiveSpeed.over(controller);
        navigation.setAutoStep((dial, dir) -> diveSpeed.step(dial, fractalPanel.getCamera().getPositionD(), dir));
        fractalPanel.setAutoSpeedListener(navigation::setAutoSpeed);

        // Setup click-to-focus handler (middle click or Ctrl+click)
        setupFocusPickHandler();

        primaryStage.setOnCloseRequest(event -> {
            javafx.scene.control.Alert alert = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.CONFIRMATION,
                "Are you sure you want to quit Fractaliz3r?",
                javafx.scene.control.ButtonType.YES,
                javafx.scene.control.ButtonType.NO
            );
            alert.setTitle("Quit");
            alert.setHeaderText(null);
            alert.initOwner(primaryStage);
            alert.showAndWait().ifPresent(response -> {
                if (response != javafx.scene.control.ButtonType.YES) {
                    event.consume();
                }
            });
        });

        primaryStage.setScene(scene);
        primaryStage.show();

        // Focus the image container for keyboard input
        imageContainer.requestFocus();

        // Initial status
        statusBar.say("GPU: " + controller.getDeviceName());

        // Connect export panel to timeline (after animationManager is created)
        exportPanel.setTimelineSupplier(() -> animationManager.getTimeline());
        exportPanel.setSceneText(() -> FractalConfigManager.toImageText(currentConfig()));
        exportPanel.setPrepareFrameCallback(() -> animationManager.applyTimelineToParams());
        exportPanel.setAnimationExportCallback((file, width, height, samples, onProgress, cancelCheck) -> {
            return controller.exportAnimationFrame(file, width, height, samples, onProgress, cancelCheck);
        });
        exportPanel.setMotionBlurExportCallback((file, width, height, samples, frameTime, fps, shutterAngle, onProgress, cancelCheck) -> {
            return controller.exportAnimationFrameWithMotionBlur(
                file, width, height, samples, frameTime, fps, shutterAngle,
                time -> {
                    animationManager.getTimeline().setCurrentTime(time);
                    animationManager.applyTimelineToParams();
                },
                onProgress, cancelCheck);
        });
        exportPanel.setExportStateCallback(exporting -> {
            this.exportingAnimation = exporting;
            if (exporting) {
                controller.pauseViewport();
            } else {
                updateViewportSize();
                controller.resumeViewport();
                requestRender();
            }
        });

        // Wire audio panel to timeline for offline export (keyframe animation)
        audioPanel.setTimelineSupplier(() -> animationManager.getTimeline());
        audioPanel.setPrepareFrameCallback(() -> animationManager.applyTimelineToParams());

        // Listen for viewport size changes
        setupViewportSizeListener();

        // Start render loop
        wireViewportEvents();
        startRenderLoop();

        // Upload initial gradient texture to GPU
        controller.updatePaletteTexture(initialParams.getCustomGradient());

        // Initial viewport size update (after layout is done)
        // Double-runLater ensures SplitPane layout is finalized before we enforce positions
        Platform.runLater(() -> {
            Platform.runLater(() -> {
                verticalSplit.setDividerPositions(0.85);
                horizontalSplit.setDividerPositions(0.75);
                updateViewportSize();
                // Initial load of NodeGraphEditor (Scene exists now, safe to compile)
                fractalPanel.refreshFromParams(false);
                requestRender();
            });
        });
    }

    /**
     * Setup listeners for viewport size changes.
     * Automatically updates the controller and triggers re-render.
     * Ignored during animation export to prevent conflicts.
     */
    private void setupViewportSizeListener() {
        // Listen for layout bounds changes (single listener for both dimensions)
        imageContainer.layoutBoundsProperty().addListener((obs, old, bounds) -> {
            // A paused viewport (export, search) keeps its size until it resumes
            if (exportingAnimation || controller.getViewport().isPaused()) return;

            if (bounds.getWidth() > 0 && bounds.getHeight() > 0) {
                updateViewportSize();
                requestRender();
            }
        });
    }

    /**
     * Update the controller's viewport size from the image container.
     * Minimum size enforced to prevent OpenGL crashes.
     */
    private void updateViewportSize() {
        int width = (int) imageContainer.getLayoutBounds().getWidth();
        int height = (int) imageContainer.getLayoutBounds().getHeight();
        // Enforce minimum size to prevent OpenGL crashes during SplitPane resize
        if (width >= 64 && height >= 64) {
            controller.setViewportSize(width, height);
            // Scale ImageView to fill container (no binding to avoid circular layout)
            imageView.setFitWidth(width);
            imageView.setFitHeight(height);
            
            if (viewportHUD != null) {
                viewportHUD.resize(width, height);
            }
            
            exportPanel.updateViewportInfo();
        }
    }

    /**
     * Setup click-to-focus handler for Depth of Field.
     * Middle-click or Ctrl+click on the image to pick focal distance.
     */
    private void setupFocusPickHandler() {
        imageContainer.setOnMouseClicked(event -> {
            // Middle-click or Ctrl+click to pick focal distance
            boolean isMiddleClick = event.getButton() == javafx.scene.input.MouseButton.MIDDLE;
            boolean isCtrlClick = event.isControlDown() && event.getButton() == javafx.scene.input.MouseButton.PRIMARY;

            if (isMiddleClick || isCtrlClick) {
                int x = (int) event.getX();
                int y = (int) event.getY();

                // Asynchronous: the probe runs on the GL thread between two viewport
                // steps, the UI does not wait for it. The result comes back on this thread.
                statusBar.say("Picking focus…");
                controller.pickFocalDistance(x, y, (distance, waitedMs) -> {
                    if (distance > 0) {
                        statusBar.say(String.format(java.util.Locale.ROOT,
                                "Focal distance set: %.4g", distance));
                        qualityPanel.updateFocalDistanceDisplay(distance);
                        playFocusAnimation(x, y, true);
                        requestRender();
                    } else {
                        statusBar.say("No surface at click position");
                        playFocusAnimation(x, y, false);
                    }
                });

                event.consume();
            }
        });
    }

    private void playFocusAnimation(double x, double y, boolean success) {
        focusRing.setCenterX(x);
        focusRing.setCenterY(y);
        focusRing.setStroke(success ? Color.CYAN : Color.RED);
        
        // Reset state
        focusRing.setOpacity(1.0);
        focusRing.setScaleX(1.5);
        focusRing.setScaleY(1.5);

        ScaleTransition st = new ScaleTransition(Duration.millis(300), focusRing);
        st.setToX(0.2);
        st.setToY(0.2);

        FadeTransition ft = new FadeTransition(Duration.millis(400), focusRing);
        ft.setToValue(0);

        ParallelTransition pt = new ParallelTransition(st, ft);
        pt.play();
    }

    private TabPane createControlTabs(AbstractFractalParams initialParams) {
        TabPane tabPane = new TabPane();
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        // Fractal tab
        fractalPanel = new FractalPanel(controller, initialParams, this::requestRender);
        refreshablePanels.add(fractalPanel);
        Tab fractalTab = new Tab("Fractal", fractalPanel);

        // Lighting tab
        lightingPanel = new LightingPanel(
            () -> fractalPanel.getParams(),
            this::requestRender
        );
        refreshablePanels.add(lightingPanel);
        Tab lightingTab = new Tab("Lighting", lightingPanel);

        // Material tab (New Unified System)
        materialPanel = new MaterialPanel(
            () -> fractalPanel.getParams(),
            this::requestRender
        );
        materialPanel.setOnGradientChanged(gradient -> {
            controller.updatePaletteTexture(gradient);
            requestRender();
        });
        refreshablePanels.add(materialPanel);
        Tab materialTab = new Tab("Material", materialPanel);

        // Quality tab - with samples control for GLSL
        qualityPanel = new QualityPanel(
            () -> fractalPanel.getParams(),
            this::requestRender,
            auto -> controller.getViewport().setAutoRefine(auto)
        );
        qualityPanel.setFullSamplesCallbacks(
            controller::setFullSamples,
            controller::getFullSamples
        );
        qualityPanel.setDlssCallback(org.fractalizer.engine.RayReconstruction.installed(),
                (on, answer) -> controller.getViewport().setReconstruction(on, error -> {
                    statusBar.setDlss(true, error);
                    answer.accept(error);
                }));
        refreshablePanels.add(qualityPanel);
        Tab qualityTab = new Tab("Quality", qualityPanel);

        // Export tab
        exportPanel = new ExportPanel(
            controller,
            this::renderFull,
            progress -> statusBar.setProgress(progress),
            status -> statusBar.say(status)
        );
        // Connect ExportPanel to timeline (will be set after timeline is created)
        // Note: timeline is created in createBottomPanel which is called after this
        Tab exportTab = new Tab("Export", exportPanel);

        // Device tab - GLSL info
        devicePanel = new GLSLDevicePanel(controller);
        Tab deviceTab = new Tab("Device", devicePanel);

        // Post-processing tab
        PostProcessParams postProcessParams = controller.getEngine().getPostProcessParams();
        postProcessPanel = new PostProcessingPanel(postProcessParams, () -> (AbstractFractalParams) controller.getParams(), this::requestRender);
        refreshablePanels.add(postProcessPanel);
        Tab postProcessTab = new Tab("FX", postProcessPanel);

        // Environment tab
        environmentPanel = new EnvironmentPanel(controller.getEngine(), () -> (AbstractFractalParams) controller.getParams(), this::requestRender);
        refreshablePanels.add(environmentPanel);
        // An atmosphere moves the sun: the Lighting panel must show it.
        environmentPanel.setOnSceneChanged(this::refreshPanels);
        Tab environmentTab = new Tab("Env", environmentPanel);

        // Audio tab (audio-reactive fractals)
        audioPanel = new AudioPanel(this::requestRender);
        controller.setAudioPanel(audioPanel);
        audioPanel.setFrameExportCallback((file, width, height, samples, progress, cancel) ->
                controller.exportAnimationFrame(file, width, height, samples, progress, cancel));
        // Note: timeline supplier and prepare callback are wired after animationManager is created
        Tab audioTab = new Tab("Audio", audioPanel);

        tabPane.getTabs().addAll(fractalTab, lightingTab, materialTab, qualityTab, postProcessTab, environmentTab, audioTab, exportTab, deviceTab);

        return tabPane;
    }

    private TimelineWidget createTimelinePanel() {
        // Create animation manager (handles timeline, tracks, and keyframes)
        animationManager = new AnimationManager(
            () -> fractalPanel.getParams(),
            this::requestRender,
            () -> fractalPanel.updatePositionLabel(),
            status -> statusBar.say(status)
        );

        return animationManager.getWidget();
    }

    private org.fractalizer.ui.components.StatusBar createStatusBar() {
        Button browseBtn = new Button("Presets & Chains…");
        browseBtn.setTooltip(new Tooltip("Every shipped scene and hybrid chain as a picture; click one to load it (Ctrl+B)"));
        browseBtn.setOnAction(e -> openBrowser());

        Button exploreBtn = new Button("Explore…");
        exploreBtn.setTooltip(new Tooltip("Let the app look for detailed views from here: "
                + "scored thumbnails, click one to fly there (Ctrl+E)"));
        exploreBtn.setOnAction(e -> openExplore());

        Button discoverBtn = new Button("Discover…");
        discoverBtn.setTooltip(new Tooltip("Let the app look for fractals nobody has made: random hybrid chains, "
                + "compiled and rendered while you wait, the good ones shown best first"));
        discoverBtn.setOnAction(e -> openDiscoveries());
        var bar = new org.fractalizer.ui.components.StatusBar(browseBtn, exploreBtn, discoverBtn);
        bar.setDlss(org.fractalizer.engine.RayReconstruction.installed(), null);
        return bar;
    }

    private void openBrowser() {
        if (sceneBrowser == null) {
            sceneBrowser = new org.fractalizer.ui.components.SceneBrowser(primaryStage, controller,
                    new org.fractalizer.ui.components.SceneBrowser.Host() {
                @Override public void loadPreset(String name) { loadShippedPreset(name); }
                @Override public void loadChain(org.fractalizer.graph.HybridPresets.Preset preset) {
                    loadChainIntoScene(preset);
                }
                @Override public AbstractFractalParams params() {
                    return (AbstractFractalParams) controller.getParams();
                }
                @Override public void prospectingChanged(boolean on) { searchingChanged(on, "Prospecting…"); }
                @Override public void loadDiscovery(NodeGraphParams scene, String label) {
                    loadNodeGraphIntoScene(scene, "Discovery: " + label);
                }
            });
        }
        sceneBrowser.show();
    }

    /** The browser, open on its Discoveries tab. */
    private void openDiscoveries() {
        openBrowser();
        sceneBrowser.showDiscoveries();
    }

    /** A search (Explore, Prospect) drives the scene from a worker thread: the preview
     *  loop pauses for its duration and the viewport is put back afterwards. */
    private void searchingChanged(boolean on, String message) {
        exploring = on;
        if (on) {
            controller.pauseViewport();
            statusBar.say(message);
        } else {
            updateViewportSize();
            fractalPanel.updatePositionLabel();
            controller.resumeViewport();
            requestRender();
        }
    }

    /** A preset by name: the checkout's presets folder when it is there, else the copy
     *  bundled in the jar. */
    private void loadShippedPreset(String name) {
        File onDisk = new File(DataDirs.of("presets"), name + ".frac");
        if (onDisk.isFile()) {
            loadConfigFile(onDisk);
            return;
        }
        try (var in = getClass().getResourceAsStream("/presets/" + name + ".frac")) {
            if (in == null) {
                showError("Load Error", "Preset " + name + " is neither in presets/ nor bundled.");
                return;
            }
            String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            applyConfig(FractalConfigManager.fromJson(json), null, name + " (bundled)");
        } catch (Exception ex) {
            showError("Load Error", "Failed to load preset " + name + ": " + ex.getMessage());
        }
    }

    /** Make a hybrid chain the scene: a fresh node graph whose root is that chain, framed
     *  as its thumbnail was, with the editor showing its steps. Fresh, so it renders as the
     *  thumbnail did, whatever palette or lighting the previous scene had. */
    private void loadChainIntoScene(org.fractalizer.graph.HybridPresets.Preset preset) {
        loadNodeGraphIntoScene(org.fractalizer.graph.HybridPresets.toFreshParams(preset), "Chain: " + preset.name());
    }

    /** Make a fresh node graph the scene: a chain from the library or a discovery of the
     *  prospector, already framed and in its look. */
    private void loadNodeGraphIntoScene(NodeGraphParams ngp, String statusText) {
        flight = null;
        controller.replaceParams(ngp);
        controller.getEngine().getPostProcessParams().reset();

        fractalPanel.setParams(ngp);
        refreshPanels();
        controller.updatePaletteTexture(ngp.getCustomGradient());
        boolean hadFilm = animationManager != null && animationManager.hasKeyframes();
        if (animationManager != null) {
            animationManager.onNodeGraphChanged(ngp);
            // A chain or a discovery has no film of its own: the keyframes of the scene before it would otherwise
            // stay, move this one on Play (at once when that film was playing) and be saved with it.
            animationManager.importAnimation(null);
        }
        // Keyframes set by hand go with the film of the scene before: said, since nothing brings them back.
        statusBar.say(hadFilm ? statusText + " (the timeline of the scene before was emptied)" : statusText);
        requestRender();
    }

    /** The panels shown from the scene as it is. One that cannot show a value is named once in the status bar,
     *  with its trace on the console, and the others are refreshed all the same. */
    private void refreshPanels() {
        Refreshable.refreshAll(refreshablePanels, true, panelFailuresTold, (panel, ex) -> {
            ex.printStackTrace();
            if (statusBar != null) {
                statusBar.say(panel.getClass().getSimpleName() + " cannot show a value of this scene: " + ex);
            }
        });
    }

    private void openExplore() {
        if (exploreDialog == null) {
            exploreDialog = new org.fractalizer.ui.components.ExploreDialog(primaryStage, controller,
                    new org.fractalizer.ui.components.ExploreDialog.Host() {
                @Override public AbstractFractalParams params() {
                    return (AbstractFractalParams) controller.getParams();
                }
                @Override public void exploringChanged(boolean on) { searchingChanged(on, "Exploring…"); }
                @Override public void flyTo(float[] eye, float[] target, float fovDeg) {
                    GLSLFractalizerApp.this.flyTo(eye, target, fovDeg);
                }
                @Override public void paramsChanged() {
                    // Values were written straight into the params; the sliders catch up here.
                    fractalPanel.refreshFromParams(true);
                    refreshPanels();
                    requestRender();
                }
            });
        }
        exploreDialog.show();
    }

    /** The scene as Shadertoy's three tabs, to copy. */
    private void openShadertoy() {
        if (shadertoyDialog == null) {
            shadertoyDialog = new org.fractalizer.ui.components.ShadertoyDialog(primaryStage, new org.fractalizer.ui.components.ShadertoyDialog.Host() {
                @Override public java.util.function.Function<Boolean, org.fractalizer.engine.ShadertoyExport.Result> scene() {
                    String title = primaryStage.getTitle().replaceFirst("^Fractaliz3r GLSL - ", "").replaceFirst("\\.frac$", "");
                    return controller.shadertoy(title);
                }
                @Override public void openPage(String url) { getHostServices().showDocument(url); }
            });
        }
        shadertoyDialog.show();
    }

    /** Ease the camera from where it is to {@code eye} looking at {@code target}. */
    private void flyTo(float[] eye, float[] target, float fovDeg) {
        Camera cam = fractalPanel.getCamera();
        AbstractFractalParams params = fractalPanel.getParams();
        var from = new org.fractalizer.explore.CameraFlight.Pose(cam.getPosition(), cam.getQuaternion(), params.getFov());
        var to = new org.fractalizer.explore.CameraFlight.Pose(eye,
                org.fractalizer.test.CameraUtils.lookAt(eye, target), (float) Math.toRadians(fovDeg));
        flight = new org.fractalizer.explore.CameraFlight(from, to, FLIGHT_SECONDS);
        requestRender();
    }

    private MenuBar createMenuBar() {
        MenuBar menuBar = new MenuBar();

        Menu fileMenu = new Menu("File");
        MenuItem loadItem = new MenuItem("Load Config...");
        loadItem.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.CONTROL_DOWN));
        loadItem.setOnAction(e -> loadConfig());

        MenuItem saveItem = new MenuItem("Save Config...");
        saveItem.setAccelerator(new KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN));
        saveItem.setOnAction(e -> saveConfig());

        MenuItem exitItem = new MenuItem("Exit");
        exitItem.setOnAction(e -> Platform.exit());

        MenuItem shadertoyItem = new MenuItem("Export to Shadertoy…");
        shadertoyItem.setOnAction(e -> openShadertoy());

        fileMenu.getItems().addAll(loadItem, saveItem, new SeparatorMenuItem(), shadertoyItem, new SeparatorMenuItem(), exitItem);

        Menu viewMenu = new Menu("View");
        CheckMenuItem darkThemeItem = new CheckMenuItem("Modern Dark Theme");
        darkThemeItem.setSelected(true);
        darkThemeItem.setOnAction(e -> {
            if (darkThemeItem.isSelected()) {
                primaryStage.getScene().getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
            } else {
                primaryStage.getScene().getStylesheets().clear();
            }
        });

        MenuItem fullscreenItem = new MenuItem("Fullscreen");
        fullscreenItem.setAccelerator(new KeyCodeCombination(KeyCode.F11));
        fullscreenItem.setOnAction(e -> primaryStage.setFullScreen(!primaryStage.isFullScreen()));

        MenuItem browseItem = new MenuItem("Presets & Chains…");
        browseItem.setAccelerator(new KeyCodeCombination(KeyCode.B, KeyCombination.CONTROL_DOWN));
        browseItem.setOnAction(e -> openBrowser());

        MenuItem exploreItem = new MenuItem("Explore…");
        exploreItem.setAccelerator(new KeyCodeCombination(KeyCode.E, KeyCombination.CONTROL_DOWN));
        exploreItem.setOnAction(e -> openExplore());

        viewMenu.getItems().addAll(darkThemeItem, new SeparatorMenuItem(), browseItem, exploreItem, fullscreenItem);

        Menu helpMenu = new Menu("Help");
        MenuItem shortcutsItem = new MenuItem("Keyboard Shortcuts");
        shortcutsItem.setAccelerator(new KeyCodeCombination(KeyCode.F1));
        shortcutsItem.setOnAction(e -> showKeyboardShortcuts());
        MenuItem aboutItem = new MenuItem("About Fractaliz3r");
        aboutItem.setOnAction(e -> {
            Alert about = new Alert(Alert.AlertType.NONE, org.fractalizer.ui.Credits.about(), javafx.scene.control.ButtonType.CLOSE);
            about.setTitle("About Fractaliz3r");
            about.getDialogPane().setPrefWidth(520);
            about.showAndWait();
        });
        helpMenu.getItems().addAll(shortcutsItem, aboutItem);

        menuBar.getMenus().addAll(fileMenu, viewMenu, helpMenu);

        return menuBar;
    }

    private void showKeyboardShortcuts() {
        Alert dialog = new Alert(Alert.AlertType.NONE);
        dialog.setTitle("Keyboard Shortcuts");
        dialog.setHeaderText("Fractaliz3r Shortcuts");
        dialog.getDialogPane().getButtonTypes().add(javafx.scene.control.ButtonType.CLOSE);
        dialog.getDialogPane().setPrefWidth(420);

        String shortcuts = """
                Navigation
                  Arrow Keys          Move forward/back/strafe
                  Page Up / Down    Move up/down
                  Mouse Drag          Look around
                  Q / E                     Roll left/right
                  Scroll Wheel          Adjust movement speed
                  R                           Reset camera

                Rendering
                  Space                    Render full quality

                Depth of Field
                  Middle Click          Pick focal distance
                  Ctrl + Click           Pick focal distance

                File
                  Ctrl + O                Load configuration
                  Ctrl + S                Save configuration

                View
                  Ctrl + B                Presets & Chains browser
                  Ctrl + E                Explore: scored views from here
                  F11                       Toggle fullscreen
                  F1                         This dialog
                """;

        Label content = new Label(shortcuts);
        content.setStyle("-fx-font-family: monospace; -fx-font-size: 12;");
        dialog.getDialogPane().setContent(content);
        dialog.initOwner(primaryStage);
        dialog.showAndWait();
    }

    /** The scene changed: the viewport shows it. Never blocks; the scheduler coalesces. */
    private void requestRender() {
        controller.requestRender();
        if (primaryStage.getScene() != null) {
            primaryStage.getScene().setCursor(null); // Clear busy cursor
        }
    }

    /**
     * Per-frame producers: keyboard navigation, a camera flight, timeline playback, the
     * HUD. Each changes the scene and requests; the scheduler decides what to draw.
     */
    private void startRenderLoop() {
        AnimationTimer timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                // The explorer owns the camera and the engine while it runs.
                if (exploring) return;

                // Process keyboard input
                if (navigation != null && navigation.processKeyboardInput()) {
                    flight = null;                     // the user took over
                    requestRender();
                    fractalPanel.updatePositionLabel();
                }

                // A flight in progress moves the camera one eased step per frame.
                if (flight != null) {
                    if (flight.step(now, fractalPanel.getCamera(), fractalPanel.getParams())) flight = null;
                    requestRender();
                    fractalPanel.updatePositionLabel();
                }

                // Animation playback
                if (animationManager != null && animationManager.updatePlayback(now)) {
                    requestRender();
                }

                // Update Viewport HUD
                if (viewportHUD != null && fractalPanel != null && fractalPanel.getParams() != null) {
                    float currentFov = (float) Math.toDegrees(fractalPanel.getParams().getFov());
                    viewportHUD.draw(fractalPanel.getCamera(), currentFov);
                }
            }
        };
        timer.start();
    }

    /** Space, or the Render button: refine now rather than after the idle delay. */
    private void renderFull() {
        controller.refineNow();
    }

    /** What the viewport scheduler reports, on the JavaFX thread. */
    private void wireViewportEvents() {
        controller.setViewportListener(new org.fractalizer.render.ViewportEvent.Listener() {
            @Override public void onImage(org.fractalizer.render.ViewportEvent.ViewportImage img) {
                javafx.scene.image.WritableImage image = new javafx.scene.image.WritableImage(img.width(), img.height());
                image.getPixelWriter().setPixels(0, 0, img.width(), img.height(),
                        javafx.scene.image.PixelFormat.getByteBgraInstance(), img.bgra(), 0, img.width() * 4);
                imageView.setImage(image);
                statusBar.onImage(img);
            }

            @Override public void onStatus(org.fractalizer.render.ViewportEvent.Status st) {
                statusBar.onStatus(st);
                javafx.scene.Scene scene = primaryStage.getScene();
                boolean busy = st.phase() == org.fractalizer.render.ViewportEvent.Phase.COMPILING
                        || st.phase() == org.fractalizer.render.ViewportEvent.Phase.REFINING;
                if (scene != null && st.phase() != org.fractalizer.render.ViewportEvent.Phase.PAUSED)
                    scene.setCursor(busy ? javafx.scene.Cursor.WAIT : null);
                if (st.phase() == org.fractalizer.render.ViewportEvent.Phase.ERROR) {
                    statusBar.say(st.message());
                    if (fractalPanel != null) fractalPanel.getNodeGraphEditor().showGpuError(st.message());
                }
            }
        });
    }

    private void resetCamera() {
        fractalPanel.getCamera().reset();
        requestRender();
        fractalPanel.updatePositionLabel();
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    /** Everything a .frac keeps of the scene as it is now. */
    private FractalConfig currentConfig() {
        FractalConfig config = FractalConfig.fromParams((AbstractFractalParams) controller.getParams());
        if (animationManager != null) config.animation = animationManager.exportAnimation();
        config.postProcess = controller.getEngine().getPostProcessParams().copy();
        config.effects.envMap = controller.environmentMapName();
        return config;
    }

    private void saveConfig() {
        fileChooser.getExtensionFilters().setAll(sceneFiles, allFiles);
        fileChooser.setSelectedExtensionFilter(sceneFiles);
        File file = fileChooser.showSaveDialog(primaryStage);
        if (file != null) {
            try {
                FractalConfigManager.save(currentConfig(), file);
                currentConfigFile = file;
                statusBar.say("Saved: " + file.getName());
            } catch (IOException ex) {
                showError("Save Error", "Failed to save configuration: " + ex.getMessage());
            }
        }
    }

    /** A .frac, or an exported PNG that holds its scene, dropped anywhere on the window. */
    private void acceptDroppedScenes(Scene scene) {
        scene.setOnDragOver(e -> {
            if (droppedScene(e.getDragboard()) != null) e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
            e.consume();
        });
        scene.setOnDragDropped(e -> {
            File file = droppedScene(e.getDragboard());
            e.setDropCompleted(file != null);
            e.consume();
            // After the drag has ended: an error box opened inside it would hold the other program.
            if (file != null) javafx.application.Platform.runLater(() -> loadConfigFile(file));
        });
    }

    static File droppedScene(javafx.scene.input.Dragboard board) {
        if (!board.hasFiles() || board.getFiles().size() != 1) return null;
        File file = board.getFiles().get(0);
        String name = file.getName().toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(FractalConfigManager.getFileExtension()) || name.endsWith(".png") ? file : null;
    }

    private void loadConfig() {
        fileChooser.getExtensionFilters().setAll(scenesAndImages, allFiles);
        fileChooser.setSelectedExtensionFilter(scenesAndImages);
        File file = fileChooser.showOpenDialog(primaryStage);
        if (file != null) {
            loadConfigFile(file);
        }
    }

    private void loadConfigFile(File file) {
        try {
            applyConfig(FractalConfigManager.load(file), file, file.getName());
        } catch (IOException ex) {
            showError("Load Error", "Failed to load configuration: " + ex.getMessage());
        } catch (Exception ex) {
            showError("Load Error", "Invalid configuration file: " + ex.getMessage());
        }
    }

    /** Make a loaded configuration the scene: params, gradient, post chain, panels,
     *  animation. {@code file} is null for a bundled preset. */
    private void applyConfig(FractalConfig config, File file, String label) {
        try {
            flight = null;

            // The file on fresh parameters, never blended into the previous scene's: a
            // single-type file applied onto a graph whose root was a hybrid chain used to
            // lose its Julia constant without a word.
            AbstractFractalParams params = config.toFreshParams();
            controller.replaceParams(params);

            // Filled in place: the FX panel holds a reference to this instance. A file
            // without a post chain (older presets) means the default one, for the same reason.
            if (config.postProcess != null) {
                controller.getEngine().getPostProcessParams().copyFrom(config.postProcess);
            } else {
                controller.getEngine().getPostProcessParams().reset();
            }
            boolean skyFound = controller.applyEnvironmentMap(config.effects.envMap);

            // Update fractal panel reference
            fractalPanel.setParams(params);

            // Refresh all UI panels. One that throws must not leave the scene half loaded, the film of the scene
            // before still on the timeline: the others are refreshed and the load goes on.
            refreshPanels();

            // Upload gradient texture to GPU
            controller.updatePaletteTexture(params.getCustomGradient());

            // Sync animation manager with loaded fractal type
            if (animationManager != null) {
                if (params instanceof org.fractalizer.fractals.NodeGraphParams ngp) {
                    animationManager.onNodeGraphChanged(ngp);
                } else {
                    animationManager.onFractalTypeChanged(params.getType(), params);
                }

                animationManager.importAnimation(config.animation);
            }

            currentConfigFile = file;
            statusBar.say((skyFound ? "" : "Missing from the hdri folder: " + config.effects.envMap + ". ")
                    + "Loaded: " + label + (config.animation == null ? ""
                    : String.format(java.util.Locale.ROOT, " (animated, %.0f s: Play in the timeline)", config.animation.duration)));
            primaryStage.setTitle("Fractaliz3r GLSL - " + label);

            // Trigger render
            requestRender();

        } catch (Exception ex) {
            showError("Load Error", "Invalid configuration: " + ex.getMessage());
        }
    }

    @Override
    public void stop() {
        if (audioPanel != null) {
            audioPanel.dispose();
        }
        if (controller != null) {
            controller.close();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}