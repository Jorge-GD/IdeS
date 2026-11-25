package ide.nav;

import java.nio.file.Path;

public record Usage(
        Path file,
        int line,
        int column,
        String snippet) {
}
