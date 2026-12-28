package com.mystipixel.royalitems;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;

import java.util.List;
import java.util.Map;

/**
 * What players are shown on a vanilla item. Immutable: read from the
 * network threads.
 *
 * @param tooltipStyle resource location, or null
 * @param tags         the entry's identity tags, answered by the API since they are not on the item
 */
record Look(Component name, List<Component> lore, String tooltipStyle, Map<String, String> tags) {

    /** Plugin data on a shown stack, so that one a creative client sends back is recognised. */
    static final String SHOWN_TAG = "_ri_shown";

    // RoyalEnchanting notes on gear which enchants have paid their rewards; the item is still a vanilla one
    private static final String NOTES = "royalenchanting";

    /** Whether plugin data under this key is only a note on a vanilla item and doesn't make it a custom one. */
    static boolean isNote(String key) {
        return key.startsWith(NOTES + ":");
    }

    /**
     * Whether a custom name is one a player typed in an anvil: text without any style. A menu button's name
     * is styled, and its filler's is blank.
     */
    static boolean typedByPlayer(Component customName) {
        return customName instanceof TextComponent text && !text.content().isBlank()
                && text.children().isEmpty() && text.style().equals(Style.empty());
    }
}
