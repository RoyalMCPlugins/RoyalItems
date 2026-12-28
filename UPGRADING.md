# RoyalItems 2026.52.4: names and lore are only shown

RoyalItems no longer writes anything on items. Players are shown the name, lore and rarity, and the items
themselves stay vanilla.

## Items stamped by an older version stay stamped

This version doesn't recognise items that 2026.52.3 or older wrote a name and lore on. They keep that text,
don't stack with vanilla ones, and no longer count as the plain item for shops, sacks, prices or fuel. To clean
them, do this before you update. If you already did, go back to 2026.52.3 first:

1. Make a backup and update to 2026.52.3 first. Install PacketEvents.
2. In `config.yml` set `enabled: true`, `disabled-worlds: []`, `look: sent` and `removed-items: strip`, then
   restart. If the console says `removed-items: strip is off`, fix the entries it names and restart.
3. Items turn vanilla as players join and chunks load. Place shulker boxes that hold stamped items and open them
   once. Take stamped items out of bundles, jukeboxes, shelves, pots, armor stands, mobs and other plugins'
   storage, then close your inventory. `/royalitems inspect` tells you about the item in your hand.
4. Update to this version when the items you care about are clean.

Items from an entry that borrows a material (`material:`) are cleaned too once you delete that entry in step 2.
Items from 0.1.0 can keep their old lore if you changed that entry's lore since.

## What else changed

- **You need PacketEvents**, also next to eco, or eco alone with `display-without-meta: true` in
  `plugins/eco/config.yml`. Without either, players see vanilla items; the console and admins who join are told.
- **Where players see the plain vanilla item:** in creative mode, in chat hovers and death messages, and in
  menus of plugins that put their own lore on an item without asking RoyalItems.
- **Gear names its type in one line**, such as UNCOMMON SWORD. `auto-lore.gear-lines` and `gear-categories`
  are added to your `config.yml`. Set `gear-categories: []` for the old lines.
- **The default overrides only set rarity and category.** Your own `items/` files are not changed. For the
  new ones, move the `items/` folder away and restart.
- **An entry can no longer borrow another item's material** (`material:` on a second entry). The first entry
  for a vanilla item counts and the console names the others. Use an items plugin for custom items.
- **Removed settings:** `look`, `format-on-join`, `dress-enchanted`, `removed-items`, `format-sweep-seconds`.
  Lines left in `config.yml` do nothing.
- **Update `messages.yml`.** Several lines have new text. If you never edited the file, delete it before you
  start the server; otherwise take over `usage`, `reload.done` and the `inspect` part from the new default.
- **Removed commands and permissions:** `/royalitems give`, `formatinv` and `strip`, with `royalitems.give`,
  `royalitems.formatinv` and `royalitems.strip`.

For plugin developers: `royalitems:*` tags are not on items any more. `getItemId`, `getFuelId`, `getRarity` and
`getTag` answer for vanilla items, and `shown(stack)` gives the copy for a menu icon. `formatIfSupported` returns
the stack itself. `format`, `strip`, `isFormattedItem` and the other methods that wrote on items are gone.
