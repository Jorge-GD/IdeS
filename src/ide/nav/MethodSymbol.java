package ide.nav;

import java.nio.file.Path;
import java.util.List;

public record MethodSymbol(
        String name,
        String ownerQualifiedName,
        List<String> parameters,
        String returnType,
        boolean varargs,
        boolean constructor,
        List<String> annotations,
        Path file,
        int startLine,
        int endLine) {

    public String qualifiedName() {
        return ownerQualifiedName.isEmpty() ? name : ownerQualifiedName + "." + name;
    }

    public String ownerSimpleName() {
        int dot = ownerQualifiedName.lastIndexOf('.');
        return dot >= 0 ? ownerQualifiedName.substring(dot + 1) : ownerQualifiedName;
    }

    public int parameterCount() {
        return parameters.size();
    }

    public String signature() {
        String args = String.join(", ", parameters);
        if (constructor || returnType.isEmpty()) {
            return name + "(" + args + ")";
        }
        return returnType + " " + name + "(" + args + ")";
    }
}
