package rocks.aston.hongguotv.core.playback;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvTransitionStateTest {
    @Test public void newestRequestWaitsForSurfaceAndKeepsLatestIntent() {
        MpvTransitionState<String> state = new MpvTransitionState<>();
        state.queue("episode2");
        state.setPlayIntent(true);
        state.queue("episode3");
        state.setPlayIntent(false);
        assertNull(state.takePendingSessionWhenReady(false));
        assertEquals("episode3", state.takePendingSessionWhenReady(true));
        assertEquals(Boolean.FALSE, state.takePlayIntent());
        assertNull(state.takePendingSession());
        assertNull(state.takePlayIntent());
    }
    @Test public void explicitStopClearsSourceAndPlayIntent() {
        MpvTransitionState<String> state = new MpvTransitionState<>();
        state.queue("episode2"); state.setPlayIntent(true); state.clear();
        assertNull(state.takePendingSessionWhenReady(true));
        assertNull(state.takePlayIntent());
    }
}
