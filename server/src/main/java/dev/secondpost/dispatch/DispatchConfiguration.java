package dev.secondpost.dispatch;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import javax.sql.DataSource;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;

/**
 * The connections of the schedule, with a role that sees all tenants (docs/adr/0004). None of these beans is a candidate
 * for others that ask for a database, so nobody gets them by accident.
 */
@Configuration(proxyBeanMethods = false)
class DispatchConfiguration {

    static final String DISPATCH = "dispatch";

    @Bean(defaultCandidate = false)
    @Qualifier(DISPATCH)
    HikariDataSource dispatchDataSource(DataSourceProperties api, HikariDataSource apiPool, DispatchProperties own) {
        // The same timeouts as for the API.
        HikariConfig config = new HikariConfig();
        config.setConnectionInitSql(apiPool.getConnectionInitSql());
        config.setConnectionTimeout(apiPool.getConnectionTimeout());
        config.setDataSourceProperties(apiPool.getDataSourceProperties());
        config.setPoolName(DISPATCH);
        config.setJdbcUrl(api.determineUrl());
        config.setUsername(own.username());
        config.setPassword(own.password());
        config.setMaximumPoolSize(own.poolSize());
        // The service starts without the database and waits for it, like the other pool.
        config.setInitializationFailTimeout(-1);
        return new HikariDataSource(config);
    }

    @Bean(defaultCandidate = false)
    @Qualifier(DISPATCH)
    JdbcClient dispatchJdbc(@Qualifier(DISPATCH) DataSource dataSource) {
        return JdbcClient.create(dataSource);
    }

    @Bean(defaultCandidate = false)
    @Qualifier(DISPATCH)
    JdbcTransactionManager dispatchTransactions(@Qualifier(DISPATCH) DataSource dataSource) {
        return new JdbcTransactionManager(dataSource);
    }

    /** Losing what is in them loses no delivery, but quorum queues survive a restart of the broker anyway. */
    @Bean
    Declarables queues() {
        return new Declarables(
                QueueBuilder.durable(Job.QUEUE).quorum().build(),
                QueueBuilder.durable(Outcome.QUEUE).quorum().build());
    }
}
