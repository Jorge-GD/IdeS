package ide.nav;

import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

public record FileSymbols(
        Path file,
        FileTime lastModified,
        long size,
        String packageName,
        List<String> imports,
        List<String> staticImports,
        List<TypeSymbol> types,
        List<MethodSymbol> methods,
        List<FieldSymbol> fields,
        int syntaxErrorCount) {
}
