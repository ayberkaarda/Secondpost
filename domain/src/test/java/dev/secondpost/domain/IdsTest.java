package dev.secondpost.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class IdsTest {

    private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");

    @Test
    void sortsByTime() {
        List<String> ids = Stream.of(-86_400_000L, -1L, 0L, 1L, 33L, 1_000_000_000_000L)
                .map(millis -> Ids.next("msg", NOW.plusMillis(millis)))
                .toList();
        assertThat(ids).isSorted();
    }

    @Test
    void isDifferentEachTime() {
        assertThat(IntStream.range(0, 10_000).mapToObj(_ -> Ids.next("msg", NOW)))
                .doesNotHaveDuplicates()
                .allMatch(id -> id.matches("msg_[0-9a-hjkmnp-tv-z]{26}"));
    }
}
