package com.mystipixel.royalitems;

import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.loot.Lootable;
import org.bukkit.plugin.Plugin;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Turns dressed items in containers back into vanilla ones while {@code look} is {@code sent}. A hopper sorter
 * whose filter item is still dressed refuses the plain items that now drop, so this can't wait until somebody
 * opens it. Works through loaded chunks a little per tick.
 */
final class StoredLookConverter {

    private static final long BUDGET_NANOS = 2_000_000;     // of the 50 ms a tick has

    private record Spot(java.util.UUID world, int x, int z) {
    }

    private final Plugin plugin;
    private final FormattedItemService service;
    private final java.util.function.Consumer<Entity> entities;
    private final Set<Spot> queue = new LinkedHashSet<>();
    private org.bukkit.scheduler.BukkitTask task;

    StoredLookConverter(Plugin plugin, FormattedItemService service, java.util.function.Consumer<Entity> entities) {
        this.plugin = plugin;
        this.service = service;
        this.entities = entities;
    }

    /** Queues everything that is loaded now; its entities won't fire a load event again. */
    void start() {
        for (World world : plugin.getServer().getWorlds()) {
            if (!service.worldEnabled(world)) {
                continue;
            }
            for (Chunk chunk : world.getLoadedChunks()) {
                add(chunk);
            }
            world.getEntities().forEach(entities);
        }
    }

    void add(Chunk chunk) {
        if (!service.worldEnabled(chunk.getWorld())) {
            return;
        }
        queue.add(new Spot(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()));
        if (task == null) {
            task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::work, 1, 1);
        }
    }

    void stop() {
        queue.clear();
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void work() {
        long end = System.nanoTime() + BUDGET_NANOS;
        var next = queue.iterator();
        while (next.hasNext() && System.nanoTime() < end) {
            Spot spot = next.next();
            next.remove();
            World world = plugin.getServer().getWorld(spot.world());
            // an unloaded chunk is queued again when it loads
            if (world != null && world.isChunkLoaded(spot.x(), spot.z())) {
                for (BlockState state : world.getChunkAt(spot.x(), spot.z()).getTileEntities(false)) {
                    // not jukeboxes or shelves: setting their item starts the disc or changes their signal
                    if (state instanceof Container container) {
                        convert(service, container);
                    }
                }
            }
        }
        if (queue.isEmpty()) {
            stop();
        }
    }

    static void convert(FormattedItemService service, InventoryHolder holder) {
        // reading an unopened loot chest would roll its loot
        if (holder instanceof Lootable loot && loot.hasLootTable()) {
            return;
        }
        // a chest's own half: the other one may belong to a chunk that isn't loaded
        service.convert(holder instanceof org.bukkit.block.Chest chest ? chest.getBlockInventory() : holder.getInventory());
    }
}
