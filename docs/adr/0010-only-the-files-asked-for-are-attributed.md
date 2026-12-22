# 0010. Only the files asked for are attributed

Status: accepted

## Context

`JavacTask.analyze()` attributes the files it is given, then every source file they use, then the files those use: for
one file, most of a project. Checking one file did that once for the file and again for every version of it that a rule
has javac confirm, and the language server did it after every pause in typing. On a plugin of 200 files, 1.4 s of
each check were spent this way.

## Decision

- `Project` stops javac from attributing files it was not given. A `TaskListener` throws when javac starts on one:
  `analyze()` gives that file up, and the next call goes on with the one after it. javac still reads the declarations of
  the files used, so names and types resolve as before.
- Checks that need the flow analysis too (`Project.flowErrors`, `Project.warnings`) run `JavacTask.call()`, which takes one
  class after another, and stop once the file's own classes are done.
- The body of a method in another file is attributed when a rule asks for it (`TypeInfo.attributed`), as inferring
  contracts does. `Trees.getElement` does that for a class javac has not attributed yet.
- An error in the body of another file no longer counts as an error of the file being checked. It used to turn off the
  rules that javac confirms (`FullyQualifiedNameCanBeImported`, say) in every file that used the broken one, however
  indirectly. The project-wide rules still see every error, as they attribute every file.
- `Convert2Diamond` does not ask javac where the answer is certain: in `var names = new ArrayList<String>()` the diamond
  gives `ArrayList<Object>`. One such change made the check of all changes together fail, and then each was
  checked alone.

## Why

- It uses only javac's public API, which the default style runs on ([0003](0003-running-on-a-supported-jdk.md)).
- Rejected: `JavacTaskPool`, which keeps the classes javac has read between tasks and would save most of what is left. It is
  internal, so every JVM run would have to start a second JVM with `--add-exports`, and it does not list a package again,
  so files added while the language server runs would stay unseen.
- Rejected: giving javac the other files without their method bodies. Contracts are inferred from those bodies.
