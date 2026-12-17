package ide.revision;

import ide.GitClient;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Lo que se mira del repo antes y después de llamar al agente: HEAD, la rama, el estado del árbol (con los no seguidos y
 * sin los ignorados), la rama base, la config de git y los ganchos. La huella no distingue al
 * usuario del agente y la revisión corre mientras el usuario trabaja, así que deja fuera lo que él hace con normalidad:
 * las remotas, las otras ramas locales, un push, un fetch, un build. Un cambio en lo que sí mira invalida la revisión.
 */
record RepoHuella(String head, String rama, String base, String baseValor, String estado, List<String> config,
        List<String> ganchos) {

    private static final int MAX_NOMBRES = 10;

    /** @param ramaBase la rama base de la PR (main): solo se mira su referencia local, refs/heads/main */
    static RepoHuella tomar(Path root, String ramaBase) throws IOException, InterruptedException {
        String baseRef = "refs/heads/" + ramaBase;
        return new RepoHuella(GitClient.headSha(root), GitClient.headSymbolicRef(root), baseRef, GitClient.refValue(root, baseRef),
                GitClient.statusSinIgnorados(root), GitClient.localConfigEntries(root), GitClient.hooksDigest(root));
    }

    /** Qué cambió respecto a esta huella; vacío si es la misma. */
    List<String> cambiosHasta(RepoHuella despues) {
        List<String> out = new ArrayList<>();
        if (!head.equals(despues.head)) {
            out.add("HEAD pasó de " + RevisionService.corto(head) + " a " + RevisionService.corto(despues.head));
        }
        if (!rama.equals(despues.rama)) {
            out.add("la rama pasó de " + nombre(rama) + " a " + nombre(despues.rama));
        }
        if (!baseValor.equals(despues.baseValor)) {
            out.add("la base " + base + " pasó de " + RevisionService.corto(baseValor) + " a "
                    + RevisionService.corto(despues.baseValor));
        }
        nombres("ficheros", diferencia(GitClient.parsePorcelainStatusZ(estado), GitClient.parsePorcelainStatusZ(despues.estado)), out);
        nombres("config de git", claves(diferencia(config, despues.config)), out);
        nombres("ganchos", primeros(diferencia(ganchos, despues.ganchos)), out);
        return out;
    }

    /** De «clave=valor» solo la clave: el valor puede llevar una URL con credenciales. */
    private static Set<String> claves(Set<String> entradas) {
        Set<String> out = new LinkedHashSet<>();
        entradas.forEach(e -> out.add(e.contains("=") ? e.substring(0, e.indexOf('=')) : e));
        return out;
    }

    /** De «nombre huella» solo el nombre. */
    private static Set<String> primeros(Set<String> entradas) {
        Set<String> out = new LinkedHashSet<>();
        entradas.forEach(e -> out.add(e.substring(0, e.lastIndexOf(' ') < 0 ? e.length() : e.lastIndexOf(' '))));
        return out;
    }

    /** Lo que está en una lista y no en la otra, en cualquier sentido. */
    private static Set<String> diferencia(Iterable<String> a, Iterable<String> b) {
        Set<String> sa = new LinkedHashSet<>();
        a.forEach(sa::add);
        Set<String> sb = new LinkedHashSet<>();
        b.forEach(sb::add);
        Set<String> out = new LinkedHashSet<>(sb);
        out.removeAll(sa);
        Set<String> quitados = new LinkedHashSet<>(sa);
        quitados.removeAll(sb);
        out.addAll(quitados);
        return out;
    }

    private static void nombres(String etiqueta, Set<String> nombres, List<String> out) {
        if (nombres.isEmpty()) {
            return;
        }
        String lista = String.join(", ", nombres.stream().limit(MAX_NOMBRES).toList());
        out.add(etiqueta + ": " + lista + (nombres.size() > MAX_NOMBRES ? " y " + (nombres.size() - MAX_NOMBRES) + " más" : ""));
    }

    private static String nombre(String rama) {
        return rama.isEmpty() ? "HEAD suelta" : rama.startsWith("refs/heads/") ? rama.substring("refs/heads/".length()) : rama;
    }
}
