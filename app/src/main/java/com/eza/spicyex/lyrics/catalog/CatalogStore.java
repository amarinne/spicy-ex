package com.eza.spicyex.lyrics.catalog;

import com.eza.spicyex.lyrics.CatalogSource;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.lyrics.CatalogSource.ProviderStatus;
import com.eza.spicyex.lyrics.CatalogSource.SourceId;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SQLite shell over {@link CatalogSchema}: the durable owner of accepted lyric sources, user
 * decisions, and completed enrichment. Spicy.org responses expire after 30 days. Other rows
 * disappear only through an explicit, scoped user deletion. A full disk refuses the write and
 * reports failure.
 *
 * <p>Every track mutation goes through {@link #transact}: the track's state is read, one pure
 * {@link CatalogDecisions} function decides, and the whole write set lands in the same SQLite
 * transaction. There is no other writer for candidates, provider outcomes, rejections, or seats.
 *
 * <p>Snapshot reads are read-only: they never prune or repair storage. Expired Spicy.org rows are
 * hidden from every snapshot immediately, but physical cleanup belongs to the explicit maintenance
 * owner ({@link #pruneExpiredOrg} and its alarm). A read that cannot open or query the database
 * reports {@link Read#readable} false instead of pretending the track has no catalog history.
 */
public final class CatalogStore {
    private static volatile Helper helper;
    private static volatile ArtifactStore testArtifactStore;

    /** Optional in-memory artifact store seam for JVM tests without Android SQLite. */
    public interface ArtifactStore {
        String get(String key);
        boolean put(String key, ArtifactKind kind, String canonicalDigest, String payload);
        boolean delete(ArtifactKind kind);
        int count(ArtifactKind kind);
        long bytes(ArtifactKind kind);
    }

    public static void setArtifactStoreForTest(ArtifactStore store) {
        testArtifactStore = store;
    }

    private CatalogStore() {
    }

    /** One pure decision over one track's stored state. */
    public interface Decision {
        CatalogChange decide(CatalogState state);
    }

    /** Result of one transaction. {@link #committed} is false when storage failed or refused. */
    public static final class Committed {
        public final boolean committed;
        /** Visible snapshot the decision saw; null only when the state could not be read. */
        public final CatalogState before;
        /** Null only when the state could not be read. */
        public final CatalogChange change;

        Committed(boolean committed, CatalogState before, CatalogChange change) {
            this.committed = committed;
            this.before = before;
            this.change = change;
        }

        public CatalogResolver.Resolution resolution() {
            return change == null ? null : change.resolution;
        }
    }

    /** One track snapshot, or the explicit fact that storage could not be read. */
    public static final class Read {
        /** Fully populated snapshot, or an empty placeholder when {@link #readable} is false. */
        public final CatalogState state;
        /** False means storage failed; never treat {@link #state} as a stored empty catalog. */
        public final boolean readable;

        private Read(CatalogState state, boolean readable) {
            this.state = state;
            this.readable = readable;
        }

        public static Read success(CatalogState state) {
            return new Read(state == null ? CatalogState.empty("") : state, true);
        }

        public static Read unreadable(String trackId) {
            return new Read(CatalogState.empty(trackId), false);
        }
    }

    /**
     * Storage read seam. Production uses SQLite; a failure-path test can inject the throw or an
     * empty snapshot without opening a database.
     */
    interface SnapshotReader {
        CatalogState read(Context context, String trackId);
    }

    private static Helper helper(Context context) {
        Helper local = helper;
        if (local != null) return local;
        synchronized (CatalogStore.class) {
            if (helper == null) {
                Context application = context.getApplicationContext();
                helper = new Helper(application == null ? context : application);
            }
            return helper;
        }
    }

    /**
     * Reads, decides, and writes one track atomically. A refused decision writes nothing and
     * reports {@code committed=false} with the unchanged resolution; a storage failure rolls back
     * every part of the change.
     */
    public static Committed transact(Context context, String trackId, Decision decision) {
        if (context == null || trackId == null || trackId.isEmpty() || decision == null) {
            return new Committed(false, null, null);
        }
        CatalogState before = null;
        CatalogChange change = null;
        try {
            SQLiteDatabase db = helper(context).getWritableDatabase();
            db.beginTransaction();
            try {
                long now = System.currentTimeMillis();
                before = visibleState(readState(db, trackId), now);
                change = decision.decide(before);
                if (change == null || !change.accepted) {
                    return new Committed(false, before, change);
                }
                apply(db, trackId, change);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            com.eza.spicyex.lyrics.catalog.SpicyOrgRetention.reschedule(context);
            return new Committed(true, before, change);
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "transact", t);
            return new Committed(false, before, change);
        }
    }

    /**
     * Read-only snapshot of one track. Storage failure is reported as {@link Read#readable} false
     * so callers never mistake an unreadable store for a durable empty catalog.
     */
    public static Read read(Context context, String trackId) {
        return read(context, trackId, CatalogStore::readSqlite);
    }

    static Read read(Context context, String trackId, SnapshotReader reader) {
        if (context == null || trackId == null || trackId.isEmpty()) {
            return Read.success(CatalogState.empty(trackId));
        }
        try {
            CatalogState stored = reader.read(context, trackId);
            long now = System.currentTimeMillis();
            return Read.success(visibleState(stored, now));
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "read", t);
            return Read.unreadable(trackId);
        }
    }

    private static CatalogState readSqlite(Context context, String trackId) {
        SQLiteDatabase db = helper(context).getReadableDatabase();
        // F10: one read transaction across every table. In WAL mode this snapshot cannot
        // interleave with a concurrent commit, so a selection always references
        // candidates from the same snapshot instead of a mix that never existed.
        db.beginTransaction();
        try {
            CatalogState state = readState(db, trackId);
            db.setTransactionSuccessful();
            return state;
        } finally {
            db.endTransaction();
        }
    }

    /**
     * The stored snapshot exactly as one decision or reader sees it. Expired Spicy.org rows stay
     * on disk for the maintenance owner but never enter a snapshot, so removing read-time purges
     * cannot re-expose an expired response. Derived state (candidates, provider status) is copied;
     * the input is never mutated.
     */
    static CatalogState visibleState(CatalogState state, long nowMs) {
        if (state == null) return CatalogState.empty("");
        List<CatalogCandidate> visible = new ArrayList<>();
        for (CatalogCandidate candidate : state.candidates) {
            if (candidate == null) continue;
            if (candidate.sourceId == SourceId.SPICY_ORG && visibleCandidate(candidate, nowMs) == null) {
                continue;
            }
            visible.add(candidate);
        }
        return state.withVisible(visible);
    }

    private static CatalogState readState(SQLiteDatabase db, String trackId) {
        List<CatalogCandidate> candidates = new ArrayList<>();
        try (Cursor cursor = db.query(CatalogSchema.TABLE_CANDIDATES, CANDIDATE_COLUMNS,
                "track_id = ?", new String[]{trackId}, null, null, "fetched_at_ms ASC")) {
            while (cursor.moveToNext()) {
                CatalogCandidate candidate = candidate(cursor);
                if (candidate != null) candidates.add(candidate);
            }
        }
        Map<SourceId, ProviderRecord> providers = new EnumMap<>(SourceId.class);
        try (Cursor cursor = db.query(CatalogSchema.TABLE_PROVIDER_STATES,
                new String[]{"source_id", "status", "updated_at_ms", "last_attempt_ms",
                        "last_success_ms", "attempt_count"},
                "track_id = ?", new String[]{trackId}, null, null, null)) {
            while (cursor.moveToNext()) {
                SourceId source = SourceId.parse(cursor.getString(0));
                ProviderStatus status = ProviderStatus.parse(cursor.getString(1));
                if (source == null || status == null) continue;
                long updated = cursor.getLong(2);
                // Owner-build v1 rows carry only updated_at_ms; it is the best attempt time known.
                long attempt = cursor.getLong(3) > 0L ? cursor.getLong(3) : updated;
                providers.put(source, new ProviderRecord(source, status, updated, attempt,
                        cursor.getLong(4), cursor.getInt(5)));
            }
        }
        CatalogSelection selection = null;
        try (Cursor cursor = db.query(CatalogSchema.TABLE_SELECTION,
                new String[]{"mode", "candidate_id", "source_id", "provider_item_id",
                        "last_accepted_digest"},
                "track_id = ?", new String[]{trackId}, null, null, null)) {
            if (cursor.moveToFirst()) {
                selection = new CatalogSelection(trackId,
                        CatalogSource.SelectionMode.parse(cursor.getString(0)), cursor.getString(1),
                        SourceId.parse(cursor.getString(2)), cursor.getString(3),
                        cursor.getString(4));
            }
        }
        Set<String> rejections = new HashSet<>();
        try (Cursor cursor = db.query(CatalogSchema.TABLE_REJECTIONS,
                new String[]{"source_id", "provider_item_id"},
                "track_id = ?", new String[]{trackId}, null, null, null)) {
            while (cursor.moveToNext()) {
                rejections.add(CatalogState.rejectionKey(SourceId.parse(cursor.getString(0)),
                        cursor.getString(1)));
            }
        }
        boolean known;
        try (Cursor cursor = db.query(CatalogSchema.TABLE_TRACKS, new String[]{"track_id"},
                "track_id = ?", new String[]{trackId}, null, null, null)) {
            known = cursor.moveToFirst();
        }
        return new CatalogState(trackId, candidates, providers, selection, rejections, known);
    }

    private static void apply(SQLiteDatabase db, String trackId, CatalogChange change) {
        if (change.track != null && trackId.equals(change.track.trackId)) {
            ContentValues row = new ContentValues();
            row.put("track_id", change.track.trackId);
            row.put("uri", change.track.uri);
            row.put("title", change.track.title);
            row.put("artists", change.track.artists);
            row.put("album", change.track.album);
            row.put("duration_ms", change.track.durationMs);
            row.put("last_seen_ms", change.track.lastSeenMs);
            db.replaceOrThrow(CatalogSchema.TABLE_TRACKS, null, row);
        }
        for (CatalogCandidate candidate : change.putCandidates) {
            if (!trackId.equals(candidate.trackId)) {
                throw new IllegalStateException("candidate for another track");
            }
            db.replaceOrThrow(CatalogSchema.TABLE_CANDIDATES, null, candidateRow(candidate));
        }
        Set<String> deletedDigests = new LinkedHashSet<>();
        for (String candidateId : change.deleteCandidateIds) {
            try (Cursor cursor = db.query(CatalogSchema.TABLE_CANDIDATES,
                    new String[]{"canonical_digest"}, "candidate_id = ? AND track_id = ?",
                    new String[]{candidateId, trackId}, null, null, null)) {
                if (cursor.moveToFirst()) deletedDigests.add(cursor.getString(0));
            }
            db.delete(CatalogSchema.TABLE_CANDIDATES, "candidate_id = ? AND track_id = ?",
                    new String[]{candidateId, trackId});
        }
        for (ProviderRecord record : change.putProviders) {
            if (record.source == null) continue;
            ContentValues row = new ContentValues();
            row.put("track_id", trackId);
            row.put("source_id", record.source.id);
            row.put("status", record.status.name());
            row.put("updated_at_ms", record.updatedAtMs);
            row.put("last_attempt_ms", record.lastAttemptMs);
            row.put("last_success_ms", record.lastSuccessMs);
            row.put("attempt_count", record.attemptCount);
            db.replaceOrThrow(CatalogSchema.TABLE_PROVIDER_STATES, null, row);
        }
        for (CatalogChange.Rejection rejection : change.putRejections) {
            if (rejection.source == null) continue;
            ContentValues row = new ContentValues();
            row.put("track_id", trackId);
            row.put("source_id", rejection.source.id);
            row.put("provider_item_id", rejection.providerItemId);
            row.put("rejected_at_ms", rejection.rejectedAtMs);
            db.replaceOrThrow(CatalogSchema.TABLE_REJECTIONS, null, row);
        }
        if (change.selection != null) {
            CatalogSelection selection = change.selection;
            ContentValues row = new ContentValues();
            row.put("track_id", trackId);
            row.put("mode", selection.mode.name());
            row.put("candidate_id", selection.candidateId);
            row.put("source_id", selection.sourceId == null ? "" : selection.sourceId.id);
            row.put("provider_item_id", selection.providerItemId);
            row.put("last_accepted_digest", selection.lastAcceptedDigest);
            db.replaceOrThrow(CatalogSchema.TABLE_SELECTION, null, row);
        }
        deleteOrphanArtifacts(db, deletedDigests);
    }

    /**
     * Enrichment belongs to lyric content, which several tracks can share. After an explicit
     * deletion, artifacts go only when no stored candidate anywhere still has their digest.
     */
    private static void deleteOrphanArtifacts(SQLiteDatabase db, Set<String> digests) {
        String orphan = "canonical_digest = ? AND NOT EXISTS (SELECT 1 FROM candidates WHERE canonical_digest = ?)";
        for (String digest : digests) {
            if (digest == null || digest.isEmpty()) continue;
            db.delete(CatalogSchema.TABLE_ARTIFACTS, orphan, new String[]{digest, digest});
        }
    }

    /**
     * Explicit whole-track deletion: candidates, outcomes, rejections, seat, metadata, and the
     * enrichment no other track shares. Returns bytes removed, or -1 when storage failed.
     */
    public static long deleteTrack(Context context, String trackId) {
        if (context == null || trackId == null || trackId.isEmpty()) return 0L;
        try {
            SQLiteDatabase db = helper(context).getWritableDatabase();
            long bytes = CatalogStorage.estimateTrackBytes(db, trackId);
            db.beginTransaction();
            try {
                Set<String> digests = new LinkedHashSet<>();
                try (Cursor cursor = db.query(CatalogSchema.TABLE_CANDIDATES,
                        new String[]{"canonical_digest"}, "track_id = ?", new String[]{trackId},
                        null, null, null)) {
                    while (cursor.moveToNext()) digests.add(cursor.getString(0));
                }
                String[] args = {trackId};
                db.delete(CatalogSchema.TABLE_CANDIDATES, "track_id = ?", args);
                db.delete(CatalogSchema.TABLE_PROVIDER_STATES, "track_id = ?", args);
                db.delete(CatalogSchema.TABLE_REJECTIONS, "track_id = ?", args);
                db.delete(CatalogSchema.TABLE_SELECTION, "track_id = ?", args);
                db.delete(CatalogSchema.TABLE_TRACKS, "track_id = ?", args);
                deleteOrphanArtifacts(db, digests);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            return bytes;
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "deleteTrack", t);
            return -1L;
        }
    }

    /** Deletes every catalog row in every table. Returns false when storage failed. */
    public static boolean clearAll(Context context) {
        if (context == null) return false;
        try {
            SQLiteDatabase db = helper(context).getWritableDatabase();
            db.beginTransaction();
            try {
                db.delete(CatalogSchema.TABLE_CANDIDATES, null, null);
                db.delete(CatalogSchema.TABLE_PROVIDER_STATES, null, null);
                db.delete(CatalogSchema.TABLE_REJECTIONS, null, null);
                db.delete(CatalogSchema.TABLE_SELECTION, null, null);
                db.delete(CatalogSchema.TABLE_TRACKS, null, null);
                db.delete(CatalogSchema.TABLE_ARTIFACTS, null, null);
                db.delete(CatalogSchema.TABLE_META, null, null);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            return true;
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "clearAll", t);
            return false;
        }
    }

    // --- Derived artifacts -------------------------------------------------------------------

    /** Stored artifact payload for a content key, or null. Reads never mutate. */
    public static String artifact(Context context, String key) {
        if (context == null || key == null || key.isEmpty()) return null;
        ArtifactStore store = testArtifactStore;
        if (store != null) return store.get(key);
        try (Cursor cursor = helper(context).getReadableDatabase().query(
                CatalogSchema.TABLE_ARTIFACTS, new String[]{"payload"}, "artifact_key = ?",
                new String[]{key}, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "artifact", t);
            return null;
        }
    }

    /**
     * Stores one completed or resumable artifact. Returns false when the write failed, in which
     * case the artifact must not be reported as durable. Existing artifacts are never evicted.
     */
    public static boolean putArtifact(Context context, String key, ArtifactKind kind,
                                      String canonicalDigest, String payload) {
        if (context == null || key == null || key.isEmpty() || kind == null || payload == null
                || payload.isEmpty()) {
            return false;
        }
        ArtifactStore store = testArtifactStore;
        if (store != null) return store.put(key, kind, canonicalDigest == null ? "" : canonicalDigest, payload);
        try {
            ContentValues row = new ContentValues();
            row.put("artifact_key", key);
            row.put("kind", kind.name());
            row.put("canonical_digest", canonicalDigest == null ? "" : canonicalDigest);
            row.put("payload", payload);
            row.put("payload_bytes", payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            row.put("updated_at_ms", System.currentTimeMillis());
            helper(context).getWritableDatabase()
                    .replaceOrThrow(CatalogSchema.TABLE_ARTIFACTS, null, row);
            return true;
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "putArtifact", t);
            return false;
        }
    }

    /** Explicit scoped deletion of one artifact kind (settings clear action). */
    public static boolean deleteArtifacts(Context context, ArtifactKind kind) {
        if (context == null || kind == null) return false;
        ArtifactStore store = testArtifactStore;
        if (store != null) return store.delete(kind);
        try {
            helper(context).getWritableDatabase().delete(CatalogSchema.TABLE_ARTIFACTS,
                    "kind = ?", new String[]{kind.name()});
            return true;
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "deleteArtifacts", t);
            return false;
        }
    }

    public static int artifactCount(Context context, ArtifactKind kind) {
        if (context == null || kind == null) return 0;
        ArtifactStore store = testArtifactStore;
        if (store != null) return Math.max(0, store.count(kind));
        return count(context, CatalogSchema.TABLE_ARTIFACTS, "kind = ?",
                new String[]{kind.name()});
    }

    public static long artifactBytes(Context context, ArtifactKind kind) {
        if (context == null || kind == null) return 0L;
        ArtifactStore store = testArtifactStore;
        if (store != null) return Math.max(0L, store.bytes(kind));
        try (Cursor cursor = helper(context).getReadableDatabase().query(
                CatalogSchema.TABLE_ARTIFACTS, new String[]{"COALESCE(SUM(payload_bytes), 0)"},
                "kind = ?", new String[]{kind.name()}, null, null, null)) {
            return cursor.moveToFirst() ? Math.max(0L, cursor.getLong(0)) : 0L;
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "artifactBytes", t);
            return 0L;
        }
    }

    // --- Reads for management UI -------------------------------------------------------------

    public static CatalogCandidate candidateById(Context context, String candidateId) {
        if (context == null || candidateId == null || candidateId.isEmpty()) return null;
        try {
            SQLiteDatabase db = helper(context).getReadableDatabase();
            try (Cursor cursor = db.query(CatalogSchema.TABLE_CANDIDATES, CANDIDATE_COLUMNS,
                    "candidate_id = ?", new String[]{candidateId}, null, null, null)) {
                return cursor.moveToFirst()
                        ? visibleCandidate(candidate(cursor), System.currentTimeMillis()) : null;
            }
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "candidateById", t);
            return null;
        }
    }

    /** The cataloged metadata row for {@code trackId}, or null when unknown or unreadable. */
    public static CatalogTrack track(Context context, String trackId) {
        if (context == null || trackId == null || trackId.isEmpty()) return null;
        try {
            SQLiteDatabase db = helper(context).getReadableDatabase();
            try (Cursor cursor = db.query(CatalogSchema.TABLE_TRACKS,
                    new String[]{"uri", "title", "artists", "album", "duration_ms", "last_seen_ms"},
                    "track_id = ?", new String[]{trackId}, null, null, null)) {
                return cursor.moveToFirst()
                        ? new CatalogTrack(trackId, cursor.getString(0), cursor.getString(1),
                                cursor.getString(2), cursor.getString(3), cursor.getLong(4),
                                cursor.getLong(5))
                        : null;
            }
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "track", t);
            return null;
        }
    }

    public static int candidateCount(Context context) {
        return count(context, CatalogSchema.TABLE_CANDIDATES, null, null);
    }

    public static long payloadBytes(Context context) {
        if (context == null) return 0L;
        try {
            return CatalogStorage.payloadBytes(helper(context).getReadableDatabase());
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "payloadBytes", t);
            return 0L;
        }
    }

    public static long payloadBytesForTrack(Context context, String trackId) {
        if (context == null || trackId == null || trackId.isEmpty()) return 0L;
        try {
            return CatalogStorage.estimateTrackBytes(helper(context).getReadableDatabase(), trackId);
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "payloadBytesForTrack", t);
            return 0L;
        }
    }

    private static int count(Context context, String table, String where, String[] args) {
        if (context == null) return 0;
        try (Cursor cursor = helper(context).getReadableDatabase().query(table,
                new String[]{"COUNT(*)"}, where, args, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "count", t);
            return 0;
        }
    }

    // --- Row codecs ----------------------------------------------------------------------------

    private static final String[] CANDIDATE_COLUMNS = {"candidate_id", "track_id", "source_id",
            "provider_item_id", "match_method", "match_confidence", "duration_delta_ms",
            "timing_level", "complete", "timing_healthy", "has_provider_translation",
            "has_provider_transliteration", "has_background_vocals", "has_duet", "has_credits",
            "canonical_digest", "normalized_document", "provider_transliteration", "raw_payload",
            "parser_revision", "adapter_revision", "fetched_at_ms"};

    /** Direct reads obey the same hard-expiry boundary as track snapshots, without deleting. */
    static CatalogCandidate visibleCandidate(CatalogCandidate candidate, long nowMs) {
        return candidate != null && candidate.sourceId == SourceId.SPICY_ORG
                && com.eza.spicyex.lyrics.SpicyOrgPolicy.expiredAt(
                        candidate.fetchedAtMs, nowMs) ? null : candidate;
    }

    private static CatalogCandidate candidate(Cursor cursor) {
        try {
            return new CatalogCandidate(cursor.getString(0), cursor.getString(1),
                    SourceId.parse(cursor.getString(2)), cursor.getString(3),
                    parseMatch(cursor.getString(4)), cursor.getDouble(5), cursor.getLong(6),
                    parseTiming(cursor.getString(7)), cursor.getInt(8) != 0,
                    cursor.getInt(9) != 0, cursor.getInt(10) != 0, cursor.getInt(11) != 0,
                    cursor.getInt(12) != 0, cursor.getInt(13) != 0, cursor.getInt(14) != 0,
                    cursor.getString(15), cursor.getString(16), cursor.getString(17),
                    cursor.getBlob(18), cursor.getInt(19), cursor.getInt(20), cursor.getLong(21));
        } catch (Throwable t) {
            Diagnostics.warn("CatalogStore", "candidateRow", t);
            return null;
        }
    }

    private static ContentValues candidateRow(CatalogCandidate candidate) {
        ContentValues row = new ContentValues();
        row.put("candidate_id", candidate.candidateId);
        row.put("track_id", candidate.trackId);
        row.put("source_id", candidate.sourceId == null ? "" : candidate.sourceId.id);
        row.put("upstream_source", candidate.upstreamSource());
        row.put("provider_item_id", candidate.providerItemId);
        row.put("match_method", candidate.matchMethod.name());
        row.put("match_confidence", candidate.matchConfidence);
        row.put("duration_delta_ms", candidate.durationDeltaMs);
        row.put("timing_level", candidate.timingLevel.name());
        row.put("complete", candidate.complete ? 1 : 0);
        row.put("timing_healthy", candidate.timingHealthy ? 1 : 0);
        row.put("has_provider_translation", candidate.hasProviderTranslation ? 1 : 0);
        row.put("has_provider_transliteration", candidate.hasProviderTransliteration ? 1 : 0);
        row.put("has_background_vocals", candidate.hasBackgroundVocals ? 1 : 0);
        row.put("has_duet", candidate.hasDuet ? 1 : 0);
        row.put("has_credits", candidate.hasCredits ? 1 : 0);
        row.put("canonical_digest", candidate.canonicalDigest);
        row.put("normalized_document", candidate.normalizedDocument);
        row.put("provider_transliteration", candidate.providerTransliteration);
        row.put("raw_payload", candidate.rawPayload);
        row.put("parser_revision", candidate.parserRevision);
        row.put("adapter_revision", candidate.adapterRevision);
        row.put("fetched_at_ms", candidate.fetchedAtMs);
        return row;
    }

    private static CatalogSource.MatchMethod parseMatch(String value) {
        if (value == null) return CatalogSource.MatchMethod.STRONG_SEARCH;
        try {
            return CatalogSource.MatchMethod.valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return CatalogSource.MatchMethod.STRONG_SEARCH;
        }
    }

    private static CatalogSource.TimingLevel parseTiming(String value) {
        if (value == null) return CatalogSource.TimingLevel.UNSYNCED;
        try {
            return CatalogSource.TimingLevel.valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return CatalogSource.TimingLevel.UNSYNCED;
        }
    }

    /** Deletes all expired Spicy responses and their unshared derived data in one transaction. */
    private static int purgeExpiredSpicy(SQLiteDatabase db, long nowMs) {
        db.beginTransaction();
        try {
            String expired = "source_id = ? AND (fetched_at_ms <= 0 OR fetched_at_ms <= ? OR fetched_at_ms > ?)";
            String[] args = {CatalogSource.SourceId.SPICY_ORG.id,
                    String.valueOf(nowMs - com.eza.spicyex.lyrics.SpicyOrgPolicy.RETENTION_MS),
                    String.valueOf(nowMs)};
            Set<String> digests = new LinkedHashSet<>();
            Set<String> tracks = new LinkedHashSet<>();
            try (Cursor cursor = db.query(CatalogSchema.TABLE_CANDIDATES,
                    new String[]{"canonical_digest", "track_id"}, expired, args,
                    null, null, null)) {
                while (cursor.moveToNext()) {
                    digests.add(cursor.getString(0));
                    tracks.add(cursor.getString(1));
                }
            }
            int removed = db.delete(CatalogSchema.TABLE_CANDIDATES, expired, args);
            for (String track : tracks) {
                ContentValues status = new ContentValues();
                status.put("status", CatalogSource.ProviderStatus.NEEDS_REFRESH.name());
                db.update(CatalogSchema.TABLE_PROVIDER_STATES, status,
                        "track_id = ? AND source_id = ?",
                        new String[]{track, CatalogSource.SourceId.SPICY_ORG.id});
            }
            deleteOrphanArtifacts(db, digests);
            db.setTransactionSuccessful();
            return removed;
        } finally {
            db.endTransaction();
        }
    }

    /** The alarm and CLI use the same bounded cleanup; explicit maintenance is the only deleter. */
    public static int pruneExpiredOrg(Context context) {
        try {
            SQLiteDatabase db = helper(context).getWritableDatabase();
            int removed = purgeExpiredSpicy(db, System.currentTimeMillis());
            try (Cursor ignored = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
                // Active readers may postpone truncation; later maintenance retries it.
                ignored.moveToFirst();
            }
            return removed;
        } catch (Throwable error) {
            Diagnostics.warn("CatalogStore", "orgMaintenance", error);
            return -1;
        }
    }

    /** Zero means no org rows. Minus one means storage could not be read. */
    public static long nextOrgExpiryAt(Context context) {
        try (Cursor cursor = helper(context).getReadableDatabase().rawQuery(
                "SELECT MIN(fetched_at_ms), MAX(fetched_at_ms) FROM " + CatalogSchema.TABLE_CANDIDATES
                        + " WHERE source_id = ?", new String[]{SourceId.SPICY_ORG.id})) {
            if (!cursor.moveToFirst()) return -1;
            return com.eza.spicyex.lyrics.catalog.SpicyOrgRetentionPlan.deadline(
                    !cursor.isNull(0), cursor.getLong(0), cursor.getLong(1), System.currentTimeMillis());
        } catch (Throwable error) {
            Diagnostics.warn("CatalogStore", "orgDeadline", error);
            return -1;
        }
    }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context context) {
            super(context, CatalogSchema.DATABASE, null, CatalogSchema.VERSION);
            setWriteAheadLoggingEnabled(true);
        }

        @Override public void onConfigure(SQLiteDatabase db) {
            super.onConfigure(db);
            try (Cursor cursor = db.rawQuery("PRAGMA secure_delete=ON", null)) {
                cursor.moveToFirst();
            }
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            for (String sql : CatalogSchema.createAll()) db.execSQL(sql);
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            // Accepted payloads are never dropped by a schema change.
            for (String sql : CatalogSchema.migrationSql(oldVersion, newVersion)) db.execSQL(sql);
            if (oldVersion < 3 && newVersion >= 3) {
                try (Cursor cursor = db.query(CatalogSchema.TABLE_CANDIDATES, CANDIDATE_COLUMNS,
                        null, null, null, null, null)) {
                    while (cursor.moveToNext()) {
                        CatalogCandidate candidate = candidate(cursor);
                        if (candidate == null) continue;
                        ContentValues values = new ContentValues();
                        values.put("upstream_source", candidate.upstreamSource());
                        if (candidate.sourceId == SourceId.SPICY_ORG) {
                            com.eza.spicyex.lyrics.session.CanonicalSourceCodec.Record decoded =
                                    com.eza.spicyex.lyrics.session.CanonicalSourceCodec.decode(candidate.normalizedDocument);
                            if (decoded != null) {
                                String digest = com.eza.spicyex.lyrics.session.CanonicalBase
                                        .fromDocument("spotify:track:" + candidate.trackId, decoded.document).digest;
                                values.put("canonical_digest", digest);
                                com.google.gson.JsonObject normalized = com.google.gson.JsonParser
                                        .parseString(candidate.normalizedDocument).getAsJsonObject();
                                normalized.addProperty("canonicalDigest", digest);
                                values.put("normalized_document", normalized.toString());
                                ContentValues selection = new ContentValues();
                                selection.put("last_accepted_digest", digest);
                                db.update(CatalogSchema.TABLE_SELECTION, selection, "candidate_id = ?",
                                        new String[]{candidate.candidateId});
                            }
                        }
                        // Historical IDs and pins stay addressable; fresh org acquisitions use the new digest.
                        db.update(CatalogSchema.TABLE_CANDIDATES, values, "candidate_id = ?",
                                new String[]{candidate.candidateId});
                    }
                }
            }
        }
    }
}
