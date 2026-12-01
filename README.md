# MyDebug Static Values

IntelliJ IDEA plugin: find the static strings that are alive in the Java application you run from the IDE, by key
or by value, and change them while the application keeps running.

[Türkçe](README.tr.md)

Also for VS Code: the same agent with a *Static Values* panel, in [`vscode/`](vscode/README.md).

## What it does

- Lists `static String` fields (private and `static final` included) of the loaded, initialized classes, read from
  the running JVM.
- Lists String entries of static `Map` / `Properties` fields as `Class.FIELD[key]`.
- Search in the key (class, field, map key), in the value, or both. Scope: project classes, project and libraries,
  or everything including the JDK.
- Double-click a row to change the value. Changed rows are bold and can be reverted from the context menu.
- Works with Run and Debug. Target JVM: Java 8 to 25.
- **Attach...** loads the agent into a Java application that is already running (no restart); **Detach**
  disconnects again and the application keeps running.

## How a value is changed

| Choice | What happens | Use it for |
|---|---|---|
| Assign a new string to the field | The static field points to a new String | Non-final fields, finals computed at run time |
| Put a new string into the map | `map.put(key, value)` | Map entries (fails on unmodifiable maps) |
| Rewrite the existing string in place | The characters of the String object are replaced | Compile-time constants, which javac inlines where they are used |

Limits worth knowing:

- Rewriting in place changes every use of that literal in the whole JVM, not only the field you picked.
- A constant that javac merged into a longer one (`"prefix" + CONSTANT`) no longer exists on its own and cannot be changed.
- Code that the JIT already compiled around a `static final` value may keep using the old value.
- Classes that are loaded but not initialized yet are not listed.

## How it works

`AgentPatcher` adds `-javaagent:<plugin>/agent/staticvalues-agent.jar` to applications started with Run or Debug.
The agent (Java 8 bytecode, no dependencies) opens one loopback connection to the IDE and waits. On a search it walks
`Instrumentation.getAllLoadedClasses()` and reads static fields through Unsafe, which neither triggers class
initializers nor needs `--add-opens`. Nothing leaves the machine.

## Build

```
.\gradlew.bat buildPlugin      # build/distributions/staticvalues-<version>.zip
.\gradlew.bat agentDist        # build/agent/staticvalues-agent.jar
.\gradlew.bat verifyPlugin
cd vscode; npm install; npx vsce package --no-dependencies   # after gradlew :agent:jar
```

Requires JDK 25 as `JAVA_HOME` (the IntelliJ 2026.2 platform is Java 25 bytecode). `sample/src/Demo.java` prints a few
static strings in a loop, handy for trying the plugin.

## License

Apache-2.0
