package dev.secondpost;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import dev.secondpost.domain.Outcome.Failure;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.context.TestComponent;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Takes the jobs from the real broker and answers what a test wants, by the address of the endpoint. */
@TestComponent
public class FakeCarrier {

    private final RabbitTemplate rabbit;
    private final JsonMapper json;
    private final Map<String, List<Job>> jobs = new ConcurrentHashMap<>();
    private final List<String> order = new CopyOnWriteArrayList<>();
    private final Map<String, Function<Job, Outcome>> answers = new ConcurrentHashMap<>();

    FakeCarrier(RabbitTemplate rabbit, JsonMapper json) {
        this.rabbit = rabbit;
        this.json = json;
    }

    @RabbitListener(queues = Job.QUEUE)
    void receive(Message message) {
        Job job = json.readValue(message.getBody(), Job.class);
        order.add(job.url());
        jobs.computeIfAbsent(job.url(), _ -> new CopyOnWriteArrayList<>()).add(job);
        Outcome outcome =
                answers.getOrDefault(job.url(), one -> status(one, 200)).apply(job);
        if (outcome != null) {
            report(outcome);
        }
    }

    public void report(Outcome outcome) {
        ObjectNode text = json.valueToTree(outcome);
        text.put("newer", "A carrier may be a version ahead");
        rabbit.send(
                Outcome.QUEUE,
                MessageBuilder.withBody(json.writeValueAsBytes(text)).build());
    }

    /** Sends something that is no outcome. */
    public void reportText(String text) {
        rabbit.send(Outcome.QUEUE, MessageBuilder.withBody(text.getBytes(UTF_8)).build());
    }

    /** @param answer the outcome, or null as if the carrier had died */
    public void answer(String url, Function<Job, Outcome> answer) {
        answers.put(url, answer);
    }

    public static Outcome status(Job job, int status) {
        return new Outcome(
                job.delivery(), job.claim(), Instant.now(), 12, status, null, "answer " + status, 10, job.headers());
    }

    public static Outcome silence(Job job) {
        return new Outcome(
                job.delivery(), job.claim(), Instant.now(), 15_000, 0, Failure.TIMEOUT, "", 0, job.headers());
    }

    /** The addresses of all jobs as they came. */
    public List<String> order() {
        return order;
    }

    public List<Job> jobs(String url) {
        return jobs.getOrDefault(url, List.of());
    }
}
