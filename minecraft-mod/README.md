# Prestige Macro — Fabric Mod for Minecraft 1.21.11

Fully automated prestige loop that reads your server's required prestige level
from the nether star's lore and triggers itself every time you hit that level.

## What it does

1. **Press P** → sends `/prestige`, clicks the nether star, closes the GUI
2. **Reads the lore** on the nether star to find out what level you need for the *next* prestige
3. **Watches chat** for level-up messages — the moment you hit that level, it auto-prestiging again
4. **Repeats forever** — each prestige reads the new required level for the next one
5. **Press P again** at any time to cancel auto mode

## In-game messages (local chat only, not sent to server)

| Message | Meaning |
|---|---|
| `Next prestige at level 50. Watching chat...` | Required level read from lore, now listening |
| `Level 50 reached — auto-prestiging now!` | Triggered automatically |
| `Auto-prestige disabled.` | You pressed P a second time to stop |
| `GUI did not open in time.` | Server was slow; auto mode still active |

## Requirements

- Minecraft Java Edition **1.21.11**
- Fabric Loader **0.16.14+**
- Fabric API for **1.21.11**
- Java **21**

## Building

> **Before building**, verify the exact dependency versions for 1.21.11 at:
> **https://fabricmc.net/develop**
>
> Update `gradle.properties` if any of these differ:
> - `yarn_mappings` — e.g. `1.21.11+build.1`
> - `loader_version` — e.g. `0.16.14`
> - `fabric_version` — e.g. `0.119.3+1.21.11`

```bash
# First time only (if gradlew is missing):
gradle wrapper --gradle-version 8.10

# Build:
./gradlew build          # Linux/macOS
gradlew.bat build        # Windows
```

Output jar is in `build/libs/`. Drop it + Fabric API into your `mods/` folder.

## Keybind

**P** by default — change it in **Options → Controls → Prestige Macro**.

## Tuning

| Constant in `PrestigeMacroClient.java` | Default | What it does |
|---|---|---|
| `COMMAND_DELAY_TICKS` | `5` | Ticks to wait after `/prestige` before looking for the GUI (~0.25 s) |
| `TIMEOUT_TICKS` | `100` | Give up waiting for GUI after this many ticks (~5 s) |
| `LORE_LEVEL_PATTERN` | `level/lvl + number` | Regex used to read required level from nether star lore |
| `CHAT_LEVEL_PATTERN` | `level/lvl + number` | Regex used to detect level-up in chat |

If your server's level-up chat message doesn't match (e.g. `[!] You are now rank 50`),
edit `CHAT_LEVEL_PATTERN` in the source and rebuild.

## Notes

- **Client-side only** — does not need to be installed on the server.
- The mod is a **pure listener**; it sends no extra packets beyond the `/prestige` command and the slot click.
