package dev.secondpost.domain;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * What Secondpost and one endpoint know and nobody else. Signs in the way of the Standard Webhooks specification, so
 * receivers can use its libraries.
 */
public final class SigningSecret {

    private static final String PREFIX = "whsec_";
    private static final String ALGORITHM = "HmacSHA256";
    private static final int LENGTH = 32;
    private static final int SHOWN = 4;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] key;

    private SigningSecret(byte[] key) {
        this.key = key;
    }

    public static SigningSecret random() {
        byte[] key = new byte[LENGTH];
        RANDOM.nextBytes(key);
        return new SigningSecret(key);
    }

    /** From what {@link #key} gave. */
    public static SigningSecret of(byte[] key) {
        if (key.length != LENGTH) {
            throw new IllegalArgumentException("A secret has %d bytes".formatted(LENGTH));
        }
        return new SigningSecret(key.clone());
    }

    public byte[] key() {
        return key.clone();
    }

    /** The text that the receiver gets, once. */
    public String text() {
        return PREFIX + Base64.getEncoder().encodeToString(key);
    }

    /** The end of the text, by which people recognize a secret. */
    public String hint() {
        String text = text().replace("=", "");
        return text.substring(text.length() - SHOWN);
    }

    /** One signature for the header {@code Webhook-Signature}, which can hold several with a space between them. */
    public String sign(String message, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            String content = message + "." + timestamp + "." + body;
            return "v1," + Base64.getEncoder().encodeToString(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SigningSecret secret && Arrays.equals(key, secret.key);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(key);
    }

    /** Without the secret, in case somebody logs it. */
    @Override
    public String toString() {
        return "secret ending in " + hint();
    }
}
