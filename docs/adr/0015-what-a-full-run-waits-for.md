# 0015. What a full run waits for

Status: accepted

## Context

Formatting and linting all of service-io (57 modules, 405 Java files, 530 files) took the native binary 25 s on 20 threads. Little of
that was formatting:

- 16 s were jpm loading the project. With an up-to-date `project.lock` it still asks each of the project's 35 repositories, and
  twice: for `project/load` and for `project/classpaths`.
- Of the rest, most were pauses of native-image's serial collector. It stops all threads, copies on one, and starts with room for
  50 MB of new objects.

## Decision

- A project with a `project.lock` is loaded with `JPM_OFFLINE=1` and `frozen` first, which gives the same model in 4 s. jpm refuses that
  when the lock is out of date or something is not cached, and writes nothing; only then is it loaded as before.
- For a project or folder, the native binary starts itself again with `-Xmn` and `-Xms`: a sixth of the largest heap for new objects, at most
  4 GB. Named files, `--stdin` and the language server run as before.
- A file in which javac reports an error is not attributed again to confirm a fix: the rules that ask need a version without errors, and
  a missing dependency is missing in each. javac is told to report every error, not the first 100, so that this is known of all files
  attributed together. A project of 184 files with missing dependencies and many qualified names takes 19 s instead of 27 s, with the
  same findings.
- The Linux binaries of a release are built with Oracle GraalVM and `--gc=G1`, which collects on several threads. CI passes that in
  `NATIVE_IMAGE_OPTIONS`, not `"nativeArgs"`: those apply to every native-image, and one without G1 fails on the option. A binary that
  jpm builds on the user's machine, and those for macOS and Windows, keep the serial collector.

## Why

- service-io, on the same machine with jpm's own cache filled:

  | Native binary                 | Full run | Collections | Pauses |
  | ----------------------------- | -------- | ----------- | ------ |
  | 0.21.1                        | 25.3 s   |             |        |
  | with the load from the cache  | 16.6 s   | 43          | 12.3 s |
  | and with room for new objects | 7.8 s    | 5           | 2.6 s  |

- A check of jpm's repository (370 files) with the same options on 4 cores took 12.3 s with the serial collector and 8.6 s with G1, with
  the same output. One small file takes 0.27 s with either. The binary grows from 61 to 81 MB.
- The heap's options are fixed once the image runs, and starting it again takes 2 ms.
- Rejected: the same options in `"nativeArgs"`. The language server would use gigabytes, too, and they could not depend on the
  machine's memory.
