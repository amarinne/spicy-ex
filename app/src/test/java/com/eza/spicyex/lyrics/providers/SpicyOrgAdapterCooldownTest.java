package com.eza.spicyex.lyrics.providers;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.catalog.ProviderFailure;
import com.eza.spicyex.lyrics.catalog.SpicyOrgAccessState;
import com.eza.spicyex.lyrics.catalog.SpicyOrgKeyStore;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public class SpicyOrgAdapterCooldownTest {
    private final FakeAndroidContext context = new FakeAndroidContext();

    @Before public void clearProcessCooldown() throws Exception {
        for (String name : new String[] {"cooldownEpoch", "cooldownUntilMs"}) {
            java.lang.reflect.Field field = SpicyOrgAdapter.class.getDeclaredField(name);
            field.setAccessible(true);
            field.setLong(null, -1L);
        }
    }

    private void rotate(long epoch) {
        context.getSharedPreferences("SpotifyPlusSpicyOrgKeyState", 0)
                .edit().putLong("epoch", epoch).apply();
    }

    @Test public void rotatedKeyUsesItsOwnDeadline() {
        rotate(101);
        SpicyOrgAdapter.recordCooldown(context, 101, 3600, 1000);
        rotate(102);
        assertFalse(SpicyOrgAdapter.cooldownActive(102, 1000));
        SpicyOrgAdapter.recordCooldown(context, 102, 50, 1000);
        assertTrue(SpicyOrgAdapter.cooldownActive(102, 50999));
        assertFalse(SpicyOrgAdapter.cooldownActive(102, 51000));
    }

    @Test public void retiredResponseCannotReplaceCurrentCooldown() {
        rotate(201);
        rotate(202);
        SpicyOrgAdapter.recordCooldown(context, 202, 50, 1000);
        SpicyOrgAdapter.recordCooldown(context, 201, 3600, 2000);
        assertTrue(SpicyOrgAdapter.cooldownActive(202, 3000));
        assertFalse(SpicyOrgAdapter.cooldownActive(201, 3000));
        assertFalse(SpicyOrgAdapter.cooldownActive(202, 51000));
    }

    @Test public void retiredResponseCannotCreateCooldownBeforeCurrentResponse() {
        rotate(301);
        rotate(302);
        SpicyOrgAdapter.recordCooldown(context, 301, 3600, 1000);
        assertFalse(SpicyOrgAdapter.cooldownActive(301, 2000));
        assertFalse(SpicyOrgAdapter.cooldownActive(302, 2000));
    }

    @Test public void sameKeyExtendsButNeverShortensCooldown() {
        rotate(401);
        SpicyOrgAdapter.recordCooldown(context, 401, 50, 1000);
        SpicyOrgAdapter.recordCooldown(context, 401, 50, 2000);
        SpicyOrgAdapter.recordCooldown(context, 401, 1, 3000);
        assertTrue(SpicyOrgAdapter.cooldownActive(401, 51999));
        assertFalse(SpicyOrgAdapter.cooldownActive(401, 52000));
    }

    @Test public void recoveryListenerAndKeyChangedFailureNeverHoldKeyStoreLock() throws Exception {
        String trackId = "1234567890123456789012";
        SpotifyTrack track = new SpotifyTrack("Song", "Artist", "Album",
                "spotify:track:" + trackId, 0, "", 0, null, 180000, false);
        String validBody = "{\"Status\":200,\"Type\":\"object\",\"Body\":{\"id\":\"" + trackId + "\"}}";
        LyricsRepository.Parser stubParser = new LyricsRepository.Parser() {
            @Override public LyricsDocument parseSpicyLyrics(android.content.Context ctx,
                                                             SpotifyTrack t, String raw, boolean fromCache) {
                LyricsDocument doc = new LyricsDocument();
                doc.trackId = trackId;
                doc.type = "Line";
                doc.fetchSource = "spicy_org";
                doc.provider = "Spicy Lyrics";
                LyricsLine line = new LyricsLine();
                line.text = "Hello";
                line.startMs = 1000;
                line.endMs = 3000;
                doc.lines.add(line);
                return doc;
            }
            @Override public LyricsDocument parseLrclibLyrics(android.content.Context ctx, SpotifyTrack t, String body) { return null; }
            @Override public LyricsDocument parseAmllTtml(android.content.Context ctx, SpotifyTrack t, String ttml) { return null; }
            @Override public LyricsDocument parseNeteaseLyrics(android.content.Context ctx, SpotifyTrack t, String body) { return null; }
            @Override public LyricsDocument parseNeteaseWordLyrics(android.content.Context ctx, SpotifyTrack t, String body) { return null; }
            @Override public LyricsDocument parseQqMusicLyrics(android.content.Context ctx, SpotifyTrack t, String body) { return null; }
            @Override public LyricsDocument parseQqWordLyrics(android.content.Context ctx, SpotifyTrack t, String rawResponse) { return null; }
        };

        // 1. Recovery response must invoke SpicyOrgAccessState listeners without holding SpicyOrgKeyStore.class.
        rotate(501);
        SpicyOrgAccessState.RequestTicket terminated = SpicyOrgAccessState.beginRequest(context, false);
        assertTrue(SpicyOrgAccessState.terminate(context, terminated, "key_revoked"));
        AtomicBoolean listenerCalled = new AtomicBoolean();
        AtomicBoolean listenerHeldLock = new AtomicBoolean();
        Runnable listener = () -> {
            listenerCalled.set(true);
            listenerHeldLock.set(Thread.holdsLock(SpicyOrgKeyStore.class));
        };
        SpicyOrgAccessState.addListener(listener);
        try {
            OkHttpClient okHttp = new OkHttpClient.Builder()
                    .addInterceptor(chain -> new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(validBody, MediaType.parse("application/json")))
                            .build())
                    .build();
            SpicyOrgAdapter adapter = new SpicyOrgAdapter(okHttp, stubParser, ctx -> "sl_pk_valid");
            CountDownLatch recovered = new CountDownLatch(1);
            adapter.fetchForAccessCheck(context, track, new LyricsRepository.ResultCallback() {
                @Override public void onSuccess(LyricsDocument document) { recovered.countDown(); }
                @Override public void onError(String error) { recovered.countDown(); }
            });
            assertTrue(recovered.await(5, TimeUnit.SECONDS));
            assertTrue("recovery must notify SpicyOrgAccessState listeners", listenerCalled.get());
            assertFalse("listener must never run while holding SpicyOrgKeyStore.class",
                    listenerHeldLock.get());
        } finally {
            SpicyOrgAccessState.removeListener(listener);
        }

        // 2. Key-rotated failure callback must not hold SpicyOrgKeyStore.class.
        rotate(601);
        OkHttpClient rotatingHttp = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    rotate(602);
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(validBody, MediaType.parse("application/json")))
                            .build();
                })
                .build();
        SpicyOrgAdapter rotatingAdapter = new SpicyOrgAdapter(rotatingHttp, stubParser, ctx -> "sl_pk_valid");
        CountDownLatch failed = new CountDownLatch(1);
        AtomicBoolean failureCalled = new AtomicBoolean();
        AtomicBoolean failureHeldLock = new AtomicBoolean();
        rotatingAdapter.fetch(context, track, new LyricsRepository.ResultCallback() {
            @Override public void onSuccess(LyricsDocument document) { failed.countDown(); }
            @Override public void onError(String error) { failed.countDown(); }
            @Override public void onFailure(ProviderFailure failure) {
                failureCalled.set(true);
                failureHeldLock.set(Thread.holdsLock(SpicyOrgKeyStore.class));
                failed.countDown();
            }
        });
        assertTrue(failed.await(5, TimeUnit.SECONDS));
        assertTrue("key rotation during request must fail", failureCalled.get());
        assertFalse("onFailure callback must never run while holding SpicyOrgKeyStore.class",
                failureHeldLock.get());
    }
}
