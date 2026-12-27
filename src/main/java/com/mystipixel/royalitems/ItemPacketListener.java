package com.mystipixel.royalitems;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.recipe.data.MerchantOffer;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMerchantOffers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetCursorItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPlayerInventory;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

// Walks every packet that puts an item in one of the player's slots. References PacketEvents, so it and its
// subclasses may only be loaded when that is present.
abstract class ItemPacketListener extends PacketListenerAbstract {

    private final Predicate<UUID> audience;

    ItemPacketListener(PacketListenerPriority priority, Predicate<UUID> audience) {
        super(priority);
        this.audience = audience;
    }

    /** Changes {@code item} in place; false if it was left as it is. */
    abstract boolean apply(ItemStack item);

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getUser() == null || event.getUser().getUUID() == null
                || !audience.test(event.getUser().getUUID())) return;
        if (event.getPacketType() == PacketType.Play.Server.SET_SLOT) {
            WrapperPlayServerSetSlot packet = new WrapperPlayServerSetSlot(event);
            ItemStack item = packet.getItem();
            if (apply(item)) {
                packet.setItem(item);
                event.markForReEncode(true);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.WINDOW_ITEMS) {
            WrapperPlayServerWindowItems packet = new WrapperPlayServerWindowItems(event);
            boolean changed = false;
            List<ItemStack> items = packet.getItems();
            for (ItemStack item : items) {
                changed |= apply(item);
            }
            Optional<ItemStack> carried = packet.getCarriedItem();
            if (carried.isPresent() && apply(carried.get())) {
                packet.setCarriedItem(carried.get());
                changed = true;
            }
            if (changed) {
                packet.setItems(items);
                event.markForReEncode(true);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.SET_CURSOR_ITEM) {
            WrapperPlayServerSetCursorItem packet = new WrapperPlayServerSetCursorItem(event);
            ItemStack item = packet.getStack();
            if (apply(item)) {
                packet.setStack(item);
                event.markForReEncode(true);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.SET_PLAYER_INVENTORY) {
            WrapperPlayServerSetPlayerInventory packet = new WrapperPlayServerSetPlayerInventory(event);
            ItemStack item = packet.getStack();
            if (apply(item)) {
                packet.setStack(item);
                event.markForReEncode(true);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.MERCHANT_OFFERS) {
            // only what the trade gives: the costs are matching rules, not items
            WrapperPlayServerMerchantOffers packet = new WrapperPlayServerMerchantOffers(event);
            boolean changed = false;
            for (MerchantOffer offer : packet.getMerchantOffers()) {
                ItemStack output = offer.getOutputItem();
                if (apply(output)) {
                    offer.setOutputItem(output);
                    changed = true;
                }
            }
            if (changed) {
                event.markForReEncode(true);
            }
        }
    }
}
