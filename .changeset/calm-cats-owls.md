---
"jpm-format": minor
---

jpm-format runs on Java 25: jpm builds its native binary with a GraalVM 25, whose javac reads the class files of projects on Java 25 and older. Built on 21, it could not read a Java 25 project's classes, found no types and missed findings, such as a missing @Override, that a JVM run reports. For a project on a newer Java still, the binary runs the command on a JVM of that Java. When javac cannot read a class file on the classpath, jpm-format now warns once that type-aware rules may miss findings instead of saying nothing
