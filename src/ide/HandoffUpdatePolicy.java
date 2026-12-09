package ide;

import java.util.Locale;

/**
 * Politica de actualizacion automatica del handoff tras completar un ask.
 */
public enum HandoffUpdatePolicy {
    AUTO("auto"),
    SIEMPRE("siempre"),
    NUNCA("nunca");

    private final String wireName;

    HandoffUpdatePolicy(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static HandoffUpdatePolicy parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return AUTO;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "auto" -> AUTO;
            case "siempre" -> SIEMPRE;
            case "nunca" -> NUNCA;
            default -> throw new IllegalArgumentException(
                    "handoff.update invalido (use auto|siempre|nunca): " + raw);
        };
    }

    public boolean shouldUpdate(boolean noUpdate, boolean write, boolean changedDuringTask) {
        if (noUpdate) {
            return false;
        }
        return switch (this) {
            case NUNCA -> false;
            case SIEMPRE -> true;
            case AUTO -> write || changedDuringTask;
        };
    }
}
