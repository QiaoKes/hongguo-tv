package rocks.aston.hongguotv;

/** Prevent delayed compositor callbacks from stopping a slot that was reused. */
final class MpvSlotLease {
    private long epoch;
    long current() { return epoch; }
    void reuse() { epoch++; }
    boolean retire(long expected, Runnable stop) {
        if (expected != epoch) return false;
        epoch++;
        stop.run();
        return true;
    }
}
