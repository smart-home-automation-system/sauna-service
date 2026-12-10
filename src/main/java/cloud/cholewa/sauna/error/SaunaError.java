package cloud.cholewa.sauna.error;

import cloud.cholewa.commons.error.model.ErrorId;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

//The causes the API of the sauna refuses a request for. Their names are the codes of the answer (ErrorId.codeOf) - wire
//contract for the dashboard (HAS-599); pinned by SaunaErrorTest
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public enum SaunaError implements ErrorId {

    //HAS-592: the history of the cabin over a range it does not answer
    INVALID_RANGE("Invalid range"),

    //HAS-593: an end of the session asked for while none is open
    NO_SESSION("No session"),

    //HAS-593: the member who pressed the button is no switched-on member of the household registry
    UNKNOWN_MEMBER("Unknown household member"),

    //HAS-593: the household profiles could not be read, so the member cannot be checked
    REGISTRY_UNAVAILABLE("Registry unavailable"),

    //HAS-595: the preheat plug did not take a command of the dashboard
    PREHEAT_UNREACHABLE("Preheat plug unreachable"),

    //HAS-595: a command of the preheat with a state other than on or off
    INVALID_STATE("Invalid state"),

    //HAS-596: the switch of the automation of the preheat set without its value
    INVALID_AUTOMATION("Invalid automation");

    private final String description;
}
