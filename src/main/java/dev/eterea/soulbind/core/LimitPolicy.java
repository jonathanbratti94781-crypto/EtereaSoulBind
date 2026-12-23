package dev.eterea.soulbind.core;

import java.util.Map;
import java.util.Set;

/** Limite de vínculos: padrão + tiers por permissão (vale o maior). */
public final class LimitPolicy {

    private final int defaultLimit;
    private final Map<String, Integer> permissionLimits;
    private final boolean adminUnlimited;

    public LimitPolicy(int defaultLimit, Map<String, Integer> permissionLimits, boolean adminUnlimited) {
        this.defaultLimit = Math.max(0, defaultLimit);
        this.permissionLimits = permissionLimits == null ? Map.of() : Map.copyOf(permissionLimits);
        this.adminUnlimited = adminUnlimited;
    }

    /** -1 = sem limite. */
    public int limitFor(Set<String> permissions, boolean isAdmin) {
        if (isAdmin && adminUnlimited) return -1;
        int limit = defaultLimit;
        for (var e : permissionLimits.entrySet()) {
            if (permissions.contains(e.getKey())) limit = Math.max(limit, e.getValue());
        }
        return limit;
    }

    public boolean canBind(int currentCount, Set<String> permissions, boolean isAdmin) {
        int limit = limitFor(permissions, isAdmin);
        return limit < 0 || currentCount < limit;
    }
}
