package com.mystipixel.royalitems;

import com.willfp.eco.core.Eco;
import com.willfp.eco.core.display.Display;
import com.willfp.eco.core.display.DisplayContext;
import com.willfp.eco.core.display.DisplayModule;
import com.willfp.eco.core.display.DisplayPriority;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.UUID;
import java.util.function.Predicate;

// Shows the look through eco's own item display, next to what EcoEnchants and others add there. eco knows the
// real item behind the packet and takes the look off again when a creative client sends one back. The only
// class that references eco.
final class LookEco extends DisplayModule {

    private final FormattedItemService service;
    private final Predicate<UUID> audience;

    private LookEco(FormattedItemService service, Predicate<UUID> audience) {
        // a module needs an eco plugin to belong to, and RoyalItems isn't one
        super(Eco.get().getEcoPlugin(), DisplayPriority.HIGHEST);
        this.service = service;
        this.audience = audience;
    }

    static Object enable(FormattedItemService service, Predicate<UUID> audience) {
        LookEco module = new LookEco(service, audience);
        Display.registerDisplayModule(module);
        return module;
    }

    static void disable(Object module) {
        Display.unregisterDisplayModule((LookEco) module);
        Display.invalidate();
    }

    /** Forgets what eco has cached, so items sent again get the current look. */
    static void forgetShown() {
        Display.invalidate();
    }

    /** Whether eco also displays items that carry no data, such as plain coal. Off in eco's own config. */
    static boolean showsBareItems() {
        return Eco.get().getEcoPlugin().getConfigYml().getBool("display-without-meta");
    }

    @Override
    public void display(DisplayContext context) {
        if (context.getPlayer() == null || !audience.test(context.getPlayer().getUniqueId())) {
            return;
        }
        Look look = service.lookFor(context.getProperties().originalItem());
        if (look == null) {
            return;
        }
        ItemStack item = context.getItemStack();
        ItemMeta meta = item.getItemMeta();
        if (look.name() != null) {
            meta.itemName(look.name());
        }
        if (look.tooltipStyle() != null && meta.getTooltipStyle() == null) {
            meta.setTooltipStyle(NamespacedKey.fromString(look.tooltipStyle()));
        }
        item.setItemMeta(meta);
        if (look.lore() != null) {
            context.getLore().append(look.lore());
        }
    }
}
