package cloud.cholewa.sauna.error;

import cloud.cholewa.commons.error.model.ErrorId;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

//the names of the causes are the codes of the answers - wire contract once the dashboard words them (HAS-599)
class SaunaErrorTest {

    @Test
    void should_keep_the_codes_the_dashboard_reads() {
        assertThat(SaunaError.values()).extracting(ErrorId::codeOf).containsExactly("INVALID_RANGE", "NO_SESSION",
            "UNKNOWN_MEMBER", "REGISTRY_UNAVAILABLE", "PREHEAT_UNREACHABLE", "INVALID_STATE", "INVALID_AUTOMATION");
    }
}
