---
"jpm-format": patch
---

Type-aware checks are faster: UnnecessaryFullyQualifiedName and FullyQualifiedNameCanBeImported share javac's check of a file instead of each starting its own (jpm format check on jpm's sources: 34 s to 25 s).
