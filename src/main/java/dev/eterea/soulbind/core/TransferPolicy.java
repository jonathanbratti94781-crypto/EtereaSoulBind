package dev.eterea.soulbind.core;

/**
 * Decisão anti-transferência (sem empréstimo): onde o item vinculado
 * pode estar e quem pode mexer nele.
 */
public final class TransferPolicy {

    public enum Place {
        OWN_INVENTORY,   // inventário do próprio jogador
        ALLOWED_STORAGE, // ender chest / cofre próprio (ChestPlus)
        OTHER_CONTAINER, // baú comum, shulker, funil, fornalha...
        UNKNOWN_GUI,     // trade, leilão, loja, correio, GUI de plugin
        GROUND,          // dropado no mundo
        DISPLAY          // item frame, armor stand, dispenser
    }

    public enum Decision { ALLOW, BLOCK, CONFISCATE }

    private TransferPolicy() {}

    /**
     * Jogador mexendo num item vinculado.
     * @param isOwner  o item é dele
     * @param from     onde o item está
     * @param to       para onde iria (igual a from = só pegar/usar no lugar)
     * @param bypass   permissão de staff que ignora travas
     */
    public static Decision move(boolean isOwner, Place from, Place to, boolean bypass) {
        if (bypass) return Decision.ALLOW;
        if (!isOwner) {
            // Item de outro dono na mão/inventário de alguém: recolher.
            // Em baú/chão/display: só bloquear o acesso.
            return (from == Place.OWN_INVENTORY) ? Decision.CONFISCATE : Decision.BLOCK;
        }
        // Dono: pode mover entre inventário próprio e armazenamento
        // permitido, e recuperar de qualquer lugar para o inventário.
        if (to == Place.OWN_INVENTORY || to == Place.ALLOWED_STORAGE) return Decision.ALLOW;
        return Decision.BLOCK;
    }

    /** Usar/equipar/consumir: só o dono. */
    public static Decision use(boolean isOwner, boolean bypass) {
        if (bypass) return Decision.ALLOW;
        return isOwner ? Decision.ALLOW : Decision.BLOCK;
    }

    /** Drop manual (Q): bloqueado para todos, inclusive o dono. */
    public static Decision dropManual(boolean blockDrop, boolean bypass) {
        if (bypass || !blockDrop) return Decision.ALLOW;
        return Decision.BLOCK;
    }

    /** Pegar do chão: só o dono. */
    public static Decision pickup(boolean isOwner, boolean bypass) {
        if (bypass) return Decision.ALLOW;
        return isOwner ? Decision.ALLOW : Decision.BLOCK;
    }
}
