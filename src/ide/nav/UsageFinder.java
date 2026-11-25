package ide.nav;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Busca apariciones de palabra exacta en los ficheros .java indexados.
 */
public final class UsageFinder {

    public List<Usage> findUsages(Path repoRoot, Collection<Path> indexedFiles, String word) {
        if (word == null || word.isEmpty()) {
            return List.of();
        }
        List<Path> sortedFiles = new ArrayList<>(indexedFiles);
        sortedFiles.sort(Comparator.comparing(Path::toString));

        List<Usage> usages = new ArrayList<>();
        for (Path rel : sortedFiles) {
            Path abs = repoRoot.resolve(rel);
            if (!Files.isRegularFile(abs)) {
                continue;
            }
            scanFile(rel, abs, word, usages);
        }
        return usages;
    }

    private static void scanFile(Path rel, Path abs, String word, List<Usage> out) {
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(Files.newInputStream(abs), decoder))) {
            String line;
            int lineNo = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                int searchFrom = 0;
                int wordLen = word.length();
                while (true) {
                    int idx = line.indexOf(word, searchFrom);
                    if (idx < 0) {
                        break;
                    }
                    int end = idx + wordLen;
                    boolean leftOk = idx == 0 || !Character.isJavaIdentifierPart(line.charAt(idx - 1));
                    boolean rightOk = end == line.length() || !Character.isJavaIdentifierPart(line.charAt(end));
                    if (leftOk && rightOk) {
                        out.add(new Usage(rel, lineNo, idx + 1, line.trim()));
                    }
                    searchFrom = end;
                }
            }
        } catch (IOException ignored) {
        }
    }
}
