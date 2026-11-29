package com.optona.staticvalues.agent;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Direct field access through the JVM's Unsafe: reads statics without running class initializers, writes
 * {@code static final} fields, and can rewrite the contents of a String object. Uses jdk.internal.misc.Unsafe on
 * Java 9+ (the package is exported to the agent through Instrumentation) and sun.misc.Unsafe on Java 8.
 */
final class Mem {
    private final Object unsafe;
    private final Method shouldBeInitialized;
    private final Method staticFieldBase;
    private final Method staticFieldOffset;
    private final Method objectFieldOffset;
    private final Method getRef;
    private final Method putRef;
    private final Method getByte;
    private final Method putByte;
    private final Method putInt;
    private final Method putBoolean;

    private long valueOffset = -1;
    private long coderOffset = -1;
    private long hashOffset = -1;
    private long hashIsZeroOffset = -1;

    static Mem open(Instrumentation inst) {
        Throwable first;
        try {
            exportInternal(inst);
            Class<?> c = Class.forName("jdk.internal.misc.Unsafe");
            return new Mem(c.getMethod("getUnsafe").invoke(null), c);
        } catch (Throwable t) {
            first = t;
        }
        try {
            Class<?> c = Class.forName("sun.misc.Unsafe");
            Field f = c.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return new Mem(f.get(null), c);
        } catch (Throwable t) {
            throw new IllegalStateException("This JVM gives no access to static fields (" + first + "; " + t + ")");
        }
    }

    /** Java 9+: export java.base/jdk.internal.misc to the agent's module. Fails on Java 8, which is fine. */
    private static void exportInternal(Instrumentation inst) throws Exception {
        Class<?> moduleClass = Class.forName("java.lang.Module");
        Method getModule = Class.class.getMethod("getModule");
        Object javaBase = getModule.invoke(Object.class);
        Object mine = getModule.invoke(Mem.class);
        Method redefine = Instrumentation.class.getMethod("redefineModule", moduleClass, Set.class, Map.class,
                Map.class, Set.class, Map.class);
        redefine.invoke(inst, javaBase, Collections.emptySet(),
                Collections.singletonMap("jdk.internal.misc", Collections.singleton(mine)),
                Collections.emptyMap(), Collections.emptySet(), Collections.emptyMap());
    }

    private Mem(Object unsafe, Class<?> c) throws Exception {
        this.unsafe = unsafe;
        shouldBeInitialized = find(c, new String[]{"shouldBeInitialized"}, Class.class);
        staticFieldBase = find(c, new String[]{"staticFieldBase"}, Field.class);
        staticFieldOffset = find(c, new String[]{"staticFieldOffset"}, Field.class);
        objectFieldOffset = find(c, new String[]{"objectFieldOffset"}, Field.class);
        getRef = find(c, new String[]{"getReferenceVolatile", "getObjectVolatile"}, Object.class, long.class);
        putRef = find(c, new String[]{"putReferenceVolatile", "putObjectVolatile"}, Object.class, long.class, Object.class);
        getByte = find(c, new String[]{"getByte"}, Object.class, long.class);
        putByte = find(c, new String[]{"putByte"}, Object.class, long.class, byte.class);
        putInt = find(c, new String[]{"putInt"}, Object.class, long.class, int.class);
        putBoolean = find(c, new String[]{"putBoolean"}, Object.class, long.class, boolean.class);
        if (staticFieldBase == null || staticFieldOffset == null || getRef == null || putRef == null) {
            throw new IllegalStateException("incomplete Unsafe");
        }
    }

    private static Method find(Class<?> c, String[] names, Class<?>... params) {
        for (String name : names) {
            try {
                return c.getMethod(name, params);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** False while the class has been loaded but its static initializer has not run yet. */
    boolean isInitialized(Class<?> c) {
        if (shouldBeInitialized == null) return true;
        try {
            return !((Boolean) shouldBeInitialized.invoke(unsafe, c));
        } catch (Throwable t) {
            return false;
        }
    }

    Object getStatic(Field f) throws Exception {
        return getRef.invoke(unsafe, staticFieldBase.invoke(unsafe, f), staticFieldOffset.invoke(unsafe, f));
    }

    void putStatic(Field f, Object value) throws Exception {
        putRef.invoke(unsafe, staticFieldBase.invoke(unsafe, f), staticFieldOffset.invoke(unsafe, f), value);
    }

    /**
     * Replaces the characters of an existing String object, so every reference to it (inlined compile-time
     * constants included) sees the new text.
     */
    synchronized void rewrite(String target, String text) throws Exception {
        if (objectFieldOffset == null || putInt == null) throw new IllegalStateException("in-place rewrite is not supported on this JVM");
        if (valueOffset < 0) {
            valueOffset = offset("value");
            hashOffset = offset("hash");
            coderOffset = offset("coder");
            hashIsZeroOffset = offset("hashIsZero");
            if (valueOffset < 0 || hashOffset < 0) throw new IllegalStateException("unknown String layout");
        }
        String fresh = new String(text.toCharArray());
        putRef.invoke(unsafe, target, valueOffset, getRef.invoke(unsafe, fresh, valueOffset));
        if (coderOffset >= 0 && getByte != null && putByte != null) {
            putByte.invoke(unsafe, target, coderOffset, getByte.invoke(unsafe, fresh, coderOffset));
        }
        putInt.invoke(unsafe, target, hashOffset, 0);
        if (hashIsZeroOffset >= 0 && putBoolean != null) putBoolean.invoke(unsafe, target, hashIsZeroOffset, false);
    }

    private long offset(String field) {
        try {
            return (Long) objectFieldOffset.invoke(unsafe, String.class.getDeclaredField(field));
        } catch (Throwable t) {
            return -1;
        }
    }
}
