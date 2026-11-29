package rocks.aston.hongguotv;

/** Identity and lifetime of the sole standby decoder; no URLs are logged. */
final class MpvPrewarmState {
    static final long TTL_MS = 90000;
    private String ticket = "", source = "", mode = "";
    private long position, created;
    private boolean ready;

    void prepare(String nextTicket, String nextSource, long nextPosition, String nextMode, long now) {
        ticket = nextTicket; source = nextSource; position = nextPosition;
        mode = nextMode; created = now; ready = false;
    }
    boolean pending(String value, long now) {
        return !ticket.isEmpty() && ticket.equals(value) && now >= created && now - created < TTL_MS;
    }
    void ready(String value, long now) { if (pending(value, now)) ready = true; }
    boolean matches(String nextSource, long nextPosition, String nextMode, long now) {
        return ready && pending(ticket, now) && source.equals(nextSource)
            && position == nextPosition && mode.equals(nextMode);
    }
    boolean cancel(String value) {
        if (value != null && !value.isEmpty() && !ticket.equals(value)) return false;
        boolean existed = !ticket.isEmpty();
        ticket = source = mode = ""; position = created = 0; ready = false;
        return existed;
    }
}
