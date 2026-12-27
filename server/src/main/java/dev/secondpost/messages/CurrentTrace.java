package dev.secondpost.messages;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The trace of this request, to be continued later by somebody else. */
@Component
class CurrentTrace {

    private static final String HEADER = "traceparent";

    private final ObjectProvider<Tracer> tracer;
    private final ObjectProvider<Propagator> propagator;

    CurrentTrace(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The value of the header {@code traceparent}, or null if nobody traces. */
    @Nullable
    String parent() {
        Tracer traces = tracer.getIfAvailable();
        Propagator format = propagator.getIfAvailable();
        Span span = traces == null ? null : traces.currentSpan();
        if (span == null || format == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        format.inject(span.context(), headers, (all, name, value) -> all.put(name, value));
        return headers.get(HEADER);
    }
}
