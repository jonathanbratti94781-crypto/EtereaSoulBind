package dev.eterea.soulbind;

import dev.eterea.soulbind.api.SoulBindAPI;
import dev.eterea.soulbind.core.BindSession;
import dev.eterea.soulbind.core.ChargeFlow;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * EtereaSoulBind — item vinculado ao dono, keepInventory por item.
 * Sem empréstimo: só o dono usa/equipa/pega; não transfere.
 */
public final class EtereaSoulBind extends JavaPlugin implements SoulBindAPI {

    private Settings settings;
    private BindStore store;
    private SoulItem soulItem;
    private EconomyHook economy;
    private Menus menus;

    final Map<UUID, BindSession> sessions = new ConcurrentHashMap<>();
    /** Itens guardados na morte aguardando respawn (uuid -> slot -> item). */
    final Map<UUID, Map<Integer, ItemStack>> deathRestore = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            settings = Settings.load(this);
        } catch (Exception e) {
            getLogger().severe("Configuração inválida, plugin desativado: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        store = new BindStore(getLogger());
        if (!store.open(getDataFolder())) {
            getLogger().severe("Sem banco de dados, plugin desativado (fail-closed).");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        soulItem = new SoulItem(this);
        economy = new EconomyHook(getLogger());
        menus = new Menus(this);

        getServer().getPluginManager().registerEvents(new Listeners(this), this);
        Bukkit.getServicesManager().register(SoulBindAPI.class, this, this, ServicePriority.Normal);

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new SoulBindExpansion(this).register();
        }
        if (!economy.available()) {
            getLogger().warning("EtereaEconomy não encontrado: vincular/desvincular com custo será recusado.");
        }
        getLogger().info("EtereaSoulBind " + getDescription().getVersion() + " habilitado.");
    }

    @Override
    public void onDisable() {
        if (store != null) store.close();
    }

    Settings settings() { return settings; }
    BindStore store() { return store; }
    SoulItem soulItem() { return soulItem; }
    EconomyHook economy() { return economy; }
    Menus menus() { return menus; }

    boolean reloadSettings() {
        try {
            Settings fresh = Settings.load(this);
            settings = fresh;
            sessions.clear();
            return true;
        } catch (Exception e) {
            getLogger().warning("Reload recusado (mantida config anterior): " + e.getMessage());
            return false;
        }
    }

    void play(Player player, Sound sound) {
        if (sound != null) player.playSound(player.getLocation(), sound, 1f, 1f);
    }

    void msg(Player player, String key) { player.sendMessage(settings.message(key)); }
    void msg(Player player, String key, Map<String, String> values) {
        player.sendMessage(settings.message(key, values));
    }

    boolean isAdmin(Player player) { return player.hasPermission("eterea.soulbind.admin"); }
    boolean hasBypass(Player player) {
        return player.hasPermission("eterea.soulbind.bypass") || isAdmin(player);
    }

    Set<String> permissionsOf(Player player) {
        Set<String> out = new java.util.HashSet<>();
        for (var perm : player.getEffectivePermissions()) {
            if (perm.getValue()) out.add(perm.getPermission());
        }
        return out;
    }

    int limitFor(Player player) {
        return settings.limitPolicy.limitFor(permissionsOf(player), isAdmin(player));
    }

    static String fmtCost(BigDecimal cost) {
        return cost.stripTrailingZeros().toPlainString();
    }

    static String fmtDuration(long millis) {
        long seconds = Math.max(0, millis / 1000);
        long h = seconds / 3600, m = (seconds % 3600) / 60, s = seconds % 60;
        if (h > 0) return h + "h " + m + "min";
        if (m > 0) return m + "min " + s + "s";
        return s + "s";
    }

    // ---------- validação ----------

    /** Retorna a chave de mensagem de erro, ou null se pode vincular. */
    String validateBindable(Player player, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return "mao-vazia";
        if (soulItem.isBound(item)) return "ja-vinculado";
        if (item.getAmount() != 1) return "stack-proibido";
        if (settings.blacklist.contains(item.getType())) return "item-proibido";
        if (!settings.whitelist.isEmpty() && !settings.whitelist.contains(item.getType()))
            return "item-proibido";
        if (settings.blockContainerWithContent && SoulItem.isContainerWithContent(item))
            return "conteiner-com-conteudo";
        int count = store.countByOwner(player.getUniqueId());
        if (!settings.limitPolicy.canBind(count, permissionsOf(player), isAdmin(player)))
            return "limite-atingido";
        return null;
    }

    Map<String, String> bindValues(Player player, ItemStack item) {
        int limit = limitFor(player);
        return Map.of(
            "item", SoulItem.displayName(item),
            "dono", player.getName(),
            "custo", fmtCost(settings.bindCost),
            "moeda", settings.bindCurrencyName,
            "atual", String.valueOf(store.countByOwner(player.getUniqueId())),
            "limite", limit < 0 ? "∞" : String.valueOf(limit));
    }

    // ---------- vincular / desvincular ----------

    /**
     * Vincula o item da mão principal cobrando o custo configurado.
     * @param charge false = admin, sem cobrança
     */
    boolean bindHandItem(Player player, boolean charge) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        String error = validateBindable(player, hand);
        if (error != null) {
            msg(player, error, bindValues(player, hand));
            play(player, settings.soundError);
            return false;
        }
        ItemStack original = hand.clone();
        String bindId = UUID.randomUUID().toString();
        BigDecimal cost = charge ? settings.bindCost : BigDecimal.ZERO;

        ChargeFlow.Result result = ChargeFlow.execute(cost,
            economy.wallet(player.getUniqueId(), settings.bindCurrency), () -> {
                ItemStack current = player.getInventory().getItemInMainHand();
                if (!SoulItem.fingerprint(current).equals(SoulItem.fingerprint(original))) return false;
                soulItem.applyBind(current, bindId, player.getUniqueId(), 1, settings, player.getName());
                player.getInventory().setItemInMainHand(current);
                long now = System.currentTimeMillis();
                BindRecord record = new BindRecord(bindId, player.getUniqueId(), player.getName(),
                    BindRecord.State.INVENTORY, 1, -1, SoulItem.snapshot(current), now, now);
                if (!store.insert(record)) {
                    player.getInventory().setItemInMainHand(original);
                    return false;
                }
                return true;
            });

        switch (result) {
            case SUCCESS -> {
                msg(player, "vinculo-sucesso");
                play(player, settings.soundSuccess);
                sessions.remove(player.getUniqueId());
                return true;
            }
            case NO_FUNDS -> msg(player, "sem-saldo", bindValues(player, hand));
            case ECONOMY_DOWN -> msg(player, "economia-indisponivel");
            case FAILED_REFUNDED -> msg(player, "vinculo-falhou");
            case FAILED_REFUND_ERROR -> {
                msg(player, "vinculo-falhou");
                getLogger().severe("REEMBOLSO FALHOU para " + player.getName()
                    + " no vínculo " + bindId + " — verificar manualmente!");
            }
        }
        play(player, settings.soundError);
        return false;
    }

    /** Admin: vincula o item da mão do admin para outro jogador, sem custo. */
    boolean adminBindFor(Player admin, Player target) {
        ItemStack hand = admin.getInventory().getItemInMainHand();
        if (hand.getType() == Material.AIR) { msg(admin, "mao-vazia"); return false; }
        if (soulItem.isBound(hand)) { msg(admin, "ja-vinculado",
            Map.of("dono", String.valueOf(ownerNameOf(hand)))); return false; }
        if (hand.getAmount() != 1) { msg(admin, "stack-proibido"); return false; }
        String bindId = UUID.randomUUID().toString();
        soulItem.applyBind(hand, bindId, target.getUniqueId(), 1, settings, target.getName());
        admin.getInventory().setItemInMainHand(hand);
        long now = System.currentTimeMillis();
        BindRecord record = new BindRecord(bindId, target.getUniqueId(), target.getName(),
            BindRecord.State.INVENTORY, 1, -1, SoulItem.snapshot(hand), now, now);
        if (!store.insert(record)) {
            soulItem.removeBind(hand, settings);
            admin.getInventory().setItemInMainHand(hand);
            msg(admin, "vinculo-falhou");
            return false;
        }
        msg(admin, "admin-vinculou", Map.of("jogador", target.getName()));
        return true;
    }

    String ownerNameOf(ItemStack item) {
        String id = soulItem.bindId(item);
        if (id != null) {
            BindRecord r = store.byId(id);
            if (r != null && r.ownerName != null) return r.ownerName;
        }
        UUID owner = soulItem.owner(item);
        if (owner != null) {
            var offline = Bukkit.getOfflinePlayer(owner);
            if (offline.getName() != null) return offline.getName();
        }
        return "?";
    }

    /** Desvincula o item da mão (dono, com custo/cooldown; admin sem). */
    boolean unbindHandItem(Player player, boolean admin) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!soulItem.isBound(hand)) { msg(player, "nao-vinculado"); return false; }
        UUID owner = soulItem.owner(hand);
        if (!admin && !player.getUniqueId().equals(owner)) {
            msg(player, "vinculado-outro");
            return false;
        }
        String bindId = soulItem.bindId(hand);
        if (!admin) {
            long elapsed = System.currentTimeMillis() - store.lastUnbind(player.getUniqueId());
            if (elapsed < settings.unbindCooldownMillis) {
                msg(player, "desvinculo-cooldown",
                    Map.of("tempo", fmtDuration(settings.unbindCooldownMillis - elapsed)));
                play(player, settings.soundError);
                return false;
            }
        }
        ItemStack original = hand.clone();
        BigDecimal cost = admin ? BigDecimal.ZERO : settings.unbindCost;
        ChargeFlow.Result result = ChargeFlow.execute(cost,
            economy.wallet(player.getUniqueId(), settings.unbindCurrency), () -> {
                ItemStack current = player.getInventory().getItemInMainHand();
                if (!bindId.equals(soulItem.bindId(current))) return false;
                soulItem.removeBind(current, settings);
                player.getInventory().setItemInMainHand(current);
                if (!store.delete(bindId)) {
                    player.getInventory().setItemInMainHand(original);
                    return false;
                }
                return true;
            });
        switch (result) {
            case SUCCESS -> {
                if (!admin) store.markUnbind(player.getUniqueId());
                msg(player, admin ? "admin-desvinculou" : "desvinculo-sucesso");
                play(player, settings.soundSuccess);
                sessions.remove(player.getUniqueId());
                return true;
            }
            case NO_FUNDS -> msg(player, "sem-saldo", Map.of(
                "custo", fmtCost(settings.unbindCost), "moeda", settings.unbindCurrencyName));
            case ECONOMY_DOWN -> msg(player, "economia-indisponivel");
            case FAILED_REFUNDED -> msg(player, "vinculo-falhou");
            case FAILED_REFUND_ERROR -> {
                msg(player, "vinculo-falhou");
                getLogger().severe("REEMBOLSO FALHOU para " + player.getName() + " ao desvincular " + bindId);
            }
        }
        play(player, settings.soundError);
        return false;
    }

    // ---------- entrega / confisco / retorno ----------

    /** Entrega o item ao dono online ou guarda no cofre de retorno. */
    void deliverToOwner(BindRecord record, ItemStack item) {
        Player owner = Bukkit.getPlayer(record.owner);
        if (owner != null && owner.isOnline()) {
            Map<Integer, ItemStack> overflow = owner.getInventory().addItem(item);
            if (overflow.isEmpty()) {
                record.state = BindRecord.State.INVENTORY;
                record.snapshot = SoulItem.snapshot(item);
                store.update(record);
                return;
            }
            item = overflow.values().iterator().next();
        }
        record.state = BindRecord.State.VAULT;
        record.snapshot = SoulItem.snapshot(item);
        store.update(record);
        if (owner != null && owner.isOnline()) msg(owner, "retorno-cofre");
    }

    /**
     * Recolhe item vinculado que está com quem não é dono.
     * O chamador já removeu o item de onde ele estava.
     */
    void confiscate(ItemStack item, Player holder) {
        String bindId = soulItem.bindId(item);
        BindRecord record = bindId == null ? null : store.byId(bindId);
        if (record == null) {
            getLogger().warning("Item vinculado sem registro recolhido de "
                + (holder == null ? "?" : holder.getName()) + " (id=" + bindId + ")");
            return;
        }
        if (soulItem.generation(item) != record.generation) {
            getLogger().warning("Cópia antiga (geração " + soulItem.generation(item)
                + ") do vínculo " + bindId + " descartada.");
            return;
        }
        getLogger().info("Confisco: item de " + record.ownerName + " recolhido de "
            + (holder == null ? "contêiner" : holder.getName()) + " (vínculo " + bindId + ")");
        if (holder != null) msg(holder, "confiscado-de-voce");
        Player owner = Bukkit.getPlayer(record.owner);
        deliverToOwner(record, item);
        if (owner != null && owner.isOnline() && record.state == BindRecord.State.INVENTORY) {
            msg(owner, "confiscado-devolvido");
        }
    }

    /** Retorno pelo menu: chão/cofre/pendente volta para o dono. */
    boolean returnItem(Player player, BindRecord record, boolean admin) {
        if (!record.retrievable()) {
            msg(player, "retorno-indisponivel", Map.of("estado", record.stateLabel()));
            return false;
        }
        if (!admin && settings.returnCooldownMillis > 0) {
            long elapsed = System.currentTimeMillis() - store.lastReturn(player.getUniqueId());
            if (elapsed < settings.returnCooldownMillis) {
                msg(player, "retorno-cooldown",
                    Map.of("tempo", fmtDuration(settings.returnCooldownMillis - elapsed)));
                return false;
            }
        }
        BigDecimal cost = admin ? BigDecimal.ZERO : settings.returnCost;
        ChargeFlow.Result result = ChargeFlow.execute(cost,
            economy.wallet(player.getUniqueId(), settings.returnCurrency), () -> {
                ItemStack item = null;
                if (record.state == BindRecord.State.GROUND) {
                    Item entity = findGroundEntity(record.id);
                    if (entity != null) {
                        item = entity.getItemStack().clone();
                        entity.remove();
                    }
                }
                if (item == null) {
                    // Restaura do snapshot e invalida qualquer cópia antiga.
                    item = SoulItem.fromSnapshot(record.snapshot);
                    if (item == null) return false;
                    record.generation++;
                    soulItem.setGeneration(item, record.generation);
                }
                record.state = BindRecord.State.INVENTORY;
                record.snapshot = SoulItem.snapshot(item);
                if (!store.update(record)) return false;
                Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
                if (!overflow.isEmpty()) {
                    record.state = BindRecord.State.VAULT;
                    record.snapshot = SoulItem.snapshot(overflow.values().iterator().next());
                    store.update(record);
                    msg(player, "retorno-cofre");
                } else {
                    msg(player, record.state == BindRecord.State.VAULT
                        ? "cofre-resgatado" : "retorno-sucesso");
                }
                return true;
            });
        switch (result) {
            case SUCCESS -> {
                if (!admin) store.markReturn(player.getUniqueId());
                play(player, settings.soundSuccess);
                return true;
            }
            case NO_FUNDS -> msg(player, "sem-saldo", Map.of(
                "custo", fmtCost(settings.returnCost), "moeda", settings.returnCurrencyName));
            case ECONOMY_DOWN -> msg(player, "economia-indisponivel");
            default -> msg(player, "vinculo-falhou");
        }
        play(player, settings.soundError);
        return false;
    }

    Item findGroundEntity(String bindId) {
        for (var world : Bukkit.getWorlds()) {
            for (Item entity : world.getEntitiesByClass(Item.class)) {
                if (bindId.equals(soulItem.bindId(entity.getItemStack()))) return entity;
            }
        }
        return null;
    }

    /** Atualiza snapshot/estado dos itens vinculados presentes no inventário. */
    void syncInventory(Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        for (ItemStack item : contents) {
            if (!soulItem.isBound(item)) continue;
            String id = soulItem.bindId(item);
            BindRecord record = store.byId(id);
            if (record == null || !record.owner.equals(player.getUniqueId())) continue;
            if (soulItem.generation(item) != record.generation) continue;
            record.state = BindRecord.State.INVENTORY;
            record.ownerName = player.getName();
            record.snapshot = SoulItem.snapshot(item);
            store.update(record);
        }
    }

    /** Recolhe itens de outro dono do inventário do jogador. */
    void confiscateScan(Player player) {
        if (hasBypass(player)) return;
        var inv = player.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (!soulItem.isBound(item)) continue;
            UUID owner = soulItem.owner(item);
            if (owner != null && !owner.equals(player.getUniqueId())) {
                inv.setItem(slot, null);
                confiscate(item, player);
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (soulItem.isBound(cursor)) {
            UUID owner = soulItem.owner(cursor);
            if (owner != null && !owner.equals(player.getUniqueId())) {
                player.setItemOnCursor(null);
                confiscate(cursor, player);
            }
        }
    }

    /** Entrega itens pendentes de morte (respawn/login). */
    void deliverPending(Player player) {
        Map<Integer, ItemStack> restore = deathRestore.remove(player.getUniqueId());
        for (BindRecord record : store.byOwner(player.getUniqueId())) {
            if (record.state != BindRecord.State.PENDING) continue;
            ItemStack item = restore != null ? restore.remove(record.slot) : null;
            if (item == null) {
                item = SoulItem.fromSnapshot(record.snapshot);
                if (item == null) continue;
                record.generation++;
                soulItem.setGeneration(item, record.generation);
            }
            int slot = record.slot;
            record.slot = -1;
            var inv = player.getInventory();
            if (slot >= 0 && slot < inv.getSize()
                    && (inv.getItem(slot) == null || inv.getItem(slot).getType() == Material.AIR)) {
                inv.setItem(slot, item);
                record.state = BindRecord.State.INVENTORY;
                record.snapshot = SoulItem.snapshot(item);
                store.update(record);
            } else {
                deliverToOwner(record, item);
            }
        }
    }

    // ---------- API ----------

    public boolean isBound(ItemStack item) { return soulItem.isBound(item); }
    public UUID ownerOf(ItemStack item) { return soulItem.owner(item); }
    public String bindIdOf(ItemStack item) { return soulItem.bindId(item); }
    public int countBound(UUID player) { return store.countByOwner(player); }
    public List<String> bindIdsOf(UUID player) {
        List<String> out = new ArrayList<>();
        for (BindRecord r : store.byOwner(player)) out.add(r.id);
        return out;
    }

    // ---------- comandos ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("vincular")) {
            if (!(sender instanceof Player player)) { sender.sendMessage(settings.message("somente-jogador")); return true; }
            if (!player.hasPermission("eterea.soulbind.use")) { msg(player, "sem-permissao"); return true; }
            menus.openBind(player);
            return true;
        }
        // /soulbind
        if (args.length == 0) {
            if (!(sender instanceof Player player)) { sender.sendMessage(settings.message("somente-jogador")); return true; }
            if (!player.hasPermission("eterea.soulbind.use")) { msg(player, "sem-permissao"); return true; }
            menus.openList(player);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "vincular" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(settings.message("somente-jogador")); return true; }
                if (!player.hasPermission("eterea.soulbind.use")) { msg(player, "sem-permissao"); return true; }
                menus.openBind(player);
            }
            case "retornar" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(settings.message("somente-jogador")); return true; }
                if (args.length < 2) { menus.openList(player); return true; }
                BindRecord record = store.byId(args[1]);
                if (record == null || !record.owner.equals(player.getUniqueId())) {
                    msg(player, "retorno-indisponivel", Map.of("estado", "?"));
                    return true;
                }
                returnItem(player, record, false);
            }
            case "desvincular" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(settings.message("somente-jogador")); return true; }
                unbindHandItem(player, false);
            }
            case "reload" -> {
                if (sender instanceof Player player && !isAdmin(player)) { msg(player, "sem-permissao"); return true; }
                boolean ok = reloadSettings();
                sender.sendMessage(settings.message(ok ? "reload-ok" : "reload-falhou"));
            }
            case "admin" -> adminCommand(sender, args);
            default -> sender.sendMessage(settings.message("uso-comando"));
        }
        return true;
    }

    private void adminCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player admin)) { sender.sendMessage(settings.message("somente-jogador")); return; }
        if (!isAdmin(admin)) { msg(admin, "sem-permissao"); return; }
        if (args.length < 2) { msg(admin, "uso-comando"); return; }
        switch (args[1].toLowerCase()) {
            case "bind" -> {
                Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : null;
                if (target == null) { msg(admin, "jogador-offline"); return; }
                adminBindFor(admin, target);
            }
            case "unbind" -> unbindHandItem(admin, true);
            case "inspecionar" -> {
                ItemStack hand = admin.getInventory().getItemInMainHand();
                if (!soulItem.isBound(hand)) { msg(admin, "nao-vinculado"); return; }
                BindRecord r = store.byId(soulItem.bindId(hand));
                msg(admin, "admin-inspecionar", Map.of(
                    "item", SoulItem.displayName(hand),
                    "dono", ownerNameOf(hand),
                    "estado", r == null ? "sem registro" : r.stateLabel(),
                    "id", soulItem.bindId(hand)));
            }
            case "retornar" -> {
                Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : null;
                if (target == null) { msg(admin, "jogador-offline"); return; }
                int returned = 0;
                for (BindRecord r : store.byOwner(target.getUniqueId())) {
                    if (r.retrievable() && returnItem(target, r, true)) returned++;
                }
                admin.sendMessage(settings.message("retorno-sucesso") + " (" + returned + ")");
            }
            case "reload" -> {
                boolean ok = reloadSettings();
                msg(admin, ok ? "reload-ok" : "reload-falhou");
            }
            default -> msg(admin, "uso-comando");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equalsIgnoreCase("soulbind")) return List.of();
        if (args.length == 1) {
            List<String> out = new ArrayList<>(List.of("vincular", "retornar", "desvincular"));
            if (sender.hasPermission("eterea.soulbind.admin")) { out.add("reload"); out.add("admin"); }
            return filter(out, args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("admin")
                && sender.hasPermission("eterea.soulbind.admin")) {
            return filter(List.of("bind", "unbind", "inspecionar", "retornar", "reload"), args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("admin")) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
            return filter(names, args[2]);
        }
        return List.of();
    }

    private List<String> filter(List<String> options, String prefix) {
        List<String> out = new ArrayList<>();
        for (String o : options) if (o.toLowerCase().startsWith(prefix.toLowerCase())) out.add(o);
        return out;
    }
}
