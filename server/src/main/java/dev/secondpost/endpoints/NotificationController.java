package dev.secondpost.endpoints;

import dev.secondpost.tenants.Caller;
import dev.secondpost.tenants.Tenancy;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What a tenant should know. */
@RestController
@RequestMapping("/v1/notifications")
class NotificationController {

    /** What happened. */
    enum NotificationKind {
        /** An endpoint has failed for too long, and nothing is sent to it any more. */
        ENDPOINT_DISABLED
    }

    record Notification(String id, NotificationKind kind, String endpointId, String url, Instant createdAt) {}

    record NotificationList(List<Notification> items) {}

    private final Tenancy tenancy;
    private final JdbcClient jdbc;

    NotificationController(Tenancy tenancy, JdbcClient jdbc) {
        this.tenancy = tenancy;
        this.jdbc = jdbc;
    }

    /** The last hundred, newest first. */
    @GetMapping
    NotificationList list(@AuthenticationPrincipal Caller caller) {
        return new NotificationList(tenancy.read(
                caller.tenant(),
                () -> jdbc.sql("""
                        select n.id, n.kind, n.endpoint_id, e.url, n.created_at from notification n
                          join endpoint e on e.tenant_id = n.tenant_id and e.id = n.endpoint_id
                         where n.tenant_id = :tenant order by n.id desc limit 100
                        """)
                        .param("tenant", caller.tenant())
                        .query((rs, _) -> new Notification(
                                rs.getString("id"),
                                NotificationKind.valueOf(rs.getString("kind")),
                                rs.getString("endpoint_id"),
                                rs.getString("url"),
                                rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                        .list()));
    }
}
