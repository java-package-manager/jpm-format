---
"jpm-format": patch
---

The results cache in `.cache/format/` is also keyed by jpm-format's own code, so a build of jpm-format with the same version as another (a local build, a branch) no longer reuses its results. jpm-format's own `project.jsonc` is formatted by the new JSON line-width rule.
