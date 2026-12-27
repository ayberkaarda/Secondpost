package dev.secondpost.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class SigningSecretTest {

    private static final SigningSecret SECRET =
            SigningSecret.of(Base64.getDecoder().decode("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="));

    /** Worked out with another program: openssl dgst -sha256 -mac HMAC. */
    @Test
    void signsAsTheSpecificationSays() {
        assertThat(SECRET.sign("msg_1", 1_798_365_600L, "{\"text\":\"ç\"}"))
                .isEqualTo("v1,NEEtDgHm9DtVgdswGAY6xLkxqUbflkdeQDJ87XuHBFk=");
    }

    @Test
    void everyPartCounts() {
        assertThat(SECRET.sign("msg_1", 1, "{}"))
                .isEqualTo(SECRET.sign("msg_1", 1, "{}"))
                .isNotEqualTo(SECRET.sign("msg_2", 1, "{}"))
                .isNotEqualTo(SECRET.sign("msg_1", 2, "{}"))
                .isNotEqualTo(SECRET.sign("msg_1", 1, "{ }"))
                .isNotEqualTo(SigningSecret.random().sign("msg_1", 1, "{}"));
    }

    @Test
    void doesNotShowItselfInLogs() {
        assertThat(SECRET.text()).isEqualTo("whsec_AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        assertThat(SECRET.hint()).isEqualTo("dHh8");
        assertThat(SECRET.toString()).doesNotContain("AAEC");
    }
}
