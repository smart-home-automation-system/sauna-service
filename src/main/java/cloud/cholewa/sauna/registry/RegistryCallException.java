package cloud.cholewa.sauna.registry;

//a read of the household profiles of database-service that did not end with the list asked for; never answered as such -
//it is REGISTRY_UNAVAILABLE of a command
public class RegistryCallException extends RuntimeException {

    public RegistryCallException(final String message) {
        super(message);
    }
}
