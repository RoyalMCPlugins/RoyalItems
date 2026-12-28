package com.mystipixel.royalitems;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

// Keeps track of who is shown names and lore, and keeps what a player was shown off the real items.
public final class PlayerListener implements Listener {

    private final RoyalItemsPlugin plugin;
    private final FormattedItemService service;

    public PlayerListener(RoyalItemsPlugin plugin, FormattedItemService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.updateAudience(event.getPlayer());
        plugin.warnIfLookHidden(event.getPlayer());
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
}
