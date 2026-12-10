package cloud.cholewa.sauna.error;

//A read of the history of the cabin (HAS-592) over a range the API refuses: from not before to, a bound outside the
//years 2000 to 9999, or more than 31 days. Answered 400 INVALID_RANGE by a DomainExceptionProcessor of cholewa-commons
//(ExceptionHandlerConfig); the message - built from the rules alone - is answered as details
public final class InvalidRangeException extends RuntimeException {

    public InvalidRangeException(final String reason) {
        super(reason);
    }
}
