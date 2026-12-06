# 0008. Running as a native jpm extension

Status: accepted

## Context

jpm 0.24.0 builds an extension that declares `"native": true` natively when it installs or updates it, and runs that
binary for its `java:` commands instead of a JVM (jpm's ADR 0024). The binary is jpm-format's native image, the same
one `jpm build --native` writes to `dist/`, but it lives in jpm's cache (`~/.jpm/native/...`), so there is no
`jpm-format-<version>-bundle.jar` next to it. jpm-format's native image still needs a JVM with its jars for what it
cannot do itself ([0003](0003-running-on-a-supported-jdk.md)): custom rules, another `java.style` and
`jpm format test` move the whole command there, and Spotless's steps run in one JVM worker.

jpm tells an extension about the project (`JPM_PROJECT_DIR`, `JPM_MODULE_DIR`, `JPM_MANIFEST`, `JPM_CONFIG`,
`JPM_NAME`, `JPM_VERSION`) and about itself (`JPM_EXE`), but not about the extension's own classpath, and a binary
run gets nothing that a JVM run does not get.

## Decision

- `"native": true` in the `"extension"` block. native-image's options (javac's module, the `jrt:` file system) move
  from `"nativeArgs"` into `META-INF/native-image/dev.jpm/jpm-format/native-image.properties`, next to the
  reflection and resource metadata: jpm passes no `"nativeArgs"` to an extension's build, and native-image reads that
  file from the jar for `jpm build --native` too.
- The JVM classpath the binary hands work to is, in this order: `JPM_FORMAT_CLASSPATH`; the bundle next to the
  binary; and, when jpm started it (`JPM_EXE` is set), the classpath jpm runs jpm-format with on the JVM. The binary
  gets that one by running `jpm format --version` with `JPM_NATIVE_EXTENSIONS=0` and `JPM_FORMAT_CLASSPATH_TO=<file>`:
  jpm then starts jpm-format on the JVM with the extension's classpath, and `Main` writes `java.class.path` to the
  file and exits before anything else. The native binary refuses that request, so a jpm that ignored the switch
  cannot make it go round in a loop.
- The answer is kept in `~/.cache/jpm-format/` per binary (path, size and time), and asked again when the binary
  changes or an entry on the classpath is gone. The JVM it runs on is the one the binary already uses for javac's
  platform classes (`NativeImage.jdk()`).

## Why

- It uses only what jpm documents: `JPM_EXE`, the switch `JPM_NATIVE_EXTENSIONS=0` and a command jpm-format
  declares. The classpath is exactly the one a JVM run of the same extension, project and commit uses.
- Its cost, one jpm and one JVM start (about 0.6 seconds), is paid once per binary, and only in a project that
  needs a JVM. Projects without custom rules, another style or Spotless's steps never ask.
- Running the whole command again through jpm (`JPM_NATIVE_EXTENSIONS=0 jpm format <args>`) does not work for the
  Spotless worker, which is not a declared command, and would map arguments back onto commands and go through jpm's
  aliases on every call.
- Reading jpm's cache (the binary's folder names the commit, a build folder holds the jar) or resolving the
  extension again over jpm's protocol (`dependencies/resolve`) depends on jpm's file layout, which is not a
  contract, and on the extension's dependency key, which the binary does not know.

## What jpm could add

jpm could pass a natively run `java:` class the classpath its JVM run would use, for example as
`JPM_EXTENSION_CLASSPATH`, written next to the binary when it is built (the classpath `buildNative` gives
native-image), so that a call costs nothing. The binary would read it before asking. Until then, the question
above works with jpm 0.24.0.
