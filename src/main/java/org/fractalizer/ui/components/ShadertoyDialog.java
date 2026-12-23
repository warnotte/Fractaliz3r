package org.fractalizer.ui.components;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.fractalizer.engine.ShadertoyExport;
import org.fractalizer.engine.ShadertoyExport.Result;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;
import java.util.function.Function;

/**
 * "Export to Shadertoy": the scene as the three texts Shadertoy takes, one button to copy
 * each, how full its tab would be, and what to connect there. A scene that cannot go says
 * why instead.
 *
 * The scene is taken when the window opens and again with "Update from the scene": moving
 * the camera behind the window does not change what is being pasted. The box that leaves the
 * camera to the viewer writes that same scene again.
 */
public class ShadertoyDialog {

    /** What the dialog needs from the main window, on the FX thread. */
    public interface Host {
        /** The scene as it is now, frozen; what is returned turns it into text, on any thread,
         *  with a camera the viewer moves (true) or a fixed one. */
        Function<Boolean, Result> scene();
        void openPage(String url);
    }

    private static final String SITE = "https://www.shadertoy.com/new";
    private static final String[] TABS = {"Common", "Buffer A", "Image"};
    private static final String[] WHAT = {"The fractal, its settings and its colours", "The render: one more sample per frame", "What is shown: the average, exposed"};
    private static final String[] FILES = {"1_Common.glsl", "2_BufferA.glsl", "3_Image.glsl"};

    private final Stage stage = new Stage();
    private final Host host;
    private final Label state = new Label();
    private final Label connect = wrapped("");
    private final CheckBox moving = new CheckBox("Let the viewer move the camera, with the mouse and the keys");
    private final Label[] sizes = new Label[3];
    private final Button[] copies = new Button[3];
    private final Button save = new Button("Save as files…");
    private final Button update = new Button("Update from the scene");
    private Function<Boolean, Result> frozen;
    private Result result;
    private int asked;                               // the latest request: an older answer is dropped

    public ShadertoyDialog(Window owner, Host host) {
        this.host = host;
        VBox root = new VBox(12);
        root.setPadding(new Insets(16));
        root.getStyleClass().add("shadertoy-dialog");
        moving.setSelected(true);
        moving.setOnAction(e -> write());
        root.getChildren().add(moving);
        root.getChildren().add(wrapped("1.  On shadertoy.com, start a new shader and add two tabs with the +: Common and Buffer A."));
        root.getChildren().add(wrapped("2.  Copy each text into the tab of its name, in place of what is there."));
        VBox rows = new VBox(8);
        for (int i = 0; i < 3; i++) rows.getChildren().add(row(i));
        root.getChildren().add(rows);
        root.getChildren().add(connect);
        state.setWrapText(true);
        state.getStyleClass().add("status-message");
        state.setMinHeight(Region.USE_PREF_SIZE);
        root.getChildren().add(state);

        Button site = new Button("Open shadertoy.com");
        site.setOnAction(e -> host.openPage(SITE));
        save.setOnAction(e -> saveFiles());
        update.setTooltip(new Tooltip("Take the camera and the settings as they are now"));
        update.setOnAction(e -> refresh());
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        root.getChildren().add(new HBox(8, site, save, gap, update));

        Scene scene = new Scene(root, 600, 410);
        var css = getClass().getResource("/styles.css");
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        stage.setTitle("Export to Shadertoy");
        if (owner != null) stage.initOwner(owner);
        stage.setScene(scene);
        show(null);
    }

    private static Label wrapped(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setMinHeight(Region.USE_PREF_SIZE);
        return l;
    }

    private HBox row(int i) {
        Label name = new Label(TABS[i]);
        name.setMinWidth(70);
        name.getStyleClass().add("shadertoy-tab-name");
        Label what = new Label(WHAT[i]);
        what.getStyleClass().add("status-message");
        sizes[i] = new Label();
        sizes[i].getStyleClass().add("status-chip");
        sizes[i].setMinWidth(Region.USE_PREF_SIZE);
        copies[i] = new Button("Copy");
        copies[i].setMinWidth(76);
        copies[i].setOnAction(e -> copy(i));
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox row = new HBox(10, name, what, gap, sizes[i], copies[i]);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    public void show() {
        refresh();
        stage.show();
        stage.toFront();
    }

    /** Take the scene as it is now. */
    void refresh() {
        frozen = host.scene();
        write();
    }

    /** The text of the scene taken last, made off the FX thread: up to a second for a long
     *  node graph. */
    private void write() {
        if (frozen == null) return;
        int request = ++asked;
        show(null);
        Function<Boolean, Result> work = frozen;
        boolean camera = moving.isSelected();
        Thread t = new Thread(() -> {
            Result r = work.apply(camera);
            Platform.runLater(() -> { if (request == asked) show(r); });
        }, "ShadertoyExport");
        t.setDaemon(true);
        t.start();
    }

    /** Show a result; null while it is being made. */
    void show(Result r) {
        result = r;
        boolean ready = r != null && r.problem() == null;
        for (int i = 0; i < 3; i++) {
            copies[i].setText("Copy");
            copies[i].setDisable(!ready);
            sizes[i].getStyleClass().removeIf(c -> c.startsWith("tone-"));
            sizes[i].setText(ready ? size(text(i).length()) : "–");
            if (ready) sizes[i].getStyleClass().add(text(i).length() <= ShadertoyExport.TAB_LIMIT ? "tone-ok" : "tone-error");
        }
        save.setDisable(!ready);
        connect.setText(connections(ready ? r.camera() : moving.isSelected()));
        state.setText(message(r));
    }

    static String size(int n) { return String.format(Locale.ROOT, "%,d / %,d", n, ShadertoyExport.TAB_LIMIT).replace(',', ' '); }

    static String connections(boolean camera) {
        return camera ? "3.  In Buffer A, set iChannel0 to Buffer A and iChannel1 to Keyboard. In Image, set iChannel0 to Buffer A. Press play."
                : "3.  In Buffer A, then in Image, set iChannel0 to Buffer A. Press play: the picture refines by itself.";
    }

    static String message(Result r) {
        if (r == null) return "Writing the shader…";
        if (r.problem() != null) return "This scene cannot be exported. " + r.problem();
        StringBuilder b = new StringBuilder();
        if (!r.fits()) b.append("This scene is too long for Shadertoy: a tab in red is over its limit. Fewer nodes in the graph would make it shorter.\n");
        for (String n : r.notes()) b.append(n).append('\n');
        String wait = "The page can freeze for a few seconds, up to a minute for the heaviest formulas, while the browser compiles.";
        if (!r.camera()) return b.append("The camera is fixed. ").append(wait).append(" After changing the size of the view, press rewind.").toString();
        return b.append("There, click the picture first. Drag to look around, arrows to move, Page Up / Page Down to rise and sink, Q / E to roll, R to come back to this view. "
                + "The picture is grainy while it moves and refines when it stops.\n").append(wait).toString();
    }

    private String text(int i) { return i == 0 ? result.common() : i == 1 ? result.bufferA() : result.image(); }

    private void copy(int i) {
        ClipboardContent c = new ClipboardContent();
        c.putString(text(i));
        boolean ok = Clipboard.getSystemClipboard().setContent(c);
        for (Button b : copies) b.setText("Copy");
        copies[i].setText(ok ? "Copied ✓" : "Failed");
    }

    private void saveFiles() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Folder for the three files");
        File dir = chooser.showDialog(stage);
        if (dir != null) state.setText(saveTo(dir));
    }

    /** Write the three texts in {@code dir}; what to say about it. */
    String saveTo(File dir) {
        try {
            for (int i = 0; i < 3; i++) Files.writeString(new File(dir, FILES[i]).toPath(), text(i));
            return "Saved in " + dir.getPath() + ": " + String.join(", ", FILES);
        } catch (IOException e) {
            return "Could not save in " + dir.getPath() + ": " + e.getMessage();
        }
    }

    Parent root() { return stage.getScene().getRoot(); }
}
