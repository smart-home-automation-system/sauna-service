package cloud.cholewa.sauna.error;

//The member named by a command from the dashboard is no switched-on member of the household registry (HAS-593): 400
//UNKNOWN_MEMBER (ExceptionHandlerConfig)
public final class UnknownMemberException extends RuntimeException {

    public UnknownMemberException(final String member) {
        super("No switched-on household member is named " + member);
    }
}
