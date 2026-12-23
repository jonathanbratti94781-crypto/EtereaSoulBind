package dev.eterea.soulbind;

import dev.eterea.soulbind.core.DeathPlan;
import dev.eterea.soulbind.core.TransferPolicy;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseArmorEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class Listeners implements Listener {

    private final EtereaSoulBind plugin;

    Listeners(EtereaSoulBind plugin) { this.plugin = plugin; }

    private Settings settings() { return plugin.settings(); }
    private SoulItem soul() { return plugin.soulItem(); }

    // ---------- morte / respawn ----------

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        var inv = player.getInventory();
        ItemStack[] contents = inv.getContents(); // 0-35, 36-39 armadura, 40 offhand
        List<DeathPlan.BoundSlot> bound = new ArrayList<>();
        Map<String, ItemStack> byId = new HashMap<>();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (!soul().isBound(item)) continue;
            UUID owner = soul().owner(item);
            if (owner == null) continue;
            bound.add(new DeathPlan.BoundSlot(slot, soul().bindId(item), owner));
            byId.put(soul().bindId(item), item);
        }
        if (bound.isEmpty()) return;

        DeathPlan plan = DeathPlan.plan(player.getUniqueId(), bound,
            event.getKeepInventory(), settings().keepOnDeath);

        // tira dos drops tudo que o plano guarda/confisca
        event.getDrops().removeIf(drop -> soul().isBound(drop)
            && plan.removesFromDrops(soul().bindId(drop)));

        Map<Integer, ItemStack> restore = new HashMap<>();
        for (var e : plan.restoreSlots().entrySet()) {
            ItemStack item = byId.get(e.getValue());
            if (item == null) continue;
            restore.put(e.getKey(), item.clone());
            BindRecord record = plugin.store().byId(e.getValue());
            if (record != null) {
                record.state = BindRecord.State.PENDING;
                record.slot = e.getKey();
                record.snapshot = SoulItem.snapshot(item);
                plugin.store().update(record);
            }
        }
        if (!restore.isEmpty()) plugin.deathRestore.put(player.getUniqueId(), restore);

        for (var e : plan.confiscateSlots().entrySet()) {
            ItemStack item = byId.get(e.getValue());
            if (item != null) plugin.confiscate(item.clone(), player);
        }
        plugin.sessions.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        plugin.deliverPending(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.confiscateScan(player);
        plugin.deliverPending(player);
        plugin.syncInventory(player);
        long vault = plugin.store().byOwner(player.getUniqueId()).stream()
            .filter(r -> r.state == BindRecord.State.VAULT).count();
        if (vault > 0) plugin.msg(player, "retorno-cofre");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.syncInventory(event.getPlayer());
        plugin.sessions.remove(event.getPlayer().getUniqueId());
    }

    // ---------- drop / pickup / chão ----------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        ItemStack item = event.getItemDrop().getItemStack();
        if (!soul().isBound(item)) return;
        if (TransferPolicy.dropManual(settings().blockDrop,
                plugin.hasBypass(event.getPlayer())) == TransferPolicy.Decision.BLOCK) {
            event.setCancelled(true);
            plugin.msg(event.getPlayer(), "drop-bloqueado");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onItemSpawn(ItemSpawnEvent event) {
        Item entity = event.getEntity();
        ItemStack item = entity.getItemStack();
        if (!soul().isBound(item)) return;
        BindRecord record = plugin.store().byId(soul().bindId(item));
        if (record == null || soul().generation(item) != record.generation) {
            entity.remove(); // cópia antiga/sem registro não circula
            return;
        }
        protectGroundEntity(entity);
        record.state = BindRecord.State.GROUND;
        record.snapshot = SoulItem.snapshot(item);
        plugin.store().update(record);
    }

    private void protectGroundEntity(Item entity) {
        if (!settings().groundIndestructible) return;
        entity.setInvulnerable(true);
        entity.setUnlimitedLifetime(true);
        entity.setMetadata(settings().protectionMark,
            new FixedMetadataValue(plugin, true));
        entity.addScoreboardTag(settings().protectionMark);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        ItemStack item = event.getItem().getItemStack();
        if (!soul().isBound(item)) return;
        if (!(event.getEntity() instanceof Player player)) {
            event.setCancelled(true); // mob nunca pega
            return;
        }
        UUID owner = soul().owner(item);
        boolean isOwner = player.getUniqueId().equals(owner);
        if (TransferPolicy.pickup(isOwner, plugin.hasBypass(player))
                == TransferPolicy.Decision.BLOCK) {
            event.setCancelled(true);
            plugin.msg(player, "pickup-bloqueado");
            return;
        }
        BindRecord record = plugin.store().byId(soul().bindId(item));
        if (record != null && soul().generation(item) == record.generation) {
            record.state = BindRecord.State.INVENTORY;
            plugin.store().update(record);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onItemDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Item entity)) return;
        if (!soul().isBound(entity.getItemStack())) return;
        if (!settings().groundIndestructible) return;
        event.setCancelled(true);
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            // void não tem chão para voltar: vai pro cofre de retorno
            BindRecord record = plugin.store().byId(soul().bindId(entity.getItemStack()));
            ItemStack item = entity.getItemStack().clone();
            entity.remove();
            if (record != null) plugin.deliverToOwner(record, item);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onItemCombust(EntityCombustEvent event) {
        if (event.getEntity() instanceof Item entity
                && soul().isBound(entity.getItemStack())
                && settings().groundIndestructible) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onItemDespawn(ItemDespawnEvent event) {
        if (soul().isBound(event.getEntity().getItemStack())
                && settings().groundIndestructible) {
            event.setCancelled(true);
            protectGroundEntity(event.getEntity());
        }
    }

    // ---------- uso por outro jogador ----------

    private boolean blockedUse(Player player, ItemStack item) {
        if (!settings().onlyOwnerUses || !soul().isBound(item)) return false;
        UUID owner = soul().owner(item);
        boolean isOwner = player.getUniqueId().equals(owner);
        if (TransferPolicy.use(isOwner, plugin.hasBypass(player))
                == TransferPolicy.Decision.BLOCK) {
            plugin.msg(player, "uso-bloqueado", Map.of("dono", plugin.ownerNameOf(item)));
            plugin.confiscateScan(player);
            return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (item != null && soul().isBound(item)) {
            if (blockedUse(player, item)) { event.setCancelled(true); return; }
            // colocar bloco vinculado no mundo = transferência
            if (event.getAction() == Action.RIGHT_CLICK_BLOCK
                    && item.getType().isBlock() && !plugin.hasBypass(player)) {
                Block clicked = event.getClickedBlock();
                if (clicked != null && !clicked.getType().isInteractable()) {
                    event.setCancelled(true);
                    plugin.msg(player, "transferencia-bloqueada");
                    return;
                }
            }
            // lectern/jukebox guardam o item
            if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
                Material type = event.getClickedBlock().getType();
                if ((type == Material.LECTERN || type == Material.JUKEBOX)
                        && !plugin.hasBypass(player)) {
                    event.setCancelled(true);
                    plugin.msg(player, "transferencia-bloqueada");
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (blockedUse(event.getPlayer(), event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onShootBow(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player player
                && blockedUse(player, event.getBow())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.FISHING) {
            ItemStack rod = event.getPlayer().getInventory().getItemInMainHand();
            if (blockedUse(event.getPlayer(), rod)) event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (blockedUse(event.getPlayer(), event.getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (blockedUse(event.getPlayer(), event.getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(PlayerItemBreakEvent event) {
        ItemStack broken = event.getBrokenItem();
        if (!soul().isBound(broken)) return;
        String bindId = soul().bindId(broken);
        BindRecord record = plugin.store().byId(bindId);
        if (record != null && record.owner.equals(event.getPlayer().getUniqueId())) {
            plugin.store().delete(bindId);
            plugin.msg(event.getPlayer(), "item-quebrou",
                Map.of("item", SoulItem.displayName(broken)));
        }
    }

    // ---------- expositores / funil / dispenser ----------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (event.getRightClicked() instanceof ItemFrame frame) {
            ItemStack inFrame = frame.getItem();
            if (soul().isBound(inFrame)
                    && !player.getUniqueId().equals(soul().owner(inFrame))
                    && !plugin.hasBypass(player)) {
                event.setCancelled(true);
                plugin.msg(player, "uso-bloqueado", Map.of("dono", plugin.ownerNameOf(inFrame)));
                return;
            }
            if (settings().blockDisplay && soul().isBound(hand) && !plugin.hasBypass(player)) {
                event.setCancelled(true);
                plugin.msg(player, "transferencia-bloqueada");
            }
        }
        if (event.getRightClicked() instanceof ArmorStand
                && settings().blockDisplay && soul().isBound(hand)
                && !plugin.hasBypass(player)) {
            event.setCancelled(true);
            plugin.msg(player, "transferencia-bloqueada");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        Player player = event.getPlayer();
        ItemStack hand = event.getPlayerItem();
        ItemStack stand = event.getArmorStandItem();
        if (soul().isBound(stand)
                && player.getUniqueId().equals(soul().owner(stand))
                && (hand == null || hand.getType() == Material.AIR)) {
            return; // dono recuperando o próprio item
        }
        if ((soul().isBound(hand) || soul().isBound(stand))
                && settings().blockDisplay && !plugin.hasBypass(player)) {
            event.setCancelled(true);
            plugin.msg(player, "transferencia-bloqueada");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDispenseArmor(BlockDispenseArmorEvent event) {
        if (soul().isBound(event.getItem()) && settings().blockDisplay) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHopperPickup(InventoryPickupItemEvent event) {
        if (settings().blockHopper && soul().isBound(event.getItem().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHopperMove(InventoryMoveItemEvent event) {
        if (settings().blockHopper && soul().isBound(event.getItem())) {
            event.setCancelled(true);
        }
    }

    // ---------- craft / modificações ----------

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!settings().blockCraft) return;
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (soul().isBound(item)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!settings().blockCraft) return;
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (soul().isBound(item)) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player) {
                    plugin.msg(player, "craft-bloqueado");
                }
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        ItemStack[] contents = event.getInventory().getContents();
        ItemStack first = contents.length > 0 ? contents[0] : null;
        ItemStack second = contents.length > 1 ? contents[1] : null;
        if (soul().isBound(second)) { event.setResult(null); return; }
        if (!soul().isBound(first)) return;
        if (!settings().allowAnvil) { event.setResult(null); return; }
        ItemStack result = event.getResult();
        if (result != null && result.getType() != Material.AIR) {
            ItemStack fixed = result.clone();
            soul().copyIdentity(first, fixed, settings(), plugin.ownerNameOf(first));
            event.setResult(fixed);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        ItemStack[] contents = event.getInventory().getContents();
        ItemStack base = contents.length > 1 ? contents[1] : null;
        for (int i = 0; i < contents.length; i++) {
            if (i != 1 && soul().isBound(contents[i])) { event.setResult(null); return; }
        }
        if (!soul().isBound(base)) return;
        if (!settings().allowSmithing) { event.setResult(null); return; }
        ItemStack result = event.getResult();
        if (result != null && result.getType() != Material.AIR) {
            ItemStack fixed = result.clone();
            soul().copyIdentity(base, fixed, settings(), plugin.ownerNameOf(base));
            event.setResult(fixed);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareGrindstone(PrepareGrindstoneEvent event) {
        if (settings().allowGrindstone) return;
        for (ItemStack item : event.getInventory().getContents()) {
            if (soul().isBound(item)) { event.setResult(null); return; }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEnchant(org.bukkit.event.enchantment.EnchantItemEvent event) {
        if (!soul().isBound(event.getItem())) return;
        if (!settings().allowEnchant
                || !event.getEnchanter().getUniqueId().equals(soul().owner(event.getItem()))) {
            event.setCancelled(true);
            plugin.msg(event.getEnchanter(), "modificacao-bloqueada");
            return;
        }
        Player player = event.getEnchanter();
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.syncInventory(player));
    }

    // ---------- inventários: anti-transferência ----------

    private TransferPolicy.Place placeOf(Inventory top, org.bukkit.inventory.InventoryView view) {
        if (settings().allowedTypes.contains(top.getType())) {
            return TransferPolicy.Place.ALLOWED_STORAGE;
        }
        String holderClass = top.getHolder() == null ? ""
            : top.getHolder().getClass().getName().toLowerCase(Locale.ROOT);
        String title = PlainTextComponentSerializer.plainText()
            .serialize(view.title()).toLowerCase(Locale.ROOT);
        boolean holderMatch = settings().allowedHolderContains.stream()
            .anyMatch(holderClass::contains);
        boolean titleMatch = settings().allowedTitleContains.stream()
            .anyMatch(title::contains);
        if (holderMatch && (titleMatch || settings().allowedTitleContains.isEmpty()
                || settings().acceptTitleWithoutHolder)) {
            return TransferPolicy.Place.ALLOWED_STORAGE;
        }
        if (titleMatch && settings().acceptTitleWithoutHolder) {
            return TransferPolicy.Place.ALLOWED_STORAGE;
        }
        // Inventário de plugin desconhecido = GUI (trade/loja/leilão...)
        if (top.getHolder() != null
                && !top.getHolder().getClass().getName().startsWith("org.bukkit")) {
            return TransferPolicy.Place.UNKNOWN_GUI;
        }
        return TransferPolicy.Place.OTHER_CONTAINER;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof Menus.MenuHolder) return;
        TransferPolicy.Place place = placeOf(top, event.getView());
        ItemStack[] contents = top.getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (!soul().isBound(item)) continue;
            BindRecord record = plugin.store().byId(soul().bindId(item));
            if (record == null || soul().generation(item) != record.generation) {
                top.setItem(slot, null);
                continue;
            }
            boolean isOwner = player.getUniqueId().equals(record.owner);
            if (isOwner && place == TransferPolicy.Place.ALLOWED_STORAGE) {
                record.state = BindRecord.State.STORAGE;
                record.snapshot = SoulItem.snapshot(item);
                plugin.store().update(record);
            } else if (!isOwner && place != TransferPolicy.Place.ALLOWED_STORAGE
                    && !plugin.hasBypass(player)) {
                top.setItem(slot, null);
                plugin.confiscate(item, player);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof Menus.MenuHolder holder) {
            if (holder.menu.equals("vincular")) {
                // fecha sem concluir: sessão morre (ESC fecha uma vez)
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (!(player.getOpenInventory().getTopInventory().getHolder()
                            instanceof Menus.MenuHolder)) {
                        plugin.sessions.remove(player.getUniqueId());
                    }
                });
            }
            return;
        }
        TransferPolicy.Place place = placeOf(top, event.getView());
        if (place == TransferPolicy.Place.ALLOWED_STORAGE) {
            for (ItemStack item : top.getContents()) {
                if (!soul().isBound(item)) continue;
                BindRecord record = plugin.store().byId(soul().bindId(item));
                if (record != null && record.owner.equals(player.getUniqueId())
                        && soul().generation(item) == record.generation) {
                    record.state = BindRecord.State.STORAGE;
                    record.snapshot = SoulItem.snapshot(item);
                    plugin.store().update(record);
                }
            }
        }
        plugin.syncInventory(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof Menus.MenuHolder) {
            plugin.menus().handleClick(player, event);
            return;
        }
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack hotbar = null;
        if (event.getClick() == org.bukkit.event.inventory.ClickType.NUMBER_KEY
                && event.getHotbarButton() >= 0) {
            hotbar = player.getInventory().getItem(event.getHotbarButton());
        }
        boolean anyBound = soul().isBound(current) || soul().isBound(cursor) || soul().isBound(hotbar);
        if (!anyBound) return;
        if (plugin.hasBypass(player)) return;

        boolean clickedTop = event.getClickedInventory() != null
            && event.getClickedInventory().equals(top)
            && top.getType() != InventoryType.CRAFTING;
        TransferPolicy.Place topPlace = placeOf(top, event.getView());
        TransferPolicy.Place clickedPlace = clickedTop
            ? topPlace : TransferPolicy.Place.OWN_INVENTORY;
        InventoryAction action = event.getAction();

        // cópia antiga/sem registro: some na hora
        for (ItemStack item : new ItemStack[]{current, cursor, hotbar}) {
            if (!soul().isBound(item)) continue;
            BindRecord record = plugin.store().byId(soul().bindId(item));
            if (record == null || soul().generation(item) != record.generation) {
                event.setCancelled(true);
                plugin.confiscateScan(player);
                if (item == current && event.getClickedInventory() != null) {
                    event.getClickedInventory().setItem(event.getSlot(), null);
                }
                if (item == cursor) player.setItemOnCursor(null);
                return;
            }
        }

        // item de outro dono com o jogador: confisca
        for (ItemStack item : new ItemStack[]{current, cursor, hotbar}) {
            if (!soul().isBound(item)) continue;
            UUID owner = soul().owner(item);
            if (owner != null && !owner.equals(player.getUniqueId())) {
                boolean inOwnHands = item == cursor || item == hotbar
                    || clickedPlace == TransferPolicy.Place.OWN_INVENTORY;
                event.setCancelled(true);
                if (inOwnHands || clickedPlace != TransferPolicy.Place.ALLOWED_STORAGE) {
                    if (item == current && event.getClickedInventory() != null) {
                        event.getClickedInventory().setItem(event.getSlot(), null);
                    }
                    if (item == cursor) player.setItemOnCursor(null);
                    if (item == hotbar) {
                        player.getInventory().setItem(event.getHotbarButton(), null);
                    }
                    plugin.confiscate(item.clone(), player);
                } else {
                    plugin.msg(player, "uso-bloqueado",
                        Map.of("dono", plugin.ownerNameOf(item)));
                }
                return;
            }
        }

        // daqui pra frente é item do próprio dono
        if (action == InventoryAction.CLONE_STACK) {
            event.setCancelled(true);
            return;
        }
        if (action == InventoryAction.DROP_ALL_CURSOR || action == InventoryAction.DROP_ONE_CURSOR
                || action == InventoryAction.DROP_ALL_SLOT || action == InventoryAction.DROP_ONE_SLOT) {
            if (settings().blockDrop) {
                event.setCancelled(true);
                plugin.msg(player, "drop-bloqueado");
            }
            return;
        }

        // destino do movimento
        TransferPolicy.Place destination;
        boolean movingBound;
        switch (action) {
            case MOVE_TO_OTHER_INVENTORY -> {
                movingBound = soul().isBound(current);
                destination = clickedTop ? TransferPolicy.Place.OWN_INVENTORY : topPlace;
                if (top.getType() == InventoryType.CRAFTING) {
                    destination = TransferPolicy.Place.OWN_INVENTORY;
                }
            }
            case PLACE_ALL, PLACE_ONE, PLACE_SOME, SWAP_WITH_CURSOR -> {
                movingBound = soul().isBound(cursor);
                destination = clickedPlace;
            }
            case HOTBAR_SWAP, HOTBAR_MOVE_AND_READD -> {
                movingBound = soul().isBound(hotbar) || soul().isBound(current);
                destination = clickedPlace;
            }
            default -> {
                // pegar para o cursor / coletar: destino é a mão do dono
                movingBound = soul().isBound(current) || soul().isBound(cursor);
                destination = TransferPolicy.Place.OWN_INVENTORY;
            }
        }
        if (!movingBound) return;
        TransferPolicy.Decision decision = TransferPolicy.move(
            true, clickedPlace, destination, false);
        if (decision == TransferPolicy.Decision.BLOCK) {
            event.setCancelled(true);
            plugin.msg(player, "transferencia-bloqueada");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ItemStack dragged = event.getOldCursor();
        if (!soul().isBound(dragged)) return;
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof Menus.MenuHolder) {
            event.setCancelled(true);
            return;
        }
        if (plugin.hasBypass(player)) return;
        UUID owner = soul().owner(dragged);
        if (owner != null && !owner.equals(player.getUniqueId())) {
            event.setCancelled(true);
            player.setItemOnCursor(null);
            plugin.confiscate(dragged.clone(), player);
            return;
        }
        TransferPolicy.Place topPlace = placeOf(top, event.getView());
        if (topPlace == TransferPolicy.Place.ALLOWED_STORAGE
                || top.getType() == InventoryType.CRAFTING) return;
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < top.getSize()) {
                event.setCancelled(true);
                plugin.msg(player, "transferencia-bloqueada");
                return;
            }
        }
    }
}
