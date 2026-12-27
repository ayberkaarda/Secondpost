package dev.secondpost.receiver;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * How an endpoint finds out that a request is from Secondpost, unchanged and recent. Needs nothing but the JDK, so it
 * can be copied. See docs/receiving.md.
 */
final class WebhookVerifier {

    private static final Duration TOLERANCE = Duration.ofMinutes(5);

    private final byte[] key;
    private final Clock clock;

    /** @throws IllegalArgumentException if this is no secret */
    WebhookVerifier(String secret, Clock clock) {
        this.key = Base64.getDecoder().decode(secret.replaceFirst("^whsec_", ""));
        if (key.length == 0) {
            throw new IllegalArgumentException("The secret is empty");
        }
        this.clock = clock;
    }

    /** @param body exactly as it arrived, before anything parses it */
    boolean isGenuine(String id, String timestamp, String signatures, byte[] body) {
        if (id == null || timestamp == null || signatures == null || !isRecent(timestamp)) {
            return false;
        }
        byte[] expected = sign(id + "." + timestamp + ".", body);
        boolean found = false;
        // During a rotation there is one of each secret. One match is enough.
        for (String signature : signatures.split(" ", -1)) {
            if (signature.startsWith("v1,")) {
                // Takes the same time wherever the first difference is.
                found |= MessageDigest.isEqual(expected, signature.substring(3).getBytes(StandardCharsets.UTF_8));
            }
        }
        return found;
    }

    /** Without this, somebody who recorded a request could send it again next year. */
    private boolean isRecent(String timestamp) {
        try {
            Instant sent = Instant.ofEpochSecond(Long.parseLong(timestamp));
            return Duration.between(sent, clock.instant()).abs().compareTo(TOLERANCE) <= 0;
        } catch (java.time.DateTimeException | ArithmeticException | NumberFormatException e) {
            return false;
        }
    }

    private byte[] sign(String start, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(start.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encode(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
