---
"jpm-format": patch
---

JSON: always a space inside braces on one line (`{"a": 1}` becomes `{ "a": 1 }`) and never inside brackets (`[ "a" ]` becomes `["a"]`), as IntelliJ writes them; both used to stay as written. An object or array whose first value is on a later line than its opening bracket now gets its closing bracket on a line of its own, and one whose closing bracket is on a line of its own gets its first value on one
