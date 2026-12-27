package dev.secondpost.receiver;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints that behave as their address says, and remember what they got. */
@RestController
class HookController {

    /** A message as it arrived. */
    record Received(String id, String body) {}

    private final Map<String, List<Received>> received = new ConcurrentHashMap<>();

    /** For example {@code /hooks/crm?status=500&delay=2000}. */
    @PostMapping("/hooks/{name}")
    ResponseEntity<String> receive(
            @PathVariable String name,
            @RequestParam(defaultValue = "200") int status,
            @RequestParam(defaultValue = "0") long delay,
            @RequestHeader("Webhook-Id") String id,
            @RequestBody String body)
            throws InterruptedException {
        if (delay > 0) {
            Thread.sleep(delay);
        }
        received.computeIfAbsent(name, _ -> new CopyOnWriteArrayList<>()).add(new Received(id, body));
        return ResponseEntity.status(status).body(status < 300 ? "ok" : "This endpoint always answers " + status);
    }

    @GetMapping("/received/{name}")
    List<Received> received(@PathVariable String name) {
        return received.getOrDefault(name, List.of());
    }
}
