---
"jpm-format": minor
---

`java.licenseHeader` is only the text: jpm-format makes it a comment, on one line if it fits and otherwise wrapped between `/*` and `*/`, and keeps the year of headers in another form. A header that is written as a comment is now an error: remove its `/*`, `*/` or `//`
