---
"jpm-format": patch
---

JSON is formatted in linear time: a minified file on one line took seconds (10 s for 465 KB) because the column of every token was found by searching back to the last line break; now 0.2 s, with the same output
