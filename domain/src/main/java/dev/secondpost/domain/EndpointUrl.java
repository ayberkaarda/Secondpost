package dev.secondpost.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * The address of an endpoint as a customer wrote it. Says only whether the text can be an address. Where it leads is
 * checked again for each connection.
 */
public record EndpointUrl(URI uri) {

    public static final int MAX_LENGTH = 2_000;

    /**
     * Reads an address.
     *
     * @throws IllegalArgumentException with a reason for people if it cannot be used
     */
    public static EndpointUrl parse(String text) {
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("must not be longer than %d characters".formatted(MAX_LENGTH));
        }
        URI uri;
        try {
            uri = new URI(text).parseServerAuthority();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("must be an address like https://example.com/webhooks", e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            throw new IllegalArgumentException("must begin with https:// or http://");
        }
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("must have a host");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("must not contain a name or a password");
        }
        if (uri.getRawFragment() != null) {
            throw new IllegalArgumentException("must not have a part after #");
        }
        if (uri.getPort() == 0 || uri.getPort() > 65_535) {
            throw new IllegalArgumentException("must have a port between 1 and 65535");
        }
        return new EndpointUrl(uri);
    }

    public boolean isEncrypted() {
        return uri.getScheme().equalsIgnoreCase("https");
    }

    @Override
    public String toString() {
        return uri.toString();
    }
}
