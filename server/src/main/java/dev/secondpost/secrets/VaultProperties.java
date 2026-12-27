package dev.secondpost.secrets;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param keys each 32 bytes in Base64. The first one seals, all of them open. */
@ConfigurationProperties("secondpost.secrets")
record VaultProperties(@Nullable List<String> keys) {}
