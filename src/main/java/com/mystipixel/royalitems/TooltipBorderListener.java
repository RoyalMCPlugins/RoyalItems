package com.mystipixel.royalitems;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemTooltipStyle;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.recipe.data.MerchantOffer;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMerchantOffers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetCursorItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPlayerInventory;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// Stamps a rarity tooltip_style onto outgoing item packets only; the stored item is never changed.
// The only class that references PacketEvents, so it loads only when PacketEvents is present.
public final class TooltipBorderListener extends PacketListenerAbstract {

    private final Map<String, ResourceLocation> styleByRarity; // UPPER-CASE rarity word -> border location
    private final Set<String> contextKeywords;                 // UPPER-CASE words that qualify an in-line rarity
    private final PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
    private final boolean debug;
    private final java.util.logging.Logger log;
    private final java.util.function.Predicate<java.util.UUID> audience;
    private int debugDumps = 0; // cap the per-item lore dump so a busy server can't be flooded

    public TooltipBorderListener(Map<String, ResourceLocation> styleByRarity, Set<String> contextKeywords,
                                 boolean debug, java.util.logging.Logger log,
                                 java.util.function.Predicate<java.util.UUID> audience) {
        super(PacketListenerPriority.LOW);
        this.styleByRarity = styleByRarity;
        this.contextKeywords = contextKeywords;
        this.debug = debug;
        this.log = log;
        this.audience = audience;
    }

    // rawStyles: rarity token -> "namespace:id". Returns Object so callers never touch a PacketEvents type.
    public static Object enable(Map<String, String> rawStyles, List<String> contextKeywords,
                                boolean debug, java.util.logging.Logger log,
                                java.util.function.Predicate<java.util.UUID> audience) {
        Map<String, ResourceLocation> styles = new HashMap<>();
        for (Map.Entry<String, String> entry : rawStyles.entrySet()) {
            styles.put(entry.getKey(), new ResourceLocation(entry.getValue()));
        }
        Set<String> context = new HashSet<>();
        for (String keyword : contextKeywords) {
            context.add(keyword.trim().toUpperCase(Locale.ROOT));
        }
        TooltipBorderListener listener = new TooltipBorderListener(styles, context, debug, log, audience);
        PacketEvents.getAPI().getEventManager().registerListener(listener);
        return listener;
    }

    public static void disable(Object listener) {
        if (listener instanceof PacketListenerAbstract packetListener) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        }
    }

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

    // mutates item in place
    private boolean apply(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return false;
        }
        if (item.hasComponent(ComponentTypes.TOOLTIP_STYLE)) {
            return false; // an explicit style (e.g. a RoyalItems-dressed drop) wins
        }
        ResourceLocation style = styleFor(item);
        if (style == null) {
            return false;
        }
        item.setComponent(ComponentTypes.TOOLTIP_STYLE, new ItemTooltipStyle(style));
        return true;
    }

    private ResourceLocation styleFor(ItemStack item) {
        Optional<ItemLore> lore = item.getComponent(ComponentTypes.LORE);
        if (lore.isEmpty()) {
            return null;
        }
        List<String> lines = new java.util.ArrayList<>(lore.get().getLines().size());
        for (Component line : lore.get().getLines()) {
            lines.add(RarityDetect.sanitize(plain.serialize(line)));
        }
        RarityDetect.Match match = RarityDetect.detect(lines, contextKeywords, styleByRarity.keySet());
        if (debug && debugDumps < 40) {
            debugDumps++;
            log.info("[tooltip-borders] " + item.getType() + " -> "
                    + (match == null ? "no-match" : match.rarity() + " on '" + match.line() + "'")
                    + " lore: '" + String.join("' | '", lines) + "'");
        }
        return match == null ? null : styleByRarity.get(match.rarity());
    }
}
