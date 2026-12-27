package dev.secondpost;

import dev.secondpost.tenants.NewKey;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * What only the owner of the schema may do. Runs as a process of its own, so that the service never holds the password
 * of that role.
 */
final class Migration {

    private Migration() {}

    /** Brings the schema up to date. */
    static void run(Map<String, String> environment) {
        Flyway.configure()
                .dataSource(owner(environment))
                .placeholders(Map.of("app_role", "secondpost_app", "dispatch_role", "secondpost_dispatch"))
                .load()
                .migrate();
    }

    /**
     * Creates a tenant and returns its first key, which is shown only now.
     *
     * @return the key, or empty if there is a tenant of this name; it is left as it is
     */
    static Optional<String> createTenant(Map<String, String> environment, String name) {
        String given = environment.get("SECONDPOST_ADMIN_KEY");
        NewKey key = given == null || given.isBlank() ? NewKey.random() : NewKey.of(given);
        int created = JdbcClient.create(owner(environment))
                .sql("""
                        with created as (insert into tenant (name) values (:name)
                                         on conflict (name) do nothing returning id)
                        insert into api_key (id, tenant_id, name, role, hash)
                        select :id, id, 'first key', 'ADMIN', :hash from created
                        """)
                .param("name", name)
                .param("id", key.id())
                .param("hash", key.hash())
                .update();
        return created == 1 ? Optional.of(key.secret()) : Optional.empty();
    }

    private static DataSource owner(Map<String, String> environment) {
        return new DriverManagerDataSource(
                environment.getOrDefault("SECONDPOST_DB_URL", ""),
                environment.getOrDefault("SECONDPOST_DB_OWNER", ""),
                environment.getOrDefault("SECONDPOST_DB_OWNER_PASSWORD", ""));
    }
}
