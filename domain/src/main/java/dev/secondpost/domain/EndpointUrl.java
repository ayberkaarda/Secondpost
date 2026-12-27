package dev.secondpost.domain;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;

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
        int port = uri.getPort();
        if (port != -1 && !isAllowedPort(port)) {
            throw new IllegalArgumentException("must have the port 80, 443 or one from 1024 to 65535");
        }
        return new EndpointUrl(uri);
    }

    /** Below 1024 are mail servers and the like, which could take a request for something else. */
    public static boolean isAllowedPort(int port) {
        return port == 80 || port == 443 || (port >= 1024 && port <= 65_535);
    }

    public boolean isEncrypted() {
        return uri.getScheme().equalsIgnoreCase("https");
    }

    /** The address, if the host is not a name. */
    public Optional<InetAddress> literal() {
        String host = uri.getHost();
        // URI has checked both forms. Other ways to write numbers do not get this far, or are names to it.
        if (!host.startsWith("[") && !host.matches("[0-9]+(\\.[0-9]+){3}")) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.getByName(host));
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("must have a host", e);
        }
    }

    @Override
    public String toString() {
        return uri.toString();
    }
}
