---
"jpm-format": patch
---

The language server keeps up with typing: it checks a file once you pause instead of on every keystroke, skips requests the editor cancelled, and formats the whole file for "Format and apply safe fixes" only when that action is picked (or once per change, in editors that cannot resolve code actions) instead of on every code-action request, which took over a second in large files and made IntelliJ wait up to 10 seconds
