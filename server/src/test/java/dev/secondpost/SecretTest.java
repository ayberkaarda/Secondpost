package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.secondpost.Api.Client;
import dev.secondpost.Api.Response;
import dev.secondpost.domain.Job;
import dev.secondpost.domain.SigningSecret;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class SecretTest {

    @Autowired
    Api api;

    @Autowired
    FakeCarrier carrier;

    private static String url() {
        return "https://" + UUID.randomUUID() + ".example.com/in";
    }

    private static SigningSecret read(String text) {
        assertThat(text).startsWith("whsec_");
        return SigningSecret.of(Base64.getDecoder().decode(text.substring("whsec_".length())));
    }

    private Job next(Client client, String url) {
        int before = carrier.jobs(url).size();
        client.message("order.paid");
        await().until(() -> carrier.jobs(url).size() > before);
        return carrier.jobs(url).getLast();
    }

    private static String signature(SigningSecret secret, Job job) {
        return secret.sign(
                job.headers().get("Webhook-Id"), Long.parseLong(job.headers().get("Webhook-Timestamp")), job.body());
    }

    private static Response rotate(Client client, String endpoint, int hours) {
        return client.send(
                HttpMethod.POST, "/v1/endpoints/" + endpoint + "/secrets/rotate", Map.of("overlapHours", hours));
    }

    @Test
    void everyRequestIsSigned() {
        Client client = api.tenant();
        String url = url();
        SigningSecret secret =
                read(client.createdEndpoint("order.paid", url).path("secret").asString());
        Job job = next(client, url);
        assertThat(job.headers().get("Webhook-Signature")).isEqualTo(signature(secret, job));
        assertThat(Instant.ofEpochSecond(Long.parseLong(job.headers().get("Webhook-Timestamp"))))
                .isBetween(Instant.now().minusSeconds(20), Instant.now().plusSeconds(1));
    }

    @Test
    void bothSecretsSignDuringARotation() {
        Client client = api.tenant();
        String url = url();
        JsonNode created = client.createdEndpoint("order.paid", url);
        String endpoint = created.at("/endpoint/id").asString();
        SigningSecret first = read(created.path("secret").asString());
        SigningSecret second = read(rotate(client, endpoint, 24).expect(201).text("secret"));
        Job job = next(client, url);
        assertThat(job.headers().get("Webhook-Signature"))
                .isEqualTo(signature(second, job) + " " + signature(first, job));
        JsonNode secrets =
                client.get("/v1/endpoints/" + endpoint + "/secrets").expect(200).body();
        assertThat(secrets.path("items").values())
                .extracting(secret -> secret.path("hint").asString())
                .containsExactly(second.hint(), first.hint());
        assertThat(secrets.at("/items/0/expiresAt").isNull()).isTrue();
        assertThat(Instant.parse(secrets.at("/items/1/expiresAt").asString()))
                .isBetween(Instant.now().plusSeconds(86_000), Instant.now().plusSeconds(86_401));
        assertThat(secrets.toString()).doesNotContain("whsec_", first.text(), second.text());

        // Three signatures would say that the first secret is still fine, although somebody waits for its end.
        assertThat(rotate(client, endpoint, 24).problem(409)).isEqualTo("rotation_running");
        // It got into the wrong hands: every old one stops now.
        SigningSecret third = read(rotate(client, endpoint, 0).expect(201).text("secret"));
        Job last = next(client, url);
        assertThat(last.headers().get("Webhook-Signature")).isEqualTo(signature(third, last));
        assertThat(rotate(client, endpoint, 169).problem(400)).isEqualTo("invalid_request");
        assertThat(rotate(api.tenant(), endpoint, 0).problem(404)).isEqualTo("not_found");
        assertThat(api.tenant().get("/v1/endpoints/" + endpoint + "/secrets").problem(404))
                .isEqualTo("not_found");
    }

    @Test
    void rotationsAtTheSameMomentLeaveOneSecret() throws Exception {
        Client client = api.tenant();
        String endpoint = client.endpoint("order.paid", url());
        List<Response> responses = Parallel.run(IntStream.range(0, 8)
                .<Callable<Response>>mapToObj(_ -> () -> rotate(client, endpoint, 0))
                .toList());
        assertThat(responses).extracting(Response::status).containsOnly(201);
        assertThat(client.get("/v1/endpoints/" + endpoint + "/secrets").body().path("items"))
                .hasSize(1);
    }

    /** Not even with a row that somebody moved in the database. And only that endpoint has to wait. */
    @Test
    void aSecretBelongsToItsEndpoint() {
        Client client = api.tenant();
        String victim = client.endpoint("order.paid", url());
        String wrong = url();
        String thief = client.endpoint("order.paid", wrong);
        JdbcClient database = Infrastructure.admin();
        database.sql("delete from signing_secret where endpoint_id = :id")
                .param("id", thief)
                .update();
        database.sql("update signing_secret set endpoint_id = :to where endpoint_id = :from")
                .param("to", thief)
                .param("from", victim)
                .update();
        String url = url();
        client.endpoint("order.paid", url);
        next(client, url);
        next(client, url);
        assertThat(carrier.jobs(wrong)).isEmpty();
    }

    /** The time that a rotation waits for another one is not taken from the overlap. */
    @Test
    void theOverlapBeginsWhenTheSecretChanges() throws Exception {
        Client client = api.tenant();
        String endpoint = client.endpoint("order.paid", url());
        Instant free;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
                Connection other = Infrastructure.connection();
                PreparedStatement lock =
                        other.prepareStatement("select 1 from endpoint where id = ? for no key update")) {
            other.setAutoCommit(false);
            lock.setString(1, endpoint);
            lock.execute();
            Future<Response> rotation = threads.submit(() -> rotate(client, endpoint, 1));
            Thread.sleep(700);
            assertThat(rotation.isDone()).isFalse();
            free = Infrastructure.admin()
                    .sql("select clock_timestamp()")
                    .query(OffsetDateTime.class)
                    .single()
                    .toInstant();
            other.rollback();
            rotation.get(10, TimeUnit.SECONDS).expect(201);
        }
        String end = client.get("/v1/endpoints/" + endpoint + "/secrets")
                .body()
                .at("/items/1/expiresAt")
                .asString();
        assertThat(Instant.parse(end)).isAfterOrEqualTo(free.plusSeconds(3_600));
    }

    @Test
    void theDatabaseHasOnlySealedSecrets() {
        Client client = api.tenant();
        JsonNode created = client.createdEndpoint("order.paid", url());
        byte[] sealed = Infrastructure.admin()
                .sql("select sealed from signing_secret where endpoint_id = :id")
                .param("id", created.at("/endpoint/id").asString())
                .query(byte[].class)
                .single();
        byte[] key = read(created.path("secret").asString()).key();
        assertThat(new String(sealed, StandardCharsets.ISO_8859_1))
                .doesNotContain(new String(key, StandardCharsets.ISO_8859_1));
    }
}
