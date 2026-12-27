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
    void refusesWhatCannotWork() {
        for (String secret : new String[] {"whsec_", "whsec_not base64!"}) {
            assertThat(mvc.put().uri("/hooks/wrong/secret").content(secret)).hasStatus(400);
        }
        for (String answer :
                new String[] {"status=0", "status=1000", "status=200&delay=-1", "status=200&delay=60001"}) {
            assertThat(mvc.put().uri("/hooks/wrong/answer?" + answer)).hasStatus(400);
            assertThat(mvc.post()
                            .uri("/hooks/wrong?" + answer)
                            .header("Webhook-Id", "msg_1")
                            .content("{}"))
                    .hasStatus(400);
        }
        assertThat(mvc.post().uri("/hooks/wrong").header("Webhook-Id", "msg_1").content("{}"))
                .hasStatus(200);
    }

    @Test
    void remembersOnlyTheNewest() {
        for (int i = 0; i < HookController.MAX + 5; i++) {
            assertThat(mvc.post()
                            .uri("/hooks/busy")
                            .header("Webhook-Id", "msg_" + i)
                            .content("{}"))
                    .hasStatus(200);
        }
        assertThat(mvc.get().uri("/received/busy"))
                .bodyJson()
                .extractingPath("$.length()")
                .isEqualTo(HookController.MAX);
        assertThat(mvc.get().uri("/received/busy"))
                .bodyJson()
                .extractingPath("$[0].id")
                .isEqualTo("msg_5");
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
