package ide.nav;

import java.nio.file.Path;
import java.util.List;

public record FieldSymbol(
        String name,
        String ownerQualifiedName,
        String type,
        List<String> annotations,
        Path file,
        int line,
        boolean constant) {
}
