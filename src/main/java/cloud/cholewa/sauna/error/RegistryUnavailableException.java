package cloud.cholewa.sauna.error;

//The household profiles of database-service could not be read, so the member of a command cannot be checked (HAS-593):
//503 REGISTRY_UNAVAILABLE (ExceptionHandlerConfig); what database-service said is in the log only
public final class RegistryUnavailableException extends RuntimeException {

    public RegistryUnavailableException() {
        super("The household profiles could not be read");
    }
}
