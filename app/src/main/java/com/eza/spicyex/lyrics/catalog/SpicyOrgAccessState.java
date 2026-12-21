package com.eza.spicyex.lyrics.catalog;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.concurrent.CopyOnWriteArraySet;

/** A confirmed access loss blocks cached lyrics until the server confirms restored access. */
public final class SpicyOrgAccessState {
    private static final String STATE = "SpotifyPlusSpicyOrgAccessState";
    private static final CopyOnWriteArraySet<Runnable> listeners = new CopyOnWriteArraySet<>();

    private SpicyOrgAccessState() { }

    public static final class RequestTicket {
        public final long keyEpoch;
        private final long revision;
        private final boolean recovery;

        private RequestTicket(long keyEpoch, long revision, boolean recovery) {
            this.keyEpoch = keyEpoch;
            this.revision = revision;
            this.recovery = recovery;
        }
    }

    /** Atomic view of org key epoch, termination, and access revision. */
    public static final class Snapshot {
        public final long keyEpoch;
        public final boolean terminated;
        public final long revision;
        public final boolean canAcquire;

        Snapshot(long keyEpoch, boolean terminated, long revision, boolean canAcquire) {
            this.keyEpoch = keyEpoch;
            this.terminated = terminated;
            this.revision = revision;
            this.canAcquire = canAcquire;
        }
    }

    /** Result of validating an org response under {@code SpicyOrgKeyStore.class}. */
    public static final class Acceptance {
        static final Acceptance REJECTED = new Acceptance(false, 0L, 0L);

        public final boolean accepted;
        public final long keyEpoch;
        public final long revision;

        Acceptance(boolean accepted, long keyEpoch, long revision) {
            this.accepted = accepted;
            this.keyEpoch = keyEpoch;
            this.revision = revision;
        }
    }

    public static Snapshot snapshot(Context context) {
        synchronized (SpicyOrgKeyStore.class) {
            if (context == null) return new Snapshot(0L, false, 0L, false);
            SharedPreferences state = state(context);
            long epoch = SpicyOrgKeyStore.epoch(context);
            boolean terminated = state.getBoolean("terminated", false);
            long revision = state.getLong("revision", 0L);
            boolean canAcquire = !(terminated && state.getLong("terminated_epoch", -1L) == epoch);
            return new Snapshot(epoch, terminated, revision, canAcquire);
        }
    }

    /** True while {@code keyEpoch} and {@code revision} remain active and non-terminated. */
    public static boolean matchesActiveAccess(Context context, long keyEpoch, long revision) {
        synchronized (SpicyOrgKeyStore.class) {
            if (context == null) return false;
            SharedPreferences state = state(context);
            return SpicyOrgKeyStore.epoch(context) == keyEpoch
                    && state.getLong("revision", 0L) == revision
                    && !state.getBoolean("terminated", false);
        }
    }

    public static boolean isTerminated(Context context) {
        synchronized (SpicyOrgKeyStore.class) {
            return context != null && state(context).getBoolean("terminated", false);
        }
    }

    public static long revision(Context context) {
        synchronized (SpicyOrgKeyStore.class) {
            return context == null ? 0L : state(context).getLong("revision", 0L);
        }
    }

    public static boolean canAcquire(Context context) {
        return beginRequest(context, false) != null;
    }

    /** A new key can be checked, but rotation alone cannot restore cached lyric display. */
    public static RequestTicket beginRequest(Context context, boolean explicitRecovery) {
        synchronized (SpicyOrgKeyStore.class) {
            if (context == null) return null;
            SharedPreferences state = state(context);
            long epoch = SpicyOrgKeyStore.epoch(context);
            if (state.getBoolean("terminated", false)
                    && state.getLong("terminated_epoch", -1L) == epoch && !explicitRecovery) {
                return null;
            }
            return new RequestTicket(epoch, state.getLong("revision", 0L), explicitRecovery);
        }
    }

    public static boolean terminate(Context context, RequestTicket ticket, String stableCode) {
        if (!SpicyOrgProtocol.terminatesAccess(stableCode)) return false;
        synchronized (SpicyOrgKeyStore.class) {
            if (!current(context, ticket)) return false;
            state(context).edit().putBoolean("terminated", true)
                    .putLong("terminated_epoch", ticket.keyEpoch)
                    .putLong("revision", ticket.revision + 1L).commit();
        }
        changed();
        return true;
    }

    /** Call only after the matching successful response and its lyrics pass validation. */
    public static boolean acceptValidatedResponse(Context context, RequestTicket ticket) {
        return acceptValidatedResponseWithState(context, ticket).accepted;
    }

    /**
     * Validates {@code ticket}, restores access if needed, releases the lock before invoking
     * listeners, and returns the post-acceptance epoch/revision pair for commit-time checks.
     */
    public static Acceptance acceptValidatedResponseWithState(Context context, RequestTicket ticket) {
        boolean restored = false;
        long acceptedEpoch;
        long acceptedRevision;
        synchronized (SpicyOrgKeyStore.class) {
            if (!current(context, ticket)) return Acceptance.REJECTED;
            SharedPreferences state = state(context);
            acceptedEpoch = ticket.keyEpoch;
            acceptedRevision = ticket.revision;
            if (state.getBoolean("terminated", false)) {
                if (!ticket.recovery
                        && state.getLong("terminated_epoch", -1L) == ticket.keyEpoch) {
                    return Acceptance.REJECTED;
                }
                acceptedRevision = ticket.revision + 1L;
                state.edit().putBoolean("terminated", false).remove("terminated_epoch")
                        .putLong("revision", acceptedRevision).commit();
                restored = true;
            }
        }
        if (restored) changed();
        return new Acceptance(true, acceptedEpoch, acceptedRevision);
    }

    /** Listeners must post work to their owner thread and read the latest state when it runs. */
    public static void addListener(Runnable listener) { if (listener != null) listeners.add(listener); }
    public static void removeListener(Runnable listener) { listeners.remove(listener); }

    private static boolean current(Context context, RequestTicket ticket) {
        return context != null && ticket != null
                && SpicyOrgKeyStore.epoch(context) == ticket.keyEpoch
                && state(context).getLong("revision", 0L) == ticket.revision;
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
    }

    private static void changed() {
        for (Runnable listener : listeners) {
            try { listener.run(); } catch (RuntimeException ignored) { }
        }
    }
}
