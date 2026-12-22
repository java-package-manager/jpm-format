---
"jpm-format": patch
---

Checking with types is about twice as fast, and the language server answers an edit in about a sixth of the time: javac attributes only the files being checked, not every file they use. An error in another file no longer hides findings that javac confirms, such as FullyQualifiedNameCanBeImported
