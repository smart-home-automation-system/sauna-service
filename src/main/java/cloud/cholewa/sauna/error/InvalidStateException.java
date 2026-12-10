package cloud.cholewa.sauna.error;

//A command of the preheat with a state other than on or off (HAS-595): 400 INVALID_STATE (ExceptionHandlerConfig)
public final class InvalidStateException extends RuntimeException {

    public InvalidStateException() {
        super("The state must be on or off");
    }
}
