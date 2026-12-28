package com.mystipixel.royalitems;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// /royalitems reload | inspect (alias: info) | export
public final class ItemCommand implements CommandExecutor, TabCompleter {

    private final RoyalItemsPlugin plugin;
    private final FormattedItemService service;
    private final MessageManager messages;

    public ItemCommand(RoyalItemsPlugin plugin, FormattedItemService service, MessageManager messages) {
        this.plugin = plugin;
        this.service = service;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        String sub = args.length >= 1 ? args[0].toLowerCase(java.util.Locale.ROOT) : "";
        switch (sub) {
            case "reload" -> reload(sender);
            case "info" -> inspect(sender);   // older name for inspect
            case "export" -> export(sender);
            case "inspect" -> inspect(sender);
            default -> usage(sender, label);
        }
        return true;
    }

    private void export(CommandSender sender) {
        if (!sender.hasPermission("royalitems.admin")) {
            messages.send(sender, "no-permission");
            return;
        }
        java.io.File dir = new java.io.File(plugin.getDataFolder(), "catalog-export");
        try (java.io.InputStream bundled = plugin.getResource("items/0-overrides.yml")) {
            java.util.Set<String> overridden = CatalogExporter.overriddenIds(
                    new java.io.File(plugin.getDataFolder(), "items/0-overrides.yml"),
                    bundled == null ? null : new java.io.InputStreamReader(bundled, java.nio.charset.StandardCharsets.UTF_8));
            int total = CatalogExporter.export(service, dir, overridden);
            messages.send(sender, "export.done", "count", String.valueOf(total));
        } catch (java.io.IOException ex) {
            messages.send(sender, "export.failed", "error", String.valueOf(ex.getMessage()));
        }
    }

    // the entry, what is shown and the border detector's verdict with its reason
    private void inspect(CommandSender sender) {
        if (!sender.hasPermission("royalitems.admin")) {
            messages.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof org.bukkit.entity.Player player)) {
            messages.send(sender, "inspect.players-only");
            return;
        }
        org.bukkit.inventory.ItemStack held = player.getInventory().getItemInMainHand();
        if (held.getType().isAir()) {
            messages.send(sender, "inspect.hold-item");
            return;
        }

        messages.send(sender, "inspect.header");
        messages.send(sender, "inspect.material", "material", String.valueOf(held.getType()));

        String id = service.getItemId(held);
        if (id != null) {
            String fuel = service.getFuelId(held);
            messages.send(sender, "inspect.item-id", "id", id,
                    "fuel", fuel == null ? "" : messages.get("inspect.fuel-id", "fuel", fuel));
            FormattedItemDefinition def = service.byId(id);
            if (def != null) {
                for (Map.Entry<String, String> tag : def.tags().entrySet()) {
                    if (!tag.getKey().equals(FormattedItemService.ITEM_ID)
                            && !tag.getKey().equals(FormattedItemService.FUEL_ID)) {
                        String value = service.getTag(held, tag.getKey());
                        if (value == null) {
                            messages.send(sender, "inspect.tag-missing", "tag", tag.getKey());
                        } else {
                            messages.send(sender, "inspect.tag", "tag", tag.getKey(), "value", value);
                        }
                    }
                }
            }
        }
        String state;
        if (service.isFormattedItem(held)) {
            state = messages.get("inspect.states.still-stored");
        } else if (id != null) {
            state = messages.get("inspect.states.shown");
        } else {
            state = messages.get("inspect.states.not-shown", "reason", skipReason(service.skipReason(held), held));
        }
        messages.send(sender, "inspect.state", "state", state);
        if (id != null && !service.isFormattedItem(held) && !plugin.showsTo(player)) {
            messages.send(sender, "inspect.not-to-you");
        }
        // the border goes by the lore a player sees
        held = service.shown(held);
        inspectBorder(sender, held);
    }

    private void inspectBorder(CommandSender sender, org.bukkit.inventory.ItemStack held) {
        net.kyori.adventure.key.Key explicit = held.getItemMeta().getTooltipStyle();
        if (explicit != null) {
            messages.send(sender, "inspect.border.explicit", "style", explicit.toString());
            return;
        }
        BorderSettings settings = BorderSettings.read(plugin.getConfig(), null);
        if (!settings.active()) {
            messages.send(sender, "inspect.border.vanilla");
            return;
        }

        java.util.List<net.kyori.adventure.text.Component> lore =
                held.hasItemMeta() ? held.getItemMeta().lore() : null;
        if (lore == null || lore.isEmpty()) {
            messages.send(sender, "inspect.border.no-lore");
            return;
        }
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        java.util.List<String> lines = new java.util.ArrayList<>(lore.size());
        for (var line : lore) {
            lines.add(RarityDetect.sanitize(plain.serialize(line)));
        }
        RarityDetect.Match match = RarityDetect.detect(lines, settings.context(), settings.styles().keySet());
        if (match == null) {
            messages.send(sender, "inspect.border.no-match");
            return;
        }
        messages.send(sender, "inspect.border.matched",
                "rarity", match.rarity().toLowerCase(java.util.Locale.ROOT),
                "style", String.valueOf(settings.styles().get(match.rarity())),
                "line", match.line(),
                "match", match.standalone() ? messages.get("inspect.border.standalone")
                        : messages.get("inspect.border.context"));
        if (plugin.getServer().getPluginManager().getPlugin("packetevents") == null) {
            messages.send(sender, "inspect.border.no-packetevents");
        }
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission("royalitems.reload")) {
            messages.send(sender, "no-permission");
            return;
        }
        try {
            plugin.reloadFormatting();
        } catch (RuntimeException ex) {
            messages.send(sender, "reload.failed", "error", String.valueOf(ex.getMessage()));
            plugin.getLogger().log(java.util.logging.Level.WARNING, "RoyalItems reload failed", ex);
            return;
        }
        messages.reload();
        messages.send(sender, "reload.done", "count", String.valueOf(service.all().size()));
    }

    private void usage(CommandSender sender, String label) {
        messages.send(sender, "usage", "label", label);
    }

    private String skipReason(FormattedItemService.SkipReason reason, ItemStack held) {
        return switch (reason) {
            case NO_ITEM -> messages.get("inspect.reasons.no-item");
            case NO_DEFINITION -> messages.get("inspect.reasons.no-definition", "material", String.valueOf(held.getType()));
            case VANILLA_STATE -> messages.get("inspect.reasons.vanilla-state");
            case CUSTOM_NAME -> messages.get("inspect.reasons.custom-name");
            case HAS_LORE -> messages.get("inspect.reasons.has-lore");
            case SWITCHED_OFF -> messages.get("inspect.reasons.switched-off");
            case CUSTOM_ITEM_NAME -> messages.get("inspect.reasons.custom-item-name");
            case PLUGIN_DATA -> messages.get("inspect.reasons.plugin-data");
        };
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>();
            if (sender.hasPermission("royalitems.reload")) {
                subs.add("reload");
            }
            if (sender.hasPermission("royalitems.admin")) {
                subs.add("export");
                subs.add("inspect");
            }
            return filter(subs, args[0]);
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String prefix) {
        String p = prefix.toLowerCase(java.util.Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(java.util.Locale.ROOT).startsWith(p)) {
                out.add(o);
            }
        }
        return out;
    }
}
