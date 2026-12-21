package com.eza.spicyex.lyrics.ai;

/**
 * Where paid records are kept, as the run loop sees it.
 *
 * <p>An interface rather than a direct call into the durable store, for the same reason the desktop
 * fork injects its cache: the run loop is the part worth testing exhaustively — resume, partial
 * persistence, accounting across attempts — and none of that should require a device, a
 * {@code Context}, or {@code SharedPreferences}. The Android implementation and the in-memory test
 * double answer the same three questions.
 */
public interface AiRecordStore {

    /** Result of claiming enough durable space before one provider dispatch. */
    abstract class Reservation {
        public static final Denied FULL = new Denied(AiFailureReason.STORAGE_FULL);
        public static final Denied UNAVAILABLE = new Denied(AiFailureReason.STORAGE_UNAVAILABLE);

        private Reservation() {}

        public static final class Claim extends Reservation {
            final String token;
            final String entryKey;

            public Claim(String token, String entryKey) {
                this.token = java.util.Objects.requireNonNull(token);
                this.entryKey = java.util.Objects.requireNonNull(entryKey);
            }
        }

        public static final class Denied extends Reservation {
            final AiFailureReason reason;

            private Denied(AiFailureReason reason) {
                this.reason = reason;
            }
        }
    }

    /** @return the stored record for this exact question, or null when there is none to trust */
    AiPaidRecord read(AiRunConfig config);

    /** Complete compatible output, independent of a newly rebuilt Google draft. */
    default AiPaidRecord readReplay(AiRunConfig config, AiReplayIdentity replay) { return null; }

    /**
     * Stateless replay lookup for older harness epochs. Must not taint the run's failure flag or
     * deletion fence when a historical replay entry is unreadable.
     */
    default AiPaidRecord readLegacyReplay(AiRunConfig legacyConfig, AiReplayIdentity replay) {
        return readReplay(legacyConfig, replay);
    }

    /**
     * Reads output produced under an older harness epoch, using its own recomputed identity.
     *
     * <p>This is a stateless read. It must not pin the run's deletion fence or a failure flag,
     * because the current-epoch run still needs those for its reservation.
     *
     * @return the stored record for {@code legacyConfig}, or null when there is none to trust
     */
    default AiPaidRecord readLegacy(AiRunConfig legacyConfig) { return null; }

    /** Records a source-to-paid-output association without copying or purchasing output. */
    default void bind(AiPaidRecord record, AiSourceBinding source, AiReplayIdentity replay) { }

    /** Reserves the maximum encoded record size before the next provider call. */
    Reservation reserve(AiRunConfig config, long maxRecordBytes);

    /**
     * Stores {@code record}, overwriting any earlier state for the same question.
     *
     * @return true when the write is durable. False means the result is still valid and still
     *         displayable, but the owner must not be told it was saved — they will be asked to pay
     *         for it again next time.
     */
    boolean commit(AiRunConfig config, AiPaidRecord record);

    /** Releases this run's capacity claim on every terminal path. */
    void release(AiRunConfig config);

    /** Forgets this question's record. Only ever an explicit owner action. */
    void forget(AiRunConfig config);
}
