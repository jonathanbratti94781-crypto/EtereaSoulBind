package dev.eterea.soulbind.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Decisão de morte (keepInventory por item): quais slots guardar e
 * restaurar no respawn, e quais itens confiscar (dono é outro).
 * Slots Bukkit: 0-35 inventário/hotbar, 36-39 armadura, 40 offhand.
 */
public final class DeathPlan {

    public record BoundSlot(int slot, String bindId, UUID owner) {}

    private final Map<Integer, String> restoreSlots = new LinkedHashMap<>();
    private final Map<Integer, String> confiscateSlots = new LinkedHashMap<>();

    private DeathPlan() {}

    /**
     * @param keepInventory gamerule/evento já mantém tudo: nada a fazer
     *                      (evita duplicar), exceto confiscar item de outro dono.
     */
    public static DeathPlan plan(UUID deadPlayer, Iterable<BoundSlot> boundInInventory,
                                 boolean keepInventory, boolean keepBoundOnDeath) {
        DeathPlan plan = new DeathPlan();
        for (BoundSlot bs : boundInInventory) {
            if (!bs.owner().equals(deadPlayer)) {
                plan.confiscateSlots.put(bs.slot(), bs.bindId());
            } else if (keepBoundOnDeath && !keepInventory) {
                plan.restoreSlots.put(bs.slot(), bs.bindId());
            }
        }
        return plan;
    }

    /** slot -> bindId a remover dos drops e restaurar no mesmo slot. */
    public Map<Integer, String> restoreSlots() { return Map.copyOf(restoreSlots); }

    /** slot -> bindId de outro dono: recolher, nunca dropar nem manter. */
    public Map<Integer, String> confiscateSlots() { return Map.copyOf(confiscateSlots); }

    public boolean removesFromDrops(String bindId) {
        return restoreSlots.containsValue(bindId) || confiscateSlots.containsValue(bindId);
    }
}
