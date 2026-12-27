# RoyalItems

Gives ordinary vanilla items a name, lore and a rarity, without turning them into custom items. Items keep their material, damage and enchantments.

- A full list of vanilla items is included, and every entry can be changed.
- The look can be stored on items or only shown to players.
- Items with their own name, lore or plugin data are left alone.
- Names appear in each player's own language.
- Other plugins can ask which item, rarity or fuel something is.

## Requirements

Paper 26.2 or newer and Java 25. PacketEvents is needed for `look: sent` and for borders on other plugins' items.

## Documentation

https://royalmcplugins.github.io/plugins/royalitems/

Setup, item entries, commands and what works with it. Coming from an older version? Read [UPGRADING.md](UPGRADING.md) too.

For developers: [FormattedItemService](https://royalmcplugins.github.io/plugins/royalitems/#for-developers) and [all plugin APIs](https://royalmcplugins.github.io/developers/).

### Showing the look without storing it

Read [Stored or only shown](https://royalmcplugins.github.io/plugins/royalitems/#stored-or-only-shown) before you switch to `look: sent`, and [Works with](https://royalmcplugins.github.io/plugins/royalitems/#works-with) for EcoShop.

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
