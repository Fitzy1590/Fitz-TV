---
paths: ["shared/src/main/java/com/fitztv/sources/**/*.kt", "shared/src/main/java/com/fitztv/data/**/*.kt"]
---

# Sources and data rules

- Provider input (M3U, XMLTV, Xtream JSON) is untrusted and often malformed: parse leniently, never
  let one bad entry or one failed source discard the rest.
- Credentials placed in a URL path are percent-encoded (`XtreamClient.segment`).
- Any new URL or header shape that carries a secret gets a `Diagnostics.sanitize` rule and a test.
- `:shared` has no Android imports. Every parsing or ranking change gets a test in `shared/src/test`.
- Run `./gradlew :shared:test` before pushing; a failure in CI does not stop the release.
