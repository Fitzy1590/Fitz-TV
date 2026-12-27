---
paths: ["**/*.gradle.kts", "gradle.properties", ".github/**", "signing/**", "core/src/main/java/com/fitztv/update/**/*.kt"]
---

# Build and release rules

- Android SDK: `$ANDROID_HOME` or `sdk.dir` in untracked `local.properties`. Cloud containers have none, so
  CI is the Android build gate there.
- `build.yml` runs `assembleRelease` on every push to any branch and publishes `build-N` as the latest
  release with `FitzTV-TV.apk` / `FitzTV-Mobile.apk`. `Updater` offers it at next launch (`SPEC.md` §3.6).
- `[skip ci]` in the pushed head commit stops both workflows. A merge commit needs it too.
- `:shared:test` runs in `windows.yml` when `shared/**`, `desktop/**` or a `*.gradle.kts` changes. It does
  not hold back an Android release: `build.yml` publishes whether or not it passes.
- `lintDebug` reports but never fails: `abortOnError = false` in `app`, `mobile` and `core`. Read its report.
- `.github/workflows/**` is owner-edited only. Propose the diff in `SPEC.md`.
- Signing key is generated in CI from the `FITZTV_SIGNING_PASSWORD` secret. Never commit a keystore.
