---
"jpm-format": patch
---

Modules with a module-info.java: the rules that check whether a fully qualified name can be shortened now see all of the module's source folders, such as generated sources. Before, every check failed when a file used a generated class, and the rules reported nothing.
