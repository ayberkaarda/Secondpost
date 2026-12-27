package dev.secondpost.secrets;

import dev.secondpost.domain.SigningSecret;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Encrypts signing secrets, so a copy of the database is not enough to sign as Secondpost (docs/adr/0006). What comes
 * out is the name of the key, a nonce, and the secret in AES-GCM.
 */
@Component
public class Vault {

    private static final Logger LOG = LoggerFactory.getLogger(Vault.class);
    /** The one in docker-compose.yml. */
    static final String DEMO_KEY = "ZGVtby1zZWNyZXQta2V5LWNoYW5nZS1tZS0wMTIzNDU=";

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int KEY_LENGTH = 32;
    private static final int NAME_LENGTH = 4;
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<ByteBuffer, SecretKeySpec> keys = new LinkedHashMap<>();
    private final ByteBuffer newest;

    Vault(VaultProperties properties) {
        List<String> given = properties.keys();
        if (given == null || given.isEmpty()) {
            throw new IllegalStateException("Set SECONDPOST_SECRET_KEYS to 32 random bytes in Base64, for example with"
                    + " openssl rand -base64 32");
        }
        for (String text : given) {
            byte[] key;
            try {
                key = Base64.getDecoder().decode(text.strip());
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("A key of SECONDPOST_SECRET_KEYS is not Base64", e);
            }
            if (key.length != KEY_LENGTH) {
                throw new IllegalStateException("A key of SECONDPOST_SECRET_KEYS does not have 32 bytes");
            }
            keys.put(name(key), new SecretKeySpec(key, "AES"));
        }
        if (given.stream().map(String::strip).anyMatch(DEMO_KEY::equals)) {
            LOG.warn("The signing secrets are sealed with the key of the demo, which everybody can read in"
                    + " docker-compose.yml. Set SECONDPOST_SECRET_KEYS to a key of your own.");
        }
        newest = keys.keySet().iterator().next();
    }

    private static ByteBuffer name(byte[] key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key);
            return ByteBuffer.wrap(Arrays.copyOf(hash, NAME_LENGTH));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Encrypts a secret for one place.
     *
     * @param place where it will be stored; it can only be opened as the secret of the same place
     */
    public byte[] seal(SigningSecret secret, String place) {
        byte[] nonce = new byte[NONCE_LENGTH];
        RANDOM.nextBytes(nonce);
        byte[] sealed = run(Cipher.ENCRYPT_MODE, keys.get(newest), nonce, place, secret.key());
        return ByteBuffer.allocate(NAME_LENGTH + NONCE_LENGTH + sealed.length)
                .put(newest.duplicate())
                .put(nonce)
                .put(sealed)
                .array();
    }

    public SigningSecret open(byte[] sealed, String place) {
        SecretKeySpec key = keys.get(ByteBuffer.wrap(sealed, 0, NAME_LENGTH).slice());
        if (key == null) {
            throw new IllegalStateException("The key that sealed this secret is not in SECONDPOST_SECRET_KEYS");
        }
        byte[] nonce = Arrays.copyOfRange(sealed, NAME_LENGTH, NAME_LENGTH + NONCE_LENGTH);
        byte[] rest = Arrays.copyOfRange(sealed, NAME_LENGTH + NONCE_LENGTH, sealed.length);
        return SigningSecret.of(run(Cipher.DECRYPT_MODE, key, nonce, place, rest));
    }

    private static byte[] run(int mode, SecretKeySpec key, byte[] nonce, String place, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(place.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A signing secret cannot be sealed or opened", e);
        }
    }
}
