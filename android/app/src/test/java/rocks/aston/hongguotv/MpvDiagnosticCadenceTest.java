package rocks.aston.hongguotv;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvDiagnosticCadenceTest {
    @Test public void idleSamplingDoesNotRunAtEachProgressTick() {
        assertFalse(MpvDiagnosticCadence.due(1500, 1000, 0, true));
        assertFalse(MpvDiagnosticCadence.due(2999, 1000, 0, true));
        assertTrue(MpvDiagnosticCadence.due(3000, 1000, 0, true));
    }
    @Test public void readingDiagnosticsRestoresHalfSecondSampling() {
        assertFalse(MpvDiagnosticCadence.due(1499, 1000, 1200, true));
        assertTrue(MpvDiagnosticCadence.due(1500, 1000, 1200, true));
        assertFalse(MpvDiagnosticCadence.due(3500, 3000, 1200, true));
    }
    @Test public void newSessionNeverReusesOldSnapshot() {
        assertTrue(MpvDiagnosticCadence.due(1001, 1000, 0, false));
    }
}
