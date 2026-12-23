package dev.eterea.soulbind.api;

import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * API pública do EtereaSoulBind (via ServicesManager do Bukkit).
 * Uso apenas na thread principal.
 */
public interface SoulBindAPI {

    /** O item está vinculado? */
    boolean isBound(ItemStack item);

    /** UUID do dono do item vinculado, ou null. */
    UUID ownerOf(ItemStack item);

    /** ID único do vínculo do item, ou null. */
    String bindIdOf(ItemStack item);

    /** Quantidade de itens vinculados do jogador. */
    int countBound(UUID player);

    /** IDs dos vínculos do jogador. */
    List<String> bindIdsOf(UUID player);
}
