package com.mystipixel.royalitems;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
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

    @Test void autoLoreIsTheCategoryAndTheRarity() {
        Rarity epic = new Rarity("epic", "&5&lEPIC", "&5", null);
        List<String> template = config.getStringList("auto-lore.lines");
        String category = config.getString("auto-lore.default-category");
        assertEquals(List.of("&8Collection Item", "", "&5&lEPIC"),
                FormattedItemService.autoLore(template, category, epic));
        assertEquals(List.of("&8" + "Ore", "", epic.display()), FormattedItemService.autoLore(template, "Ore", epic));
        assertEquals(List.of("&5&lEPIC SWORD"),
                FormattedItemService.autoLore(config.getStringList("auto-lore.gear-lines"), "Sword", epic));
        assertTrue(config.getStringList("auto-lore.gear-categories").contains("Sword"));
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
        this.<Map<String, FormattedItemDefinition>>field("byId").remove(id);
        this.<Map<Material, FormattedItemDefinition>>field("byMaterial").remove(material);
        var render = FormattedItemService.class.getDeclaredMethod("register", FormattedItemDefinition.class);
        render.setAccessible(true);
        render.invoke(service, definition);
        looks();
        return definition;
    }

    @SuppressWarnings("unchecked") private <T> T field(String name) throws Exception {
        var field = FormattedItemService.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(service);
    }

    // what load() does after the last entry; isDressable needs a server
    private void looks() throws Exception {
        Map<String, Look> looks = new HashMap<>();
        for (var def : this.<Map<Material, FormattedItemDefinition>>field("byMaterial").values()) {
            looks.put(def.id(), new Look(ours(def.displayName()), def.lore().stream().map(this::ours).toList(), null, def.tags()));
        }
        var field = FormattedItemService.class.getDeclaredField("looks");
        field.setAccessible(true);
        field.set(service, looks);
    }

    private Component ours(String text) {
        return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(text)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
    }

    private static void assertVanilla(StackState stack) {
        assertEquals(Map.of(), stack.tags);
        assertNull(stack.name);
        assertNull(stack.itemName);
        assertNull(stack.lore);
        assertNull(stack.style);
    }

    @Test void theLookIsShownButNotStored() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of("fuel_id", "coal", "rarity", "common"));
        StackState coal = new StackState(Material.COAL, ItemMeta.class);
        assertSame(coal.stack, service.formatIfSupported(coal.stack));
        assertEquals("coal", service.getItemId(coal.stack));
        assertEquals("coal", service.getFuelId(coal.stack));
        assertEquals("common", service.getRarity(coal.stack));
        assertNull(service.skipReason(coal.stack));
        ItemStack shown = service.shown(coal.stack);
        assertEquals(1, shown.getItemMeta().lore().size());
        assertVanilla(coal);
        StackState custom = new StackState(Material.COAL, ItemMeta.class);
        custom.lore = List.of(Component.text("Theirs"));
        assertNotSame(custom.stack, service.shown(custom.stack));   // a menu adds its lines to it
        assertNull(service.getItemId(custom.stack));
        assertEquals(FormattedItemService.SkipReason.HAS_LORE, service.skipReason(custom.stack));
        assertNull(service.shown(null));
    }

    @Test void gearEnchantedAtTheRoyalEnchantingTableKeepsItsLook() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of());
        StackState marked = new StackState(Material.COAL, ItemMeta.class);
        marked.tags.put(new NamespacedKey("royalenchanting", "rewarded"), "");
        assertNotNull(service.lookFor(marked.stack));
        assertNull(service.skipReason(marked.stack));
        marked.tags.put(new NamespacedKey("other", "id"), "");
        assertNull(service.lookFor(marked.stack));
        assertEquals(FormattedItemService.SkipReason.PLUGIN_DATA, service.skipReason(marked.stack));
    }

    @Test void nothingIsShownWhileSwitchedOff() throws Exception {
        World lobby = mock(World.class);
        when(lobby.getName()).thenReturn("LOBBY");
        this.<Set<String>>field("disabledWorlds").add("lobby");
        assertFalse(service.worldEnabled(lobby));
        assertTrue(service.worldEnabled(null));
        var enabled = FormattedItemService.class.getDeclaredField("globalEnabled");
        enabled.setAccessible(true);
        enabled.set(service, false);
        assertFalse(service.worldEnabled(null));
        assertEquals(FormattedItemService.SkipReason.SWITCHED_OFF,
                service.skipReason(new StackState(Material.COAL, ItemMeta.class).stack));
    }

    private FormattedItemDefinition translated(Material material, String english, String key) throws Exception {
        String id = material.name().toLowerCase(Locale.ROOT);
        var def = new FormattedItemDefinition(id, testMaterial(material), "&9" + english, List.of("Rare"),
                Map.of("item_id", id, "rarity", "rare"), null, english, key);
        var register = FormattedItemService.class.getDeclaredMethod("register", FormattedItemDefinition.class);
        register.setAccessible(true);
        register.invoke(service, def);
        return def;
    }

    @Test void anAutomaticNameIsTheClientsOwnInTheRarityColour() throws Exception {
        var def = translated(Material.TNT, "Tnt", "block.minecraft.tnt");
        Object rendered = this.<Map<FormattedItemDefinition, Object>>field("rendered").get(def);
        var accessor = rendered.getClass().getDeclaredMethod("name");
        accessor.setAccessible(true);
        String json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson()
                .serialize((Component) accessor.invoke(rendered));
        assertTrue(json.contains("block.minecraft.tnt"), json);
        assertTrue(json.contains("blue"), json);
    }

    @Test void theFirstEntryForAMaterialWins() throws Exception {
        var coal = define(Material.COAL, "Coal", List.of("Common"), Map.of());
        var register = FormattedItemService.class.getDeclaredMethod("register", FormattedItemDefinition.class);
        register.setAccessible(true);
        assertEquals(false, register.invoke(service, new FormattedItemDefinition("super_coal", testMaterial(Material.COAL),
                "Super Coal", List.of(), Map.of("item_id", "super_coal"), null)));
        assertNull(service.byId("super_coal"));
        assertSame(coal, service.byMaterial(testMaterial(Material.COAL)));
    }

    @Test void vanillaStateIsLeftAlone() {
        StackState banner = new StackState(Material.WHITE_BANNER, org.bukkit.inventory.meta.BannerMeta.class);
        assertSame(banner.stack, service.formatIfSupported(banner.stack));
        assertEquals(FormattedItemService.SkipReason.VANILLA_STATE, service.skipReason(banner.stack));
    }

    @Test void aLodestoneCompassKeepsItsVanillaName() throws Exception {
        define(Material.COMPASS, "&aCompass", List.of("Tool"), Map.of());
        StackState bound = new StackState(Material.COMPASS, org.bukkit.inventory.meta.CompassMeta.class);
        assertNotNull(service.lookFor(bound.stack).name());
        bound.lodestone = true;
        assertNull(service.lookFor(bound.stack).name());
        assertEquals(1, service.lookFor(bound.stack).lore().size());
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

    @Test void onlyVanillaItemsGetALook() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of());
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
        item.style = new NamespacedKey("other", "border");
        assertNull(service.lookFor(item.stack));
        item.style = null;
        when(item.meta.isHideTooltip()).thenReturn(true);
        assertNull(service.lookFor(item.stack));
    }

    @Test void aLookSavedByACreativeClientIsTakenOffAgain() throws Exception {
        define(Material.COAL, "Coal", List.of("COMMON"), Map.of());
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

    private final class StackState {
        final Material material;
        final Class<? extends ItemMeta> metaClass;
        final ItemStack stack = mock(ItemStack.class);
        final ItemMeta meta;
        final PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        final Map<NamespacedKey, String> tags = new HashMap<>();
        Component name;
        Component itemName;
        List<Component> lore;
        NamespacedKey style;
        boolean lodestone;

        StackState(Material material, Class<? extends ItemMeta> metaClass) {
            this.material = testMaterial(material);
            this.metaClass = metaClass;
            meta = mock(metaClass);
            states.put(stack, this);
            when(stack.getType()).thenReturn(this.material);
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
            when(pdc.has(any(NamespacedKey.class))).thenAnswer(i -> tags.containsKey(i.<NamespacedKey>getArgument(0)));
            when(pdc.getKeys()).thenAnswer(i -> Set.copyOf(tags.keySet()));
            when(pdc.isEmpty()).thenAnswer(i -> tags.isEmpty());
            doAnswer(i -> { tags.remove(i.getArgument(0)); return null; }).when(pdc).remove(any(NamespacedKey.class));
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
            copy.lodestone = lodestone;
            copy.style = style;
            return copy;
        }
    }
}
