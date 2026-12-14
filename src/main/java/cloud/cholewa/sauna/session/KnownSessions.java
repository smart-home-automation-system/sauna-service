package cloud.cholewa.sauna.session;

/**
 * The sessions as this pod knows them, from one read of the state of {@link SessionTracker} (HAS-606) - read apart,
 * {@link SessionTracker#isKnown()} and {@link SessionTracker#open()} may straddle a write that failed and take a state
 * not known for an idle sauna.
 *
 * @param known whether the sessions are known - false before the database was read and after a write that failed until
 *              it is read back
 * @param open  the open session; {@code null} while the sauna is idle or the sessions are not known
 */
public record KnownSessions(boolean known, SaunaSession open) {
}
