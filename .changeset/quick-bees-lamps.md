---
"jpm-format": patch
---

MemberBlankLines finds a member's Javadoc in linear time: it scanned the whole file's comments once per member, so a class with 20,000 members took over 10 minutes; formatting Java takes about a quarter less CPU.
