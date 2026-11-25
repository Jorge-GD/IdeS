package ide;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Inspecciona un repo (pom.xml, application.properties/yml) para precargar Java y tareas iniciales.
 */
public final class RepoDetector {

    private static final Pattern PROP_REF = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");

    public record Detection(
            boolean maven,
            String javaVersion,
            String detectedJavaHome,
            boolean springBoot,
            int port,
            List<TaskDefinition> tasks) {

        static Detection none() {
            return new Detection(false, "", "", false, 0, List.of());
        }
    }

    private RepoDetector() {}

    public static Detection detect(Path repoPath, AppConfig config) {
        Path pom = repoPath.resolve("pom.xml");
        if (!Files.isRegularFile(pom)) {
            return Detection.none();
        }
        Document doc = parsePom(pom);
        if (doc == null) {
            return new Detection(true, "", "", false, 0, defaultMavenTasks(false, 0));
        }

        Element root = doc.getDocumentElement();
        Map<String, String> pomProps = readPomProperties(root);
        String javaVersion = resolveJavaVersion(root, pomProps);
        String detectedJavaHome = resolveMatchingJdk(javaVersion, config);
        boolean springBoot = isSpringBoot(root);
        int port = springBoot ? detectSpringPort(repoPath) : 0;

        return new Detection(
                true,
                javaVersion,
                detectedJavaHome,
                springBoot,
                port,
                defaultMavenTasks(springBoot, port)
        );
    }

    private static List<TaskDefinition> defaultMavenTasks(boolean springBoot, int port) {
        List<TaskDefinition> tasks = new ArrayList<>();
        tasks.add(new TaskDefinition(
                "build",
                "mvn -q -o package -DskipTests",
                "build",
                0,
                List.of(),
                "",
                "",
                List.of(),
                Map.of()
        ));
        tasks.add(new TaskDefinition(
                "test",
                "mvn -q test -Dtest={0} -Dsurefire.failIfNoSpecifiedTests=false",
                "build",
                0,
                List.of(),
                "",
                "",
                List.of(),
                Map.of()
        ));
        if (springBoot) {
            tasks.add(new TaskDefinition(
                    "run",
                    "mvn -q spring-boot:run -Dspring-boot.run.arguments=--server.port={port}",
                    "service",
                    port > 0 ? port : 8080,
                    List.of(),
                    "",
                    "",
                    List.of(),
                    Map.of()
            ));
        }
        return tasks;
    }

    private static Document parsePom(Path pom) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(pom.toFile());
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, String> readPomProperties(Element root) {
        Map<String, String> props = new LinkedHashMap<>();
        Element propsEl = firstChildElement(root, "properties");
        if (propsEl == null) {
            return props;
        }
        NodeList children = propsEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n instanceof Element el) {
                props.put(el.getTagName(), el.getTextContent().trim());
            }
        }
        return props;
    }

    private static String resolveJavaVersion(Element root, Map<String, String> props) {
        for (String key : List.of("maven.compiler.release", "maven.compiler.source", "java.version", "maven.compiler.target")) {
            String raw = props.get(key);
            if (raw != null && !raw.isBlank()) {
                String resolved = resolvePlaceholders(raw, props);
                String normalized = AppConfig.normalizeJavaVersion(resolved);
                if (!normalized.isEmpty()) {
                    return normalized;
                }
            }
        }
        NodeList plugins = root.getElementsByTagName("plugin");
        for (int i = 0; i < plugins.getLength(); i++) {
            if (!(plugins.item(i) instanceof Element plugin)) {
                continue;
            }
            Element artifact = firstChildElement(plugin, "artifactId");
            if (artifact != null && "maven-compiler-plugin".equals(artifact.getTextContent().trim())) {
                Element cfg = firstChildElement(plugin, "configuration");
                if (cfg != null) {
                    for (String tag : List.of("release", "source", "target")) {
                        Element el = firstChildElement(cfg, tag);
                        if (el != null && !el.getTextContent().isBlank()) {
                            String resolved = resolvePlaceholders(el.getTextContent().trim(), props);
                            String normalized = AppConfig.normalizeJavaVersion(resolved);
                            if (!normalized.isEmpty()) {
                                return normalized;
                            }
                        }
                    }
                }
            }
        }
        return "";
    }

    private static String resolvePlaceholders(String raw, Map<String, String> props) {
        String current = raw;
        for (int pass = 0; pass < 3; pass++) {
            Matcher m = PROP_REF.matcher(current);
            if (!m.find()) {
                return current;
            }
            m.reset();
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String ref = m.group(1);
                String fallback = m.group(2);
                String val = props.getOrDefault(ref, fallback != null ? fallback : "");
                m.appendReplacement(sb, Matcher.quoteReplacement(val));
            }
            m.appendTail(sb);
            current = sb.toString();
        }
        return current;
    }

    private static String resolveMatchingJdk(String javaVersion, AppConfig config) {
        if (javaVersion == null || javaVersion.isBlank()) {
            return "";
        }
        String configured = config.jdkPath(javaVersion);
        if (configured.isBlank()) {
            return "";
        }
        Path jdkPath = Path.of(configured).toAbsolutePath().normalize();
        return Files.isDirectory(jdkPath) ? jdkPath.toString() : "";
    }

    private static boolean isSpringBoot(Element root) {
        NodeList groups = root.getElementsByTagName("groupId");
        for (int i = 0; i < groups.getLength(); i++) {
            if ("org.springframework.boot".equals(groups.item(i).getTextContent().trim())) {
                return true;
            }
        }
        NodeList artifacts = root.getElementsByTagName("artifactId");
        for (int i = 0; i < artifacts.getLength(); i++) {
            String aid = artifacts.item(i).getTextContent().trim();
            if (aid.startsWith("spring-boot-starter") || "spring-boot-maven-plugin".equals(aid)) {
                return true;
            }
        }
        return false;
    }

    private static int detectSpringPort(Path repoPath) {
        Path resources = repoPath.resolve("src").resolve("main").resolve("resources");
        Path appProps = resources.resolve("application.properties");
        if (Files.isRegularFile(appProps)) {
            try (var reader = Files.newBufferedReader(appProps, StandardCharsets.UTF_8)) {
                Properties props = new Properties();
                props.load(reader);
                int parsed = parsePortValue(props.getProperty("server.port"));
                if (parsed > 0) {
                    return parsed;
                }
            } catch (IOException ignored) {
            }
        }
        for (String ymlName : List.of("application.yml", "application.yaml")) {
            Path ymlFile = resources.resolve(ymlName);
            if (Files.isRegularFile(ymlFile)) {
                int parsed = parsePortFromYaml(ymlFile);
                if (parsed > 0) {
                    return parsed;
                }
            }
        }
        return 8080;
    }

    private static int parsePortFromYaml(Path ymlFile) {
        try {
            List<String> lines = Files.readAllLines(ymlFile, StandardCharsets.UTF_8);
            int serverIndent = -1;
            for (String rawLine : lines) {
                String clean = stripYamlComment(rawLine);
                if (clean.isBlank()) {
                    continue;
                }
                int indent = leadingSpaces(clean);
                String trimmed = clean.trim();
                if (trimmed.equals("---")) {
                    serverIndent = -1;
                    continue;
                }
                if (trimmed.startsWith("server.port:")) {
                    int parsed = parsePortValue(trimmed.substring("server.port:".length()));
                    if (parsed > 0) {
                        return parsed;
                    }
                }
                if (trimmed.equals("server:") || trimmed.startsWith("server:")) {
                    serverIndent = indent;
                    continue;
                }
                if (serverIndent >= 0) {
                    if (indent <= serverIndent) {
                        serverIndent = -1;
                    } else if (trimmed.startsWith("port:")) {
                        int parsed = parsePortValue(trimmed.substring("port:".length()));
                        if (parsed > 0) {
                            return parsed;
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return 0;
    }

    private static int parsePortValue(String raw) {
        if (raw == null) {
            return 0;
        }
        String val = raw.trim();
        if ((val.startsWith("\"") && val.endsWith("\"")) || (val.startsWith("'") && val.endsWith("'"))) {
            val = val.substring(1, val.length() - 1).trim();
        }
        Matcher m = PROP_REF.matcher(val);
        if (m.matches() && m.group(2) != null) {
            val = m.group(2).trim();
        }
        try {
            int p = Integer.parseInt(val);
            return (p > 0 && p <= 65535) ? p : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String stripYamlComment(String line) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static int leadingSpaces(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private static Element firstChildElement(Element parent, String tagName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element el && tagName.equals(el.getTagName())) {
                return el;
            }
        }
        return null;
    }
}
