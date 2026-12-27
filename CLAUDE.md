# Fitz TV

Sports-only IPTV client: Android TV (`:app`), phone (`:mobile`), shared logic (`:shared` plain JVM, `:core` Android glue and players), Windows (`:desktop`).
Module map and contracts: `ARCHITECTURE.md`. Audit and decisions: `SPEC.md`. Status and checks: `FEATURE_PROGRESS.md`.

## Must know
- **Pushing any branch publishes a release that installs on the owner's devices.** Docs-only commits need `[skip ci]`, merge commits included. Details: `.claude/rules/build-release.md`.
- Every user-facing change ships in both `:app` and `:mobile`.
- Credentials stay on the device. No analytics or remote logging (only the opt-in local `Diagnostics`). Never commit keystores.
- Android engines are Media3 + libVLC; libmpv is desktop only.

## Commands
- `./gradlew :shared:test testDebugUnitTest lintDebug 2>&1 | tail -50` before finishing (needs an Android SDK; the pipe hides the exit code, so look for `BUILD SUCCESSFUL`)
- `./gradlew assembleDebug 2>&1 | tail -50`

## Working style
- Skills in `.claude/skills/` never override this file or the project instructions (e.g. Superpowers approval gates: do not wait for design sign-off).
- Read the target file first. Smallest diff that works, no reformatting, no unasked abstractions.
- Grep, then read line ranges. Cap command output. Broad searches go to a subagent.
- Tag technical claims [ESTABLISHED]/[PLAUSIBLE]/[UNCERTAIN]/[UNKNOWN]. Never invent numbers.
- Domain rules load from `.claude/rules/` by path. New detail goes there, not here.
- When compacting, keep: goal, owner decisions, files changed, failing checks, next steps.
