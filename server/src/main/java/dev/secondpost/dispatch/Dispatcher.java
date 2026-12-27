package dev.secondpost.dispatch;

import dev.secondpost.dispatch.DeliveryStore.Claimed;
import dev.secondpost.domain.Job;
import dev.secondpost.secrets.Vault;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.json.JsonMapper;

/** Hands deliveries that are due over to the carriers. Every instance does this; they do not get in each other's way. */
@Component
class Dispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(Dispatcher.class);

    private static final long CONFIRM_MILLIS = 5_000;
    private static final Duration PAUSE = Duration.ofSeconds(1);

    private final DeliveryStore store;
    private final RabbitTemplate rabbit;
    private final JsonMapper json;
    private final DispatchProperties properties;
    private final Vault vault;
    private final Clock clock;

    Dispatcher(
            DeliveryStore store,
            RabbitTemplate rabbit,
            JsonMapper json,
            DispatchProperties properties,
            Vault vault,
            Clock clock) {
        this.store = store;
        this.rabbit = rabbit;
        this.json = json;
        this.properties = properties;
        this.vault = vault;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${secondpost.dispatch.interval}")
    void run() {
        try {
            while (handOver() == properties.batch()) {
                // There may be more.
            }
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not look for deliveries, will try again: {}", e.getMessage());
        }
    }

    /** Hands over one batch and returns how many deliveries were in it, or 0 if the broker did not take them. */
    int handOver() {
        List<Claimed> claimed = store.claim(properties.batch(), properties.lease());
        if (claimed.isEmpty()) {
            return 0;
        }
        try {
            rabbit.invoke(channel -> {
                for (Claimed delivery : claimed) {
                    channel.send(Job.QUEUE, message(delivery));
                }
                channel.waitForConfirmsOrDie(CONFIRM_MILLIS);
                return null;
            });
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
                .map(secret -> vault.open(Base64.getMimeDecoder().decode(secret.base64()), secret.id()))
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
                delivery.until().toInstant());
        return MessageBuilder.withBody(json.writeValueAsBytes(job))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
    }
}
