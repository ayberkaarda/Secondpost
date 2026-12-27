package dev.secondpost.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import org.junit.jupiter.api.Test;

class EndpointUrlTest {

    @Test
    void acceptsWhatCanBeAnAddress() {
        for (String text : List.of(
                "https://example.com",
                "HTTPS://example.com:8443/in?a=b",
                "http://example.com/",
                "https://[2001:db8::1]/in",
                "https://xn--bcher-kva.example/")) {
            assertThat(EndpointUrl.parse(text).toString()).isEqualTo(text);
        }
        assertThat(EndpointUrl.parse("HTTPS://example.com").isEncrypted()).isTrue();
        assertThat(EndpointUrl.parse("http://example.com").isEncrypted()).isFalse();
    }

    @Test
    void refusesEverythingElse() {
        for (String text : List.of(
                "",
                "example.com",
                "/in",
                "//example.com/in",
                "ftp://example.com",
                "file:///etc/passwd",
                "javascript:alert(1)",
                "https://",
                "https:///in",
                "https:example.com",
                "https://name:password@example.com",
                "https://name@example.com",
                "https://example.com/#part",
                "https://example.com:0/",
                "https://example.com:25/",
                "https://example.com:1023/",
                "https://example.com:70000/",
                "https://exam ple.com",
                "https://a_b.example.com",
                "https://example.com/\r\nHost: other",
                "https://example.com/" + "a".repeat(2_000))) {
            assertThatIllegalArgumentException().as(text).isThrownBy(() -> EndpointUrl.parse(text));
        }
    }
}
