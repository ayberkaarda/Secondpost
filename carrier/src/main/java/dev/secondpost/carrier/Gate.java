package dev.secondpost.carrier;

import dev.secondpost.domain.PublicAddress;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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

    /** Nobody said in time which address the name has. */
    static final class SlowNameException extends UnknownHostException {

        private static final long serialVersionUID = 1L;

        SlowNameException(String name) {
            super("No address in time for " + name);
        }
    }

    private final Set<String> internalHosts;
    private final Duration patience;
    /** Threads of the system: a lookup blocks its thread in native code, where nothing can interrupt it. */
    private final ExecutorService lookups = Executors.newCachedThreadPool(
            Thread.ofPlatform().daemon().name("lookup-", 0).factory());

    private final DnsResolver names;
    /** The host of the job that this thread works on. */
    private final ThreadLocal<String> host = new ThreadLocal<>();

    @org.springframework.beans.factory.annotation.Autowired
    Gate(CarrierProperties properties) {
        this(properties.internalHosts(), SystemDefaultDnsResolver.INSTANCE, properties.connectTimeout());
    }

    /** @param patience how long to wait for the addresses of a name */
    Gate(Set<String> internalHosts, DnsResolver names, Duration patience) {
        this.patience = patience;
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
                InetAddress[] addresses = lookUp(name);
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

    /** The system may take much longer than a whole request, and whoever owns the name decides about that. */
    private InetAddress[] lookUp(String name) throws UnknownHostException {
        Future<InetAddress[]> lookup = lookups.submit(() -> names.resolve(name));
        try {
            return lookup.get(patience.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new SlowNameException(name);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SlowNameException(name);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof UnknownHostException unknown) {
                throw unknown;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    @PreDestroy
    void close() {
        lookups.shutdownNow();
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
