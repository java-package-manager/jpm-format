---
"jpm-format": minor
---

The language server runs the project-wide rules WeakerAccess and UnusedDeclaration in the background, with the unsaved changes of all open files, and what they learn about each file is cached: later runs only attribute the files that changed and those that use a changed declaration
