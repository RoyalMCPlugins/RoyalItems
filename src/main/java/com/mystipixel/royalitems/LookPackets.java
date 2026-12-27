package com.mystipixel.royalitems;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.protocol.component.ComponentType;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemTooltipDisplay;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemTooltipStyle;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.protocol.nbt.NBTString;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import net.kyori.adventure.text.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

// Puts the name and lore on vanilla items in outgoing packets; the stored item is never changed. Follows the
// rule of FormattedItemService.lookFor, read from the packet's components. References PacketEvents.
final class LookPackets extends ItemPacketListener {

    // what makes an item somebody's own. eco records what it displayed in custom data, so an item our eco
    // module has handled is skipped here too
    private static final Set<ComponentType<?>> OWN_LOOK = Set.of(ComponentTypes.CUSTOM_DATA, ComponentTypes.ITEM_NAME,
            ComponentTypes.ITEM_MODEL, ComponentTypes.CUSTOM_MODEL_DATA_LISTS);

    private final FormattedItemService service;
    private final boolean bareOnly;

    // LOWEST: before the tooltip borders, which read the rarity from the lore
    private LookPackets(FormattedItemService service, Predicate<UUID> audience, boolean bareOnly) {
        super(PacketListenerPriority.LOWEST, audience);
        this.service = service;
        this.bareOnly = bareOnly;
    }

    /** {@code bareOnly}: items that carry any data are shown through eco. Returns a handle for {@link #disable}. */
    static Object enable(FormattedItemService service, Predicate<UUID> audience, boolean bareOnly) {
        LookPackets listener = new LookPackets(service, audience, bareOnly);
        PacketEvents.getAPI().getEventManager().registerListener(listener);
        return listener;
    }

    static void disable(Object listener) {
        PacketEvents.getAPI().getEventManager().unregisterListener((LookPackets) listener);
    }

    @Override
    boolean apply(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return false;
        }
        Look look = service.lookOf(item.getType().getName().getKey());
        if (look == null) {
            return false;
        }
        Map<ComponentType<?>, Optional<?>> patches = item.getComponents().getPatches();
        if (!patches.isEmpty() && (bareOnly || !isVanilla(patches))) {
            return false;
        }
        Component name = patches.containsKey(ComponentTypes.LODESTONE_TRACKER) ? null : look.name();
        if (name != null) {
            item.setComponent(ComponentTypes.ITEM_NAME, name);
        }
        if (look.lore() != null) {
            item.setComponent(ComponentTypes.LORE, new ItemLore(look.lore()));
        }
        if (look.tooltipStyle() != null && !patches.containsKey(ComponentTypes.TOOLTIP_STYLE)) {
            item.setComponent(ComponentTypes.TOOLTIP_STYLE, new ItemTooltipStyle(new ResourceLocation(look.tooltipStyle())));
        }
        NBTCompound values = new NBTCompound();
        values.setTag("royalitems:" + Look.SHOWN_TAG, new NBTString("1"));
        NBTCompound data = new NBTCompound();
        data.setTag("PublicBukkitValues", values);
        item.setComponent(ComponentTypes.CUSTOM_DATA, data);
        return true;
    }

    private static boolean isVanilla(Map<ComponentType<?>, Optional<?>> patches) {
        for (Map.Entry<ComponentType<?>, Optional<?>> patch : patches.entrySet()) {
            Object value = patch.getValue().orElse(null);
            if (value == null) {
                continue;
            }
            if (OWN_LOOK.contains(patch.getKey())
                    || (value instanceof ItemLore lore && !lore.getLines().isEmpty())
                    || (value instanceof ItemTooltipDisplay display && display.isHideTooltip())
                    || (patch.getKey() == ComponentTypes.CUSTOM_NAME && !Look.typedByPlayer((Component) value))) {
                return false;
            }
        }
        return true;
    }
}
