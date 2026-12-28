package com.mystipixel.royalitems;

import io.papermc.paper.persistence.PersistentDataContainerView;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.AxolotlBucketMeta;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.FireworkEffectMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.inventory.meta.MusicInstrumentMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.ShieldMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.meta.SuspiciousStewMeta;
import org.bukkit.inventory.meta.TropicalFishBucketMeta;
import org.bukkit.inventory.meta.WritableBookMeta;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * RoyalItems' public API. Players are shown a name, lore and rarity on vanilla items; nothing is stored on
 * the items, so ask here which entry, rarity or fuel a stack is.
 *
 * <p>Get it from the ServicesManager: {@code getServicesManager().load(FormattedItemService.class)}.
 *
 * <p>Threading: {@link #getItemId}, {@link #getFuelId}, {@link #getRarity} and {@link #getTag} are safe from any thread.
 * Everything else must run on the main thread.
 */
public final class FormattedItemService {

    public static final String ITEM_ID = "item_id";
    public static final String FUEL_ID = "fuel_id";
    /** Tag holding the item's rarity id, lower case ({@code rare}). */
    public static final String RARITY = "rarity";

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final Logger logger;
    private final NamespacedKey shownKey;

    private boolean globalEnabled = true;
    private boolean customTooltipStyles;
    // material key ("coal") -> its look; empty while RoyalItems is off. Replaced as a whole, read from any thread
    private volatile Map<String, Look> looks = Map.of();
    private List<String> autoLore = List.of();
    private String defaultCategory;
    private List<String> gearLore = List.of();
    private List<String> gearCategories = List.of();
    private final Set<String> disabledWorlds = new HashSet<>();

    private final Map<String, FormattedItemDefinition> byId = new HashMap<>();
    private final Map<Material, FormattedItemDefinition> byMaterial = new EnumMap<>(Material.class);
    // parsed name and lore per definition
    private final Map<FormattedItemDefinition, Rendered> rendered = new java.util.IdentityHashMap<>();
    private final Map<String, Rarity> rarities = new HashMap<>();
    private final List<FormattingRule> rules = new ArrayList<>();       // expanded over materials at load

    // per-load state, only set on the throwaway instance that reload() builds
    private boolean lenient;
    private int skipped;
    private final Set<String> unknownRarities = new java.util.TreeSet<>();

    public FormattedItemService(Plugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.shownKey = new NamespacedKey(plugin, Look.SHOWN_TAG);
    }

    /**
     * Reload rarities, explicit items and rules. Explicit items win over rules, and the first claim of an
     * id or material wins. Throws on any broken entry and keeps the previous catalog.
     */
    public void reload() {
        reload(false);
    }

    /**
     * Startup load: broken entries, rules or files are logged and skipped instead of failing, so one
     * stale material can't stop the plugin from enabling. Returns how many pieces were skipped.
     */
    public int reloadSkippingInvalid() {
        return reload(true);
    }

    private int reload(boolean lenient) {
        // build away from the published service so a broken file can't erase the live catalog
        FormattedItemService next = new FormattedItemService(plugin);
        next.lenient = lenient;
        next.load();
        byId.clear(); byId.putAll(next.byId);
        byMaterial.clear(); byMaterial.putAll(next.byMaterial);
        rendered.clear(); rendered.putAll(next.rendered);
        rarities.clear(); rarities.putAll(next.rarities);
        rules.clear(); rules.addAll(next.rules);
        disabledWorlds.clear(); disabledWorlds.addAll(next.disabledWorlds);
        globalEnabled = next.globalEnabled;
        customTooltipStyles = next.customTooltipStyles;
        looks = next.looks;
        return next.skipped;
    }

    private void load() {
        globalEnabled = plugin.getConfig().getBoolean("enabled", true);
        customTooltipStyles = plugin.getConfig().getBoolean("tooltip-borders.enabled", false)
                && plugin.getConfig().getBoolean("tooltip-borders.resource-pack-ready", false);
        autoLore = List.copyOf(plugin.getConfig().getStringList("auto-lore.lines"));
        defaultCategory = plugin.getConfig().getString("auto-lore.default-category");
        gearLore = List.copyOf(plugin.getConfig().getStringList("auto-lore.gear-lines"));
        gearCategories = List.copyOf(plugin.getConfig().getStringList("auto-lore.gear-categories"));
        for (String w : plugin.getConfig().getStringList("disabled-worlds")) {
            disabledWorlds.add(w.toLowerCase(Locale.ROOT));
        }

        loadRarities(plugin.getConfig().getConfigurationSection("rarities"));
        loadRarities(fileSection("rarities.yml", "rarities"));

        loadSection(plugin.getConfig().getConfigurationSection("formatted-items"), "config.yml");
        for (File file : yamlFiles(new File(plugin.getDataFolder(), "items"))) {
            YamlConfiguration yaml = readYamlOrSkip(file);
            if (yaml != null) {
                loadSection(yaml.getConfigurationSection("formatted-items"), "items/" + file.getName());
            }
        }
        int explicit = byId.size();

        loadRules(plugin.getConfig().getConfigurationSection("rules"), "config.yml");
        loadRules(fileSection("rules.yml", "rules"), "rules.yml");
        int expanded = expandRules();
        if (globalEnabled) {
            looks = buildLooks();
        }

        logger.info("Loaded " + byId.size() + " item(s): " + explicit + " defined, " + expanded
                + " from " + rules.size() + " rule(s), " + rarities.size() + " rarities.");
        if (!unknownRarities.isEmpty()) {
            logger.warning("Unknown rarity " + unknownRarities + ": those items are shown as common. "
                    + "Fix the spelling or define it in rarities.yml.");
        }
    }

    private Map<String, Look> buildLooks() {
        Map<String, Look> built = new HashMap<>();
        for (FormattedItemDefinition def : byMaterial.values()) {
            if (!isDressable(def.material())) {
                continue;   // an entry for potions or enchanted books, which are left alone
            }
            Rendered look = rendered.computeIfAbsent(def, FormattedItemService::render);
            String style = customTooltipStyles && def.tooltipStyle() != null && !def.tooltipStyle().isBlank()
                    ? Key.key(def.tooltipStyle()).asString() : null;
            built.put(def.material().name().toLowerCase(Locale.ROOT),
                    new Look(look.name(), look.lore(), style, def.tags()));
        }
        return Map.copyOf(built);
    }

    private void skipOrThrow(RuntimeException ex, String what) {
        if (!lenient) {
            throw ex;
        }
        skipped++;
        logger.warning("Skipping " + what + ": " + ex.getMessage());
    }

    private YamlConfiguration readYamlOrSkip(File file) {
        try {
            return readYaml(file);
        } catch (IllegalArgumentException ex) {
            skipOrThrow(ex, file.getName());
            return null;
        }
    }

    private ConfigurationSection fileSection(String fileName, String key) {
        File file = new File(plugin.getDataFolder(), fileName);
        YamlConfiguration yaml = file.isFile() ? readYamlOrSkip(file) : null;
        return yaml == null ? null : yaml.getConfigurationSection(key);
    }

    // falls back to common and records the id so the load warns about the typo once
    private Rarity rarity(String id) {
        Rarity rarity = rarities.get(id);
        if (rarity != null) {
            return rarity;
        }
        if (!id.equals(Rarity.DEFAULT.id())) {
            unknownRarities.add(id);
        }
        return Rarity.DEFAULT;
    }

    private static YamlConfiguration readYaml(File file) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
            return yaml;
        } catch (java.io.IOException | org.bukkit.configuration.InvalidConfigurationException ex) {
            throw new IllegalArgumentException("Cannot load " + file.getName() + ": " + ex.getMessage(), ex);
        }
    }

    private void loadRarities(ConfigurationSection sec) {
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection r = sec.getConfigurationSection(id);
            if (r == null) {
                continue;
            }
            String key = id.toLowerCase(Locale.ROOT);
            String style = r.getString("tooltip-style", null);
            if (customTooltipStyles && style != null && !style.isBlank()) {
                try {
                    Key.key(style);
                } catch (RuntimeException ex) {
                    skipOrThrow(ex, "rarity '" + id + "'");
                    continue;
                }
            }
            rarities.putIfAbsent(key, new Rarity(key, r.getString("display", "&f&l" + id.toUpperCase(Locale.ROOT)),
                    r.getString("color", "&f"), style));
        }
    }

    private void loadRules(ConfigurationSection sec, String source) {
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection r = sec.getConfigurationSection(id);
            if (r == null) {
                continue;
            }
            try {
                FormattingRule rule = FormattingRule.parse(r);
                // validated here so a bad tag drops the whole rule rather than failing mid-expansion
                rule.extraTags().keySet().forEach(this::validateTag);
                rules.add(rule);
                if (!rule.unknownMaterials().isEmpty()) {
                    logger.warning("Rule '" + id + "' in " + source + " lists unknown materials " + rule.unknownMaterials() + ".");
                }
            } catch (RuntimeException ex) {
                skipOrThrow(ex, "rule '" + id + "' in " + source);
            }
        }
    }

    private void loadSection(ConfigurationSection items, String source) {
        if (items == null) {
            return;
        }
        for (String id : items.getKeys(false)) {
            ConfigurationSection sec = items.getConfigurationSection(id);
            if (sec == null) {
                continue;
            }
            try {
                register(parse(id.toLowerCase(Locale.ROOT), sec));
            } catch (RuntimeException ex) {     // register parses the name and lore text
                skipOrThrow(ex, "item '" + id + "' in " + source);
            }
        }
    }

    // first matching rule claims a material
    private int expandRules() {
        if (rules.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (Material material : Material.values()) {
            if (!isDressable(material) || byMaterial.containsKey(material)) {
                continue;   // explicit entries and earlier rules claim first
            }
            for (FormattingRule rule : rules) {
                if (!rule.matches(material)) {
                    continue;
                }
                try {
                    if (register(expand(rule, material))) {
                        count++;
                        break;
                    }
                } catch (RuntimeException ex) {
                    skipOrThrow(ex, "the rule for " + material);
                    break;
                }
            }
        }
        return count;
    }

    private FormattedItemDefinition expand(FormattingRule rule, Material material) {
        Rarity rarity = rarity(rule.rarityFor(material));
        String[] parts = material.name().split("_");
        Map<String, String> ph = new HashMap<>();
        ph.put("name", title(material.name()));
        ph.put("type", title(parts[parts.length - 1]));
        ph.put("material", material.name());
        ph.put("rarity", rarity.display());
        ph.put("rarity_color", rarity.color());
        String category = rule.category() != null ? rule.category() : ph.get("type");
        ph.put("category", category);                                   // as written, for a top descriptor line
        ph.put("category_upper", category.toUpperCase(Locale.ROOT));    // for the bold RARITY CATEGORY footer

        String id = material.name().toLowerCase(Locale.ROOT);
        List<String> lore = new ArrayList<>();
        for (String line : rule.loreTemplate()) {
            lore.add(apply(line, ph));
        }
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put(ITEM_ID, id);
        tags.put(RARITY, rarity.id());
        for (Map.Entry<String, String> e : rule.extraTags().entrySet()) {
            tags.put(e.getKey(), apply(e.getValue(), ph));
        }
        return new FormattedItemDefinition(id, material, apply(rule.nameTemplate(), ph), lore, tags,
                customTooltipStyles ? rarity.tooltipStyle() : null, ph.get("name"),
                rule.nameTemplate().contains("%name%") ? material.translationKey() : null);
    }

    // false if the id or the material was taken
    private boolean register(FormattedItemDefinition def) {
        if (byId.containsKey(def.id())) {
            logger.warning("Duplicate formatted-item id '" + def.id() + "': keeping the first.");
            return false;
        }
        FormattedItemDefinition taken = byMaterial.get(def.material());
        if (taken != null) {
            logger.warning("'" + def.id() + "' is ignored: '" + taken.id() + "' already describes " + def.material()
                    + ". RoyalItems describes each vanilla item once; use an items plugin for a custom item.");
            return false;
        }
        rendered.put(def, render(def));     // throws on broken text, before anything is published
        byId.put(def.id(), def);
        byMaterial.put(def.material(), def);
        return true;
    }

    private void validateTag(String tag) {
        if (!tag.matches("[a-z0-9._/-]+")) throw new IllegalArgumentException("Invalid lowercase identity tag: " + tag);
        if (tag.equals(ITEM_ID)) {
            throw new IllegalArgumentException("Reserved RoyalItems tag: " + tag);
        }
    }

    private static String title(String raw) {
        StringBuilder sb = new StringBuilder();
        for (String word : raw.toLowerCase(Locale.ROOT).split("_")) {
            if (word.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return sb.toString();
    }

    private static String apply(String template, Map<String, String> placeholders) {
        String out = template;
        for (Map.Entry<String, String> e : placeholders.entrySet()) {
            out = out.replace("%" + e.getKey() + "%", e.getValue());
        }
        return out;
    }

    // sorted by path so a file named to sort first (0-overrides.yml) claims its ids before the catalog;
    // _-prefixed template files are skipped
    private static List<File> yamlFiles(File dir) {
        List<File> out = new ArrayList<>();
        collect(dir, out);
        out.sort(java.util.Comparator.comparing(File::getPath));
        return out;
    }

    private static void collect(File dir, List<File> out) {
        File[] entries = dir.listFiles();
        if (entries == null) {
            return;
        }
        for (File f : entries) {
            if (f.isDirectory()) {
                collect(f, out);
            } else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".yml") && !f.getName().startsWith("_")) {
                out.add(f);
            }
        }
    }

    // Only the key is required: it is the item_id and, upper-cased, the default material. Name defaults to
    // the rarity-coloured title case of the key, lore to config.yml auto-lore.
    private FormattedItemDefinition parse(String id, ConfigurationSection sec) {
        String materialName = sec.getString("material", id.toUpperCase(Locale.ROOT));
        Material material = Material.matchMaterial(materialName);
        if (material == null || !material.isItem() || material.isAir()) {
            throw new IllegalArgumentException("Formatted item '" + id + "' has invalid item material '" + materialName + "'");
        }

        Rarity rarity = rarity(sec.getString("rarity", "common").toLowerCase(Locale.ROOT));
        String category = sec.getString("category", defaultCategory);

        String name = sec.getString("name", sec.getString("display-name", null));
        // An automatic name is the material's own, shown in the player's language. An entry under another
        // key than its material is named after the key, which only exists in English.
        String translationKey = null;
        if (name == null) {
            name = rarity.color() + title(id);
            translationKey = id.equals(material.name().toLowerCase(Locale.ROOT)) ? material.translationKey() : null;
        }

        List<String> lore = sec.getStringList("lore");
        if (lore.isEmpty()) {
            boolean gear = !gearLore.isEmpty() && gearCategories.stream().anyMatch(category::equalsIgnoreCase);
            lore = autoLore(gear ? gearLore : autoLore, category, rarity);
        }

        // fuel: is shorthand for a fuel_id tag; tags: adds any others
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put(ITEM_ID, id);
        tags.put(RARITY, rarity.id());
        String fuel = sec.getString("fuel", null);
        if (fuel != null) {
            tags.put(FUEL_ID, fuel);
        }
        ConfigurationSection tagSec = sec.getConfigurationSection("tags");
        if (tagSec != null) {
            for (String k : tagSec.getKeys(false)) {
                validateTag(k);
                tags.put(k, tagSec.getString(k));
            }
        }

        String tooltipStyle = customTooltipStyles ? sec.getString("tooltip-style", rarity.tooltipStyle()) : null;
        if (tooltipStyle != null && !tooltipStyle.isBlank()) Key.key(tooltipStyle);
        return new FormattedItemDefinition(id, material, name, lore, tags, tooltipStyle, title(id), translationKey);
    }

    static List<String> autoLore(List<String> template, String category, Rarity rarity) {
        List<String> lore = new ArrayList<>(template.size());
        for (String line : template) {
            lore.add(MessageManager.fill(line, "category", category, "rarity", rarity.display(),
                    "category_upper", category.toUpperCase(Locale.ROOT)));
        }
        return lore;
    }

    // MiniMessage when the string contains a <tag>, otherwise legacy & codes; always non-italic
    private static Component text(String s) {
        Component c = looksMiniMessage(s) ? MINI.deserialize(s) : LEGACY.deserialize(s);
        return c.decoration(TextDecoration.ITALIC, false);
    }

    private static boolean looksMiniMessage(String s) {
        int open = s.indexOf('<');
        return open >= 0 && s.indexOf('>', open) > open;
    }

    /** Whether names and lore are shown in this world (the global toggle and the disabled-worlds list). */
    public boolean worldEnabled(World world) {
        return globalEnabled && (world == null || !disabledWorlds.contains(world.getName().toLowerCase(Locale.ROOT)));
    }

    /** The entry whose name and lore {@code stack} is shown with, or null if it is shown as it is. */
    public String getItemId(ItemStack stack) {
        return getTag(stack, ITEM_ID);
    }

    public String getFuelId(ItemStack stack) {
        return getTag(stack, FUEL_ID);
    }

    /** The rarity id of the stack's entry ({@code rare}), or null for a stack that is shown as it is. */
    public String getRarity(ItemStack stack) {
        return getItemId(stack) == null ? null : getTag(stack, RARITY);
    }

    /** What players are shown on {@code stack}, or null when it is shown as it is. Any thread. */
    Look lookFor(ItemStack stack) {
        Map<String, Look> current = looks;
        if (current.isEmpty() || stack == null) {
            return null;
        }
        Look look = current.get(stack.getType().name().toLowerCase(Locale.ROOT));
        if (look == null || !stack.hasItemMeta()) {
            return look;
        }
        if (hasPluginData(stack.getPersistentDataContainer())) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta.hasLore() || meta.hasItemName() || meta.hasItemModel() || meta.hasCustomModelDataComponent()
                || meta.getTooltipStyle() != null || meta.isHideTooltip() || (meta.hasDisplayName() && !Look.typedByPlayer(meta.displayName()))) {
            return null;
        }
        return isLodestoneCompass(meta) ? new Look(null, look.lore(), look.tooltipStyle(), look.tags()) : look;
    }

    private static boolean hasPluginData(PersistentDataContainerView data) {
        return !data.isEmpty() && !data.getKeys().stream().allMatch(key -> Look.isNote(key.toString()));
    }

    /** The look of a material by its key ({@code coal}), or null. Any thread. */
    Look lookOf(String materialKey) {
        return looks.get(materialKey);
    }

    /**
     * A copy of {@code stack} as players see it, for a menu that shows a real item and adds lines of its own.
     * For display only: never hand it out.
     */
    public ItemStack shown(ItemStack stack) {
        Look look = lookFor(stack);
        if (look == null) {
            return stack == null ? null : stack.clone();
        }
        ItemStack copy = stack.clone();
        ItemMeta meta = copy.getItemMeta();
        if (look.name() != null) meta.itemName(look.name());
        meta.lore(look.lore());
        if (look.tooltipStyle() != null) meta.setTooltipStyle(NamespacedKey.fromString(look.tooltipStyle()));
        copy.setItemMeta(meta);
        return copy;
    }

    /**
     * {@code stack} without a look that was only meant for the screen, or {@code stack} itself. A creative
     * client sends whole items back, and one that has just switched still holds what it was shown.
     */
    public ItemStack withoutShownLook(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()
                || !stack.getPersistentDataContainer().has(shownKey)) {
            return stack;
        }
        // a look is only put on an item without a name, lore or style of its own in these places
        ItemStack copy = stack.clone();
        ItemMeta meta = copy.getItemMeta();
        meta.itemName(null);
        meta.lore(null);
        meta.setTooltipStyle(null);
        meta.getPersistentDataContainer().remove(shownKey);
        copy.setItemMeta(meta);
        return copy;
    }

    /**
     * Whether {@code stack} is the vanilla item with nothing added. False for a renamed, enchanted, damaged or
     * filled item and for another plugin's.
     */
    public boolean isPlain(ItemStack stack) {
        return stack != null && !stack.getType().isAir()
                && (!stack.hasItemMeta() || stack.isSimilar(new ItemStack(stack.getType())));
    }

    /** A tag of the stack's entry by name ({@code fuel_id}), or null. */
    public String getTag(ItemStack stack, String tag) {
        Look look = lookFor(stack);
        return look == null ? null : look.tags().get(tag);
    }

    /**
     * Returns {@code stack} itself.
     *
     * @deprecated RoyalItems doesn't change items. Still here because other plugins look this method up and
     *     would otherwise do without the rest of the service.
     */
    @Deprecated
    public ItemStack formatIfSupported(ItemStack stack) {
        return stack;
    }

    private record Rendered(Component name, List<Component> lore) {
    }

    private static Rendered render(FormattedItemDefinition def) {
        Component english = def.displayName() == null ? null : text(def.displayName());
        Component name = english;
        if (english != null && def.translationKey() != null) {
            // keeps the colour the text had; a gradient colours letter by letter and so stays English
            name = english.replaceText(b -> b.matchLiteral(def.vanillaName()).once()
                    .replacement(Component.translatable(def.translationKey(), def.vanillaName())));
        }
        List<Component> lines = new ArrayList<>();
        for (String line : def.lore()) {
            lines.add(text(line));
        }
        List<Component> lore = lines.isEmpty() ? null : List.copyOf(lines);
        return new Rendered(name, lore);
    }

    private static boolean isLodestoneCompass(ItemMeta meta) {
        // isLodestoneTracked stays true after the lodestone is broken; vanilla still names it then.
        return meta instanceof CompassMeta compass && (compass.hasLodestone() || compass.isLodestoneTracked());
    }

    // Items whose vanilla name or state is their identity; left alone, even by a catch-all rule.
    // Gear with specialised meta (crossbow, shield) is deliberately not listed.
    private static boolean hasDynamicState(ItemMeta meta) {
        return meta instanceof PotionMeta
                || meta instanceof EnchantmentStorageMeta
                || meta instanceof WritableBookMeta
                || meta instanceof MapMeta
                || meta instanceof FireworkMeta
                || meta instanceof FireworkEffectMeta
                || meta instanceof SuspiciousStewMeta
                || meta instanceof MusicInstrumentMeta
                || meta instanceof SkullMeta
                || meta instanceof BundleMeta
                || meta instanceof AxolotlBucketMeta
                || meta instanceof TropicalFishBucketMeta
                || (meta instanceof BannerMeta && !(meta instanceof ShieldMeta));
    }

    /** Why a stack is shown as it is. */
    public enum SkipReason {
        NO_ITEM, SWITCHED_OFF, NO_DEFINITION, VANILLA_STATE, PLUGIN_DATA, HAS_LORE, CUSTOM_NAME, CUSTOM_ITEM_NAME
    }

    /** Why {@code stack} is shown without a name and lore of ours, or null if it is shown with them. */
    public SkipReason skipReason(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return SkipReason.NO_ITEM;
        }
        if (!globalEnabled) {
            return SkipReason.SWITCHED_OFF;
        }
        if (lookFor(stack) != null) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (hasDynamicState(meta)) {
            return SkipReason.VANILLA_STATE;
        }
        if (byMaterial.get(stack.getType()) == null) {
            return SkipReason.NO_DEFINITION;
        }
        if (hasPluginData(meta.getPersistentDataContainer())) {
            return SkipReason.PLUGIN_DATA;
        }
        if (meta.hasLore()) {
            return SkipReason.HAS_LORE;
        }
        return meta.hasDisplayName() && !Look.typedByPlayer(meta.displayName())
                ? SkipReason.CUSTOM_NAME : SkipReason.CUSTOM_ITEM_NAME;
    }

    public Collection<FormattedItemDefinition> all() {
        return List.copyOf(byId.values());
    }

    public FormattedItemDefinition byId(String id) {
        return id == null ? null : byId.get(id.toLowerCase(Locale.ROOT));
    }

    public FormattedItemDefinition byMaterial(Material material) {
        return byMaterial.get(material);
    }

    /**
     * Whether RoyalItems can describe this material: a real item that can hold a name and lore, and
     * whose vanilla state is not its identity (potions, maps, books, heads, banners, ...).
     */
    public boolean isDressable(Material material) {
        if (material == null || !material.isItem() || material.isAir()) {
            return false;
        }
        ItemMeta meta = new ItemStack(material).getItemMeta();
        return meta != null && !hasDynamicState(meta);
    }
}
