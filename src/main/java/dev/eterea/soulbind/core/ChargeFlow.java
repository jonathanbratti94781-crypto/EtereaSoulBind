package dev.eterea.soulbind.core;

import java.math.BigDecimal;
import java.util.function.BooleanSupplier;

/**
 * Fluxo de cobrança seguro: valida, cobra, aplica; se a aplicação
 * falhar depois da cobrança, reembolsa automaticamente.
 * Sucesso só é reportado depois de aplicar.
 */
public final class ChargeFlow {

    public interface Wallet {
        /** Saque que recusa saldo insuficiente. false = não cobrou nada. */
        boolean withdraw(BigDecimal amount);
        /** Devolução (reembolso). */
        boolean deposit(BigDecimal amount);
        /** Economia disponível? Sem economia e custo > 0 = fail-closed. */
        boolean available();
    }

    public enum Result {
        SUCCESS,          // cobrou (ou era grátis) e aplicou
        NO_FUNDS,         // saldo insuficiente, nada cobrado
        ECONOMY_DOWN,     // custo > 0 sem economia: recusado sem cobrar
        FAILED_REFUNDED,  // aplicação falhou, valor devolvido
        FAILED_REFUND_ERROR // aplicação falhou E reembolso falhou (logar!)
    }

    private ChargeFlow() {}

    public static Result execute(BigDecimal cost, Wallet wallet, BooleanSupplier apply) {
        if (cost == null || cost.signum() <= 0) {
            return apply.getAsBoolean() ? Result.SUCCESS : Result.FAILED_REFUNDED;
        }
        if (wallet == null || !wallet.available()) return Result.ECONOMY_DOWN;
        if (!wallet.withdraw(cost)) return Result.NO_FUNDS;
        boolean applied;
        try {
            applied = apply.getAsBoolean();
        } catch (RuntimeException e) {
            applied = false;
        }
        if (applied) return Result.SUCCESS;
        return wallet.deposit(cost) ? Result.FAILED_REFUNDED : Result.FAILED_REFUND_ERROR;
    }
}
