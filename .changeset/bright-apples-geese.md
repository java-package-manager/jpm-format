---
"jpm-format": patch
---

`RedundantCast` reports and removes casts of `null`: where it is assigned or returned, and where it is passed and no other overload fits, as in `has((String) null, player)` if the other `has` takes no player
