package com.mystipixel.royalitems;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ItemCommandTest {

    @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory;

    private MessageManager messages() {
        return TestMessages.bundled(directory.resolve("messages").toFile());
    }

    private List<String> inspect(String sub) {
        FormattedItemService service = mock(FormattedItemService.class);
        ItemStack held = mock(ItemStack.class);
        org.bukkit.Material stone = spy(org.bukkit.Material.STONE);   // isAir() needs a server; stub it
        doReturn(false).when(stone).isAir();
        when(held.getType()).thenReturn(stone);
        when(held.getItemMeta()).thenReturn(mock(org.bukkit.inventory.meta.ItemMeta.class));
        when(service.getItemId(held)).thenReturn("coal");
        when(service.shown(held)).thenReturn(held);
        when(service.getTag(held, "bonus")).thenReturn("5");
        when(service.byId("coal")).thenReturn(new FormattedItemDefinition("coal", org.bukkit.Material.STONE,
                "Coal", List.of(), java.util.Map.of("item_id", "coal", "bonus", "5"), null));
        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(held);
        when(player.hasPermission(anyString())).thenReturn(true);
        List<String> messages = new ArrayList<>();
        doAnswer(i -> messages.add(i.getArgument(0))).when(player).sendMessage(anyString());
        RoyalItemsPlugin plugin = mock(RoyalItemsPlugin.class);
        when(plugin.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
        new ItemCommand(plugin, service, messages()).onCommand(player, mock(Command.class), "royalitems", new String[]{sub});
        return messages;
    }

    @Test void infoIsTheSameInspectionAndShowsExtraTags() {
        List<String> inspected = inspect("inspect");
        assertEquals(inspected, inspect("info"));
        assertTrue(inspected.stream().anyMatch(line -> line.contains("bonus: ") && line.endsWith("5")), inspected::toString);
    }

    @Test void inspectExplainsWhatIsShown() {
        org.bukkit.ChatColor gray = org.bukkit.ChatColor.GRAY;
        org.bukkit.ChatColor white = org.bukkit.ChatColor.WHITE;
        org.bukkit.ChatColor yellow = org.bukkit.ChatColor.YELLOW;
        assertEquals(List.of(
                org.bukkit.ChatColor.GOLD + "" + org.bukkit.ChatColor.BOLD + "Item Inspection",
                gray + "Material: " + white + "STONE",
                gray + "item_id:  " + white + "coal",
                gray + "bonus: " + white + "5",
                gray + "State:    " + org.bukkit.ChatColor.GREEN + "vanilla item, shown with this name and lore",
                gray + "          " + yellow + "You see the vanilla item: you are in creative mode or a disabled world, or nothing here can show it.",
                gray + "Border:   " + yellow
                        + "vanilla: custom packet borders are not opted in (rarity lore still works)"),
                inspect("inspect"));
    }

    @Test void usageNamesTheCommands() {
        CommandSender sender = mock(CommandSender.class);
        List<String> sent = new ArrayList<>();
        doAnswer(i -> sent.add(i.getArgument(0))).when(sender).sendMessage(anyString());
        new ItemCommand(mock(RoyalItemsPlugin.class), mock(FormattedItemService.class), messages())
                .onCommand(sender, mock(Command.class), "ri", new String[]{"give", "Steve", "coal"});
        assertEquals(List.of(org.bukkit.ChatColor.GRAY + "Usage: /ri <reload|inspect|export>"), sent);
    }
}
