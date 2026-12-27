package dev.secondpost.tenants;

import static org.assertj.core.api.Assertions.assertThat;

import dev.secondpost.tenants.KeyController.CreatedKey;
import org.junit.jupiter.api.Test;

/** Spring writes answers to its log at level DEBUG. */
class CreatedKeyTest {

    @Test
    void theTextOfTheAnswerHasNoSecret() {
        assertThat(new CreatedKey("key_1", "shop", Role.ADMIN, "sp_abc").toString())
                .isEqualTo("key_1");
    }
}
