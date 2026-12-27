package dev.secondpost.carrier;

import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limits for one request.
 *
 * @param connectTimeout how long the address of a name may take, and how long an endpoint may take to accept a
 *     connection
 * @param timeout how long everything may take, from the first step to the end of the answer
 * @param maxAnswer how many bytes of an answer are read
 * @param internalHosts names that may lead to addresses that are not on the internet, for demos and tests
 */
@ConfigurationProperties("secondpost.carrier")
record CarrierProperties(Duration connectTimeout, Duration timeout, int maxAnswer, Set<String> internalHosts) {}
