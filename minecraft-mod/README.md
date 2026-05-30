# Prestige Macro — Fabric Mod for Minecraft 1.21.11

Pressing a configurable keybind will automatically:
1. Send `/prestige` in chat
2. Wait for the prestige GUI to open
3. Click the nether star in the GUI
4. Close the GUI

## Requirements

- Minecraft Java Edition **1.21.11**
- Fabric Loader **0.16.14+**
- Fabric API for 1.21.11
- Java **21**

## Building

> **Before building**, verify the exact dependency versions for 1.21.11 at:
> https://fabricmc.net/develop
>
> Update `gradle.properties` if needed (`yarn_mappings`, `loader_version`, `fabric_version`).

```bash
# On Linux/macOS
./gradlew build

# On Windows
gradlew.bat build
```

The compiled `.jar` will be in `build/libs/`.  
Copy it into your Minecraft `mods/` folder alongside Fabric API.

## Setting up the Gradle wrapper (first time)

If `gradlew` / `gradlew.bat` is missing, run once inside this folder:

```bash
gradle wrapper --gradle-version 8.10
```

## Default Keybind

**P** — configurable in Minecraft's Controls menu under the **"Prestige Macro"** category.

## Tuning

If the GUI opens slowly on your server, increase `COMMAND_DELAY_TICKS` in
`PrestigeMacroClient.java` (default: 5 ticks = 0.25 seconds).

## Notes

- This is a **client-side only** mod. It does not need to be installed on the server.
- The macro resets automatically if the GUI doesn't appear within 5 seconds.
