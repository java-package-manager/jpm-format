---
"jpm-format": patch
---

Type-aware rules attribute each module with the `"javacArgs"` jpm reports for it (jpm 0.32.0 or newer) that change what resolves (`--add-exports`, `--add-reads`, `--add-modules`, `--limit-modules`, `--enable-preview`), so code that needs them is no longer skipped
