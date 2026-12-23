package dev.eterea.soulbind;

import dev.eterea.soulbind.core.ChargeFlow;
import org.bukkit.Bukkit;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * EtereaEconomy via ServicesManager (reflexão, softdepend).
 * withdraw recusa saldo insuficiente; sem Economy = indisponível.
 */
public final class EconomyHook {

    private final Logger log;
    private Object api;
    private Class<?> apiClass;

    public EconomyHook(Logger log) { this.log = log; }

    private Object api() {
        if (api != null) return api;
        try {
            for (Class<?> service : Bukkit.getServicesManager().getKnownServices()) {
                if (service.getName().equals("dev.eterea.economy.api.EconomyAPI")) {
                    Object found = Bukkit.getServicesManager().load(service);
                    if (found != null) {
                        apiClass = service;
                        api = found;
                        return api;
                    }
                }
            }
        } catch (Exception e) {
            log.warning("Falha ao localizar EtereaEconomy: " + e.getMessage());
        }
        return null;
    }

    public boolean available() { return api() != null; }

    public boolean hasCurrency(String currency) {
        Object a = api();
        if (a == null) return false;
        try {
            Method m = apiClass.getMethod("hasCurrency", String.class);
            return Boolean.TRUE.equals(m.invoke(a, currency));
        } catch (Exception e) {
            return false;
        }
    }

    public BigDecimal balance(UUID player, String currency) {
        Object a = api();
        if (a == null) return BigDecimal.ZERO;
        try {
            Method m = apiClass.getMethod("balance", UUID.class, String.class);
            Object v = m.invoke(a, player, currency);
            return v instanceof BigDecimal bd ? bd : BigDecimal.ZERO;
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    public boolean withdraw(UUID player, String currency, BigDecimal amount) {
        return call("withdraw", player, currency, amount);
    }

    public boolean deposit(UUID player, String currency, BigDecimal amount) {
        return call("deposit", player, currency, amount);
    }

    private boolean call(String method, UUID player, String currency, BigDecimal amount) {
        Object a = api();
        if (a == null) return false;
        try {
            Method m = apiClass.getMethod(method, UUID.class, String.class, BigDecimal.class);
            return Boolean.TRUE.equals(m.invoke(a, player, currency, amount));
        } catch (Exception e) {
            log.warning("Falha no EtereaEconomy (" + method + "): " + e.getMessage());
            return false;
        }
    }

    /** Carteira para o ChargeFlow: disponível só com Economy + moeda válida. */
    public ChargeFlow.Wallet wallet(UUID player, String currency) {
        return new ChargeFlow.Wallet() {
            public boolean withdraw(BigDecimal amount) { return EconomyHook.this.withdraw(player, currency, amount); }
            public boolean deposit(BigDecimal amount) { return EconomyHook.this.deposit(player, currency, amount); }
            public boolean available() { return EconomyHook.this.available() && hasCurrency(currency); }
        };
    }
}
