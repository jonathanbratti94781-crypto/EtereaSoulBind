package dev.eterea.soulbind;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Placeholders:
 * %etereasoulbind_vinculados%  quantidade de itens vinculados
 * %etereasoulbind_limite%      limite do jogador (∞ = sem limite)
 * %etereasoulbind_mao_vinculado%  sim/nao para o item da mão
 * %etereasoulbind_mao_dono%    dono do item vinculado da mão
 */
public final class SoulBindExpansion extends PlaceholderExpansion {

    private final EtereaSoulBind plugin;

    SoulBindExpansion(EtereaSoulBind plugin) { this.plugin = plugin; }

    @Override public @NotNull String getIdentifier() { return "etereasoulbind"; }
    @Override public @NotNull String getAuthor() { return "BrattiMc"; }
    @Override public @NotNull String getVersion() { return plugin.getDescription().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null) return "";
        return switch (params.toLowerCase()) {
            case "vinculados" -> String.valueOf(plugin.countBound(player.getUniqueId()));
            case "limite" -> {
                if (player instanceof Player online) {
                    int limit = plugin.limitFor(online);
                    yield limit < 0 ? "∞" : String.valueOf(limit);
                }
                yield "?";
            }
            case "mao_vinculado" -> {
                if (player instanceof Player online) {
                    ItemStack hand = online.getInventory().getItemInMainHand();
                    yield plugin.isBound(hand) ? "sim" : "nao";
                }
                yield "nao";
            }
            case "mao_dono" -> {
                if (player instanceof Player online) {
                    ItemStack hand = online.getInventory().getItemInMainHand();
                    yield plugin.isBound(hand) ? plugin.ownerNameOf(hand) : "";
                }
                yield "";
            }
            default -> null;
        };
    }
}
