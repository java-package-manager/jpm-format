---
"jpm-format": patch
---

The native binary runs type-aware rules on a JVM of the project's Java when that is newer than its own javac (21), which cannot read the project's class files: it found no types and missed findings, such as a missing @Override, that a JVM run reports
