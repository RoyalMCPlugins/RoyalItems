package com.mystipixel.royalitems;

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
import org.bukkit.entity.Player;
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
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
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
 * the items, so ask here which entry, rarity or fuel a stack is. Older versions did store it, and
 * items that still carry that data are turned back into vanilla ones.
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

    // what older versions stored next to the tags: hashes of the name, lore and border they wrote
    private static final String NAME_STAMP = "_ri_name";
    private static final String LORE_STAMP = "_ri_lore";
    private static final String STYLE_STAMP = "_ri_style";
    private static final Set<String> OLD_STYLES = Set.of("common", "uncommon", "rare", "epic", "legendary", "mythic");

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final Logger logger;
    private final NamespacedKey itemIdKey;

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
    // stamps of every name the catalog renders, to recognise one of ours copied onto an entity
    private final Set<String> nameStamps = new HashSet<>();
    // the plain English names in it, to recognise one written while its item had another rarity
    private final Set<String> automaticNames = new HashSet<>();
    // concurrent: getTag/getFuelId are public and may be called off-thread
    private final Map<String, NamespacedKey> tagKeys = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Rarity> rarities = new HashMap<>();
    private final List<FormattingRule> rules = new ArrayList<>();       // expanded over materials at load

    // per-load state, only set on the throwaway instance that reload() builds
    private boolean lenient;
    private int skipped;
    private final Set<String> unknownRarities = new java.util.TreeSet<>();

    public FormattedItemService(Plugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.itemIdKey = key(ITEM_ID);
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
        nameStamps.clear(); nameStamps.addAll(next.nameStamps);
        automaticNames.clear(); automaticNames.addAll(next.automaticNames);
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
        Rendered look = render(def);
        rendered.put(def, look);
        byId.put(def.id(), def);
        byMaterial.put(def.material(), def);
        if (look.name() != null) {
            nameStamps.add(look.englishStamp());
            if (def.translationKey() != null) {
                automaticNames.add(def.vanillaName());
            }
        }
        return true;
    }

    private void validateTag(String tag) {
        if (!tag.matches("[a-z0-9._/-]+")) throw new IllegalArgumentException("Invalid lowercase identity tag: " + tag);
        if (tag.equals(ITEM_ID) || tag.equals("def_hash") || tag.startsWith("_ri_")) {
            throw new IllegalArgumentException("Reserved RoyalItems tag: " + tag);
        }
        key(tag); // throws on an invalid key before any definition is published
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

    /** Whether {@code stack} still carries data an older version stored on it. Never true for a vanilla item. */
    public boolean isFormattedItem(ItemStack stack) {
        return storedId(stack) != null;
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

    // the id an older version stored on the item
    private String storedId(ItemStack stack) {
        return readTag(stack, itemIdKey);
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
        if (!stack.getPersistentDataContainer().isEmpty()) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta.hasLore() || meta.hasItemName() || meta.hasItemModel() || meta.hasCustomModelDataComponent()
                || meta.getTooltipStyle() != null || meta.isHideTooltip() || (meta.hasDisplayName() && !Look.typedByPlayer(meta.displayName()))) {
            return null;
        }
        return isLodestoneCompass(meta) ? new Look(null, look.lore(), look.tooltipStyle(), look.tags()) : look;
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
        stack = formatIfSupported(stack);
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
        if (readTag(stack, key(Look.SHOWN_TAG)) == null) {
            return stack;
        }
        // a look is only put on an item without a name, lore or style of its own in these places
        ItemStack copy = stack.clone();
        ItemMeta meta = copy.getItemMeta();
        meta.itemName(null);
        meta.lore(null);
        meta.setTooltipStyle(null);
        meta.getPersistentDataContainer().remove(key(Look.SHOWN_TAG));
        copy.setItemMeta(meta);
        return copy;
    }

    /**
     * Whether {@code stack} is the vanilla item with nothing added but, at most, what an older RoyalItems
     * stored on it. False for a renamed, enchanted, damaged or filled item and for another plugin's.
     */
    public boolean isPlain(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        ItemStack bare = strip(stack);
        return !bare.hasItemMeta() || bare.isSimilar(new ItemStack(bare.getType()));
    }

    /** {@code stack} without the name, lore, border and tags an older version stored, or {@code stack} itself. */
    public ItemStack strip(ItemStack stack) {
        return storedId(stack) == null ? stack : undress(stack);
    }

    /** A tag of the stack's entry by name ({@code fuel_id}), or null. */
    public String getTag(ItemStack stack, String tag) {
        String stored = readTag(stack, key(tag));
        if (stored != null || storedId(stack) != null) {
            return stored;
        }
        Look look = lookFor(stack);
        return look == null ? null : look.tags().get(tag);
    }

    private String readTag(ItemStack stack, NamespacedKey k) {
        if (stack == null || !stack.hasItemMeta()) {
            return null;
        }
        // the read-only view avoids the full meta copy getItemMeta() would make
        return stack.getPersistentDataContainer().get(k, PersistentDataType.STRING);
    }

    /** {@code amount} of the vanilla item this entry describes, or null if there is no such entry. */
    public ItemStack format(String id, int amount) {
        FormattedItemDefinition def = byId(id);
        return def == null ? null : new ItemStack(def.material(), Math.max(1, amount));
    }

    /**
     * The vanilla item behind a stack an older version stored its name and lore on, also while RoyalItems is
     * switched off. Everything else comes back as the same object, so a caller can use this to compare or
     * merge stacks without checking the RoyalItems version.
     */
    public ItemStack formatIfSupported(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return stack;
        }
        if (storedId(stack) != null) {
            return undress(stack);
        }
        ItemStack seen = withoutShownLook(stack);
        FormattedItemDefinition def = seen == stack ? byMaterial.get(stack.getType()) : null;
        ItemStack healed = def == null ? null : withoutOrphanName(stack, def);
        return healed == null ? seen : healed;
    }

    /** The same as {@link #formatIfSupported(ItemStack)}: old data goes in every world. */
    public ItemStack formatIfSupported(ItemStack stack, World world) {
        return formatIfSupported(stack);
    }

    // A clone without what we stored: the name, lore and border while they are still what we wrote, and
    // everything in our namespace. What a player or another plugin changed since stays.
    private ItemStack undress(ItemStack stack) {
        ItemStack updated = stack.clone();
        ItemMeta meta = updated.getItemMeta();
        if (meta == null) {
            return stack;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String nameStamp = pdc.get(key(NAME_STAMP), PersistentDataType.STRING);
        Component customName = meta.displayName();
        if (customName != null && wroteAsCustomName(nameStamp, customName)) {
            meta.displayName(null);
        }
        if (meta.hasItemName() && fingerprint(meta.itemName()).equals(nameStamp)) {
            meta.itemName(null);
        }
        if (wroteLore(pdc, meta.lore())) {
            meta.lore(null);
        }
        NamespacedKey style = meta.getTooltipStyle();
        if (style != null && wroteStyle(pdc.get(key(STYLE_STAMP), PersistentDataType.STRING), style)) {
            meta.setTooltipStyle(null);
        }
        for (NamespacedKey tag : pdc.getKeys()) {
            if (tag.getNamespace().equals(itemIdKey.getNamespace())) {
                pdc.remove(tag);
            }
        }
        updated.setItemMeta(meta);
        return updated;
    }

    // englishStamp: the name as versions before 2026.52 wrote it, without the translation
    private record Rendered(Component name, List<Component> lore, String englishStamp) {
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
        return new Rendered(name, lore, fingerprint(english));
    }

    // text() always sets italics explicitly off
    private static boolean styledByUs(Component name) {
        return name != null && name.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE;
    }

    // Whether a custom_name is the name we stamped or, on a v0.1 item without a stamp, any name with italics
    // explicitly off (anvil renames are unstyled). With a stamp any other name is the player's, styled or not.
    private static boolean wroteAsCustomName(String nameStamp, Component customName) {
        return nameStamp == null ? styledByUs(customName) : nameStamp.equals(fingerprint(customName));
    }

    // v0.1 didn't note the lore it wrote. Ours has italics off on every line and ends with the rarity.
    private boolean wroteLore(PersistentDataContainer pdc, List<Component> lore) {
        if (lore == null || lore.isEmpty()) {
            return false;
        }
        String stamp = pdc.get(key(LORE_STAMP), PersistentDataType.STRING);
        if (stamp != null) {
            return stamp.equals(loreFingerprint(lore));
        }
        String last = plain(lore.getLast()).toUpperCase(Locale.ROOT);
        return lore.stream().allMatch(line -> styledByUs(line) || plain(line).isEmpty())
                && rarities.values().stream().map(r -> plain(text(r.display())).toUpperCase(Locale.ROOT))
                .anyMatch(rarity -> !rarity.isBlank() && last.contains(rarity));
    }

    // without a stamp only the six borders the first versions shipped are safe to call ours
    private static boolean wroteStyle(String stamp, NamespacedKey style) {
        return stamp != null ? stamp.equals(style.asString())
                : style.getNamespace().equals("royalitems") && OLD_STYLES.contains(style.getKey());
    }

    // A stack whose only custom data is the name we write, with our identity lost: a placed entity or
    // block entity took the name and gave it back on the drop (boats, minecarts, armor stands, shulker
    // boxes, items dressed before 2026.52). Returns a copy without that name, or null if it isn't one.
    private ItemStack withoutOrphanName(ItemStack stack, FormattedItemDefinition def) {
        ItemMeta meta = stack.hasItemMeta() ? stack.getItemMeta() : null;
        if (meta == null || !meta.hasDisplayName()) {
            return null;
        }
        Rendered look = rendered.computeIfAbsent(def, FormattedItemService::render);
        if (look.name() == null || !(look.englishStamp().equals(fingerprint(meta.displayName()))
                || (def.translationKey() != null && isAutomaticName(meta.displayName(), def.vanillaName())))) {
            return null;
        }
        ItemStack copy = stack.clone();
        ItemMeta bare = copy.getItemMeta();
        bare.displayName(null);
        copy.setItemMeta(bare);
        return looksCustom(copy) ? null : copy;
    }

    /**
     * Whether {@code name} is exactly a name RoyalItems renders for some item: such a name on an entity
     * was copied there from an item dressed before 2026.52, not given by a player.
     */
    public boolean isRenderedName(Component name) {
        if (name == null || nameStamps.isEmpty()) {
            return false;
        }
        if (nameStamps.contains(fingerprint(name))) {
            return true;
        }
        String plain = plain(name);
        return automaticNames.contains(plain) && isAutomaticName(name, plain);
    }

    // Whether name is the automatic name of an item called vanillaName in any rarity: the item may have
    // had another one when it was dressed. White is what the plugin's own defaults used.
    private boolean isAutomaticName(Component name, String vanillaName) {
        if (!styledByUs(name) || !plain(name).equals(vanillaName)) {
            return false;
        }
        String print = fingerprint(name);
        return print.equals(fingerprint(text(Rarity.DEFAULT.color() + vanillaName)))
                || rarities.values().stream().anyMatch(r -> print.equals(fingerprint(text(r.color() + vanillaName))));
    }

    private static String plain(Component name) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(name);
    }

    private static boolean isLodestoneCompass(ItemMeta meta) {
        // isLodestoneTracked stays true after the lodestone is broken; vanilla still names it then.
        return meta instanceof CompassMeta compass && (compass.hasLodestone() || compass.isLodestoneTracked());
    }

    private static String fingerprint(Component component) {
        return digest(component == null ? "null" : net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(component));
    }

    private static String loreFingerprint(List<Component> lines) {
        return digest(lines == null || lines.isEmpty() ? "null" : lines.stream().map(FormattedItemService::fingerprint)
                .collect(java.util.stream.Collectors.joining("\n")));
    }

    private static String digest(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new AssertionError("Java must provide SHA-256", ex);
        }
    }

    /** Turns old stored items in a player's inventory and ender chest back into vanilla ones; returns how many. */
    int cleanPlayer(Player player) {
        return player.isOnline() ? clean(player.getInventory()) + clean(player.getEnderChest()) : 0;
    }

    /** The same for any inventory. Writes back only the slots that changed. */
    int clean(org.bukkit.inventory.Inventory inventory) {
        ItemStack[] contents = inventory.getContents();
        int changed = 0;
        for (int i = 0; i < contents.length; i++) {
            ItemStack after = formatIfSupported(contents[i]);
            if (after != contents[i]) {
                inventory.setItem(i, after);
                changed++;
            }
        }
        return changed;
    }

    // an orphan name aside: nothing else a player or plugin put on the stack
    private static boolean looksCustom(ItemStack stack) {
        if (!stack.hasItemMeta()) {
            return false;
        }
        if (!stack.getPersistentDataContainer().isEmpty()) {
            return true;
        }
        ItemMeta meta = stack.getItemMeta();
        return meta.hasDisplayName() || meta.hasLore() || meta.hasItemName() || meta.hasItemModel()
                || meta.hasCustomModelDataComponent() || hasDynamicState(meta);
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
        if (!meta.getPersistentDataContainer().isEmpty()) {
            return SkipReason.PLUGIN_DATA;
        }
        if (meta.hasLore()) {
            return SkipReason.HAS_LORE;
        }
        return meta.hasDisplayName() && !Look.typedByPlayer(meta.displayName())
                ? SkipReason.CUSTOM_NAME : SkipReason.CUSTOM_ITEM_NAME;
    }

    private NamespacedKey key(String name) {
        return tagKeys.computeIfAbsent(name, n -> new NamespacedKey(plugin, n));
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
