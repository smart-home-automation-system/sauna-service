package cloud.cholewa.sauna.session;

/**
 * What one reading, or one end from outside, did to the sessions (HAS-593).
 *
 * @param next    what the rules know after it
 * @param changed the session to store - started, reopened, a new peak, ready or ended; {@code null} when no row changed
 */
record Step(Tracking next, SaunaSession changed) {

    static Step unchanged(final Tracking next) {
        return new Step(next, null);
    }
}
