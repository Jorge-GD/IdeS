package ide.nav;

import java.nio.file.Path;
import java.util.List;

public record TypeSymbol(
        String simpleName,
        String qualifiedName,
        TypeKind kind,
        String packageName,
        String enclosingType,
        List<String> supertypes,
        List<String> annotations,
        Path file,
        int line,
        int endLine) {
}
