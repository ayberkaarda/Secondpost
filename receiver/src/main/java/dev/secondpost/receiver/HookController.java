package dev.secondpost.receiver;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints that behave as their address says, and remember what they got. */
@RestController
class HookController {

    /** A message as it arrived. */
    record Received(String id, String body) {}

    /** @param delay in milliseconds */
    private record Answer(int status, long delay, String body) {}

    private final Clock clock = Clock.systemUTC();
    private final Map<String, WebhookVerifier> verifiers = new ConcurrentHashMap<>();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> handled = new ConcurrentHashMap<>();
    private final Map<String, List<Received>> received = new ConcurrentHashMap<>();

    /** From now on the endpoint takes only requests that are signed with this secret. */
    @PutMapping("/hooks/{name}/secret")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void secret(@PathVariable String name, @RequestBody String secret) {
        verifiers.put(name, new WebhookVerifier(secret.strip(), clock));
    }

    /** From now on the endpoint gives this answer, whatever its address says. So it can break and be repaired. */
    @PutMapping("/hooks/{name}/answer")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void answer(
            @PathVariable String name,
            @RequestParam int status,
            @RequestParam(defaultValue = "0") long delay,
            @RequestBody(required = false) String body) {
        answers.put(name, new Answer(status, delay, body == null ? "ok" : body));
    }

    /** For example {@code /hooks/crm?status=500&delay=2000}. */
    @PostMapping("/hooks/{name}")
    ResponseEntity<String> receive(
            @PathVariable String name,
            @RequestParam(defaultValue = "200") int status,
            @RequestParam(defaultValue = "0") long delay,
            @RequestHeader("Webhook-Id") String id,
            @RequestHeader(name = "Webhook-Timestamp", required = false) String timestamp,
            @RequestHeader(name = "Webhook-Signature", required = false) String signatures,
            @RequestBody byte[] body)
            throws InterruptedException {
        WebhookVerifier verifier = verifiers.get(name);
        if (verifier != null && !verifier.isGenuine(id, timestamp, signatures, body)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("The signature is wrong or too old");
        }
        Answer answer = answers.getOrDefault(
                name, new Answer(status, delay, status < 300 ? "ok" : "This endpoint always answers " + status));
        if (answer.delay() > 0) {
            Thread.sleep(answer.delay());
        }
        if (verifier != null
                && answer.status() < 300
                && !handled.computeIfAbsent(name, _ -> ConcurrentHashMap.newKeySet())
                        .add(id)) {
            // Secondpost can send a message twice. Saying yes ends that.
            return ResponseEntity.ok("Handled before");
        }
        received.computeIfAbsent(name, _ -> new CopyOnWriteArrayList<>())
                .add(new Received(id, new String(body, StandardCharsets.UTF_8)));
        return ResponseEntity.status(answer.status()).body(answer.body());
    }

    @GetMapping("/received/{name}")
    List<Received> received(@PathVariable String name) {
        return received.getOrDefault(name, List.of());
    }
}
