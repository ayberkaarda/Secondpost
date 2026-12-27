package dev.secondpost.endpoints;

import dev.secondpost.domain.EndpointUrl;
import dev.secondpost.endpoints.Secrets.SecretView;
import dev.secondpost.tenants.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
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

    /** @param secret signs the requests to the endpoint, and is shown only now */
    record CreatedEndpoint(Endpoint endpoint, String secret) {

        /** Without the secret, in case somebody logs it. Spring does at level DEBUG. */
        @Override
        public String toString() {
            return "endpoint " + endpoint.id();
        }
    }

    record SecretList(List<SecretView> items) {}

    /** @param overlapHours how long the old secret signs as well; 0 stops all old ones at once */
    record RotateRequest(@NotNull @Min(0) @Max(168) Integer overlapHours) {}

    /** The only answer with the new secret. */
    record NewSecret(String secret) {

        /** Without the secret, in case somebody logs it. Spring does at level DEBUG. */
        @Override
        public String toString() {
            return "new secret";
        }
    }

    record EndpointList(List<Endpoint> items) {}

    private final Endpoints endpoints;
    private final Secrets secrets;

    EndpointController(Endpoints endpoints, Secrets secrets) {
        this.endpoints = endpoints;
        this.secrets = secrets;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CreatedEndpoint create(@AuthenticationPrincipal Caller caller, @Valid @RequestBody EndpointRequest request) {
        Endpoints.Created created =
                endpoints.create(caller.tenant(), request.url(), request.description(), request.eventTypes());
        return new CreatedEndpoint(created.endpoint(), created.secret().text());
    }

    /** Sends to a disabled endpoint again. */
    @PostMapping("/{id}/enable")
    Endpoint enable(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        return endpoints.enable(caller.tenant(), id);
    }

    /** The secrets that sign now, newest first, without the secrets themselves. */
    @GetMapping("/{id}/secrets")
    SecretList secrets(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        endpoints.get(caller.tenant(), id);
        return new SecretList(secrets.list(caller.tenant(), id));
    }

    /** Puts a new secret in use. During the overlap every request has a signature of each. */
    @PostMapping("/{id}/secrets/rotate")
    @ResponseStatus(HttpStatus.CREATED)
    NewSecret rotate(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @Valid @RequestBody RotateRequest request) {
        return new NewSecret(secrets.rotate(caller.tenant(), id, Duration.ofHours(request.overlapHours()))
                .text());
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
