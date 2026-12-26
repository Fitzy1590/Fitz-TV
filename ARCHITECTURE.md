# Fitz TV architecture

Audit detail and history: `SPEC.md`. Windows: `windows/SPEC.md`.

## Modules
| Module | Contents | May depend on |
|---|---|---|
| `:shared` | sources, data, sports, `PlaybackController` (plain JVM) | nothing in this repo |
| `:core` | Android platform glue, ExoPlayer/VLC engines, workers, updater, recorder | `:shared` |
| `:app`, `:mobile` | TV and phone UI and player activities | `:core`, `:shared` |
| `:desktop` | Compose Desktop app | `:shared` |

## State
- `FitzApp` owns the singletons: `SettingsStore`, `Repository`, `Updater`, `Alerts`, `QualityScout`.
- `Repository` exposes `StateFlow`s (`channels`, `games`, `epg`, `vod`, `status`, `guideReport`); UI only reads them.
- `PlaybackController.state: StateFlow<PlayerState>`; one controller per player or multiview tile,
  released in `onStop`.
- Disk: `filesDir/cache/*.json` (guide, channels, probe results), preferences (`AppSettings`),
  `recordings.json`.

## Contracts
| Boundary | Contract |
|---|---|
| Host to shared | `Platform` (`filesDir`, `prefs`, `openAsset`) |
| Controller to engine | `PlaybackEngine` / `EngineCallback` / `EngineHost` |
| Xtream | `player_api.php`, `xmltv.php`; streams `/live|movie/USER/PASS/ID.ext`; catch-up `/timeshift/...` |
| Updater | GitHub `releases/latest`, tag `build-N`, assets `FitzTV-TV.apk` / `FitzTV-Mobile.apk` |
| Pairing (TV) | LAN HTTP on 8686 while the QR dialog is open; random token `?t=` |

## Invariants
- UI polling loops (scores, stats, score cards) run only while the screen is STARTED (`repeatOnLifecycle`).
- A source that fails to refresh keeps its previous channels and replays.
- No remote logging; diagnostics are opt-in, in memory, redacted.
