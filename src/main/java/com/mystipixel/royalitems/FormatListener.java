package com.mystipixel.royalitems;

import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;

// Dresses supported plain items when they are created or acquired. Closing any container covers items
// bought, traded or withdrawn from a GUI.
public final class FormatListener implements Listener {

    private final RoyalItemsPlugin plugin;
    private final FormattedItemService service;

    public FormatListener(RoyalItemsPlugin plugin, FormattedItemService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockDrop(BlockDropItemEvent event) {
        if (!service.worldEnabled(event.getBlock().getWorld())) {
            return;
        }
        for (Item entity : event.getItems()) {
            dress(entity);
        }
    }

    // Combining or repairing a dressed item with the rename field left as it was drops its custom name,
    // which is ours; put it back on the result. A typed name stays.
    @EventHandler(priority = org.bukkit.event.EventPriority.HIGH)
    public void onAnvil(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        if (result == null || !service.worldEnabled(event.getView().getPlayer().getWorld())) {
            return;
        }
        ItemStack restored = service.restoreAnvilName(result);
        if (restored != result) {
            event.setResult(restored);
        }
    }

    // A placed chest, barrel, furnace or shulker box takes the item's name into its block entity. Ours
    // would title the GUI and come back as a plain custom name on the drop, which never redresses or
    // stacks with dressed ones again, so take it off; the drop is then plain and dressed as usual.
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        ItemStack placed = event.getItemInHand().clone();
        if (!service.isFormattedItem(placed)) {
            return;
        }
        org.bukkit.block.Block block = event.getBlockPlaced();
        // the block entity gets the item's components after this event
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (block.getState(false) instanceof org.bukkit.block.TileState tile
                    && tile instanceof org.bukkit.Nameable nameable
                    && service.wroteName(placed, nameable.customName())) {
                nameable.customName(null);
                tile.update(true, false);
            }
        });
    }

    // Items dressed before 2026.52 kept our name in custom_name, which vanilla copies onto the entity
    // a boat, minecart, armor stand, spawn egg or fish bucket creates: an "Oak Boat"
    // label, a mob called "Zombie Spawn Egg". Such stacks are migrated as soon as they are touched,
    // but one used first still names its entity: take the name off. A player's name is never one of
    // ours (anvil names are plain text), so only an exact rendered name is removed.
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityPlace(org.bukkit.event.entity.EntityPlaceEvent event) {
        clearOurNameNextTick(event.getEntity());
    }

    // dispensers don't fire EntityPlaceEvent
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleCreate(org.bukkit.event.vehicle.VehicleCreateEvent event) {
        clearOurNameNextTick(event.getVehicle());
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreatureSpawn(org.bukkit.event.entity.CreatureSpawnEvent event) {
        var reason = event.getSpawnReason();
        if (reason == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.SPAWNER_EGG
                || reason == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.DISPENSE_EGG
                || reason == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.BUCKET) {
            clearOurNameNextTick(event.getEntity());
        }
    }

    // Entities placed or framed before 2026.52: clear our name off them and migrate framed items
    // (a framed item with a custom_name shows a floating label) as their chunk loads.
    @EventHandler
    public void onEntitiesLoad(org.bukkit.event.world.EntitiesLoadEvent event) {
        if (!service.worldEnabled(event.getWorld())) {
            return;
        }
        for (org.bukkit.entity.Entity entity : event.getEntities()) {
            cleanEntity(entity);
        }
    }

    // MONITOR: a chest a protection plugin keeps closed isn't touched
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(org.bukkit.event.inventory.InventoryOpenEvent event) {
        org.bukkit.inventory.Inventory top = event.getInventory();
        // a plugin's menu has no place in the world
        if (service.sendsLook() && top.getLocation() != null && !(top.getHolder(false) instanceof Player)
                && service.worldEnabled(event.getPlayer().getWorld())) {
            service.convert(top);
        }
    }

    @EventHandler
    public void onChunkLoad(org.bukkit.event.world.ChunkLoadEvent event) {
        plugin.convertChunk(event.getChunk());
    }

    // the client sends whole items in creative, and right after switching it still holds what it was shown
    @EventHandler(priority = org.bukkit.event.EventPriority.LOWEST, ignoreCancelled = true)
    public void onCreative(org.bukkit.event.inventory.InventoryCreativeEvent event) {
        ItemStack stack = event.getCursor();
        ItemStack bare = service.withoutShownLook(stack);
        if (bare != stack) {
            event.setCursor(bare);
        }
    }

    private void clearOurNameNextTick(org.bukkit.entity.Entity entity) {
        if (!service.worldEnabled(entity.getWorld())) {
            return;
        }
        // the spawning item's components are applied after these events
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (entity.isValid()) cleanEntity(entity);
        });
    }

    void cleanEntity(org.bukkit.entity.Entity entity) {
        if (entity instanceof org.bukkit.entity.ItemFrame frame) {
            ItemStack framed = frame.getItem();
            if (service.isFormattedItem(framed)) {
                ItemStack refreshed = service.formatIfSupported(framed);
                if (refreshed != framed) frame.setItem(refreshed, false);
            }
            return;
        }
        if (service.sendsLook()) {
            if (entity instanceof Item dropped) {
                dress(dropped);
            } else if (entity instanceof org.bukkit.entity.Vehicle
                    && entity instanceof org.bukkit.inventory.InventoryHolder holder) {
                StoredLookConverter.convert(service, holder);
            }
        }
        // Only what an item can create. An always-visible name was set by a plugin (a hologram, a shop
        // label that shows an item's name): placing an item never makes the name visible.
        boolean fromItem = entity instanceof org.bukkit.entity.Vehicle
                || entity instanceof org.bukkit.entity.ArmorStand || entity instanceof org.bukkit.entity.Mob;
        if (fromItem && !entity.isCustomNameVisible() && service.isRenderedName(entity.customName())) {
            entity.customName(null);
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        if (service.worldEnabled(event.getEntity().getWorld())) {
            replaceIn(event.getDrops());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHarvest(PlayerHarvestBlockEvent event) {
        if (service.worldEnabled(event.getPlayer().getWorld())) {
            replaceIn(event.getItemsHarvested());
        }
    }

    // Runs for the preview and again for every item of a shift-craft, so all of them come out dressed and
    // on one stack; CraftItemEvent fires once per click. HIGHEST: after plugins that set a custom result.
    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
    public void onPrepareCraft(org.bukkit.event.inventory.PrepareItemCraftEvent event) {
        ItemStack result = event.getInventory().getResult();
        if (result == null || !service.worldEnabled(event.getView().getPlayer().getWorld())) {
            return;
        }
        ItemStack formatted = service.formatIfSupported(result);
        if (formatted != result) {
            event.getInventory().setResult(formatted);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (service.worldEnabled(event.getWhoClicked().getWorld())) {
            replaceCurrent(event);
        }
    }

    // The result slot copies the base item's components, dress included, so a netherite upgrade of a dressed
    // diamond sword would preview as "Diamond Sword". Show the redressed result; onSmith covers the take.
    @EventHandler(priority = org.bukkit.event.EventPriority.HIGH)
    public void onPrepareSmith(PrepareSmithingEvent event) {
        ItemStack result = event.getResult();
        if (result == null || !service.worldEnabled(event.getView().getPlayer().getWorld())) {
            return;
        }
        ItemStack formatted = service.formatIfSupported(result);
        if (formatted != result) {
            event.setResult(formatted);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSmith(SmithItemEvent event) {
        if (service.worldEnabled(event.getWhoClicked().getWorld())) {
            replaceCurrent(event);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLoot(LootGenerateEvent event) {
        if (service.worldEnabled(event.getWorld())) {
            replaceIn(event.getLoot());
        }
    }

    // Dressed in the slot only when the click takes the whole output onto an empty cursor. Any other
    // click (half, one, a shift-click that doesn't fit) can leave part of the stack behind, and a
    // dressed remainder no longer matches the plain recipe output, so the furnace stops. MONITOR, so a
    // plugin that cancels the click can't leave the dressed stack in the slot either. What a
    // shift-click or number key moved is dressed a tick later; the rest when the inventory closes.
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onFurnaceTake(InventoryClickEvent event) {
        if (event.getSlotType() != InventoryType.SlotType.RESULT) {
            return;
        }
        InventoryType type = event.getInventory().getType();
        if (type != InventoryType.FURNACE && type != InventoryType.BLAST_FURNACE && type != InventoryType.SMOKER) {
            return;
        }
        if (!service.worldEnabled(event.getWhoClicked().getWorld())) {
            return;
        }
        if (takesWholeStack(event.getAction(), event.getCursor())) {
            replaceCurrent(event);
        } else if (event.getWhoClicked() instanceof Player player) {
            plugin.getServer().getScheduler().runTask(plugin, () -> service.formatInventory(player));
        }
    }

    static boolean takesWholeStack(org.bukkit.event.inventory.InventoryAction action, ItemStack cursor) {
        return action == org.bukkit.event.inventory.InventoryAction.PICKUP_ALL
                && (cursor == null || cursor.getType().isAir());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player) || !service.worldEnabled(player.getWorld())) {
            return;
        }
        // Skip partial pickups: swapping the stack here skips the server's restore of the remainder and
        // the rest of the stack vanishes. The next inventory close dresses it.
        if (event.getRemaining() > 0) {
            return;
        }
        dress(event.getItem());
    }

    // getItemStack copies on every call, so compare against the copy that was dressed
    private void dress(Item entity) {
        ItemStack stack = entity.getItemStack();
        ItemStack formatted = service.formatIfSupported(stack);
        if (formatted != stack) {
            entity.setItemStack(formatted);
        }
    }

    // next tick, so the closing transaction has settled before the inventory is written
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player) || !service.worldEnabled(player.getWorld())) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> service.formatInventory(player));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.updateAudience(event.getPlayer());
        if (!service.worldEnabled(event.getPlayer().getWorld())) {
            return;
        }
        // Items already ours are always brought up to date (definition and storage format), so plugins
        // that match them against a fresh dressing (RoyalBazaar, RoyalSacks, EconGuard) recognise them.
        if (service.formatOnJoin()) {
            service.formatInventory(event.getPlayer());
        } else {
            service.refreshInventory(event.getPlayer());
        }
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        plugin.updateAudience(event.getPlayer());
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(org.bukkit.event.player.PlayerGameModeChangeEvent event) {
        plugin.updateAudience(event.getPlayer(), event.getNewGameMode());
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        plugin.removeFromAudience(event.getPlayer());
    }

    private void replaceIn(List<ItemStack> items) {
        for (int i = 0; i < items.size(); i++) {
            ItemStack formatted = service.formatIfSupported(items.get(i));
            if (formatted != items.get(i)) {
                items.set(i, formatted);
            }
        }
    }

    private void replaceCurrent(InventoryClickEvent event) {
        ItemStack current = event.getCurrentItem();
        ItemStack formatted = service.formatIfSupported(current);
        if (current != null && formatted != current) {
            event.setCurrentItem(formatted);
        }
    }
}
