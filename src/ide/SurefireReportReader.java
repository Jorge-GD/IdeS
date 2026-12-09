package ide;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Lector compartido de informes Surefire (TEST-*.xml) con soporte de instantanea para detectar XML frescos.
 */
public final class SurefireReportReader {

    private static final Pattern STACK_FRAME = Pattern.compile(
            "^\\s*at\\s+(?:[^/\\s]+/+)?([A-Za-z0-9_.$]+)\\.[^(\\s]+\\([^:()]+:(\\d+)\\)");

    public static final class UnreadableReportException extends IllegalStateException {
        private final Path reportFile;
        private final String reportName;
        private final boolean tooBig;

        public UnreadableReportException(Path reportFile, String detail, Throwable cause) {
            super(isTooBig(cause)
                    ? INFORME_GRANDE + ": " + (reportFile == null ? "" : reportFile.getFileName())
                    : INFORME_ILEGIBLE + " " + (reportFile == null ? "" : reportFile.getFileName())
                            + (detail == null || detail.isBlank() ? "" : ": " + detail), cause);
            this.tooBig = isTooBig(cause);
            this.reportFile = reportFile;
            this.reportName = reportFile == null || reportFile.getFileName() == null
                    ? ""
                    : reportFile.getFileName().toString();
        }

        public Path reportFile() {
            return reportFile;
        }

        public String reportName() {
            return reportName;
        }

        /** El informe no se leyó por su tamaño (una etiqueta de más de {@link #MAX_TAG_BYTES} bytes), no porque esté roto. */
        public boolean tooBig() {
            return tooBig;
        }

        private static boolean isTooBig(Throwable cause) {
            for (Throwable t = cause; t != null; t = t.getCause()) {
                if (t instanceof CdataCapInputStream.TagTooBigException) {
                    return true;
                }
            }
            return false;
        }
    }

    public record FailureDetail(String className, String testName, String message, String file, int line) {
        public FailureDetail {
            file = file == null ? "" : file;
            line = line > 0 ? line : 1;
        }

        public FailureDetail(String className, String testName, String message, String file) {
            this(className, testName, message, file, 1);
        }

        public FailureDetail(String className, String testName, String message) {
            this(className, testName, message, "", 1);
        }

        public String displayName() {
            if (className == null || className.isBlank()) {
                return testName == null ? "" : testName;
            }
            if (testName == null || testName.isBlank()) {
                return className;
            }
            return className + "." + testName;
        }

        public String suiteKey() {
            return (className == null ? "" : className) + "#" + (testName == null ? "" : testName);
        }
    }

    public record Summary(
            int totalTests,
            int executedTests,
            int skipped,
            int failures,
            int errors,
            List<FailureDetail> failureDetails) {

        public static final Summary EMPTY = new Summary(0, 0, 0, 0, 0, List.of());

        public boolean hasExecutedTests() {
            return executedTests > 0;
        }

        public boolean allPassed() {
            return executedTests > 0 && failures == 0 && errors == 0;
        }
    }

    public static final class Snapshot {
        private final Path rootDir;
        private final Map<Path, String> beforeFingerprints;

        private Snapshot(Path rootDir, Map<Path, String> beforeFingerprints) {
            this.rootDir = rootDir;
            this.beforeFingerprints = beforeFingerprints;
        }

        public static Snapshot capture(Path rootDir) {
            Map<Path, String> map = new HashMap<>();
            try {
                for (Path xml : findAllReportXmls(rootDir)) {
                    map.put(xml, fingerprint(xml));
                }
            } catch (UnreadableReportException ignored) {
                // Sin informes de antes: lo dira readNewReports tras la ejecucion, que es donde se decide (la tarea puede rehacer el directorio)
            }
            return new Snapshot(rootDir, map);
        }

        public Summary readNewReports() {
            List<Path> fresh = new ArrayList<>();
            for (Path xml : findAllReportXmls(rootDir)) {
                String prev = beforeFingerprints.get(xml);
                String cur = fingerprint(xml);
                if (prev == null || !prev.equals(cur)) {
                    fresh.add(xml);
                }
            }
            return readFiles(fresh);
        }
    }

    private SurefireReportReader() {}

    public static Summary readRepoReports(Path rootDir) {
        return readFiles(findAllReportXmls(rootDir));
    }

    public static List<Path> findRepoReportXmls(Path rootDir) {
        return List.copyOf(findAllReportXmls(rootDir));
    }

    public static String resolveTestClassPath(Path rootDir, String className) {
        if (rootDir == null || className == null || className.isBlank()) {
            return "";
        }
        String relJava = className.trim().replace('.', '/') + ".java";
        Path direct = rootDir.resolve("src/test/java").resolve(relJava);
        if (Files.isRegularFile(direct)) {
            return "src/test/java/" + relJava;
        }
        try (Stream<Path> walk = Files.walk(rootDir)) {
            return walk.filter(Files::isRegularFile)
                    .map(p -> rootDir.relativize(p).toString().replace('\\', '/'))
                    .filter(p -> p.endsWith("/" + relJava) || p.equals(relJava))
                    .sorted()
                    .findFirst()
                    .orElse("");
        } catch (IOException e) {
            return "";
        }
    }

    public static Summary readDir(Path reportsDir) {
        if (reportsDir == null || !Files.isDirectory(reportsDir)) {
            return Summary.EMPTY;
        }
        List<Path> files;
        try (Stream<Path> list = Files.list(reportsDir)) {
            files = list.filter(SurefireReportReader::isReportXml).sorted().toList();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer " + reportsDir + ": " + e.getMessage(), e);
        }
        return readFiles(files);
    }

    /**
     * Lo que se lee de cada seccion CDATA (system-out, system-err y el texto de un fallo). El analizador del JDK junta la
     * seccion entera en memoria y un system-out de 30 MB no cabe en los 96 MB de la orden; de un fallo solo hacen falta
     * la primera linea y los primeros frames. Lo que pasa del tope no se lee.
     */
    static final long MAX_CDATA_BYTES = 1L << 20;

    /** Lo que mide como mucho una etiqueta con sus atributos: un {@code message} de 28 MB no cabe en la memoria de la ventana. */
    static final long MAX_TAG_BYTES = 1L << 20;

    /** Lo que se dice cuando un informe no se puede leer por su tamaño; la orden y la ventana lo muestran tal cual. */
    public static final String INFORME_GRANDE = "informe de surefire demasiado grande para leerlo";

    /** Lo que se dice cuando un informe esta roto y no se puede leer; va seguido del nombre del informe. */
    public static final String INFORME_ILEGIBLE = "Informe surefire ilegible";

    public static Summary readFiles(Collection<Path> files) {
        if (files == null || files.isEmpty()) {
            return Summary.EMPTY;
        }
        int total = 0;
        int executed = 0;
        int skipped = 0;
        int failures = 0;
        int errors = 0;
        List<FailureDetail> details = new ArrayList<>();

        XMLInputFactory factory = xmlFactory();
        for (Path report : files) {
            if (report == null || !Files.isRegularFile(report)) {
                continue;
            }
            try (InputStream in = Files.newInputStream(report)) {
                XMLStreamReader xml = factory.createXMLStreamReader(new CdataCapInputStream(in, MAX_CDATA_BYTES, MAX_TAG_BYTES));
                try {
                    TestCaseState current = null;
                    FailureText collecting = null;
                    while (xml.hasNext()) {
                        switch (xml.next()) {
                            case XMLStreamConstants.DTD -> throw new XMLStreamException("DOCTYPE no admitido");
                            case XMLStreamConstants.START_ELEMENT -> {
                                String tag = xml.getLocalName();
                                if ("testcase".equals(tag)) {
                                    current = new TestCaseState(xml.getAttributeValue(null, "classname"),
                                            xml.getAttributeValue(null, "name"));
                                } else if (current != null) {
                                    switch (tag) {
                                        case "skipped" -> current.skipped = true;
                                        case "failure" -> {
                                            if (current.failure == null) {
                                                current.failure = new FailureText(current.className, xml.getAttributeValue(null, "message"));
                                                collecting = current.failure;
                                            }
                                        }
                                        case "error" -> {
                                            if (current.error == null) {
                                                current.error = new FailureText(current.className, xml.getAttributeValue(null, "message"));
                                                collecting = current.error;
                                            }
                                        }
                                        default -> { }
                                    }
                                }
                            }
                            case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                                if (collecting != null) {
                                    collecting.append(xml.getTextCharacters(), xml.getTextStart(), xml.getTextLength());
                                }
                            }
                            case XMLStreamConstants.END_ELEMENT -> {
                                String tag = xml.getLocalName();
                                if (collecting != null && ("failure".equals(tag) || "error".equals(tag))) {
                                    collecting.finish();
                                    collecting = null;
                                } else if ("testcase".equals(tag) && current != null) {
                                    total++;
                                    if (current.skipped) {
                                        skipped++;
                                    } else {
                                        executed++;
                                        if (current.failure != null) {
                                            failures++;
                                            details.add(current.failure.detail(current.className, current.name));
                                        } else if (current.error != null) {
                                            errors++;
                                            details.add(current.error.detail(current.className, current.name));
                                        }
                                    }
                                    current = null;
                                }
                            }
                            default -> { }
                        }
                    }
                } finally {
                    xml.close();
                }
            } catch (Exception e) {
                throw new UnreadableReportException(report, e.getMessage(), e);
            }
        }
        return new Summary(total, executed, skipped, failures, errors, List.copyOf(details));
    }

    /** Sin DTD ni entidades externas, y sin juntar el texto: system-out y system-err pasan de largo sin guardarse. */
    private static XMLInputFactory xmlFactory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, false);
        XmlEntityLimits.lift(factory);
        return factory;
    }

    /** Lo que se sabe de un testcase mientras se lee; el texto de sus fallos no se guarda entero (ver FailureText). */
    private static final class TestCaseState {
        final String className;
        final String name;
        boolean skipped;
        FailureText failure;
        FailureText error;

        TestCaseState(String className, String name) {
            this.className = className == null ? "" : className;
            this.name = name == null ? "" : name;
        }
    }

    /**
     * El texto de un failure o un error, leido al vuelo. De el solo se guarda la primera linea (para el mensaje, si el
     * atributo message esta en blanco) y la linea del primer frame de la clase del test; el resto se descarta
     * segun llega, asi un fallo de 30 MB cabe en la memoria de la orden.
     */
    private static final class FailureText {
        private static final int MAX_LINE_CHARS = 4096;

        private final String className;
        private final String messageAttribute;
        private final StringBuilder line = new StringBuilder();
        private String firstLine;
        private int frameLine = 1;
        private boolean frameFound;
        private boolean lastWasCarriageReturn;

        FailureText(String className, String messageAttribute) {
            this.className = className == null ? "" : className.trim();
            this.messageAttribute = messageAttribute == null ? "" : messageAttribute;
        }

        void append(char[] buf, int start, int len) {
            for (int i = start; i < start + len; i++) {
                char c = buf[i];
                if (c == '\n' && lastWasCarriageReturn) {
                    lastWasCarriageReturn = false;
                    continue;
                }
                lastWasCarriageReturn = c == '\r';
                if (isLineBreak(c)) {
                    endLine();
                } else if (line.length() < MAX_LINE_CHARS) {
                    line.append(c);
                }
            }
        }

        void finish() {
            if (line.length() > 0 || firstLine == null) {
                endLine();
            }
        }

        private static boolean isLineBreak(char c) {
            return c == '\n' || c == '\r' || c == '\u000B' || c == '\u000C' || c == '\u0085' || c == '\u2028' || c == '\u2029';
        }

        private void endLine() {
            String text = line.toString();
            line.setLength(0);
            if (firstLine == null) {
                firstLine = text;
            }
            if (!frameFound && !className.isEmpty()) {
                Matcher m = STACK_FRAME.matcher(text);
                if (m.find()) {
                    String frameClass = m.group(1);
                    if (frameClass.equals(className) || frameClass.startsWith(className + "$")) {
                        try {
                            int ln = Integer.parseInt(m.group(2));
                            if (ln > 0) {
                                frameLine = ln;
                                frameFound = true;
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
        }

        FailureDetail detail(String className, String testName) {
            String msg = messageAttribute.isBlank() ? (firstLine == null ? "" : firstLine) : messageAttribute;
            String first = msg.split("\\R", 2)[0].trim();
            String message = first.length() <= 160 ? first : first.substring(0, 157) + "...";
            return new FailureDetail(className, testName, message, "", frameLine);
        }
    }

    private static boolean isReportXml(Path p) {
        if (!Files.isRegularFile(p)) {
            return false;
        }
        String name = p.getFileName().toString();
        return name.startsWith("TEST-") && name.endsWith(".xml");
    }

    private static final String REPORTS_DIR_NAME = "surefire-reports";

    /**
     * Los TEST-*.xml de los directorios surefire-reports bajo rootDir. Un surefire-reports que no se puede abrir es un
     * informe ilegible (UnreadableReportException); otro directorio sin permiso no tiene que ver con los informes y se salta.
     */
    private static List<Path> findAllReportXmls(Path rootDir) {
        if (rootDir == null || !Files.isDirectory(rootDir)) {
            return List.of();
        }
        List<Path> found = new ArrayList<>();
        try {
            Files.walkFileTree(rootDir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) {
                    if (isReportXml(p) && isReportsDir(p.getParent())) {
                        found.add(p);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path p, IOException e) {
                    if (isReportsDir(p)) {
                        throw new UnreadableReportException(p, "sin permiso para leer el directorio de informes", e);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
        }
        found.sort(null);
        return found;
    }

    private static boolean isReportsDir(Path p) {
        return p != null && p.getFileName() != null && REPORTS_DIR_NAME.equals(p.getFileName().toString());
    }

    private static String fingerprint(Path xml) {
        try (InputStream in = Files.newInputStream(xml)) {
            long mtime = Files.getLastModifiedTime(xml).toInstant().toEpochMilli();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] block = new byte[65_536];
            long length = 0;
            for (int n; (n = in.read(block)) > 0; ) {
                digest.update(block, 0, n);
                length += n;
            }
            return mtime + ":" + length + ":" + HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            return "";
        }
    }
}
