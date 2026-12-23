package org.fractalizer.ui.components;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.Duration;
import org.fractalizer.render.ViewportEvent.Dlss;
import org.fractalizer.render.ViewportEvent.Frame;
import org.fractalizer.render.ViewportEvent.Phase;
import org.fractalizer.render.ViewportEvent.Precision;
import org.fractalizer.render.ViewportEvent.Status;
import org.fractalizer.render.ViewportEvent.ViewportImage;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * What the viewport is doing, live: its state, the images per second, the size they are drawn
 * at, how they are lit, DLSS and deep precision. The chips describe the image on screen, from
 * the {@link Frame} it came with, not what the panels ask for: a feature that is on and not
 * used says so, and why. Green works, amber is held back, red failed, grey is off.
 */
public class StatusBar extends HBox {

    public enum Tone { OFF, OK, BUSY, WARN, ERROR }
    /** What one chip shows. */
    public record Chip(String text, Tone tone, String detail) {}

    private static final double MESSAGE_SECONDS = 8;

    private final Label state = chip(), rate = chip(), size = chip(), light = chip(), dlss = chip(), deep = chip();
    private final Label message = new Label();
    private final ProgressBar progress = new ProgressBar(0);
    private final ArrayDeque<Long> shown = new ArrayDeque<>();
    private Status status = Status.preview();
    private long phaseStart = System.nanoTime(), messageAt;
    private Frame frame;
    private boolean dlssInstalled;
    private String dlssError;

    public StatusBar(Node... actions) {
        super(6);
        getStyleClass().add("viewport-status");
        setPadding(new Insets(3, 10, 3, 10));
        setAlignment(Pos.CENTER_LEFT);
        // wide enough not to push the others about as they count
        state.setMinWidth(185);
        rate.setMinWidth(62);
        progress.setPrefWidth(120);
        progress.setMinWidth(60);
        message.getStyleClass().add("status-message");
        message.setMinWidth(0);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);
        getChildren().addAll(state, progress, rate, size, light, dlss, deep, message);
        getChildren().addAll(actions);
        for (Node a : actions) if (a instanceof Region r) r.setMinWidth(Region.USE_PREF_SIZE);
        Timeline tick = new Timeline(new KeyFrame(Duration.millis(250), e -> refresh()));
        tick.setCycleCount(Animation.INDEFINITE);
        sceneProperty().addListener((o, was, now) -> { if (now == null) tick.stop(); else tick.play(); });
        refresh();
    }

    private static Label chip() {
        Label l = new Label();
        l.getStyleClass().add("status-chip");
        l.setMinWidth(Region.USE_PREF_SIZE);
        l.setTooltip(new Tooltip());
        return l;
    }

    // ---- what happens ------------------------------------------------------------------

    public void onImage(ViewportImage image) {
        frame = image.frame();
        shown.addLast(System.nanoTime());
        refresh();
    }

    public void onStatus(Status s) {
        if (s.phase() != status.phase()) {
            phaseStart = System.nanoTime();
            if (s.phase() == Phase.PREVIEW) shown.clear();      // a new move: the rest before it does not count
        }
        status = s;
        if (s.phase() == Phase.ERROR && s.message() != null && s.message().startsWith("DLSS")) dlssError = s.message();
        refresh();
    }

    /** Whether DLSS can be had at all, and what it answered when it was last switched. */
    public void setDlss(boolean installed, String error) {
        dlssInstalled = installed;
        dlssError = error;
        refresh();
    }

    /** Something said once (a file loaded, a focus picked); it goes away by itself. */
    public void say(String text) {
        message.setText(text);
        message.setTooltip(new Tooltip(text));
        messageAt = System.nanoTime();
    }

    /** The progress of work that is not the viewport's (a video export). */
    public void setProgress(double p) { progress.setProgress(p); }

    // ---- what is shown -----------------------------------------------------------------

    private void refresh() {
        long now = System.nanoTime();
        while (!shown.isEmpty() && now - shown.peekFirst() > 1_000_000_000L) shown.removeFirst();
        set(state, stateChip(status, (now - phaseStart) / 1e9));
        set(rate, rateChip(status.phase() == Phase.PREVIEW ? shown.size() : 0, shown.isEmpty() ? 0 : (shown.peekLast() - shown.peekFirst()) / 1e9));
        set(size, sizeChip(frame));
        set(light, lightChip(frame));
        set(dlss, dlssChip(frame, dlssInstalled, dlssError));
        set(deep, deepChip(frame));
        switch (status.phase()) {
            case COMPILING -> progress.setProgress(-1);      // a driver compile has no progress
            case REFINING -> progress.setProgress(status.progress());
            case DONE -> progress.setProgress(1);
            case PREVIEW, ERROR -> progress.setProgress(0);
            case PAUSED -> { }                               // someone else's work: setProgress
        }
        if (messageAt != 0 && (now - messageAt) / 1e9 > MESSAGE_SECONDS) {
            message.setText("");
            message.setTooltip(null);
            messageAt = 0;
        }
    }

    private static void set(Label l, Chip c) {
        if (!c.text().equals(l.getText())) l.setText(c.text());
        if (!c.detail().equals(l.getTooltip().getText())) l.getTooltip().setText(c.detail());
        String tone = "tone-" + c.tone().name().toLowerCase(Locale.ROOT);
        if (!l.getStyleClass().contains(tone)) {
            l.getStyleClass().removeIf(s -> s.startsWith("tone-"));
            l.getStyleClass().add(tone);
        }
    }

    static Chip stateChip(Status s, double seconds) {
        return switch (s.phase()) {
            case COMPILING -> new Chip(String.format(Locale.ROOT, "Compiling shader… %.0f s", seconds), Tone.BUSY,
                    "The graphics driver is building this scene's program. The image before it stays on screen.");
            case PREVIEW -> new Chip("Moving", Tone.OK, "Quick images while something changes; the full render starts at rest.");
            case REFINING -> new Chip("Refining " + s.samples() + "/" + s.target()
                    + (s.samples() > 0 ? " · " + time(seconds * (s.target() - s.samples()) / s.samples()) + " left" : " · " + time(seconds)),
                    Tone.BUSY, "The full render, sample after sample. Any move interrupts it.");
            case DONE -> new Chip("Final · " + s.samples() + " samples in " + time(s.elapsedMs() / 1000.0), Tone.OK,
                    "The full render is complete.");
            case ERROR -> new Chip("Error", Tone.ERROR, s.message() == null ? "" : s.message());
            case PAUSED -> new Chip("Viewport paused", Tone.WARN, "An export or a search is using the GPU.");
        };
    }

    static String time(double s) {
        return s < 1 ? Math.round(s * 1000) + " ms" : s < 60 ? String.format(Locale.ROOT, "%.1f s", s)
                : String.format(Locale.ROOT, "%d min %02d s", (int) (s / 60), (int) (s % 60));
    }

    /** At rest nothing is to be fluid: no rate. @param images shown in the last second; @param span seconds from the first to the last of them */
    static Chip rateChip(int images, double span) {
        if (images < 3 || span < 0.3) return      // too little to tell: a few images landing together
                 new Chip("– img/s", Tone.OFF, "Images per second while something moves.");
        double r = (images - 1) / span;
        return new Chip(String.format(Locale.ROOT, "%.0f img/s", r), r >= 24 ? Tone.OK : r >= 10 ? Tone.WARN : Tone.ERROR,
                String.format(Locale.ROOT, "Measured over the last second: an image every %.0f ms.", 1000 / r));
    }

    static Chip sizeChip(Frame f) {
        if (f == null) return new Chip("–", Tone.OFF, "");
        String drawn = f.width() + "×" + f.height(), full = f.viewportWidth() + "×" + f.viewportHeight();
        if (drawn.equals(full)) return new Chip(full, Tone.OK, "Drawn at the viewport's full size.");
        boolean dlss = f.dlss() == Dlss.ACTIVE;
        return new Chip(drawn + " → " + full, dlss ? Tone.OK : Tone.WARN,
                "Drawn at " + drawn + (dlss ? ", rebuilt at " + full + " by DLSS." : ", stretched to " + full + " while moving."));
    }

    static Chip lightChip(Frame f) {
        if (f == null) return new Chip("–", Tone.OFF, "");
        if (f.pathTraced()) return new Chip("Path tracing", Tone.OK, "The image on screen is path traced.");
        if (f.scenePathTraced()) return new Chip("Path tracing at rest only", Tone.WARN,
                "This scene is path traced, but not while it moves: the image on screen has simplified light and colours.");
        return new Chip("Classic shading", Tone.OK, "This scene does not use path tracing (Quality panel).");
    }

    static Chip dlssChip(Frame f, boolean installed, String error) {
        if (error != null) return new Chip("DLSS failed", Tone.ERROR, error);
        if (!installed) return new Chip("DLSS not installed", Tone.OFF, "See dlss/README.md. Needs an NVIDIA RTX GPU.");
        if (f == null || f.dlss() == Dlss.OFF) return new Chip("DLSS off", Tone.OFF, "Quality panel: \"DLSS while moving\".");
        return switch (f.dlss()) {
            case ACTIVE -> new Chip("DLSS active", Tone.OK, "The image on screen was denoised and enlarged by DLSS.");
            case STANDBY -> new Chip("DLSS ready", Tone.OK, "On, for the next move. The full render on screen does without it.");
            default -> new Chip("DLSS paused: " + f.dlssNote(), Tone.WARN,
                    "On, but the image on screen was made without it: " + f.dlssNote() + ".");
        };
    }

    static Chip deepChip(Frame f) {
        if (f == null || f.precision() == Precision.FLOAT)
            return new Chip("Deep off", Tone.OFF, "Ordinary precision. For deep zooms: Quality panel, \"Deep Precision\".");
        return switch (f.precision()) {
            case DEEP -> new Chip("Deep on", Tone.OK, "Deep precision: float-float, and double wherever that is not enough.");
            case DEEP_DOUBLE -> new Chip("Deep on (double)", Tone.OK, "Deep precision in double: this scene does not translate to the faster kind.");
            default -> new Chip("Deep unavailable", Tone.ERROR,
                    "Deep precision is on, but this scene's formula does not compile with it: ordinary precision is used.");
        };
    }
}
