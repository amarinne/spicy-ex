package com.eza.spicyex.lyrics.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.eza.spicyex.lyrics.session.LayerKind;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The model writes numbered text; the harness owns which row each line belongs to. */
public class AiTextWireTest {

    private static final List<AiRequestItem> ITEMS = Arrays.asList(
            new AiRequestItem("r0#a", AiLineClass.ORDINARY, null, "故事的小黃花", null),
            new AiRequestItem("r1#b", AiLineClass.ORDINARY, null, "從出生那年就飄著", null),
            new AiRequestItem("r2#c", AiLineClass.ADLIB, null, "oh oh", null));

    private static Map<String, String> read(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Object item : AiTextWire.readItems(raw, ITEMS, LayerKind.MEANING)) {
            Map<?, ?> map = (Map<?, ?>) item;
            out.put((String) map.get("id"), (String) map.get("t"));
        }
        return out;
    }

    @Test
    public void numbersMapToRowsInRequestOrder() {
        Map<String, String> rows = read("1. The little yellow flower\n2. Drifting since I was born\n3. oh oh");
        assertEquals("The little yellow flower", rows.get("r0#a"));
        assertEquals("Drifting since I was born", rows.get("r1#b"));
        assertEquals("oh oh", rows.get("r2#c"));
    }

    @Test
    public void preambleFencesBoldNumbersAndWrappedLinesAreTolerated() {
        Map<String, String> rows = read("Here is the translation:\n```\n**1.** The little\n"
                + "   yellow flower\n\n2) Drifting\n```");
        assertEquals("The little yellow flower", rows.get("r0#a"));
        assertEquals("Drifting", rows.get("r1#b"));
        assertFalse(rows.containsKey("r2#c"));
    }

    @Test
    public void unknownNumbersAreIgnoredAndRepeatedNumbersDropTheirRow() {
        Map<String, String> rows = read("1. one\n1. again\n2. two\n9. stray");
        assertFalse("an ambiguous row is re-asked, not guessed", rows.containsKey("r0#a"));
        assertEquals("two", rows.get("r1#b"));
        assertEquals(1, rows.size());
    }

    @Test
    public void anEchoedDraftLineIsNotAppendedToTheTranslation() {
        assertEquals("one", read("1. one\n   draft: uno").get("r0#a"));
    }

    @Test
    public void aJsonReplyIsStillRead() {
        assertEquals("one", read("{\"items\":[{\"id\":\"r0#a\",\"t\":\"one\"}]}").get("r0#a"));
    }

    @Test
    public void aReplyWithoutNumberedLinesIsAProtocolFailure() {
        try {
            read("I cannot help with that.");
            fail();
        } catch (AiProtocolException expected) {
            assertEquals("no_numbered_lines", expected.getMessage());
        }
    }

    @Test
    public void theRequestIsPlainNumberedTextWithSongDetailsAndDrafts() {
        AiProviderRequest request = new AiProviderRequest(
                new AiLyricContext("晴天", Arrays.asList("Jay Chou"), "葉惠美"), "en", "Keep it close.",
                Arrays.asList(ITEMS.get(0),
                        new AiRequestItem("r1#b", AiLineClass.ORDINARY, null, "line\ntwo", "draft")));
        String text = AiTextWire.userTurn(request, LayerKind.MEANING);
        assertEquals("Song: 晴天 — Jay Chou (葉惠美)\nTarget language: en\n\nInstructions:\n"
                + "Keep it close.\n\nLines:\n1. 故事的小黃花\n2. line two\n   draft: draft\n", text);
        assertTrue(AiTextWire.userTurn(request, LayerKind.SOUND).startsWith("{\"context\""));
    }

    @Test
    public void multiVoiceRequestsEmitLayoutPrefixesAndSingleVoiceRequestsStayPlain() {
        List<AiRequestItem> solo = Arrays.asList(
                new AiRequestItem("r0#a", AiLineClass.ORDINARY, AiVoiceHint.PRIMARY, "First", null),
                new AiRequestItem("r1#b", AiLineClass.ORDINARY, AiVoiceHint.PRIMARY, "Second", null));
        String soloTurn = AiTextWire.userTurn(
                new AiProviderRequest(AiLyricContext.EMPTY, "ja", "", solo), LayerKind.MEANING);
        assertEquals("Target language: ja\n\nLines:\n1. First\n2. Second\n", soloTurn);

        List<AiRequestItem> duet = Arrays.asList(
                new AiRequestItem("r0#a", AiLineClass.ORDINARY, AiVoiceHint.PRIMARY, "Je suis venu", null),
                new AiRequestItem("r1#b", AiLineClass.ORDINARY, AiVoiceHint.ALTERNATE, "Ta Valentine", null),
                new AiRequestItem("r2#c", AiLineClass.ADLIB, AiVoiceHint.BACKGROUND, "oh oh", null));
        String duetTurn = AiTextWire.userTurn(
                new AiProviderRequest(AiLyricContext.EMPTY, "ja", "", duet), LayerKind.MEANING);
        assertEquals("Target language: ja\n\nLines:\n"
                + "1. (A) Je suis venu\n2. (B) Ta Valentine\n3. (BG) oh oh\n", duetTurn);
    }

    @Test
    public void echoedVoiceTagsAreStrippedOnlyOnMultiVoiceReplies() {
        List<AiRequestItem> duet = Arrays.asList(
                new AiRequestItem("r0#a", AiLineClass.ORDINARY, AiVoiceHint.PRIMARY, "Je suis venu", null),
                new AiRequestItem("r1#b", AiLineClass.ORDINARY, AiVoiceHint.ALTERNATE, "Ta Valentine", null),
                new AiRequestItem("r2#c", AiLineClass.ORDINARY, AiVoiceHint.ALTERNATE, "(B) literal", null),
                new AiRequestItem("r3#d", AiLineClass.ORDINARY, AiVoiceHint.ALTERNATE, "bare echo", null));
        Map<String, String> out = new LinkedHashMap<>();
        for (Object item : AiTextWire.readItems(
                "Address: A=俺/君, B=私/あなた\n1. (A) 俺は来た\n2. [B] あなたのバレンタイン\n"
                        + "3. (B) 文字通り\n4. (B)\n", duet, LayerKind.MEANING)) {
            Map<?, ?> map = (Map<?, ?>) item;
            out.put((String) map.get("id"), (String) map.get("t"));
        }
        assertEquals("俺は来た", out.get("r0#a"));
        assertEquals("あなたのバレンタイン", out.get("r1#b"));
        assertEquals("(B) 文字通り", out.get("r2#c"));
        assertEquals("", out.get("r3#d"));

        // Single-voice songs never strip genuine parenthesized text.
        Map<String, String> soloOut = read("1. (A) genuine chorus note");
        assertEquals("(A) genuine chorus note", soloOut.get("r0#a"));
    }

    @Test
    public void addressLineIsExtractedBeforeLineOneAndRenderedAsCommittedAddress() {
        assertEquals("A=anh/em, B=em/anh", AiTextWire.readAddressLine(
                "**Address:** A=anh/em, B=em/anh\n1. Một dòng\n2. Hai dòng"));
        assertEquals("私 → あなた", AiTextWire.readAddressLine(
                "Address：私 → あなた\n1. 最初の行"));
        assertEquals(null, AiTextWire.readAddressLine("1. First\nAddress: too late\n2. Second"));
        assertEquals(null, AiTextWire.readAddressLine("{\"items\":[{\"id\":\"r0#a\",\"t\":\"hi\"}]}"));

        AiProviderRequest plain = new AiProviderRequest(AiLyricContext.EMPTY, "vi", "", ITEMS);
        AiProviderRequest committed = new AiProviderRequest(
                AiLyricContext.EMPTY, "vi", "", ITEMS, "anh → em (romantic ballad)");
        assertEquals("toJson stays byte-identical regardless of committedAddress",
                plain.toJson(), committed.toJson());
        String wire = AiTextWire.userTurn(committed, LayerKind.MEANING);
        assertTrue(wire.contains("\nCommitted address: anh → em (romantic ballad)\n\nLines:\n"));
    }

    @Test
    public void trailingNotesAfterBlankLineOrClosingFenceAreNotGluedOntoLastRow() {
        Map<String, String> afterBlank = read(
                "1. Hello\n2. World\n\nNote: kept chorus consistent.");
        assertEquals("Hello", afterBlank.get("r0#a"));
        assertEquals("World", afterBlank.get("r1#b"));

        Map<String, String> afterFence = read(
                "```\n1. Hello\n```\nHope this helps!");
        assertEquals("Hello", afterFence.get("r0#a"));
        assertEquals(1, afterFence.size());
    }
}
