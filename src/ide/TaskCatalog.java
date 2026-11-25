package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Lee y escribe repos/<id>/tareas.properties.
 */
public final class TaskCatalog {

    private static final Pattern VALID_TASK_NAME = Pattern.compile("[a-zA-Z0-9._-]+");

    private TaskCatalog() {}

    public static Map<String, TaskDefinition> load(Path tasksFile) throws IOException {
        if (!Files.isRegularFile(tasksFile)) {
            return Map.of();
        }
        Properties props = new Properties();
        try (var reader = Files.newBufferedReader(tasksFile, StandardCharsets.UTF_8)) {
            props.load(reader);
        }

        Map<String, Builder> builders = new TreeMap<>();
        for (String key : props.stringPropertyNames()) {
            int dot = key.indexOf('.');
            if (dot <= 0 || dot >= key.length() - 1) {
                throw new IllegalArgumentException("Clave invalida en tareas.properties: " + key);
            }
            String taskName = key.substring(0, dot).trim();
            if (!VALID_TASK_NAME.matcher(taskName).matches()) {
                throw new IllegalArgumentException("Nombre de tarea invalido: '" + taskName + "'");
            }
            String field = key.substring(dot + 1);
            String value = props.getProperty(key);
            Builder b = builders.computeIfAbsent(taskName, Builder::new);
            applyField(b, field, value, key);
        }

        Map<String, TaskDefinition> result = new LinkedHashMap<>();
        for (Map.Entry<String, Builder> entry : builders.entrySet()) {
            result.put(entry.getKey(), entry.getValue().build());
        }
        return Collections.unmodifiableMap(result);
    }

    public static void writeInitial(Path tasksFile, List<TaskDefinition> tasks) throws IOException {
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        Files.createDirectories(tasksFile.getParent());
        StringBuilder sb = new StringBuilder();
        sb.append("# Tareas generadas automaticamente por IdeFalso\n");
        for (TaskDefinition task : tasks) {
            if (!task.cmd().isBlank()) {
                sb.append(task.name()).append(".cmd=").append(escapeValue(task.cmd())).append('\n');
            }
            if (!task.kind().isBlank()) {
                sb.append(task.name()).append(".kind=").append(escapeValue(task.kind())).append('\n');
            }
            if (task.port() > 0) {
                sb.append(task.name()).append(".port=").append(task.port()).append('\n');
            }
            if (task.hasSteps()) {
                sb.append(task.name()).append(".steps=").append(String.join(",", task.steps())).append('\n');
            }
            if (!task.dir().isBlank()) {
                sb.append(task.name()).append(".dir=").append(escapeValue(task.dir())).append('\n');
            }
            if (!task.filter().isBlank()) {
                sb.append(task.name()).append(".filter=").append(escapeValue(task.filter())).append('\n');
            }
        }
        Files.writeString(tasksFile, sb.toString(), StandardCharsets.UTF_8);
    }

    private static void applyField(Builder b, String field, String rawValue, String fullKey) {
        String val = rawValue == null ? "" : rawValue.trim();
        if (field.startsWith("env.")) {
            String envName = field.substring(4).trim();
            if (envName.isEmpty()) {
                throw new IllegalArgumentException("Variable de entorno vacia en " + fullKey);
            }
            b.env.put(envName, rawValue == null ? "" : rawValue);
            return;
        }
        switch (field) {
            case "cmd" -> b.cmd = val;
            case "kind" -> {
                String lower = val.toLowerCase(Locale.ROOT);
                if (!lower.isEmpty() && !lower.equals("build") && !lower.equals("service")
                        && !lower.equals("plain") && !lower.equals("steps")) {
                    throw new IllegalArgumentException("Valor de kind invalido en " + fullKey + ": " + val);
                }
                b.kind = lower;
            }
            case "port" -> {
                if (!val.isEmpty()) {
                    int p;
                    try {
                        p = Integer.parseInt(val);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Puerto invalido en " + fullKey + ": " + val);
                    }
                    if (p <= 0 || p > 65535) {
                        throw new IllegalArgumentException("Puerto fuera de rango en " + fullKey + ": " + p);
                    }
                    b.port = p;
                }
            }
            case "steps" -> {
                for (String part : val.split(",")) {
                    String s = part.trim();
                    if (!s.isEmpty()) {
                        b.steps.add(s);
                    }
                }
            }
            case "filter" -> b.filter = val;
            case "dir" -> b.dir = val;
            case "args.default" -> b.defaultArgs = CommandLine.splitArgs(val);
            default -> throw new IllegalArgumentException("Propiedad desconocida en tareas.properties: " + fullKey);
        }
    }

    private static String escapeValue(String value) {
        return value.replace("\\", "\\\\");
    }

    private static final class Builder {
        final String name;
        String cmd = "";
        String kind = "";
        int port = 0;
        final List<String> steps = new ArrayList<>();
        String filter = "";
        String dir = "";
        List<String> defaultArgs = List.of();
        final Map<String, String> env = new LinkedHashMap<>();

        Builder(String name) {
            this.name = name;
        }

        TaskDefinition build() {
            boolean hasCmd = !cmd.isBlank();
            boolean hasSteps = !steps.isEmpty();
            if (!hasCmd && !hasSteps) {
                throw new IllegalArgumentException("La tarea '" + name + "' no define cmd ni steps");
            }
            if (hasCmd && hasSteps) {
                throw new IllegalArgumentException("La tarea '" + name + "' no puede definir cmd y steps a la vez");
            }
            String resolvedKind = kind.isBlank() ? (hasSteps ? "steps" : "plain") : kind;
            return new TaskDefinition(
                    name,
                    cmd,
                    resolvedKind,
                    port,
                    List.copyOf(steps),
                    filter,
                    dir,
                    List.copyOf(defaultArgs),
                    Collections.unmodifiableMap(new LinkedHashMap<>(env))
            );
        }
    }
}
