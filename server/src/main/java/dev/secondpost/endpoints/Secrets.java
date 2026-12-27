package dev.secondpost.endpoints;

import dev.secondpost.domain.Ids;
import dev.secondpost.domain.SigningSecret;
import dev.secondpost.secrets.Vault;
import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The signing secrets of endpoints: one in use, and for some time after a rotation the one before. */
@Service
class Secrets {

    /**
     * A secret without the secret.
     *
     * @param hint its last characters
     * @param expiresAt until when it signs, or null if it is the one in use
     */
    record SecretView(
            String id,
            String hint,
            Instant createdAt,
            @Nullable Instant expiresAt) {}

    private final Tenancy tenancy;
    private final JdbcClient jdbc;
    private final Vault vault;
    private final Clock clock;

    Secrets(Tenancy tenancy, JdbcClient jdbc, Vault vault, Clock clock) {
        this.tenancy = tenancy;
        this.jdbc = jdbc;
        this.vault = vault;
        this.clock = clock;
    }

    /** Adds the secret that is in use. Must be called in a transaction of the tenant. */
    SigningSecret add(long tenant, String endpoint) {
        SigningSecret secret = SigningSecret.random();
        String id = Ids.next("sec", clock.instant());
        jdbc.sql("""
                        insert into signing_secret (tenant_id, endpoint_id, id, sealed, hint)
                        values (:tenant, :endpoint, :id, :sealed, :hint)
                        """)
                .param("tenant", tenant)
                .param("endpoint", endpoint)
                .param("id", id)
                .param("sealed", vault.seal(secret, endpoint + "/" + id))
                .param("hint", secret.hint())
                .update();
        return secret;
    }

    /**
     * Puts a new secret in use. The old one signs as well until the overlap is over, so receivers can change without
     * refusing anything.
     *
     * @param overlap zero if the old one is known to others and must stop at once
     */
    SigningSecret rotate(long tenant, String endpoint, Duration overlap) {
        return tenancy.write(tenant, () -> {
            // One rotation at a time.
            if (jdbc.sql("""
                            select 1 from endpoint where tenant_id = :tenant and id = :id and deleted_at is null
                               for no key update
                            """)
                    .param("tenant", tenant)
                    .param("id", endpoint)
                    .query(Integer.class)
                    .optional()
                    .isEmpty()) {
                throw ApiException.notFound("endpoint", endpoint);
            }
            if (!overlap.isZero() && active(tenant, endpoint).size() > 1) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "rotation_running",
                        "The secret before the last one still signs. Wait until it has expired, or stop all old ones"
                                + " with an overlap of 0.");
            }
            // Not now(), which is when the transaction began: it may have waited for another rotation since.
            jdbc.sql("""
                            update signing_secret set expires_at = clock_timestamp() + :overlap * interval '1 ms'
                             where tenant_id = :tenant and endpoint_id = :endpoint
                               and (expires_at is null or expires_at > now())
                            """)
                    .param("overlap", overlap.toMillis())
                    .param("tenant", tenant)
                    .param("endpoint", endpoint)
                    .update();
            return add(tenant, endpoint);
        });
    }

    List<SecretView> list(long tenant, String endpoint) {
        return tenancy.read(tenant, () -> active(tenant, endpoint));
    }

    /** Newest first. */
    private List<SecretView> active(long tenant, String endpoint) {
        return jdbc.sql("""
                        select id, hint, created_at, expires_at from signing_secret
                         where tenant_id = :tenant and endpoint_id = :endpoint
                           and (expires_at is null or expires_at > now())
                         order by id desc
                        """)
                .param("tenant", tenant)
                .param("endpoint", endpoint)
                .query((rs, _) -> {
                    OffsetDateTime end = rs.getObject("expires_at", OffsetDateTime.class);
                    return new SecretView(
                            rs.getString("id"),
                            rs.getString("hint"),
                            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                            end == null ? null : end.toInstant());
                })
                .list();
    }
}
