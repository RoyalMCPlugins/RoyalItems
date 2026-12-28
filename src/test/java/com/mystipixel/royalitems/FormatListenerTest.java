package com.mystipixel.royalitems;

import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FormatListenerTest {

    @Test void partialPickupIsNotTouched() {
        FormattedItemService service = mock(FormattedItemService.class);
        Player player = mock(Player.class);
        Item entity = mock(Item.class);
        when(entity.getItemStack()).thenReturn(mock(ItemStack.class));
        EntityPickupItemEvent event = new EntityPickupItemEvent(player, entity, 54);

        new FormatListener(mock(RoyalItemsPlugin.class), service).onPickup(event);

        verify(service, never()).formatIfSupported(any(ItemStack.class));
        verify(entity, never()).setItemStack(any());
    }

    @Test void wholePickupTurnsVanilla() {
        FormattedItemService service = mock(FormattedItemService.class);
        Player player = mock(Player.class);
        Item entity = mock(Item.class);
        ItemStack old = mock(ItemStack.class);
        ItemStack bare = mock(ItemStack.class);
        when(entity.getItemStack()).thenReturn(old);
        when(service.formatIfSupported(old)).thenReturn(bare);
        EntityPickupItemEvent event = new EntityPickupItemEvent(player, entity, 0);

        new FormatListener(mock(RoyalItemsPlugin.class), service).onPickup(event);

        verify(entity).setItemStack(bare);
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

    private final FormattedItemService service = mock(FormattedItemService.class);
    private final FormatListener listener = new FormatListener(mock(RoyalItemsPlugin.class), service);

    private org.bukkit.inventory.Inventory open(org.bukkit.Location location) {
        var inventory = mock(org.bukkit.inventory.Inventory.class);
        when(inventory.getLocation()).thenReturn(location);
        var event = mock(org.bukkit.event.inventory.InventoryOpenEvent.class);
        when(event.getInventory()).thenReturn(inventory);
        listener.onInventoryOpen(event);
        return inventory;
    }

    @Test void onlyContainersInTheWorldAreCleanedOnOpening() {
        var chest = open(mock(org.bukkit.Location.class));
        var menu = open(null);      // a plugin's
        verify(service).clean(chest);
        verify(service, never()).clean(menu);
    }

    @Test void whatACreativeClientWasShownIsNotSaved() {
        ItemStack sent = mock(ItemStack.class);
        ItemStack bare = mock(ItemStack.class);
        ItemStack own = mock(ItemStack.class);
        when(service.withoutShownLook(sent)).thenReturn(bare);
        when(service.withoutShownLook(own)).thenReturn(own);
        var event = mock(org.bukkit.event.inventory.InventoryCreativeEvent.class);
        when(event.getCursor()).thenReturn(sent, own);
        listener.onCreative(event);
        verify(event).setCursor(bare);
        listener.onCreative(event);
        verify(event, never()).setCursor(own);
    }

    @Test void framedAndDroppedItemsAreReplacedOnlyWhenTheyChange() {
        ItemStack old = mock(ItemStack.class);
        ItemStack bare = mock(ItemStack.class);
        when(service.strip(old)).thenReturn(bare);
        when(service.strip(bare)).thenReturn(bare);
        when(service.formatIfSupported(old)).thenReturn(bare);
        when(service.formatIfSupported(bare)).thenReturn(bare);
        var frame = mock(org.bukkit.entity.ItemFrame.class);
        Item dropped = mock(Item.class);
        when(frame.getItem()).thenReturn(old, bare);
        when(dropped.getItemStack()).thenReturn(old, bare);
        for (int i = 0; i < 2; i++) {
            listener.cleanEntity(frame);
            listener.cleanEntity(dropped);
        }
        verify(frame).setItem(bare, false);
        verify(dropped).setItemStack(bare);
    }

    // reading it would roll the loot
    @Test void anUnopenedLootChestIsLeftAlone() {
        var chest = mock(org.bukkit.block.Chest.class);
        when(chest.hasLootTable()).thenReturn(true);
        StoredLookConverter.convert(service, chest);
        verify(chest, never()).getBlockInventory();
        verify(chest, never()).getInventory();

        var own = mock(org.bukkit.inventory.Inventory.class);
        when(chest.hasLootTable()).thenReturn(false);
        when(chest.getBlockInventory()).thenReturn(own);
        StoredLookConverter.convert(service, chest);
        verify(service).clean(own);
    }
}
