package cloud.cholewa.sauna.session;

/**
 * The sessions as this pod knows them, from one read of the state of {@link SessionTracker} (HAS-606) - read apart,
 * {@link SessionTracker#isKnown()} and {@link SessionTracker#open()} may straddle a write that failed and take a state
 * not known for an idle sauna.
 *
 * @param known whether the sessions are known - false before the database was read and after a write that failed until
 *              it is read back
 * @param open  the open session; {@code null} while the sauna is idle or the sessions are not known
 * @param ended the last session ended other than by cooling, while the cabin has not fallen below
 *              sauna.session.rearm-below - a rise reopens it; {@code null} otherwise. The lights read how it ended: an
 *              end by the door switches nothing off (owner, 2026-12-14)
 */
public record KnownSessions(boolean known, SaunaSession open, SaunaSession ended) {

    public KnownSessions(final boolean known, final SaunaSession open) {
        this(known, open, null);
    }
}
