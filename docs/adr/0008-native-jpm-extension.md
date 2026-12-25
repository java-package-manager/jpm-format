# 0008. Running as a native jpm extension

Status: accepted

## Context

jpm builds an extension that declares `"native": true` natively when it installs or updates it, and runs that binary
for its `java:` commands instead of a JVM (jpm's ADR 0024). The binary is jpm-format's native image, the same one
`jpm build --native` writes to `dist/`, but it lives in jpm's cache (`~/.jpm/native/...`), so there is no
`jpm-format-<version>-bundle.jar` next to it. jpm-format's native image still needs a JVM with its jars for what it
cannot do itself ([0003](0003-running-on-a-supported-jdk.md)): custom rules, another `java.style` and
`jpm format test` move the whole command there, and Spotless's steps run in one JVM worker.

## Decision

- `"native": true` in the `"extension"` block, which needs jpm 0.25.0: 0.24.0 builds extensions natively but without
  their `"nativeArgs"` and without telling the binary its classpath, and older versions refuse the field.
- native-image's options stay in `"nativeArgs"`: jpm 0.25.0 passes them to an extension's native build as
  `jpm build --native` does, and builds again when they change.
- Every release has the binaries of Linux, macOS (both on x64 and arm64) and Windows (x64) and their `SHA256SUMS`, which
  jpm 0.29.0 and newer download instead of building one (jpm's ADR 0028). Building took each user two minutes and several GB of
  memory per version. CI builds and checks them in the `native` job, from the commit that gets the tag.
- The JVM the binary hands work to is, in this order: `JPM_FORMAT_CLASSPATH` (for running `dist/jpm-format` by hand
  against a build, on the JDK the binary uses for javac's platform classes); `JPM_EXTENSION_CLASSPATH` with
  `JPM_EXTENSION_JAVA`, which jpm 0.25.0 sets for every `java:` run of an extension, native or not, to exactly the
  classpath and `java` its JVM run uses; the bundle next to the binary (`jpm build --bundle --native`). With none, the
  command fails with one message that names all three.
- The whole-command hand-off starts that JVM as a JVM run jpm starts, not as a child (`JPM_FORMAT_CHILD`), so that
  it may still move to a supported JDK for another `java.style` as jpm's own JVM run would.

## Why

- The JVM run and the native binary's JVM are then the same: the same jars and the same `java`, for the same project
  and commit, at no cost to a call that does not need them.
- Rejected:
  - Asking jpm on the first run that needs a JVM (`jpm format --version` with `JPM_NATIVE_EXTENSIONS=0` and a file
    for the JVM build to write `java.class.path` to, kept in `~/.cache/jpm-format/`). It worked with jpm 0.24.0, but
    it cost a jpm and a JVM start per binary, needed a cache and its invalidation, and needed `jpm format` to reach
    jpm-format; once jpm could pass the classpath, it was better fixed there.
  - Running the whole command again through jpm (`JPM_NATIVE_EXTENSIONS=0 jpm format <args>`): the Spotless worker is
    not a declared command, and every call would go through jpm's aliases again.
  - Reading jpm's cache layout (the binary's folder names the commit), or resolving the extension again over jpm's
    protocol: neither the layout nor the extension's dependency key is something the binary may rely on.
  - native-image's options in the jar's `native-image.properties`, which 0.24.0 needed: with 0.25.0 `"nativeArgs"`
    serves both builds and is where jpm projects keep them.
