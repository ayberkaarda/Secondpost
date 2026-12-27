package dev.secondpost.carrier;

import dev.secondpost.domain.PublicAddress;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.springframework.stereotype.Component;

/**
 * Keeps requests out of our own network (docs/adr/0007). It looks at the address that a socket really connects to. What
 * the name of a host meant a moment ago, or in which way somebody wrote an address, does not matter then.
 */
@Component
class Gate {

    /** The endpoint leads to an address that is not on the internet. */
    static final class ForbiddenAddressException extends UnknownHostException {

        private static final long serialVersionUID = 1L;

        ForbiddenAddressException(InetAddress address) {
            super(address.getHostAddress() + " is not on the internet");
        }
    }

    private final Set<String> internalHosts;
    private final DnsResolver names;
    /** The host of the job that this thread works on. */
    private final ThreadLocal<String> host = new ThreadLocal<>();

    @org.springframework.beans.factory.annotation.Autowired
    Gate(CarrierProperties properties) {
        this(properties.internalHosts(), SystemDefaultDnsResolver.INSTANCE);
    }

    Gate(Set<String> internalHosts, DnsResolver names) {
        this.internalHosts = Set.copyOf(internalHosts);
        this.names = names;
    }

    void begin(String name) {
        host.set(name.toLowerCase(Locale.ROOT));
    }

    void end() {
        host.remove();
    }

    private void check(InetAddress address) throws ForbiddenAddressException {
        String name = host.get();
        if (!PublicAddress.isPublic(address) && (name == null || !internalHosts.contains(name))) {
            throw new ForbiddenAddressException(address);
        }
    }

    /** Refuses a name as soon as one of its addresses is inside, instead of trying the others. */
    DnsResolver resolver() {
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String name) throws UnknownHostException {
                InetAddress[] addresses = names.resolve(name);
                for (InetAddress address : addresses) {
                    check(address);
                }
                return addresses;
            }

            @Override
            public String resolveCanonicalHostname(String name) throws UnknownHostException {
                return names.resolveCanonicalHostname(name);
            }
        };
    }

    /** The last word: every connection goes through here. */
    Socket socket() {
        // Without NO_PROXY a setting of the JVM could send everything somewhere else.
        return new Socket(Proxy.NO_PROXY) {
            @Override
            public void connect(SocketAddress endpoint, int timeout) throws IOException {
                if (!(endpoint instanceof InetSocketAddress target) || target.getAddress() == null) {
                    throw new UnknownHostException(String.valueOf(endpoint));
                }
                check(target.getAddress());
                super.connect(endpoint, timeout);
            }
        };
    }
}
