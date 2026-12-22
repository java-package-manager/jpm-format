---
"jpm-format": minor
---

DataFlowIssue reports indexes of arrays, lists and strings that are certainly out of bounds, such as a[a.length], list.get(list.size()) and a[i] in a loop that runs while i <= a.length
