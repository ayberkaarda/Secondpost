package dev.secondpost.receiver;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class WebhookVerifierTest {

    private static final long SENT = 1_798_365_600L;
    private static final String BODY = "{\"text\":\"ç\"}";
    /** The same values as in the test of the sender. */
    private static final String SECRET = "whsec_AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    private static final String SIGNATURE = "v1,NEEtDgHm9DtVgdswGAY6xLkxqUbflkdeQDJ87XuHBFk=";

    private static boolean isGenuine(long now, String id, String timestamp, String signature, String body) {
        Clock clock = Clock.fixed(Instant.ofEpochSecond(now), ZoneOffset.UTC);
        return new WebhookVerifier(SECRET, clock)
                .isGenuine(id, timestamp, signature, body.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isGenuine(String id, String timestamp, String signature, String body) {
        return isGenuine(SENT, id, timestamp, signature, body);
    }

    @Test
    void takesWhatSecondpostSigned() {
        String time = Long.toString(SENT);
        assertThat(isGenuine("msg_1", time, SIGNATURE, BODY)).isTrue();
        // During a rotation, whichever comes first.
        assertThat(isGenuine("msg_1", time, "v1,AAAA " + SIGNATURE, BODY)).isTrue();
        assertThat(isGenuine("msg_1", time, SIGNATURE + " v1a,other", BODY)).isTrue();
    }

    @Test
    void refusesWhatSomebodyChanged() {
        String time = Long.toString(SENT);
        assertThat(isGenuine("msg_1", time, SIGNATURE, BODY + " ")).isFalse();
        assertThat(isGenuine("msg_2", time, SIGNATURE, BODY)).isFalse();
        assertThat(isGenuine("msg_1", Long.toString(SENT + 1), SIGNATURE, BODY)).isFalse();
        for (String signature :
                new String[] {null, "", " ", "v1,", "v1", SIGNATURE.substring(3), "v2," + SIGNATURE.substring(3)}) {
            assertThat(isGenuine("msg_1", time, signature, BODY)).as(signature).isFalse();
        }
    }

    @Test
    void refusesWhatSomebodyRecordedAndSendsAgainLater() {
        String time = Long.toString(SENT);
        assertThat(isGenuine(SENT + 300, "msg_1", time, SIGNATURE, BODY)).isTrue();
        assertThat(isGenuine(SENT + 301, "msg_1", time, SIGNATURE, BODY)).isFalse();
        assertThat(isGenuine(SENT - 301, "msg_1", time, SIGNATURE, BODY)).isFalse();
        for (String wrong : new String[] {null, "", "soon", "9223372036854775807", "-9223372036854775808"}) {
            assertThat(isGenuine("msg_1", wrong, SIGNATURE, BODY)).as(wrong).isFalse();
        }
    }
}
