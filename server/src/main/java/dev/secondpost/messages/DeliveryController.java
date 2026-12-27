package dev.secondpost.messages;

import dev.secondpost.messages.DeliveryLog.Delivery;
import dev.secondpost.messages.DeliveryLog.DeliveryDetail;
import dev.secondpost.messages.DeliveryLog.DeliveryPage;
import dev.secondpost.messages.DeliveryLog.Filter;
import dev.secondpost.messages.Replays.RangeReplay;
import dev.secondpost.tenants.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The delivery log, and what can be done with it. */
@RestController
@RequestMapping("/v1")
class DeliveryController {

    /** Deliveries that were created at {@code from} or later, and before {@code to}. */
    record RangeRequest(@NotNull Instant from, @NotNull Instant to) {

        // PostgreSQL knows fewer years than Java.
        private static final Instant FIRST = Instant.parse("2000-01-01T00:00:00Z");
        private static final Instant LAST = Instant.parse("9999-01-01T00:00:00Z");

        @AssertTrue(message = "must be a range of time between the years 2000 and 9999")
        boolean isRange() {
            return from == null || to == null || (from.isBefore(to) && !from.isBefore(FIRST) && to.isBefore(LAST));
        }
    }

    /** @param failed deliveries that failed and can be replayed */
    record RangeCount(long failed) {}

    private final DeliveryLog log;
    private final Replays replays;

    DeliveryController(DeliveryLog log, Replays replays) {
        this.log = log;
        this.replays = replays;
    }

    /** Newest first. */
    @GetMapping("/deliveries")
    DeliveryPage list(
            @AuthenticationPrincipal Caller caller,
            @RequestParam(required = false) @Nullable DeliveryState state,
            @RequestParam(required = false) @Nullable String endpoint,
            @RequestParam(required = false) @Nullable String type,
            @RequestParam(required = false) @Nullable String before,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return log.page(caller.tenant(), new Filter(state, endpoint, type, before), limit);
    }

    @GetMapping("/deliveries/{id}")
    DeliveryDetail get(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        return log.delivery(caller.tenant(), id);
    }

    /** Sends a delivery that is done once more. The message ID stays the same. */
    @PostMapping("/deliveries/{id}/replay")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Delivery replay(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        return replays.one(caller.tenant(), id);
    }

    /** Sends everything once more that failed in a range of time, at most 10,000 deliveries for each request. */
    @PostMapping("/endpoints/{id}/replay")
    @ResponseStatus(HttpStatus.ACCEPTED)
    RangeReplay replayRange(
            @AuthenticationPrincipal Caller caller, @PathVariable String id, @Valid @RequestBody RangeRequest request) {
        return replays.range(caller.tenant(), id, request.from(), request.to());
    }

    /** What a replay of the range would send. Changes nothing. */
    @GetMapping("/endpoints/{id}/replay")
    RangeCount countRange(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @ParameterObject @Valid RangeRequest range) {
        return new RangeCount(replays.countRange(caller.tenant(), id, range.from(), range.to()));
    }
}
