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
    INVALID_RANGE("Invalid range");

    private final String description;
}
