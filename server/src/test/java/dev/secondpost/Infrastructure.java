package dev.secondpost;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Containers shared by all tests of the build. The roles come from the same script that production uses. */
@TestConfiguration(proxyBeanMethods = false)
public class Infrastructure {

    public static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:18.7-alpine");

    private static final PostgreSQLContainer POSTGRES = postgres();

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    static PostgreSQLContainer postgres() {
        connectToDocker();
        PostgreSQLContainer postgres = new PostgreSQLContainer(POSTGRES_IMAGE)
                .withDatabaseName("secondpost")
                .withUsername("postgres")
                .withPassword("superuser")
                // Test classes with other settings keep their applications, each with a pool of its own.
                .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=400")
                .withEnv("SECONDPOST_DB_OWNER_PASSWORD", "owner")
                .withEnv("SECONDPOST_DB_APP_PASSWORD", "app")
                .withEnv("SECONDPOST_DB_DISPATCH_PASSWORD", "dispatch")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(Path.of("..", "scripts", "db", "init-roles.sh"), 0755),
                        "/docker-entrypoint-initdb.d/10-init-roles.sh");
        postgres.start();
        Migration.run(owner(postgres));
        return postgres;
    }

    /**
     * Test processes start at the same moment, and on Windows the pipe of the Docker engine refuses a connection while
     * it is busy with another one. Testcontainers does not try again, so the processes take turns.
     */
    private static void connectToDocker() {
        Path lock = Path.of("build", "docker-connection.lock");
        try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock turn = channel.lock()) {
            assert turn.isValid();
            DockerClientFactory.instance().client();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Map<String, String> owner() {
        return owner(POSTGRES);
    }

    private static Map<String, String> owner(PostgreSQLContainer postgres) {
        return Map.of(
                "SECONDPOST_DB_URL", postgres.getJdbcUrl(),
                "SECONDPOST_DB_OWNER", "secondpost_owner",
                "SECONDPOST_DB_OWNER_PASSWORD", "owner");
    }

    public static PostgreSQLContainer database() {
        return POSTGRES;
    }

    /** Started by the first test that needs it. */
    static final class Broker {
        @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
        static final RabbitMQContainer CONTAINER = new RabbitMQContainer("rabbitmq:4.4.2-alpine");

        static {
            CONTAINER.start();
        }

        private Broker() {}
    }

    /** Started by the first test that needs it. */
    static final class Redis {
        @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
        static final GenericContainer<?> CONTAINER =
                new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(6379);

        static {
            CONTAINER.start();
        }

        private Redis() {}

        static String url() {
            return "redis://%s:%d".formatted(CONTAINER.getHost(), CONTAINER.getMappedPort(6379));
        }
    }

    /** For what the service itself may not do. */
    public static JdbcClient admin() {
        return JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), "postgres", "superuser"));
    }

    /** For who keeps a transaction open. */
    public static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "postgres", "superuser");
    }

    @Bean
    DynamicPropertyRegistrar databaseProperties() {
        return registry -> {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "secondpost_app");
            registry.add("spring.datasource.password", () -> "app");
            registry.add("secondpost.dispatch.password", () -> "dispatch");
            registry.add("secondpost.dispatch.interval", () -> "50ms");
            registry.add("secondpost.dispatch.sweep", () -> "100ms");
            registry.add("secondpost.secrets.keys", () -> "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
            registry.add("secondpost.endpoints.allow-http", () -> "true");
            registry.add("test.redis", Redis::url);
            registry.add("spring.rabbitmq.addresses", Broker.CONTAINER::getAmqpUrl);
        };
    }
}
