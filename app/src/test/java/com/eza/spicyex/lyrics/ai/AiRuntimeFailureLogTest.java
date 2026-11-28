package com.eza.spicyex.lyrics.ai;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class AiRuntimeFailureLogTest {

    @Test
    public void reportsOnlyTypeAndOwnedFrameForInitializerFailure() {
        NoClassDefFoundError failure = new NoClassDefFoundError(
                "Could not initialize class okhttp3.internal.Util");
        failure.setStackTrace(new StackTraceElement[]{new StackTraceElement(
                "com.eza.spicyex.lyrics.ai.AiHttp", "client", "AiHttp.java", 82)});

        assertEquals("NoClassDefFoundError:at=AiHttp.client",
                AiRuntimeFailureLog.describe(failure));
    }

    @Test
    public void reportsCauseChainWithoutArbitraryMessageText() {
        IllegalStateException cause = new IllegalStateException("token=must-not-appear");
        ExceptionInInitializerError failure = new ExceptionInInitializerError(cause);
        cause.setStackTrace(new StackTraceElement[0]);
        failure.setStackTrace(new StackTraceElement[0]);

        assertEquals("ExceptionInInitializerError>IllegalStateException",
                AiRuntimeFailureLog.describe(failure));
    }

    @Test
    public void reportsCredentialStoreAndKeystoreCipherFramesInSettingsPackage() {
        RuntimeException credFailure = new RuntimeException("secret-key");
        credFailure.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("com.eza.spicyex.settings.SettingsStore", "get", "SettingsStore.java", 227),
                new StackTraceElement("com.eza.spicyex.settings.AiCredentialStore", "load", "AiCredentialStore.java", 48)});

        assertEquals("RuntimeException:at=AiCredentialStore.load",
                AiRuntimeFailureLog.describe(credFailure));

        IllegalStateException cipherFailure = new IllegalStateException("cipher-detail");
        cipherFailure.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("com.eza.spicyex.settings.AiKeystoreCipher$Compat", "decrypt", "AiKeystoreCipher.java", 91)});

        assertEquals("IllegalStateException:at=AiKeystoreCipher$Compat.decrypt",
                AiRuntimeFailureLog.describe(cipherFailure));
    }
}
