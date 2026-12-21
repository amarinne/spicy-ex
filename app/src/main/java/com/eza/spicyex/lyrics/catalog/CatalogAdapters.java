package com.eza.spicyex.lyrics.catalog;

import com.eza.spicyex.lyrics.CatalogSource;

import com.eza.spicyex.lyrics.CatalogDelivery;

import com.eza.spicyex.lyrics.LyricUtils;
import android.content.Context;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.lyrics.CatalogSource.MatchMethod;
import com.eza.spicyex.lyrics.CatalogSource.ProviderStatus;
import com.eza.spicyex.lyrics.CatalogSource.SourceId;
import com.eza.spicyex.lyrics.CatalogSource.TimingLevel;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.CanonicalSourceCodec;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Provider outcome adapters: every source persists its own results and outcomes under its own
 * identity. Each adapter declares its query provenance (direct Spotify-ID vs title search) so
 * stored candidates carry real match metadata instead of an invented confidence.
 *
 * <p>Every call commits through {@link CatalogStore#transact}: the candidate, the source outcome,
 * and the resolved seat land together. Malformed documents (no lines, blank encoding) are refused,
 * never stored.
 */
public final class CatalogAdapters {
    /** Adapter revision per source: stored on candidates, retires parser/protocol failures. */
    public static final int APPLE_ADAPTER_REVISION = 1;
    public static final int SPOTIFY_NATIVE_ADAPTER_REVISION = 1;
    public static final int AMLL_ADAPTER_REVISION = 1;
    public static final int LRCLIB_ADAPTER_REVISION = 1;

    private CatalogAdapters() {
    }

    /** Retires only an old partial capture with identical source content and corrected metadata. */
    static boolean isPartialNativeDuplicate(CatalogCandidate old, CatalogCandidate fresh) {
        if (old.sourceId != SourceId.SPOTIFY_NATIVE || fresh.sourceId != old.sourceId
                || !old.providerItemId.equals(fresh.providerItemId)) return false;
        CanonicalSourceCodec.Record before = CanonicalSourceCodec.decode(old.normalizedDocument);
        CanonicalSourceCodec.Record after = CanonicalSourceCodec.decode(fresh.normalizedDocument);
        if (before == null || after == null) return false;
        LyricsDocument previous = before.document;
        LyricsDocument current = after.document;
        if (!previous.fetchSource.startsWith("spotify_native_model:")
                || !"spotify_native_model".equals(current.fetchSource)
                || LyricUtils.isBlank(current.language) || "unknown".equals(current.language)) return false;
        if (LyricUtils.isBlank(previous.language) || "unknown".equals(previous.language)) {
            previous.language = current.language;
        }
        previous.fetchSource = current.fetchSource;
        previous.selectedSource = current.selectedSource;
        previous.selectionMode = current.selectionMode;
        previous.selectionOverride = current.selectionOverride;
        // Compare the complete source projection, including provider translations and spans.
        // Different lyrics, timings, known languages, or provider metadata remain separate.
        return CanonicalSourceCodec.encode(previous, 1, "", 0, "").equals(
                CanonicalSourceCodec.encode(current, 1, "", 0, ""));
    }

    /**
     * Builds the storable candidate for a delivered document, or null when the document is
     * malformed and must not be stored. Pure and JVM-tested; storage itself is the thin
     * {@link #recordSuccess} below.
     */
    public static CatalogCandidate buildCandidate(SourceId source, SpotifyTrack track,
                                                  LyricsDocument doc, MatchMethod method,
                                                  String providerItemId, String rawPayload,
                                                  int adapterRevision, long fetchedAtMs) {
        if (source == null || doc == null || doc.lines.isEmpty()) return null;
        if (source == SourceId.SPOTIFY_NATIVE
                && com.eza.spicyex.lyrics.NativeLyricsContent.isLayoutDocument(doc)) return null;
        String bareId = CatalogSource.bareTrackId(track == null ? "" : track.uri);
        if (bareId.isEmpty()) return null;
        CanonicalBase base;
        try {
            base = CanonicalBase.fromDocument(doc == null ? "" : doc.trackId, doc);
        } catch (Throwable error) {
            Diagnostics.warn("CatalogAdapters", "canonicalBase", error);
            return null;
        }
        if (base == null || base.isEmpty()) return null;
        String normalized;
        try {
            normalized = CanonicalSourceCodec.encode(doc, 1, base.digest, fetchedAtMs, "");
        } catch (Throwable error) {
            Diagnostics.warn("CatalogAdapters", "encodeCandidate", error);
            return null;
        }
        if (normalized == null || normalized.isEmpty()) return null;
        TimingLevel timing = TimingLevel.fromDocumentType(doc.type);
        String item = providerItemId == null ? "" : providerItemId;
        String candidateId = CatalogCandidate.stableId(bareId, source, item, base.digest);
        List<String> transliteration = providerTransliteration(doc);
        boolean hasTransliteration = false;
        for (String value : transliteration) {
            if (!LyricUtils.isBlank(value)) {
                hasTransliteration = true;
                break;
            }
        }
        // Org retention starts at acquisition, not at a later cache or catalog write.
        long originFetchedAtMs = source == SourceId.SPICY_ORG ? doc.spicyOrgFetchedAtMs : fetchedAtMs;
        return new CatalogCandidate(candidateId, bareId, source, item,
                method == null ? MatchMethod.STRONG_SEARCH : method, 0.8, 0L, timing, true,
                timing == TimingLevel.UNSYNCED || hasTiming(doc), hasProviderTranslation(doc),
                hasTransliteration, hasBackgroundVocals(doc), hasDuet(doc),
                !LyricUtils.isBlank(doc.songWriters),
                base.digest, normalized,
                CatalogCodec.encodeProviderTransliteration(transliteration),
                CatalogCodec.deflate(source == SourceId.SPICY_ORG ? doc.spicyOrgRawPayload : rawPayload), CanonicalSourceCodec.SCHEMA_VERSION,
                adapterRevision, originFetchedAtMs);
    }

    /**
     * Commits a provider success: the candidate, the source outcome, and the resulting seat in one
     * catalog transaction. On commit the document is stamped with its candidate ID so the session
     * knows it is stored. Returns false when nothing was stored (malformed, rejected item, or a
     * storage failure); the caller must not treat the delivery as durable then.
     */
    public static boolean recordSuccess(Context context, SourceId source, SpotifyTrack track,
                                        LyricsDocument doc, MatchMethod method,
                                        String providerItemId, String rawPayload,
                                        int adapterRevision) {
        return recordSuccess(context, source, track, doc, method, providerItemId, rawPayload,
                adapterRevision, null);
    }

    /**
     * Commits a provider success when {@code allowCommit} (checked inside the catalog transaction)
     * still permits it, avoiding outer locks across SQLite I/O.
     */
    public static boolean recordSuccess(Context context, SourceId source, SpotifyTrack track,
                                        LyricsDocument doc, MatchMethod method,
                                        String providerItemId, String rawPayload,
                                        int adapterRevision, BooleanSupplier allowCommit) {
        if (doc == null) return false;
        // Stamp before storage: a refusal or failed write must retain the adapter's exact item.
        doc.catalogDelivery = new CatalogDelivery(source, providerItemId, method, false);
        doc.catalogCandidateId = "";
        try {
            long now = System.currentTimeMillis();
            CatalogCandidate candidate = buildCandidate(source, track, doc, method, providerItemId,
                    rawPayload, adapterRevision, now);
            if (candidate == null) return false;
            CatalogPolicy policy = CatalogPolicy.read(context);
            CatalogTrack row = CatalogTrack.of(track, now);
            CatalogStore.Committed committed = CatalogStore.transact(context, candidate.trackId,
                    state -> {
                        if (allowCommit != null && !allowCommit.getAsBoolean()) {
                            return CatalogChange.refused(
                                    CatalogDecisions.render(state, policy), "stale-org-access");
                        }
                        return CatalogDecisions.providerSuccess(state, policy, candidate, row, now);
                    });
            boolean stored = committed.committed && committed.change != null
                    && !committed.change.putCandidates.isEmpty();
            if (stored) {
                doc.catalogCandidateId = candidate.candidateId;
                doc.catalogDelivery = new CatalogDelivery(source, providerItemId, method, true);
            }
            return stored;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Commits a delivery no adapter stored (a response-cache replay, for instance) with provenance
     * inferred from the document. An adapter's completed attempt is never retried with inferred
     * provenance, including when storage failed or the exact provider item was rejected.
     */
    public static boolean commitDelivered(Context context, SpotifyTrack track, LyricsDocument doc) {
        if (doc == null) return false;
        if (doc.catalogDelivery != null) return doc.catalogDelivery.stored;
        if (!doc.catalogCandidateId.isEmpty()) return true;
        SourceId source = CatalogSource.inferSourceId(doc.fetchSource, doc.provider);
        if (source == null) return false;
        boolean exact = source.isPrimary();
        String bare = CatalogSource.bareTrackId(track == null ? "" : track.uri);
        return recordSuccess(context, source, track, doc,
                exact ? MatchMethod.EXACT_SPOTIFY_ID : MatchMethod.STRONG_SEARCH,
                exact ? bare : "", "", adapterRevision(source));
    }

    /** Policy applies to every unseated delivery, even when the provider stored it successfully. */
    public static boolean isRefusedFallback(CatalogPolicy policy, CatalogState state,
                                            String bareTrackId, LyricsDocument doc) {
        if (policy == null || state == null || doc == null) return false;
        CatalogDelivery delivery = doc.catalogDelivery;
        SourceId source = delivery == null
                ? CatalogSource.inferSourceId(doc.fetchSource, doc.provider) : delivery.source;
        if (source == null) return false;
        if (!policy.enabled(source)) return true;
        if (delivery != null) {
            return state.isRejected(source, delivery.providerItemId)
                    || (!policy.karaokeOriginalLyrics
                    && delivery.matchMethod == MatchMethod.KARAOKE_SUBSTITUTION);
        }
        boolean exact = source.isPrimary();
        String item = exact ? (bareTrackId == null ? "" : bareTrackId) : "";
        return state.isRejected(source, item);
    }

    /**
     * Storage-backed overload for the session: reads the current policy and track state.
     * Call off the main thread; both reads are plain SQLite queries. An unreadable store cannot
     * prove a stored rejection, so the delivery keeps the existing render-for-this-visit fallback;
     * the session still reports it unsaved and never writes over the stored decision.
     */
    public static boolean isRefusedFallback(Context context, SpotifyTrack track,
                                            LyricsDocument doc) {
        if (context == null || doc == null) return false;
        try {
            String bare = CatalogSource.bareTrackId(track == null ? "" : track.uri);
            return isRefusedFallback(CatalogPolicy.read(context),
                    CatalogStore.read(context, bare).state, bare, doc);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Commits a terminal provider failure whose status was chosen at the adapter origin. */
    public static boolean recordError(Context context, SourceId source, SpotifyTrack track,
                                      ProviderFailure failure) {
        if (failure == null) return false;
        try {
            String bareId = CatalogSource.bareTrackId(track == null ? "" : track.uri);
            if (bareId.isEmpty() || source == null) return false;
            ProviderStatus status = failure.status;
            long now = System.currentTimeMillis();
            CatalogPolicy policy = CatalogPolicy.read(context);
            return CatalogStore.transact(context, bareId,
                    state -> CatalogDecisions.providerFailure(state, policy, source, status, now))
                    .committed;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static int adapterRevision(SourceId source) {
        if (source == null) return 0;
        switch (source) {
            case APPLE:
                return APPLE_ADAPTER_REVISION;
            case SPOTIFY_NATIVE:
                return SPOTIFY_NATIVE_ADAPTER_REVISION;
            case AMLL:
                return AMLL_ADAPTER_REVISION;
            case LRCLIB:
                return LRCLIB_ADAPTER_REVISION;
            default:
                return 1;
        }
    }

    /** Restores the provider-owned reading baseline omitted by the canonical document codec. */
    public static void applyProviderTransliteration(CatalogCandidate candidate,
                                                    LyricsDocument document) {
        if (candidate == null || document == null) return;
        List<String> values = candidate.providerTransliterationLines();
        int count = Math.min(values.size(), document.lines.size());
        for (int i = 0; i < count; i++) {
            LyricsLine line = document.lines.get(i);
            String value = values.get(i);
            if (line != null && SpicyTextDetection.allowsProviderTransliteration(line.text, value)) {
                line.romanizedText = value;
            }
        }
    }

    private static List<String> providerTransliteration(LyricsDocument doc) {
        List<String> out = new ArrayList<>();
        for (LyricsLine line : doc.lines) out.add(line == null ? "" : line.romanizedText);
        return Collections.unmodifiableList(out);
    }

    private static boolean hasTiming(LyricsDocument doc) {
        for (LyricsLine line : doc.lines) {
            if (line != null && (line.startMs > 0 || line.endMs > 0)) return true;
        }
        return false;
    }

    private static boolean hasProviderTranslation(LyricsDocument doc) {
        for (LyricsLine line : doc.lines) {
            if (line != null && !LyricUtils.isBlank(line.providerTranslatedText)) return true;
        }
        return false;
    }

    private static boolean hasBackgroundVocals(LyricsDocument doc) {
        for (LyricsLine line : doc.lines) {
            if (line != null && !line.backgroundLines.isEmpty()) return true;
        }
        return false;
    }

    private static boolean hasDuet(LyricsDocument doc) {
        for (LyricsLine line : doc.lines) {
            if (line != null && line.oppositeAligned) return true;
        }
        return false;
    }

}
