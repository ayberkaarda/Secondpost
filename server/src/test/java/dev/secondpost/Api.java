package dev.secondpost;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the HTTP API the way a client does. */
@TestComponent
public class Api {

    private final MockMvcTester mvc;
    private final JsonMapper json;

    Api(MockMvc mvc, JsonMapper json) {
        this.mvc = MockMvcTester.create(mvc);
        this.json = json;
    }

    public record Response(int status, JsonNode body, HttpHeaders headers) {

        public String header(String name) {
            return headers.getFirst(name);
        }

        public Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError("Expected %d but got %d: %s".formatted(expected, status, body));
            }
            return this;
        }

        public String text(String field) {
            return body.path(field).asString("");
        }

        /** Expects a problem and returns its code. */
        public String problem(int expected) {
            return expect(expected).text("code");
        }
    }

    /** A new tenant that no other test uses, called with the key of its admin. */
    public Client tenant() {
        return new Client(Migration.createTenant(Infrastructure.owner(), "tenant " + UUID.randomUUID())
                .orElseThrow());
    }

    /** Somebody without a key. */
    public Client anybody() {
        return new Client("");
    }

    public final class Client {

        private final String secret;

        private Client(String secret) {
            this.secret = secret;
        }

        public String secret() {
            return secret;
        }

        /** The same tenant with another key. */
        public Client with(String otherSecret) {
            return new Client(otherSecret);
        }

        public Response send(HttpMethod method, String path, Object body) {
            return perform(method, path, body, null);
        }

        private Response perform(HttpMethod method, String path, Object body, String idempotencyKey) {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, URI.create(path));
            if (!secret.isEmpty()) {
                request.header("Authorization", "Bearer " + secret);
            }
            if (idempotencyKey != null) {
                request.header("Idempotency-Key", idempotencyKey);
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON)
                        .content(body instanceof String text ? text : json.writeValueAsString(body));
            }
            MvcTestResult result = mvc.perform(request);
            if (result.getUnresolvedException() != null) {
                throw new AssertionError(result.getUnresolvedException());
            }
            byte[] content = result.getResponse().getContentAsByteArray();
            HttpHeaders headers = new HttpHeaders();
            result.getResponse()
                    .getHeaderNames()
                    .forEach(name -> headers.add(name, result.getResponse().getHeader(name)));
            return new Response(
                    result.getResponse().getStatus(),
                    content.length == 0 ? json.nullNode() : json.readTree(content),
                    headers);
        }

        public Response get(String path) {
            return send(HttpMethod.GET, path, null);
        }

        /** Creates an endpoint for one type of events, and the type. Returns its ID. */
        public String endpoint(String type, String url) {
            return createdEndpoint(type, url).at("/endpoint/id").asString();
        }

        /** The same with everything that the answer says, also the secret. */
        public JsonNode createdEndpoint(String type, String url) {
            type(type);
            return send(HttpMethod.POST, "/v1/endpoints", endpointBody(url, type))
                    .expect(201)
                    .body();
        }

        public void type(String type) {
            send(HttpMethod.PUT, "/v1/event-types/" + type, Map.of("description", ""))
                    .expect(200);
        }

        /** Sends a message and returns its ID. */
        public String message(String type) {
            return send(HttpMethod.POST, "/v1/messages", Map.of("type", type, "data", Map.of("number", 1)))
                    .expect(202)
                    .text("id");
        }

        public Response send(String idempotencyKey, Object message) {
            return perform(HttpMethod.POST, "/v1/messages", message, idempotencyKey);
        }

        /** The only delivery of a message. */
        public JsonNode delivery(String message) {
            JsonNode deliveries =
                    get("/v1/messages/" + message).expect(200).body().path("deliveries");
            if (deliveries.size() != 1) {
                throw new AssertionError("Expected one delivery: " + deliveries);
            }
            return deliveries.get(0);
        }

        /** The attempts of the only delivery of a message. */
        public JsonNode attempts(String message) {
            return get("/v1/deliveries/" + delivery(message).path("id").asString())
                    .expect(200)
                    .body()
                    .path("attempts");
        }
    }

    public static Map<String, Object> endpointBody(String url, String... types) {
        return Map.of("url", url, "description", "", "eventTypes", List.of(types));
    }
}
