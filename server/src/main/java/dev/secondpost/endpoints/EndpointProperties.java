package dev.secondpost.endpoints;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param allowHttp whether addresses without encryption are accepted, for demos and tests */
@ConfigurationProperties("secondpost.endpoints")
record EndpointProperties(boolean allowHttp) {}
