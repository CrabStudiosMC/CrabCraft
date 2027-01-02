# Builder’s Stick

CrabUtilities handles the edits. Nexo supplies the item and its model. The gameplay switch defaults to off.

## Try it on a test server

1. Use Java 25 and Paper 26.4.1 with Nexo and CoreProtect. This build was tested with Paper build 93, Nexo 1.32-dev-da364c147 and CoreProtect 25.0 development. Leave CoreProtect's `api-enabled` set to `true`.
2. With the test server stopped, install the Paper build of CrabUtilities as the only CrabUtilities jar. Put `builders_stick.yml` in `plugins/Nexo/items/` and keep the gold-tipped texture at `plugins/Nexo/pack/assets/crabcraft/textures/item/builders_stick.png`. Replace the previous item definition if present. Avoid duplicate IDs.
3. Start the server. In `plugins/CrabUtilities/modules/gameplay.yml` set `builder-stick.enabled` to `true` using the nested YAML below. Leave the other gameplay settings intact.

```yaml
builder-stick:
  enabled: true
  archaeology-chance-percent: 2.0
```

4. Run `/crabutilities reload gameplay`. Use `/nexo reload all` if you edited the item or texture while Nexo was running. Make sure the test client accepts the resource pack.
5. Get a fresh copy with `/nexo give builders_stick`. Retire any old debug-stick prototypes. No debug-stick permission is needed. To disable editing again, set the switch to `false` and reload gameplay.

## Controls

Hold it in your main hand in survival or creative. Left-click selects a property. Right-click changes the value. Sneak to reverse either cycle. Selection is per player and shared across materials with the same controls. Four clicks per server tick are processed, with no wait between ticks.

The action bar shows the selected property and its current value, such as `Facing: North`. Edit `builder-stick.action-bar` in `messages.yml` to change the format, then run `/crabutilities reload messages`.

| Target | Controls |
| --- | --- |
| Stairs | Facing, half and straight, inner or outer corners |
| Single slabs | Top and bottom |
| Fences, panes, iron bars and copper bars | Toggle each horizontal connection separately |
| Walls | Set each side to none, low or tall and toggle the centre post with `Post` |
| Logs, wood, stems, hyphae, pillars, chains and decorative axis blocks | X, Y and Z |
| Glazed terracotta, carved pumpkins and jack o’lanterns | Horizontal facing |

Double slabs cannot be created or edited. Waterlogging remains unchanged. Vanilla can recalculate a connection or stair shape after nearby blocks change. The tool respects spawn protection, the world border and existing event denials. It does not check land ownership or prevent changes around entities.

## Archaeology

Use an unbrushed block from a generated structure. To test quickly, set `archaeology-chance-percent` to `100` in the existing `builder-stick` section of `plugins/CrabUtilities/modules/gameplay.yml`, make sure `enabled` is true and run `/crabutilities reload gameplay`. Return the percentage to `2.0` and reload after testing. Use a number from 0 to 100 without a percent symbol. Setting the chance to `0` stops new drops while keeping the editing tool enabled. Out-of-range and nonnumeric values pause new drops and log a warning.

The first accepted brush stroke on a fresh block rolls independently of its vanilla reward. A win shows the gold tip using Minecraft’s normal animation. Minecraft saves the chosen item on the block and consumes the loot table. Stopping, switching players, letting the dust reset, changing the chance or restarting the server keeps that item fixed. A win replaces one of the following ordinary items when present. Every other vanilla reward is saved with the block and drops alongside the stick at completion.

| Natural source | Items the stick can replace |
| --- | --- |
| Trail ruins, common gravel | Wheat, wooden hoe or brick |
| Trail ruins, rare gravel | None. The original rare reward always drops. |
| Cold ocean ruins, gravel | Wheat, wooden hoe or coal |
| Warm ocean ruins, sand | Wheat, wooden hoe or coal |
| Desert pyramids, sand | Gunpowder |
| Desert wells, sand | Ordinary stick |

The plugin checks that the material matches an unopened vanilla archaeology table and excludes player placements. Recovered blocks have no table. Previously generated chunks work without regeneration. Admin tools that create identical block data directly can simulate a natural block. The original items on winning blocks require CrabUtilities to be installed at completion, even if the feature has since been switched off.

This build uses the Paper 26.4.1 brush event order and native loot method to preserve seeded results. Check the behaviour again after a server upgrade. If the method cannot be found, the plugin logs a warning and leaves loot to Minecraft.

### Quick check

1. Start a fresh block at 100 and stop as soon as the stick appears.
2. Switch to 0, reload gameplay and finish the block. The same stick should drop.
3. Start a second fresh block at 0. Switch back to 100, reload and finish that block. Its vanilla item should stay the same.
4. Brush a hand-placed block at 100. It should give no stick. Restore 2.0 and reload.

## Verification

The underlying item is a single non-damageable recovery compass. It has no fuel value or vanilla recipe input. The Nexo ID identifies it independently of its display name and model. The plugin also blocks crafting, automated crafting, cooking, fuel, smithing, grinding, anvil use and helmet merging.

For a rollback check, prepare blocks using a different account from the tester. Make several edits in a dedicated area, including a waterlogged stair and a fence connection. Stand nearby and run these commands with the tester’s actual name and a time window covering only the test. The rollback and restore commands affect every matching block edit in that area.

```text
/co lookup u:Tester t:2m r:5 a:block
/co rollback u:Tester t:2m r:5 a:block
/co restore u:Tester t:2m r:5 a:block
```

Inspect both removal and placement records. Compare block properties after each command in F3. Each edit submits the complete old and new states as a pair. CoreProtect queues writes asynchronously. A rejected call reverts the local edit and pauses editing until a gameplay reload. Acceptance by the API cannot guarantee a later database commit.

Rollback and restore use CoreProtect’s normal block updates. Neighbouring fences, walls, panes and stairs can recalculate their shapes even when the recorded block data is correct.
