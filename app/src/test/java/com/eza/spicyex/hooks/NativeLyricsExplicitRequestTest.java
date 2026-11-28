package com.eza.spicyex.hooks;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.xposed.platform.XpHooks;
import io.github.libxposed.api.XposedInterface;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Test;

/** Verifies structural color-lyrics endpoint selection, argument marshalling, and service adoption. */
public class NativeLyricsExplicitRequestTest {
    @Retention(RetentionPolicy.RUNTIME)
    @interface PathAlias {
        String value();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface QueryAlias {
        String value();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface NotNullAlias {
        String value() default "";
    }

    static class FakeSingle { }

    interface LegacyColorLyricsApi {
        FakeSingle fetch(String trackId, boolean vocalRemoval, String clientLanguage, boolean preview);
    }

    interface Spotify922ColorLyricsApi {
        FakeSingle b(
                @NotNullAlias("") @PathAlias("trackId") String str,
                @QueryAlias("vocalRemoval") boolean z,
                @QueryAlias("clientLanguage") String str2,
                @QueryAlias("preview") boolean z2,
                @QueryAlias("prototype") Boolean bool);
    }

    interface ReorderedColorLyricsApi {
        FakeSingle fetch(
                @QueryAlias("clientLanguage") String language,
                @QueryAlias("prototype") Boolean prototype,
                @PathAlias("trackId") String trackId,
                @QueryAlias("preview") boolean preview);
    }

    interface IncompatibleColorLyricsApi {
        String wrongReturnType(@PathAlias("trackId") String trackId);
        FakeSingle unsupportedPrimitive(@PathAlias("trackId") String trackId, int version);
        FakeSingle unsupportedObject(@PathAlias("trackId") String trackId, Object payload);
        FakeSingle noArgs();
    }

    static final class FakeLyricsService {
        static void helperStatic() { }
        FakeSingle load(String uri) { return new FakeSingle(); }
        FakeSingle refresh(String uri, String lang) { return new FakeSingle(); }
    }

    @After
    public void tearDown() {
        XpHooks.unhookAll();
    }

    @Test
    public void selectsAndInvokesLegacyFourParamSignature() throws Exception {
        Method legacy = LegacyColorLyricsApi.class.getDeclaredMethod(
                "fetch", String.class, boolean.class, String.class, boolean.class);
        Method selected = NativeLyricsCaptureHook.selectColorLyricsEndpoint(
                Collections.singletonList(legacy), FakeSingle.class);
        assertEquals(legacy, selected);

        Object[] args = NativeLyricsCaptureHook.buildColorLyricsArgs(selected, "track123", "en");
        assertArrayEquals(new Object[]{"track123", Boolean.FALSE, "en", Boolean.FALSE}, args);

        AtomicReference<Object[]> received = new AtomicReference<>();
        FakeSingle sentinel = new FakeSingle();
        LegacyColorLyricsApi proxy = (LegacyColorLyricsApi) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{LegacyColorLyricsApi.class},
                (p, m, a) -> {
                    received.set(a);
                    return sentinel;
                });
        assertSame(sentinel, selected.invoke(proxy, args));
        assertArrayEquals(new Object[]{"track123", Boolean.FALSE, "en", Boolean.FALSE}, received.get());
    }

    @Test
    public void selectsAndInvokesSpotify922FiveParamSignatureWithNullPrototype() throws Exception {
        Method current = Spotify922ColorLyricsApi.class.getDeclaredMethod(
                "b", String.class, boolean.class, String.class, boolean.class, Boolean.class);
        Method badReturn = IncompatibleColorLyricsApi.class.getDeclaredMethod(
                "wrongReturnType", String.class);
        Method badPrimitive = IncompatibleColorLyricsApi.class.getDeclaredMethod(
                "unsupportedPrimitive", String.class, int.class);

        Method selected = NativeLyricsCaptureHook.selectColorLyricsEndpoint(
                Arrays.asList(badReturn, badPrimitive, current), FakeSingle.class);
        assertEquals(current, selected);

        Object[] args = NativeLyricsCaptureHook.buildColorLyricsArgs(selected, "6rqhFgbbKwnb9MLmUQDhG6", "vi");
        assertNotNull(args);
        assertEquals(5, args.length);
        assertArrayEquals(new Object[]{"6rqhFgbbKwnb9MLmUQDhG6", Boolean.FALSE, "vi", Boolean.FALSE, null}, args);

        AtomicReference<Object[]> received = new AtomicReference<>();
        FakeSingle sentinel = new FakeSingle();
        Spotify922ColorLyricsApi proxy = (Spotify922ColorLyricsApi) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{Spotify922ColorLyricsApi.class},
                (p, m, a) -> {
                    received.set(a);
                    return sentinel;
                });
        assertSame(sentinel, selected.invoke(proxy, args));
        assertArrayEquals(
                new Object[]{"6rqhFgbbKwnb9MLmUQDhG6", Boolean.FALSE, "vi", Boolean.FALSE, null},
                received.get());
    }

    @Test
    public void marshalsReorderedAnnotatedParametersByRetrofitAnnotationValue() throws Exception {
        Method reordered = ReorderedColorLyricsApi.class.getDeclaredMethod(
                "fetch", String.class, Boolean.class, String.class, boolean.class);
        assertTrue(NativeLyricsCaptureHook.isEligibleColorLyricsEndpoint(reordered, FakeSingle.class));

        Object[] args = NativeLyricsCaptureHook.buildColorLyricsArgs(reordered, "abc999", "ja");
        assertArrayEquals(new Object[]{"ja", null, "abc999", Boolean.FALSE}, args);
    }

    @Test
    public void rejectsEmptyOrIncompatibleEndpointsWithoutThrowing() throws Exception {
        assertNull(NativeLyricsCaptureHook.selectColorLyricsEndpoint(
                Collections.emptyList(), FakeSingle.class));
        Method wrongReturn = IncompatibleColorLyricsApi.class.getDeclaredMethod(
                "wrongReturnType", String.class);
        Method badPrimitive = IncompatibleColorLyricsApi.class.getDeclaredMethod(
                "unsupportedPrimitive", String.class, int.class);
        Method badObject = IncompatibleColorLyricsApi.class.getDeclaredMethod(
                "unsupportedObject", String.class, Object.class);
        Method noArgs = IncompatibleColorLyricsApi.class.getDeclaredMethod("noArgs");

        assertFalse(NativeLyricsCaptureHook.isEligibleColorLyricsEndpoint(wrongReturn, FakeSingle.class));
        assertFalse(NativeLyricsCaptureHook.isEligibleColorLyricsEndpoint(badPrimitive, FakeSingle.class));
        assertFalse(NativeLyricsCaptureHook.isEligibleColorLyricsEndpoint(badObject, FakeSingle.class));
        assertFalse(NativeLyricsCaptureHook.isEligibleColorLyricsEndpoint(noArgs, FakeSingle.class));
        assertNull(NativeLyricsCaptureHook.selectColorLyricsEndpoint(
                Arrays.asList(wrongReturn, badPrimitive, badObject, noArgs), FakeSingle.class));
    }

    @Test
    public void adoptsPreExistingServiceInstanceOnMethodCallAndRefreshesOnNewerInstance() throws Throwable {
        Map<Executable, XposedInterface.Hooker> hooks = new LinkedHashMap<>();
        attachFakeXposed(hooks);

        NativeLyricsCaptureHook hook = new NativeLyricsCaptureHook(
                getClass().getClassLoader(), null, null, null, null);
        hook.installServiceCaptureHooks(FakeLyricsService.class);

        Constructor<FakeLyricsService> ctor = FakeLyricsService.class.getDeclaredConstructor();
        Method load = FakeLyricsService.class.getDeclaredMethod("load", String.class);
        Method refresh = FakeLyricsService.class.getDeclaredMethod("refresh", String.class, String.class);
        Method staticHelper = FakeLyricsService.class.getDeclaredMethod("helperStatic");

        assertTrue(hooks.containsKey(ctor));
        assertTrue(hooks.containsKey(load));
        assertTrue(hooks.containsKey(refresh));
        assertFalse(hooks.containsKey(staticHelper));
        assertNull(hook.capturedSpotifyLyricsService());

        // Simulate a service constructed before hooks installed: first method call adopts it.
        FakeLyricsService preExisting = new FakeLyricsService();
        hooks.get(load).intercept(chainFor(load, preExisting, preExisting, "spotify:track:1"));
        assertSame(preExisting, hook.capturedSpotifyLyricsService());

        // Repeated call on the same instance keeps it cleanly.
        hooks.get(refresh).intercept(chainFor(refresh, preExisting, preExisting, "spotify:track:2", "en"));
        assertSame(preExisting, hook.capturedSpotifyLyricsService());

        // Later constructor creates a newer service instance and replaces the captured reference.
        FakeLyricsService newer = new FakeLyricsService();
        hooks.get(ctor).intercept(chainFor(ctor, null, newer));
        assertSame(newer, hook.capturedSpotifyLyricsService());
    }

    private static void attachFakeXposed(Map<Executable, XposedInterface.Hooker> hooks) {
        XpHooks.unhookAll();
        ClassLoader cl = NativeLyricsExplicitRequestTest.class.getClassLoader();
        XpHooks.attach((XposedInterface) Proxy.newProxyInstance(
                cl,
                new Class<?>[]{XposedInterface.class},
                (proxy, method, args) -> {
                    if ("hook".equals(method.getName())) {
                        Executable target = (Executable) args[0];
                        return Proxy.newProxyInstance(
                                cl,
                                new Class<?>[]{XposedInterface.HookBuilder.class},
                                (builder, builderMethod, builderArgs) -> {
                                    switch (builderMethod.getName()) {
                                        case "setPriority":
                                        case "setExceptionMode":
                                        case "setId":
                                            return builder;
                                        case "intercept":
                                            hooks.put(target, (XposedInterface.Hooker) builderArgs[0]);
                                            return Proxy.newProxyInstance(
                                                    cl,
                                                    new Class<?>[]{XposedInterface.HookHandle.class},
                                                    (handle, hMethod, hArgs) -> {
                                                        if ("unhook".equals(hMethod.getName())) return null;
                                                        if ("toString".equals(hMethod.getName())) return "FakeHandle";
                                                        return null;
                                                    });
                                        default:
                                            throw new UnsupportedOperationException(builderMethod.getName());
                                    }
                                });
                    }
                    if ("getApiVersion".equals(method.getName())) return 102;
                    if ("log".equals(method.getName())) return null;
                    throw new UnsupportedOperationException(method.getName());
                }));
    }

    private static XposedInterface.Chain chainFor(
            Executable executable, Object beforeThis, Object afterThis, Object... args) {
        final boolean[] proceeded = {false};
        List<Object> argList = new ArrayList<>(Arrays.asList(args));
        return (XposedInterface.Chain) Proxy.newProxyInstance(
                NativeLyricsExplicitRequestTest.class.getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class},
                (proxy, method, callArgs) -> {
                    switch (method.getName()) {
                        case "getExecutable":
                            return executable;
                        case "getThisObject":
                            return proceeded[0] ? afterThis : beforeThis;
                        case "getArgs":
                            return new ArrayList<>(argList);
                        case "proceed":
                            proceeded[0] = true;
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }
}
