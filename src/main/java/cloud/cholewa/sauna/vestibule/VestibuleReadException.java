package cloud.cholewa.sauna.vestibule;

//The gateway of the vestibule thermometer answered, but with no reading to take (HAS-603): it holds no temperature of
//the sensor - never added there, or not heard since the gateway started - or one outside the range the service takes.
//A failed read like a gateway that does not answer: the last reading holds. Never leaves the service, so it needs no
//stack trace
final class VestibuleReadException extends RuntimeException {

    VestibuleReadException(final String reason) {
        super(reason, null, false, false);
    }
}
