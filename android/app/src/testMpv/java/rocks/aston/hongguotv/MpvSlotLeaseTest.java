package rocks.aston.hongguotv;

import org.junit.Test;
import static org.junit.Assert.*;

public final class MpvSlotLeaseTest {
    @Test public void compositorCommitAndTimeoutRetireOnlyOnce() {
        MpvSlotLease lease = new MpvSlotLease();
        long old = lease.current(); int[] stops = {0};
        assertTrue(lease.retire(old, () -> stops[0]++));
        assertFalse(lease.retire(old, () -> stops[0]++));
        assertEquals(1, stops[0]);
    }
    @Test public void lateCommitCannotStopANewPreparation() {
        MpvSlotLease lease = new MpvSlotLease();
        long old = lease.current(); int[] stops = {0};
        lease.reuse();
        assertFalse(lease.retire(old, () -> stops[0]++));
        assertEquals(0, stops[0]);
    }
    @Test public void rapidReturnThenAnotherSwitchHasIndependentRetirement() {
        MpvSlotLease lease = new MpvSlotLease();
        long first = lease.current(); int[] stops = {0};
        lease.reuse();
        long second = lease.current();
        assertFalse(lease.retire(first, () -> stops[0]++));
        assertTrue(lease.retire(second, () -> stops[0]++));
        assertEquals(1, stops[0]);
    }
    @Test public void CancellationInvalidatesQueuedRetirement() {
        MpvSlotLease lease = new MpvSlotLease();
        long old = lease.current();
        lease.reuse();
        assertFalse(lease.retire(old, () -> fail("retired a cancelled slot")));
    }
}
