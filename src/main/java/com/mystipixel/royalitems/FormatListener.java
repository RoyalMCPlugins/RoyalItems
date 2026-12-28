package com.mystipixel.royalitems;

import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

// Keeps track of who is shown names and lore, and turns items an older version stored them on back into
// vanilla ones wherever they turn up. That clean-up also runs while RoyalItems is switched off.
public final class FormatListener implements Listener {

    private final RoyalItemsPlugin plugin;
    private final FormattedItemService service;

    public FormatListener(RoyalItemsPlugin plugin, FormattedItemService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.updateAudience(event.getPlayer());
        plugin.warnIfLookHidden(event.getPlayer());
        service.cleanPlayer(event.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        plugin.updateAudience(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        plugin.updateAudience(event.getPlayer(), event.getNewGameMode());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.removeFromAudience(event.getPlayer());
    }

    // the client sends whole items in creative, and right after switching it still holds what it was shown
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCreative(InventoryCreativeEvent event) {
        ItemStack stack = event.getCursor();
        ItemStack bare = service.withoutShownLook(stack);
        if (bare != stack) {
            event.setCursor(bare);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        // Skip partial pickups: swapping the stack here skips the server's restore of the remainder and
        // the rest of the stack vanishes. The next inventory close covers it.
        if (event.getEntity() instanceof Player && event.getRemaining() == 0) {
            clean(event.getItem());
        }
    }

    // MONITOR: a chest a protection plugin keeps closed isn't touched
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        Inventory top = event.getInventory();
        // a plugin's menu has no place in the world
        if (top.getLocation() != null && !(top.getHolder(false) instanceof Player)) {
            service.clean(top);
        }
    }

    // next tick, so the closing transaction has settled before the inventory is written
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            plugin.getServer().getScheduler().runTask(plugin, () -> service.cleanPlayer(player));
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        plugin.convertChunk(event.getChunk());
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        event.getEntities().forEach(this::cleanEntity);
    }

    void cleanEntity(Entity entity) {
        if (entity instanceof ItemFrame frame) {
            ItemStack framed = frame.getItem();
            ItemStack bare = service.strip(framed);
            if (bare != framed) frame.setItem(bare, false);
            return;
        }
        if (entity instanceof Item dropped) {
            clean(dropped);
            return;
        }
        if (entity instanceof Vehicle && entity instanceof InventoryHolder holder) {
            StoredLookConverter.convert(service, holder);
        }
        // Items dressed before 2026.52 gave our name to the boat, armor stand or mob made from them. Only
        // what an item can create is checked, and an always-visible name was set by a plugin (a hologram, a
        // shop label that shows an item's name): placing an item never makes the name visible.
        boolean fromItem = entity instanceof Vehicle || entity instanceof ArmorStand || entity instanceof Mob;
        if (fromItem && !entity.isCustomNameVisible() && service.isRenderedName(entity.customName())) {
            entity.customName(null);
        }
    }

    // getItemStack copies on every call, so compare against the copy that was cleaned
    private void clean(Item entity) {
        ItemStack stack = entity.getItemStack();
        ItemStack bare = service.formatIfSupported(stack);
        if (bare != stack) {
            entity.setItemStack(bare);
        }
    }
}
