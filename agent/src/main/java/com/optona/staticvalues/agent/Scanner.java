package com.optona.staticvalues.agent;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Finds static strings in the loaded classes and changes them. */
final class Scanner {
    private static final int MAX_VALUE_CHARS = 100_000;
    private static final int MAX_MAP_ENTRIES = 5_000;
    private static final String OWN_PACKAGE = "com.optona.staticvalues.agent.";

    private final Instrumentation inst;
    private final Mem mem;
    private final Link link;

    Scanner(Instrumentation inst, Mem mem, Link link) {
        this.inst = inst;
        this.mem = mem;
        this.link = link;
    }

    /**
     * Sends one {@code row} per match, then {@code done}.
     *
     * @param scope project (classes loaded from directories), app (everything but the JDK) or all
     * @param where key, value or both
     */
    void scan(String req, String scope, String query, String where, boolean matchCase, int limit, boolean maps) throws IOException {
        String q = matchCase ? query : query.toLowerCase(Locale.ROOT);
        boolean inKey = !"value".equals(where);
        boolean inValue = !"key".equals(where);
        Map<ProtectionDomain, String> origins = new IdentityHashMap<ProtectionDomain, String>();
        int sent = 0;
        int classes = 0;
        boolean truncated = false;

        outer:
        for (Class<?> c : inst.getAllLoadedClasses()) {
            try {
                if (c.isArray() || c.isPrimitive() || c.isSynthetic()) continue;
                String name = c.getName();
                if (name.indexOf('/') >= 0 || name.startsWith(OWN_PACKAGE)) continue;
                String origin = origin(c, origins);
                if ("project".equals(scope) && !"project".equals(origin)) continue;
                if ("app".equals(scope) && "jdk".equals(origin)) continue;
                if (!mem.isInitialized(c)) continue;
                classes++;
                String loader = loaderId(c);
                for (Field f : c.getDeclaredFields()) {
                    int mod = f.getModifiers();
                    if (!Modifier.isStatic(mod)) continue;
                    Class<?> type = f.getType();
                    String flags = Modifier.isFinal(mod) ? "f" : "";
                    if (type == String.class) {
                        String value = (String) mem.getStatic(f);
                        String key = name + "." + f.getName();
                        if (!matches(q, matchCase, inKey, inValue, key, value)) continue;
                        if (sent >= limit) {
                            truncated = true;
                            break outer;
                        }
                        row(req, name, loader, f.getName(), "F", "", flags, origin, value);
                        sent++;
                    } else if (maps && Map.class.isAssignableFrom(type)) {
                        Object map = mem.getStatic(f);
                        // Only JDK map implementations: iterating one never runs application code.
                        if (!(map instanceof Map) || map.getClass().getClassLoader() != null) continue;
                        for (Object[] e : snapshot((Map<?, ?>) map)) {
                            String mapKey = (String) e[0];
                            String value = (String) e[1];
                            String key = name + "." + f.getName() + "[" + mapKey + "]";
                            if (!matches(q, matchCase, inKey, inValue, key, value)) continue;
                            if (sent >= limit) {
                                truncated = true;
                                break outer;
                            }
                            row(req, name, loader, f.getName(), "M", mapKey, flags, origin, value);
                            sent++;
                        }
                    }
                }
            } catch (IOException e) {
                throw e;
            } catch (Throwable ignored) {
                // Broken class (missing dependency, concurrent change): skip it.
            }
        }
        link.send("done", req, String.valueOf(sent), truncated ? "1" : "0", String.valueOf(classes));
    }

    /** Entries with a String key and a String value, copied so the map is not held while rows are written. */
    private static List<Object[]> snapshot(Map<?, ?> map) {
        List<Object[]> out = new ArrayList<Object[]>();
        try {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                Object k = e.getKey();
                Object v = e.getValue();
                if (k instanceof String && v instanceof String) {
                    out.add(new Object[]{k, v});
                    if (out.size() >= MAX_MAP_ENTRIES) break;
                }
            }
        } catch (Throwable ignored) {
            // Modified while we were reading: show what we have.
        }
        return out;
    }

    private void row(String req, String className, String loader, String field, String kind, String mapKey,
                     String flags, String origin, String value) throws IOException {
        if (value == null) {
            flags += "n";
        } else if (value.length() > MAX_VALUE_CHARS) {
            flags += "t";
            value = value.substring(0, MAX_VALUE_CHARS);
        }
        link.send("row", req, className, loader, field, kind, mapKey, flags, origin, value);
    }

    private static boolean matches(String q, boolean matchCase, boolean inKey, boolean inValue, String key, String value) {
        if (q.isEmpty()) return true;
        if (inKey && (matchCase ? key : key.toLowerCase(Locale.ROOT)).contains(q)) return true;
        return inValue && value != null && (matchCase ? value : value.toLowerCase(Locale.ROOT)).contains(q);
    }

    private static String loaderId(Class<?> c) {
        ClassLoader loader = c.getClassLoader();
        return loader == null ? "0" : Integer.toHexString(System.identityHashCode(loader));
    }

    private static String origin(Class<?> c, Map<ProtectionDomain, String> cache) {
        if (c.getClassLoader() == null) return "jdk";
        ProtectionDomain pd;
        try {
            pd = c.getProtectionDomain();
        } catch (Throwable t) {
            return "lib";
        }
        if (pd == null) return "lib";
        String known = cache.get(pd);
        if (known != null) return known;
        String origin = "lib";
        CodeSource source = pd.getCodeSource();
        URL url = source == null ? null : source.getLocation();
        if (url == null) {
            String n = c.getName();
            if (n.startsWith("java.") || n.startsWith("javax.") || n.startsWith("jdk.") || n.startsWith("sun.") || n.startsWith("com.sun.")) origin = "jdk";
        } else if ("jrt".equals(url.getProtocol())) {
            origin = "jdk";
        } else if ("file".equals(url.getProtocol()) && url.getPath().endsWith("/")) {
            origin = "project";
        } else if (url.getPath().contains("/jre/lib/")) {
            origin = "jdk";
        }
        cache.put(pd, origin);
        return origin;
    }

    /**
     * @param kind F for a String field, M for a map entry
     * @param mode assign (point the field / map entry at a new String) or inplace (rewrite the existing String object)
     */
    String set(String className, String loader, String fieldName, String kind, String mapKey, String mode, String value) throws Exception {
        Class<?> target = null;
        for (Class<?> c : inst.getAllLoadedClasses()) {
            if (c.getName().equals(className) && loaderId(c).equals(loader)) {
                target = c;
                break;
            }
        }
        if (target == null) throw new IllegalStateException("Class " + className + " is no longer loaded");
        Field f = target.getDeclaredField(fieldName);
        if (!Modifier.isStatic(f.getModifiers())) throw new IllegalStateException(fieldName + " is not static");
        boolean inPlace = "inplace".equals(mode);
        Object current = mem.getStatic(f);

        if ("M".equals(kind)) {
            if (!(current instanceof Map) || current.getClass().getClassLoader() != null) throw new IllegalStateException("The map is gone");
            @SuppressWarnings("unchecked")
            Map<Object, Object> map = (Map<Object, Object>) current;
            if (inPlace) {
                Object old = map.get(mapKey);
                if (!(old instanceof String)) throw new IllegalStateException("The entry has no string value to rewrite");
                mem.rewrite((String) old, value);
                return "rewritten";
            }
            map.put(mapKey, value);
            return "put";
        }

        if (f.getType() != String.class) throw new IllegalStateException(fieldName + " is not a String field");
        if (inPlace) {
            if (current == null) throw new IllegalStateException("The field is null; there is no string to rewrite");
            mem.rewrite((String) current, value);
            return "rewritten";
        }
        mem.putStatic(f, value);
        return "assigned";
    }
}
