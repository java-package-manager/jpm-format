---
"jpm-format": minor
---

25 more of IntelliJ's inspections that find bugs: arrays and string builders that are filled but never read (`MismatchedArrayReadWrite`, `MismatchedStringBuilderQueryUpdate`), keys written twice (`OverwrittenKey`), loops that never end, date and message patterns the JDK rejects, broken double-checked locking, links in Javadoc to what does not exist (`JavadocReference`) and others, listed in docs/inspections.md. They are on by default, as warnings
