---
paths: ["app/src/main/java/com/fitztv/ui/**/*.kt", "app/src/main/java/com/fitztv/player/**/*.kt", "mobile/src/main/java/**/*.kt", "shared/src/main/java/com/fitztv/ui/**/*.kt", "app/src/main/java/com/fitztv/pairing/**/*.kt"]
---

# Visual style (both apps)

- Direction, by owner vote: style D "stadium poster" (Kayo-like). Featured game trio, 16:9 matchup posters
  (team-colour diagonal plus logos) with title and league underneath, LIVE and time badges, Fixtures day strip.
- One accent, from the theme picker (`Palettes`), never hardcoded. Red is for live only.
- Type: Saira Condensed for scores, titles and section heads; Saira for the rest. Tabular figures for scores and times.
- Line icons (`Glyph`), no emoji. No glows, no purple-to-pink gradients. Gradients only as text scrims.
- Phone: Material 3, touch targets at least 44dp, 8dp spacing grid.
- TV focus and D-pad rules: `tv-ui.md`. Clean-up passes: `unslop` skill.
