# 0016. Prettier and ESLint are the project's own, from npm

Status: accepted

## Context

A front end inside a Java project often has Prettier or ESLint set up, with plugins (Svelte, Tailwind, import order, framework
rules) that no native formatter runs. `jpm format` then either formats those files differently or leaves them out.

## Decision

- The steps `prettier` and `eslint` run the packages in the `node_modules` nearest to the file, up to the project's root. jpm-format does
  not install, download or pin them: the front end's `package.json` and lockfile do.
- They are never a default. They run the project's own code (config files and plugins), so a `"files"` entry has to ask for them.
- One Node process per tool and `node_modules` stays for the run and answers a JSON object per line. Starting Node for each file
  costs about half a second each. The steps use the tools' JavaScript API, not their command lines, which gives positions without
  parsing text.
- The tools read their own config and ignore files, and the config is looked up again for each file, so a language server sees a change.
  A file Prettier has no parser for stays as it is.
- ESLint also lints: what its fixes leave is reported as findings of the step. In `--check` those are of the file as it is, moved
  back over what earlier steps changed.
- Results are never cached: they depend on configs, plugins and versions jpm-format does not know.
- Without Node or the package the step is skipped with a warning, as a native tool that cannot be had (ADR 0009).

## Rejected

- Installing the tools with npm: a second lockfile for the same tools, in versions the front end does not use.
- `npx`: it downloads what is missing without asking and starts anew for each file.
