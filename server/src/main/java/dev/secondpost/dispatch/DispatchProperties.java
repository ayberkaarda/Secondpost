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
 * @param batch how many deliveries are claimed at once
 * @param lease after this time without an outcome a delivery is handed over again. Must be longer than a carrier waits
 *     for an endpoint.
 * @param retries when a delivery that failed is tried again
 */
@ConfigurationProperties("secondpost.dispatch")
record DispatchProperties(
        String username,
        String password,
        int poolSize,
        Duration interval,
        int batch,
        Duration lease,
        RetrySchedule retries) {}
