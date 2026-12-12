---
"jpm-format": patch
---

Type-aware checks of small projects use every thread: files are attributed in chunks of 32 to 512, so that every thread gets one (jpm format check on jpm's sources: 25 s to 13 s).
