package dev.secondpost.messages;

import dev.secondpost.messages.MessageService.Accepted;
import dev.secondpost.messages.MessageService.Answer;
import dev.secondpost.tenants.Caller;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/v1/messages")
class MessageController {

    /**
     * An event.
     *
     * @param type an event type of the tenant
     * @param data what happened; endpoints get it unchanged
     */
    record MessageRequest(
            @NotNull @Size(max = 100) String type, @NotNull ObjectNode data) {}

    private final MessageService service;
    private final DeliveryLog log;

    MessageController(MessageService service, DeliveryLog log) {
        this.service = service;
        this.log = log;
    }

    /**
     * Accepts an event for all endpoints that subscribe to its type. After 202 it is stored and will be sent. A request
     * that is sent again with the same idempotency key creates nothing and gets 200 with the first message.
     */
    @PostMapping
    @ApiResponse(responseCode = "202", description = "Accepted, and committed")
    @ApiResponse(responseCode = "200", description = "Accepted before, with the same idempotency key")
    ResponseEntity<Accepted> send(
            @AuthenticationPrincipal Caller caller,
            @RequestHeader(name = "Idempotency-Key", required = false)
                    @Size(min = 1, max = 200)
                    @Pattern(regexp = "[\\x21-\\x7e]*")
                    @Nullable
                    String key,
            @Valid @RequestBody MessageRequest request) {
        Answer answer = service.accept(caller.tenant(), request.type(), request.data(), key);
        return ResponseEntity.status(answer.repeated() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .body(answer.message());
    }

    /** A message with all its deliveries and their attempts. */
    @GetMapping("/{id}")
    DeliveryLog.Message get(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        return log.message(caller.tenant(), id);
    }
}
