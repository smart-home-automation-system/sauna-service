package cloud.cholewa.sauna.error;

//The switch of the automation of the preheat set without its value (HAS-596): 400 INVALID_AUTOMATION
//(ExceptionHandlerConfig)
public final class InvalidAutomationException extends RuntimeException {

    public InvalidAutomationException() {
        super("The body must carry enabled, true or false");
    }
}
