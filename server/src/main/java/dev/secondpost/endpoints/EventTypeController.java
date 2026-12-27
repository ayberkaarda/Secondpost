package dev.secondpost.endpoints;

import dev.secondpost.endpoints.EventTypes.EventType;
import dev.secondpost.tenants.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/event-types")
class EventTypeController {

    record EventTypeRequest(
            @NotNull @Size(max = 500) @Pattern(regexp = "\\P{Cntrl}*")
            String description) {}

    record EventTypeList(List<EventType> items) {}

    private final EventTypes types;

    EventTypeController(EventTypes types) {
        this.types = types;
    }

    /** Creates a type or changes its description. A type stays, because messages name it. */
    @PutMapping("/{name}")
    EventType put(
            @AuthenticationPrincipal Caller caller,
            @PathVariable @Size(max = 100) @Pattern(regexp = EventTypes.NAME) String name,
            @Valid @RequestBody EventTypeRequest request) {
        return types.put(caller.tenant(), name, request.description());
    }

    @GetMapping
    EventTypeList list(@AuthenticationPrincipal Caller caller) {
        return new EventTypeList(types.list(caller.tenant()));
    }
}
