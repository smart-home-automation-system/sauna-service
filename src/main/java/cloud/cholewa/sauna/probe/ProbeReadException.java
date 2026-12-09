package cloud.cholewa.sauna.probe;

//The probe of the cabin answered, but with no reading to take (HAS-592): no temperature of its add-on - the DS18B20
//came loose - or one outside what a DS18B20 measures. A failed read like a device that does not answer: the last
//reading holds. Never leaves the service, so it needs no stack trace
final class ProbeReadException extends RuntimeException {

    ProbeReadException(final String reason) {
        super(reason, null, false, false);
    }
}
