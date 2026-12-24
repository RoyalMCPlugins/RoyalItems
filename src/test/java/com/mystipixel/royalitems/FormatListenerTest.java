package com.mystipixel.royalitems;

import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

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
}
