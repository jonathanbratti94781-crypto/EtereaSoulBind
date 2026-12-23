package dev.eterea.soulbind.core;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CoreTest {

    // ---------- ChargeFlow: cobrança / reembolso ----------

    static final class FakeWallet implements ChargeFlow.Wallet {
        BigDecimal balance;
        boolean down;
        boolean depositFails;
        FakeWallet(String balance) { this.balance = new BigDecimal(balance); }
        public boolean withdraw(BigDecimal amount) {
            if (balance.compareTo(amount) < 0) return false;
            balance = balance.subtract(amount);
            return true;
        }
        public boolean deposit(BigDecimal amount) {
            if (depositFails) return false;
            balance = balance.add(amount);
            return true;
        }
        public boolean available() { return !down; }
    }

    @Test
    void cobraEAplica() {
        var wallet = new FakeWallet("10");
        var r = ChargeFlow.execute(new BigDecimal("2"), wallet, () -> true);
        assertEquals(ChargeFlow.Result.SUCCESS, r);
        assertEquals(new BigDecimal("8"), wallet.balance);
    }

    @Test
    void semSaldoNaoCobraNemAplica() {
        var wallet = new FakeWallet("1");
        AtomicInteger applied = new AtomicInteger();
        var r = ChargeFlow.execute(new BigDecimal("2"), wallet,
            () -> { applied.incrementAndGet(); return true; });
        assertEquals(ChargeFlow.Result.NO_FUNDS, r);
        assertEquals(new BigDecimal("1"), wallet.balance);
        assertEquals(0, applied.get());
    }

    @Test
    void falhaDepoisDaCobrancaReembolsa() {
        var wallet = new FakeWallet("10");
        var r = ChargeFlow.execute(new BigDecimal("2"), wallet, () -> false);
        assertEquals(ChargeFlow.Result.FAILED_REFUNDED, r);
        assertEquals(new BigDecimal("10"), wallet.balance);
    }

    @Test
    void excecaoNaAplicacaoReembolsa() {
        var wallet = new FakeWallet("10");
        var r = ChargeFlow.execute(new BigDecimal("2"), wallet,
            () -> { throw new IllegalStateException("boom"); });
        assertEquals(ChargeFlow.Result.FAILED_REFUNDED, r);
        assertEquals(new BigDecimal("10"), wallet.balance);
    }

    @Test
    void semEconomiaComCustoRecusaFailClosed() {
        var wallet = new FakeWallet("10");
        wallet.down = true;
        AtomicInteger applied = new AtomicInteger();
        var r = ChargeFlow.execute(new BigDecimal("2"), wallet,
            () -> { applied.incrementAndGet(); return true; });
        assertEquals(ChargeFlow.Result.ECONOMY_DOWN, r);
        assertEquals(new BigDecimal("10"), wallet.balance);
        assertEquals(0, applied.get());
    }

    @Test
    void gratisNaoExigeEconomia() {
        var r = ChargeFlow.execute(BigDecimal.ZERO, null, () -> true);
        assertEquals(ChargeFlow.Result.SUCCESS, r);
    }

    // ---------- BindSession ----------

    @Test
    void sessaoTravaItemEExpira() {
        UUID p = UUID.randomUUID();
        var s = new BindSession(p, "abc", 1_000, 30_000);
        assertTrue(s.valid(p, "abc", 2_000));
        assertFalse(s.valid(p, "outro-item", 2_000)); // trocou a mão
        assertFalse(s.valid(UUID.randomUUID(), "abc", 2_000));
        assertFalse(s.valid(p, "abc", 31_001)); // expirou
        assertEquals(BindSession.Stage.EXPLAIN, s.stage());
        assertTrue(s.advance());
        assertEquals(BindSession.Stage.CONFIRM, s.stage());
        assertTrue(s.advance());
        assertEquals(BindSession.Stage.FINAL, s.stage());
        assertFalse(s.advance());
    }

    // ---------- LimitPolicy ----------

    @Test
    void limitePadraoETiers() {
        var policy = new LimitPolicy(3,
            Map.of("eterea.soulbind.limit.5", 5, "eterea.soulbind.limit.10", 10), true);
        assertEquals(3, policy.limitFor(Set.of(), false));
        assertEquals(5, policy.limitFor(Set.of("eterea.soulbind.limit.5"), false));
        assertEquals(10, policy.limitFor(
            Set.of("eterea.soulbind.limit.5", "eterea.soulbind.limit.10"), false));
        assertEquals(-1, policy.limitFor(Set.of(), true));
        assertTrue(policy.canBind(2, Set.of(), false));
        assertFalse(policy.canBind(3, Set.of(), false));
        assertTrue(policy.canBind(999, Set.of(), true));
    }

    // ---------- DeathPlan ----------

    @Test
    void morteGuardaNosMesmosSlotsSemKeepInventory() {
        UUID dono = UUID.randomUUID();
        var slots = List.of(
            new DeathPlan.BoundSlot(0, "a", dono),     // hotbar
            new DeathPlan.BoundSlot(36, "b", dono),    // botas
            new DeathPlan.BoundSlot(40, "c", dono));   // offhand
        var plan = DeathPlan.plan(dono, slots, false, true);
        assertEquals(Map.of(0, "a", 36, "b", 40, "c"), plan.restoreSlots());
        assertTrue(plan.confiscateSlots().isEmpty());
        assertTrue(plan.removesFromDrops("b"));
    }

    @Test
    void morteComKeepInventoryNaoDuplica() {
        UUID dono = UUID.randomUUID();
        var plan = DeathPlan.plan(dono,
            List.of(new DeathPlan.BoundSlot(0, "a", dono)), true, true);
        assertTrue(plan.restoreSlots().isEmpty()); // gamerule já mantém
        assertFalse(plan.removesFromDrops("a"));
    }

    @Test
    void morteConfiscaItemDeOutroDono() {
        UUID morto = UUID.randomUUID();
        UUID outro = UUID.randomUUID();
        var plan = DeathPlan.plan(morto, List.of(
            new DeathPlan.BoundSlot(1, "meu", morto),
            new DeathPlan.BoundSlot(2, "dele", outro)), false, true);
        assertEquals(Map.of(1, "meu"), plan.restoreSlots());
        assertEquals(Map.of(2, "dele"), plan.confiscateSlots());
        assertTrue(plan.removesFromDrops("dele"));
    }

    // ---------- TransferPolicy ----------

    @Test
    void donoMoveEntreInventarioECofre() {
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.move(
            true, TransferPolicy.Place.OWN_INVENTORY, TransferPolicy.Place.ALLOWED_STORAGE, false));
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.move(
            true, TransferPolicy.Place.ALLOWED_STORAGE, TransferPolicy.Place.OWN_INVENTORY, false));
        // recuperar de baú comum para o inventário é permitido
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.move(
            true, TransferPolicy.Place.OTHER_CONTAINER, TransferPolicy.Place.OWN_INVENTORY, false));
    }

    @Test
    void donoNaoTransfereParaBauComumNemGui() {
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.move(
            true, TransferPolicy.Place.OWN_INVENTORY, TransferPolicy.Place.OTHER_CONTAINER, false));
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.move(
            true, TransferPolicy.Place.OWN_INVENTORY, TransferPolicy.Place.UNKNOWN_GUI, false));
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.move(
            true, TransferPolicy.Place.OWN_INVENTORY, TransferPolicy.Place.DISPLAY, false));
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.move(
            true, TransferPolicy.Place.OWN_INVENTORY, TransferPolicy.Place.GROUND, false));
    }

    @Test
    void outroJogadorConfiscaOuBloqueia() {
        assertEquals(TransferPolicy.Decision.CONFISCATE, TransferPolicy.move(
            false, TransferPolicy.Place.OWN_INVENTORY, TransferPolicy.Place.OWN_INVENTORY, false));
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.move(
            false, TransferPolicy.Place.OTHER_CONTAINER, TransferPolicy.Place.OWN_INVENTORY, false));
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.use(false, false));
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.pickup(false, false));
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.use(true, false));
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.pickup(true, false));
    }

    @Test
    void dropManualBloqueadoEBypass() {
        assertEquals(TransferPolicy.Decision.BLOCK, TransferPolicy.dropManual(true, false));
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.dropManual(false, false));
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.dropManual(true, true));
        assertEquals(TransferPolicy.Decision.ALLOW, TransferPolicy.move(
            false, TransferPolicy.Place.OWN_INVENTORY, TransferPolicy.Place.OTHER_CONTAINER, true));
    }
}
