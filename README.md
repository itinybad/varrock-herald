# The Varrock Herald

Celebrate high-value drops (including duplicate drops), pets, rare untradeables, and custom wish-list items with a vintage front-page **Varrock Herald** newspaper broadsheet.

## Showcase

| Rare (100k+ GP) | Epic (1M+ GP) |
| :---: | :---: |
| ![Rare Edition](docs/screenshots/rare.png) | ![Epic Edition](docs/screenshots/epic.png) |

| Legendary (10M+ GP) | Pet / Rare Untradeable |
| :---: | :---: |
| ![Legendary Edition](docs/screenshots/legendary.png) | ![Pet Royal Gazette](docs/screenshots/pet.png) |

## Features

- **5 Escalating Newspaper Editions + Double Jackpot**
  - **Rare (100k+ GP)**: Daily blue-accent newsprint with a calm slide-down entrance and a printed editorial rubber ink stamp.
  - **Epic (1M+ GP)**: Purple feature broadsheet with a single-spin newsboy throw and crimson wax seal slam.
  - **Legendary (10M+ GP)**: Special Golden Edition with classic double-spin entrance, foil shimmer, fireworks, and spinning GP coins.
  - **Mythic (100M+ GP)**: Obsidian & royal crimson collector's edition with breathing gold-leaf accents, press-slam shockwave, and full celebration effects.
  - **Pet / Rare Untradeable**: Royal Emerald Gazette with a graceful letter float-in and emerald wax seal.
  - **Double Edition**: Simultaneous high-tier drops from the same kill or chest (within a 350ms batch window, configurable minimum tier — default `Legendary+ / Pet & Relic`) automatically combine into a two-item special front page, without letting lower-tier side loot hijack the headline.
- **Live 3D Player Portrait**
  - Captures a crisp 2x supersampled cutout of your own OSRS character in configurable per-tier emotes (or your current live pose / custom animation ID & frame), with native OSRS Ironman badges shown for Ironman accounts.
- **Offline OSRS Wiki Drop Rates & Journalism Copy**
  - Ships with an offline OSRS Wiki drop-rate dataset (`1,242` sources / `29,935` rates) — zero runtime network calls.
  - Contextual headlines, boss/raid easter-egg copy, spoon/dry-streak commentary, and tradeable/pet-aware NPC quotes.
- **Symmetrical Corner Badges & Native CLog Integration**
  - Top-left `★ WISH LIST!` badge for whitelisted items and top-right `★ NEW CLOG!` badge for new Collection Log unlocks.
  - Optional **Suppress Native CLog Popup** (enabled by default) hides OSRS's default Collection Log popup only when The Varrock Herald celebrates that exact item, leaving uncelebrated CLogs, shop unlocks, and Combat Achievements untouched.
- **Side Panel: Archive & Visual Item Filters**
  - **Archive tab**: Per-account front-page clippings history with tier filtering, one-click `Read` replay, and optional `Enable Preview & Test Tools` (disabled by default) for live tier previews and `::herald` commands.
  - **Items & Filters tab**: In-game chatbox item search (`+ Whitelist` / `+ Blacklist`) with real item icons, plus a searchable, transparent list of all built-in curated rare untradeables with one-click `Mute` / `Unmute`.
- **Bundled Audio & Custom Sound Overrides**
  - Includes 5 tier fanfares (CC0 / CC BY 3.0; see `AUDIO_CREDITS.md`) and an original wax seal stamp sound.
  - To override any sound with your own `.wav` file, place files named `rare.wav`, `epic.wav`, `legendary.wav`, `mythic.wav`, `pet.wav`, or `stamp.wav` in:
    `~/.runelite/plugin-data/varrock-herald/sounds/`
- **Silent Peak-Moment Auto-Screenshots**
  - Optionally saves screenshots cleanly into `Varrock Herald/` at the peak visual moment (after the wax seal lands, never on previews or archive replays).
- **Wilderness & Combat Safety**
  - **Wilderness Display Mode** (default `Above Chatbox`): Automatically relocates Wilderness drops to a compact, glare-free bottom-left broadsheet above your chatbox (`Above Chatbox`), fits them directly over the chatbox (`Over Chatbox`) for zero 3D viewport obstruction, holds them until you leave the Wilderness (`Delay Until Safe`), or silently archives them (`Archive Only`).
  - **Wilderness Wanted Poster** (enabled by default): Styles drops earned inside the Wilderness as a scorched horizontal Wanted Bounty Poster with pixel Wilderness PK skulls, live Wilderness level (`LVL XX WILDY`), recessed mugshot frame, and a custom skull bounty stamp (while preserving your Wilderness placement and safety rules).
  - **Fade on Mouse Hover** (enabled by default): Smoothly fades the newspaper to low opacity whenever your mouse moves over it so you can see and click straight through.
  - **Dismiss on Damage** (enabled by default): Immediately fades out the active newspaper if you take real damage (`> 0`, ignoring heals and 0-damage blocks) while keeping the drop saved in your Archive.

## Configuration Highlights

- **Value Thresholds**: Configure GP thresholds for Rare, Epic, Legendary, and Mythic (set any tier to `0` to disable), stack valuation, High Alch fallback, and Double Edition minimum tier (`Legendary+ / Pet & Relic` by default, or `Epic+`, `Mythic`, `Rare+`, `Off`).
- **Untradeables & Filters**: Toggle pets and built-in rare untradeables, or manage Whitelist / Blacklist via config CSV or the visual `Items & Filters` panel tab.
- **Portrait Poses**: Pick a preset emote per tier, `Current Model Pose`, or `Custom Anim ID` + frame.
- **Newspaper Visuals**: Scale, top margin, duration, masthead date/time format (`Date Only`, `Local Date & Time`, `UTC Date & Time`, `Off`), motion toggles, native CLog suppression, and preview tools toggle.
- **Safety & Wilderness**: Wilderness display mode (`Above Chatbox`, `Over Chatbox`, `Delay Until Safe`, `Archive Only`, `Normal`), mouse-hover fade, and dismiss-on-damage protection.
- **Audio, Screenshots & Chat**: Volume, silent auto-screenshot minimum tier, and local chat announcement toggle.

## Credits & Licensing

- **Code & Original Pixel Art** (`icon.png`, `panel_icon.png`, `seal_crimson.png`, `seal_emerald.png`): Licensed under BSD 2-Clause (see `LICENSE`).
- **Audio Effects**: CC0 1.0 Public Domain, CC BY 3.0, and original synthesized asset (see `AUDIO_CREDITS.md`).
- **Offline Drop Rate Dataset** (`drop-rates.json`): Derived from the [Old School RuneScape Wiki](https://oldschool.runescape.wiki/), licensed under [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/).
