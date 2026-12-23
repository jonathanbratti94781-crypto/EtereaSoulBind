package dev.eterea.soulbind;

import java.util.UUID;

/** Registro de um vínculo no banco. */
public final class BindRecord {

    public enum State {
        INVENTORY, // com o dono (inventário/armadura/offhand)
        STORAGE,   // ender chest / cofre próprio do dono
        GROUND,    // dropado no mundo (caminho excepcional)
        VAULT,     // cofre de retorno do plugin, aguardando resgate
        PENDING,   // morte: aguardando respawn/login para restaurar
        BROKEN     // quebrou pelo uso: vínculo encerrado
    }

    public final String id;
    public final UUID owner;
    public String ownerName;
    public State state;
    public int generation;
    public int slot; // slot de restauração na morte, -1 = nenhum
    public byte[] snapshot;
    public final long createdAt;
    public long updatedAt;

    public BindRecord(String id, UUID owner, String ownerName, State state, int generation,
                      int slot, byte[] snapshot, long createdAt, long updatedAt) {
        this.id = id;
        this.owner = owner;
        this.ownerName = ownerName;
        this.state = state;
        this.generation = generation;
        this.slot = slot;
        this.snapshot = snapshot;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public String stateLabel() {
        return switch (state) {
            case INVENTORY -> "com você";
            case STORAGE -> "no cofre/ender chest";
            case GROUND -> "no chão";
            case VAULT -> "cofre de retorno";
            case PENDING -> "aguardando retorno";
            case BROKEN -> "quebrado";
        };
    }

    public boolean retrievable() {
        return state == State.GROUND || state == State.VAULT || state == State.PENDING;
    }
}
