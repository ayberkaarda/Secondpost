package dev.secondpost.tenants;

import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only way to the rows of a tenant. PostgreSQL shows a transaction the rows of the tenant that it names here, and
 * none if it names nobody (docs/adr/0004).
 */
@Component
public class Tenancy {

    private final TransactionTemplate writing;
    private final TransactionTemplate reading;
    private final JdbcClient jdbc;

    Tenancy(PlatformTransactionManager transactions, JdbcClient jdbc) {
        this.writing = new TransactionTemplate(transactions);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
        // An answer that takes several queries is about one moment.
        this.reading.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.jdbc = jdbc;
    }

    /** Does something for a tenant in one transaction. */
    public <T> T write(long tenant, Supplier<T> work) {
        return in(writing, tenant, work);
    }

    /** Reads something of a tenant, all of it from the same moment. */
    public <T> T read(long tenant, Supplier<T> work) {
        return in(reading, tenant, work);
    }

    private <T> T in(TransactionTemplate transaction, long tenant, Supplier<T> work) {
        return transaction.execute(_ -> {
            // Ends with the transaction, so the next user of the connection does not inherit it.
            jdbc.sql("select set_config('secondpost.tenant', :tenant, true)")
                    .param("tenant", Long.toString(tenant))
                    .query(String.class)
                    .single();
            return work.get();
        });
    }

    /** Makes others who want to add something to the same tenant wait, so that limits on numbers of things hold. */
    public void lock(long tenant) {
        jdbc.sql("select pg_advisory_xact_lock(:tenant)")
                .param("tenant", tenant)
                .query((_, _) -> 0)
                .single();
    }
}
