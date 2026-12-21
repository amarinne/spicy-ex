package com.eza.spicyex.lyrics.ai;

import com.eza.spicyex.lyrics.session.LayerKind;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The plain-text wire for Meaning: numbered lines out, numbered lines back.
 *
 * <p>The model only writes translations. Row identity, segments, and validation stay in the
 * harness: line {@code N} answers the request's {@code N}th item, and the result is handed to
 * {@link AiResponseValidator} in the same {@code {id, t}} shape the JSON contract produced, so
 * repair, targeted re-ask, re-planning, and fallback are unchanged. A strict JSON contract made
 * reasoning models deliberate over ids, hints, and escaping (a 40-row DeepSeek run on 2026-11-19
 * spent 22,578 output tokens for about 816 visible ones) and made schema-enforced decoding slow.
 *
 * <p>Parsing is tolerant where tolerance cannot misplace text: preamble, blank lines, a code
 * fence, Markdown bold around numbers, and wrapped continuation lines. It is strict where a guess
 * could attach text to the wrong row: a number outside the request is ignored, and a number that
 * appears twice drops that row so the runtime re-asks it. A reply in the older JSON
 * {@code {"items":[...]}} shape is still read, so a model that answers in JSON anyway works.
 *
 * <p>Sound keeps the JSON contract; its baseline and orthography rules are a separate migration.
 */
public final class AiTextWire {
    /** Prefix of the line that carries an item's draft or current text under its source line. */
    static final String DRAFT_PREFIX = "draft: ";

    /** Cap for an extracted {@code Address:} commitment line carried to re-asks or later chunks. */
    static final int MAX_COMMITTED_ADDRESS_CHARS = 160;

    private static final Pattern NUMBERED = Pattern.compile(
            "^\\s*(?:[*_]{1,2})?(\\d{1,4})(?:[*_]{1,2})?\\s*[.):：、](?:[*_]{1,2})?\\s?(.*)$");

    private static final Pattern ADDRESS_LINE = Pattern.compile(
            "^\\s*(?:[*_`]{1,2})?Address(?:[*_`]{1,2})?\\s*[:：]\\s*(?:[*_`]{1,2})?(.+?)(?:[*_`]{1,2})?\\s*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern ECHOED_VOICE_PREFIX = Pattern.compile(
            "^(?:\\((?:A|B|BG)\\)|\\[(?:A|B|BG)\\])(?:\\s+(.*))?$");

    private AiTextWire() {
    }

    /** True when the request carries at least two distinct non-null layout voice hints. */
    static boolean hasMultipleVoices(List<AiRequestItem> items) {
        if (items == null || items.size() < 2) return false;
        AiVoiceHint first = null;
        for (AiRequestItem item : items) {
            if (item == null || item.voice == null) continue;
            if (first == null) {
                first = item.voice;
            } else if (first != item.voice) {
                return true;
            }
        }
        return false;
    }

    /** Short layout-only turn tag rendered before a line in multi-voice requests. */
    static String voiceTag(AiVoiceHint voice) {
        if (voice == null) return null;
        switch (voice) {
            case PRIMARY: return "(A)";
            case ALTERNATE: return "(B)";
            case BACKGROUND: return "(BG)";
            default: return null;
        }
    }

    /**
     * Extracts the first unnumbered {@code Address: ...} commitment line emitted before line 1,
     * normalized to one line and bounded to {@link #MAX_COMMITTED_ADDRESS_CHARS}. Returns
     * {@code null} when absent or when the reply is JSON.
     */
    static String readAddressLine(String raw) {
        String body = AiResponseReader.stripSingleFence(raw);
        if (body.isEmpty() || body.startsWith("{")) return null;
        for (String line : body.split("\n", -1)) {
            if (NUMBERED.matcher(line).matches()) break;
            Matcher match = ADDRESS_LINE.matcher(line);
            if (!match.matches()) continue;
            String value = oneLine(match.group(1));
            if (value.isEmpty()) return null;
            if (value.length() > MAX_COMMITTED_ADDRESS_CHARS) {
                value = value.substring(0, MAX_COMMITTED_ADDRESS_CHARS).trim();
            }
            return value.isEmpty() ? null : value;
        }
        return null;
    }

    /** True for the layers that speak this wire. */
    public static boolean usesText(LayerKind layer) {
        return layer == LayerKind.MEANING;
    }

    /** The user turn for {@code layer}: numbered text for Meaning, the JSON contract otherwise. */
    public static String userTurn(AiProviderRequest request, LayerKind layer) {
        if (request == null) return "";
        return usesText(layer) ? render(request) : request.toJson();
    }

    /** Parses a response for {@code layer} into the validator's raw item list. */
    public static List<Object> readItems(String raw, List<AiRequestItem> requested,
                                         LayerKind layer) {
        return usesText(layer) ? read(raw, requested) : AiResponseReader.readItems(raw);
    }

    /**
     * Renders the request as plain text. Byte-stable for the same request: fixed section order,
     * LF line endings, and one source line per item with any internal line break collapsed.
     */
    static String render(AiProviderRequest request) {
        StringBuilder out = new StringBuilder(256 + request.items.size() * 48);
        AiLyricContext context = request.context;
        if (context.title != null || !context.artists.isEmpty() || context.album != null) {
            out.append("Song: ");
            if (context.title != null) out.append(context.title);
            if (!context.artists.isEmpty()) {
                if (context.title != null) out.append(" — ");
                out.append(String.join(", ", context.artists));
            }
            if (context.album != null) out.append(" (").append(context.album).append(')');
            out.append('\n');
        }
        out.append("Target language: ").append(request.target).append('\n');
        if (!request.instructions.isEmpty()) {
            out.append("\nInstructions:\n").append(request.instructions).append('\n');
        }
        if (!request.committedAddress.isEmpty()) {
            out.append("\nCommitted address: ").append(oneLine(request.committedAddress))
                    .append('\n');
        }
        out.append("\nLines:\n");
        boolean multiVoice = hasMultipleVoices(request.items);
        for (int i = 0; i < request.items.size(); i++) {
            AiRequestItem item = request.items.get(i);
            out.append(i + 1).append(". ");
            if (multiVoice) {
                String tag = voiceTag(item.voice);
                if (tag != null) out.append(tag).append(' ');
            }
            out.append(oneLine(item.source)).append('\n');
            if (item.previous != null) {
                out.append("   ").append(DRAFT_PREFIX).append(oneLine(item.previous)).append('\n');
            }
        }
        return out.toString();
    }

    /**
     * Maps numbered reply lines onto the requested items.
     *
     * @throws AiProtocolException {@code no_numbered_lines} when nothing in the reply is numbered
     */
    static List<Object> read(String raw, List<AiRequestItem> requested) {
        String body = AiResponseReader.stripSingleFence(raw);
        if (body.startsWith("{")) return AiResponseReader.readItems(body);
        int size = requested == null ? 0 : requested.size();
        Map<Integer, StringBuilder> texts = new LinkedHashMap<>();
        Set<Integer> duplicated = new HashSet<>();
        Integer current = null;
        boolean numbered = false;
        for (String line : body.split("\n", -1)) {
            Matcher match = NUMBERED.matcher(line);
            if (match.matches()) {
                numbered = true;
                int number = Integer.parseInt(match.group(1));
                if (number < 1 || number > size) {
                    current = null;
                    continue;
                }
                if (texts.containsKey(number)) duplicated.add(number);
                texts.put(number, new StringBuilder(AiText.trim(match.group(2))));
                current = number;
                continue;
            }
            String trimmed = AiText.trim(line);
            if (trimmed.isEmpty() || trimmed.startsWith("```")) {
                current = null;
                continue;
            }
            if (current == null
                    || trimmed.regionMatches(true, 0, DRAFT_PREFIX.trim(), 0,
                            DRAFT_PREFIX.trim().length())) {
                continue;
            }
            StringBuilder text = texts.get(current);
            if (text.length() > 0) text.append(' ');
            text.append(trimmed);
        }
        if (!numbered) throw new AiProtocolException("no_numbered_lines");

        boolean multiVoice = hasMultipleVoices(requested);
        List<Object> items = new ArrayList<>(texts.size());
        for (Map.Entry<Integer, StringBuilder> entry : texts.entrySet()) {
            if (duplicated.contains(entry.getKey())) continue;
            AiRequestItem req = requested.get(entry.getKey() - 1);
            String value = entry.getValue().toString();
            if (multiVoice && req.voice != null) {
                value = stripEchoedVoiceTag(value, req.source);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", req.id);
            item.put("t", value);
            items.add(item);
        }
        return items;
    }

    /**
     * Strips an echoed layout voice tag ({@code (A)}, {@code (B)}, {@code (BG)}, or bracketed
     * equivalents) from a multi-voice reply line unless the source line itself starts with one.
     * A bare echoed tag with no translation collapses to empty so the validator catches it.
     */
    private static String stripEchoedVoiceTag(String value, String source) {
        String trimmedSource = AiText.trim(AiText.nz(source));
        if (ECHOED_VOICE_PREFIX.matcher(trimmedSource).matches()) return value;
        Matcher match = ECHOED_VOICE_PREFIX.matcher(AiText.trim(value));
        if (!match.matches()) return value;
        String rest = match.group(1);
        return rest == null ? "" : AiText.trim(rest);
    }

    private static String oneLine(String value) {
        return AiText.collapseWhitespace(AiText.trim(AiText.nz(value)));
    }
}
