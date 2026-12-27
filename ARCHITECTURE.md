# Fitz TV architecture

Audit detail and history: `SPEC.md`. Windows: `windows/SPEC.md`.

## Modules
| Module | Contents | May depend on |
|---|---|---|
| `:shared` | sources, data, sports, `PlaybackController` (plain JVM) | nothing in this repo |
| `:core` | Android platform glue, ExoPlayer/VLC engines, workers, updater, recorder | `:shared` |
| `:app`, `:mobile` | TV and phone UI and player activities | `:core`, `:shared` |
| `:desktop` | Compose Desktop app | `:shared` |

## Where things are
| Area | Path |
|---|---|
| Providers: Xtream, M3U, XMLTV | `shared/src/main/java/com/fitztv/sources` |
| Channels, games, matching, stream quality, settings | `shared/…/data` (`Repository`, `GameMatcher`, `StreamProbe`, `LiveInference`, `ChannelHints`, `Settings`) |
| Schedules, live stats, leagues | `shared/…/sports` |
| Playback logic (no Android) | `shared/…/player` (`PlaybackController`, `StreamTuning`, `PlaybackQueue`, `Multiview`, `Moments`, `DualPlayerPool`) |
| Engines | `core/src/main/java/com/fitztv/player` (`ExoEngine`, `VlcEngine`, `AdaptiveLoadControl`) |
| Recording, alerts, updates | `core/…/record`, `core/…/alerts`, `core/…/update` |
| TV screens, player, phone setup | `app/src/main/java/com/fitztv/ui`, `app/…/player`, `app/…/pairing` |
| Phone screens, player | `mobile/src/main/java/com/fitztv/mobile/ui`, `mobile/…/player` |
| Themes, settings groups | `shared/…/ui/components/Palettes.kt`, `SettingsGroup.kt` |

## Playback path
Game card, `Repository.route` (ranked streams), `PlaybackQueue`, player activity, `PlaybackController`, `PlaybackEngine`
(ExoPlayer, VLC if a stream won't play). The controller owns reconnects, stall holds, failover and the warm next channel.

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
- The activity must be STARTED for a player to exist; `onStop` releases every engine.
- A second player is a second provider connection (`iptv-engine.md`).
- No remote logging; diagnostics are opt-in, in memory, redacted.
