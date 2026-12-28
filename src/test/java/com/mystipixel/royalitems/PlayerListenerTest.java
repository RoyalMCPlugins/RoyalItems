package com.mystipixel.royalitems;

import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class PlayerListenerTest {

    private final FormattedItemService service = mock(FormattedItemService.class);
    private final PlayerListener listener = new PlayerListener(mock(RoyalItemsPlugin.class), service);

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
}
