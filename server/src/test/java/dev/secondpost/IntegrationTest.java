package dev.secondpost;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** Runs against the real application and a real PostgreSQL, connected as the restricted runtime role. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        properties = {
            "spring.data.redis.url=${test.redis}",
            "secondpost.dispatch.retries.waits=150ms,150ms",
            "secondpost.limits.messages.per-second=100000",
            "secondpost.limits.messages.burst=100000",
            "secondpost.limits.other.per-second=100000",
            "secondpost.limits.other.burst=100000"
        })
@AutoConfigureMockMvc
@Import({Infrastructure.class, Api.class, FakeCarrier.class})
public @interface IntegrationTest {}
