package dev.secondpost.receiver;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedCollection;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints that behave as their address says, and remember what they got. Only for demos and tests: whoever reaches it can
 * change and read everything, and a restart forgets all of it, also the secrets.
 */
@RestController
class HookController {

    /** A message as it arrived. */
    record Received(String id, String body) {}

    /** @param delay in milliseconds */
    private record Answer(int status, long delay, String body) {

        Answer {
            if (status < 200 || status > 599 || delay < 0 || delay > MAX_DELAY) {
                throw new IllegalArgumentException(
                        "The status is from 200 to 599, the delay at most %d ms".formatted(MAX_DELAY));
            }
        }
    }

    /** Longer than Secondpost waits. */
    private static final long MAX_DELAY = 60_000;

    /** Messages of one endpoint that are remembered. */
    static final int MAX = 10_000;

    private final Clock clock = Clock.systemUTC();
    private final Map<String, WebhookVerifier> verifiers = new ConcurrentHashMap<>();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Map<String, SequencedCollection<String>> handled = new ConcurrentHashMap<>();
    private final Map<String, Deque<Received>> received = new ConcurrentHashMap<>();

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    String wrong(IllegalArgumentException e) {
        return String.valueOf(e.getMessage());
    }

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
                && !add(handled.computeIfAbsent(name, _ -> new LinkedHashSet<>()), id)) {
            // Secondpost can send a message twice. Saying yes ends that.
            return ResponseEntity.ok("Handled before");
        }
        add(
                received.computeIfAbsent(name, _ -> new ArrayDeque<>()),
                new Received(id, new String(body, StandardCharsets.UTF_8)));
        return ResponseEntity.status(answer.status()).body(answer.body());
    }

    @GetMapping("/received/{name}")
    List<Received> received(@PathVariable String name) {
        Deque<Received> all = received.get(name);
        if (all == null) {
            return List.of();
        }
        synchronized (all) {
            return List.copyOf(all);
        }
    }

    /** Forgets the oldest one if there are too many. */
    private static <T> boolean add(SequencedCollection<T> all, T one) {
        synchronized (all) {
            boolean added = all.add(one);
            if (all.size() > MAX) {
                all.removeFirst();
            }
            return added;
        }
    }
}
