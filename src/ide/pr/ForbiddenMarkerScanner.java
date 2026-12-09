package ide.pr;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

/**
 * Busca marcadores prohibidos (regex) en las carpetas configuradas de pr.properties.
 */
public final class ForbiddenMarkerScanner {

    private ForbiddenMarkerScanner() {}

    public static PrepushReport.Check check(Path repoRoot, PrConfig config) throws IOException {
        if (config == null || config.marcadoresProhibidos().isBlank() || config.marcadoresCarpetas().isEmpty()) {
            return new PrepushReport.Check("marcadores", PrepushReport.Status.SIN_MEDIR,
                    "marcadores.prohibidos o marcadores.carpetas no configurados", "");
        }

        List<Path> existingDirs = new ArrayList<>();
        for (String folder : config.marcadoresCarpetas()) {
            Path dir = repoRoot.resolve(folder).normalize();
            if (dir.startsWith(repoRoot.normalize()) && Files.isDirectory(dir)) {
                existingDirs.add(dir);
            }
        }
        if (existingDirs.isEmpty()) {
            return new PrepushReport.Check("marcadores", PrepushReport.Status.SIN_MEDIR,
                    "ninguna carpeta configurada existe (" + String.join(", ", config.marcadoresCarpetas()) + ")", "");
        }

        Pattern pattern;
        try {
            pattern = Pattern.compile(config.marcadoresProhibidos());
        } catch (PatternSyntaxException e) {
            return new PrepushReport.Check("marcadores", PrepushReport.Status.MAL,
                    "expresión regular inválida en marcadores.prohibidos: " + e.getDescription(), "");
        }

        for (Path dir : existingDirs) {
            List<Path> files;
            try (Stream<Path> walk = Files.walk(dir)) {
                files = walk.filter(Files::isRegularFile).sorted().toList();
            }
            for (Path file : files) {
                String rel = repoRoot.relativize(file).toString().replace('\\', '/');
                int lineNo = firstMatchingLine(file, pattern);
                if (lineNo > 0) {
                    return new PrepushReport.Check("marcadores", PrepushReport.Status.MAL,
                            "marcador prohibido encontrado en " + rel + ":" + lineNo,
                            rel + ":" + lineNo);
                }
            }
        }

        return new PrepushReport.Check("marcadores", PrepushReport.Status.BIEN,
                "sin marcadores prohibidos en " + String.join(", ", config.marcadoresCarpetas()), "");
    }

    private static int firstMatchingLine(Path file, Pattern pattern) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try (BufferedReader br = new BufferedReader(
                new java.io.InputStreamReader(Files.newInputStream(file), decoder))) {
            String line;
            int lineNo = 0;
            while ((line = br.readLine()) != null) {
                lineNo++;
                if (pattern.matcher(line).find()) {
                    return lineNo;
                }
            }
        }
        return -1;
    }
}
