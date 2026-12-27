package dev.secondpost.endpoints;

import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The kinds of events that a tenant sends. */
@Service
class EventTypes {

    static final String NAME = "[a-z0-9_-]+(\\.[a-z0-9_-]+)*";
    static final int MAX = 500;

    /** Names of events that Secondpost sends itself. A tenant creates one to get it. */
    private static final String OWN = "secondpost.";

    private static final Set<String> KNOWN = Set.of("secondpost.endpoint.disabled");

    record EventType(String name, String description, Instant createdAt) {}

    private final Tenancy tenancy;
    private final JdbcClient jdbc;

    EventTypes(Tenancy tenancy, JdbcClient jdbc) {
        this.tenancy = tenancy;
        this.jdbc = jdbc;
    }

    /** Creates a type or changes its description. */
    EventType put(long tenant, String name, String description) {
        if (name.startsWith(OWN) && !KNOWN.contains(name)) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "reserved_event_type",
                    "Names that begin with %s are for events of Secondpost: %s."
                            .formatted(OWN, String.join(", ", KNOWN)));
        }
        return tenancy.write(tenant, () -> {
            tenancy.lock(tenant);
            List<EventType> known = all(tenant);
            if (known.size() >= MAX
                    && known.stream().noneMatch(type -> type.name().equals(name))) {
                throw new ApiException(
                        HttpStatus.CONFLICT, "too_many_event_types", "A tenant has at most %d types.".formatted(MAX));
            }
            jdbc.sql("""
                            insert into event_type (tenant_id, name, description) values (:tenant, :name, :description)
                            on conflict (tenant_id, name) do update set description = excluded.description
                            """)
                    .param("tenant", tenant)
                    .param("name", name)
                    .param("description", description)
                    .update();
            return all(tenant).stream()
                    .filter(type -> type.name().equals(name))
                    .findFirst()
                    .orElseThrow();
        });
    }

    List<EventType> list(long tenant) {
        return tenancy.read(tenant, () -> all(tenant));
    }

    private List<EventType> all(long tenant) {
        return jdbc.sql("select name, description, created_at from event_type where tenant_id = :tenant order by name")
                .param("tenant", tenant)
                .query((rs, _) -> new EventType(
                        rs.getString("name"),
                        rs.getString("description"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
