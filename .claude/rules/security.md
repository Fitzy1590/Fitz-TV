---
paths: ["**/AndroidManifest.xml", "**/res/xml/*.xml", "app/src/main/java/com/fitztv/pairing/**/*.kt", "core/src/main/java/com/fitztv/update/**/*.kt", "shared/src/main/java/com/fitztv/data/Diagnostics.kt"]
---

# Security rules

- Never log or export credentials; new secret formats need a rule in `Diagnostics.sanitize`.
- Cap anything read from the LAN (`PairingServer`): line length, body size, concurrent clients.
- Every `PairingServer` page shares one stylesheet, including the "Link expired" page: never put the token in it.
- Skill: `android-intent-security`.
