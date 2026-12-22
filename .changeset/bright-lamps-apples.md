---
"jpm-format": patch
---

Convert2Diamond no longer asks javac about new expressions whose diamond cannot infer the same type, such as var names = new ArrayList<String>()
