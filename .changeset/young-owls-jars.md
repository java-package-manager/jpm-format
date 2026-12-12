---
"jpm-format": patch
---

One bad file no longer stops the whole run with exit code 2: a file that is not UTF-8 is a syntax/ParseError finding, and a step in "files" that fails on a file, such as ktlint reporting violations it cannot fix, gives style/SpotlessSteps findings at the lines it names.
