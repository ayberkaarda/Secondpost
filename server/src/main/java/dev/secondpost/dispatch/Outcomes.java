package dev.secondpost.dispatch;

import dev.secondpost.dispatch.DeliveryStore.Open;
import dev.secondpost.dispatch.HealthStore.Disabled;
import dev.secondpost.dispatch.HealthStore.Endpoint;
import dev.secondpost.dispatch.HealthStore.Known;
import dev.secondpost.domain.Health;
import dev.secondpost.domain.HealthPolicy;
import dev.secondpost.domain.Outcome;
import dev.secondpost.domain.RetrySchedule;
import dev.secondpost.health.HealthProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.NonTransientDataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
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

    /**
     * Takes what has arrived, up to a batch. One transaction for all of it: with one for each outcome, those of a healthy
     * endpoint would wait in line behind those of a broken one (docs/adr/0008).
     */
    @RabbitListener(
            queues = Outcome.QUEUE,
            containerFactory = DispatchConfiguration.OUTCOMES,
            concurrency = "${secondpost.dispatch.listeners}")
    void receive(List<Message> messages) {
        List<Outcome> outcomes = new ArrayList<>();
        for (Message message : messages) {
            try {
                Outcome outcome = json.readValue(message.getBody(), Outcome.class);
                if (outcome == null
                        || outcome.delivery() == null
                        || outcome.sentAt() == null
                        || outcome.excerpt() == null) {
                    LOG.error("Dropped an outcome that is not complete; the delivery is sent again later");
                } else {
                    outcomes.add(outcome);
                }
            } catch (JacksonException e) {
                LOG.error("Dropped an outcome that cannot be read; the delivery is sent again later", e);
            }
        }
        try {
            record(outcomes);
        } catch (NonTransientDataAccessException e) {
            recordOneByOne(outcomes, e);
        }
        // Places are free now.
        dispatcher.wake();
    }

    /** One that cannot be stored must not hold up the others forever. */
    private void recordOneByOne(List<Outcome> outcomes, NonTransientDataAccessException reason) {
        LOG.warn("Could not store {} outcomes together: {}", outcomes.size(), reason.getMessage());
        for (Outcome outcome : outcomes) {
            try {
                record(List.of(outcome));
            } catch (DataAccessResourceFailureException e) {
                throw e;
            } catch (NonTransientDataAccessException e) {
                LOG.error("Dropped an outcome of delivery {}; it is sent again later", outcome.delivery(), e);
            }
        }
    }

    /** Safe to call twice, late, and in any order. */
    private void record(List<Outcome> outcomes) {
        // Everybody locks deliveries in the same order.
        List<Outcome> sorted = outcomes.stream()
                .sorted(Comparator.comparing(Outcome::delivery).thenComparingInt(Outcome::claim))
                .toList();
        List<Runnable> counted = new ArrayList<>();
        Map<Endpoint, List<Outcome>> byEndpoint = new HashMap<>();
        transaction.executeWithoutResult(_ -> {
            for (Outcome outcome : sorted) {
                Optional<Open> found = store.lock(outcome.delivery());
                String headers = json.writeValueAsString(outcome.headers() == null ? Map.of() : outcome.headers());
                if (found.isEmpty() || !store.record(found.get(), outcome, headers)) {
                    continue;
                }
                Open delivery = found.get();
                move(delivery, outcome);
                counted.add(() -> metrics.attempt(outcome, delivery.attempts() == 0, delivery.createdAt()));
                byEndpoint
                        .computeIfAbsent(new Endpoint(delivery.tenant(), delivery.endpoint()), _ -> new ArrayList<>())
                        .add(outcome);
            }
        });
        counted.forEach(Runnable::run);
        byEndpoint.forEach((endpoint, news) -> {
            try {
                transaction.executeWithoutResult(_ -> judge(endpoint, news));
            } catch (DataAccessException | CannotCreateTransactionException e) {
                // The outcomes are safe, and the next ones say how the endpoint is doing.
                LOG.warn("Could not store the health of endpoint {}: {}", endpoint.id(), e.getMessage());
            }
        });
    }

    private void move(Open delivery, Outcome outcome) {
        boolean replay = delivery.isReplay(outcome.claim());
        store.count(outcome.delivery(), replay);
        if (delivery.isOpen() && delivery.isBeforeReplay(outcome.claim())) {
            // Somebody has asked for another one since, and gets it.
            return;
        }
        Optional<Duration> wait = replay
                ? Optional.empty()
                : retries.after(
                        delivery.tries() + 1, ThreadLocalRandom.current().nextDouble());
        if (outcome.succeeded()) {
            // Also if it is late: the endpoint has the message, so nobody has to send it again.
            if (!delivery.state().equals("DELIVERED")) {
                store.finish(outcome.delivery(), "DELIVERED");
            }
        } else if (delivery.isOpen() && wait.isEmpty()) {
            // Also if it is late. Otherwise one whose outcomes are always late would be sent forever.
            store.finish(outcome.delivery(), "FAILED");
        } else if (delivery.state().equals("SENDING") && delivery.claim() == outcome.claim()) {
            wait.ifPresent(time -> store.retry(outcome.delivery(), time));
        }
    }

    /** Every attempt says something about the endpoint, also a replay and one that is late. */
    private void judge(Endpoint endpoint, List<Outcome> outcomes) {
        Instant now = clock.instant();
        Known known = healths.lock(endpoint);
        // A failure from before the last success says nothing any more, even if it arrives now.
        List<Outcome> inOrder = outcomes.stream()
                .filter(outcome -> outcome.succeeded()
                        || known.lastSuccess() == null
                        || end(outcome).isAfter(known.lastSuccess()))
                .sorted(Comparator.comparing(Outcomes::end))
                .toList();
        if (inOrder.isEmpty()) {
            return;
        }
        Health health = known.health();
        for (Outcome outcome : inOrder) {
            health = health.after(outcome, now, policy);
        }
        healths.save(endpoint, health, inOrder);
    }

    private static Instant end(Outcome outcome) {
        return outcome.sentAt().plusMillis(outcome.millis());
    }

    /** Not where the outcomes are recorded: a change of the endpoint may be going on, and this can wait for it. */
    @Scheduled(fixedDelayString = "${secondpost.dispatch.sweep}")
    void disable() {
        try {
            transaction.executeWithoutResult(_ -> {
                for (Disabled one : healths.disable(policy.disableAfter())) {
                    Endpoint endpoint = one.endpoint();
                    LOG.info("Disabled endpoint {}, which has failed since {}", endpoint.id(), one.failingSince());
                    notices.disabled(endpoint.tenant(), endpoint.id(), one.failingSince());
                }
            });
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not disable endpoints, will try again: {}", e.getMessage());
        }
    }
}
