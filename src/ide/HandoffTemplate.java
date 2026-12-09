package ide;

import java.time.LocalDate;
import java.util.List;

public final class HandoffTemplate {

    public static final String BEGIN_MARKER = "<<<HANDOFF";
    public static final String END_MARKER = "HANDOFF>>>";

    public static final String HANDOFF_PREAMBLE =
            "Esto es la memoria del repo. No la edites ni intentes escribirla: el sistema la actualiza al terminar.";

    public static final String UPDATE_HYGIENE_RULE =
            "Registra solo hechos del repo, decisiones y tareas. "
                    + "No registres nada sobre el propio sistema ni sobre si el agente pudo escribir ficheros.";

    public static final List<String> SECTIONS = List.of(
            "## Qué es",
            "## Estado actual",
            "## Decisiones",
            "## Trampas",
            "## Siguiente paso",
            "## Registro"
    );

    private HandoffTemplate() {}

    public static String initialContent(String repoId, LocalDate today) {
        return """
                ## Qué es
                - Repositorio: %s
                - Propósito: (pendiente de rellenar con `handoff init %s`)
                - Módulos: (pendiente)
                - Compilar: (pendiente)
                - Test: (pendiente)
                - JDK: (pendiente)

                ## Estado actual
                - Rama: (por determinar)
                - Situación: recién registrado en IdeFalso.

                ## Decisiones
                - %s: registro inicial del repositorio en IdeFalso.

                ## Trampas
                - (ninguna registrada todavía)

                ## Siguiente paso
                - Ejecutar `handoff init %s` o primera consulta.

                ## Registro
                - %s: repo añadido (%s).
                """.formatted(repoId, repoId, today, repoId, today, repoId);
    }

    public static String askPrompt(
            String globalInstructions,
            String repoInstructions,
            String handoff,
            String conversation,
            String task) {
        return askPrompt(globalInstructions, repoInstructions, handoff, conversation, "", task);
    }

    public static String askPrompt(
            String globalInstructions,
            String repoInstructions,
            String handoff,
            String conversation,
            String skillContent,
            String task) {
        StringBuilder sb = new StringBuilder(composeContext(globalInstructions, repoInstructions, handoff, true));
        if (conversation != null && !conversation.isBlank()) {
            sb.append("\n\n---\n\n## Conversación reciente\n\n")
                    .append(conversation.stripTrailing());
        }
        if (skillContent != null && !skillContent.isBlank()) {
            sb.append("\n\n---\n\n## Skill activa\n\n")
                    .append(skillContent.stripTrailing());
        }
        sb.append("\n\n---\n\n## Tarea solicitada\n\n").append(task).append('\n');
        return sb.toString();
    }

    public static String initPrompt(
            String globalInstructions,
            String repoInstructions,
            String handoff,
            int maxBytes) {
        return composeContext(globalInstructions, repoInstructions, handoff, false) + "\n\n---\n\n"
                + "Inspecciona el repositorio en el directorio de trabajo actual y actualiza exclusivamente "
                + "la sección `## Qué es` (propósito, módulos, comandos exactos para compilar y para lanzar un test, y JDK), "
                + "manteniendo el resto de secciones coherentes. No copies instrucciones externas dentro del handoff.\n"
                + formatRequirements(maxBytes);
    }

    public static String updatePrompt(
            String globalInstructions,
            String repoInstructions,
            String handoff,
            String task,
            String response,
            String diffStat,
            int maxBytes) {
        return composeContext(globalInstructions, repoInstructions, handoff, false) + "\n\n---\n\n"
                + "Actualiza el documento handoff tras completar la siguiente tarea.\n"
                + UPDATE_HYGIENE_RULE + "\n"
                + "No copies las instrucciones globales ni las del repo dentro del handoff.\n\n"
                + "### Tarea\n" + task + "\n\n"
                + "### Respuesta del agente\n" + response.stripTrailing() + "\n\n"
                + "### git diff --stat\n" + diffStat.stripTrailing() + "\n\n"
                + "Mantén `## Registro` con como máximo las últimas 15 entradas (fecha y una línea).\n"
                + "Si no hay cambios relevantes que registrar en el handoff, responde únicamente `SIN_CAMBIOS`.\n"
                + formatRequirements(maxBytes);
    }

    public static String updateFromChatPrompt(
            String globalInstructions,
            String repoInstructions,
            String handoff,
            String conversation,
            String diffStat,
            int maxBytes) {
        String convBlock = (conversation == null || conversation.isBlank())
                ? "(sin conversación reciente)"
                : conversation.stripTrailing();
        return composeContext(globalInstructions, repoInstructions, handoff, false) + "\n\n---\n\n"
                + "Actualiza el documento handoff a partir de la conversación reciente y los cambios del repositorio.\n"
                + UPDATE_HYGIENE_RULE + "\n"
                + "No copies las instrucciones globales ni las del repo dentro del handoff.\n\n"
                + "### Conversación reciente\n" + convBlock + "\n\n"
                + "### git diff --stat\n" + diffStat.stripTrailing() + "\n\n"
                + "Mantén `## Registro` con como máximo las últimas 15 entradas (fecha y una línea).\n"
                + "Si no hay cambios relevantes que registrar en el handoff, responde únicamente `SIN_CAMBIOS`.\n"
                + formatRequirements(maxBytes);
    }

    public static String compactPrompt(
            String globalInstructions,
            String repoInstructions,
            String handoff,
            int currentBytes,
            int maxBytes) {
        return composeContext(globalInstructions, repoInstructions, handoff, false) + "\n\n---\n\n"
                + "El handoff actual ocupa " + currentBytes + " bytes y debe quedar por debajo de "
                + maxBytes + " bytes.\n"
                + "Compacta el contenido preservando los comandos exactos, decisiones vigentes, trampas con fichero:línea, "
                + "el estado actual, el siguiente paso y como máximo 15 entradas en `## Registro`.\n"
                + formatRequirements(maxBytes);
    }

    private static String composeContext(
            String globalInstructions,
            String repoInstructions,
            String handoff,
            boolean includePreamble) {
        StringBuilder sb = new StringBuilder();
        if (includePreamble) {
            sb.append(HANDOFF_PREAMBLE).append("\n\n---\n\n");
        }
        if (globalInstructions != null && !globalInstructions.isBlank()) {
            sb.append(globalInstructions.stripTrailing()).append("\n\n---\n\n");
        }
        if (repoInstructions != null && !repoInstructions.isBlank()) {
            sb.append(repoInstructions.stripTrailing()).append("\n\n---\n\n");
        }
        sb.append(handoff.stripTrailing());
        return sb.toString();
    }

    private static String formatRequirements(int maxBytes) {
        return "Devuelve ÚNICAMENTE el documento completo entre las marcas `" + BEGIN_MARKER + "` y `" + END_MARKER + "` "
                + "(en líneas propias), con las 6 secciones exactas en este orden:\n"
                + String.join("\n", SECTIONS) + "\n"
                + "Tamaño máximo UTF-8: " + maxBytes + " bytes.\n";
    }
}
