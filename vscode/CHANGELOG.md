# Changelog

## 0.2.1

- Agent connections are closed when VS Code shuts down; the applications keep running.
- Failed panel requests (for example Copy) are shown as errors.
- Enter on a button or a list no longer opens the edit dialog as well.

## 0.2.0

- **Attach…** loads the agent into a Java application that is already running, without restarting it; **Detach**
  disconnects again and the application keeps running. Needs a JDK (setting `staticValues.javaHome`).
- A value applied unchanged is no longer marked as changed.

## 0.1.0

- First release: Static Values panel for Java launches (Run and Debug) — search static strings by key or value, change
  them live (assign, map put, rewrite in place), revert.
