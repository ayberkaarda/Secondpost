package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.secondpost.Api.Client;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@TestPropertySource(properties = "secondpost.dispatch.retries.waits=1h")
class ActivityTest {

    @Autowired
    Api api;

    @Autowired
    FakeCarrier carrier;

    private static String url() {
        return "https://" + UUID.randomUUID() + ".example.com/in";
    }

    private static JsonNode only(Client client) {
        JsonNode endpoints = client.get("/v1/activity").expect(200).body().path("endpoints");
        return endpoints.size() == 1 ? endpoints.get(0) : endpoints;
    }

    @Test
    void countsByStateAndHour() {
        Client client = api.tenant();
        assertThat(client.get("/v1/activity").expect(200).body().path("endpoints"))
                .isEmpty();
        String url = url();
        String endpoint = client.endpoint("order.paid", url);
        String old = client.message("order.paid");
        String gone = client.message("order.paid");
        await().until(() -> only(client).path("delivered").asInt() == 2);
        Infrastructure.admin()
                .sql("update delivery set created_at = now() - interval '150 minutes' where message_id = :id")
                .param("id", old)
                .update();
        Infrastructure.admin()
                .sql("update delivery set created_at = now() - interval '25 hours' where message_id = :id")
                .param("id", gone)
                .update();
        carrier.answer(url, job -> FakeCarrier.status(job, 500));
        client.message("order.paid");
        await().until(() -> only(client).path("retrying").asInt() == 1);

        JsonNode activity = only(client);
        assertThat(activity.path("endpointId").asString()).isEqualTo(endpoint);
        assertThat(activity.path("delivered").asInt()).isEqualTo(1);
        assertThat(activity.path("nextAttemptAt").isNull()).isFalse();
        assertThat(activity.path("hours")).hasSize(24);
        assertThat(activity.at("/hours/21/delivered").asInt()).isEqualTo(1);
        assertThat(activity.at("/hours/23/open").asInt()).isEqualTo(1);
        assertThat(api.tenant().get("/v1/activity").body().path("endpoints")).isEmpty();
    }
}
