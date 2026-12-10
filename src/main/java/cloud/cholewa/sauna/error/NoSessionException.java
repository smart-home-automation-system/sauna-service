package cloud.cholewa.sauna.error;

//An end of the session asked for while no session is open (HAS-593): 409 NO_SESSION (ExceptionHandlerConfig)
public final class NoSessionException extends RuntimeException {

    public NoSessionException() {
        super("No session of the sauna is open");
    }
}
