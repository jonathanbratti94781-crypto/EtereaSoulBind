package dev.eterea.soulbind;

import dev.eterea.soulbind.core.LimitPolicy;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Config + mensagens + menus parseados e validados de uma vez.
 * Reload transacional: só troca se o novo conjunto for válido.
 */
public final class Settings {

    // vínculo
    public final BigDecimal bindCost;
    public final String bindCurrency;
    public final String bindCurrencyName;
    public final long sessionSeconds;
    public final LimitPolicy limitPolicy;
    // desvincular
    public final BigDecimal unbindCost;
    public final String unbindCurrency;
    public final String unbindCurrencyName;
    public final long unbindCooldownMillis;
    // itens
    public final Set<Material> blacklist;
    public final Set<Material> whitelist;
    public final boolean blockContainerWithContent;
    public final String loreTemplate;
    public final boolean loreAtTop;
    // morte/proteções
    public final boolean keepOnDeath;
    public final boolean blockDrop;
    public final boolean onlyOwnerUses;
    public final boolean blockCraft;
    public final boolean allowAnvil;
    public final boolean allowEnchant;
    public final boolean allowSmithing;
    public final boolean allowGrindstone;
    public final boolean blockDisplay;
    public final boolean blockHopper;
    // armazenamentos permitidos
    public final Set<InventoryType> allowedTypes;
    public final List<String> allowedTitleContains;
    public final List<String> allowedHolderContains;
    public final boolean acceptTitleWithoutHolder;
    // chão/retorno
    public final boolean groundIndestructible;
    public final String protectionMark;
    public final BigDecimal returnCost;
    public final String returnCurrency;
    public final String returnCurrencyName;
    public final long returnCooldownMillis;
    // sons (null = sem som)
    public final Sound soundOpen, soundClose, soundClick, soundSuccess, soundError;

    private final Map<String, String> messages;
    public final String prefix;

    // menus crus validados
    public final YamlConfiguration menus;

    private Settings(YamlConfiguration cfg, YamlConfiguration msg, YamlConfiguration menus) {
        this.menus = menus;
        bindCost = money(cfg, "vinculo.custo");
        bindCurrency = str(cfg, "vinculo.moeda", "cash");
        bindCurrencyName = str(cfg, "vinculo.moeda-nome", bindCurrency);
        sessionSeconds = Math.max(5, cfg.getLong("vinculo.sessao-segundos", 30));

        Map<String, Integer> tiers = new HashMap<>();
        ConfigurationSection sec = cfg.getConfigurationSection("vinculo.limite-permissoes");
        if (sec != null) flattenTiers(sec, "", tiers);
        int defaultLimit = cfg.getInt("vinculo.limite-padrao", 3);
        if (defaultLimit < 0) throw new IllegalArgumentException("vinculo.limite-padrao inválido");
        limitPolicy = new LimitPolicy(defaultLimit, tiers, cfg.getBoolean("vinculo.admin-sem-limite", true));

        unbindCost = money(cfg, "desvincular.custo");
        unbindCurrency = str(cfg, "desvincular.moeda", bindCurrency);
        unbindCurrencyName = str(cfg, "desvincular.moeda-nome", unbindCurrency);
        unbindCooldownMillis = Math.max(0, cfg.getLong("desvincular.cooldown-horas", 24)) * 3_600_000L;

        blacklist = materials(cfg.getStringList("itens.blacklist"), "itens.blacklist");
        whitelist = materials(cfg.getStringList("itens.whitelist"), "itens.whitelist");
        blockContainerWithContent = cfg.getBoolean("itens.bloquear-conteiner-com-conteudo", true);
        loreTemplate = cfg.getString("itens.lore", "");
        String pos = str(cfg, "itens.lore-posicao", "fim").toLowerCase(Locale.ROOT);
        if (!pos.equals("fim") && !pos.equals("topo"))
            throw new IllegalArgumentException("itens.lore-posicao deve ser 'fim' ou 'topo'");
        loreAtTop = pos.equals("topo");

        keepOnDeath = cfg.getBoolean("morte.manter-no-inventario", true);
        blockDrop = cfg.getBoolean("protecoes.bloquear-drop-manual", true);
        onlyOwnerUses = cfg.getBoolean("protecoes.somente-dono-usa", true);
        blockCraft = cfg.getBoolean("protecoes.bloquear-craft", true);
        allowAnvil = cfg.getBoolean("protecoes.permitir-bigorna", true);
        allowEnchant = cfg.getBoolean("protecoes.permitir-encantamento", true);
        allowSmithing = cfg.getBoolean("protecoes.permitir-smithing", true);
        allowGrindstone = cfg.getBoolean("protecoes.permitir-grindstone", false);
        blockDisplay = cfg.getBoolean("protecoes.bloquear-expositores", true);
        blockHopper = cfg.getBoolean("protecoes.bloquear-funil", true);

        allowedTypes = new HashSet<>();
        for (String t : cfg.getStringList("armazenamentos-permitidos.tipos")) {
            try { allowedTypes.add(InventoryType.valueOf(t.toUpperCase(Locale.ROOT))); }
            catch (Exception e) {
                throw new IllegalArgumentException("armazenamentos-permitidos.tipos: tipo inválido '" + t + "'");
            }
        }
        allowedTitleContains = lowerList(cfg.getStringList("armazenamentos-permitidos.titulos-contem"));
        allowedHolderContains = lowerList(cfg.getStringList("armazenamentos-permitidos.holder-contem"));
        acceptTitleWithoutHolder = cfg.getBoolean("armazenamentos-permitidos.aceitar-titulo-sem-holder", false);

        groundIndestructible = cfg.getBoolean("chao.indestrutivel", true);
        protectionMark = str(cfg, "chao.marca-protecao", "eterea_soulbind");
        returnCost = money(cfg, "retorno.custo");
        returnCurrency = str(cfg, "retorno.moeda", bindCurrency);
        returnCurrencyName = str(cfg, "retorno.moeda-nome", returnCurrency);
        returnCooldownMillis = Math.max(0, cfg.getLong("retorno.cooldown-segundos", 0)) * 1000L;

        soundOpen = sound(cfg, "sons.abrir-menu");
        soundClose = sound(cfg, "sons.fechar-menu");
        soundClick = sound(cfg, "sons.clique");
        soundSuccess = sound(cfg, "sons.sucesso");
        soundError = sound(cfg, "sons.erro");

        messages = new HashMap<>();
        for (String key : msg.getKeys(false)) {
            String v = msg.getString(key);
            if (v != null) messages.put(key, v);
        }
        prefix = messages.getOrDefault("prefixo", "");

        validateMenus(menus);
    }

    public String message(String key, Map<String, String> values) {
        String raw = messages.getOrDefault(key, key);
        return Texts.color(prefix) + Texts.fill(raw, values);
    }

    public String message(String key) { return message(key, Map.of()); }

    // ---------- carga ----------

    public static Settings load(JavaPlugin plugin) {
        YamlConfiguration cfg = loadYaml(plugin, "config.yml");
        YamlConfiguration msg = loadYaml(plugin, "messages.yml");
        YamlConfiguration menus = loadYaml(plugin, "menus.yml");
        return new Settings(cfg, msg, menus);
    }

    private static YamlConfiguration loadYaml(JavaPlugin plugin, String name) {
        File file = new File(plugin.getDataFolder(), name);
        if (!file.exists()) plugin.saveResource(name, false);
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        // defaults do jar para chaves novas
        try (var in = plugin.getResource(name)) {
            if (in != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
                yaml.setDefaults(defaults);
            }
        } catch (Exception ignored) {}
        return yaml;
    }

    // ---------- validação ----------

    private void validateMenus(YamlConfiguration menus) {
        for (String menu : List.of("vincular", "lista")) {
            ConfigurationSection sec = menus.getConfigurationSection(menu);
            if (sec == null) throw new IllegalArgumentException("menus.yml: seção '" + menu + "' ausente");
            int rows = sec.getInt("linhas", 3);
            if (rows < 1 || rows > 6)
                throw new IllegalArgumentException("menus.yml " + menu + ".linhas deve ser 1-6");
            int size = rows * 9;
            for (String key : sec.getKeys(false)) {
                ConfigurationSection btn = sec.getConfigurationSection(key);
                if (btn == null) continue;
                if (btn.contains("slot")) {
                    int slot = btn.getInt("slot", -1);
                    if (slot < 0 || slot >= size)
                        throw new IllegalArgumentException("menus.yml " + menu + "." + key + ".slot fora do menu");
                }
                validateIcon(btn.getString("icone"), menu + "." + key + ".icone");
                validateIcon(btn.getString("icone-fallback"), menu + "." + key + ".icone-fallback");
            }
            for (int slot : sec.getIntegerList("slots-itens")) {
                if (slot < 0 || slot >= size)
                    throw new IllegalArgumentException("menus.yml " + menu + ".slots-itens fora do menu");
            }
        }
    }

    private void validateIcon(String icon, String path) {
        if (icon == null || icon.isBlank()) return;
        if (icon.toLowerCase(Locale.ROOT).startsWith("oraxen:")) return;
        if (Material.matchMaterial(icon) == null)
            throw new IllegalArgumentException("menus.yml " + path + ": material inválido '" + icon + "'");
    }

    /** Permissões têm ponto no nome: o YAML aninha eterea.soulbind.limit.5. */
    private static void flattenTiers(ConfigurationSection sec, String prefix,
                                     Map<String, Integer> out) {
        for (String key : sec.getKeys(false)) {
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            ConfigurationSection child = sec.getConfigurationSection(key);
            if (child != null) {
                flattenTiers(child, path, out);
            } else {
                int v = sec.getInt(key, -1);
                if (v < 0) throw new IllegalArgumentException(
                    "vinculo.limite-permissoes." + path + " inválido");
                out.put(path, v);
            }
        }
    }

    private static BigDecimal money(YamlConfiguration cfg, String path) {
        double v = cfg.getDouble(path, 0);
        if (v < 0) throw new IllegalArgumentException(path + " não pode ser negativo");
        return BigDecimal.valueOf(v);
    }

    private static String str(YamlConfiguration cfg, String path, String def) {
        String v = cfg.getString(path, def);
        return v == null || v.isBlank() ? def : v.trim();
    }

    private static Set<Material> materials(List<String> names, String path) {
        Set<Material> out = new HashSet<>();
        for (String name : names) {
            Material m = Material.matchMaterial(name);
            if (m == null) throw new IllegalArgumentException(path + ": material inválido '" + name + "'");
            out.add(m);
        }
        return out;
    }

    private static List<String> lowerList(List<String> in) {
        List<String> out = new ArrayList<>();
        for (String s : in) if (s != null && !s.isBlank()) out.add(s.toLowerCase(Locale.ROOT));
        return out;
    }

    private static Sound sound(YamlConfiguration cfg, String path) {
        String name = cfg.getString(path, "");
        if (name == null || name.isBlank()) return null;
        try {
            return Sound.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw new IllegalArgumentException(path + ": som inválido '" + name + "'");
        }
    }
}
