package ide.nav;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resuelve el nivel de fuente Java de un repositorio a partir de su configuracion o pom.xml.
 */
public final class JavaLevelResolver {

    public static final int DEFAULT_LEVEL = 21;
    private static final int MIN_LEVEL = 8;
    private static final Pattern VERSION_IN_PATH = Pattern.compile("(?:jdk|java|jre)[-_]?(1\\.8|\\d{1,2})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RELEASE_JAVA_VERSION = Pattern.compile("JAVA_VERSION=\"([^\"]+)\"");
    private static final Pattern PROP_REF = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");

    private JavaLevelResolver() {}

    public static int resolve(Path repoRoot) {
        return resolve(repoRoot, "", Map.of());
    }

    public static int resolve(Path repoRoot, String javaHome, Map<String, String> configuredJdks) {
        if (javaHome != null && !javaHome.isBlank()) {
            int fromHome = resolveFromJavaHome(Path.of(javaHome.trim()), configuredJdks);
            if (fromHome > 0) {
                return normalize(fromHome);
            }
        }
        if (repoRoot != null) {
            int fromPom = parseLevel(resolveJavaVersionFromPom(repoRoot));
            if (fromPom > 0) {
                return normalize(fromPom);
            }
        }
        return DEFAULT_LEVEL;
    }

    public static int normalize(int level) {
        int max = Runtime.version().feature();
        if (level < MIN_LEVEL) {
            return MIN_LEVEL;
        }
        return Math.min(level, max);
    }

    public static String normalizeJavaVersion(String raw) {
        if (raw == null) {
            return "";
        }
        String v = raw.trim();
        if (v.isEmpty()) {
            return "";
        }
        if (v.startsWith("1.")) {
            v = v.substring(2);
        }
        int dot = v.indexOf('.');
        if (dot > 0) {
            v = v.substring(0, dot);
        }
        int dash = v.indexOf('-');
        if (dash > 0) {
            v = v.substring(0, dash);
        }
        return v.trim();
    }

    public static int parseLevel(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        String normalized = normalizeJavaVersion(raw);
        if (normalized.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(normalized);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static String resolveJavaVersionFromPom(Path repoRoot) {
        if (repoRoot == null) {
            return "";
        }
        Path pom = repoRoot.resolve("pom.xml");
        if (!Files.isRegularFile(pom)) {
            return "";
        }
        Document doc = parsePomSecure(pom);
        if (doc == null) {
            return "";
        }
        Element root = doc.getDocumentElement();
        Map<String, String> props = readPomProperties(root);
        for (String key : List.of("maven.compiler.release", "maven.compiler.source", "java.version", "maven.compiler.target")) {
            String raw = props.get(key);
            if (raw != null && !raw.isBlank()) {
                String resolved = resolvePlaceholders(raw, props);
                String normalized = normalizeJavaVersion(resolved);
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
                            String normalized = normalizeJavaVersion(resolved);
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

    private static int resolveFromJavaHome(Path javaHome, Map<String, String> configuredJdks) {
        Path normalizedHome = javaHome.toAbsolutePath().normalize();
        if (configuredJdks != null && !configuredJdks.isEmpty()) {
            for (Map.Entry<String, String> entry : configuredJdks.entrySet()) {
                String configured = entry.getValue();
                if (configured != null && !configured.isBlank()) {
                    Path cfgPath = Path.of(configured.trim()).toAbsolutePath().normalize();
                    if (cfgPath.equals(normalizedHome)) {
                        int ver = parseLevel(entry.getKey());
                        if (ver > 0) {
                            return ver;
                        }
                    }
                }
            }
        }
        Path releaseFile = normalizedHome.resolve("release");
        if (Files.isRegularFile(releaseFile)) {
            try {
                String content = Files.readString(releaseFile, StandardCharsets.UTF_8);
                Matcher m = RELEASE_JAVA_VERSION.matcher(content);
                if (m.find()) {
                    int parsed = parseLevel(m.group(1));
                    if (parsed > 0) {
                        return parsed;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        Path fileName = normalizedHome.getFileName();
        if (fileName != null) {
            Matcher m = VERSION_IN_PATH.matcher(fileName.toString());
            if (m.find()) {
                return parseLevel(m.group(1));
            }
        }
        return 0;
    }

    private static Document parsePomSecure(Path pom) {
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
            if (children.item(i) instanceof Element el) {
                props.put(el.getTagName(), el.getTextContent().trim());
            }
        }
        return props;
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

    private static Element firstChildElement(Element parent, String tagName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n instanceof Element el && tagName.equals(el.getTagName())) {
                return el;
            }
        }
        return null;
    }
}
