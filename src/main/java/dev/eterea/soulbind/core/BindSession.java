package dev.eterea.soulbind.core;

import java.util.UUID;

/**
 * Sessão interna de confirmação do menu: trava o item da mão por
 * fingerprint, sem permissão temporária. Trocar o item entre os
 * estágios invalida a sessão.
 */
public final class BindSession {

    public enum Stage { EXPLAIN, CONFIRM, FINAL }

    private final UUID player;
    private final String fingerprint;
    private final long expiresAtMillis;
    private Stage stage = Stage.EXPLAIN;

    public BindSession(UUID player, String fingerprint, long nowMillis, long ttlMillis) {
        this.player = player;
        this.fingerprint = fingerprint;
        this.expiresAtMillis = nowMillis + ttlMillis;
    }

    public UUID player() { return player; }
    public Stage stage() { return stage; }

    public boolean expired(long nowMillis) { return nowMillis > expiresAtMillis; }

    /** O item atual da mão ainda é exatamente o da sessão? */
    public boolean matches(String currentFingerprint) {
        return fingerprint != null && fingerprint.equals(currentFingerprint);
    }

    public boolean valid(UUID who, String currentFingerprint, long nowMillis) {
        return player.equals(who) && !expired(nowMillis) && matches(currentFingerprint);
    }

    /** Avança de estágio; retorna false se já estava no final. */
    public boolean advance() {
        return switch (stage) {
            case EXPLAIN -> { stage = Stage.CONFIRM; yield true; }
            case CONFIRM -> { stage = Stage.FINAL; yield true; }
            case FINAL -> false;
        };
    }
}
