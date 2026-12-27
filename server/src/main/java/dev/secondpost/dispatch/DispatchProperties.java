package dev.secondpost.dispatch;

import dev.secondpost.domain.RetrySchedule;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How deliveries are handed over.
 *
 * @param username the role in the database that works for all tenants
 * @param poolSize its connections
 * @param interval how often the service looks for what is due
 * @param sweep how often it ends what waits for endpoints that get nothing any more
 * @param batch how many deliveries are claimed at once
 * @param lease after this time without an outcome a delivery is handed over again
 * @param request the longest that a carrier needs for a request, with some reserve. None begins later than this before
 *     the end of the lease, so it does not run beside the next one.
 * @param perEndpoint how many requests one endpoint gets at the same time
 * @param perTenant and all endpoints of a tenant together
 * @param retries when a delivery that failed is tried again
 */
@ConfigurationProperties("secondpost.dispatch")
record DispatchProperties(
        String username,
        String password,
        int poolSize,
        Duration interval,
        Duration sweep,
        int batch,
        Duration lease,
        Duration request,
        int perEndpoint,
        int perTenant,
        RetrySchedule retries) {

    DispatchProperties {
        if (lease.compareTo(request) <= 0) {
            throw new IllegalArgumentException("The lease must be longer than a request");
        }
    }
}
