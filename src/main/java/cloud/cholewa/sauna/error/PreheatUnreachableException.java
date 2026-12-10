package cloud.cholewa.sauna.error;

//The preheat plug did not take a command of the dashboard (HAS-595) - no answer, a refusal, a body that is no JSON: 503
//PREHEAT_UNREACHABLE (ExceptionHandlerConfig). It may still have carried a command out that timed out; the next read
//of the plug says. What the plug answered is in the log only
public final class PreheatUnreachableException extends RuntimeException {

    public PreheatUnreachableException() {
        super("The preheat plug did not take the command");
    }
}
