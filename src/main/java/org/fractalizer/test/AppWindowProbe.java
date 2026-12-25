package org.fractalizer.test;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Accordion;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToolBar;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import org.fractalizer.GLSLFractalizerApp;
import org.fractalizer.animation.Timeline;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.GraphNode;
import org.fractalizer.graph.NodeGraphAnimationHelper;
import org.fractalizer.ui.AnimationManager;
import org.fractalizer.ui.GLSLFractalizerController;
import org.fractalizer.ui.panels.FractalPanel;
import org.fractalizer.ui.panels.Refreshable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The application itself, started as it starts, in its own window, and used as a person uses it: the status
 * bar's "Presets & Chains…" button, the Films tab, a click on a film's thumbnail, the "DLSS while moving" box
 * of the Quality tab, the timeline's Play button. Nothing of the application is replaced: its class is only
 * extended to learn when its window is up, its own controls are pressed from a second thread, and pictures of
 * the window are kept (the scene as JavaFX draws it, and once the screen itself).
 *
 * Each film: loaded from the browser, left a moment to refine, played for a number of seconds or to its end;
 * every second the timeline's time and what the status bar says (images a second, sizes, light, DLSS), and
 * once how much the image changes in 0.7 s. Then, if asked:
 *   select      the node a film moves is selected in the editor first (its sliders are then refreshed at every
 *               frame), and at every second the scene's own values are compared with what the tracks say
 *   chain=NAME  Play at the end of the last film must start it again; that chain is then loaded from the
 *               browser while the film plays: the timeline must be empty and stopped, the camera still
 *   breakpanel  a panel that throws at every refresh is added to the application's own list of panels, then the
 *               first film is loaded from the browser and played: it must arrive whole (no error window, its
 *               keyframes on the timeline) and go on, nothing may reach the application's thread
 *
 * FAIL (exit 1) when anything is thrown, when a film does not load or does not play, when an error box opens,
 * or when one of the checks above does not hold. It leaves as File > Exit does. One at a time on the GPU, and
 * not while the application is open elsewhere. Started from the class path, as exec:java starts it (the module
 * does not export this package to JavaFX's launcher).
 *
 *   AppWindowProbe outDir FILM_A,FILM_B,... secondsPerFilm [nodlss] [select] [chain=NAME] [breakpanel]
 *
 * This is where a Play button left on Pause by a film that had ended, a Play that started nothing at a film's
 * end, a timeline left playing over a scene without a film, and the film of the scene before kept by a chain
 * were seen: none of them shows in a harness that draws without the window.
 */
public final class AppWindowProbe {

    private AppWindowProbe() { }

    public static void main(String[] args) {
        if (args.length < 3) {
            System.out.println("AppWindowProbe outDir FILM_A,FILM_B,... secondsPerFilm [nodlss] [select] [chain=NAME] [breakpanel]");
            System.exit(2);
        }
        App.run(args);
    }

    /** The application, extended only to learn when its window is up and to read what the checks compare. */
    public static class App extends GLSLFractalizerApp {

        static File out;
        static PrintWriter log;
        static String[] films;
        static double seconds;
        static boolean wantDlss = true;
        /** A hybrid chain to load from the browser after the films, while the last film plays. */
        static String chain;
        /** Whether to end with a panel that throws at every refresh while the first film plays again. */
        static boolean breakPanel;
        /** Whether to select, in the node editor, the node each film moves. */
        static boolean select;
        static final List<String> thrown = new CopyOnWriteArrayList<>();
        static final List<String> failures = new CopyOnWriteArrayList<>();
        static volatile String now = "starting";

        static void run(String[] a) {
            out = new File(a[0]);
            out.mkdirs();
            films = a[1].split(",");
            seconds = Double.parseDouble(a[2]);
            for (int i = 3; i < a.length; i++) {
                if (a[i].equals("nodlss")) wantDlss = false;
                if (a[i].startsWith("chain=")) chain = a[i].substring(6);
                if (a[i].equals("breakpanel")) breakPanel = true;
                if (a[i].equals("select")) select = true;
            }
            try {
                log = new PrintWriter(new FileWriter(new File(out, "journal.txt")), true);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                String s = now + " | thread " + t.getName() + " | " + e;
                thrown.add(s);
                say("THROWN " + s);
                e.printStackTrace(log);
                log.flush();
            });
            say("launching the application");
            Application.launch(App.class);
            say("the application has ended");
            boolean ok = thrown.isEmpty() && failures.isEmpty();
            say((ok ? "PASS" : "FAIL") + " | thrown: " + thrown.size() + " | failures: " + failures);
            log.close();
            System.exit(ok ? 0 : 1);
        }

        @Override
        public void start(Stage stage) {
            super.start(stage);
            Thread d = new Thread(() -> drive(stage), "driver");
            d.setDaemon(true);
            d.start();
        }

        // ---------------------------------------------------------------- the visit

        void drive(Stage stage) {
            try {
                waitFor("the main window", 300, () -> button(stage, "Presets & Chains"));
                pause(8000);
                say("main window up: " + fx(() -> String.format(Locale.ROOT, "%.0fx%.0f at %.0f,%.0f, title '%s'",
                        stage.getWidth(), stage.getHeight(), stage.getX(), stage.getY(), stage.getTitle())));
                shot(stage, "00_started");
                int i = 0;
                for (String film : films) {
                    i++;
                    try {
                        play(stage, film, i);
                    } catch (Throwable t) {
                        fail(film + ": " + t);
                        t.printStackTrace(log);
                        closeDialogs("after a failure on " + film);
                    }
                }
                if (chain != null) {
                    try {
                        chainAfterFilm(stage);
                    } catch (Throwable t) {
                        fail("chain after a film: " + t);
                        t.printStackTrace(log);
                        closeDialogs("after the chain");
                    }
                }
                if (breakPanel) {
                    try {
                        aPanelThatThrows(stage);
                    } catch (Throwable t) {
                        fail("a panel that throws: " + t);
                        t.printStackTrace(log);
                        closeDialogs("after the panel that throws");
                    }
                }
                now = "leaving";
                pause(2000);
            } catch (Throwable t) {
                fail("the visit: " + t);
                t.printStackTrace(log);
            } finally {
                leave(stage);
            }
        }

        void play(Stage stage, String film, int index) throws Exception {
            String tag = String.format("%02d_%s", index, film.replace("FILM_", ""));
            String caption = film.substring("FILM_".length()).replace('_', ' ');
            now = film + " (opening the browser)";
            int thrownBefore = thrown.size();

            // The status bar's button, then the Films tab, then the film's thumbnail.
            fx(() -> { button(stage, "Presets & Chains").fire(); return null; });
            Stage browser = (Stage) waitFor("the browser", 20, () -> window("Presets & Chains"));
            String tabs = fx(() -> {
                TabPane pane = (TabPane) browser.getScene().getRoot();
                StringBuilder names = new StringBuilder();
                for (Tab t : pane.getTabs()) {
                    names.append(t.getText()).append(" | ");
                    if (t.getText().startsWith("Films")) pane.getSelectionModel().select(t);
                }
                return names.toString();
            });
            pause(700);
            if (index == 1) {
                say("browser tabs: " + tabs);
                shot(browser, "00_browser_films");
                say("films in the browser: " + fx(() -> {
                    TabPane pane = (TabPane) browser.getScene().getRoot();
                    List<String> names = new ArrayList<>();
                    for (Tab t : pane.getTabs()) if (t.getText().startsWith("Films")) {
                        walk(t.getContent(), n -> { if (n.getUserData() instanceof String s && n.getOnMouseClicked() != null) names.add(s); });
                    }
                    return names.toString();
                }));
            }
            now = film + " (loading)";
            boolean clicked = fx(() -> {
                TabPane pane = (TabPane) browser.getScene().getRoot();
                Node[] tile = new Node[1];
                for (Tab t : pane.getTabs()) if (t.getText().startsWith("Films")) {
                    walk(t.getContent(), n -> { if (caption.equals(n.getUserData()) && n.getOnMouseClicked() != null) tile[0] = n; });
                }
                if (tile[0] == null) return false;
                Event.fireEvent(tile[0], new MouseEvent(MouseEvent.MOUSE_CLICKED, 10, 10, 10, 10, MouseButton.PRIMARY, 1,
                        false, false, false, false, false, false, false, true, false, true, (PickResult) null));
                return true;
            });
            if (!clicked) throw new IllegalStateException("no thumbnail named '" + caption + "' in the Films tab");
            // Close the browser as its cross does.
            fx(() -> {
                WindowEvent e = new WindowEvent(browser, WindowEvent.WINDOW_CLOSE_REQUEST);
                Event.fireEvent(browser, e);
                if (!e.isConsumed()) browser.hide();
                return null;
            });
            waitFor("the film's name in the title", 60, () -> stage.getTitle().contains(film) ? Boolean.TRUE : null);
            closeDialogs("after loading " + film);
            say(film + " loaded: title '" + fx(stage::getTitle) + "', status: " + status(stage));

            // The Quality tab's box, once: it stays ticked for the films that follow.
            if (index == 1) {
                String box = fx(() -> {
                    CheckBox c = (CheckBox) find(stage.getScene().getRoot(),
                            n -> n instanceof CheckBox cb && cb.getText() != null && cb.getText().startsWith("DLSS"));
                    if (c == null) return "no DLSS box found";
                    reveal(stage, c);
                    String before = "'" + c.getText() + "' disabled=" + c.isDisabled() + " ticked=" + c.isSelected();
                    if (wantDlss && !c.isDisabled() && !c.isSelected()) c.fire();
                    return before + " -> ticked=" + c.isSelected();
                });
                say("the DLSS box: " + box);
                pause(1500);
                say("the DLSS box after: " + fx(() -> {
                    CheckBox c = (CheckBox) find(stage.getScene().getRoot(),
                            n -> n instanceof CheckBox cb && cb.getText() != null && cb.getText().startsWith("DLSS"));
                    return c == null ? "gone" : "'" + c.getText() + "' disabled=" + c.isDisabled() + " ticked=" + c.isSelected();
                }));
            }
            if (select) say(film + ": " + nodes(true));
            // The first image of the film, refined a little.
            pause(6000);
            shot(stage, tag + "_a_loaded");
            say(film + " at rest before playing: " + status(stage) + " | " + timeline() + " | viewport " + viewport());

            // Play.
            now = film + " (playing)";
            String pressed = fx(() -> {
                Node widget = find(stage.getScene().getRoot(), n -> n.getClass().getSimpleName().equals("TimelineWidget"));
                Button b = (Button) find(widget == null ? stage.getScene().getRoot() : widget,
                        n -> n instanceof Button bb && "\u25B6".equals(bb.getText()));
                if (b == null) return "no Play button";
                b.fire();
                return "Play pressed (timeline widget " + (widget == null ? "not found" : "found") + ")";
            });
            say(film + ": " + pressed);
            if (pressed.startsWith("no")) throw new IllegalStateException(pressed);
            long start = System.nanoTime();
            int k = 0;
            boolean screenKept = false;
            double lastTime = -1;
            int advanced = 0;
            while ((System.nanoTime() - start) / 1e9 < seconds) {
                pause(1000);
                k++;
                String t = timeline();
                double at = timelineSeconds();
                if (at > lastTime + 0.2) advanced++;
                lastTime = at;
                say(String.format(Locale.ROOT, "  %s +%2d s | %s | %s", film, k, t, status(stage)));
                if (select) {
                    String follows = nodes(false);
                    say("  " + film + ": " + follows);
                    if (follows.contains("NOT")) fail(film + ": " + follows);
                }
                if (k % 2 == 1) shot(stage, String.format("%s_b_play_%02d", tag, k));
                if (!screenKept && k == 3 && index == 1) { screen(stage, tag + "_screen_itself"); screenKept = true; }
                if (k == 4) {
                    double change = viewportChange(stage, 700);
                    say(String.format(Locale.ROOT, "  %s: the image changes by %.2f levels of 255 in 0.7 s", film, change));
                    if (change < 0.05) fail(film + ": the image does not change while the film plays");
                }
                if (!playing()) { say("  " + film + ": the timeline stopped by itself (its end)"); break; }
            }
            if (advanced < 2) fail(film + ": the timeline did not advance while playing");
            // Pause, as the same button does while it plays.
            String paused = fx(() -> {
                Button b = transport(stage, "\u23F8");
                if (b == null) return "already stopped";
                b.fire();
                return "paused";
            });
            now = film + " (at rest after playing)";
            pause(4000);
            shot(stage, tag + "_c_rest");
            say(film + " " + paused + ", at rest: " + status(stage) + " | " + timeline());
            closeDialogs("after playing " + film);
            int during = thrown.size() - thrownBefore;
            say(film + (during == 0 ? ": nothing thrown" : ": " + during + " THROWN"));
        }

        /** The film left on the timeline must not move the scene that is loaded after it from the browser's chains. */
        void chainAfterFilm(Stage stage) throws Exception {
            now = "chain " + chain + " after a film";
            String pressed = fx(() -> {
                Button b = transport(stage, "\u25B6");
                if (b == null) return "no Play button";
                b.fire();
                return "Play pressed";
            });
            pause(1500);
            say("the last film again (" + pressed + "): " + timeline() + " | " + keyed() + " | camera " + java.util.Arrays.toString(cameraPosition()));
            if (!playing()) fail("Play at the end of the last film did not start it again: " + timeline());
            fx(() -> { button(stage, "Presets & Chains").fire(); return null; });
            Stage browser = (Stage) waitFor("the browser", 20, () -> window("Presets & Chains"));
            boolean clicked = fx(() -> {
                TabPane pane = (TabPane) browser.getScene().getRoot();
                Node[] tile = new Node[1];
                for (Tab t : pane.getTabs()) if (t.getText().startsWith("Hybrid chains")) {
                    pane.getSelectionModel().select(t);
                    walk(t.getContent(), n -> { if (chain.equals(n.getUserData()) && n.getOnMouseClicked() != null) tile[0] = n; });
                }
                if (tile[0] == null) return false;
                Event.fireEvent(tile[0], new MouseEvent(MouseEvent.MOUSE_CLICKED, 10, 10, 10, 10, MouseButton.PRIMARY, 1,
                        false, false, false, false, false, false, false, true, false, true, (PickResult) null));
                return true;
            });
            if (!clicked) throw new IllegalStateException("no chain named '" + chain + "' in the browser");
            fx(() -> {
                WindowEvent e = new WindowEvent(browser, WindowEvent.WINDOW_CLOSE_REQUEST);
                Event.fireEvent(browser, e);
                if (!e.isConsumed()) browser.hide();
                return null;
            });
            pause(1000);
            say("1 s after the chain was loaded: " + timeline() + " | status " + status(stage) + " | play button "
                    + fx(() -> transport(stage, "\u25B6") != null ? "offers Play" : transport(stage, "\u23F8") != null ? "offers Pause" : "not found"));
            pause(4000);
            say("5 s after the chain was loaded: " + timeline() + " | status " + status(stage));
            String keyed = keyed();
            float[] c1 = cameraPosition();
            pause(2500);
            float[] c2 = cameraPosition();
            shot(stage, "90_chain_after_film");
            double moved = Math.sqrt(Math.pow(c1[0] - c2[0], 2) + Math.pow(c1[1] - c2[1], 2) + Math.pow(c1[2] - c2[2], 2));
            say("the chain '" + chain + "' loaded while the film played: status " + status(stage) + " | " + timeline() + " | " + keyed
                    + String.format(Locale.ROOT, " | camera %s then %s (moved %.5f in 2.5 s)", java.util.Arrays.toString(c1), java.util.Arrays.toString(c2), moved));
            if (!keyed.startsWith("0 ")) fail("the chain keeps the keyframes of the film before it: " + keyed);
            if (moved > 1e-6) fail("the film before it still moves the chain's camera");
            fx(() -> {
                Button b = transport(stage, "\u23F8");
                if (b != null) b.fire();
                return null;
            });
            pause(1500);
            closeDialogs("after the chain");
        }

        /** A panel that cannot show a value must stop neither the loading of a scene nor a film: one that throws
         *  at every refresh is added to the application's own list of panels, then the first film is loaded from
         *  the browser (it must arrive whole: no error window, its keyframes on the timeline) and played. */
        @SuppressWarnings("unchecked")
        void aPanelThatThrows(Stage stage) throws Exception {
            String film = films[0];
            now = "a panel that throws (loading " + film + ")";
            String caption = film.substring("FILM_".length()).replace('_', ' ');
            // In the list before the film is loaded: loading a scene refreshes the panels too.
            Field f = GLSLFractalizerApp.class.getDeclaredField("refreshablePanels");
            f.setAccessible(true);
            List<Refreshable> panels = (List<Refreshable>) f.get(this);
            Refreshable broken = suppress -> {
                throw new IllegalArgumentException("a panel that cannot show a value (made for this check)");
            };
            int before = thrown.size();
            fx(() -> { panels.add(broken); return null; });
            fx(() -> { button(stage, "Presets & Chains").fire(); return null; });
            Stage browser = (Stage) waitFor("the browser", 20, () -> window("Presets & Chains"));
            // The click is posted, not waited for: a load that fails opens an error window and stays in it.
            boolean[] clicked = {true};
            Platform.runLater(() -> {
                TabPane pane = (TabPane) browser.getScene().getRoot();
                Node[] tile = new Node[1];
                for (Tab t : pane.getTabs()) if (t.getText().startsWith("Films")) {
                    pane.getSelectionModel().select(t);
                    walk(t.getContent(), n -> { if (caption.equals(n.getUserData()) && n.getOnMouseClicked() != null) tile[0] = n; });
                }
                if (tile[0] == null) { clicked[0] = false; return; }
                Event.fireEvent(tile[0], new MouseEvent(MouseEvent.MOUSE_CLICKED, 10, 10, 10, 10, MouseButton.PRIMARY, 1,
                        false, false, false, false, false, false, false, true, false, true, (PickResult) null));
            });
            String arrived = (String) waitFor("the film or an error window", 60, () -> {
                if (!clicked[0]) return "no thumbnail";
                if (window("Load Error") != null) return "error";
                return stage.getTitle().contains(film) && !keyed().startsWith("0 ") ? "loaded" : null;
            });
            if (arrived.equals("no thumbnail")) throw new IllegalStateException("no thumbnail named '" + caption + "'");
            if (arrived.equals("error")) {
                fail("a panel that throws: the film was not loaded (the application's Load Error window), timeline " + keyed());
                fx(() -> { ((Stage) window("Load Error")).close(); return null; });
                pause(500);
            }
            fx(() -> {
                WindowEvent e = new WindowEvent(browser, WindowEvent.WINDOW_CLOSE_REQUEST);
                Event.fireEvent(browser, e);
                if (!e.isConsumed()) browser.hide();
                return null;
            });
            if (arrived.equals("error")) {
                fx(() -> { panels.remove(broken); return null; });
                return;
            }
            say("with a panel that throws at every refresh, the film loaded whole: " + keyed());
            pause(5000);
            now = "a panel that throws (playing " + film + ")";
            fx(() -> {
                Button b = transport(stage, "\u25B6");
                if (b != null) b.fire();
                return null;
            });
            pause(2500);
            double at1 = timelineSeconds();
            double change = viewportChange(stage, 700);
            pause(1500);
            double at2 = timelineSeconds();
            shot(stage, "95_a_panel_throws");
            String status = status(stage);
            fx(() -> {
                Button b = transport(stage, "\u23F8");
                if (b != null) b.fire();
                return null;
            });
            pause(1000);
            fx(() -> { panels.remove(broken); return null; });
            int reached = thrown.size() - before;
            say(String.format(Locale.ROOT, "with a panel that throws at every refresh: %d exceptions reached the application's thread, "
                    + "the timeline went from %.2f to %.2f s, the image changed by %.2f levels of 255 in 0.7 s | status %s",
                    reached, at1, at2, change, status));
            if (reached > 0) fail("a panel that throws stops the frame: " + reached + " exceptions in about 5 s of film");
            if (!(at2 > at1 + 0.5)) fail("a panel that throws: the film did not play (timeline " + at1 + " then " + at2 + ")");
            if (change < 0.05) fail("a panel that throws: the image does not change while the film plays");
            now = "after the panel that throws";
            pause(1500);
        }

        /** How much the viewport's image changes over a moment: the mean difference of its pixels, in levels of 255. */
        double viewportChange(Stage stage, long ms) {
            try {
                Field f = GLSLFractalizerApp.class.getDeclaredField("imageView");
                f.setAccessible(true);
                ImageView v = (ImageView) f.get(this);
                WritableImage a = fx(() -> v.snapshot(null, null));
                pause(ms);
                WritableImage b = fx(() -> v.snapshot(null, null));
                int w = (int) Math.min(a.getWidth(), b.getWidth()), h = (int) Math.min(a.getHeight(), b.getHeight());
                double sum = 0;
                long n = 0;
                for (int y = 2; y < h; y += 6) for (int x = 2; x < w; x += 6) {
                    int p = a.getPixelReader().getArgb(x, y), q = b.getPixelReader().getArgb(x, y);
                    sum += Math.abs(((p >> 16) & 255) - ((q >> 16) & 255)) + Math.abs(((p >> 8) & 255) - ((q >> 8) & 255))
                            + Math.abs((p & 255) - (q & 255));
                    n += 3;
                }
                return n == 0 ? 0 : sum / n;
            } catch (Exception e) {
                say("the image's change could not be measured: " + e);
                return Double.NaN;
            }
        }

        /** The node parameters a film moves: what the scene holds against what their tracks say at the timeline's
         *  time; with select, the node that holds the last of them is selected in the editor as a click would. */
        String nodes(boolean selectIt) {
            try {
                Field cf = GLSLFractalizerApp.class.getDeclaredField("controller");
                cf.setAccessible(true);
                var controller = (GLSLFractalizerController) cf.get(this);
                Field pf = GLSLFractalizerApp.class.getDeclaredField("fractalPanel");
                pf.setAccessible(true);
                var panel = (FractalPanel) pf.get(this);
                Timeline tl = manager().getTimeline();
                return fx(() -> {
                    if (!(controller.getParams() instanceof NodeGraphParams ngp)) return "not a node graph";
                    double time = tl.getCurrentTime(), worst = 0;
                    int n = 0;
                    GraphNode moved = null;
                    StringBuilder names = new StringBuilder();
                    for (var info : NodeGraphAnimationHelper.discoverAnimatableParameters(ngp.getGraphRoot())) {
                        for (var ap : info.parameters()) {
                            var track = tl.getTrack(info.nodeName() + "." + ap.name());
                            if (track == null || !track.hasKeyframes()) continue;
                            double want = ((Number) track.getValue(time)).doubleValue();
                            double has = ((Number) ap.getter().get()).doubleValue();
                            worst = Math.max(worst, Math.abs(want - has));
                            n++;
                            moved = info.node();
                            names.append(info.nodeName()).append('.').append(ap.name()).append(String.format(Locale.ROOT, "=%.4f ", has));
                        }
                    }
                    String selected = "";
                    if (selectIt && moved != null) {
                        panel.getNodeGraphEditor().selectNode(moved);
                        selected = " | selected in the editor: " + moved.getName();
                    } else if (selectIt) {
                        panel.getNodeGraphEditor().selectNode(ngp.getGraphRoot());
                        selected = " | no node moves: the root selected, " + ngp.getGraphRoot().getName();
                    }
                    // As loaded, a film shows the scene's own values (often its last picture): the tracks take over
                    // when the timeline moves, so the two are compared while it plays only.
                    String against = n == 0 || selectIt ? "" : String.format(Locale.ROOT,
                            " | furthest from its track %.6f%s", worst, worst > 1e-4 ? " NOT what the track says" : "");
                    return n + " node parameters moved by the film " + names.toString().trim() + against + selected;
                });
            } catch (Exception e) {
                return "nodes unreadable: " + e;
            }
        }

        /** A button of the timeline's own transport bar, by its glyph: the editor of a selected node has buttons
         *  with the same glyphs. Called on the application's thread. */
        Button transport(Stage stage, String glyph) {
            Node widget = find(stage.getScene().getRoot(), n -> n.getClass().getSimpleName().equals("TimelineWidget"));
            return widget == null ? null : (Button) find(widget, n -> n instanceof Button bb && glyph.equals(bb.getText()));
        }

        /** How many of the timeline's tracks hold keyframes, and which. */
        String keyed() {
            try {
                Timeline tl = manager().getTimeline();
                List<String> names = new ArrayList<>();
                for (var t : tl.getTracks()) if (t.hasKeyframes()) names.add(t.getName());
                return names.size() + " tracks with keyframes" + (names.isEmpty() ? "" : " " + names);
            } catch (Exception e) {
                return "tracks unreadable: " + e;
            }
        }

        float[] cameraPosition() {
            try {
                Field f = GLSLFractalizerApp.class.getDeclaredField("controller");
                f.setAccessible(true);
                var c = (GLSLFractalizerController) f.get(this);
                return ((AbstractFractalParams) c.getParams()).getCamera().getPosition().clone();
            } catch (Exception e) {
                return new float[]{Float.NaN, Float.NaN, Float.NaN};
            }
        }

        void leave(Stage stage) {
            try {
                closeDialogs("before leaving");
                say("leaving as File > Exit does");
                Platform.runLater(() -> {
                    MenuItem exit = null;
                    MenuBar bar = (MenuBar) find(stage.getScene().getRoot(), n -> n instanceof MenuBar);
                    if (bar != null) for (Menu m : bar.getMenus()) for (MenuItem it : m.getItems())
                        if ("Exit".equals(it.getText())) exit = it;
                    if (exit != null) exit.fire(); else Platform.exit();
                });
            } catch (Throwable t) {
                say("leaving failed: " + t);
                Platform.exit();
            }
        }

        // ---------------------------------------------------------------- what the window says

        /** The status bar's chips and message, as text. */
        String status(Stage stage) {
            try {
                return fx(() -> {
                    Node bar = find(stage.getScene().getRoot(), n -> n.getClass().getSimpleName().equals("StatusBar"));
                    if (bar == null) return "no status bar";
                    StringBuilder s = new StringBuilder();
                    walk(bar, n -> {
                        if (n instanceof Label l && l.getText() != null && !l.getText().isBlank() && l.isVisible())
                            s.append('[').append(l.getText().replace('\n', ' ')).append("] ");
                    });
                    return s.toString().trim();
                });
            } catch (Exception e) {
                return "status unreadable: " + e;
            }
        }

        AnimationManager manager() throws Exception {
            Field f = GLSLFractalizerApp.class.getDeclaredField("animationManager");
            f.setAccessible(true);
            return (AnimationManager) f.get(this);
        }

        double timelineSeconds() {
            try {
                return manager().getTimeline().getCurrentTime();
            } catch (Exception e) {
                return -1;
            }
        }

        boolean playing() {
            try {
                return manager().getTimeline().isPlaying();
            } catch (Exception e) {
                return true;
            }
        }

        String timeline() {
            try {
                Timeline tl = manager().getTimeline();
                return String.format(Locale.ROOT, "timeline %.2f of %.0f s, %s", tl.getCurrentTime(), tl.getDuration(),
                        tl.isPlaying() ? "playing" : "stopped");
            } catch (Exception e) {
                return "timeline unreadable: " + e;
            }
        }

        String viewport() {
            try {
                Field f = GLSLFractalizerApp.class.getDeclaredField("imageView");
                f.setAccessible(true);
                ImageView v = (ImageView) f.get(this);
                return fx(() -> {
                    var b = v.localToScene(v.getBoundsInLocal());
                    var img = v.getImage();
                    return String.format(Locale.ROOT, "shown %.0fx%.0f at %.0f,%.0f, image %s", b.getWidth(), b.getHeight(),
                            b.getMinX(), b.getMinY(), img == null ? "none" : (int) img.getWidth() + "x" + (int) img.getHeight());
                });
            } catch (Exception e) {
                return "unreadable: " + e;
            }
        }

        // ---------------------------------------------------------------- pictures

        void shot(Window w, String name) {
            try {
                WritableImage img = fx(() -> w.getScene().snapshot(null));
                png(img, new File(out, name + ".png"));
            } catch (Exception e) {
                say("no picture " + name + ": " + e);
            }
        }

        /** The screen itself where the window stands: what a person would see, were the display on. */
        void screen(Stage stage, String name) {
            try {
                WritableImage img = fx(() -> new javafx.scene.robot.Robot().getScreenCapture(null,
                        stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight()));
                png(img, new File(out, name + ".png"));
            } catch (Exception e) {
                say("no screen capture " + name + ": " + e);
            }
        }

        /** A picture JavaFX drew, as a PNG (the module has no javafx.swing to do it). */
        static void png(WritableImage img, File file) throws java.io.IOException {
            int w = (int) img.getWidth(), h = (int) img.getHeight();
            int[] pixels = new int[w * h];
            img.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), pixels, 0, w);
            BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            b.setRGB(0, 0, w, h, pixels, 0, w);
            ImageIO.write(b, "png", file);
        }

        // ---------------------------------------------------------------- error boxes

        /** Any dialog that is open is an error the application reports: kept, said, and closed by its own button. */
        void closeDialogs(String when) {
            try {
                List<String> found = fx(() -> {
                    List<String> texts = new ArrayList<>();
                    for (Window w : new ArrayList<>(Window.getWindows())) {
                        if (!w.isShowing() || w.getScene() == null) continue;
                        if (w.getScene().getRoot() instanceof DialogPane pane) {
                            texts.add("'" + (w instanceof Stage s ? s.getTitle() : "?") + "': " + pane.getContentText());
                            WritableImage img = w.getScene().snapshot(null);
                            try {
                                png(img, new File(out, "dialog_" + System.currentTimeMillis() + ".png"));
                            } catch (Exception ignored) { }
                            Node ok = find(pane, n -> n instanceof Button);
                            if (ok instanceof Button b) b.fire(); else w.hide();
                        }
                    }
                    return texts;
                });
                for (String t : found) fail("a dialog opened " + when + ": " + t);
            } catch (Exception e) {
                say("dialogs unreadable " + when + ": " + e);
            }
        }

        // ---------------------------------------------------------------- finding controls

        static Button button(Stage stage, String textStart) {
            if (stage.getScene() == null) return null;
            return (Button) find(stage.getScene().getRoot(),
                    n -> n instanceof Button b && b.getText() != null && b.getText().startsWith(textStart));
        }

        static Window window(String title) {
            for (Window w : Window.getWindows())
                if (w.isShowing() && w instanceof Stage s && title.equals(s.getTitle())) return w;
            return null;
        }

        static Node find(Node root, Predicate<Node> p) {
            Node[] hit = new Node[1];
            walk(root, n -> { if (hit[0] == null && p.test(n)) hit[0] = n; });
            return hit[0];
        }

        /** Every node under one, the contents of tabs that are not shown included. */
        static void walk(Node n, Consumer<Node> c) {
            if (n == null) return;
            c.accept(n);
            if (n instanceof TabPane tp) { for (Tab t : tp.getTabs()) walk(t.getContent(), c); return; }
            if (n instanceof ScrollPane sp) { walk(sp.getContent(), c); return; }
            if (n instanceof SplitPane sp) { for (Node i : sp.getItems()) walk(i, c); return; }
            if (n instanceof TitledPane tp) { walk(tp.getContent(), c); return; }
            if (n instanceof Accordion a) { for (TitledPane t : a.getPanes()) walk(t, c); return; }
            if (n instanceof ToolBar tb) { for (Node i : tb.getItems()) walk(i, c); return; }
            if (n instanceof Parent p) for (Node k : new ArrayList<>(p.getChildrenUnmodifiable())) walk(k, c);
        }

        /** Shows the tab a control sits in, and opens the pane that holds it. */
        static void reveal(Stage stage, Node target) {
            walk(stage.getScene().getRoot(), n -> {
                if (n instanceof TabPane tp) for (Tab t : tp.getTabs()) {
                    boolean[] inside = new boolean[1];
                    walk(t.getContent(), k -> { if (k == target) inside[0] = true; });
                    if (inside[0]) tp.getSelectionModel().select(t);
                }
                if (n instanceof TitledPane tp) {
                    boolean[] inside = new boolean[1];
                    walk(tp.getContent(), k -> { if (k == target) inside[0] = true; });
                    if (inside[0]) tp.setExpanded(true);
                }
            });
        }

        // ---------------------------------------------------------------- plumbing

        static <T> T fx(Callable<T> c) throws Exception {
            CompletableFuture<T> f = new CompletableFuture<>();
            Platform.runLater(() -> {
                try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); }
            });
            try {
                return f.get(60, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                throw new IllegalStateException("the JavaFX thread did not answer in 60 s (" + now + ")");
            }
        }

        static Object waitFor(String what, int seconds, Callable<Object> c) throws Exception {
            long end = System.nanoTime() + seconds * 1_000_000_000L;
            while (System.nanoTime() < end) {
                Object o = fx(c);
                if (o != null) return o;
                pause(250);
            }
            throw new IllegalStateException(what + " did not come in " + seconds + " s");
        }

        static void pause(long ms) {
            try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
        }

        static void fail(String s) {
            failures.add(s);
            say("FAIL " + s);
        }

        static synchronized void say(String s) {
            String line = LocalTime.now().withNano(0) + " " + s;
            System.out.println(line);
            if (log != null) { log.println(line); log.flush(); }
        }
    }
}
