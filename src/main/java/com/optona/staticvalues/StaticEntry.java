package com.optona.staticvalues;

/** One static string found in the running application: a String field, or an entry of a static map. */
public record StaticEntry(String className, String loaderId, String field, boolean mapEntry, String mapKey,
                          boolean isFinal, boolean truncated, String origin, String value) {

    /** What the user sees and searches: {@code com.foo.Bar.FIELD} or {@code com.foo.Bar.MAP[key]}. */
    public String key() {
        return className + "." + field + (mapEntry ? "[" + mapKey + "]" : "");
    }

    /** Identity inside one application run (the same class name can be loaded by several class loaders). */
    public String id() {
        return className + "@" + loaderId + "#" + field + (mapEntry ? "[" + mapKey : "");
    }

    public String kind() {
        if (mapEntry) return "map entry";
        return isFinal ? "final field" : "field";
    }

    public String originText() {
        return switch (origin) {
            case "project" -> "Project";
            case "jdk" -> "JDK";
            default -> "Library";
        };
    }
}
