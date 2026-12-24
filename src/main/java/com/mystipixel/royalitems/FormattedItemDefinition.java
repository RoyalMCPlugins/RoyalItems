package com.mystipixel.royalitems;

import org.bukkit.Material;

import java.util.List;
import java.util.Map;

/**
 * A vanilla {@link Material} plus its display name, lore and identity tags. The tags (always including
 * {@code item_id}) are the identity; name and lore are display only.
 */
public final class FormattedItemDefinition {

    private final String id;
    private final Material material;
    private final String displayName;      // legacy '&' string, or null to leave the item's own name
    private final List<String> lore;       // legacy '&' strings
    private final Map<String, String> tags; // PDC key -> value; always contains "item_id"
    private final String tooltipStyle;     // resource location for a custom tooltip border, or null
    private final String vanillaName;      // the material's English name inside displayName, or null
    private final String translationKey;   // what the client shows in its place, or null

    public FormattedItemDefinition(String id, Material material, String displayName, List<String> lore,
                                   Map<String, String> tags, String tooltipStyle) {
        this(id, material, displayName, lore, tags, tooltipStyle, null, null);
    }

    FormattedItemDefinition(String id, Material material, String displayName, List<String> lore,
                            Map<String, String> tags, String tooltipStyle, String vanillaName, String translationKey) {
        this.vanillaName = vanillaName;
        this.translationKey = translationKey;
        this.id = id;
        this.material = material;
        this.displayName = displayName;
        this.lore = List.copyOf(lore);
        this.tags = java.util.Collections.unmodifiableMap(new java.util.TreeMap<>(tags));
        this.tooltipStyle = tooltipStyle;
    }

    public String id() {
        return id;
    }

    public Material material() {
        return material;
    }

    public String displayName() {
        return displayName;
    }

    String vanillaName() {
        return vanillaName;
    }

    String translationKey() {
        return translationKey;
    }

    public List<String> lore() {
        return lore;
    }

    public Map<String, String> tags() {
        return tags;
    }

    public String tag(String key) {
        return tags.get(key);
    }

    /** Resource location like {@code royalitems:rare}, or null. */
    public String tooltipStyle() {
        return tooltipStyle;
    }

    private String hash;

    /** Hex stamp over every owned field; stored on dressed items so a config edit re-dresses old ones. */
    public String hash() {
        if (hash == null) {
            StringBuilder sb = new StringBuilder(id).append('\0').append(material.name()).append('\0')
                    .append(displayName == null ? "" : displayName).append('\0');
            for (String line : lore) {
                sb.append(line).append('\0');
            }
            for (Map.Entry<String, String> tag : tags.entrySet()) {
                sb.append(tag.getKey()).append('=').append(tag.getValue()).append('\0');
            }
            sb.append(tooltipStyle == null ? "" : tooltipStyle);
            if (translationKey != null) {
                sb.append('\0').append(translationKey);
            }
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            hash = Long.toHexString(crc.getValue());
        }
        return hash;
    }
}
