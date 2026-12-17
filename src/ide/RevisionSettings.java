package ide;

import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Lo que config.properties dice de la revisión antes del push: agente, modelo, esfuerzo, topes y tiempo.
 * Un esfuerzo escrito y vacío significa «sin opción de esfuerzo»; si la clave no está, vale medium.
 */
public record RevisionSettings(
        String agent,
        String model,
        String effort,
        int maxChars,
        int timeoutSec,
        String maxCredits) {

    public static final String DEFAULT_AGENT = "copilot";
    public static final String DEFAULT_EFFORT = "medium";
    public static final int DEFAULT_MAX_CHARS = 80_000;
    public static final int DEFAULT_TIMEOUT_SEC = 600;
    private static final Pattern CREDITS = Pattern.compile("\\d+(\\.\\d+)?");

    public static RevisionSettings from(Properties props) {
        String agent = props.getProperty("revision.agent", DEFAULT_AGENT).trim().toLowerCase(java.util.Locale.ROOT);
        String effort = props.containsKey("revision.effort")
                ? props.getProperty("revision.effort").trim()
                : DEFAULT_EFFORT;
        String credits = props.getProperty("revision.maxCredits", "").trim();
        if (!credits.isEmpty() && (!CREDITS.matcher(credits).matches() || Double.parseDouble(credits) <= 0)) {
            throw new IllegalArgumentException("revision.maxCredits debe ser un número mayor que 0: '" + credits + "'");
        }
        return new RevisionSettings(
                agent.isEmpty() ? DEFAULT_AGENT : agent,
                props.getProperty("revision.model", "").trim(),
                effort,
                positive(props.getProperty("revision.maxChars"), DEFAULT_MAX_CHARS, "revision.maxChars"),
                positive(props.getProperty("revision.timeoutSec"), DEFAULT_TIMEOUT_SEC, "revision.timeoutSec"),
                credits);
    }

    private static int positive(String raw, int fallback, String key) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value <= 0) {
                throw new IllegalArgumentException(key + " debe ser mayor que 0: " + raw);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " debe ser un entero: " + raw);
        }
    }
}
