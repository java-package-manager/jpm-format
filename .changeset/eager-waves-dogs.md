---
"jpm-format": minor
---

New lint rule SequencedCollectionMethodCanBeUsed, a warning by default and type-aware: reports `get`, `remove` and `add` by index at either end of a list (`list.get(0)`, `list.remove(list.size() - 1)`, `list.add(0, x)` …), with fixes to Java 21's `getFirst()`, `getLast()`, `removeFirst()`, `removeLast()`, `addFirst(x)` and `addLast(x)`
