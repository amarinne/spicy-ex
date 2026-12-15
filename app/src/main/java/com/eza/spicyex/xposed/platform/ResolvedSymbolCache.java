package com.eza.spicyex.xposed.platform;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.function.Predicate;

/** Small, build-scoped symbol records. Only completed discoveries are persisted. */
public final class ResolvedSymbolCache {
    public interface Discovery<T> { T run() throws Exception; }
    private static final String ABSENT = "<absent>";
    private final File file;
    private final ClassLoader loader;
    private final Properties records = new Properties();
    private final Object scanLock = new Object();
    private final java.util.concurrent.atomic.AtomicInteger hits = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger misses = new java.util.concurrent.atomic.AtomicInteger();
    final String generation;

    public ResolvedSymbolCache(File file, String identity, ClassLoader loader) {
        generation = Integer.toHexString(identity.hashCode());
        this.file = file;
        this.loader = loader;
        try {
            if (file != null && file.length() <= 256 * 1024) {
                try (FileInputStream input = new FileInputStream(file)) { records.load(input); }
            }
        } catch (IOException | IllegalArgumentException | SecurityException ignored) {
            records.clear();
        }
        if (!identity.equals(records.getProperty("identity"))) records.clear();
        records.setProperty("identity", identity);
    }

    private interface Decode<T> { T read(String record) throws ReflectiveOperationException; }

    // Warm readers only touch Properties. A concurrent miss rechecks after the scan owner finishes.
    private <T> T lookup(String key, Decode<T> decode, Discovery<T> discover) throws Exception {
        String saved = records.getProperty(key);
        if (saved != null) {
            try {
                T result = decode.read(saved);
                hits.incrementAndGet();
                trace(key, "cache", saved, null);
                return result;
            } catch (ReflectiveOperationException | LinkageError | SecurityException ignored) {
                // Remove only the exact rejected value under the scan lock.
            }
        }
        synchronized (scanLock) {
            if (!java.util.Objects.equals(saved, records.getProperty(key))) return lookup(key, decode, discover);
            if (saved != null) {
                records.remove(key);
                save();
            }
            misses.incrementAndGet();
            try {
                T result = discover.run();
                String record = records.getProperty(key);
                if (record != null) save();
                trace(key, "scan", record, record == null ? "preflight_rejected" : null);
                return result;
            } catch (Exception | LinkageError error) {
                trace(key, "scan", null, "query_error");
                throw error;
            }
        }
    }

    private void trace(String key, String source, String record, String status) {
        if (status == null) status = record.isEmpty() || ABSENT.equals(record) || "false".equals(record)
                ? "no_match" : "resolved";
        String descriptor = record == null || record.isEmpty() ? "-" : record.replace('\n', ',');
        XpLog.log("[SpotifyPlus] dexkit_family host=spotify generation=" + generation
                + " family=" + key.replaceAll("\\s", "_") + " source=" + source + " status=" + status
                + " descriptor=" + descriptor);
    }

    private Class<?> loadClass(String name) throws ClassNotFoundException {
        Class<?> cls = Class.forName(name, false, loader);
        if (cls.getDeclaredMethods() == null) throw new ClassNotFoundException(name);
        return cls;
    }

    public List<Class<?>> classes(String key, Discovery<List<String>> discover) throws Exception {
        String recordKey = "classes." + key;
        return lookup(recordKey, saved -> {
            List<Class<?>> result = new ArrayList<>();
            if (!saved.isEmpty()) for (String name : saved.split("\n", -1)) result.add(loadClass(name));
            return result;
        }, () -> {
            List<String> names = discover.run();
            List<Class<?>> result = new ArrayList<>();
            for (String name : names) {
                try { result.add(loadClass(name)); }
                catch (ReflectiveOperationException | LinkageError | SecurityException ignored) { }
            }
            // Keep usable candidates but retry incomplete class loading on the next startup.
            if (result.size() == names.size()) records.setProperty(recordKey, String.join("\n", names));
            return result;
        });
    }

    public boolean flag(String key, Discovery<Boolean> discover) throws Exception {
        String recordKey = "flag." + key;
        return lookup(recordKey, saved -> {
            if (!"true".equals(saved) && !"false".equals(saved)) throw new ReflectiveOperationException();
            return Boolean.parseBoolean(saved);
        }, () -> {
            boolean value = Boolean.TRUE.equals(discover.run());
            records.setProperty(recordKey, Boolean.toString(value));
            return value;
        });
    }

    public Method optionalMethod(String key, Discovery<Method> discover) throws Exception {
        return optionalMethod(key, method -> true, discover);
    }

    public Method optionalMethod(String key, Predicate<Method> usable, Discovery<Method> discover) throws Exception {
        return resolveMethod(key, usable, discover, true);
    }

    public Method method(String key, Discovery<Method> discover) throws Exception {
        return method(key, method -> true, discover);
    }

    public Method method(String key, Predicate<Method> usable, Discovery<Method> discover) throws Exception {
        return resolveMethod(key, usable, discover, false);
    }

    private Method resolveMethod(String key, Predicate<Method> usable, Discovery<Method> discover,
                                 boolean optional) throws Exception {
        String recordKey = "method." + key;
        return lookup(recordKey, saved -> {
            if (optional && ABSENT.equals(saved)) return null;
            int split = saved.indexOf('|');
            if (split > 0) {
                Class<?> owner = Class.forName(saved.substring(0, split), false, loader);
                for (Method method : owner.getDeclaredMethods()) {
                    if (signature(method).equals(saved) && usable.test(method)) return method;
                }
            }
            throw new NoSuchMethodException(key);
        }, () -> {
            Method result = discover.run();
            if (result == null && optional) records.setProperty(recordKey, ABSENT);
            else if (result != null && usable.test(result)) records.setProperty(recordKey, signature(result));
            else if (optional) return null;
            else throw new NoSuchMethodException(key);
            return result;
        });
    }

    public static String signature(Method method) {
        StringBuilder value = new StringBuilder(method.getDeclaringClass().getName())
                .append('|').append(method.getName()).append('|').append(method.getReturnType().getName())
                .append('|').append(method.getModifiers());
        for (Class<?> type : method.getParameterTypes()) value.append('|').append(type.getName());
        return value.toString();
    }

    private void save() {
        if (file == null) return;
        File temporary = null;
        try {
            File parent = file.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) return;
            temporary = File.createTempFile("symbols-", ".tmp", parent);
            try (FileOutputStream output = new FileOutputStream(temporary)) { records.store(output, null); }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | SecurityException ignored) {
            // Cache storage is optional; resolved runtime symbols remain usable.
        } finally {
            if (temporary != null) temporary.delete();
        }
    }

    public String stats() { return "hits=" + hits + " misses=" + misses; }
}
