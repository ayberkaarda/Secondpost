package dev.secondpost.carrier;

import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Takes jobs from the broker. A job is only confirmed after the broker has its outcome, so none gets lost here. */
@Component
class Jobs {

    private static final Logger LOG = LoggerFactory.getLogger(Jobs.class);

    @Configuration(proxyBeanMethods = false)
    static class Queues {
        @Bean
        Declarables queues() {
            return new Declarables(
                    QueueBuilder.durable(Job.QUEUE).quorum().build(),
                    QueueBuilder.durable(Outcome.QUEUE).quorum().build());
        }
    }

    private final Courier courier;
    private final RabbitTemplate rabbit;
    private final JsonMapper json;
    private final ObservationRegistry observations;
    private final AtomicInteger underWay = new AtomicInteger();
    /** Most of the time a job waits for an endpoint, and that costs a virtual thread nothing. */
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    Jobs(
            Courier courier,
            RabbitTemplate rabbit,
            JsonMapper json,
            ObservationRegistry observations,
            MeterRegistry metrics) {
        this.observations = observations;
        Gauge.builder("secondpost.requests.under.way", underWay, AtomicInteger::doubleValue)
                .description("Requests that this carrier waits for")
                .register(metrics);
        this.courier = courier;
        this.rabbit = rabbit;
        this.json = json;
    }

    /** Returns at once. The job is confirmed when the future completes, and goes to somebody else if it fails. */
    @RabbitListener(queues = Job.QUEUE)
    CompletableFuture<Void> receive(Message message) {
        Job job;
        try {
            job = json.readValue(message.getBody(), Job.class);
        } catch (JacksonException e) {
            LOG.error("Dropped a job that cannot be read; its lease will end", e);
            return CompletableFuture.completedFuture(null);
        }
        if (job == null || job.delivery() == null || job.until() == null) {
            LOG.error("Dropped a job that is not complete; its lease will end");
            return CompletableFuture.completedFuture(null);
        }
        if (isOver(job)) {
            return CompletableFuture.completedFuture(null);
        }
        // The work goes on in another thread, which does not know the trace.
        Observation request = Observation.createNotStarted("secondpost.request", observations)
                .parentObservation(observations.getCurrentObservation())
                .contextualName("request to endpoint");
        underWay.incrementAndGet();
        CompletableFuture<Void> done = new CompletableFuture<>();
        threads.execute(() -> {
            // Again, because this process may have stood still since.
            if (isOver(job)) {
                done.complete(null);
                return;
            }
            try {
                request.observe(() -> {
                    Outcome outcome = courier.bring(job);
                    request.lowCardinalityKeyValue("answer", answer(outcome));
                    report(outcome, done);
                });
            } catch (RuntimeException e) {
                done.completeExceptionally(e);
            }
        });
        return done.whenComplete((_, _) -> underWay.decrementAndGet());
    }

    /** It waited too long, and somebody else may have it already. */
    private static boolean isOver(Job job) {
        boolean over = Instant.now().isAfter(job.until());
        if (over) {
            LOG.warn("Dropped a job of delivery {} whose time is over", job.delivery());
        }
        return over;
    }

    private static String answer(Outcome outcome) {
        return outcome.failure() == null
                ? outcome.status() / 100 + "xx"
                : outcome.failure().name();
    }

    private void report(Outcome outcome, CompletableFuture<Void> done) {
        CorrelationData confirmation = new CorrelationData(outcome.delivery());
        rabbit.send(
                "",
                Outcome.QUEUE,
                MessageBuilder.withBody(json.writeValueAsBytes(outcome))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .build(),
                confirmation);
        var _ = confirmation.getFuture().whenComplete((confirm, failure) -> {
            if (failure != null) {
                done.completeExceptionally(failure);
            } else if (confirm.ack()) {
                done.complete(null);
            } else {
                done.completeExceptionally(
                        new IllegalStateException("The broker did not take an outcome: " + confirm.reason()));
            }
        });
    }
}
