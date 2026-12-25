package org.fractalizer.ui.panels;

/**
 * Interface for UI panels that can refresh their controls from parameters.
 * Used for save/load configuration feature.
 */
public interface Refreshable {

    /**
     * Refresh all UI controls from the current parameters.
     * Called after loading a configuration file.
     *
     * @param suppressRender If true, don't trigger render callbacks during refresh
     */
    void refreshFromParams(boolean suppressRender);

    /**
     * Convenience method - refresh with render suppression enabled.
     */
    default void refreshFromParams() {
        refreshFromParams(true);
    }

    /**
     * Refreshes every panel, and goes on past one that throws. A panel that cannot show a value of the scene must
     * stop neither the panels after it nor what called them: a film at every frame (it stood still, its frame
     * never drawn), a scene being loaded (it was left half loaded, the film of the scene before still on the
     * timeline). The failure is handed to {@code tell} once for each place it comes from, not at every frame.
     *
     * @param reported the failures already told, kept by the caller for as long as it wants them told once
     */
    static void refreshAll(Iterable<? extends Refreshable> panels, boolean suppressRender, java.util.Set<String> reported,
                           java.util.function.BiConsumer<Refreshable, RuntimeException> tell) {
        for (Refreshable panel : panels) {
            try {
                panel.refreshFromParams(suppressRender);
            } catch (RuntimeException ex) {
                StackTraceElement[] trace = ex.getStackTrace();
                String where = panel.getClass().getName() + " " + ex.getClass().getName() + " "
                        + (trace.length > 0 ? trace[0] : "");
                if (reported.add(where)) tell.accept(panel, ex);
            }
        }
    }

    /**
     * A colour as near as a picker holds it. A scene's colours are not held to 0..1 (a film's keyframes may hold
     * a little more than 1, and the panels are refreshed at every frame of a film that plays), a picker's are:
     * showing one must not throw, and must leave the scene's own value alone.
     */
    static javafx.scene.paint.Color shown(float r, float g, float b) {
        return javafx.scene.paint.Color.color(unit(r), unit(g), unit(b));
    }

    private static double unit(float v) {
        return Float.isNaN(v) ? 0.0 : Math.max(0.0, Math.min(1.0, v));
    }
}