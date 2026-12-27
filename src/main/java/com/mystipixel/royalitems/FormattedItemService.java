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
 * RoyalItems' public API. Identity lives in the PDC ({@code item_id}, {@code fuel_id}, ...); name and
 * lore are display only, never read for logic.
 *
 * <p>Get it from the ServicesManager: {@code getServicesManager().load(FormattedItemService.class)}.
 *
 * <p>Threading: {@link #getItemId}, {@link #getFuelId}, {@link #getRarity} and {@link #getTag} are safe from any thread.
 * Anything that reads the catalog (formatting, {@link #byId}, {@link #all}) must run on the main thread.
 */
public final class FormattedItemService {

    public static final String ITEM_ID = "item_id";
    public static final String FUEL_ID = "fuel_id";
    /** PDC tag holding the item's rarity id, lower case ({@code rare}). */
    public static final String RARITY = "rarity";
    /** PDC stamp of the definition an item was dressed with; a mismatch triggers a refresh. */
    public static final String DEF_HASH = "def_hash";
    private static final String OWNED_TAGS = "_ri_owned_tags";
    private static final String NAME_STAMP = "_ri_name";
    private static final String LORE_STAMP = "_ri_lore";
    private static final String STYLE_STAMP = "_ri_style";
    // Where our name is stored. Absent on items dressed before 2026.52, which kept it in custom_name.
    private static final String STORE_STAMP = "_ri_store";
    private static final String ITEM_NAME_STORE = "item_name";
    // name stamp of an item whose name we left unset
    private static final String NO_NAME = fingerprint(null);

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final Logger logger;
    private final NamespacedKey itemIdKey;

    private boolean globalEnabled = true;
    private boolean customTooltipStyles;
    private boolean formatOnJoin;
    private boolean dressEnchanted;
    private boolean stripRemoved;
    private volatile boolean sent;  // the look is only shown to players, never stored
    // material key ("coal") -> its look; empty unless it is sent. Replaced as a whole, read from any thread
    private volatile Map<String, Look> looks = Map.of();
    private List<String> autoLore = List.of();
    private String defaultCategory;
    private final Set<String> disabledWorlds = new HashSet<>();

    private final Map<String, FormattedItemDefinition> byId = new HashMap<>();
    private final Map<Material, FormattedItemDefinition> byMaterial = new EnumMap<>(Material.class);
    private final Map<String, ItemStack> templates = new HashMap<>();   // id -> prebuilt stack (amount 1)
    // parsed name and lore per definition and their stamps, so dressing doesn't re-parse and re-hash them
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
    private boolean incomplete;     // something in the files was ignored without being skipped as broken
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
        templates.clear(); templates.putAll(next.templates);
        rendered.clear(); rendered.putAll(next.rendered);
        nameStamps.clear(); nameStamps.addAll(next.nameStamps);
        automaticNames.clear(); automaticNames.addAll(next.automaticNames);
        rarities.clear(); rarities.putAll(next.rarities);
        rules.clear(); rules.addAll(next.rules);
        disabledWorlds.clear(); disabledWorlds.addAll(next.disabledWorlds);
        globalEnabled = next.globalEnabled;
        customTooltipStyles = next.customTooltipStyles;
        formatOnJoin = next.formatOnJoin;
        dressEnchanted = next.dressEnchanted;
        stripRemoved = next.stripRemoved;
        sent = next.sent;
        looks = next.looks;
        return next.skipped;
    }

    private void load() {
        byId.clear();
        byMaterial.clear();
        templates.clear();
        rendered.clear();
        rarities.clear();
        rules.clear();

        globalEnabled = plugin.getConfig().getBoolean("enabled", true);
        customTooltipStyles = plugin.getConfig().getBoolean("tooltip-borders.enabled", false)
                && plugin.getConfig().getBoolean("tooltip-borders.resource-pack-ready", false);
        formatOnJoin = plugin.getConfig().getBoolean("format-on-join", false);
        dressEnchanted = plugin.getConfig().getBoolean("dress-enchanted", false);
        sent = isSent(plugin.getConfig().getString("look"));
        autoLore = List.copyOf(plugin.getConfig().getStringList("auto-lore.lines"));
        defaultCategory = plugin.getConfig().getString("auto-lore.default-category");
        disabledWorlds.clear();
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
        if ("strip".equalsIgnoreCase(plugin.getConfig().getString("removed-items", "keep"))) {
            for (File file : yamlFiles(new File(plugin.getDataFolder(), "items"))) {
                checkComplete(file, "formatted-items");
            }
            checkComplete(new File(plugin.getDataFolder(), "rules.yml"), "rules");
            // an entry lost to a typo is not a removed one: keep its items as they are
            stripRemoved = skipped == 0 && !incomplete;
            if (!stripRemoved) {
                logger.warning("removed-items: strip is off until the entries named above are fixed.");
            }
        }

        if (sent && globalEnabled) {
            looks = buildLooks();
        }

        logger.info("Loaded " + byId.size() + " item(s): " + explicit + " defined, " + expanded
                + " from " + rules.size() + " rule(s), " + rarities.size() + " rarities.");
        if (!unknownRarities.isEmpty()) {
            logger.warning("Unknown rarity " + unknownRarities + ": those items are shown as common. "
                    + "Fix the spelling or define it in rarities.yml.");
        }
    }

    private boolean isSent(String look) {
        if (look != null && !look.equalsIgnoreCase("stored") && !look.equalsIgnoreCase("sent")) {
            logger.warning("look: '" + look + "' in config.yml is neither stored nor sent; using stored.");
        }
        return "sent".equalsIgnoreCase(look);
    }

    private Map<String, Look> buildLooks() {
        Map<String, Look> built = new HashMap<>();
        for (FormattedItemDefinition def : byMaterial.values()) {
            if (!isDressable(def.material())) {
                continue;   // an entry for potions or enchanted books, which are never dressed
            }
            Rendered look = rendered.computeIfAbsent(def, FormattedItemService::render);
            String style = customTooltipStyles && def.tooltipStyle() != null && !def.tooltipStyle().isBlank()
                    ? Key.key(def.tooltipStyle()).asString() : null;
            built.put(def.material().name().toLowerCase(Locale.ROOT),
                    new Look(look.name(), look.lore(), style, def.tags()));
        }
        return Map.copyOf(built);
    }

    // Bukkit's config silently drops an entry without settings and a file under a misspelled heading;
    // the raw YAML still shows them
    private void checkComplete(File file, String heading) {
        if (!file.isFile()) {
            return;
        }
        Object root;
        try {
            root = new org.yaml.snakeyaml.Yaml(new org.yaml.snakeyaml.constructor.SafeConstructor(
                    new org.yaml.snakeyaml.LoaderOptions())).load(java.nio.file.Files.readString(file.toPath()));
        } catch (java.io.IOException | org.yaml.snakeyaml.error.YAMLException ex) {
            incomplete("Cannot check " + file.getName() + ": " + ex.getMessage());
            return;
        }
        if (!(root instanceof Map<?, ?> map) || map.isEmpty()) {
            return;     // nothing but comments
        }
        if (!map.containsKey(heading)) {
            incomplete(file.getName() + " has no '" + heading + ":' heading, so nothing in it is used.");
        } else if (map.get(heading) instanceof Map<?, ?> entries) {
            entries.forEach((id, body) -> {
                if (!(body instanceof Map)) {
                    incomplete("'" + id + "' in " + file.getName() + " has no settings and is ignored. Write '"
                            + id + ": {}' to use the defaults.");
                }
            });
        } else if (map.get(heading) != null) {
            incomplete("'" + heading + "' in " + file.getName() + " is not a list of entries.");
        }
    }

    private void incomplete(String problem) {
        incomplete = true;
        logger.warning(problem);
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
                    incomplete("Rule '" + id + "' in " + source + " lists unknown materials " + rule.unknownMaterials() + ".");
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

    // false if the id was taken or the material can't hold a dressed template
    private boolean register(FormattedItemDefinition def) {
        if (byId.containsKey(def.id())) {
            logger.warning("Duplicate formatted-item id '" + def.id() + "': keeping the first.");
            return false;
        }
        ItemStack template = build(def, 1);
        if (!template.hasItemMeta()) {
            return false;   // technical material that can't hold a name, lore or identity
        }
        byId.put(def.id(), def);
        FormattedItemDefinition prev = byMaterial.putIfAbsent(def.material(), def);
        if (prev != null) {
            logger.warning("Both '" + prev.id() + "' and '" + def.id() + "' format " + def.material()
                    + "; drops of it will use '" + prev.id() + "'.");
        }
        templates.put(def.id(), template);
        Rendered look = rendered.get(def);
        if (look != null && look.name() != null) {
            nameStamps.add(look.englishStamp());
            if (def.translationKey() != null) {
                automaticNames.add(def.vanillaName());
            }
        }
        return true;
    }

    private void validateTag(String tag) {
        if (!tag.matches("[a-z0-9._/-]+")) throw new IllegalArgumentException("Invalid lowercase identity tag: " + tag);
        if (tag.equals(ITEM_ID) || tag.equals(DEF_HASH) || tag.startsWith("_ri_")) {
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
            lore = autoLore(autoLore, category, rarity);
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
            lore.add(MessageManager.fill(line, "category", category, "rarity", rarity.display()));
        }
        return lore;
    }

    private ItemStack build(FormattedItemDefinition def, int amount) {
        return dress(new ItemStack(def.material(), Math.max(1, amount)), def, true);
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

    /** Whether formatting is on in this world (the global toggle and the disabled-worlds list). */
    public boolean worldEnabled(World world) {
        return globalEnabled && (world == null || !disabledWorlds.contains(world.getName().toLowerCase(Locale.ROOT)));
    }

    public boolean formatOnJoin() {
        return formatOnJoin;
    }

    /** Whether our data is stored on {@code stack}. Never true for a vanilla item while the look is only sent. */
    public boolean isFormattedItem(ItemStack stack) {
        return storedId(stack) != null;
    }

    /** The entry an item belongs to. While the look is only sent, a vanilla item answers with its material's. */
    public String getItemId(ItemStack stack) {
        return getTag(stack, ITEM_ID);
    }

    public String getFuelId(ItemStack stack) {
        return getTag(stack, FUEL_ID);
    }

    /** The rarity id a dressed stack carries ({@code rare}), or null for a stack that isn't ours. */
    public String getRarity(ItemStack stack) {
        return getItemId(stack) == null ? null : getTag(stack, RARITY);
    }

    // the id on the item itself, which tells a stack we wrote to from one that is only shown with a look
    private String storedId(ItemStack stack) {
        return readTag(stack, itemIdKey);
    }

    /** Whether names and lore are only shown to players ({@code look: sent}) instead of stored on items. */
    public boolean sendsLook() {
        return sent;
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
                || meta.isHideTooltip() || (meta.hasDisplayName() && !Look.typedByPlayer(meta.displayName()))) {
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
        if (!sent) {
            ItemStack formatted = formatIfSupported(stack);
            return formatted == stack && stack != null ? stack.clone() : formatted;
        }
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
     * Whether {@code stack} is the vanilla item with nothing added but, at most, our dress, whichever
     * version of the definition it carries and also while formatting is off. False for a renamed,
     * enchanted, damaged or filled item, for another plugin's, and for a catalog item of its own that
     * only borrows the material (an entry with {@code material:}).
     */
    public boolean isPlain(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        String id = storedId(stack);
        if (id != null && !id.equals(stack.getType().name().toLowerCase(Locale.ROOT))) {
            FormattedItemDefinition standard = byMaterial.get(stack.getType());
            if (standard == null || !standard.id().equals(id)) {
                return false;
            }
        }
        ItemStack bare = strip(stack);
        return !bare.hasItemMeta() || bare.isSimilar(new ItemStack(bare.getType()));
    }

    /** {@code stack} without our name, lore, border and tags, or {@code stack} itself if it isn't ours. */
    public ItemStack strip(ItemStack stack) {
        return storedId(stack) == null ? stack : undress(stack);
    }

    /** Read any identity tag by name, or null if absent. */
    public String getTag(ItemStack stack, String tag) {
        String stored = readTag(stack, key(tag));
        if (stored != null || !sent || storedId(stack) != null) {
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

    /** Build {@code amount} of the formatted item with this id, or null if there is no such definition. */
    public ItemStack format(String id, int amount) {
        if (id == null) {
            return null;
        }
        ItemStack template = templates.get(id.toLowerCase(Locale.ROOT));
        if (template == null) {
            return null;
        }
        if (sent && !isSpecial(byId.get(id.toLowerCase(Locale.ROOT)))) {
            return new ItemStack(template.getType(), Math.max(1, amount));
        }
        ItemStack copy = template.clone();
        copy.setAmount(Math.max(1, amount));
        return copy;
    }

    /**
     * A formatted copy of {@code stack} if its material is supported and it is a plain vanilla item,
     * otherwise {@code stack} unchanged. Items with a name, lore, enchants or another plugin's data are
     * never touched. Items already ours are refreshed if their definition changed. Amount is preserved.
     *
     * <p>While the look is only sent, this is the other way round: a stack that has it stored comes back as
     * the vanilla item, and a vanilla item comes back unchanged.
     */
    public ItemStack formatIfSupported(ItemStack stack) {
        if (!globalEnabled || stack == null || stack.getType().isAir()) {
            return stack;
        }
        if (sent) {
            return unstore(stack);
        }
        stack = withoutShownLook(stack);
        String ourId = storedId(stack);
        if (ourId != null) {
            return refreshIfStale(stack, ourId);
        }
        FormattedItemDefinition def = byMaterial.get(stack.getType());
        if (def == null) {
            return stack;
        }
        if (looksCustom(stack)) {
            ItemStack healed = withoutOrphanName(stack, def);
            return healed == null ? stack : dress(healed, def, true);
        }
        ItemStack template = stack.hasItemMeta() ? null : templates.get(def.id());
        if (template != null) {
            // a stack with no meta dresses exactly like the template it was built from
            ItemStack copy = template.clone();
            copy.setAmount(stack.getAmount());
            return copy;
        }
        return dress(stack, def, true);
    }

    /** Automatic formatting for integrations with world context. The legacy overload checks the master switch. */
    public ItemStack formatIfSupported(ItemStack stack, World world) {
        return worldEnabled(world) ? formatIfSupported(stack) : stack;
    }

    // The vanilla item behind a stack we once dressed. An entry that borrows a material has nothing to show
    // it by, so it stays stored; a stack whose entry was removed follows removed-items.
    private ItemStack unstore(ItemStack stack) {
        String id = storedId(stack);
        if (id == null) {
            ItemStack seen = withoutShownLook(stack);
            FormattedItemDefinition def = seen == stack ? byMaterial.get(stack.getType()) : null;
            ItemStack healed = def == null ? null : withoutOrphanName(stack, def);
            return healed == null ? seen : healed;
        }
        FormattedItemDefinition def = byId.get(id);
        if (def == null && !stripRemoved) {
            return stack;
        }
        // refreshed first: that recognises the lore of versions which didn't note what they wrote
        ItemStack current = refreshIfStale(stack, id);
        return def != null && isSpecial(def) && def.material() == stack.getType() ? current : strip(current);
    }

    // an entry that drops of its material don't use: super_coal next to coal
    private boolean isSpecial(FormattedItemDefinition def) {
        return byMaterial.get(def.material()) != def;
    }

    // Rewrites only the fields the definition owns, on the existing meta, so anvil enchants and damage
    // survive. Items whose definition was removed are left alone unless removed-items is strip. An item
    // whose material changed under our tag (a smithing upgrade, a dyed shulker box: both copy every
    // component) takes the new material's dress, or loses ours if that material has none, so it isn't
    // named and tagged as the old item.
    private ItemStack refreshIfStale(ItemStack stack, String id) {
        FormattedItemDefinition def = byId.get(id);
        if (def == null && !stripRemoved) {
            return stack;
        }
        if (def == null || def.material() != stack.getType()) {
            FormattedItemDefinition now = byMaterial.get(stack.getType());
            return now != null ? dress(stack, now, false) : undress(stack);
        }
        if (def.hash().equals(readTag(stack, key(DEF_HASH))) && readTag(stack, key(OWNED_TAGS)) != null
                && ITEM_NAME_STORE.equals(readTag(stack, key(STORE_STAMP)))
                && !needsStyleCleanup(stack) && !hidesLodestoneName(stack)) {
            return stack;
        }
        return dress(stack, def, false);
    }

    // returns a clone; only fields owned by the definition are changed
    private ItemStack dress(ItemStack stack, FormattedItemDefinition def, boolean fresh) {
        ItemStack updated = stack.clone();
        ItemMeta meta = updated.getItemMeta();
        if (meta == null) {
            return stack;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        Rendered look = rendered.computeIfAbsent(def, FormattedItemService::render);
        // A bound compass is named "Lodestone Compass" by vanilla; any name of ours would hide that.
        Component name = isLodestoneCompass(meta) ? null : look.name();
        List<Component> lore = look.lore();
        // A field is ours to rewrite only while its stamp matches what we last wrote; unstamped lore is not.
        // Our name goes in item_name, the item's own default name. custom_name means "renamed by a
        // player" to vanilla: a name tag with one names a mob, and placed boats, armor stands, spawn-egg
        // mobs and bucketed fish copy it. Items dressed before 2026.52 have ours there: take it off.
        String nameStamp = pdc.get(key(NAME_STAMP), PersistentDataType.STRING);
        Component customName = meta.displayName();
        if (customName != null && wroteAsCustomName(nameStamp, customName, look)) meta.displayName(null);
        Component itemName = meta.hasItemName() ? meta.itemName() : null;
        if (fresh || itemName == null || fingerprint(itemName).equals(nameStamp)) meta.itemName(name);
        if (fresh || owns(pdc, LORE_STAMP, loreFingerprint(meta.lore()))) meta.lore(lore);
        pdc.set(key(NAME_STAMP), PersistentDataType.STRING, name == null ? NO_NAME : look.nameStamp());
        pdc.set(key(LORE_STAMP), PersistentDataType.STRING, look.loreStamp());
        pdc.set(key(STORE_STAMP), PersistentDataType.STRING, ITEM_NAME_STORE);

        String previous = pdc.get(key(OWNED_TAGS), PersistentDataType.STRING);
        Set<String> oldTags = new HashSet<>();
        if (previous != null) {
            for (String tag : previous.split(",")) if (!tag.isEmpty()) oldTags.add(tag);
        } else if (!fresh) {
            // v0.1 used our namespace for identity tags but did not record the owned keys.
            for (NamespacedKey tag : pdc.getKeys()) {
                if (tag.getNamespace().equals(itemIdKey.getNamespace())
                        && !tag.getKey().startsWith("_ri_") && !tag.getKey().equals(DEF_HASH)) oldTags.add(tag.getKey());
            }
        }
        for (String old : oldTags) {
            if (!def.tags().containsKey(old)) pdc.remove(key(old));
        }
        for (Map.Entry<String, String> tag : def.tags().entrySet()) {
            pdc.set(key(tag.getKey()), PersistentDataType.STRING, tag.getValue());
        }
        pdc.set(key(DEF_HASH), PersistentDataType.STRING, def.hash());
        pdc.set(key(OWNED_TAGS), PersistentDataType.STRING, String.join(",", new java.util.TreeSet<>(def.tags().keySet())));
        NamespacedKey currentStyle = meta.getTooltipStyle();
        String desiredStyle = !customTooltipStyles || def.tooltipStyle() == null || def.tooltipStyle().isBlank()
                ? "" : Key.key(def.tooltipStyle()).asString();
        boolean writeStyle = (fresh && currentStyle == null)
                || owns(pdc, STYLE_STAMP, currentStyle == null ? "" : currentStyle.asString())
                || (!fresh && needsStyleCleanup(meta));
        pdc.set(key(STYLE_STAMP), PersistentDataType.STRING, desiredStyle);
        if (writeStyle) {
            if (!desiredStyle.isEmpty()) {
                meta.setTooltipStyle(NamespacedKey.fromString(desiredStyle));
            } else {
                meta.setTooltipStyle(null);
            }
        }
        updated.setItemMeta(meta);
        return updated;
    }

    /**
     * The anvil result with our name put back, or {@code result} unchanged. Our name is in item_name,
     * which the anvil keeps whatever the rename field says, so only an item dressed before 2026.52 (name
     * in custom_name, which an empty or untouched rename field drops) needs it: it is redressed, which
     * moves our name to item_name. A name the player typed is kept.
     */
    public ItemStack restoreAnvilName(ItemStack result) {
        if (result == null || result.getType().isAir()) {
            return result;
        }
        if (sent) {
            return formatIfSupported(result);
        }
        String id = storedId(result);
        FormattedItemDefinition def = id == null ? null : byId.get(id);
        if (def == null || def.material() != result.getType()
                || ITEM_NAME_STORE.equals(readTag(result, key(STORE_STAMP)))) {
            return result;
        }
        return dress(result, def, false);
    }

    /**
     * Whether {@code name} is the name we last wrote on {@code stack}: a dressed container placed as a
     * block copies it into the block entity, where it would become the GUI title and the broken
     * block's drop would carry it as a plain, undressable custom name.
     */
    public boolean wroteName(ItemStack stack, Component name) {
        if (stack == null || name == null || storedId(stack) == null) {
            return false;
        }
        String stamp = readTag(stack, key(NAME_STAMP));
        return stamp != null && stamp.equals(fingerprint(name));
    }

    // returns a clone without what we own: the name and lore while their stamps still match, our tags
    // and stamps, and the tooltip style we set
    private ItemStack undress(ItemStack stack) {
        ItemStack updated = stack.clone();
        ItemMeta meta = updated.getItemMeta();
        if (meta == null) {
            return stack;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String nameStamp = pdc.get(key(NAME_STAMP), PersistentDataType.STRING);
        Component customName = meta.displayName();
        if (customName != null && wroteAsCustomName(nameStamp, customName, null)) {
            meta.displayName(null);
        }
        if (meta.hasItemName() && fingerprint(meta.itemName()).equals(nameStamp)) {
            meta.itemName(null);
        }
        if (owns(pdc, LORE_STAMP, loreFingerprint(meta.lore()))) {
            meta.lore(null);
        }
        NamespacedKey style = meta.getTooltipStyle();
        if (style != null && owns(pdc, STYLE_STAMP, style.asString())) {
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
    private record Rendered(Component name, List<Component> lore, String nameStamp, String loreStamp,
                            String englishStamp) {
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
        return new Rendered(name, lore, fingerprint(name), loreFingerprint(lore), fingerprint(english));
    }

    // text() always sets italics explicitly off
    private static boolean styledByUs(Component name) {
        return name != null && name.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE;
    }

    // Whether a custom_name is one we wrote: the name we last stamped, the definition's current name,
    // or, on a v0.1 item with no name stamp, any name with italics explicitly off (anvil renames are
    // unstyled). Once a stamp exists a non-matching name is the player's, styled or not.
    private static boolean wroteAsCustomName(String nameStamp, Component customName, Rendered look) {
        String print = fingerprint(customName);
        return print.equals(nameStamp)
                || (look != null && look.name() != null && print.equals(look.englishStamp()))
                || (nameStamp == null && styledByUs(customName));
    }

    // A stack whose only custom data is the name we write, with our identity lost: a placed entity or
    // block entity took the name and gave it back on the drop (boats, minecarts, armor stands, shulker
    // boxes, items dressed before 2026.52). Returns a copy without that name, or null if it isn't one.
    private ItemStack withoutOrphanName(ItemStack stack, FormattedItemDefinition def) {
        ItemMeta meta = stack.getItemMeta();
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

    /** Whether {@code stack} is ours and dressed with {@code def} as it is now, in the current format. */
    public boolean isCurrent(ItemStack stack, FormattedItemDefinition def) {
        return def != null && def.hash().equals(readTag(stack, key(DEF_HASH)))
                && ITEM_NAME_STORE.equals(readTag(stack, key(STORE_STAMP)));
    }

    private boolean owns(PersistentDataContainer pdc, String stamp, String value) {
        return value.equals(pdc.get(key(stamp), PersistentDataType.STRING));
    }

    private static boolean isLodestoneCompass(ItemMeta meta) {
        // isLodestoneTracked stays true after the lodestone is broken; vanilla still names it then.
        return meta instanceof CompassMeta compass && (compass.hasLodestone() || compass.isLodestoneTracked());
    }

    // A compass we named that has since been bound to a lodestone. Cheap checks first so other items
    // skip the meta copy.
    private boolean hidesLodestoneName(ItemStack stack) {
        // By name: the unit tests' Material doubles are copies of the constants, never the constants.
        return stack.getType().name().equals("COMPASS") && !NO_NAME.equals(readTag(stack, key(NAME_STAMP)))
                && isLodestoneCompass(stack.getItemMeta());
    }

    // Hot path. An empty style stamp means we last wrote no style, so any style now is someone else's:
    // answered without copying the meta.
    private boolean needsStyleCleanup(ItemStack stack) {
        if (customTooltipStyles || "".equals(readTag(stack, key(STYLE_STAMP)))) return false;
        return needsStyleCleanup(stack.getItemMeta());
    }

    private boolean needsStyleCleanup(ItemMeta meta) {
        NamespacedKey style = meta.getTooltipStyle();
        if (customTooltipStyles || style == null) return false;
        String previous = meta.getPersistentDataContainer().get(key(STYLE_STAMP), PersistentDataType.STRING);
        if (previous != null) return previous.equals(style.asString());
        // Only the six styles shipped by older RoyalItems defaults are safe to infer ownership of.
        return style.getNamespace().equals("royalitems") && Set.of("common", "uncommon", "rare", "epic", "legendary", "mythic")
                .contains(style.getKey());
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

    /** Dress every supported plain item in a player's inventory; returns how many stacks changed. */
    public int formatInventory(Player player) {
        if (!player.isOnline() || !worldEnabled(player.getWorld())) return 0;
        return rewrite(player.getInventory(), this::formatIfSupported, false)
                + (sent ? convert(player.getEnderChest()) : 0);
    }

    /** Brings every stack in {@code inventory} to the current way of storing; returns how many changed. */
    int convert(org.bukkit.inventory.Inventory inventory) {
        return rewrite(inventory, this::formatIfSupported, false);
    }

    /**
     * Take our dress off everything in a player's inventory, ender chest, cursor and open crafting grid;
     * returns how many stacks had it. With {@code dryRun} nothing is changed. Items inside shulker boxes and bundles are not reached.
     */
    public int stripInventory(Player player, boolean dryRun) {
        int count = rewrite(player.getInventory(), this::strip, dryRun)
                + rewrite(player.getEnderChest(), this::strip, dryRun);
        ItemStack held = player.getItemOnCursor();
        ItemStack bare = strip(held);
        if (bare != held) {
            if (!dryRun) player.setItemOnCursor(bare);
            count++;
        }
        if (player.getOpenInventory().getTopInventory() instanceof org.bukkit.inventory.CraftingInventory grid) {
            ItemStack[] matrix = grid.getMatrix();
            int changed = 0;
            for (int i = 0; i < matrix.length; i++) {
                ItemStack after = strip(matrix[i]);
                if (after != matrix[i]) {
                    matrix[i] = after;
                    changed++;
                }
            }
            if (changed > 0 && !dryRun) grid.setMatrix(matrix);
            count += changed;
        }
        return count;
    }

    // writes back only the slots that changed; returns how many
    private static int rewrite(org.bukkit.inventory.Inventory inventory,
                               java.util.function.UnaryOperator<ItemStack> change, boolean dryRun) {
        ItemStack[] contents = inventory.getContents();
        int changed = 0;
        for (int i = 0; i < contents.length; i++) {
            ItemStack after = change.apply(contents[i]);
            if (after != contents[i]) {
                if (!dryRun) inventory.setItem(i, after);
                changed++;
            }
        }
        return changed;
    }

    /**
     * Refresh the stacks in a player's inventory that are already ours (new definition, new storage
     * format), without dressing plain ones; returns how many changed. Cheap: untouched stacks are read
     * through the PDC view only.
     */
    public int refreshInventory(Player player) {
        if (!player.isOnline() || !worldEnabled(player.getWorld())) return 0;
        return rewrite(player.getInventory(),
                stack -> storedId(stack) == null ? stack : formatIfSupported(stack), false)
                + (sent ? convert(player.getEnderChest()) : 0);
    }

    private boolean looksCustom(ItemStack stack) {
        if (!stack.hasItemMeta()) {
            return false;
        }
        // most custom items carry plugin data; seeing it here saves copying their meta
        if (!stack.getPersistentDataContainer().isEmpty()) {
            return true;
        }
        ItemMeta meta = stack.getItemMeta();
        return meta.hasDisplayName() || meta.hasLore() || (meta.hasEnchants() && !dressEnchanted)
                || meta.hasItemName() || meta.hasCustomModelDataComponent()
                || hasDynamicState(meta);
    }

    // Items whose vanilla name or state is their identity; never dressed, even by a catch-all rule.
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

    /** Why {@link #formatIfSupported} would leave a non-RoyalItems stack alone. */
    public enum SkipReason {
        NO_ITEM, NO_DEFINITION, VANILLA_STATE, CUSTOM_NAME, HAS_LORE, ENCHANTED, CUSTOM_ITEM_NAME, PLUGIN_DATA
    }

    /** Why {@link #formatIfSupported} would leave this non-RoyalItems stack alone, or null if it would dress it. */
    public SkipReason skipReason(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return SkipReason.NO_ITEM;
        }
        if (byMaterial.get(stack.getType()) == null) {
            return SkipReason.NO_DEFINITION;
        }
        if (!stack.hasItemMeta() || withoutOrphanName(stack, byMaterial.get(stack.getType())) != null) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (hasDynamicState(meta)) {
            return SkipReason.VANILLA_STATE;
        }
        if (sent) {
            if (lookFor(stack) != null) return null;
            if (!meta.getPersistentDataContainer().isEmpty()) return SkipReason.PLUGIN_DATA;
            if (meta.hasLore()) return SkipReason.HAS_LORE;
            return meta.hasDisplayName() && !Look.typedByPlayer(meta.displayName())
                    ? SkipReason.CUSTOM_NAME : SkipReason.CUSTOM_ITEM_NAME;
        }
        if (meta.hasDisplayName()) {
            return SkipReason.CUSTOM_NAME;
        }
        if (meta.hasLore()) {
            return SkipReason.HAS_LORE;
        }
        if (meta.hasEnchants() && !dressEnchanted) {
            return SkipReason.ENCHANTED;
        }
        if (meta.hasItemName() || meta.hasCustomModelDataComponent()) {
            return SkipReason.CUSTOM_ITEM_NAME;
        }
        if (!meta.getPersistentDataContainer().isEmpty()) {
            return SkipReason.PLUGIN_DATA;
        }
        return null;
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
     * Whether RoyalItems can dress this material: a real item that can hold a name, lore and identity,
     * and whose vanilla state is not its identity (potions, maps, books, heads, banners, ...).
     */
    public boolean isDressable(Material material) {
        if (material == null || !material.isItem() || material.isAir()) {
            return false;
        }
        ItemMeta meta = new ItemStack(material).getItemMeta();
        return meta != null && !hasDynamicState(meta);
    }
}
