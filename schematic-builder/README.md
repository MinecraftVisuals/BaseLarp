# Schematic Builder (Fabric 1.21.11)

Press **C**, drop a `.litematic` file into the menu, press **Build** – the schematic is placed as **real blocks**
in the world. No hologram / projection. Works in singleplayer and on multiplayer servers that have this mod.

## How it works

A client-only mod can never place real blocks on a server (the server decides what exists). So this mod has two halves:

* **Client** – the C menu. It reads your `.litematic`, uploads it to the server in small chunks and runs the paste command.
* **Server** (or the integrated server in singleplayer) – receives the file, parses it and places the blocks over several
  ticks so the server never freezes. The last build can be undone.

That means: **the mod must be installed on the server too**, and the player needs **operator / game-master permission (level 2)**,
exactly like WorldEdit or `/setblock`. In singleplayer, turn on *Allow Commands* (cheats) for the world.

## Using it

1. Put the jar in `mods/` (client, and server if you play multiplayer). Needs Fabric Loader 0.18.1+ and Fabric API.
2. In game press **C** (rebindable in Controls → Schematic Builder).
3. Drag a `.litematic` onto the Minecraft window – or click one from the `.minecraft/schematics/` folder list.
4. Set X / Y / Z (defaults to your position). The schematic's lowest corner is placed there.
5. Optionally rotate (0/90/180/270) or turn on *Paste air* (carves out the space first).
6. **Build (real blocks)**. **Undo last build** reverts it.

Commands (the menu just runs these for you):

```
/schematicbuilder paste <x y z> [rotation 0-3] [air true|false]
/schematicbuilder undo
/schematicbuilder cancel
```
`/sbuild` is a short alias.

## Config

`config/schematicbuilder.properties` is created on first start (on the server for server-side limits):

| key | default | meaning |
|---|---|---|
| `blocksPerTick` | 8192 | blocks placed per tick; lower it if the server lags |
| `maxUploadMb` | 32 | max `.litematic` size |
| `maxDecompressedMb` | 256 | zip-bomb protection |
| `maxBlocks` | 50000000 | max schematic volume |

## Known limitations (v1)

* Block entities are **not** pasted yet: chest contents, sign text, banners, heads, spawners come out empty/blank.
* Entities (item frames, armor stands, paintings) are not pasted.
* Blocks are placed without neighbour updates, so redstone/water may need a nudge.
* Only the most recent build can be undone, and it doesn't restore block entity contents.
* Unknown blocks (from mods the server lacks) are skipped and listed in chat.

## Building

Needs JDK 21 and Gradle 9.2+ (no wrapper is included).

```
gradle build
```

The jar is in `build/libs/`. Every push to GitHub also builds it via **Actions** (Actions tab → latest run → *Artifacts*).

If Gradle says a version doesn't exist, check <https://fabricmc.net/develop> and update `gradle.properties`
(`yarn_mappings`, `loader_version`, `fabric_api_version`).

## License

MIT
