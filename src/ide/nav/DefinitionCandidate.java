package ide.nav;

import java.nio.file.Path;

public record DefinitionCandidate(
        Path file,
        int line,
        String qualifiedName,
        Kind kind,
        String signature) {

    public enum Kind {
        TYPE,
        METHOD,
        FIELD,
        EXTERNAL_TYPE
    }
}
