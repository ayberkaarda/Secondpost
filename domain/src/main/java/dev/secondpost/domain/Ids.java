package dev.secondpost.domain;

import java.security.SecureRandom;
import java.time.Instant;

/** Names that nobody can guess. They begin with the time, so new rows of a table are next to each other. */
public final class Ids {

    private static final char[] DIGITS = "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();
    private static final int LENGTH = 26;
    private static final int TIME_LENGTH = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {}

    /** For example {@code msg_01kdg3v5q8n7y2m4x6c8b0f1h3}: ten digits of time and sixteen of chance. */
    public static String next(String prefix, Instant now) {
        char[] text = new char[LENGTH];
        long time = now.toEpochMilli();
        for (int i = TIME_LENGTH - 1; i >= 0; i--) {
            text[i] = DIGITS[(int) (time & 31)];
            time >>>= 5;
        }
        byte[] random = new byte[LENGTH - TIME_LENGTH];
        RANDOM.nextBytes(random);
        for (int i = 0; i < random.length; i++) {
            text[TIME_LENGTH + i] = DIGITS[random[i] & 31];
        }
        return prefix + "_" + new String(text);
    }
}
