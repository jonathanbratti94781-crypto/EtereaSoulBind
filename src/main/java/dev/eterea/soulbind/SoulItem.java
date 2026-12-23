package dev.eterea.soulbind;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Identidade do item vinculado: PDC (id + dono + geração) e lore. */
public final class SoulItem {

    private final NamespacedKey keyId;
    private final NamespacedKey keyOwner;
    private final NamespacedKey keyGen;

    public SoulItem(JavaPlugin plugin) {
        keyId = new NamespacedKey(plugin, "soulbind_id");
        keyOwner = new NamespacedKey(plugin, "soulbind_owner");
        keyGen = new NamespacedKey(plugin, "soulbind_gen");
    }

    public boolean isBound(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(keyId, PersistentDataType.STRING);
    }

    public String bindId(ItemStack item) {
        if (!isBound(item)) return null;
        return item.getItemMeta().getPersistentDataContainer().get(keyId, PersistentDataType.STRING);
    }

    public UUID owner(ItemStack item) {
        if (!isBound(item)) return null;
        String raw = item.getItemMeta().getPersistentDataContainer().get(keyOwner, PersistentDataType.STRING);
        try { return raw == null ? null : UUID.fromString(raw); }
        catch (Exception e) { return null; }
    }

    public int generation(ItemStack item) {
        if (!isBound(item)) return -1;
        Integer gen = item.getItemMeta().getPersistentDataContainer().get(keyGen, PersistentDataType.INTEGER);
        return gen == null ? 1 : gen;
    }

    /** Aplica o vínculo no item (muta o stack). */
    public void applyBind(ItemStack item, String bindId, UUID owner, int generation, Settings settings, String ownerName) {
        ItemMeta meta = item.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        pdc.set(keyId, PersistentDataType.STRING, bindId);
        pdc.set(keyOwner, PersistentDataType.STRING, owner.toString());
        pdc.set(keyGen, PersistentDataType.INTEGER, generation);
        item.setItemMeta(meta);
        refreshLore(item, settings, ownerName);
    }

    /** Atualiza só a geração (restauração por snapshot invalida cópia antiga). */
    public void setGeneration(ItemStack item, int generation) {
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(keyGen, PersistentDataType.INTEGER, generation);
        item.setItemMeta(meta);
    }

    /** Remove o vínculo do item (muta o stack). */
    public void removeBind(ItemStack item, Settings settings) {
        if (!isBound(item)) return;
        ItemMeta meta = item.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        pdc.remove(keyId);
        pdc.remove(keyOwner);
        pdc.remove(keyGen);
        item.setItemMeta(meta);
        stripLore(item, settings);
    }

    /** Copia a identidade de um item para outro (bigorna/smithing). */
    public void copyIdentity(ItemStack from, ItemStack to, Settings settings, String ownerName) {
        String id = bindId(from);
        UUID owner = owner(from);
        if (id == null || owner == null) return;
        applyBind(to, id, owner, generation(from), settings, ownerName);
    }

    // ---------- lore ----------

    public void refreshLore(ItemStack item, Settings settings, String ownerName) {
        stripLore(item, settings);
        if (settings.loreTemplate == null || settings.loreTemplate.isBlank()) return;
        String line = Texts.fill(settings.loreTemplate, Map.of("dono", ownerName == null ? "?" : ownerName));
        ItemMeta meta = item.getItemMeta();
        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        if (settings.loreAtTop) lore.add(0, line); else lore.add(line);
        meta.setLore(lore);
        item.setItemMeta(meta);
    }

    public void stripLore(ItemStack item, Settings settings) {
        if (settings.loreTemplate == null || settings.loreTemplate.isBlank()) return;
        if (!item.hasItemMeta()) return;
        ItemMeta meta = item.getItemMeta();
        if (!meta.hasLore()) return;
        String prefix = Texts.plain(settings.loreTemplate.split("\\{dono\\}")[0]).trim();
        if (prefix.isEmpty()) return;
        List<String> lore = new ArrayList<>(meta.getLore());
        lore.removeIf(line -> Texts.plain(line).trim().startsWith(prefix));
        meta.setLore(lore.isEmpty() ? null : lore);
        item.setItemMeta(meta);
    }

    // ---------- utilidades ----------

    /** Fingerprint exato do stack (material, quantidade, meta inteira). */
    public static String fingerprint(ItemStack item) {
        if (item == null) return "null";
        try {
            byte[] bytes = item.serializeAsBytes();
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return item.getType() + "x" + item.getAmount();
        }
    }

    public static byte[] snapshot(ItemStack item) {
        try { return item.serializeAsBytes(); }
        catch (Exception e) { return null; }
    }

    public static ItemStack fromSnapshot(byte[] bytes) {
        if (bytes == null) return null;
        try { return ItemStack.deserializeBytes(bytes); }
        catch (Exception e) { return null; }
    }

    /** Shulker/bundle com conteúdo dentro? */
    public static boolean isContainerWithContent(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof BundleMeta bundle) return !bundle.getItems().isEmpty();
        if (meta instanceof BlockStateMeta bsm
                && bsm.getBlockState() instanceof org.bukkit.block.Container container) {
            for (ItemStack inside : container.getInventory().getContents()) {
                if (inside != null && inside.getType() != Material.AIR) return true;
            }
        }
        return false;
    }

    public static String displayName(ItemStack item) {
        if (item == null) return "Nada";
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            return item.getItemMeta().getDisplayName();
        }
        String name = item.getType().name().toLowerCase().replace('_', ' ');
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    static byte[] utf(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
