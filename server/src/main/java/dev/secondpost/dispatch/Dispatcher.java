package dev.secondpost.dispatch;

import dev.secondpost.dispatch.DeliveryStore.Claimed;
import dev.secondpost.domain.Job;
import dev.secondpost.secrets.Vault;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageBuilderSupport;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Hands deliveries that are due over to the carriers. Every instance does this; they do not get in each other's way. */
@Component
class Dispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(Dispatcher.class);

    private static final int SWEEP = 1_000;
    private static final long CONFIRM_MILLIS = 5_000;
    private static final Duration PAUSE = Duration.ofSeconds(1);
    private static final Duration UNSIGNED_PAUSE = Duration.ofMinutes(1);

    private final DeliveryStore store;
    private final RabbitTemplate rabbit;
    private final JsonMapper json;
    private final DispatchProperties properties;
    private final Vault vault;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TaskScheduler jobs;
    private final Timer handover;
    private final Counter handedOver;
    private final AtomicBoolean awake = new AtomicBoolean();
    private final ReentrantLock running = new ReentrantLock();

    Dispatcher(
            DeliveryStore store,
            RabbitTemplate rabbit,
            JsonMapper json,
            DispatchProperties properties,
            Vault vault,
            Clock clock,
            @Qualifier(DispatchConfiguration.DISPATCH) PlatformTransactionManager transactions,
            TaskScheduler jobs,
            MeterRegistry metrics) {
        this.handover = Timer.builder("secondpost.handover")
                .description("Until the broker has stored a batch")
                .register(metrics);
        this.handedOver = Counter.builder("secondpost.handed.over")
                .description("Jobs that the broker has")
                .register(metrics);
        this.transaction = new TransactionTemplate(transactions);
        this.jobs = jobs;
        this.store = store;
        this.rabbit = rabbit;
        this.json = json;
        this.properties = properties;
        this.vault = vault;
        this.clock = clock;
    }

    /** Looks again soon, because an outcome has made room. Many of these at once are one. */
    void wake() {
        if (awake.compareAndSet(false, true)) {
            var _ = jobs.schedule(this::run, clock.instant());
        }
    }

    @Scheduled(fixedDelayString = "${secondpost.dispatch.interval}")
    void run() {
        running.lock();
        try {
            awake.set(false);
            while (handOver() == properties.batch()) {
                // There may be more.
            }
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not look for deliveries, will try again: {}", e.getMessage());
        } finally {
            running.unlock();
        }
    }

    /** Deliveries to endpoints that were deleted or disabled end here, some at a time. */
    @Scheduled(fixedDelayString = "${secondpost.dispatch.sweep}")
    void sweep() {
        try {
            while (store.sweep(SWEEP) == SWEEP) {
                // There may be more.
            }
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not end deliveries, will try again: {}", e.getMessage());
        }
    }

    /** Hands over one batch and returns how many deliveries were in it, or 0 if the broker did not take them. */
    int handOver() {
        List<Claimed> claimed = transaction.execute(_ -> store.takeTurn()
                ? store.claim(properties.batch(), properties.perEndpoint(), properties.perTenant(), properties.lease())
                : List.of());
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        List<Message> messages = new ArrayList<>();
        for (Claimed delivery : claimed) {
            try {
                messages.add(message(delivery));
            } catch (IllegalStateException e) {
                // Only the deliveries of this endpoint wait for somebody to repair it.
                LOG.error("Delivery {} cannot be signed, will try again", delivery.id(), e);
                store.release(delivery, UNSIGNED_PAUSE);
            }
        }
        Timer.Sample time = Timer.start();
        try {
            rabbit.invoke(channel -> {
                for (Message message : messages) {
                    channel.send(Job.QUEUE, message);
                }
                channel.waitForConfirmsOrDie(CONFIRM_MILLIS);
                return null;
            });
            time.stop(handover);
            handedOver.increment(messages.size());
            return claimed.size();
        } catch (AmqpException e) {
            LOG.warn("The broker did not take {} deliveries, will try again: {}", claimed.size(), e.getMessage());
            // Some may have arrived. Then they are sent twice, which is allowed.
            claimed.forEach(delivery -> store.release(delivery, PAUSE));
            return 0;
        }
    }

    private Message message(Claimed delivery) {
        long timestamp = clock.instant().getEpochSecond();
        String signatures = delivery.secrets().stream()
                .map(secret -> vault.open(Base64.getMimeDecoder().decode(secret.base64()), secret.place()))
                .map(secret -> secret.sign(delivery.message(), timestamp, delivery.body()))
                .collect(Collectors.joining(" "));
        Job job = new Job(
                delivery.id(),
                delivery.claim(),
                delivery.url(),
                Map.of(
                        "Webhook-Id", delivery.message(),
                        "Webhook-Timestamp", Long.toString(timestamp),
                        "Webhook-Signature", signatures),
                delivery.body(),
                delivery.until().toInstant().minus(properties.request()));
        MessageBuilderSupport<Message> message = MessageBuilder.withBody(json.writeValueAsBytes(job))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        if (delivery.trace() != null) {
            message.setHeader("traceparent", delivery.trace());
        }
        return message.build();
    }
}
