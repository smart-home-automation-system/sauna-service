package cloud.cholewa.sauna.preheat;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;

//Why a preheat runs (HAS-595): switched on by hand from the dashboard, or with a session (HAS-596). The value is the
//column reason of sauna_preheat and the reason of GET /home/sauna
@Getter
@RequiredArgsConstructor
public enum PreheatReason {

    MANUAL("manual"),
    SESSION("session");

    private final String value;

    static PreheatReason of(final String value) {
        return Arrays.stream(values())
            .filter(reason -> reason.value.equals(value))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Unknown preheat reason " + value));
    }
}
