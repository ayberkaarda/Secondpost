package dev.secondpost.secrets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import dev.secondpost.domain.SigningSecret;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

class VaultTest {

    private static final String OLD = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String NEW = "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";

    private static Vault vault(String... keys) {
        return new Vault(new VaultProperties(List.of(keys)));
    }

    @Test
    void opensWhatItSealed() {
        SigningSecret secret = SigningSecret.random();
        byte[] sealed = vault(OLD).seal(secret, "sec_1");
        assertThat(vault(OLD).open(sealed, "sec_1")).isEqualTo(secret);
        assertThat(vault(OLD).seal(secret, "sec_1")).isNotEqualTo(sealed);
        // After a change of the key.
        assertThat(vault(NEW, OLD).open(sealed, "sec_1")).isEqualTo(secret);
        assertThat(vault(NEW).open(vault(NEW, OLD).seal(secret, "sec_1"), "sec_1"))
                .isEqualTo(secret);
    }

    @Test
    void refusesWhatSomebodyMovedOrChanged() {
        byte[] sealed = vault(OLD).seal(SigningSecret.random(), "sec_1");
        assertThatIllegalStateException().isThrownBy(() -> vault(OLD).open(sealed, "sec_2"));
        assertThatIllegalStateException().isThrownBy(() -> vault(NEW).open(sealed, "sec_1"));
        byte[] changed = Arrays.copyOf(sealed, sealed.length);
        changed[changed.length - 1] ^= 1;
        assertThatIllegalStateException().isThrownBy(() -> vault(OLD).open(changed, "sec_1"));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void warnsOfTheKeyThatEverybodyKnows(CapturedOutput output) throws IOException {
        vault(OLD);
        assertThat(output).doesNotContain("the key of the demo");
        vault(NEW, Vault.DEMO_KEY);
        assertThat(output).contains("the key of the demo");
        assertThat(Files.readString(Path.of("..", "docker-compose.yml"))).contains(Vault.DEMO_KEY);
    }

    @Test
    void doesNotStartWithoutAGoodKey() {
        assertThatIllegalStateException().isThrownBy(() -> vault());
        assertThatIllegalStateException().isThrownBy(() -> vault(""));
        assertThatIllegalStateException().isThrownBy(() -> vault("c2hvcnQ="));
        assertThatIllegalStateException().isThrownBy(() -> vault("not base64!"));
    }
}
