# RoyalItems

Gives ordinary vanilla items a name, lore and a rarity, without changing the items: players are shown the look, and the server keeps ordinary vanilla items.

- A full list of vanilla items is included, and every entry can be changed.
- Shows the rarity and category under vanilla items. Potions, maps, books, heads, banners and fireworks stay as they are. Gear names its type, such as **UNCOMMON SWORD**.
- Stacks, hopper sorters and other plugins' shops work as they do without RoyalItems.
- Items with their own name, lore or plugin data are left alone.
- Names appear in each player's own language.
- Other plugins can ask which item, rarity or fuel something is.

## Requirements

Paper 26.2 or newer and Java 25. Something has to show the look: [PacketEvents](https://modrinth.com/plugin/packetevents), also next to eco, or eco alone with `display-without-meta: true` in `plugins/eco/config.yml`.

## Documentation

https://royalmcplugins.github.io/plugins/royalitems/

Setup, item entries, commands and what works with it. Coming from an older version? Read [UPGRADING.md](UPGRADING.md) too.

For developers: [FormattedItemService](https://royalmcplugins.github.io/plugins/royalitems/#for-developers) and [all plugin APIs](https://royalmcplugins.github.io/developers/).

## Download

https://github.com/RoyalMCPlugins/RoyalItems/releases

## Building

Needs JDK 25 and Maven.

```bash
mvn clean verify
```

The jar is `target/royalitems-<version>.jar`.

## License

MIT, see [LICENSE](LICENSE).
