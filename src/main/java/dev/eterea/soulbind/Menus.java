package dev.eterea.soulbind;

import dev.eterea.soulbind.core.BindSession;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Menus internos (inventário cru, sem histórico: ESC fecha uma vez).
 * Estado da confirmação vive na BindSession em memória.
 */
public final class Menus {

    public static final class MenuHolder implements InventoryHolder {
        final String menu; // "vincular" | "lista"
        final Map<Integer, String> bindBySlot = new HashMap<>();
        private Inventory inventory;
        MenuHolder(String menu) { this.menu = menu; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private final EtereaSoulBind plugin;

    Menus(EtereaSoulBind plugin) { this.plugin = plugin; }

    private Settings settings() { return plugin.settings(); }

    // ---------- abertura ----------

    void openBind(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType() == Material.AIR) {
            plugin.msg(player, "mao-vazia");
            plugin.play(player, settings().soundError);
            return;
        }
        if (plugin.soulItem().isBound(hand)
                && !player.getUniqueId().equals(plugin.soulItem().owner(hand))) {
            plugin.msg(player, "vinculado-outro");
            plugin.play(player, settings().soundError);
            return;
        }
        plugin.sessions.put(player.getUniqueId(), new BindSession(
            player.getUniqueId(), SoulItem.fingerprint(hand),
            System.currentTimeMillis(), settings().sessionSeconds * 1000L));
        Inventory inv = buildMenu(player, "vincular");
        renderBindButton(player, inv);
        player.openInventory(inv);
        plugin.play(player, settings().soundOpen);
    }

    void openList(Player player) {
        Inventory inv = buildMenu(player, "lista");
        ConfigurationSection sec = settings().menus.getConfigurationSection("lista");
        List<Integer> slots = sec.getIntegerList("slots-itens");
        List<BindRecord> records = plugin.store().byOwner(player.getUniqueId());
        MenuHolder holder = (MenuHolder) inv.getHolder();
        int i = 0;
        for (BindRecord record : records) {
            if (i >= slots.size()) break;
            ItemStack icon = SoulItem.fromSnapshot(record.snapshot);
            if (icon == null) icon = new ItemStack(Material.BARRIER);
            icon = icon.clone();
            ItemMeta meta = icon.getItemMeta();
            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            for (String line : sec.getStringList("item-lore-extra")) {
                lore.add(Texts.fill(line, Map.of(
                    "estado", record.stateLabel(),
                    "dono", record.ownerName == null ? player.getName() : record.ownerName)));
            }
            meta.setLore(lore);
            icon.setItemMeta(meta);
            int slot = slots.get(i++);
            inv.setItem(slot, icon);
            holder.bindBySlot.put(slot, record.id);
        }
        if (records.isEmpty()) {
            ConfigurationSection vazio = sec.getConfigurationSection("vazio");
            if (vazio != null) inv.setItem(vazio.getInt("slot", 22), button(player, vazio, Map.of()));
        }
        player.openInventory(inv);
        plugin.play(player, settings().soundOpen);
    }

    // ---------- construção ----------

    private Inventory buildMenu(Player player, String menu) {
        ConfigurationSection sec = settings().menus.getConfigurationSection(menu);
        int rows = sec.getInt("linhas", 3);
        MenuHolder holder = new MenuHolder(menu);
        Inventory inv = Bukkit.createInventory(holder, rows * 9,
            Texts.color(sec.getString("titulo", menu)));
        holder.inventory = inv;

        ConfigurationSection fundo = sec.getConfigurationSection("fundo");
        if (fundo != null) {
            ItemStack filler = icon(fundo.getString("icone"), fundo.getString("icone-fallback"));
            ItemMeta meta = filler.getItemMeta();
            meta.setDisplayName(Texts.color(fundo.getString("nome", " ")));
            filler.setItemMeta(meta);
            for (int slot = 0; slot < inv.getSize(); slot++) inv.setItem(slot, filler.clone());
        }
        // botões fixos (o botão central do vincular é renderizado à parte)
        for (String key : sec.getKeys(false)) {
            if (key.equals("fundo") || key.equals("slots-itens")) continue;
            if (menu.equals("vincular") && List.of(
                    "explicacao", "confirmar", "confirmar-final", "desvincular").contains(key)) continue;
            if (menu.equals("lista") && key.equals("vazio")) continue;
            ConfigurationSection btn = sec.getConfigurationSection(key);
            if (btn == null || !btn.contains("slot")) continue;
            inv.setItem(btn.getInt("slot"), button(player, btn, values(player)));
        }
        return inv;
    }

    private Map<String, String> values(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        int limit = plugin.limitFor(player);
        return Map.of(
            "item", SoulItem.displayName(hand),
            "dono", player.getName(),
            "custo", EtereaSoulBind.fmtCost(settings().bindCost),
            "moeda", settings().bindCurrencyName,
            "atual", String.valueOf(plugin.store().countByOwner(player.getUniqueId())),
            "limite", limit < 0 ? "∞" : String.valueOf(limit),
            "tempo", EtereaSoulBind.fmtDuration(settings().unbindCooldownMillis));
    }

    private void renderBindButton(Player player, Inventory inv) {
        ConfigurationSection sec = settings().menus.getConfigurationSection("vincular");
        ItemStack hand = player.getInventory().getItemInMainHand();
        String key;
        Map<String, String> values = new HashMap<>(values(player));
        if (plugin.soulItem().isBound(hand)) {
            key = "desvincular";
            values.put("custo", EtereaSoulBind.fmtCost(settings().unbindCost));
            values.put("moeda", settings().unbindCurrencyName);
            values.put("dono", plugin.ownerNameOf(hand));
        } else {
            BindSession session = plugin.sessions.get(player.getUniqueId());
            key = switch (session == null ? BindSession.Stage.EXPLAIN : session.stage()) {
                case EXPLAIN -> "explicacao";
                case CONFIRM -> "confirmar";
                case FINAL -> "confirmar-final";
            };
        }
        ConfigurationSection btn = sec.getConfigurationSection(key);
        if (btn != null) inv.setItem(btn.getInt("slot", 13), button(player, btn, values));
    }

    private ItemStack button(Player player, ConfigurationSection btn, Map<String, String> values) {
        ItemStack item = icon(btn.getString("icone"), btn.getString("icone-fallback"));
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(Texts.fill(btn.getString("nome", " "), values));
        List<String> lore = new ArrayList<>();
        for (String line : btn.getStringList("lore")) lore.add(Texts.fill(line, values));
        meta.setLore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
        item.setItemMeta(meta);
        return item;
    }

    /** Material, "oraxen:<id>" via reflexão, ou fallback. */
    private ItemStack icon(String icon, String fallback) {
        if (icon != null && icon.toLowerCase().startsWith("oraxen:")) {
            ItemStack oraxen = oraxenItem(icon.substring("oraxen:".length()));
            if (oraxen != null) return oraxen;
            icon = fallback;
        }
        Material material = icon == null ? null : Material.matchMaterial(icon);
        if (material == null && fallback != null) material = Material.matchMaterial(fallback);
        return new ItemStack(material == null ? Material.STONE : material);
    }

    private ItemStack oraxenItem(String id) {
        try {
            Class<?> oraxenItems = Class.forName("io.th0rgal.oraxen.api.OraxenItems");
            Object builder = oraxenItems.getMethod("getItemById", String.class).invoke(null, id);
            if (builder == null) return null;
            Object built = builder.getClass().getMethod("build").invoke(builder);
            return built instanceof ItemStack stack ? stack.clone() : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- cliques ----------

    void handleClick(Player player, InventoryClickEvent event) {
        event.setCancelled(true);
        MenuHolder holder = (MenuHolder) event.getView().getTopInventory().getHolder();
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getView().getTopInventory().getSize()) return;
        ConfigurationSection sec = settings().menus.getConfigurationSection(holder.menu);

        if (holder.menu.equals("vincular")) {
            int closeSlot = sec.getConfigurationSection("fechar").getInt("slot", 26);
            if (slot == closeSlot) {
                plugin.sessions.remove(player.getUniqueId());
                player.closeInventory();
                plugin.play(player, settings().soundClose);
                return;
            }
            int centerSlot = sec.getConfigurationSection("explicacao").getInt("slot", 13);
            if (slot != centerSlot) return;

            ItemStack hand = player.getInventory().getItemInMainHand();
            if (plugin.soulItem().isBound(hand)) {
                if (plugin.unbindHandItem(player, false)) player.closeInventory();
                else renderBindButton(player, event.getView().getTopInventory());
                return;
            }
            BindSession session = plugin.sessions.get(player.getUniqueId());
            if (session == null || !session.valid(player.getUniqueId(),
                    SoulItem.fingerprint(hand), System.currentTimeMillis())) {
                plugin.sessions.remove(player.getUniqueId());
                plugin.msg(player, "sessao-expirada");
                plugin.play(player, settings().soundError);
                player.closeInventory();
                return;
            }
            if (session.stage() == BindSession.Stage.FINAL) {
                if (plugin.bindHandItem(player, true)) player.closeInventory();
                else renderBindButton(player, event.getView().getTopInventory());
                return;
            }
            session.advance();
            plugin.play(player, settings().soundClick);
            renderBindButton(player, event.getView().getTopInventory());
            return;
        }

        // lista
        int closeSlot = sec.getConfigurationSection("fechar").getInt("slot", 53);
        if (slot == closeSlot) {
            player.closeInventory();
            plugin.play(player, settings().soundClose);
            return;
        }
        ConfigurationSection novo = sec.getConfigurationSection("vincular-novo");
        if (novo != null && slot == novo.getInt("slot", 49)) {
            openBind(player);
            return;
        }
        String bindId = holder.bindBySlot.get(slot);
        if (bindId == null) return;
        BindRecord record = plugin.store().byId(bindId);
        if (record == null || !record.owner.equals(player.getUniqueId())) return;
        if (plugin.returnItem(player, record, false)) {
            openList(player); // atualiza estados
        }
    }
}
