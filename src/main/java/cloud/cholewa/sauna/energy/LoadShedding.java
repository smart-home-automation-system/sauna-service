package cloud.cholewa.sauna.energy;

/**
 * The load shedding of the house as energy-service says it (HAS-596, {@code shedding.active} of
 * {@code GET /home/energy/status}, energy-service >= 0.25.0): true while the house sheds its loads during an outage of
 * the grid. {@code null} while it is not known - energy-service did not answer, left the object out (before its first
 * read after a start) or is older - never read as off nor as on.
 *
 * @param active whether the house sheds its loads now; {@code null} while not known
 */
public record LoadShedding(Boolean active) {

    public static LoadShedding unknown() {
        return new LoadShedding(null);
    }

    //only a load shedding known to be off lets the automation switch the heater on
    public boolean knownOff() {
        return Boolean.FALSE.equals(active);
    }

    public boolean on() {
        return Boolean.TRUE.equals(active);
    }
}
