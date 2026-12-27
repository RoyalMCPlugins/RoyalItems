package com.mystipixel.royalitems;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Service-level regressions using isolated Bukkit doubles; not a substitute for Paper gameplay tests. */
class FormattedItemServiceTest {
    @TempDir Path directory;
    private FormattedItemService service;
    private final Map<ItemStack, StackState> states = new IdentityHashMap<>();
    private final Map<Material, Material> materials = new EnumMap<>(Material.class);

    private Material testMaterial(Material value) {
        return materials.computeIfAbsent(value, original -> {
            Material copy = spy(original);
            doReturn(false).when(copy).isAir();
            doReturn(true).when(copy).isItem();
            return copy;
        });
    }

    @BeforeEach void setup() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("RoyalItems");
        when(plugin.namespace()).thenReturn("royalitems");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        config = new YamlConfiguration();
        try (var bundled = getClass().getResourceAsStream("/config.yml")) {
            config.setDefaults(YamlConfiguration.loadConfiguration(
                    new java.io.InputStreamReader(bundled, java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        service = new FormattedItemService(plugin);
    }

    private YamlConfiguration config;

    // what parse() gives an entry without lore: the bundled template must reproduce the old fixed layout
    @Test void autoLoreDefaultsToTheOldLayout() {
        Rarity epic = new Rarity("epic", "&5&lEPIC", "&5", null);
        List<String> template = config.getStringList("auto-lore.lines");
        String category = config.getString("auto-lore.default-category");
        assertEquals(List.of("&8Collection Item", "", "&5&lEPIC"),
                FormattedItemService.autoLore(template, category, epic));
        assertEquals(List.of("&8" + "Ore", "", epic.display()), FormattedItemService.autoLore(template, "Ore", epic));
    }

    @Test void autoLoreFollowsTheConfiguredTemplate() {
        Rarity common = new Rarity("common", "&f&lCOMMON", "&f", null);
        assertEquals(List.of("&f&lCOMMON &7Loot"),
                FormattedItemService.autoLore(List.of("%rarity% &7%category%"), "Loot", common));
    }

    private FormattedItemDefinition define(Material material, String name, List<String> lore, Map<String, String> extras) throws Exception {
        material = testMaterial(material);
        String id = material.name().toLowerCase(Locale.ROOT);
        Map<String, String> tags = new HashMap<>(extras);
        tags.put("item_id", id);
        var definition = new FormattedItemDefinition(id, material, name, lore, tags, null);
        this.<Map<String, FormattedItemDefinition>>field("byId").put(id, definition);
        this.<Map<Material, FormattedItemDefinition>>field("byMaterial").put(material, definition);
        Class<? extends ItemMeta> templateMeta = material.name().endsWith("SHULKER_BOX") ? BlockStateMeta.class
                : material.name().endsWith("SWORD") ? Damageable.class : ItemMeta.class;
        StackState template = new StackState(material, templateMeta);
        template.itemName = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand()
                .deserialize(name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        template.lore = lore.stream().<Component>map(line -> net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
                .legacyAmpersand().deserialize(line).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)).toList();
        tags.forEach((key, value) -> template.tags.put(new NamespacedKey("royalitems", key), value));
        template.tags.put(new NamespacedKey("royalitems", "def_hash"), definition.hash());
        this.<Map<String, ItemStack>>field("templates").put(id, template.stack);
        return definition;
    }

    @SuppressWarnings("unchecked") private <T> T field(String name) throws Exception {
        var field = FormattedItemService.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(service);
    }

    @Test void dressingPreservesContainerStateAndDoesNotMutateInput() throws Exception {
        define(Material.SHULKER_BOX, "Box", List.of("Common"), Map.of());
        StackState original = new StackState(Material.SHULKER_BOX, BlockStateMeta.class);
        ItemStack result = service.formatIfSupported(original.stack);
        assertNotSame(original.stack, result);
        assertSame(original.blockState, ((BlockStateMeta) result.getItemMeta()).getBlockState());
        assertNull(original.name);
        assertTrue(original.tags.isEmpty());
        assertEquals("shulker_box", service.getItemId(result));
    }

    @Test void dressingAndRefreshPreserveDamageAndAmount() throws Exception {
        define(Material.DIAMOND_SWORD, "Sword", List.of("Old"), Map.of());
        StackState original = new StackState(Material.DIAMOND_SWORD, Damageable.class);
        original.damage = 413;
        original.amount = 1;
        ItemStack dressed = service.formatIfSupported(original.stack);
        define(Material.DIAMOND_SWORD, "Sword", List.of("New"), Map.of());
        ItemStack refreshed = service.formatIfSupported(dressed);
        assertEquals(413, ((Damageable) refreshed.getItemMeta()).getDamage());
        assertEquals(1, refreshed.getAmount());
        assertEquals(413, original.damage);
    }

    // a smithing upgrade copies every component onto the new material
    private ItemStack asMaterial(ItemStack stack, Material material) {
        StackState from = states.get(stack);
        StackState moved = new StackState(material, from.metaClass);
        moved.tags.putAll(from.tags);
        moved.name = from.name;
        moved.itemName = from.itemName;
        moved.lore = from.lore;
        moved.damage = from.damage;
        moved.amount = from.amount;
        moved.style = from.style;
        return moved.stack;
    }

    @Test void aSmithingUpgradeTakesTheNewMaterialsDress() throws Exception {
        define(Material.DIAMOND_SWORD, "Diamond Sword", List.of("Rare"), Map.of());
        define(Material.NETHERITE_SWORD, "Netherite Sword", List.of("Legendary"), Map.of());
        ItemStack diamond = service.formatIfSupported(new StackState(Material.DIAMOND_SWORD, Damageable.class).stack);
        states.get(diamond).damage = 40;

        ItemStack upgraded = service.formatIfSupported(asMaterial(diamond, Material.NETHERITE_SWORD));

        assertEquals("netherite_sword", service.getItemId(upgraded));
        assertEquals(Component.text("Netherite Sword").decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false),
                upgraded.getItemMeta().itemName());
        assertNull(upgraded.getItemMeta().displayName());
        assertEquals(40, ((Damageable) upgraded.getItemMeta()).getDamage());
    }

    @Test void aSmithingUpgradeToAnUndressedMaterialLosesOnlyOurDress() throws Exception {
        define(Material.DIAMOND_SWORD, "Diamond Sword", List.of("Rare"), Map.of());
        ItemStack diamond = service.formatIfSupported(new StackState(Material.DIAMOND_SWORD, Damageable.class).stack);
        states.get(diamond).tags.put(new NamespacedKey("other", "mark"), "kept");

        ItemStack upgraded = service.formatIfSupported(asMaterial(diamond, Material.NETHERITE_SWORD));

        assertNull(service.getItemId(upgraded));
        assertNull(upgraded.getItemMeta().displayName());
        assertNull(upgraded.getItemMeta().itemName());
        assertNull(upgraded.getItemMeta().lore());
        assertEquals(Set.of(new NamespacedKey("other", "mark")), states.get(upgraded).tags.keySet());
    }

    @Test void anAnvilLeavesACurrentItemAloneAndMovesALegacyNameToItemName() throws Exception {
        define(Material.DIAMOND_SWORD, "Diamond Sword", List.of("Rare"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.DIAMOND_SWORD, Damageable.class).stack);
        Component ours = dressed.getItemMeta().itemName();
        assertSame(dressed, service.restoreAnvilName(dressed));     // item_name survives any anvil use

        // dressed before 2026.52: our name was custom_name, which an untouched rename field drops
        ItemStack legacy = dressed.clone();
        states.get(legacy).itemName = null;
        states.get(legacy).tags.remove(new NamespacedKey("royalitems", "_ri_store"));
        ItemStack restored = service.restoreAnvilName(legacy);
        assertEquals(ours, restored.getItemMeta().itemName());
        assertNull(restored.getItemMeta().displayName());

        ItemStack renamed = legacy.clone();
        states.get(renamed).name = Component.text("Excalibur");
        assertEquals(Component.text("Excalibur"), service.restoreAnvilName(renamed).getItemMeta().displayName());
    }

    // B1: vanilla only lets a name tag name a mob when it has a custom_name; ours must not be one
    @Test void ourNameIsTheItemNameNeverACustomName() throws Exception {
        define(Material.NAME_TAG, "&fName Tag", List.of("Common"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.NAME_TAG, ItemMeta.class).stack);
        assertNull(dressed.getItemMeta().displayName());
        assertEquals(Component.text("Name Tag").color(net.kyori.adventure.text.format.NamedTextColor.WHITE)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false), dressed.getItemMeta().itemName());
        assertSame(dressed, service.formatIfSupported(dressed));
    }

    private ItemStack legacyDressed(Material material, Class<? extends ItemMeta> metaClass) {
        ItemStack current = service.formatIfSupported(new StackState(material, metaClass).stack);
        StackState legacy = states.get(current.clone());
        legacy.name = legacy.itemName;
        legacy.itemName = null;
        legacy.tags.remove(new NamespacedKey("royalitems", "_ri_store"));
        return legacy.stack;
    }

    @Test void itemsDressedBefore2026_52MoveTheirNameToItemName() throws Exception {
        define(Material.NAME_TAG, "&fName Tag", List.of("Common"), Map.of());
        ItemStack legacy = legacyDressed(Material.NAME_TAG, ItemMeta.class);
        Component ours = legacy.getItemMeta().displayName();
        ItemStack migrated = service.formatIfSupported(legacy);
        assertNull(migrated.getItemMeta().displayName());
        assertEquals(ours, migrated.getItemMeta().itemName());
        assertEquals("item_name", service.getTag(migrated, "_ri_store"));
        assertSame(migrated, service.formatIfSupported(migrated));
        assertTrue(service.isCurrent(migrated, service.byId("name_tag")));
        assertFalse(service.isCurrent(legacy, service.byId("name_tag")));
    }

    @Test void aPlayerRenameOnALegacyItemSurvivesTheMove() throws Exception {
        define(Material.DIAMOND_SWORD, "&bDiamond Sword", List.of("Rare"), Map.of());
        ItemStack legacy = legacyDressed(Material.DIAMOND_SWORD, Damageable.class);
        states.get(legacy).name = Component.text("Excalibur");
        ItemStack migrated = service.formatIfSupported(legacy);
        assertEquals(Component.text("Excalibur"), migrated.getItemMeta().displayName());
        assertNotNull(migrated.getItemMeta().itemName());
    }

    // B4: a styled, non-italic rename from another plugin is the player's once a name stamp exists
    @Test void aStyledPlayerRenameSurvivesADefinitionChange() throws Exception {
        define(Material.DIAMOND_SWORD, "&bDiamond Sword", List.of("Rare"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.DIAMOND_SWORD, Damageable.class).stack);
        Component styled = Component.text("Frostbite").color(net.kyori.adventure.text.format.NamedTextColor.AQUA)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        states.get(dressed).name = styled;
        define(Material.DIAMOND_SWORD, "&6Diamond Sword", List.of("Epic"), Map.of());
        assertEquals(styled, service.formatIfSupported(dressed).getItemMeta().displayName());
    }

    // B3/B10: a boat, armor stand or shulker box placed before 2026.52 drops with only our old name
    @Test void aDropCarryingOnlyOurNameIsDressedAgain() throws Exception {
        define(Material.ARMOR_STAND, "&fArmor Stand", List.of("Common"), Map.of());
        Component ours = service.formatIfSupported(new StackState(Material.ARMOR_STAND, ItemMeta.class).stack)
                .getItemMeta().itemName();
        StackState drop = new StackState(Material.ARMOR_STAND, ItemMeta.class);
        drop.name = ours;
        assertNull(service.skipReason(drop.stack));
        ItemStack healed = service.formatIfSupported(drop.stack);
        assertEquals("armor_stand", service.getItemId(healed));
        assertNull(healed.getItemMeta().displayName());
        assertEquals(ours, healed.getItemMeta().itemName());
        assertEquals(ours, drop.name);                                 // input untouched

        StackState renamed = new StackState(Material.ARMOR_STAND, ItemMeta.class);
        renamed.name = Component.text("Armor Stand");                 // an anvil rename: plain text
        assertSame(renamed.stack, service.formatIfSupported(renamed.stack));
        assertEquals(FormattedItemService.SkipReason.CUSTOM_NAME, service.skipReason(renamed.stack));
    }

    @Test void undressRemovesOurItemNameButKeepsARename() throws Exception {
        define(Material.DIAMOND_SWORD, "Diamond Sword", List.of("Rare"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.DIAMOND_SWORD, Damageable.class).stack);
        states.get(dressed).name = Component.text("Excalibur");
        ItemStack upgraded = service.formatIfSupported(asMaterial(dressed, Material.NETHERITE_SWORD));
        assertNull(upgraded.getItemMeta().itemName());
        assertEquals(Component.text("Excalibur"), upgraded.getItemMeta().displayName());
    }

    @Test void playerNameAndForeignLoreSurviveRepeatedRefreshes() throws Exception {
        define(Material.DIAMOND_SWORD, "Sword", List.of("Old"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.DIAMOND_SWORD, Damageable.class).stack);
        StackState owned = states.get(dressed);
        owned.name = Component.text("Excalibur");
        owned.lore = List.of(Component.text("Quest reward"));
        define(Material.DIAMOND_SWORD, "New sword", List.of("New"), Map.of());
        ItemStack refreshed = service.formatIfSupported(dressed);
        define(Material.DIAMOND_SWORD, "Another name", List.of("Again"), Map.of());
        ItemStack again = service.formatIfSupported(refreshed);
        assertEquals(Component.text("Excalibur"), again.getItemMeta().displayName());
        assertEquals(List.of(Component.text("Quest reward")), again.getItemMeta().lore());
    }

    @Test void unchangedOwnedPresentationRefreshesAndRemovedTagsDisappear() throws Exception {
        define(Material.COAL, "Coal", List.of("Old"), Map.of("fuel_id", "coal", "bonus", "5"));
        ItemStack dressed = service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack);
        states.get(dressed).tags.put(new NamespacedKey("quests", "progress"), "42");
        define(Material.COAL, "New coal", List.of("New"), Map.of());
        ItemStack refreshed = service.formatIfSupported(dressed);
        assertNull(service.getFuelId(refreshed));
        assertNull(service.getTag(refreshed, "bonus"));
        assertEquals("42", states.get(refreshed).tags.get(new NamespacedKey("quests", "progress")));
        assertNotEquals(dressed.getItemMeta().itemName(), refreshed.getItemMeta().itemName());
        assertNotEquals(dressed.getItemMeta().lore(), refreshed.getItemMeta().lore());
        assertSame(refreshed, service.formatIfSupported(refreshed));
        assertEquals("coal", service.getFuelId(dressed));
    }

    @Test void legacyMigrationPreservesUnknownPresentationAndRemovesOldFuel() throws Exception {
        var def = define(Material.COAL, "Coal", List.of("New"), Map.of());
        StackState old = new StackState(Material.COAL, ItemMeta.class);
        old.name = Component.text("Player's coal");
        old.tags.put(new NamespacedKey("royalitems", "item_id"), "coal");
        old.tags.put(new NamespacedKey("royalitems", "fuel_id"), "coal");
        old.tags.put(new NamespacedKey("royalitems", "def_hash"), def.hash());
        ItemStack migrated = service.formatIfSupported(old.stack);
        assertEquals(old.name, migrated.getItemMeta().displayName());
        assertNull(service.getFuelId(migrated));
        assertSame(migrated, service.formatIfSupported(migrated));
    }

    @Test void legacyNameWeWroteIsAdoptedButLegacyLoreIsNot() throws Exception {
        var def = define(Material.COAL, "&fNew coal", List.of("New"), Map.of());
        StackState old = new StackState(Material.COAL, ItemMeta.class);
        old.name = Component.text("Coal").decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        old.lore = List.of(Component.text("Old").decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        old.tags.put(new NamespacedKey("royalitems", "item_id"), "coal");
        old.tags.put(new NamespacedKey("royalitems", "def_hash"), "v0.1-hash");
        ItemStack migrated = service.formatIfSupported(old.stack);
        assertNotEquals(old.name, migrated.getItemMeta().displayName());
        assertEquals(old.lore, migrated.getItemMeta().lore());
        assertEquals(def.hash(), service.getTag(migrated, "def_hash"));
    }

    @Test void anvilRenameOfADressedItemSurvivesRefresh() throws Exception {
        define(Material.COAL, "Coal", List.of("Old"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack);
        states.get(dressed).name = Component.text("Lucky coal");   // anvil: plain literal, no styling
        define(Material.COAL, "New coal", List.of("New"), Map.of());
        assertEquals(Component.text("Lucky coal"), service.formatIfSupported(dressed).getItemMeta().displayName());
    }

    @Test void foreignItemIsUntouched() throws Exception {
        define(Material.COAL, "Coal", List.of(), Map.of());
        StackState custom = new StackState(Material.COAL, ItemMeta.class);
        custom.tags.put(new NamespacedKey("ecoitems", "id"), "special_coal");
        assertSame(custom.stack, service.formatIfSupported(custom.stack));
    }

    @Test void disabledWorldAndMasterSwitchBlockAutomaticFormatting() throws Exception {
        define(Material.COAL, "Coal", List.of(), Map.of());
        StackState plain = new StackState(Material.COAL, ItemMeta.class);
        World world = mock(World.class);
        when(world.getName()).thenReturn("LOBBY");
        this.<Set<String>>field("disabledWorlds").add("lobby");
        assertSame(plain.stack, service.formatIfSupported(plain.stack, world));
        var enabled = FormattedItemService.class.getDeclaredField("globalEnabled");
        enabled.setAccessible(true);
        enabled.set(service, false);
        assertSame(plain.stack, service.formatIfSupported(plain.stack));
        assertSame(plain.stack, service.formatIfSupported(plain.stack, null));
    }

    @Test void malformedReloadRetainsPublishedDefinitions() throws Exception {
        var original = define(Material.COAL, "Coal", List.of(), Map.of());
        Files.createDirectories(directory.resolve("items"));
        Files.writeString(directory.resolve("items/broken.yml"), "formatted-items: [broken");
        assertThrows(IllegalArgumentException.class, service::reload);
        assertSame(original, service.byId("coal"));
        assertSame(original, service.byMaterial(Material.COAL));
    }

    @Test void startupLoadSkipsBrokenPiecesThatReloadRejects() throws Exception {
        Files.createDirectories(directory.resolve("items"));
        Files.writeString(directory.resolve("items/broken.yml"), "formatted-items: [broken");
        Files.writeString(directory.resolve("items/stale.yml"),
                "formatted-items:\n  grass:\n    material: NOT_A_REAL_ITEM\n");
        Files.writeString(directory.resolve("rules.yml"),
                "rules:\n  bad:\n    match: ['*']\n    tags:\n      Bad Tag: x\n");
        assertEquals(3, service.reloadSkippingInvalid());
        assertTrue(service.all().isEmpty());
        assertThrows(IllegalArgumentException.class, service::reload);
    }

    @Test void definitionsCannotBeChangedThroughApiCollections() throws Exception {
        var def = define(Material.COAL, "Coal", List.of("Common"), Map.of());
        assertThrows(UnsupportedOperationException.class, () -> service.all().clear());
        assertThrows(UnsupportedOperationException.class, () -> def.tags().put("fuel_id", "other"));
        assertThrows(UnsupportedOperationException.class, () -> def.lore().clear());
    }

    @Test void externalTooltipStyleSurvivesDressingAndRefresh() throws Exception {
        define(Material.COAL, "Coal", List.of("Old"), Map.of());
        StackState plain = new StackState(Material.COAL, ItemMeta.class);
        plain.style = new NamespacedKey("another", "custom");
        ItemStack dressed = service.formatIfSupported(plain.stack);
        define(Material.COAL, "Coal", List.of("New"), Map.of());
        assertEquals(plain.style, service.formatIfSupported(dressed).getItemMeta().getTooltipStyle());
    }

    @Test void legacyBrokenRoyalStyleIsRemovedButLoreSurvives() throws Exception {
        define(Material.COAL, "Coal", List.of("Common"), Map.of());
        StackState old = new StackState(Material.COAL, ItemMeta.class);
        old.tags.put(new NamespacedKey("royalitems", "item_id"), "coal");
        old.style = new NamespacedKey("royalitems", "common");
        old.lore = List.of(Component.text("COMMON"));
        ItemStack healed = service.formatIfSupported(old.stack);
        assertNull(healed.getItemMeta().getTooltipStyle());
        assertEquals(old.lore, healed.getItemMeta().lore());
        assertEquals("coal", service.getItemId(healed));
    }

    @Test void stampedStyleIsCleanedEvenWhenDefinitionHashMatches() throws Exception {
        define(Material.COAL, "Coal", List.of("Common"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack);
        StackState state = states.get(dressed);
        state.style = new NamespacedKey("royalitems", "rare");
        state.tags.put(new NamespacedKey("royalitems", "_ri_style"), "royalitems:rare");
        ItemStack healed = service.formatIfSupported(dressed);
        assertNull(healed.getItemMeta().getTooltipStyle());
        assertSame(healed, service.formatIfSupported(healed));
    }

    @Test void upToDateItemIsCheckedWithoutCopyingItsMeta() throws Exception {
        define(Material.COAL, "Coal", List.of("Common"), Map.of("fuel_id", "coal"));
        ItemStack dressed = service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack);
        states.get(dressed).style = new NamespacedKey("ecoitems", "custom");   // someone else's, added later
        clearInvocations(dressed);
        assertSame(dressed, service.formatIfSupported(dressed));
        assertEquals("coal", service.getFuelId(dressed));
        verify(dressed, never()).getItemMeta();
    }

    @Test void stackWithoutMetaIsACopyOfTheTemplateWithItsAmount() throws Exception {
        define(Material.COAL, "Coal", List.of("Common"), Map.of("fuel_id", "coal"));
        ItemStack plain = mock(ItemStack.class);
        when(plain.getType()).thenReturn(testMaterial(Material.COAL));
        when(plain.getAmount()).thenReturn(7);
        ItemStack dressed = service.formatIfSupported(plain);
        assertNotSame(plain, dressed);
        assertEquals(7, dressed.getAmount());
        assertEquals("coal", service.getItemId(dressed));
        assertEquals("coal", service.getFuelId(dressed));
        verify(plain, never()).getItemMeta();
        verify(plain, never()).clone();
    }

    @Test void boundCompassKeepsVanillaNameButGetsLoreAndIdentity() throws Exception {
        define(Material.COMPASS, "&aCompass", List.of("Tool"), Map.of());
        StackState bound = new StackState(Material.COMPASS, org.bukkit.inventory.meta.CompassMeta.class);
        bound.lodestone = true;
        ItemStack dressed = service.formatIfSupported(bound.stack);
        assertNull(dressed.getItemMeta().displayName());
        assertNull(dressed.getItemMeta().itemName());
        assertEquals(1, dressed.getItemMeta().lore().size());
        assertEquals("compass", service.getItemId(dressed));
        assertSame(dressed, service.formatIfSupported(dressed));
    }

    @Test void compassBoundAfterDressingDropsOurName() throws Exception {
        define(Material.COMPASS, "&aCompass", List.of("Tool"), Map.of());
        ItemStack dressed = service.formatIfSupported(
                new StackState(Material.COMPASS, org.bukkit.inventory.meta.CompassMeta.class).stack);
        assertNotNull(dressed.getItemMeta().itemName());
        states.get(dressed).lodestone = true;                    // player uses it on a lodestone
        ItemStack refreshed = service.formatIfSupported(dressed);
        assertNull(refreshed.getItemMeta().itemName());
        assertNull(refreshed.getItemMeta().displayName());
        assertEquals(1, refreshed.getItemMeta().lore().size());
        assertSame(refreshed, service.formatIfSupported(refreshed));
    }

    @Test void playerNamedCompassKeepsItsNameWhenBound() throws Exception {
        define(Material.COMPASS, "&aCompass", List.of("Tool"), Map.of());
        ItemStack dressed = service.formatIfSupported(
                new StackState(Material.COMPASS, org.bukkit.inventory.meta.CompassMeta.class).stack);
        states.get(dressed).name = Component.text("Home");
        states.get(dressed).lodestone = true;
        assertEquals(Component.text("Home"), service.formatIfSupported(dressed).getItemMeta().displayName());
    }

    @Test void legacyForeignStyleIsNotRemoved() throws Exception {
        define(Material.COAL, "Coal", List.of(), Map.of());
        StackState old = new StackState(Material.COAL, ItemMeta.class);
        old.tags.put(new NamespacedKey("royalitems", "item_id"), "coal");
        old.style = new NamespacedKey("ecoitems", "custom");
        assertEquals(old.style, service.formatIfSupported(old.stack).getItemMeta().getTooltipStyle());
    }

    @Test void configuredStylesRequireExplicitOptIn() throws Exception {
        var original = define(Material.COAL, "Coal", List.of("Common"), Map.of());
        var styled = new FormattedItemDefinition(original.id(), original.material(), original.displayName(),
                original.lore(), original.tags(), "royalitems:common");
        this.<Map<String, FormattedItemDefinition>>field("byId").put("coal", styled);
        this.<Map<Material, FormattedItemDefinition>>field("byMaterial").put(styled.material(), styled);
        assertNull(service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack).getItemMeta().getTooltipStyle());
        var setting = FormattedItemService.class.getDeclaredField("customTooltipStyles");
        setting.setAccessible(true);
        setting.set(service, true);
        assertEquals(new NamespacedKey("royalitems", "common"),
                service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack).getItemMeta().getTooltipStyle());
    }

    private FormattedItemDefinition translated(Material material, String english, String key) throws Exception {
        var plain = define(material, "&9" + english, List.of("Rare"), Map.of("rarity", "rare"));
        var def = new FormattedItemDefinition(plain.id(), plain.material(), plain.displayName(), plain.lore(),
                plain.tags(), null, english, key);
        this.<Map<String, FormattedItemDefinition>>field("byId").put(def.id(), def);
        this.<Map<Material, FormattedItemDefinition>>field("byMaterial").put(def.material(), def);
        return def;
    }

    @Test void anAutomaticNameIsTheClientsOwnInTheRarityColour() throws Exception {
        translated(Material.TNT, "Tnt", "block.minecraft.tnt");
        Component name = service.formatIfSupported(new StackState(Material.TNT, ItemMeta.class).stack).getItemMeta().itemName();
        String json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(name);
        assertTrue(json.contains("\"translate\":\"block.minecraft.tnt\""), json);
        assertTrue(json.contains("\"fallback\":\"Tnt\""), json);
        assertTrue(json.contains("blue"), json);
    }

    // versions before 2026.52 wrote the English text, and that is what is left on a drop or an entity
    @Test void aDropWithTheOldEnglishNameIsRecognisedAfterNamesBecameTranslated() throws Exception {
        translated(Material.ARMOR_STAND, "Armor Stand", "item.minecraft.armor_stand");
        StackState drop = new StackState(Material.ARMOR_STAND, ItemMeta.class);
        drop.name = Component.text("Armor Stand", net.kyori.adventure.text.format.NamedTextColor.BLUE)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        ItemStack healed = service.formatIfSupported(drop.stack);
        assertEquals("armor_stand", service.getItemId(healed));
        assertNull(healed.getItemMeta().displayName());
    }

    @Test void theRarityIsReadableFromTheItem() throws Exception {
        define(Material.DIAMOND_SWORD, "Diamond Sword", List.of("Rare"), Map.of("rarity", "rare"));
        StackState plain = new StackState(Material.DIAMOND_SWORD, Damageable.class);
        assertNull(service.getRarity(plain.stack));
        assertEquals("rare", service.getRarity(service.formatIfSupported(plain.stack)));
    }

    @Test void strippingLeavesOnlyWhatIsNotOurs() throws Exception {
        define(Material.DIAMOND_SWORD, "Diamond Sword", List.of("Rare"), Map.of("rarity", "rare"));
        ItemStack dressed = service.formatIfSupported(new StackState(Material.DIAMOND_SWORD, Damageable.class).stack);
        states.get(dressed).name = Component.text("Excalibur");
        ItemStack bare = service.strip(dressed);
        assertEquals(Component.text("Excalibur"), bare.getItemMeta().displayName());
        assertNull(bare.getItemMeta().itemName());
        assertNull(bare.getItemMeta().lore());
        assertTrue(states.get(bare).tags.isEmpty());
        assertSame(bare, service.strip(bare));
    }

    // the rarity an item had when it was dressed may differ from the one it has now
    @Test void anOldNameInAnotherRaritysColourIsRecognised() throws Exception {
        translated(Material.ARMOR_STAND, "Armor Stand", "item.minecraft.armor_stand");
        StackState drop = new StackState(Material.ARMOR_STAND, ItemMeta.class);
        drop.name = Component.text("Armor Stand", net.kyori.adventure.text.format.NamedTextColor.WHITE)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        assertEquals("armor_stand", service.getItemId(service.formatIfSupported(drop.stack)));
        StackState renamed = new StackState(Material.ARMOR_STAND, ItemMeta.class);
        renamed.name = Component.text("Armor Stand");
        assertSame(renamed.stack, service.formatIfSupported(renamed.stack));
    }

    @Test void aCatalogItemThatBorrowsAMaterialIsNotPlain() throws Exception {
        define(Material.COAL, "Coal", List.of("Common"), Map.of());
        StackState special = new StackState(Material.COAL, ItemMeta.class);
        special.tags.put(new NamespacedKey("royalitems", "item_id"), "super_coal");
        assertFalse(service.isPlain(special.stack));
    }

    @Test void removedItemsAreNotStrippedWhileAnEntryIsUnreadable() throws Exception {
        config.set("removed-items", "strip");
        Path items = Files.createDirectory(directory.resolve("items"));
        service.reload();
        assertTrue(this.<Boolean>field("stripRemoved"));
        for (String broken : List.of("formatted-items:\n  coal:\n", "formatted-items:\n  coal: rare\n",
                "formated-items:\n  coal: {rarity: rare}\n")) {
            Files.writeString(items.resolve("a.yml"), broken);
            service.reload();
            assertFalse(this.<Boolean>field("stripRemoved"), broken);
        }
        Files.writeString(items.resolve("a.yml"), "# nothing here\n");
        service.reload();
        assertTrue(this.<Boolean>field("stripRemoved"));
    }

    @Test void itemsWithARemovedDefinitionAreKeptUnlessConfigured() throws Exception {
        define(Material.COAL, "Coal", List.of("Common"), Map.of());
        ItemStack dressed = service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack);
        field("byId", Map.class).clear();
        field("byMaterial", Map.class).clear();
        assertSame(dressed, service.formatIfSupported(dressed));
        flag("stripRemoved");
        assertNull(service.getItemId(service.formatIfSupported(dressed)));
    }

    @Test void enchantedVanillaItemsAreDressedOnlyWhenConfigured() throws Exception {
        define(Material.DIAMOND_SWORD, "Diamond Sword", List.of("Rare"), Map.of());
        StackState sword = new StackState(Material.DIAMOND_SWORD, Damageable.class);
        when(sword.meta.hasEnchants()).thenReturn(true);
        assertSame(sword.stack, service.formatIfSupported(sword.stack));
        assertEquals(FormattedItemService.SkipReason.ENCHANTED, service.skipReason(sword.stack));
        flag("dressEnchanted");
        assertNull(service.skipReason(sword.stack));
        assertEquals("diamond_sword", service.getItemId(service.formatIfSupported(sword.stack)));
    }

    @Test void shieldsAreDressedButBannersAreNot() throws Exception {
        define(Material.SHIELD, "Shield", List.of("Uncommon"), Map.of());
        define(Material.WHITE_BANNER, "Banner", List.of("Common"), Map.of());
        assertEquals("shield", service.getItemId(service.formatIfSupported(
                new StackState(Material.SHIELD, org.bukkit.inventory.meta.ShieldMeta.class).stack)));
        StackState banner = new StackState(Material.WHITE_BANNER, org.bukkit.inventory.meta.BannerMeta.class);
        assertSame(banner.stack, service.formatIfSupported(banner.stack));
    }

    // look: sent with coal as a standard entry and super_coal borrowing its material
    private void sendLook() throws Exception {
        flag("sent");
        Material coal = testMaterial(Material.COAL);
        var name = Component.text("Coal", net.kyori.adventure.text.format.NamedTextColor.WHITE);
        var looks = FormattedItemService.class.getDeclaredField("looks");
        looks.setAccessible(true);
        looks.set(service, Map.of("coal", new Look(name, List.of(Component.text("COMMON")), null,
                Map.of("item_id", "coal", "fuel_id", "coal", "rarity", "common"))));
        this.<Map<String, FormattedItemDefinition>>field("byId").put("super_coal",
                new FormattedItemDefinition("super_coal", coal, "Super Coal", List.of(), Map.of("item_id", "super_coal"), null));
    }

    @Test void aSentLookIsShownButNotStored() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of("fuel_id", "coal"));
        sendLook();
        StackState coal = new StackState(Material.COAL, ItemMeta.class);
        assertSame(coal.stack, service.formatIfSupported(coal.stack));
        assertFalse(service.isFormattedItem(coal.stack));
        assertEquals("coal", service.getItemId(coal.stack));
        assertEquals("coal", service.getFuelId(coal.stack));
        assertEquals("common", service.getRarity(coal.stack));
        assertSame(coal.stack, service.strip(coal.stack));
        ItemStack shown = service.shown(coal.stack);
        assertEquals(1, shown.getItemMeta().lore().size());
        assertNull(coal.lore);
        StackState custom = new StackState(Material.COAL, ItemMeta.class);
        custom.lore = List.of(Component.text("Theirs"));
        assertNotSame(custom.stack, service.shown(custom.stack));   // a menu adds its lines to it
        assertNull(service.shown(null));
    }

    @Test void aStackFromTheFirstVersionLosesItsLoreToo() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of("fuel_id", "coal"));
        ItemStack old = service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack);
        states.get(old).tags.keySet().removeIf(tag -> tag.getKey().startsWith("_ri_"));     // no stamps then
        sendLook();
        ItemStack bare = service.formatIfSupported(old);
        assertTrue(states.get(bare).tags.isEmpty());
        assertNull(states.get(bare).lore);
    }

    @Test void aStoredStackTurnsVanillaOnceTheLookIsSentAndBackAgain() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of("fuel_id", "coal"));
        ItemStack dressed = service.formatIfSupported(new StackState(Material.COAL, ItemMeta.class).stack);
        states.get(dressed).name = Component.text("Lucky");
        sendLook();
        ItemStack bare = service.formatIfSupported(dressed);
        assertTrue(states.get(bare).tags.isEmpty());
        assertNull(states.get(bare).lore);
        assertNull(states.get(bare).itemName);
        assertEquals(Component.text("Lucky"), states.get(bare).name);
        assertSame(bare, service.formatIfSupported(bare));
        states.get(bare).name = null;
        var sent = FormattedItemService.class.getDeclaredField("sent");
        sent.setAccessible(true);
        sent.set(service, false);
        assertTrue(service.isFormattedItem(service.formatIfSupported(bare)));
    }

    @Test void anEntryThatBorrowsAMaterialStaysStored() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of());
        sendLook();
        StackState special = new StackState(Material.COAL, ItemMeta.class);
        special.tags.put(new NamespacedKey("royalitems", "item_id"), "super_coal");
        assertEquals("super_coal", service.getItemId(service.formatIfSupported(special.stack)));
        assertNull(service.lookFor(special.stack));
    }

    @Test void onlyVanillaItemsGetALook() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of());
        sendLook();
        StackState item = new StackState(Material.COAL, ItemMeta.class);
        assertNotNull(service.lookFor(item.stack));
        item.name = Component.text("Lucky");                                    // an anvil
        assertNotNull(service.lookFor(item.stack));
        for (Component button : List.of(Component.empty(), Component.text(" "),
                Component.text("Next page", net.kyori.adventure.text.format.NamedTextColor.GREEN))) {
            item.name = button;
            assertNull(service.lookFor(item.stack), button.toString());
        }
        item.name = null;
        item.lore = List.of(Component.text("Price"));
        assertNull(service.lookFor(item.stack));
        item.lore = null;
        item.tags.put(new NamespacedKey("other", "id"), "x");
        assertNull(service.lookFor(item.stack));
        item.tags.clear();
        when(item.meta.isHideTooltip()).thenReturn(true);
        assertNull(service.lookFor(item.stack));
    }

    @Test void aLookSavedByACreativeClientIsTakenOffAgain() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of());
        for (boolean sent : new boolean[]{true, false}) {
            if (sent) sendLook();
            StackState saved = new StackState(Material.COAL, ItemMeta.class);
            saved.tags.put(new NamespacedKey("royalitems", Look.SHOWN_TAG), "1");
            saved.itemName = Component.text("Coal");
            saved.lore = List.of(Component.text("COMMON"));
            saved.name = Component.text("Lucky");
            ItemStack bare = service.withoutShownLook(saved.stack);
            assertTrue(states.get(bare).tags.isEmpty());
            assertNull(states.get(bare).lore);
            assertNull(states.get(bare).itemName);
            assertEquals(Component.text("Lucky"), states.get(bare).name);
        }
    }

    private <T> T field(String name, Class<T> type) throws Exception {
        return type.cast(this.<Object>field(name));
    }

    private void flag(String name) throws Exception {
        var field = FormattedItemService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, true);
    }

    private final class StackState {
        final Material material;
        final Class<? extends ItemMeta> metaClass;
        final ItemStack stack = mock(ItemStack.class);
        final ItemMeta meta;
        final PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        final Map<NamespacedKey, String> tags = new HashMap<>();
        org.bukkit.block.BlockState blockState = mock(org.bukkit.block.BlockState.class);
        Component name;
        Component itemName;
        List<Component> lore;
        NamespacedKey style;
        int damage;
        boolean lodestone;
        int amount = 32;

        StackState(Material material, Class<? extends ItemMeta> metaClass) {
            this.material = testMaterial(material);
            this.metaClass = metaClass;
            meta = mock(metaClass);
            states.put(stack, this);
            when(stack.getType()).thenReturn(this.material);
            when(stack.getAmount()).thenAnswer(i -> amount);
            doAnswer(i -> { amount = i.getArgument(0); return null; }).when(stack).setAmount(anyInt());
            when(stack.hasItemMeta()).thenReturn(true);
            when(stack.getItemMeta()).thenReturn(meta);
            when(stack.getPersistentDataContainer()).thenReturn(pdc);
            when(stack.clone()).thenAnswer(i -> copy().stack);
            when(meta.getTooltipStyle()).thenAnswer(i -> style);
            doAnswer(i -> { style = i.getArgument(0); return null; }).when(meta).setTooltipStyle(nullable(NamespacedKey.class));
            when(meta.getPersistentDataContainer()).thenReturn(pdc);
            when(meta.displayName()).thenAnswer(i -> name);
            doAnswer(i -> { name = i.getArgument(0); return null; }).when(meta).displayName(nullable(Component.class));
            when(meta.hasDisplayName()).thenAnswer(i -> name != null);
            when(meta.itemName()).thenAnswer(i -> itemName);
            doAnswer(i -> { itemName = i.getArgument(0); return null; }).when(meta).itemName(nullable(Component.class));
            when(meta.hasItemName()).thenAnswer(i -> itemName != null);
            when(meta.lore()).thenAnswer(i -> lore);
            doAnswer(i -> { lore = i.getArgument(0); return null; }).when(meta).lore(nullable(List.class));
            when(meta.hasLore()).thenAnswer(i -> lore != null && !lore.isEmpty());
            when(pdc.isEmpty()).thenAnswer(i -> tags.isEmpty());
            when(pdc.getKeys()).thenAnswer(i -> Set.copyOf(tags.keySet()));
            when(pdc.get(any(NamespacedKey.class), eq(PersistentDataType.STRING))).thenAnswer(i -> tags.get(i.getArgument(0)));
            doAnswer(i -> { tags.put(i.getArgument(0), i.getArgument(2)); return null; }).when(pdc).set(any(NamespacedKey.class), eq(PersistentDataType.STRING), anyString());
            doAnswer(i -> { tags.remove(i.getArgument(0)); return null; }).when(pdc).remove(any(NamespacedKey.class));
            if (meta instanceof BlockStateMeta block) when(block.getBlockState()).thenAnswer(i -> blockState);
            if (meta instanceof Damageable tool) when(tool.getDamage()).thenAnswer(i -> damage);
            if (meta instanceof org.bukkit.inventory.meta.CompassMeta compass) {
                when(compass.hasLodestone()).thenAnswer(i -> lodestone);
                when(compass.isLodestoneTracked()).thenAnswer(i -> lodestone);
            }
        }

        StackState copy() {
            StackState copy = new StackState(material, metaClass);
            copy.tags.putAll(tags);
            copy.name = name;
            copy.itemName = itemName;
            copy.lore = lore == null ? null : List.copyOf(lore);
            copy.damage = damage;
            copy.lodestone = lodestone;
            copy.amount = amount;
            copy.style = style;
            copy.blockState = blockState;
            return copy;
        }
    }
}
