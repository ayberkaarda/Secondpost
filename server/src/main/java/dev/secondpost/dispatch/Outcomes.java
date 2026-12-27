package dev.secondpost.dispatch;

import dev.secondpost.dispatch.DeliveryStore.Open;
import dev.secondpost.domain.Outcome;
import dev.secondpost.domain.RetrySchedule;
import java.time.Duration;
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

    Outcomes(
            DeliveryStore store,
            @Qualifier(DispatchConfiguration.DISPATCH) PlatformTransactionManager transactions,
            JsonMapper json,
            DispatchProperties properties) {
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
            if (found.isEmpty() || !store.record(found.get(), outcome)) {
                return;
            }
            Open delivery = found.get();
            boolean replay = delivery.isReplay(outcome.claim());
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
        });
    }
}
