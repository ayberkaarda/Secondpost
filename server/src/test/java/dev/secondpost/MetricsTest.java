package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.secondpost.Api.Client;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@IntegrationTest
@TestPropertySource(properties = {"secondpost.dispatch.count=100ms", "secondpost.dispatch.retries.waits=1h"})
class MetricsTest {

    @Autowired
    Api api;

    @Autowired
    FakeCarrier carrier;

    @Autowired
    MeterRegistry metrics;

    private double waiting(String state) {
        return metrics.get("secondpost.waiting").tag("state", state).gauge().value();
    }

    @Test
    void countsWhatWaitsAndHowLongItWaited() {
        Client client = api.tenant();
        String url = "https://" + UUID.randomUUID() + ".example.com/in";
        client.endpoint("order.paid", url);
        carrier.answer(url, job -> FakeCarrier.status(job, 503));
        double errors = metrics.get("secondpost.attempts")
                .tag("answer", "5xx")
                .counter()
                .count();
        double before = waiting("RETRYING");
        client.message("order.paid");
        await().until(() -> waiting("RETRYING") == before + 1);
        assertThat(metrics.get("secondpost.attempts")
                        .tag("answer", "5xx")
                        .counter()
                        .count())
                .isEqualTo(errors + 1);
        assertThat(metrics.get("secondpost.delivery.wait").timer().count()).isPositive();
        assertThat(metrics.get("secondpost.endpoints")
                        .tag("state", "FAILING")
                        .gauge()
                        .value())
                .isPositive();
    }
}
