package ide.nav;

import java.nio.file.Path;
import java.util.List;

public record FileOutline(
        Path file,
        String packageName,
        List<TypeSymbol> types,
        List<MethodSymbol> methods,
        List<FieldSymbol> fields) {
}
