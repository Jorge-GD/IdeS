package ide.revision;

import java.util.List;

/**
 * El texto completo que recibe el agente por stdin: el contexto de la rama, la lista de comprobación, el formato,
 * lo que no debe decir y el diff. El llamador lo pasa por SecretRedactor antes de enviarlo.
 */
public final class RevisionPrompt {

    public record Input(
            String rama,
            String base,
            List<String> asuntos,
            List<String> ficheros,
            String java,
            String springBoot,
            String diff,
            List<String> sinRevisar,
            int maxChars) {}

    private RevisionPrompt() {}

    public static String build(Input in, String motivoReintento) {
        StringBuilder sb = new StringBuilder(in.diff().length() + 4096);
        sb.append("Eres un revisor de código. Vas a revisar los cambios de una rama antes de que se suban. ")
                .append("Solo lees: puedes abrir cualquier fichero del repositorio, no solo el diff, pero no cambias nada ")
                .append("ni ejecutas nada.\n\n");
        sb.append("## La rama\n");
        sb.append("- Rama: ").append(in.rama()).append('\n');
        sb.append("- Base: ").append(in.base()).append(" (el diff es ").append(in.base()).append("...HEAD)\n");
        if (!in.java().isBlank()) {
            sb.append("- Java: ").append(in.java()).append('\n');
        }
        if (!in.springBoot().isBlank()) {
            sb.append("- Spring Boot: ").append(in.springBoot()).append('\n');
        }
        sb.append("\nAsuntos de los commits (del más viejo al más nuevo):\n");
        for (String asunto : in.asuntos()) {
            sb.append("- ").append(asunto).append('\n');
        }
        sb.append("\nFicheros cambiados:\n");
        for (String fichero : in.ficheros()) {
            sb.append("- ").append(fichero).append('\n');
        }
        if (!in.sinRevisar().isEmpty()) {
            sb.append("\nEstos ficheros no caben en el tope de ").append(in.maxChars())
                    .append(" caracteres y su diff no va abajo; no digas nada de ellos:\n");
            for (String fichero : in.sinRevisar()) {
                sb.append("- ").append(fichero).append('\n');
            }
        }

        sb.append("\n## Qué buscar (lista cerrada)\n");
        for (RevisionRule rule : RevisionRule.values()) {
            sb.append("- ").append(rule.name()).append(" ").append(rule.nombre()).append(": ").append(rule.descripcion()).append('\n');
        }
        sb.append("\nComo mucho 10 hallazgos, los más graves primero.\n");
        sb.append("Ante la duda, no lo pongas: un hallazgo falso cuesta más que uno que falta.\n");
        sb.append("Si no encuentras nada, devuelve la lista vacía; no rellenes.\n");

        sb.append("\n## Qué no debes decir\n");
        sb.append("Ya lo mira un script: tests en rojo, cobertura, @Disabled o @Ignore añadidos, asserts quitados, tests ")
                .append("borrados, marcadores, el parent del pom y el estilo (Sonar).\n");

        sb.append("\n## Formato de la respuesta\n");
        sb.append("Termina con un objeto JSON entre una línea que diga solo ").append(RevisionResponse.START)
                .append(" y otra que diga solo ").append(RevisionResponse.END).append(":\n\n");
        sb.append(RevisionResponse.START).append('\n');
        sb.append("{\"hallazgos\":[{\"regla\":\"R1\",\"fichero\":\"src/main/java/a/B.java\",\"lado\":\"nuevo\",\"linea\":42,")
                .append("\"cita\":\"private final String url = \\\"http://x\\\";\",\"que_pasa\":\"El valor ya no sale de la configuración.\"}],")
                .append("\"falta\":\"\"}\n");
        sb.append(RevisionResponse.END).append("\n\n");
        sb.append("- regla: de R1 a R8. lado: \"nuevo\" (el código de HEAD) o \"antes\" (una línea borrada, tal como estaba en la base).\n");
        sb.append("- linea: un entero desde 1, en el fichero de ese lado.\n");
        sb.append("- cita: copia literal de esa línea o de las de al lado; al menos 6 caracteres sin contar espacios y 120 como mucho.\n");
        sb.append("- que_pasa: una frase de 1 a 300 caracteres.\n");
        sb.append("- falta: lo que te ha faltado para revisar mejor; puede ir vacío.\n");
        sb.append("Un código comprueba cada cita contra el fichero: las que no están se descartan.\n");

        sb.append("\n## El diff\n```diff\n").append(in.diff()).append("```\n");
        if (motivoReintento != null && !motivoReintento.isBlank()) {
            sb.append("\nTu respuesta anterior no vale: ").append(motivoReintento).append(". Responde entera otra vez.\n");
        }
        return sb.toString();
    }
}
