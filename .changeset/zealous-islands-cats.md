---
"jpm-format": minor
---

The jpm style keeps the line breaks between arguments, parameters, operators and calls of a chain while the lines fit, and breaks no more than it needs otherwise: arguments and parameters share lines instead of getting one each, and a chain that fits is not broken. A `)` gets a line of its own whenever the first argument starts one, and `java.arrayIndentWidth` (default `indentWidth`) sets the indent of the elements of an array initializer
