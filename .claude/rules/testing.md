---
paths: ["shared/src/test/**/*.kt", "shared/src/main/**/*.kt"]
---

# Testing rules

- Logic that can live in `:shared` goes there, with a JVM test in `shared/src/test`. CI runs them on `shared/**` changes (`windows.yml`), but a failure does not stop an Android release.
- Skills: `testing-setup`; `kotlin-concurrency-and-flow` for suspend code.
