package ide;

import java.util.List;
import java.util.Map;

/**
 * Definicion inmutable de una tarea declarada en tareas.properties.
 */
public record TaskDefinition(
        String name,
        String cmd,
        String kind,
        int port,
        List<String> steps,
        String filter,
        String dir,
        List<String> defaultArgs,
        Map<String, String> env) {

    public boolean hasSteps() {
        return steps != null && !steps.isEmpty();
    }

    public boolean isBuild() {
        return "build".equals(kind);
    }

    public boolean isService() {
        return "service".equals(kind);
    }
}
