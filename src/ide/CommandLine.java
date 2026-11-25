package ide;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Utilidad de linea de comandos: tokenizado, sustitucion de placeholders y adaptacion a Windows (.cmd/.bat).
 */
public final class CommandLine {

    private static final Pattern INDEX_PLACEHOLDER = Pattern.compile("\\{(\\d+)}");
    private static final Pattern PURE_INDEX = Pattern.compile("^\\{(\\d+)}$");

    private CommandLine() {}

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static List<String> splitArgs(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean hasToken = false;

        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                hasToken = true;
            } else if (Character.isWhitespace(c) && !inQuotes) {
                if (hasToken) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    hasToken = false;
                }
            } else {
                current.append(c);
                hasToken = true;
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException("Comillas sin cerrar en linea de comandos: " + raw);
        }
        if (hasToken) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    public static List<String> splitCommand(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String trimmed = raw.trim();
        if (trimmed.indexOf('"') < 0) {
            try {
                if (Files.exists(Path.of(trimmed))) {
                    List<String> single = new ArrayList<>();
                    single.add(trimmed);
                    return single;
                }
            } catch (InvalidPathException ignored) {
            }
        }
        return new ArrayList<>(splitArgs(trimmed));
    }

    public static List<String> substitute(
            List<String> templateTokens,
            List<String> cliArgs,
            List<String> defaultArgs,
            int port) {
        List<String> out = new ArrayList<>(templateTokens.size());
        for (String token : templateTokens) {
            Matcher pure = PURE_INDEX.matcher(token);
            if (pure.matches()) {
                int idx = Integer.parseInt(pure.group(1));
                String resolved = resolveArg(idx, cliArgs, defaultArgs);
                if (resolved == null) {
                    continue;
                }
                out.add(resolved);
                continue;
            }
            String replaced = token;
            if (replaced.contains("{port}")) {
                replaced = replaced.replace("{port}", port > 0 ? Integer.toString(port) : "");
            }
            Matcher m = INDEX_PLACEHOLDER.matcher(replaced);
            if (m.find()) {
                StringBuilder sb = new StringBuilder();
                m.reset();
                while (m.find()) {
                    int idx = Integer.parseInt(m.group(1));
                    String resolved = resolveArg(idx, cliArgs, defaultArgs);
                    m.appendReplacement(sb, Matcher.quoteReplacement(resolved == null ? "" : resolved));
                }
                m.appendTail(sb);
                replaced = sb.toString();
            }
            out.add(replaced);
        }
        return out;
    }

    public static void validateCmdSafe(String value, String label) {
        if (value == null) {
            return;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ("&|<>^%!()\r\n\"".indexOf(c) >= 0) {
                throw new IllegalArgumentException("Valor inseguro para cmd /c en " + label + ": " + value);
            }
        }
    }

    public static List<String> prepareForExecution(List<String> tokens, List<String> userSuppliedValues) {
        if (tokens == null || tokens.isEmpty()) {
            throw new IllegalArgumentException("El comando esta vacio");
        }
        List<String> cmd = new ArrayList<>(tokens);
        if (!isWindows()) {
            return cmd;
        }
        String exe = resolveWindowsExecutable(cmd.get(0));
        cmd.set(0, exe);
        String lower = exe.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            if (userSuppliedValues != null) {
                for (int i = 0; i < userSuppliedValues.size(); i++) {
                    validateCmdSafe(userSuppliedValues.get(i), "argumento[" + i + "]");
                }
            }
            return new ArrayList<>(wrapCmdBatch(exe, cmd.subList(1, cmd.size())));
        }
        return cmd;
    }

    public static String resolveWindowsExecutable(String exe) {
        String lower = exe.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".exe") || lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            return exe;
        }
        Path direct = Path.of(exe);
        if (direct.isAbsolute() || exe.contains("\\") || exe.contains("/")) {
            for (String ext : List.of(".exe", ".cmd", ".bat")) {
                Path candidate = Path.of(exe + ext);
                if (Files.isRegularFile(candidate)) {
                    return candidate.toString();
                }
            }
            return exe;
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return exe;
        }
        for (String dir : pathEnv.split(File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            for (String ext : List.of(".exe", ".cmd", ".bat")) {
                Path candidate = Path.of(dir, exe + ext);
                if (Files.isRegularFile(candidate)) {
                    return candidate.toString();
                }
            }
        }
        return exe;
    }

    /** Formatea un argumento individual segun las reglas de CommandLineToArgvW. */
    public static String formatWindowsArgument(String arg) {
        if (arg == null || arg.isEmpty()) {
            return "\"\"";
        }
        if (!needsWindowsQuoting(arg)) {
            return arg;
        }
        StringBuilder sb = new StringBuilder(arg.length() + 4);
        sb.append('"');
        int backslashes = 0;
        for (int i = 0; i < arg.length(); i++) {
            char ch = arg.charAt(i);
            if (ch == '\\') {
                backslashes++;
            } else if (ch == '"') {
                appendRepeated(sb, '\\', backslashes * 2);
                backslashes = 0;
                sb.append("\\\"");
            } else {
                appendRepeated(sb, '\\', backslashes);
                backslashes = 0;
                sb.append(ch);
            }
        }
        appendRepeated(sb, '\\', backslashes * 2);
        sb.append('"');
        return sb.toString();
    }

    /** Formatea una lista de argumentos para la linea de comandos de Windows. */
    public static String formatWindowsArguments(List<String> args) {
        if (args == null || args.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(formatWindowsArgument(args.get(i)));
        }
        return sb.toString();
    }

    /** Envuelve un ejecutable .cmd/.bat y sus argumentos en cmd.exe /d /s /c "...". */
    public static List<String> wrapCmdBatch(String batchPath, List<String> args) {
        String quotedExe = "\"" + batchPath + "\"";
        String argLine = formatWindowsArguments(args);
        String inner = argLine.isEmpty() ? quotedExe : quotedExe + " " + argLine;
        return List.of("cmd.exe", "/d", "/s", "/c", "\"" + inner + "\"");
    }

    private static boolean needsWindowsQuoting(String arg) {
        for (int i = 0; i < arg.length(); i++) {
            char c = arg.charAt(i);
            if (c == '"' || Character.isWhitespace(c)) {
                return true;
            }
        }
        return false;
    }

    private static void appendRepeated(StringBuilder sb, char ch, int count) {
        for (int i = 0; i < count; i++) {
            sb.append(ch);
        }
    }

    private static String resolveArg(int idx, List<String> cliArgs, List<String> defaultArgs) {
        if (cliArgs != null && idx < cliArgs.size()) {
            return cliArgs.get(idx);
        }
        if (defaultArgs != null && idx < defaultArgs.size()) {
            return defaultArgs.get(idx);
        }
        return null;
    }
}
