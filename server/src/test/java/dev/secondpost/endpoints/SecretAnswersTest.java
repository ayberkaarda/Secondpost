package dev.secondpost.endpoints;

import static org.assertj.core.api.Assertions.assertThat;

import dev.secondpost.endpoints.EndpointController.CreatedEndpoint;
import dev.secondpost.endpoints.EndpointController.NewSecret;
import org.junit.jupiter.api.Test;

/** Spring writes answers to its log at level DEBUG. */
class SecretAnswersTest {

    @Test
    void theTextOfAnAnswerHasNoSecret() {
        Endpoint endpoint = new Endpoint("ep_1", "https://example.com", "", java.util.List.of(), null, null, null);
        assertThat(new CreatedEndpoint(endpoint, "whsec_abc").toString()).isEqualTo("endpoint ep_1");
        assertThat(new NewSecret("whsec_abc").toString()).doesNotContain("whsec_");
    }
}
