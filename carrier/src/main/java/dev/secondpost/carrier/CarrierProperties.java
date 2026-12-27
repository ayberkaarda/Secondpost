package dev.secondpost.carrier;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limits for one request.
 *
 * @param connectTimeout how long an endpoint may take to accept a connection
 * @param timeout how long everything may take, from the first step to the end of the answer
 * @param maxAnswer how many bytes of an answer are read
 */
@ConfigurationProperties("secondpost.carrier")
record CarrierProperties(Duration connectTimeout, Duration timeout, int maxAnswer) {}
