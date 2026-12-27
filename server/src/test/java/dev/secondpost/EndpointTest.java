package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;

import dev.secondpost.Api.Client;
import dev.secondpost.Api.Response;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

@IntegrationTest
class EndpointTest {

    @Autowired
    Api api;

    private static Response create(Client client, String url, String... types) {
        return client.send(HttpMethod.POST, "/v1/endpoints", Api.endpointBody(url, types));
    }

    @Test
    void createsChangesAndDeletes() {
        Client client = api.tenant();
        client.type("order.paid");
        client.type("order.shipped");
        String id = create(client, "https://example.com/in", "order.shipped", "order.paid")
                .expect(201)
                .body()
                .at("/endpoint/id")
                .asString();
        String path = "/v1/endpoints/" + id;
        assertThat(client.get(path).body().path("eventTypes").values())
                .extracting(type -> type.asString())
                .containsExactly("order.paid", "order.shipped");
        client.send(
                        HttpMethod.PUT,
                        path,
                        Map.of(
                                "url", "https://example.com/new",
                                "description", "Shop",
                                "eventTypes", List.of("order.paid")))
                .expect(200);
        Response list = client.get("/v1/endpoints").expect(200);
        assertThat(list.body().path("items")).hasSize(1);
        assertThat(list.body().at("/items/0/url").asString()).isEqualTo("https://example.com/new");
        assertThat(list.body().at("/items/0/eventTypes")).hasSize(1);
        client.send(HttpMethod.DELETE, path, null).expect(204);
        assertThat(client.get(path).problem(404)).isEqualTo("not_found");
        assertThat(client.send(HttpMethod.DELETE, path, null).problem(404)).isEqualTo("not_found");
        assertThat(client.send(HttpMethod.PUT, path, Api.endpointBody("https://example.com", "order.paid"))
                        .problem(404))
                .isEqualTo("not_found");
        assertThat(client.get("/v1/endpoints").body().path("items")).isEmpty();
    }

    @Test
    void refusesWhatCannotWork() {
        Client client = api.tenant();
        client.type("order.paid");
        assertThat(create(client, "ftp://example.com", "order.paid").problem(422))
                .isEqualTo("invalid_url");
        assertThat(create(client, "https://example.com", "order.paid", "order.lost")
                        .expect(422)
                        .text("detail"))
                .contains("order.lost")
                .doesNotContain("order.paid");
        assertThat(create(client, "https://example.com").problem(400)).isEqualTo("invalid_request");
        assertThat(client.send(HttpMethod.PUT, "/v1/event-types/Order%20Paid", Map.of("description", ""))
                        .problem(400))
                .isEqualTo("invalid_request");
        assertThat(client.get("/v1/endpoints").body().path("items")).isEmpty();
    }

    /** Names are not looked up here. The carrier does that each time. */
    @Test
    void refusesAddressesThatAreClearlyInside() {
        Client client = api.tenant();
        client.type("order.paid");
        for (String host : List.of("127.0.0.1", "10.1.2.3:8080", "169.254.169.254", "[::1]", "[::ffff:10.0.0.1]")) {
            assertThat(create(client, "https://" + host + "/in", "order.paid").problem(422))
                    .as(host)
                    .isEqualTo("invalid_url");
        }
        create(client, "https://1.1.1.1/in", "order.paid").expect(201);
    }

    /** The transaction that accepts a message must stay small. */
    @Test
    void aTenantHasAHundred() throws Exception {
        Client client = api.tenant();
        client.type("order.paid");
        for (int i = 0; i < 95; i++) {
            assertThat(create(client, "https://example.com", "order.paid").status())
                    .isEqualTo(201);
        }
        // Only the last places are worth a race. A hundred at once would wait for each other until some give up.
        List<Response> responses = Parallel.run(IntStream.range(0, 15)
                .<java.util.concurrent.Callable<Response>>mapToObj(
                        _ -> () -> create(client, "https://example.com", "order.paid"))
                .toList());
        assertThat(responses).filteredOn(response -> response.status() == 201).hasSize(5);
        assertThat(responses)
                .filteredOn(response -> response.status() != 201)
                .extracting(response -> response.problem(409))
                .containsOnly("too_many_endpoints");
    }
}
