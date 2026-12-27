package dev.secondpost.dispatch;

import dev.secondpost.dispatch.DeliveryStore.Open;
import dev.secondpost.domain.Health;
import dev.secondpost.domain.HealthPolicy;
import dev.secondpost.domain.Outcome;
import dev.secondpost.domain.RetrySchedule;
import dev.secondpost.health.HealthProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Writes down what the carriers found out. The broker keeps an outcome until this has committed. */
@Component
class Outcomes {

    private static final Logger LOG = LoggerFactory.getLogger(Outcomes.class);

    private final DeliveryStore store;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final RetrySchedule retries;
    private final HealthStore healths;
    private final HealthPolicy policy;
    private final Notices notices;
    private final Dispatcher dispatcher;
    private final Clock clock;
    private final DispatchMetrics metrics;

    Outcomes(
            DeliveryStore store,
            @Qualifier(DispatchConfiguration.DISPATCH) PlatformTransactionManager transactions,
            JsonMapper json,
            DispatchProperties properties,
            HealthStore healths,
            HealthProperties health,
            Notices notices,
            Dispatcher dispatcher,
            Clock clock,
            DispatchMetrics metrics) {
        this.metrics = metrics;
        this.healths = healths;
        this.policy = health.policy();
        this.notices = notices;
        this.dispatcher = dispatcher;
        this.clock = clock;
        this.store = store;
        this.retries = properties.retries();
        this.transaction = new TransactionTemplate(transactions);
        // While one of the two programs is newer, it may say more than the other knows.
        this.json = json.rebuild()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }

    @RabbitListener(queues = Outcome.QUEUE, concurrency = "${secondpost.dispatch.listeners}")
    void receive(Message message) {
        Outcome outcome;
        try {
            outcome = json.readValue(message.getBody(), Outcome.class);
        } catch (JacksonException e) {
            LOG.error("Dropped an outcome that cannot be read; the delivery is sent again later", e);
            throw new AmqpRejectAndDontRequeueException(e);
        }
        record(outcome);
    }

    /** Safe to call twice, late, and in any order. */
    void record(Outcome outcome) {
        transaction.executeWithoutResult(_ -> {
            Optional<Open> found = store.lock(outcome.delivery());
            String headers = json.writeValueAsString(outcome.headers() == null ? Map.of() : outcome.headers());
            if (found.isEmpty() || !store.record(found.get(), outcome, headers)) {
                return;
            }
            Open delivery = found.get();
            boolean replay = delivery.isReplay(outcome.claim());
            metrics.attempt(outcome, delivery.attempts() == 0, delivery.createdAt());
            store.count(outcome.delivery(), replay);
            if (outcome.succeeded()) {
                // Also if it is late: the endpoint has the message, so nobody has to send it again.
                if (!delivery.state().equals("DELIVERED")) {
                    store.finish(outcome.delivery(), "DELIVERED");
                }
            } else if (delivery.state().equals("SENDING") && delivery.claim() == outcome.claim()) {
                Optional<Duration> wait = replay
                        ? Optional.empty()
                        : retries.after(
                                delivery.tries() + 1,
                                ThreadLocalRandom.current().nextDouble());
                wait.ifPresentOrElse(
                        time -> store.retry(outcome.delivery(), time),
                        () -> store.finish(outcome.delivery(), "FAILED"));
            }
            judge(delivery, outcome);
        });
        // A place is free now.
        dispatcher.wake();
    }

    /** Every attempt says something about the endpoint, also a replay and one that is late. */
    private void judge(Open delivery, Outcome outcome) {
        long tenant = delivery.tenant();
        String endpoint = delivery.endpoint();
        if (outcome.succeeded() && healths.isKnownToBeGood(tenant, endpoint)) {
            return;
        }
        Instant now = clock.instant();
        Health health = healths.lock(tenant, endpoint).after(outcome, now, policy);
        healths.save(tenant, endpoint, health, outcome);
        if (health.isHopeless(now, policy) && healths.disable(tenant, endpoint)) {
            LOG.info("Disabled endpoint {}, which has failed since {}", endpoint, health.failingSince());
            notices.disabled(tenant, endpoint, health.failingSince());
        }
    }
}
