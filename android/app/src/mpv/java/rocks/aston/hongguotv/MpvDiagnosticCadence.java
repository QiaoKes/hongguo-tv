package rocks.aston.hongguotv;

/** Limits periodic diagnostic work, never playback progress or recovery checks. */
final class MpvDiagnosticCadence {
    static boolean due(long now, long updatedAt, long requestedAt, boolean sameSession) {
        long interval = requestedAt > 0 && now - requestedAt < 2000 ? 500 : 2000;
        return !sameSession || now - updatedAt >= interval;
    }
}
