package dev.secondpost.health;

import dev.secondpost.domain.HealthPolicy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The settings of {@link HealthPolicy}, for the schedule and for those who show when an endpoint will be disabled. */
@ConfigurationProperties("secondpost.health")
public record HealthProperties(int breakAfter, Duration firstPause, Duration longestPause, Duration disableAfter) {

    public HealthPolicy policy() {
        return new HealthPolicy(breakAfter, firstPause, longestPause, disableAfter);
    }
}
