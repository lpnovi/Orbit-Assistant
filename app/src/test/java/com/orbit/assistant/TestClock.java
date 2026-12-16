package com.orbit.assistant;

/**
 * Lets a test express "this happened after that" in the clock's terms.
 *
 * <p>Orbit stamps chats and Vault items with {@link System#currentTimeMillis()}. On a phone, two
 * saves are two separate user actions and can never share a millisecond. A test that performs
 * them back to back can: on a fast machine several real saves fit inside one millisecond, and
 * the stores then order those ties by their documented, stable tie-break (the item id for the
 * Vault, save order for chats), not by which call came first. A test asserting newest/oldest
 * order through the real save paths has to say that time passed between the saves, exactly as
 * it would for a person.
 *
 * <p>Tests that only need fixed timestamps should keep writing exact rows instead (see
 * {@code OrbitVaultStoreTest.write}); this is for tests that must go through the real save code.
 */
final class TestClock {

    private TestClock() {
    }

    /**
     * Returns once {@link System#currentTimeMillis()} has moved past the millisecond in which it
     * was called. Uses real sleeping, and fails rather than hanging if the clock never moves.
     */
    static void nextMillisecond() {
        long start = System.currentTimeMillis();
        for (int i = 0; i < 1000 && System.currentTimeMillis() == start; i++) {
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting for the clock", e);
            }
        }
        if (System.currentTimeMillis() == start) {
            throw new AssertionError("System.currentTimeMillis() did not advance for a second");
        }
    }
}
