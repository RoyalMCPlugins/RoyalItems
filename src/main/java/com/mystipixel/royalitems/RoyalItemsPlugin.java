package com.mystipixel.royalitems;

import com.mystipixel.royalcommon.config.MissingKeys;
import com.mystipixel.royalcommon.config.ConfigFile;
import com.mystipixel.royalcommon.config.BadYamlException;
import org.bstats.bukkit.Metrics;
import org.bstats.charts.SingleLineChart;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;

/**
 * Shows players a name, lore and rarity on vanilla items, in what the server sends them. The items themselves
 * stay vanilla. {@link FormattedItemService} is published to the ServicesManager.
 */
public final class RoyalItemsPlugin extends JavaPlugin {

    private static final int BSTATS_PLUGIN_ID = 36327;

    private FormattedItemService service;

    // Object, not a PacketEvents type, so this class loads without PacketEvents installed
    private Object tooltipBorders;
    private Object lookPackets;
    private Object lookEco;     // nor an eco type
    private StoredLookConverter converter;
    private FormatListener listener;
    private MessageManager messages;
    private boolean lookHidden;     // nothing installed that can show it
    private final java.util.Set<java.util.UUID> audience = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        String problem = configProblem();
        if (problem != null) {
            // running on the shipped defaults would show names and lore in disabled worlds
            getLogger().severe("RoyalItems is not starting: " + problem);
            getLogger().severe("Fix config.yml and restart the server.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        addNewSettings();
        copyDefaultItems();
        service = new FormattedItemService(this);
        int skipped = service.reloadSkippingInvalid();
        if (skipped > 0) {
            getLogger().warning(skipped + " broken catalog entr" + (skipped == 1 ? "y was" : "ies were")
                    + " skipped (see above). /royalitems reload refuses to load until they are fixed.");
        }

        getServer().getServicesManager().register(FormattedItemService.class, service, this, ServicePriority.Normal);
        listener = new FormatListener(this, service);
        getServer().getPluginManager().registerEvents(listener, this);

        messages = new MessageManager(this);
        ItemCommand command = new ItemCommand(this, service, messages);
        getCommand("royalitems").setExecutor(command);
        getCommand("royalitems").setTabCompleter(command);

        setupLook();
        setupTooltipBorders();
        setupMetrics();
        if (getConfig().getBoolean("update-checker", true)) {
            new UpdateChecker(this, "RoyalMCPlugins/RoyalItems").check();
        }

        getLogger().info("RoyalItems enabled: " + service.all().size() + " item(s) described.");
    }

    // left out: a border style removed on purpose must stay removed
    private void addNewSettings() {
        ConfigFile file = ConfigFile.of(this, "config.yml").build();
        try {
            file.load();
        } catch (BadYamlException broken) {
            return;     // configProblem() has checked it already
        }
        if (MissingKeys.in(file).leaveOut("tooltip-borders.styles").applyAndLog()) {
            reloadConfig();
        }
    }

    @Override
    public void onDisable() {
        stopRuntimeTasks();
        getServer().getServicesManager().unregisterAll(this);
    }

    private void stopRuntimeTasks() {
        if (tooltipBorders != null) {
            try {
                TooltipBorderListener.disable(tooltipBorders);
            } catch (RuntimeException | LinkageError ex) {
                getLogger().log(Level.WARNING, "Could not unregister PacketEvents borders", ex);
            } finally {
                tooltipBorders = null;
            }
        }
        stopLook();
        audience.clear();
    }

    private void stopLook() {
        if (converter != null) {
            converter.stop();
            converter = null;
        }
        try {
            if (lookPackets != null) LookPackets.disable(lookPackets);
            if (lookEco != null) LookEco.disable(lookEco);
        } catch (RuntimeException | LinkageError ex) {
            getLogger().log(Level.WARNING, "Could not stop showing item names and lore", ex);
        } finally {
            lookPackets = null;
            lookEco = null;
        }
    }

    // eco rewrites every outgoing item itself, so with eco installed the look goes through it. eco leaves out
    // items without data unless its config says otherwise, and PacketEvents covers those.
    private void setupLook() {
        converter = new StoredLookConverter(this, service, listener::cleanEntity);
        converter.start();
        lookHidden = false;
        if (!service.worldEnabled(null)) {
            return;
        }
        boolean bareThroughEco = false;
        if (getServer().getPluginManager().isPluginEnabled("eco")) {
            try {
                lookEco = LookEco.enable(service, audience::contains);
                bareThroughEco = LookEco.showsBareItems();
            } catch (RuntimeException | LinkageError ex) {
                getLogger().log(Level.WARNING, "Could not show item names and lore through eco. Is it up to date?", ex);
            }
        }
        if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
            try {
                lookPackets = LookPackets.enable(service, audience::contains, lookEco != null);
            } catch (RuntimeException | LinkageError ex) {
                getLogger().log(Level.WARNING, "Could not show item names and lore through PacketEvents", ex);
            }
        }
        if (lookPackets == null && !bareThroughEco) {
            lookHidden = true;
            getLogger().severe("There is nothing to show item names and lore with, so players see "
                    + (lookEco == null ? "vanilla items" : "most items as vanilla") + ". Install PacketEvents "
                    + "(https://modrinth.com/plugin/packetevents)"
                    + (lookEco == null ? "." : ", or set display-without-meta: true in plugins/eco/config.yml."));
        } else {
            getLogger().info("Item names and lore are shown through "
                    + (lookEco == null ? "PacketEvents" : lookPackets == null ? "eco" : "eco and PacketEvents") + ".");
        }
        for (org.bukkit.entity.Player player : getServer().getOnlinePlayers()) updateAudience(player);
    }

    /** Tells an admin who joins that nothing shows the look; the console line is easily missed on a new server. */
    void warnIfLookHidden(org.bukkit.entity.Player player) {
        if (lookHidden && player.hasPermission("royalitems.admin")) {
            messages.send(player, "look-hidden");
        }
    }

    void convertChunk(org.bukkit.Chunk chunk) {
        if (converter != null) {
            converter.add(chunk);
        }
    }

    /** Whether {@code player} is shown names and lore: not in creative, in a disabled world or without a way to. */
    boolean showsTo(org.bukkit.entity.Player player) {
        return !lookHidden && audience.contains(player.getUniqueId());
    }

    private void resend(org.bukkit.entity.Player player) {
        if (lookEco != null) LookEco.forgetShown();
        player.updateInventory();
    }

    void updateAudience(org.bukkit.entity.Player player) {
        updateAudience(player, player.getGameMode());
    }

    // Never for creative: the client sends whole stacks back, so a wire-only look or border would be saved into
    // the real item. On a change, re-send the inventory a tick later, once the new state has applied.
    void updateAudience(org.bukkit.entity.Player player, org.bukkit.GameMode mode) {
        boolean show = mode != org.bukkit.GameMode.CREATIVE && service.worldEnabled(player.getWorld());
        boolean changed = show ? audience.add(player.getUniqueId())
                : audience.remove(player.getUniqueId());
        if (changed && (tooltipBorders != null || lookPackets != null || lookEco != null)) {
            getServer().getScheduler().runTask(this, () -> {
                if (player.isOnline()) resend(player);
            });
        }
    }

    void removeFromAudience(org.bukkit.entity.Player player) {
        audience.remove(player.getUniqueId());
    }

    // Only ItemPacketListener and its subclasses reference PacketEvents; keep it that way so a missing
    // PacketEvents skips this step instead of failing to load the plugin.
    private void setupTooltipBorders() {
        if (!service.worldEnabled(null)) {
            return;
        }
        BorderSettings settings = BorderSettings.read(getConfig(), getLogger());
        if (!settings.active() || settings.styles().isEmpty()) {
            return;
        }
        if (!getServer().getPluginManager().isPluginEnabled("packetevents")) {
            getLogger().warning("tooltip-borders is enabled but PacketEvents is not installed. Rarity "
                    + "borders will only appear on vanilla items. Install PacketEvents "
                    + "(https://modrinth.com/plugin/packetevents) to extend them to every item.");
            return;
        }
        for (org.bukkit.entity.Player player : getServer().getOnlinePlayers()) updateAudience(player);
        try {
            tooltipBorders = TooltipBorderListener.enable(settings.styles(), List.copyOf(settings.context()),
                    settings.debug(), getLogger(), audience::contains);
        } catch (RuntimeException | LinkageError ex) {
            getLogger().log(Level.WARNING, "PacketEvents borders unavailable; names and lore are still shown", ex);
            return;
        }
        getLogger().info("Rarity tooltip borders enabled for " + settings.styles().size()
                + " rarities via PacketEvents (covers all items on the wire)."
                + (settings.debug() ? " [debug on]" : ""));
    }

    private void setupMetrics() {
        Metrics metrics = new Metrics(this, BSTATS_PLUGIN_ID);
        metrics.addCustomChart(new SingleLineChart("formatted_items", () -> service.all().size()));
    }

    /** Other plugins should prefer the ServicesManager. */
    public FormattedItemService service() {
        return service;
    }

    /** Re-read config.yml and every items/**.yml. Throws and keeps the previous catalog on a bad file. */
    public void reloadFormatting() {
        // reloadConfig would log malformed YAML and silently substitute defaults, so reject it first
        String problem = configProblem();
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        String previousConfig = getConfig().saveToString();
        reloadConfig();
        try {
            service.reload();
        } catch (RuntimeException ex) {
            try {
                getConfig().loadFromString(previousConfig);
            } catch (org.bukkit.configuration.InvalidConfigurationException impossible) {
                ex.addSuppressed(impossible);
            }
            throw ex;
        }
        stopRuntimeTasks();
        setupLook();
        setupTooltipBorders();
        long delay = 1;     // one player per tick
        for (org.bukkit.entity.Player player : getServer().getOnlinePlayers()) {
            getServer().getScheduler().runTaskLater(this, () -> {
                if (player.isOnline()) {
                    service.cleanPlayer(player);
                    resend(player);
                }
            }, delay++);
        }
    }

    private String configProblem() {
        try {
            new org.bukkit.configuration.file.YamlConfiguration().load(new File(getDataFolder(), "config.yml"));
            return null;
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException ex) {
            return "Cannot load config.yml: " + ex.getMessage();
        }
    }

    // items/*.yml is enumerated from the jar so new category files ship without a code change. Only for a
    // new install: a file an admin deleted or renamed must not come back and claim its items again.
    private void copyDefaultItems() {
        for (String top : new String[]{"rarities.yml", "rules.yml"}) {
            if (!new File(getDataFolder(), top).exists()) {
                saveResource(top, false);
            }
        }
        if (new File(getDataFolder(), "items").isDirectory()) {
            return;
        }
        try (JarFile jar = new JarFile(getFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.startsWith("items/") && name.endsWith(".yml")) {
                    saveResource(name, false);
                }
            }
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Could not copy default item files from the jar", e);
        }
    }
}

