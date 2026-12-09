package ide.pr;

import ide.GitClient;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Properties;
import java.util.Set;

/**
 * Configuracion opcional por repositorio leida de .idefalso/pr.properties.
 */
public record PrConfig(
        String ramaBase,
        Set<String> ramasProtegidas,
        String tituloMarca,
        OptionalDouble coberturaMinimaLineas,
        OptionalDouble coberturaMinimaRamas,
        String marcadoresProhibidos,
        List<String> marcadoresCarpetas,
        String pomParentArtefacto,
        String pomParentMinimo,
        List<String> checksEsperados,
        Map<String, String> checksPistas,
        String logLineasClave) {

    public PrConfig(
            String ramaBase,
            Set<String> ramasProtegidas,
            String tituloMarca,
            OptionalDouble coberturaMinimaLineas,
            OptionalDouble coberturaMinimaRamas,
            String marcadoresProhibidos,
            List<String> marcadoresCarpetas,
            String pomParentArtefacto,
            String pomParentMinimo) {
        this(ramaBase, ramasProtegidas, tituloMarca, coberturaMinimaLineas, coberturaMinimaRamas,
                marcadoresProhibidos, marcadoresCarpetas, pomParentArtefacto, pomParentMinimo,
                List.of(), Map.of(), "");
    }

    public static final PrConfig EMPTY = new PrConfig(
            "",
            Set.of(),
            "",
            OptionalDouble.empty(),
            OptionalDouble.empty(),
            "",
            List.of(),
            "",
            "",
            List.of(),
            Map.of(),
            "");

    private static final Set<String> RAMAS_PROTEGIDAS_DE_SIEMPRE = Set.of("main", "master", "development", "develop");

    /**
     * La unica regla de rama protegida (la usan el push y el prepush): main, master, development y develop, mas lo que
     * ponga ramas.protegidas, mas la rama.base, mas la rama por defecto del remoto si git la conoce. Las mayusculas no
     * cuentan (Main es main): un remoto sin distincion de mayusculas no distingue las dos ramas. La config del repo solo
     * suma: nunca quita una de las de siempre. En la config una rama se puede escribir de cuatro formas, que protegen
     * la misma: integ, refs/heads/integ, origin/integ y refs/remotes/origin/integ.
     */
    public boolean esRamaProtegida(Path repoRoot, String branch) throws IOException, InterruptedException {
        if (branch == null || branch.isBlank()) {
            return false;
        }
        String name = branch.trim();
        if (contiene(RAMAS_PROTEGIDAS_DE_SIEMPRE, name) || nombraLaRama(repoRoot, ramaBase, name)) {
            return true;
        }
        for (String protegida : ramasProtegidas) {
            if (nombraLaRama(repoRoot, protegida, name)) {
                return true;
            }
        }
        return GitClient.isGitRepo(repoRoot) && contiene(GitClient.remoteDefaultBranches(repoRoot), name);
    }

    /** Si lo que dice la config ({@code escrito}) es la rama {@code name}, en cualquiera de sus cuatro formas. */
    private static boolean nombraLaRama(Path repoRoot, String escrito, String name) throws IOException, InterruptedException {
        if (escrito.isBlank()) {
            return false;
        }
        if (escrito.equalsIgnoreCase(name)) {
            return true;
        }
        String local = sinPrefijo(escrito, GitClient.BRANCH_REF_PREFIX);
        if (local != null) {
            return local.equalsIgnoreCase(name);
        }
        String remotas = sinPrefijo(escrito, "refs/remotes/");
        if (remotas != null) {
            // refs/remotes/<remoto>/<rama>: el primer trozo es el remoto, exista o no en este clon
            int slash = remotas.indexOf('/');
            return slash > 0 && remotas.substring(slash + 1).equalsIgnoreCase(name);
        }
        if (!escrito.contains("/") || !GitClient.isGitRepo(repoRoot)) {
            return false;
        }
        for (String remote : GitClient.listRemotes(repoRoot)) {
            String rama = sinPrefijo(escrito, remote + "/");
            if (rama != null && rama.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /** Lo que queda de {@code texto} tras {@code prefijo} (sin distinguir mayusculas), o null si no empieza por el. */
    private static String sinPrefijo(String texto, String prefijo) {
        return texto.regionMatches(true, 0, prefijo, 0, prefijo.length()) ? texto.substring(prefijo.length()) : null;
    }

    private static boolean contiene(Collection<String> names, String name) {
        return names.stream().anyMatch(n -> n.equalsIgnoreCase(name));
    }

    public static PrConfig load(Path repoRoot) throws IOException {
        if (repoRoot == null) {
            return EMPTY;
        }
        Path file = repoRoot.resolve(".idefalso").resolve("pr.properties");
        if (!Files.isRegularFile(file)) {
            return EMPTY;
        }
        Properties props = new Properties();
        try (StringReader sr = new StringReader(Files.readString(file, StandardCharsets.UTF_8))) {
            props.load(sr);
        }
        Map<String, String> pistas = new LinkedHashMap<>();
        String prefix = "checks.pista.";
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith(prefix) && key.length() > prefix.length()) {
                String checkName = key.substring(prefix.length()).trim();
                String hint = trim(props.getProperty(key));
                if (!checkName.isEmpty() && !hint.isEmpty()) {
                    pistas.put(checkName, hint);
                }
            }
        }
        return new PrConfig(
                trim(props.getProperty("rama.base")),
                parseSet(props.getProperty("ramas.protegidas")),
                trim(props.getProperty("titulo.marca")),
                parseDouble(props.getProperty("cobertura.minima.lineas")),
                parseDouble(props.getProperty("cobertura.minima.ramas")),
                trim(props.getProperty("marcadores.prohibidos")),
                parseList(props.getProperty("marcadores.carpetas")),
                trim(props.getProperty("pom.parent.artefacto")),
                trim(props.getProperty("pom.parent.minimo")),
                parseList(props.getProperty("checks.esperados")),
                Collections.unmodifiableMap(pistas),
                trim(props.getProperty("log.lineas.clave")));
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static Set<String> parseSet(String raw) {
        return Set.copyOf(new LinkedHashSet<>(parseList(raw)));
    }

    private static List<String> parseList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return List.copyOf(out);
    }

    private static OptionalDouble parseDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return OptionalDouble.empty();
        }
        try {
            return OptionalDouble.of(Double.parseDouble(raw.trim().replace(',', '.')));
        } catch (NumberFormatException e) {
            return OptionalDouble.empty();
        }
    }
}
