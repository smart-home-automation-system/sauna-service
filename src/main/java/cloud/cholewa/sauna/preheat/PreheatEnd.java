package cloud.cholewa.sauna.preheat;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

//How a preheat ended (HAS-595): switched off by hand, the end of a preheat by hand with no session after
//sauna.preheat.without-session, or the end of its session (HAS-596). The value is the column ended_by of sauna_preheat
@Getter
@RequiredArgsConstructor
public enum PreheatEnd {

    MANUAL("manual"),
    TIMEOUT("timeout"),
    SESSION("session");

    private final String value;
}
