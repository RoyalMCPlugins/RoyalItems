# RoyalItems 2026.53.0: names and lore are only shown

RoyalItems no longer stores anything on items. Players are shown the name, lore and rarity, and the items
themselves stay vanilla. This was `look: sent`; the setting is gone and there is no `stored` any more.

- **You need PacketEvents**, also next to eco, or eco alone with `display-without-meta: true` in
  `plugins/eco/config.yml`. Without either, players see vanilla items; the console and admins who join are told.
- **Where players see the plain vanilla item:** in creative mode, in chat hovers and death messages, and in
  menus of plugins that put their own lore on an item without asking RoyalItems.
- **Items an older version stored a look on turn vanilla by themselves** as players join and chunks load, also
  with `enabled: false` and in disabled worlds. Enchantments, damage, names given by players and other plugins'
  data stay. Items inside a shulker box or bundle follow once they are taken out, or the box is placed and
  opened. Make a backup first; there is no way back.
- **Gear names its type in one line**, such as UNCOMMON SWORD. `auto-lore.gear-lines` and `gear-categories`
  are added to your `config.yml`. Set `gear-categories: []` for the old lines.
- **The default overrides only set rarity and category.** Your own `items/` files are not changed. For the
  new ones, move the `items/` folder away and restart.
- **An entry can no longer borrow another item's material** (`material:` on a second entry). The first entry
  for a vanilla item counts and the console names the others. Items made from such an entry become the
  vanilla item. Use an items plugin for custom items.
- **Removed settings:** `look`, `format-on-join`, `dress-enchanted`, `removed-items`, `format-sweep-seconds`.
  Lines left in `config.yml` do nothing.
- **Update `messages.yml`.** Several lines have new text. If you never edited the file, delete it before you
  start the server; otherwise take over `usage`, `reload.done` and the `inspect` part from the new default.
- **Removed commands and permissions:** `/royalitems give`, `formatinv` and `strip`, with `royalitems.give`,
  `royalitems.formatinv` and `royalitems.strip`.

For plugin developers: `formatIfSupported` and `format` now always return vanilla items, `getItemId`,
`getFuelId`, `getRarity` and `getTag` answer for vanilla items, and `royalitems:*` tags are no longer on them.
Use `shown(stack)` for a menu icon. `sendsLook`, `formatOnJoin`, `formatInventory`, `refreshInventory`,
`stripInventory`, `restoreAnvilName`, `wroteName` and `isCurrent` are gone.

# RoyalItems 2026.52.2: `look: sent`

A new setting in `config.yml`, `look`, decides where names, lore and rarity live. An update adds
`look: stored`, which is how it has always worked, so nothing changes until you edit it.

With `look: sent` items stay fully vanilla on the server and the look is only sent to players. Stacks from
farms, hoppers and crafters merge, hopper sorters accept them, and other plugins see ordinary items. It needs
PacketEvents, also next to eco, or eco alone with `display-without-meta: true` in `plugins/eco/config.yml`.

For plugin developers: `FormattedItemService.shown(stack)` returns a copy as players see it, for menu icons.

# RoyalItems 2026.52.0: names move to item_name

RoyalItems now writes its name to the item's own name (the `item_name` component) instead of a
custom name. To vanilla a custom name means "renamed by a player", so it caused:

- an unrenamed name tag naming a mob "Name Tag" (and being used up);
- placed boats, minecarts, armor stands, spawn-egg mobs and bucketed fish taking the
  item's name ("Oak Boat" labels, a mob called "Zombie Spawn Egg"), and the broken entity dropping an
  item that kept only that name and was never dressed again;
- floating labels on framed items and "using [Diamond Sword]" death messages.

Nothing needs to be done on update. Items already dressed move over by themselves when they are next
touched (join, pickup, container close, craft, anvil, `/royalitems reload` for online players):
our name comes off the custom name and goes into `item_name`, and a name a player gave stays.
Entities named by an older item lose that name when their chunk loads; a framed dressed item is
updated the same way. Drops that carry only our old name (from boats, minecarts, armor stands or
containers placed earlier) are recognised and dressed again.

Plugins that match RoyalItems' stacks against a fresh dressing (RoyalBazaar, RoyalSacks, EconGuard)
keep working: players' dressed items are brought up to date on join and after a reload.

## Other changes in this release

- **Translated names.** Items without a `name:` show the game's own name in the player's language.
  Entries with a `name:` and rarities with a gradient colour stay as written.
- **Crafting.** The preview is dressed, so shift-crafted items stack with the ones you already have.
- **Better default catalog.** Categories such as Mining Item, Farming Item, Combat Item, Spear and Vehicle,
  and rarities that follow the game's own. Your existing `items/` files are not changed. To take it, run
  `/royalitems export`, review `catalog-export/` and move the files into `items/`. Changed rarities or
  categories reach dressed items by themselves.
- **Deleted item files stay deleted.** Default files are only written when there is no `items/` folder.
- **A config.yml with a YAML error now stops the plugin at startup** instead of running on defaults and
  redressing everything. The console names the problem.
- **New options**, both off unless you add them to `config.yml`: `dress-enchanted: true` also dresses loot
  that appears already enchanted, `removed-items: strip` turns items back to plain when their entry is gone.
- **`/royalitems strip <player|all> [--dry-run]`** (permission `royalitems.strip`) takes the dress off. Set
  `enabled: false` first, or items are dressed again as they are used.
- **Shields** are dressed too. An existing catalog has no `shield` entry, so the catch-all rule in
  `rules.yml` covers them.
- **Coal** in the default overrides no longer carries minion lore. It keeps its `fuel_id`.

# RoyalItems 2026.37.0

This update fixes missing-texture hover backgrounds without requiring a resource pack. Existing
configs are safe: the new `tooltip-borders.resource-pack-ready` flag defaults to false even when
the old `enabled` flag is true. Names and rarity lore remain active with vanilla tooltip backgrounds.

On join, pickup, container close or `/royalitems formatinv <player>`, RoyalItems removes its own
previous tooltip styles. For legacy unstamped items, cleanup is limited to the six old defaults on
RoyalItems-owned items. Foreign styles remain untouched. Formatting must be enabled in the world.

EcoItems continues managing its own rarity and presentation. Cross-plugin borders are separately
opted in via `tooltip-borders.include-custom-items`, which defaults to false.

The jar is now `royalitems-2026.37.0.jar`, matching the suite's year.week.minor convention. Remove
the previous RoyalItems jar before installing this replacement; do not leave both in plugins/.

## Included improvements from 0.2.0

Requires Java 25 and Paper 26.2 (built against build 123). Replace the jar and restart the server for
the code upgrade. Subsequent configuration edits use `/royalitems reload`.

## Changes

- Dressing preserves the original stack's state, including container contents and tool damage.
- Definition refresh preserves player-edited names/lore and externally changed tooltip styles.
- Removed identity keys are reconciled; foreign PDC namespaces remain untouched.
- Legacy items migrate conservatively: unknown presentation is retained, not overwritten.
- Automatic formatting honors the master switch. A world-aware API supports world exclusions.
- Reload replaces listeners/timers and rejects malformed YAML without clearing the live catalog.
- API definitions and collections are immutable; reserved identity keys cannot be overwritten in config.
- Rarity detection accepts decorated standalone labels such as `[EPIC]`.

## Configuration behavior

`item_id`, `def_hash` and keys starting with `_ri_` are reserved. Extra tag names must be lowercase
valid namespaced-key paths. Invalid configured item materials, reserved tags and malformed files
reject the reload. Fix the error and reload again; the erroneous file is not rewritten.

Legacy stacks without ownership stamps keep their current name, lore and border. The current
definition becomes the reference for future ownership comparisons. Legacy RoyalItems-namespaced
identity keys absent from the new definition are removed; other namespaces are preserved.

Disabling automatic formatting does not undo decoration already stored on items. The explicit
`give`/`format(id, amount)` factory remains usable. Existing and freshly migrated stacks can have
different metadata until they pass through formatting.

## Staging verification before rollout

1. Use a backup copy of representative player inventories. Check a filled unnamed shulker box,
   damaged tool, lodestone compass and charged crossbow before/after join and container close.
2. Rename a newly dressed sword, change its configured lore, reload, and confirm the name survives.
3. Remove a fuel/extra tag and verify existing stacks lose it while foreign PDC remains intact.
4. Toggle the master switch and world exclusions, and check items in each world.
5. Change the sweep interval, then turn it off; reload each time. Test tooltip borders with
   PacketEvents installed and absent, and with the actual resource pack.
6. Introduce malformed YAML, reload, and confirm the previous catalog continues to work.
7. Check shift crafting, smithing, trading and any shop that compares complete item metadata.

Unit tests use Bukkit doubles. They verify service logic and lifecycle behavior; they do not run
a Paper server or validate client packets end to end.
