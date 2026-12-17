package ide.revision;

import ide.AgentProfile;
import ide.CommandLine;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * La llamada de la revisión se construye desde cero, con lista blanca. Del comando del agente solo pasa el ejecutable (y lo
 * que no es una opción larga: los argumentos del lanzador, como «java -cp x Clase»). De agent.args.base, de
 * agent.args.readonly y de las opciones largas del comando solo pasan las restricciones (--deny-tool=*, --disable-*,
 * --no-custom-instructions) y el tope de créditos si es un número. Todo lo demás se quita y se apunta, para que el
 * resultado lo diga. La llamada siempre lleva las negaciones de solo lectura, el formato JSON y --model con ese literal.
 */
final class RevisionArgs {

    /** Lo que ya pone la revisión: si viene escrito, se quita sin avisar. */
    private static final Set<String> PUESTAS = Set.of("--no-ask-user", "--no-auto-update", "-s", "--silent", "--output-format");
    /** Opciones largas que llevan un valor aparte: el valor se quita con la opción. */
    private static final Set<String> CON_VALOR = Set.of("--output-format", "--model", "--allow-tool", "--deny-tool", "--allow-url",
            "--deny-url", "--add-dir", "--agent", "--reasoning-effort", "--additional-mcp-config", "--add-github-mcp-tool",
            "--add-github-mcp-toolset", "--max-ai-credits", "--config-dir", "--log-dir", "--log-level", "--share");
    private static final Pattern CREDITOS = Pattern.compile("\\d+(\\.\\d+)?");
    private static final String TOPE = "--max-ai-credits";
    private static final String SIN_INSTRUCCIONES = "--no-custom-instructions";

    /** El perfil de la llamada, el tope de créditos que lleva (vacío si ninguno) y lo que se quitó. */
    record Llamada(AgentProfile perfil, String tope, List<String> ignoradas) {}

    private RevisionArgs() {}

    /** copilot: tope es revision.maxCredits; vacío deja el que traiga agent.args.base, si es válido. */
    static Llamada copilot(AgentProfile perfil, String tope) {
        Lectura lectura = new Lectura(true);
        List<String> lanzador = lectura.comando(perfil.command());
        lectura.leer(perfil.baseArgs());
        lectura.leer(perfil.readonlyArgs());
        String topeFinal = tope.isEmpty() ? lectura.tope : tope;

        List<String> base = new ArrayList<>(List.of("--no-ask-user", "--no-auto-update"));
        if (lectura.sinInstrucciones) {
            base.add(SIN_INSTRUCCIONES);
        }
        base.addAll(List.of("--output-format", "json"));
        if (!topeFinal.isEmpty()) {
            base.addAll(List.of(TOPE, topeFinal));
        }
        Set<String> solo = new LinkedHashSet<>(CommandLine.splitArgs(AgentProfile.DEFAULT_READONLY_ARGS));
        solo.addAll(lectura.restricciones);
        AgentProfile limpio = new AgentProfile(unir(lanzador), unir(base), unir(new ArrayList<>(solo)), perfil.writeArgs(),
                "--model", perfil.effortFlag().isBlank() ? "" : AgentProfile.DEFAULT_EFFORT_FLAG, "", "");
        return new Llamada(limpio, topeFinal, List.copyOf(lectura.ignoradas));
    }

    /** claude: su perfil es fijo; del comando solo pasa el ejecutable y lo del lanzador. */
    static Llamada claude(AgentProfile perfil) {
        Lectura lectura = new Lectura(false);
        List<String> lanzador = lectura.comando(perfil.command());
        AgentProfile limpio = new AgentProfile(unir(lanzador), perfil.baseArgs(), perfil.readonlyArgs(), perfil.writeArgs(),
                perfil.modelFlag(), perfil.effortFlag(), perfil.agentFlag(), perfil.promptFlag());
        return new Llamada(limpio, "", List.copyOf(lectura.ignoradas));
    }

    /** Lo que se va leyendo de las tres fuentes. */
    private static final class Lectura {
        private final boolean admiteRestricciones;
        final Set<String> restricciones = new LinkedHashSet<>();
        final Set<String> ignoradas = new LinkedHashSet<>();
        boolean sinInstrucciones;
        String tope = "";

        Lectura(boolean admiteRestricciones) {
            this.admiteRestricciones = admiteRestricciones;
        }

        /** El ejecutable y los argumentos del lanzador; las opciones largas pasan por la lista blanca. */
        List<String> comando(String command) {
            List<String> tokens = CommandLine.splitCommand(command);
            if (tokens.isEmpty()) {
                throw new IllegalArgumentException("agent.command está vacío");
            }
            List<String> out = new ArrayList<>(List.of(tokens.get(0)));
            List<String> resto = tokens.subList(1, tokens.size());
            for (int i = 0; i < resto.size(); i++) {
                String tok = resto.get(i);
                if (!tok.startsWith("--") && !"-s".equals(tok)) {
                    out.add(tok);
                    continue;
                }
                i = opcion(resto, i);
            }
            return out;
        }

        /** agent.args.base y agent.args.readonly: solo lo que está en la lista blanca. */
        void leer(String args) {
            List<String> tokens = CommandLine.splitArgs(args);
            for (int i = 0; i < tokens.size(); i++) {
                i = opcion(tokens, i);
            }
        }

        /** Mira la opción de la posición i; devuelve la posición del último token que consumió. */
        private int opcion(List<String> tokens, int i) {
            String tok = tokens.get(i);
            String nombre = tok.startsWith("--") && tok.contains("=") ? tok.substring(0, tok.indexOf('=')) : tok;
            boolean conIgual = nombre.length() != tok.length();
            boolean valorAparte = !conIgual && CON_VALOR.contains(nombre) && i + 1 < tokens.size()
                    && !tokens.get(i + 1).startsWith("-");
            String valor = conIgual ? tok.substring(nombre.length() + 1) : valorAparte ? tokens.get(i + 1) : "";
            int hasta = valorAparte ? i + 1 : i;
            if (TOPE.equals(nombre)) {
                if (CREDITOS.matcher(valor).matches() && Double.parseDouble(valor) > 0) {
                    tope = valor;
                } else {
                    ignoradas.add(tok + (valorAparte ? " " + valor : ""));
                }
            } else if (PUESTAS.contains(nombre)) {
                return hasta;
            } else if (admiteRestricciones && tok.startsWith("--deny-tool=")) {
                restricciones.add(tok);
            } else if (admiteRestricciones && tok.startsWith("--disable-")) {
                restricciones.add(tok);
            } else if (admiteRestricciones && SIN_INSTRUCCIONES.equals(tok)) {
                sinInstrucciones = true;
            } else {
                ignoradas.add(valorAparte ? tok + " " + valor : tok);
            }
            return hasta;
        }
    }

    /** CommandLine.splitArgs quita las comillas: un argumento con espacios las necesita para seguir siendo uno. */
    private static String unir(List<String> tokens) {
        return String.join(" ", tokens.stream().map(RevisionArgs::citar).toList());
    }

    private static String citar(String token) {
        return token.isEmpty() || token.chars().anyMatch(Character::isWhitespace) ? "\"" + token + "\"" : token;
    }
}
