package com.eza.spicyex.lyrics.providers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.session.CanonicalSourceCodec;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** LRC files may list a repeated line once with every timestamp, and may carry inline word tags. */
public class LrcRepeatedTimestampTest {
    private final LyricsParser parser = new LyricsParser((context, doc) -> { });
    private final SpotifyTrack track = new SpotifyTrack("Song", "Artist", "Album",
            "spotify:track:1234567890abcdef123456", 0L, "#000000", 0L, null, 180_000L, true);

    @Test public void repeatedChorusIsSungAtEveryTimestampInSongOrder() {
        assertEquals(Arrays.asList("10000:Verse one", "20500:Chorus", "30000:Verse two", "62250:Chorus"),
                rows(lrclib("[00:10.00]Verse one\\n[00:20.50][01:02.25]Chorus\\n[00:30.00]Verse two")));
    }

    @Test public void neteaseRepeatedLineKeepsItsTranslationAtEveryTimestamp() {
        LyricsDocument doc = parser.parseNeteaseLyrics(new FakeAndroidContext(), track,
                "{\"code\":200,\"lrc\":{\"lyric\":\"[00:10.00]第一句\\n[00:20.50][01:02.25]副歌\"},"
                        + "\"tlyric\":{\"lyric\":\"[00:20.50][01:02.25]Chorus\"}}");
        assertEquals(Arrays.asList("10000:第一句", "20500:副歌", "62250:副歌"), rows(doc));
        assertEquals("Chorus", doc.lines.get(1).providerTranslatedText);
        assertEquals("Chorus", doc.lines.get(2).providerTranslatedText);
    }

    @Test public void repeatedEmptyTimestampEndsEachLineBeforeIt() {
        LyricsDocument doc = lrclib("[00:10.00][01:00.00]Chorus\\n[00:12.00][01:02.00]\\n[00:13.00]Verse");
        assertEquals(Arrays.asList("10000:Chorus", "13000:Verse", "60000:Chorus"), rows(doc));
        assertEquals(12000L, doc.lines.get(0).endMs);
        assertEquals(62000L, doc.lines.get(2).endMs);
    }

    @Test public void inlineWordTagsNeverReachTheScreen() {
        assertEquals(Arrays.asList("10000:Hello there world"),
                rows(lrclib("[00:10.00]<00:10.00>Hello <00:10.40>there <00:11.00>world<00:12.00>")));
    }

    @Test public void colonHundredthsAreATimestamp() {
        assertEquals(Arrays.asList("10340:Hello"), rows(lrclib("[00:10:34]Hello")));
    }

    @Test public void bracketedLyricTextIsNotATimestamp() {
        assertEquals(Arrays.asList("10000:[Chorus] we go"), rows(lrclib("[00:10.00][Chorus] we go")));
    }

    @Test public void aSongSavedBeforeRepeatsWereExpandedIsRepairedOnLoad() {
        LyricsDocument saved = new LyricsDocument();
        saved.trackId = "1234567890abcdef123456";
        saved.type = "Line";
        saved.fetchSource = "netease";
        saved.durationMs = 180_000L;
        saved.lines.add(stored(10000, 20500, "第一句"));
        saved.lines.add(stored(20500, 24000, "[01:02.25]副歌"));
        saved.lines.add(stored(30000, 33500, "第二句"));
        saved.lines.add(stored(33500, 37000, "[01:04.00]"));

        LyricsDocument loaded = CanonicalSourceCodec.decode(CanonicalSourceCodec.encode(
                saved, 1, "", 0L)).document;
        assertEquals(Arrays.asList("10000:第一句", "20500:副歌", "30000:第二句", "62250:副歌"), rows(loaded));
        assertEquals(33500L, loaded.lines.get(2).endMs);
        assertEquals(64000L, loaded.lines.get(3).endMs);
    }

    @Test public void aRepeatNearOrPastTheTrackEndNeverDropsTheSavedSong() {
        for (long storedEnd : new long[]{24000, 0}) {
            LyricsDocument saved = new LyricsDocument();
            saved.type = "Line";
            saved.fetchSource = "netease";
            saved.durationMs = 180_000L;
            LyricsLine chorus = stored(20000, storedEnd, "[02:58.00][03:20.00]副歌");
            chorus.providerTranslatedText = "[02:58.00][03:20.00]Chorus";
            saved.lines.add(chorus);

            CanonicalSourceCodec.Record record = CanonicalSourceCodec.decode(
                    CanonicalSourceCodec.encode(saved, 1, "", 0L));
            assertNotNull("stored end " + storedEnd, record);
            assertEquals(Arrays.asList("20000:副歌", "178000:副歌"), rows(record.document));
            assertEquals(180000L, record.document.lines.get(1).endMs);
            assertEquals("Chorus", record.document.lines.get(1).providerTranslatedText);
        }
    }

    private static LyricsLine stored(long startMs, long endMs, String text) {
        LyricsLine line = new LyricsLine();
        line.startMs = startMs; line.endMs = endMs; line.text = text;
        return line;
    }

    /** The unknown object field sends this payload through the DOM parser. */
    @Test public void aLineWithoutATypeIsSungOnTheDomPathToo() {
        assertEquals(Arrays.asList("1000:Hi"), rows(parser.parseSpicyLyrics(new FakeAndroidContext(), track,
                "{\"Type\":\"Line\",\"Extra\":{},\"Content\":[{\"Text\":\"Hi\",\"StartTime\":1,\"EndTime\":2}]}",
                false)));
    }

    private LyricsDocument lrclib(String synced) {
        return parser.parseLrclibLyrics(new FakeAndroidContext(), track,
                "{\"trackName\":\"Song\",\"artistName\":\"Artist\",\"duration\":180,\"syncedLyrics\":\""
                        + synced + "\"}");
    }

    private static List<String> rows(LyricsDocument doc) {
        List<String> out = new ArrayList<>();
        for (LyricsLine line : doc.lines) out.add(line.startMs + ":" + line.text);
        return out;
    }
}
