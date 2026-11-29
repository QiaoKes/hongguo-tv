package rocks.aston.hongguotv;

import org.junit.Test;
import static org.junit.Assert.*;

public final class MpvPrewarmStateTest {
    private MpvPrewarmState prepared() {
        MpvPrewarmState state = new MpvPrewarmState();
        state.prepare("ticket_1", "http://localhost/media/one.mp4", 12000, "mpv_auto", 100);
        return state;
    }
    private boolean match(MpvPrewarmState state, long now) {
        return state.matches("http://localhost/media/one.mp4", 12000, "mpv_auto", now);
    }
    @Test public void downloadedOrLoadedIsInsufficientUntilOutputReady() {
        MpvPrewarmState state = prepared();
        assertFalse(match(state, 200));
        state.ready("ticket_1", 200);
        assertTrue(match(state, 200));
    }
    @Test public void requiresExactSourcePositionAndMode() {
        MpvPrewarmState state = prepared(); state.ready("ticket_1", 200);
        assertFalse(state.matches("http://localhost/media/two.mp4", 12000, "mpv_auto", 201));
        assertFalse(state.matches("http://localhost/media/one.mp4", 0, "mpv_auto", 201));
        assertFalse(state.matches("http://localhost/media/one.mp4", 12000, "mpv_software", 201));
        assertTrue(match(state, 201));
    }
    @Test public void lifetimeStartsAtPreparationAndIsNotExtendedByLateFrames() {
        MpvPrewarmState state = prepared();
        state.ready("ticket_1", 100 + MpvPrewarmState.TTL_MS - 1);
        assertTrue(match(state, 100 + MpvPrewarmState.TTL_MS - 1));
        assertFalse(match(state, 100 + MpvPrewarmState.TTL_MS));
        state.ready("ticket_1", 100 + MpvPrewarmState.TTL_MS + 1);
        assertFalse(match(state, 100 + MpvPrewarmState.TTL_MS + 1));
    }
    @Test public void clockRollbackNeverMakesPreparationFresh() {
        MpvPrewarmState state = prepared(); state.ready("ticket_1", 200);
        assertFalse(match(state, 99));
    }
    @Test public void staleOutputAndCancellationCannotAffectReplacement() {
        MpvPrewarmState state = prepared();
        state.prepare("ticket_2", "http://localhost/media/two.mp4", 0, "mpv_auto", 300);
        state.ready("ticket_1", 400);
        assertFalse(state.matches("http://localhost/media/two.mp4", 0, "mpv_auto", 400));
        assertFalse(state.cancel("ticket_1"));
        state.ready("ticket_2", 400);
        assertTrue(state.matches("http://localhost/media/two.mp4", 0, "mpv_auto", 400));
    }
    @Test public void failureOrSurfaceLossInvalidatesAndRejectsLateOutput() {
        MpvPrewarmState state = prepared(); state.ready("ticket_1", 200);
        assertTrue(state.cancel("ticket_1"));
        state.ready("ticket_1", 300);
        assertFalse(match(state, 300));
    }
    @Test public void consumedPreparationCannotBePromotedTwice() {
        MpvPrewarmState state = prepared(); state.ready("ticket_1", 200);
        assertTrue(match(state, 300));
        state.cancel("");
        assertFalse(match(state, 300));
    }
    @Test public void globalLifecycleCancellationClearsAnyTicket() {
        for (String cancellation : new String[]{"", null}) {
            MpvPrewarmState state = prepared(); state.ready("ticket_1", 200);
            assertTrue(state.cancel(cancellation));
            assertFalse(match(state, 201));
            assertFalse(state.cancel(cancellation));
        }
    }
}
