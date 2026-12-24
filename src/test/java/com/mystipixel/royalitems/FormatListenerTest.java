package com.mystipixel.royalitems;

import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FormatListenerTest {

    @Test void partialPickupIsNotDressed() {
        FormattedItemService service = mock(FormattedItemService.class);
        when(service.worldEnabled(any())).thenReturn(true);
        Player player = mock(Player.class);
        Item entity = mock(Item.class);
        when(entity.getItemStack()).thenReturn(mock(ItemStack.class));
        EntityPickupItemEvent event = new EntityPickupItemEvent(player, entity, 54);

        new FormatListener(mock(RoyalItemsPlugin.class), service).onPickup(event);

        verify(service, never()).formatIfSupported(any(ItemStack.class));
        verify(entity, never()).setItemStack(any());
    }

    @Test void wholePickupIsDressed() {
        FormattedItemService service = mock(FormattedItemService.class);
        when(service.worldEnabled(any())).thenReturn(true);
        Player player = mock(Player.class);
        Item entity = mock(Item.class);
        ItemStack plain = mock(ItemStack.class);
        ItemStack dressed = mock(ItemStack.class);
        when(entity.getItemStack()).thenReturn(plain);
        when(service.formatIfSupported(plain)).thenReturn(dressed);
        EntityPickupItemEvent event = new EntityPickupItemEvent(player, entity, 0);

        new FormatListener(mock(RoyalItemsPlugin.class), service).onPickup(event);

        verify(entity).setItemStack(dressed);
    }

    // an entity placed from an item dressed before 2026.52 carries our name: only that exact name goes
    @Test void ourOldNameIsTakenOffAnEntityButAPlayersNameStays() {
        FormattedItemService service = mock(FormattedItemService.class);
        net.kyori.adventure.text.Component ours = net.kyori.adventure.text.Component.text("Oak Boat");
        net.kyori.adventure.text.Component players = net.kyori.adventure.text.Component.text("Dinghy");
        when(service.isRenderedName(ours)).thenReturn(true);
        FormatListener listener = new FormatListener(mock(RoyalItemsPlugin.class), service);

        org.bukkit.entity.Boat boat = mock(org.bukkit.entity.Boat.class);
        when(boat.customName()).thenReturn(ours);
        listener.cleanEntity(boat);
        verify(boat).customName(null);

        org.bukkit.entity.Boat named = mock(org.bukkit.entity.Boat.class);
        when(named.customName()).thenReturn(players);
        listener.cleanEntity(named);
        verify(named, never()).customName(any());

        // a hologram or shop label showing an item's name
        org.bukkit.entity.ArmorStand label = mock(org.bukkit.entity.ArmorStand.class);
        when(label.customName()).thenReturn(ours);
        when(label.isCustomNameVisible()).thenReturn(true);
        listener.cleanEntity(label);
        verify(label, never()).customName(any());

        Player player = mock(Player.class);
        when(player.customName()).thenReturn(ours);
        listener.cleanEntity(player);
        verify(player, never()).customName(any());
    }

    // a Material spy, so the registry-backed isAir() is never really called
    private static ItemStack stackOf(Material material) {
        ItemStack stack = mock(ItemStack.class);
        Material type = spy(material);
        doReturn(material == Material.AIR).when(type).isAir();
        doReturn(type).when(stack).getType();
        return stack;
    }

    // A dressed remainder left in the output slot no longer matches the plain recipe output, so the
    // furnace stops. Only a click that empties the slot onto an empty cursor may dress it.
    @Test void onlyTakingTheWholeFurnaceOutputDressesIt() {
        ItemStack empty = stackOf(Material.AIR);
        ItemStack ingots = stackOf(Material.IRON_INGOT);
        assertTrue(FormatListener.takesWholeStack(InventoryAction.PICKUP_ALL, empty));
        assertTrue(FormatListener.takesWholeStack(InventoryAction.PICKUP_ALL, null));
        assertFalse(FormatListener.takesWholeStack(InventoryAction.PICKUP_ALL, ingots));
        assertFalse(FormatListener.takesWholeStack(InventoryAction.PICKUP_HALF, empty));
        assertFalse(FormatListener.takesWholeStack(InventoryAction.PICKUP_ONE, empty));
        assertFalse(FormatListener.takesWholeStack(InventoryAction.PICKUP_SOME, empty));
        assertFalse(FormatListener.takesWholeStack(InventoryAction.MOVE_TO_OTHER_INVENTORY, empty));
        assertFalse(FormatListener.takesWholeStack(InventoryAction.HOTBAR_SWAP, empty));
        assertFalse(FormatListener.takesWholeStack(InventoryAction.COLLECT_TO_CURSOR, empty));
    }
}
