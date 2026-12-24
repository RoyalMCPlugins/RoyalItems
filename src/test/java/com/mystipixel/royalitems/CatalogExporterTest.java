package com.mystipixel.royalitems;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CatalogExporterTest {
    @TempDir Path directory;

    @Test void bundledOverridesAreTheIdsTheExportSkips() throws Exception {
        try (var bundled = Files.newBufferedReader(Path.of("src/main/resources/items/0-overrides.yml"))) {
            assertEquals(Set.of("coal", "golden_apple", "enchanted_golden_apple", "nether_star", "elytra",
                    "totem_of_undying", "heart_of_the_sea", "beacon", "conduit", "netherite_ingot",
                    "ancient_debris", "dragon_egg", "experience_bottle"),
                    CatalogExporter.overriddenIds(directory.resolve("missing.yml").toFile(), bundled));
        }
    }

    @Test void theLiveOverridesFileWinsOverTheBundledOne() throws Exception {
        Path live = directory.resolve("0-overrides.yml");
        Files.writeString(live, "formatted-items:\n  coal: {}\n  Ender_Pearl: {}\n");
        assertEquals(Set.of("coal", "ender_pearl"), CatalogExporter.overriddenIds(live.toFile(),
                new StringReader("formatted-items:\n  beacon: {}\n")));
    }

    @Test void noOverridesFileMeansNothingIsSkipped() {
        assertEquals(Set.of(), CatalogExporter.overriddenIds(directory.resolve("missing.yml").toFile(), null));
    }

    private static String of(String name, boolean edible, boolean block, String vanilla) {
        var bucket = CatalogExporter.classify(name, edible, block, vanilla);
        return bucket.category() + "/" + bucket.rarity();
    }

    @Test void raritiesAndCategoriesFollowWhatAnItemIsWorthAndWhereItComesFrom() {
        assertEquals("Farming Item/common", of("WHEAT", false, true, "common"));
        assertEquals("Farming Item/common", of("SUGAR_CANE", false, true, "common"));
        assertEquals("Combat Item/common", of("SPIDER_EYE", true, false, "common"));
        assertEquals("Mining Item/rare", of("DIAMOND", false, false, "common"));
        assertEquals("Ore/rare", of("DEEPSLATE_DIAMOND_ORE", false, true, "common"));
        assertEquals("Ore/common", of("COAL_ORE", false, true, "common"));
        assertEquals("Block/rare", of("DIAMOND_BLOCK", false, true, "common"));
        assertEquals("Block/epic", of("NETHERITE_BLOCK", false, true, "common"));
        assertEquals("Block/common", of("DIRT", false, true, "common"));
        assertEquals("Foraging Item/common", of("OAK_LOG", false, true, "common"));
        assertEquals("Spawn Egg/uncommon", of("COW_SPAWN_EGG", false, false, "common"));
        assertEquals("Shield/uncommon", of("SHIELD", false, false, "common"));
        assertEquals("Vehicle/common", of("OAK_BOAT", false, false, "common"));
    }

    @Test void theGamesOwnRarityIsTheFloor() {
        assertEquals("Music Disc/rare", of("MUSIC_DISC_PIGSTEP", false, false, "rare"));
        assertEquals("Block/epic", of("COMMAND_BLOCK", false, true, "epic"));
        assertEquals("Block/rare", of("DIAMOND_BLOCK", false, true, "common"));
    }
}
