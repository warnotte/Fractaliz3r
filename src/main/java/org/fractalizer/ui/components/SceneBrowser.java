package org.fractalizer.ui.components;

import javafx.application.Platform;
import org.fractalizer.config.DataDirs;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.fractalizer.explore.ChainBreeder;
import org.fractalizer.explore.ChainBreeder.Parent;
import org.fractalizer.explore.ChainProspector;
import org.fractalizer.explore.ChainProspector.Discovery;
import org.fractalizer.explore.ChainProspector.Settings;
import org.fractalizer.explore.ControllerChainRenderer;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.HybridPresets;
import org.fractalizer.ui.GLSLFractalizerController;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Presets &amp; Chains": what the app can show, as pictures, and what it can find. One
 * tab of the shipped {@code .frac} presets, one of the hybrid chain library, each entry a
 * thumbnail with its name; a click loads it. The thumbnails are rendered ahead of time by
 * {@code test/ThumbnailForge} and shipped under {@code /thumbs}, because rendering thirty
 * scenes on open — with a shader compile each — is not something to wait for.
 *
 * <p>The third tab, <b>Discoveries</b>, is the {@link ChainProspector} in the app: random
 * chains of the 28 step types, compiled and rendered on the GPU while you wait (about ten
 * seconds a structure, once per machine), scored, the known families left out, the rest
 * shown best first as they arrive. A click makes one the scene. The search drives the
 * controller from a worker thread on a throw-away scene: the host pauses its preview loop
 * for the duration and the user's own scene is put back afterwards, as Explore does.
 *
 * <p><b>Breed</b> is the other half: from the clicked discovery (or the scene's own chain
 * when it is one), and a second parent marked with Ctrl+click, {@link ChainBreeder} makes a
 * generation of nine children, mostly parameter mutants on the parent's shader and a few
 * structural children or crossovers. The parents stay pinned at the top, the children come
 * in best first; click a child to make it the scene, breed again from it, and so on.
 */
public class SceneBrowser {

    /** What the browser asks of the main window. Calls arrive on the FX thread. */
    public interface Host {
        void loadPreset(String name);
        void loadChain(HybridPresets.Preset preset);
        /** The scene's params. A search swaps them out for its duration and puts them
         *  back unchanged. */
        AbstractFractalParams params();
        /** A search is starting (true) or over (false): pause / resume the render loop. */
        void prospectingChanged(boolean on);
        /** Make a discovery the scene: a fresh node graph, the chain at its root. */
        void loadDiscovery(NodeGraphParams scene, String label);
    }

    /** One shipped preset, from {@code /thumbs/presets/index.txt}. */
    public record PresetEntry(String name, String type, String description) {
        /** A preset that carries an animation: shown in the Films tab, not among the scenes. */
        boolean isFilm() { return name.startsWith(FILM); }
    }

    /** What the name of an animated preset starts with. */
    static final String FILM = "FILM_";

    static final int THUMB_W = 320, THUMB_H = 180;
    static final String THUMBS = "/thumbs/";
    /** Draws per structure and samples per thumbnail when prospecting from the app. */
    static final int DRAWS = 8, SAMPLES = 6;

    private final Stage stage;
    private final Host host;
    private final GLSLFractalizerController controller;
    private final List<PresetEntry> presets, films;
    private final TabPane tabs = new TabPane();
    private final Tab discoveries;
    private final FlowPane presetGrid = new FlowPane(8, 8);
    private final FlowPane filmGrid = new FlowPane(8, 8);
    private final FlowPane chainGrid = new FlowPane(8, 8);

    // Discoveries
    private final FlowPane foundGrid = new FlowPane(8, 8);
    private final List<DiscoveryTile> foundTiles = new ArrayList<>();
    private final Button prospectBtn = new Button("Prospect");
    private final Button breedBtn = new Button("Breed");
    private final Button stopBtn = new Button("Stop");
    private final List<DiscoveryTile> pinned = new ArrayList<>();
    private DiscoveryTile primary, second;
    private String mode = "prospect";
    private final Spinner<Integer> structuresSpinner = new Spinner<>(1, 200, 10);
    private final ProgressBar progress = new ProgressBar(0);
    private final Label status = new Label("Nothing searched yet.");
    private volatile boolean cancelled;
    private boolean running;
    private Runnable pendingPick;
    private int knownLeftOut;

    /** @param controller the GPU controller the Discoveries tab searches on; null in tests,
     *                    which disables prospecting and nothing else. */
    public SceneBrowser(Window owner, GLSLFractalizerController controller, Host host) {
        this.host = host;
        this.controller = controller;
        List<PresetEntry> shipped = shippedPresets();
        this.presets = shipped.stream().filter(p -> !p.isFilm()).toList();
        this.films = shipped.stream().filter(PresetEntry::isFilm).toList();
        for (PresetEntry p : shipped) {
            String caption = (p.isFilm() ? p.name().substring(FILM.length()) : p.name()).replaceFirst("_V$", " (vertical)").replace('_', ' ');
            String tip = p.description().isBlank() ? p.type() : p.type() + " — " + p.description();
            (p.isFilm() ? filmGrid : presetGrid).getChildren().add(tile(THUMBS + "presets/" + p.name() + ".jpg", caption, tip,
                    () -> host.loadPreset(p.name())));
        }
        for (HybridPresets.Preset p : HybridPresets.all()) {
            chainGrid.getChildren().add(tile(THUMBS + "chains/" + HybridPresets.key(p) + ".jpg", p.name(),
                    p.description(), () -> host.loadChain(p)));
        }
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().add(new Tab("Presets (" + presets.size() + ")", scroll(presetGrid,
                "Scenes shipped with the app, as File > Load would open them. Click one to load it.")));
        tabs.getTabs().add(new Tab("Films (" + films.size() + ")", scroll(filmGrid,
                "Scenes with their animation. Click one to load it, then Play in the timeline; the Export tab makes the "
                + "video. The tooltip gives the size it was framed for.")));
        tabs.getTabs().add(new Tab("Hybrid chains (" + HybridPresets.all().size() + ")", scroll(chainGrid,
                "Formulas composed inside one iteration loop. Click one to load it as the scene's node graph, "
                + "framed as in its thumbnail; the Node Graph editor then shows its steps.")));
        discoveries = discoveriesTab();
        tabs.getTabs().add(discoveries);

        Scene scene = new Scene(tabs, THUMB_W * 3 + 8 * 4 + 40, 720);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        stage = new Stage();
        stage.setTitle("Presets & Chains");
        stage.initOwner(owner);
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> cancelled = true);
    }

    public void show() {
        stage.show();
        stage.toFront();
        stage.requestFocus();
    }

    /** Open the browser on the Discoveries tab. */
    public void showDiscoveries() {
        tabs.getSelectionModel().select(discoveries);
        show();
    }

    private static ScrollPane scroll(FlowPane grid, String hint) {
        grid.setPadding(new Insets(8));
        grid.setPrefWrapLength(THUMB_W * 3 + 8 * 4);
        Label h = new Label(hint);
        h.setWrapText(true);
        h.getStyleClass().add("hint-label");
        h.setPadding(new Insets(8, 8, 0, 8));
        VBox box = new VBox(4, h, grid);
        ScrollPane sp = new ScrollPane(box);
        sp.setFitToWidth(true);
        return sp;
    }

    // ------------------------------------------------------------ Discoveries

    private Tab discoveriesTab() {
        Label hint = new Label("Let the app look for fractals nobody has made. It draws chains of the 28 hybrid steps, "
                + "compiles and renders each on the GPU (about ten seconds a structure), keeps what is neither "
                + "empty nor a known family, and shows the rest here best first as it goes. Click one to make it "
                + "the scene; File > Save keeps it. The scene you had is put back when the search ends. "
                + "Breed makes a generation of children from the clicked one (Ctrl+click marks a second parent), "
                + "or from the scene's own chain when nothing is clicked.");
        hint.setWrapText(true);
        hint.getStyleClass().add("hint-label");
        hint.setPadding(new Insets(8, 8, 0, 8));

        prospectBtn.setTooltip(new Tooltip("Search that many chain structures, eight parameter draws each"));
        prospectBtn.setOnAction(e -> startProspecting());
        breedBtn.setTooltip(new Tooltip("A generation of nine children from the clicked discovery (or the scene's chain), "
                + "and from a second parent marked with Ctrl+click: six parameter mutants, three structural children or crossovers"));
        breedBtn.setOnAction(e -> startBreeding());
        stopBtn.setDisable(true);
        stopBtn.setOnAction(e -> { cancelled = true; status.setText("Stopping after this draw…"); });
        structuresSpinner.setEditable(true);
        structuresSpinner.setPrefWidth(80);
        structuresSpinner.setTooltip(new Tooltip("Structures to compile: ten is about two minutes"));
        progress.setPrefWidth(160);
        status.setWrapText(true);
        status.getStyleClass().add("small-label");
        HBox.setHgrow(status, Priority.ALWAYS);
        HBox bar = new HBox(8, prospectBtn, new Label("structures:"), structuresSpinner, breedBtn, stopBtn, progress, status);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(8));

        foundGrid.setPadding(new Insets(8));
        foundGrid.setPrefWrapLength(THUMB_W * 3 + 8 * 4);
        ScrollPane sp = new ScrollPane(foundGrid);
        sp.setFitToWidth(true);
        VBox box = new VBox(4, hint, bar, sp);
        VBox.setVgrow(sp, Priority.ALWAYS);
        return new Tab("Discoveries", box);
    }

    /** The search, off the FX thread, on a throw-away scene; the user's scene is put back
     *  when it ends, whatever happened. */
    void startProspecting() {
        if (running || controller == null) return;
        AbstractFractalParams original = host.params();
        NodeGraphParams search = new NodeGraphParams();
        HybridPresets.showcaseLook(search);
        int structures = structuresSpinner.getValue();

        mode = "prospect";
        beginRun();
        pinned.clear();
        primary = null;
        second = null;
        foundGrid.getChildren().clear();
        status.setText("Starting…");

        Settings settings = new Settings(structures, DRAWS, SAMPLES, System.nanoTime() & 0xFFFF, THUMB_W, THUMB_H);
        ChainProspector.Listener listener = new ChainProspector.Listener() {
            @Override public void found(Discovery d) { Platform.runLater(() -> offer(d)); }
            @Override public void status(double p, String message) {
                Platform.runLater(() -> { progress.setProgress(p); status.setText(message); });
            }
        };
        Thread worker = new Thread(() -> {
            String failure = null;
            try {
                ControllerChainRenderer renderer = new ControllerChainRenderer(controller, search, () -> cancelled);
                new ChainProspector(renderer, listener, () -> cancelled).prospect(settings);
            } catch (Exception ex) {
                failure = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            } finally {
                try {
                    // The search compiled its chains into the node-graph program; the user's
                    // scene must be compiled back (from the driver's cache, so in a moment).
                    if (original instanceof NodeGraphParams ngp) ngp.markDirty();
                    controller.replaceParams(original);
                    controller.updatePaletteTexture(original.getCustomGradient());
                    controller.restoreViewportSize();
                } catch (Exception ignored) {
                    // the host re-renders on prospectingChanged(false) either way
                }
            }
            String err = failure;
            Platform.runLater(() -> finish(err));
        }, "prospect");
        worker.setDaemon(true);
        worker.start();
    }

    private void beginRun() {
        running = true;
        cancelled = false;
        pendingPick = null;
        knownLeftOut = 0;
        foundTiles.clear();
        prospectBtn.setDisable(true);
        breedBtn.setDisable(true);
        stopBtn.setDisable(false);
        progress.setProgress(0);
        host.prospectingChanged(true);
    }

    /** A generation from the clicked discovery, or the scene's chain, and the second
     *  parent if one is marked. Same worker, same throw-away scene, same restore. */
    void startBreeding() {
        if (running || controller == null) return;
        Parent a = primary != null ? Parent.of(primary.discovery) : Parent.of(host.params());
        if (a == null) {
            status.setText("Click a discovery first, or make a hybrid chain the scene, then breed.");
            return;
        }
        Parent b = second != null && second != primary ? Parent.of(second.discovery) : null;
        AbstractFractalParams original = host.params();
        NodeGraphParams search = new NodeGraphParams();

        mode = "breed";
        beginRun();
        // The parents stay in view, at the top, so the lineage can be read.
        pinned.clear();
        if (primary != null) pinned.add(primary);
        if (b != null) pinned.add(second);
        for (DiscoveryTile t : pinned) t.setParentBadge(true);
        foundGrid.getChildren().setAll(pinned);
        status.setText("Breeding from " + a.label() + (b != null ? " and " + b.label() : "") + "…");

        ChainBreeder.Settings settings = new ChainBreeder.Settings(9, 3, SAMPLES, System.nanoTime() & 0xFFFF, THUMB_W, THUMB_H, 0.25f);
        ChainProspector.Listener listener = new ChainProspector.Listener() {
            @Override public void found(Discovery d) { Platform.runLater(() -> offer(d)); }
            @Override public void status(double p, String message) {
                Platform.runLater(() -> { progress.setProgress(p); status.setText(message); });
            }
        };
        Thread worker = new Thread(() -> {
            String failure = null;
            try {
                ControllerChainRenderer renderer = new ControllerChainRenderer(controller, search, () -> cancelled);
                new ChainBreeder(renderer, listener, () -> cancelled).breed(a, b, settings);
            } catch (Exception ex) {
                failure = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            } finally {
                try {
                    if (original instanceof NodeGraphParams ngp) ngp.markDirty();
                    controller.replaceParams(original);
                    controller.updatePaletteTexture(original.getCustomGradient());
                    controller.restoreViewportSize();
                } catch (Exception ignored) {
                    // the host re-renders on prospectingChanged(false) either way
                }
            }
            String err = failure;
            Platform.runLater(() -> finish(err));
        }, "breed");
        worker.setDaemon(true);
        worker.start();
    }

    /** A find arrives: a new one becomes a tile, best first after the pinned parents; a
     *  known family is counted and left out. On the FX thread. */
    void offer(Discovery d) {
        if (!d.isNew()) { knownLeftOut++; return; }
        foundTiles.add(new DiscoveryTile(d));
        foundTiles.sort((a, b) -> Double.compare(b.discovery.score(), a.discovery.score()));
        List<DiscoveryTile> shown = new ArrayList<>(pinned);
        shown.addAll(foundTiles);
        foundGrid.getChildren().setAll(shown);
    }

    /** The clicked tile: the scene, and the first parent of the next generation. */
    private void setPrimary(DiscoveryTile t) {
        if (primary != null) primary.refreshStyle(false);
        primary = t;
        if (second == t) second = null;
        t.refreshStyle(false);
    }

    /** Ctrl+click: the second parent, or not any more. */
    private void toggleSecond(DiscoveryTile t) {
        if (t == primary) return;
        DiscoveryTile old = second;
        second = (second == t) ? null : t;
        if (old != null) old.refreshStyle(false);
        t.refreshStyle(false);
        status.setText(second != null ? "Second parent: " + second.discovery.label() + ". Breed crosses it with the clicked one."
                : "Second parent cleared.");
    }

    private void finish(String failure) {
        running = false;
        prospectBtn.setDisable(false);
        breedBtn.setDisable(false);
        stopBtn.setDisable(true);
        String known = knownLeftOut > 0 ? " (" + knownLeftOut + " known families left out)" : "";
        boolean breeding = mode.equals("breed");
        if (failure != null) status.setText((breeding ? "Breeding" : "Prospecting") + " failed: " + failure);
        else if (cancelled) status.setText("Stopped. " + foundTiles.size() + " found" + known + ". Click one to make it the scene.");
        else if (foundTiles.isEmpty()) status.setText(breeding
                ? "No child worth keeping this time" + known + ". Breed again: every generation draws anew."
                : "Nothing worth keeping this time" + known + ". Prospect again: every run draws new chains.");
        else status.setText(breeding
                ? foundTiles.size() + " children, best first" + known + ". Click one to make it the scene, then Breed for the next generation."
                : foundTiles.size() + " discoveries, best first" + known + ". Click one to make it the scene; File > Save keeps it, Breed makes children of it.");
        progress.setProgress(failure != null || cancelled ? 0 : 1);
        host.prospectingChanged(false);
        if (pendingPick != null) {
            Runnable pick = pendingPick;
            pendingPick = null;
            pick.run();
        }
    }

    /** A discovery as a tile: its picture, its chain, its score. A click makes it the
     *  scene; during a search the search is stopped first and the load follows. */
    private final class DiscoveryTile extends VBox {
        final Discovery discovery;
        private final Label score;
        private final String scoreText;

        DiscoveryTile(Discovery d) {
            super(3);
            this.discovery = d;
            ImageView view = new ImageView(ExploreDialog.toFx(d.thumbnail()));
            view.setFitWidth(THUMB_W);
            view.setFitHeight(THUMB_H);
            Label label = new Label(d.label());
            label.setMaxWidth(THUMB_W);
            label.setWrapText(true);
            scoreText = String.format(Locale.ROOT, "%s  ·  score %.0f  ·  %d%% surface  ·  %s",
                    d.look().name(), d.score(), Math.round(d.frame().coverage() * 100), d.recipe());
            score = new Label(scoreText);
            score.setMaxWidth(THUMB_W);
            score.setWrapText(true);
            score.getStyleClass().add("small-label");
            getChildren().addAll(view, label, score);
            setPadding(new Insets(3));
            refreshStyle(false);
            setOnMouseEntered(e -> refreshStyle(true));
            setOnMouseExited(e -> refreshStyle(false));
            setOnMouseClicked(e -> { if (e != null && e.isControlDown()) toggleSecond(this); else pick(); });
            Tooltip.install(this, new Tooltip("Click to make this the scene and the parent of the next generation; Ctrl+click for a second parent"));
            setUserData(d.label());
        }

        void setParentBadge(boolean on) {
            score.setText(on ? "parent  ·  " + scoreText : scoreText);
        }

        /** Cyan for the clicked one, magenta for the second parent, cyan on hover. */
        void refreshStyle(boolean hover) {
            String colour = this == primary ? "#00BCD4" : this == second ? "#E040FB" : hover ? "#00BCD4" : "transparent";
            String width = this == primary || this == second ? "3" : "2";
            setStyle("-fx-border-color: " + colour + "; -fx-border-width: " + width + ";");
        }

        void pick() {
            setPrimary(this);
            Runnable load = () -> host.loadDiscovery(ChainProspector.toParams(discovery), discovery.label());
            if (running) {
                pendingPick = load;
                cancelled = true;
                status.setText("Stopping, then loading " + discovery.label() + "…");
            } else {
                load.run();
            }
        }
    }

    // ---------------------------------------------------------------- tiles

    /** A thumbnail with a caption; a missing picture becomes a dark tile with the name on it. */
    private static VBox tile(String resource, String caption, String tooltip, Runnable onClick) {
        StackPane picture = new StackPane();
        picture.setPrefSize(THUMB_W, THUMB_H);
        picture.setMinSize(THUMB_W, THUMB_H);
        picture.setMaxSize(THUMB_W, THUMB_H);
        Image img = load(resource);
        if (img != null) {
            ImageView view = new ImageView(img);
            view.setFitWidth(THUMB_W);
            view.setFitHeight(THUMB_H);
            picture.getChildren().add(view);
        } else {
            picture.setStyle("-fx-background-color: #202028; -fx-border-color: #444;");
            Label missing = new Label(caption + "\n(no thumbnail yet)");
            missing.setStyle("-fx-text-fill: #888;");
            missing.setWrapText(true);
            missing.setAlignment(Pos.CENTER);
            picture.getChildren().add(missing);
        }
        Label label = new Label(caption);
        label.setMaxWidth(THUMB_W);
        label.setWrapText(true);
        VBox box = new VBox(3, picture, label);
        box.setPadding(new Insets(3));
        box.setStyle("-fx-border-color: transparent; -fx-border-width: 2;");
        box.setOnMouseEntered(e -> box.setStyle("-fx-border-color: #00BCD4; -fx-border-width: 2;"));
        box.setOnMouseExited(e -> box.setStyle("-fx-border-color: transparent; -fx-border-width: 2;"));
        box.setOnMouseClicked(e -> onClick.run());
        if (tooltip != null && !tooltip.isBlank()) Tooltip.install(box, new Tooltip(tooltip));
        box.setUserData(caption);
        return box;
    }

    static Image load(String resource) {
        try (InputStream in = SceneBrowser.class.getResourceAsStream(resource)) {
            return in == null ? null : new Image(in);
        } catch (Exception e) {
            return null;
        }
    }

    /** The shipped index, or — when no thumbnails were forged yet — the presets folder on disk. */
    static List<PresetEntry> shippedPresets() {
        List<PresetEntry> out = new ArrayList<>();
        try (InputStream in = SceneBrowser.class.getResourceAsStream(THUMBS + "presets/index.txt")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.isBlank()) continue;
                    String[] t = line.split("\\|", 3);
                    out.add(new PresetEntry(t[0], t.length > 1 ? t[1] : "", t.length > 2 ? t[2] : ""));
                }
                return out;
            }
        } catch (Exception ignored) {
            // fall through to the folder
        }
        File[] files = DataDirs.of("presets").listFiles((d, n) -> n.endsWith(".frac"));
        if (files != null) {
            java.util.Arrays.sort(files);
            for (File f : files) out.add(new PresetEntry(f.getName().replaceFirst("\\.frac$", ""), "", ""));
        }
        return out;
    }

    // ---------------------------------------------------------------- for tests

    /** The animated presets shown in the Films tab, in order. */
    public List<String> filmNames() { return films.stream().map(PresetEntry::name).toList(); }

    /** The preset names shown, in order. */
    public List<String> presetNames() {
        List<String> names = new ArrayList<>();
        for (PresetEntry p : presets) names.add(p.name());
        return names;
    }

    /** Click the n-th tile of a grid (0 = presets, 1 = chains, 2 = discoveries, 3 = films). */
    void clickTile(int tab, int index) {
        grid(tab).getChildren().get(index).getOnMouseClicked().handle(null);
    }

    int tileCount(int tab) { return grid(tab).getChildren().size(); }

    int tabCount() { return tabs.getTabs().size(); }

    /** The discoveries shown, in the order shown, after the pinned parents. */
    List<String> discoveryLabels() {
        List<String> out = new ArrayList<>();
        for (DiscoveryTile t : foundTiles) out.add(t.discovery.label());
        return out;
    }

    /** Ctrl+click on the n-th tile shown. */
    void markSecondParent(int index) {
        toggleSecond((DiscoveryTile) foundGrid.getChildren().get(index));
    }

    String primaryLabel() { return primary == null ? null : primary.discovery.label(); }

    String secondLabel() { return second == null ? null : second.discovery.label(); }

    private FlowPane grid(int tab) {
        return switch (tab) { case 0 -> presetGrid; case 1 -> chainGrid; case 3 -> filmGrid; default -> foundGrid; };
    }

    javafx.scene.Parent root() { return stage.getScene().getRoot(); }
}
