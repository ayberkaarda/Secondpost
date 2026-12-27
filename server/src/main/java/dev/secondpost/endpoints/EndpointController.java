package dev.secondpost.endpoints;

import dev.secondpost.domain.EndpointUrl;
import dev.secondpost.tenants.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/endpoints")
class EndpointController {

    record EndpointRequest(
            @NotNull @Size(max = EndpointUrl.MAX_LENGTH) String url,

            @NotNull @Size(max = 500) @Pattern(regexp = "\\P{Cntrl}*")
            String description,

            @NotEmpty @Size(max = EventTypes.MAX)
            Set<@NotNull @Size(max = 100) @Pattern(regexp = EventTypes.NAME) String> eventTypes) {}

    record EndpointList(List<Endpoint> items) {}

    private final Endpoints endpoints;

    EndpointController(Endpoints endpoints) {
        this.endpoints = endpoints;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Endpoint create(@AuthenticationPrincipal Caller caller, @Valid @RequestBody EndpointRequest request) {
        return endpoints.create(caller.tenant(), request.url(), request.description(), request.eventTypes());
    }

    /** Oldest first. */
    @GetMapping
    EndpointList list(@AuthenticationPrincipal Caller caller) {
        return new EndpointList(endpoints.list(caller.tenant()));
    }

    @GetMapping("/{id}")
    Endpoint get(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        return endpoints.get(caller.tenant(), id);
    }

    /** What is waiting goes to the new address. */
    @PutMapping("/{id}")
    Endpoint replace(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @Valid @RequestBody EndpointRequest request) {
        return endpoints.replace(caller.tenant(), id, request.url(), request.description(), request.eventTypes());
    }

    /** Cancels what is waiting. The delivery log stays. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        endpoints.delete(caller.tenant(), id);
    }
}
