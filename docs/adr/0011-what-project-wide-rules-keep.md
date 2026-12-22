# 0011. What project-wide rules keep between runs, and when it still holds

Status: accepted

## Context

`WeakerAccess` and `UnusedDeclaration` need every use of every member, so they attributed every file of the project on
each run. That is too slow for the language server, where they did not run at all.

## Decision

- What they need of a file (`ProjectRules.Facts`: its declarations, uses and overrides) depends on that file and on the
  declarations it reaches. `ProjectIndex` keeps it under a key made of all of that, and joining the facts of all files is
  quick. An entry is used only if the key, computed anew, is the same, so nothing has to be told that something changed.
- The key holds the file's text, how javac is run for it, the classpath (the time of each jar, and of each file in a
  folder), every `module-info.java`, and the declarations of the files it reaches. A file's declarations are its text
  without the bodies of methods and initializers, so an edit inside a method makes only its own file out of date.
- A file reaches those that declare a top-level type with a name that appears anywhere in its text, or that javac met in
  it, and then those named in their declarations, and so on. Going by words reaches too much rather than too little: a
  type whose name is not in the text is found through the declaration that names it, a new type that hides another has its
  name, and one that only a class file names was met by javac.
- javac gets all sources as they were read for the key (`Project.withSources`), so a file saved during the run cannot end up
  under the wrong key. If a file or the classpath is gone or changed after the run, its results are used but not kept.
- That javac reports an error in a file is kept, too. Levels are not part of it: they are applied when the findings are made,
  so a change to `jpm-format.jsonc` needs no new attribution.
- On disk it is `.cache/format/project.bin`, for the same version and build of jpm-format only. It is best effort, as the
  other cache ([0004](0004-configuration-suppressions-cache.md)).
- The language server runs these rules on a thread of its own after the changed files were checked, one run at a time.
  Until a run ends, their earlier findings move with the text, and those that touch what was typed go. While a file has an
  error there are none, as in `jpm format check`.

## Why

- Rejected: keeping the files javac loaded as a file's dependencies. A javac task tells which files it loaded, but not for
  which of the files it was given, and one task per file reads the classpath each time.
- Rejected: one key for the declarations of the whole project. It is simpler, but adding a method would attribute
  every file again.
