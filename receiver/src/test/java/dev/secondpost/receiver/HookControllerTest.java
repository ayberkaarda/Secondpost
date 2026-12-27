package dev.secondpost.receiver;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@SpringBootTest
@AutoConfigureMockMvc
class HookControllerTest {

    @Autowired
    MockMvcTester mvc;

    @Test
    void anEndpointWithASecretTakesOnlySignedRequests() {
        String secret = "whsec_AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
        assertThat(mvc.put().uri("/hooks/signed/secret").content(secret)).hasStatus(204);
        assertThat(mvc.post().uri("/hooks/signed").header("Webhook-Id", "msg_1").content("{}"))
                .hasStatus(401);
        assertThat(mvc.get().uri("/received/signed")).bodyJson().isEqualTo("[]");
    }

    @Test
    void answersAsTheAddressSaysAndRemembers() {
        assertThat(mvc.post()
                        .uri("/hooks/crm?status=503")
                        .header("Webhook-Id", "msg_1")
                        .content("{}"))
                .hasStatus(503);
        assertThat(mvc.get().uri("/received/crm"))
                .bodyJson()
                .isLenientlyEqualTo("[{\"id\": \"msg_1\", \"body\": \"{}\"}]");
        assertThat(mvc.get().uri("/received/other")).bodyJson().isEqualTo("[]");
    }

    @Test
    void canBreakAndBeRepaired() {
        assertThat(mvc.put().uri("/hooks/shop/answer?status=500").content("out of paper"))
                .hasStatus(204);
        assertThat(mvc.post().uri("/hooks/shop").header("Webhook-Id", "msg_1").content("{}"))
                .hasStatus(500)
                .hasBodyTextEqualTo("out of paper");
        assertThat(mvc.put().uri("/hooks/shop/answer?status=200")).hasStatus(204);
        assertThat(mvc.post().uri("/hooks/shop").header("Webhook-Id", "msg_1").content("{}"))
                .hasStatus(200);
    }
}
