package com.eza.spicyex.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.testsupport.FakeAndroidContext;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Regression tests for credential character validation (Bug #2) and Keystore first-use sync (Bug #14). */
public class AiCredentialAndKeystoreTest {

    private static final AiCredentialStore.Cipher IDENTITY_CIPHER = new AiCredentialStore.Cipher() {
        @Override public String encrypt(String plaintext) { return plaintext; }
        @Override public String decrypt(String ciphertext) { return ciphertext; }
        @Override public void clear() { }
    };

    @Test
    public void saveRejectsControlWhitespaceAndNonAsciiCharactersWithoutClobberingExistingKey() {
        FakeAndroidContext context = new FakeAndroidContext();
        AiCredentialStore store = new AiCredentialStore(context, IDENTITY_CIPHER);

        assertTrue(store.save("gemini", "AIzaSy-valid_Key.123456"));
        assertFalse(store.save("gemini", "AIzaSy\u00A0nbsp"));
        assertFalse(store.save("gemini", "AIzaSy\nnewline"));
        assertFalse(store.save("gemini", "AIzaSy\rcarriage"));
        assertFalse(store.save("gemini", "AIzaSy\u200Bzwsp"));
        assertFalse(store.save("gemini", "AIzaSy space"));
        assertFalse(store.save("gemini", "AIzaSy\tTab"));
        assertFalse(store.save("gemini", "AIzaSy-tiếngViệt"));
        assertEquals("rejected saves must leave existing secret untouched",
                "AIzaSy-valid_Key.123456", store.load("gemini"));
    }

    @Test
    public void concurrentFirstUseKeyInitializationGeneratesOnlyOnce() throws Exception {
        final AtomicInteger generates = new AtomicInteger();
        final AtomicReference<SecretKey> stored = new AtomicReference<>();
        final AiKeystoreCipher.KeyBackend backend = new AiKeystoreCipher.KeyBackend() {
            @Override public SecretKey load() {
                return stored.get();
            }

            @Override public SecretKey generate() throws Exception {
                generates.incrementAndGet();
                Thread.sleep(25L);
                SecretKey created = new SecretKeySpec(new byte[16], "AES");
                stored.set(created);
                return created;
            }
        };

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<SecretKey>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return AiKeystoreCipher.key(backend);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            SecretKey first = futures.get(0).get(5, TimeUnit.SECONDS);
            for (Future<SecretKey> future : futures) {
                assertSame("every concurrent caller must receive the same SecretKey",
                        first, future.get(5, TimeUnit.SECONDS));
            }
            assertEquals("first-use key generation must run exactly once", 1, generates.get());
        } finally {
            pool.shutdownNow();
        }
    }
}
