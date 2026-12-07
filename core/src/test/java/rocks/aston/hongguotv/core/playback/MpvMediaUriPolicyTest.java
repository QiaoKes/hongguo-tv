package rocks.aston.hongguotv.core.playback;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvMediaUriPolicyTest {
    private static final String ROUTE = "/minireel-proxy/media/0123456789abcdef01234567.mp4";
    @Test public void acceptsOnlyAppOwnedByteSources() {
        assertTrue(MpvMediaUriPolicy.valid("http://127.0.0.1:43123" + ROUTE));
        assertTrue(MpvMediaUriPolicy.valid("https://localhost" + ROUTE));
        assertTrue(MpvMediaUriPolicy.valid("http://[::1]:43123" + ROUTE));
        assertFalse(MpvMediaUriPolicy.valid("https://example.com" + ROUTE));
        assertFalse(MpvMediaUriPolicy.valid("http://127.0.0.1.example.com" + ROUTE));
        assertFalse(MpvMediaUriPolicy.valid("file:///tmp/video.mp4"));
    }
    @Test public void credentialsQueriesFragmentsAndOtherRoutesAreRejected() {
        assertFalse(MpvMediaUriPolicy.valid("http://token@localhost" + ROUTE));
        assertFalse(MpvMediaUriPolicy.valid("http://localhost" + ROUTE + "?token=1"));
        assertFalse(MpvMediaUriPolicy.valid("http://localhost" + ROUTE + "#fragment"));
        assertFalse(MpvMediaUriPolicy.valid("http://localhost/minireel-proxy/media/../secret.mp4"));
        assertFalse(MpvMediaUriPolicy.valid("http://localhost" + ROUTE.replace(".mp4", ".m3u8")));
        assertFalse(MpvMediaUriPolicy.valid(null));
    }
}
