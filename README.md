# SmartFarmer 1.0.1

Paper plugin for Minecraft 26.4.1 / Java 25.

## What it does

Adds one custom, low-priority Paper `MobGoals` goal to adult farmer villagers whose claimed `JOB_SITE` memory points to a composter. During the normal daytime work window (2000–8999), the goal looks for a dirt or grass block within 12 horizontal blocks, from 3 blocks below to 2 blocks above the villager's feet (to handle uneven terrain). The target must have an air block above it and all 24 other cells in its same-height 5×5 square must be water. It walks to one target using one pathfinding request, then converts it to farmland and plays `ITEM_HOE_TILL`.

The composter can be at any valid claimed job-site location, including directly above one of the water cells. The plugin does not change villager profession, inventory, memory, trades, crops, or vanilla goals.

## Important API limitation

Paper exposes a public `MobGoals` API and a public entity `Pathfinder` API. It does **not** expose a supported high-level hook into the villager's internal Brain/work behavior tree. SmartFarmer therefore adds a low-priority movement goal and leaves the vanilla goal/Brain systems installed. This is the least invasive public-API approach, but absolute 100% vanilla behavior cannot be guaranteed: vanilla Brain navigation can still compete for movement, and this should be play-tested on the exact Paper build. No NMS/CraftBukkit internals are used.

## Build (recommended: build the jar against the real Paper API)

Requirements: JDK 25 and Maven 3.9+.

From this folder run:

```bash
mvn clean package
```

The release jar is written to `target/SmartFarmer-1.0.1.jar`. Maven resolves the Paper API as `provided`, so the Paper server supplies it at runtime.

## Install

1. Stop the Paper server.
2. Copy `target/SmartFarmer-1.0.1.jar` into the server's `plugins/` folder.
3. Start the server and check the console for `SmartFarmer enabled`.
4. Stand near a villager and run `/farmer debug` (operator permission by default).
5. Restart after replacing/updating the jar; do not hot-swap it while villagers are working.

## Debug output

`/farmer debug` inspects the nearest villager within 16 blocks and reports whether it is adult, a farmer, has a `JOB_SITE` memory pointing to a composter, and whether a valid water-ring target is nearby. It also reports whether the custom goal is registered.

## Source walkthrough

### `SmartFarmerPlugin.java`

- `onEnable()` — registers the goal on villagers already loaded, then installs spawn/career-change listeners and a low-frequency registration scan for villagers who age into adulthood. It does not replace or clear vanilla goals.
- `register(Villager)` — checks eligibility and registers the custom goal only once, using its unique `GoalKey`.
- `eligibleIdentity(Villager)` — enforces adult + farmer.
- `composterJobSite(Villager)` — reads the villager's real `MemoryKey.JOB_SITE`; it accepts only a same-world block whose material is `COMPOSTER`. A random nearby composter is not enough.
- `candidates(Villager)` — scans the horizontal area around the villager, finds valid soil within a circular 12-block horizontal radius and from 3 blocks below to 2 blocks above its feet, skips unloaded chunks, and sorts targets by distance.
- `isValidHoeTarget(Block)` — enforces dirt/grass, passable block above, and water in every one of the 24 surrounding same-Y positions in the 5×5 square.
- `diagnose(Villager)` — returns a human-readable reason why the villager is blocked or the nearest valid target.
- `onCommand(...)` — implements `/farmer debug`, choosing the nearest villager to the player and printing diagnostics.
- `HoeGoal.shouldActivate()` — checks the villager and selects a target only when the goal is eligible to begin.
- `HoeGoal.start()` — issues exactly one `Pathfinder.moveTo(...)` call for that run. It does not call `moveTo` from `tick()`.
- `HoeGoal.tick()` — watches progress, looks at the target, revalidates the soil/water ring, then swings, converts to farmland, plays the hoe sound, and stops the path.
- `HoeGoal.shouldStayActive()` — stops when eligibility is lost, the villager is sleeping/trading/outside work hours, the target changes, or the 160-tick timeout expires.
- `HoeGoal.stop()` — clears only the path owned by this goal and resets its temporary state.
- `FarmerListener.onSpawn()` — waits one tick after spawning before registration so villager data can initialize.
- `FarmerListener.onCareerChange()` — registers a villager after it becomes a farmer.

### `plugin.yml`

Declares the plugin entry point, Paper API version, `/farmer` command, and an operator-only-by-default debug permission.

### `pom.xml`

Declares the Paper Maven repository, Paper API 26.4.1 as a `provided` dependency (not bundled in the jar), and Java 25 compilation.

## Rule details / assumptions

- “24 blocks” is implemented literally as every non-center block in the same-height 5×5 square being `WATER`.
- “Air above” is implemented with `Material.isAir()`, which accepts the air variants and rejects plants/other passable blocks.
- Only `DIRT` and `GRASS_BLOCK` are hoe targets.
- The custom goal is restricted to daytime work hours (world time 2000–8999) and yields to higher-priority movement goals. It may not activate if vanilla villager behavior is already using movement.


## 1.0.1 diagnostic and search changes

- Searches a circular 12-block horizontal radius and multiple Y levels around the villager instead of only `villagerY - 1`; unloaded chunks are skipped.
- Pathfinds to the air block above the target soil (the villager's standing position), not into the soil block itself.
- Claims only the `MOVE` goal control so vanilla look goals are not unnecessarily blocked.
- Throttles failed target searches to once per 20 ticks per villager to reduce repeated block scans.
- `/farmer debug` reports the nearest dirt/grass candidate, whether it has air above, and how many of the 24 same-level ring cells are water. It lists missing ring offsets.
- `/farmer debug` also reports the `mobGriefing` gamerule and occupied villager inventory slots to help diagnose vanilla bread pickup. SmartFarmer does not alter item pickup.
