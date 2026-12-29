---
"jpm-format": patch
---

`SizeReplaceableByIsEmpty` only reports collections, maps and strings: `hologram.size() == 0` on a class of your own may have no `isEmpty()`, or one that means something else
