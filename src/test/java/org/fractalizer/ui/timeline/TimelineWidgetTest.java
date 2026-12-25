package org.fractalizer.ui.timeline;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import org.fractalizer.animation.Timeline;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The timeline's Play button says what the timeline does, whoever started or stopped it. */
class TimelineWidgetTest {

    private static final String PLAY = "\u25B6", PAUSE = "\u23F8";

    @BeforeAll
    static void toolkit() throws InterruptedException {
        try {
            CountDownLatch started = new CountDownLatch(1);
            Platform.startup(started::countDown);
            assertTrue(started.await(30, TimeUnit.SECONDS));
        } catch (IllegalStateException running) { /* started by another test */ }
        Platform.setImplicitExit(false);
    }

    private static Button button(Node n, String text) {
        if (n instanceof Button b && text.equals(b.getText())) return b;
        if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) {
            Button found = button(c, text);
            if (found != null) return found;
        }
        return null;
    }

    /** A film that reaches its end stops without a click. The button must offer Play again, not Pause: it stayed
     *  on Pause, over a film that had stopped, and still did when another film was loaded. */
    @Test
    void theButtonOffersPlayAgainWhenAFilmEndsByItself() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            Timeline tl = new Timeline(1.0, 30.0);
            TimelineWidget widget = new TimelineWidget(tl);
            Button play = button(widget, PLAY);
            assertNotNull(play, "the Play button");

            play.fire();
            assertTrue(tl.isPlaying());
            assertEquals(PAUSE, play.getText(), "playing: the button offers Pause");

            tl.update(2.0);   // the render loop's step, past the film's end
            assertFalse(tl.isPlaying());
            assertEquals(PLAY, play.getText(), "the film ended by itself: the button offers Play");

            play.fire();      // one click plays the film again, from its beginning
            assertTrue(tl.isPlaying());
            assertEquals(0.0, tl.getCurrentTime(), 1e-9);
            assertEquals(PAUSE, play.getText());
            return null;
        });
        Platform.runLater(work);
        work.get(30, TimeUnit.SECONDS);
    }

    /** Whatever starts or pauses the timeline (a harness, another control), the button follows. */
    @Test
    void theButtonFollowsATimelineStartedAndPausedElsewhere() throws Exception {
        FutureTask<Void> work = new FutureTask<>(() -> {
            Timeline tl = new Timeline(4.0, 30.0);
            TimelineWidget widget = new TimelineWidget(tl);
            Button play = button(widget, PLAY);
            assertNotNull(play, "the Play button");
            tl.play();
            assertEquals(PAUSE, play.getText());
            tl.pause();
            assertEquals(PLAY, play.getText());
            tl.play();
            tl.stop();
            assertEquals(PLAY, play.getText());
            return null;
        });
        Platform.runLater(work);
        work.get(30, TimeUnit.SECONDS);
    }
}
