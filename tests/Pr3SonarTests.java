import ide.AppConfig;
import ide.ExternalProcess;
import ide.RepoConfig;
import ide.pr.SonarConfig;
import ide.pr.SonarReport;
import ide.pr.SonarService;
import ide.pr.XlsxReader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Bateria TDD de PR3 (Sonar .xlsx): 2000 filas < 2s, formas de linea, alias/orden,
 * seguridad XXE/DOCTYPE, no-zip, fecha texto/serie, propiedades fresco/viejo y motivos fila a fila.
 */
public final class Pr3SonarTests {

    /** Memoria de la orden en ide.sh (-Xmx96m): los tests de Sonar se lanzan con ella, no con la del test. */
    private static final List<String> LAUNCHER_JVM_FLAGS = List.of("-XX:+UseSerialGC", "-Xmx96m");

    private Pr3SonarTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Uso: Pr3SonarTests <testDir> <ideClasses> [medir-orden]");
        }
        if (args.length > 2 && args[2].equals("medir-orden")) {
            medirFilasConLaMemoriaDeLaOrden(Path.of(args[0]), Path.of(args[1]));
            return;
        }
        runAll(Path.of(args[0]), Path.of(args[1]));
    }

    /** Las filas de una prueba de medida: las de un informe real, con 8 columnas y mensajes de 120 caracteres. */
    static final int FILA_REAL_MENSAJE = 120;

    /**
     * C4, la medida (no es un test, la bateria no la llama): cuantas filas reales caben con la memoria de la orden, primero
     * solo cargando (salida de texto) y luego tambien escribiendo el JSON entero. Dobla las filas hasta que una carga falla
     * y luego biseca a pasos de 1.000. Escribe una linea por prueba.
     * Uso: java -cp tests:ide-classes Pr3SonarTests &lt;dir&gt; &lt;ide-classes&gt; medir-orden
     */
    private static void medirFilasConLaMemoriaDeLaOrden(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        registerRepo(ideClasses, home, "demo", repo);
        for (boolean json : new boolean[] {false, true}) {
            String modo = json ? "orden con --json" : "orden en texto  ";
            int caben = maxFilasQueCaben(filas -> {
                Path xlsx = dir.resolve("medida.xlsx");
                writeBigXlsx(xlsx, filas - 1, "src/main/java/demo/App.java", 10, false, FILA_REAL_MENSAJE);
                long t0 = System.nanoTime();
                CliOut res = json
                        ? runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json")
                        : runIde(ideClasses, home, "sonar", "demo", xlsx.toString());
                boolean ok = (res.exitCode() == 0 || res.exitCode() == 1)
                        && res.stdout().contains(json ? "\"totalFiltradas\":" : "filtradas de");
                System.out.println(modo + " " + filas + " filas (" + Files.size(xlsx) / 1024 + " KB): " + (ok ? "CABE" : "NO CABE")
                        + " salida=" + res.exitCode() + " " + (System.nanoTime() - t0) / 1_000_000 + " ms"
                        + (ok ? "" : " " + res.stderr().lines().findFirst().orElse("")));
                return ok;
            });
            System.out.println(modo + " CABEN " + caben + " filas");
        }
    }

    /** Una prueba de carga con {@code filas} filas: dice si cabe. */
    @FunctionalInterface
    interface CargaDeFilas {
        boolean cabe(int filas) throws Exception;
    }

    /** El mayor numero de filas (a pasos de 1.000) que cabe: dobla desde 10.000 hasta que falla y biseca. */
    static int maxFilasQueCaben(CargaDeFilas carga) throws Exception {
        int bien = 0;
        int mal = 10_000;
        while (carga.cabe(mal)) {
            bien = mal;
            mal *= 2;
            if (mal > 1_000_000) {
                return bien;
            }
        }
        while (mal - bien > 1_000) {
            int medio = (bien + mal) / 2 / 1_000 * 1_000;
            if (carga.cabe(medio)) {
                bien = medio;
            } else {
                mal = medio;
            }
        }
        return bien;
    }

    public static void runAll(Path testDir, Path ideClasses) throws Exception {
        testRendimiento2000Filas(testDir.resolve("01-perf-2000"), ideClasses);
        testFormasLineaYColumnasAlias(testDir.resolve("02-linea-alias"), ideClasses);
        testSeguridadDoctypeYNoZip(testDir.resolve("03-seguridad"), ideClasses);
        testPropiedadesFrescoYMovidoYMotivos(testDir.resolve("04-propiedades-viejo"), ideClasses);
        testFechaTextoYSerieConCommits(testDir.resolve("05-fecha-commits"), ideClasses);
        testNoPisaBuenoConMaloYSalidaTextoYDisplayName(testDir.resolve("06-s1-s2-s3"), ideClasses);
        testS4CuentaDeReglaSinNombreConocido(testDir.resolve("07-s4"), ideClasses);
        testTopeDeFilasConLaMemoriaDelLanzador(testDir.resolve("08-tope-filas"), ideClasses);
        testEntidadesPredefinidasSinLimite(testDir.resolve("13-entidades"), ideClasses);
        testTopeDe50MbConLaMemoriaDelLanzador(testDir.resolve("09-tope-bytes"), ideClasses);
        testVeinteMilFilasConLaMemoriaDelLanzador(testDir.resolve("10-20000-filas"), ideClasses);
        testSinFiltroDeLenguajeYJavadocSoloEnJava(testDir.resolve("11-sin-filtro-lenguaje"), ideClasses);
        testFechaConDiaDeUnaCifraYFechaInexistente(testDir.resolve("12-fecha-validada"), ideClasses);
    }

    private static void testRendimiento2000Filas(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        StringBuilder javaSrc = new StringBuilder("package demo;\npublic class BigService {\n");
        for (int i = 3; i <= 2010; i++) {
            javaSrc.append("  public int m").append(i).append("() { return ").append(i).append("; }\n");
        }
        javaSrc.append("}\n");
        Path javaFile = repo.resolve("src/main/java/demo/BigService.java");
        Files.createDirectories(javaFile.getParent());
        Files.writeString(javaFile, javaSrc.toString(), StandardCharsets.UTF_8);
        git(repo, "add", "src/main/java/demo/BigService.java");
        git(repo, "commit", "-m", "big service");
        registerRepo(ideClasses, home, "demo", repo);

        List<List<String>> breakdown = new ArrayList<>(2001);
        breakdown.add(List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"));
        for (int i = 0; i < 2000; i++) {
            int ln = 3 + i;
            breakdown.add(List.of(
                    i % 3 == 0 ? "CRITICAL" : "MAJOR",
                    "Avoid magic number in method m" + ln,
                    "Java",
                    i % 2 == 0 ? "BUG" : "VULNERABILITY",
                    "BigService.java",
                    "src/main/java/demo/BigService.java",
                    ln + "L",
                    "bug"));
        }
        Path xlsx = dir.resolve("sonar-2000.xlsx");
        writeRealShapeXlsx(xlsx, "2026-12-03", List.of(List.of("Rule name", "Count"), List.of("java:S109", "2000")), breakdown, false);

        long t0 = System.nanoTime();
        CliOut res = runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json");
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertEquals(0, res.exitCode(), "2000 filas sobre codigo actual debe salir con 0: " + res.stderr());
        assertTrue(elapsedMs < 2000L, "cargar y agrupar 2000 filas debe tardar < 2000 ms (tardo " + elapsedMs + " ms)");
        assertContains(res.stdout(), "\"totalFiltradas\":2000", "2000 filas filtradas");
    }

    private static void testFormasLineaYColumnasAlias(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        Path f = repo.resolve("src/main/java/demo/App.java");
        Files.createDirectories(f.getParent());
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 130; i++) {
            sb.append("int v").append(i).append(" = ").append(i).append(";\n");
        }
        Files.writeString(f, sb.toString(), StandardCharsets.UTF_8);
        git(repo, "add", "src/main/java/demo/App.java");
        git(repo, "commit", "-m", "app");
        registerRepo(ideClasses, home, "demo", repo);

        // 1. Formas de linea: 123L, L123, 123 y raras ("N/A", "12-15")
        List<List<String>> rows1 = List.of(
                List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                List.of("MAJOR", "Msg 1", "Java", "BUG", "App.java", "src/main/java/demo/App.java", "123L", ""),
                List.of("MAJOR", "Msg 2", "Java", "BUG", "App.java", "src/main/java/demo/App.java", "L123", ""),
                List.of("MAJOR", "Msg 3", "Java", "BUG", "App.java", "src/main/java/demo/App.java", "123", ""),
                List.of("MAJOR", "Msg rara 1", "Java", "BUG", "App.java", "src/main/java/demo/App.java", "N/A", ""),
                List.of("MAJOR", "Msg rara 2", "Java", "BUG", "App.java", "src/main/java/demo/App.java", "12-15", "")
        );
        Path xlsx1 = dir.resolve("formas.xlsx");
        writeRealShapeXlsx(xlsx1, "2026-12-03", List.of(List.of("Rule name", "Count")), rows1, false);
        CliOut out1 = runIde(ideClasses, home, "sonar", "demo", xlsx1.toString(), "--json");
        assertEquals(0, out1.exitCode(), "formas de linea debe salir con 0: " + out1.stderr());
        assertContains(out1.stdout(), "\"filasLineaRara\":2", "2 filas con linea rara contadas aparte");
        assertContains(out1.stdout(), "\"line\":123", "123L/L123/123 dan line 123");

        // 2. Orden de columnas cambiado + alias en pr.properties
        writePrProperties(repo, "sonar.alias.Severity=Gravedad\nsonar.alias.Path=Archivo\n");
        List<List<String>> rowsAlias = List.of(
                List.of("Line Number", "Archivo", "Issue Type", "Message", "Gravedad", "Language"),
                List.of("123L", "src/main/java/demo/App.java", "BUG", "Msg 1", "MAJOR", "Java"),
                List.of("L123", "src/main/java/demo/App.java", "BUG", "Msg 2", "MAJOR", "Java"),
                List.of("123", "src/main/java/demo/App.java", "BUG", "Msg 3", "MAJOR", "Java")
        );
        Path xlsx2 = dir.resolve("alias.xlsx");
        writeRealShapeXlsx(xlsx2, "2026-12-03", List.of(List.of("Rule name", "Count")), rowsAlias, false);
        CliOut out2 = runIde(ideClasses, home, "sonar", "demo", xlsx2.toString(), "--json");
        assertEquals(0, out2.exitCode(), "alias y orden cambiado debe salir con 0: " + out2.stderr());
        assertContains(out2.stdout(), "\"totalFiltradas\":3", "deben salir las 3 filas");
    }

    private static void testSeguridadDoctypeYNoZip(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        registerRepo(ideClasses, home, "demo", repo);

        Path doctypeXlsx = dir.resolve("doctype.xlsx");
        writeRealShapeXlsx(doctypeXlsx, "2026-12-03",
                List.of(List.of("Rule name", "Count")),
                List.of(List.of("Severity", "Message", "Issue Type", "Path")),
                true);
        CliOut docRes = runIde(ideClasses, home, "sonar", "demo", doctypeXlsx.toString());
        assertEquals(2, docRes.exitCode(), ".xlsx con DOCTYPE debe salir con 2");
        assertContains(docRes.stderr(), "doctype.xlsx: el fichero trae DOCTYPE y no se admite",
                "mensaje literal de DOCTYPE con nombre del fichero");
        assertNotContains(docRes.stderr(), "disallow-doctype-decl", "sin texto interno de Xerces");
        assertNotContains(docRes.stderr(), "at ide.", "sin traza Java en DOCTYPE");

        Path notZip = dir.resolve("notzip.xlsx");
        Files.writeString(notZip, "esto no es un zip", StandardCharsets.UTF_8);
        CliOut nzRes = runIde(ideClasses, home, "sonar", "demo", notZip.toString());
        assertEquals(2, nzRes.exitCode(), "fichero no-zip debe salir con 2");
        assertContains(nzRes.stderr(), "notzip.xlsx", "error no-zip debe nombrar el fichero del usuario");
        assertNotContains(nzRes.stderr(), "at ide.", "sin traza Java en no-zip");
    }

    private static void testPropiedadesFrescoYMovidoYMotivos(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        Path svc = repo.resolve("src/main/java/demo/Svc.java");
        Files.createDirectories(svc.getParent());
        Files.writeString(svc,
                "package demo;\n"
                        + "public class Svc {\n"
                        + "  public void run(String userToken) {\n"
                        + "    System.out.println(userToken);\n"
                        + "  }\n"
                        + "  public void a() {}\n"
                        + "  public void b() {}\n"
                        + "  public void c() {}\n"
                        + "}\n",
                StandardCharsets.UTF_8);
        git(repo, "add", "src/main/java/demo/Svc.java");
        git(repo, "commit", "-m", "svc");
        registerRepo(ideClasses, home, "demo", repo);

        // Propiedad 1: informe fresco sobre codigo actual -> 0 no cuadran, codigo 0
        List<List<String>> rows = List.of(
                List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                List.of("CRITICAL", "Remove 'userToken' usage", "Java", "BUG", "Svc.java", "src/main/java/demo/Svc.java", "4L", ""),
                List.of("MAJOR", "Fix method 'a'", "Java", "BUG", "Svc.java", "src/main/java/demo/Svc.java", "6L", ""),
                List.of("MAJOR", "Fix method 'b'", "Java", "BUG", "Svc.java", "src/main/java/demo/Svc.java", "7L", ""),
                List.of("MAJOR", "Fix method 'c'", "Java", "BUG", "Svc.java", "src/main/java/demo/Svc.java", "8L", "")
        );
        Path xlsx = dir.resolve("fresco.xlsx");
        writeRealShapeXlsx(xlsx, "2026-12-03", List.of(List.of("Rule name", "Count")), rows, false);

        CliOut fresh = runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json");
        assertEquals(0, fresh.exitCode(), "propiedad 1 informe fresco debe salir con 0: " + fresh.stderr());
        assertContains(fresh.stdout(), "\"noCuadran\":0", "0 filas no cuadran");

        // Propiedad 2: desplazamos las lineas arriba en Svc.java -> las filas ya no cuadran (>10%), exit 1
        Files.writeString(svc,
                "package demo;\n// 1\n// 2\n// 3\n// 4\n// 5\n// 6\n// 7\n// 8\n// 9\n// 10\n"
                        + "public class Svc {\n"
                        + "  public void run(String userToken) {\n"
                        + "    System.out.println(userToken);\n"
                        + "  }\n"
                        + "  public void a() {}\n"
                        + "  public void b() {}\n"
                        + "  public void c() {}\n"
                        + "}\n",
                StandardCharsets.UTF_8);
        CliOut moved = runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json");
        assertEquals(1, moved.exitCode(), "propiedad 2 lineas movidas -> informe viejo exit 1");
        assertContains(moved.stdout(), "\"pareceViejo\":true", "pareceViejo=true");
        assertContains(moved.stdout(), "el informe parece viejo: haz push, espera el análisis y exporta otro",
                "aviso de informe viejo");
        assertContains(moved.stdout(), "\"noCuadran\":4", "4 de 4 no cuadran al mover lineas");
    }

    private static void testFechaTextoYSerieConCommits(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        Path f = repo.resolve("src/main/java/demo/Old.java");
        Files.createDirectories(f.getParent());
        Files.writeString(f, "class Old {\n  int x = 1;\n}\n", StandardCharsets.UTF_8);
        gitWithDate(repo, "2026-11-20T10:00:00Z", "add", "src/main/java/demo/Old.java");
        gitWithDate(repo, "2026-11-20T10:00:00Z", "commit", "-m", "antes");

        // Commit posterior a la fecha del informe (2026-12-01)
        Files.writeString(f, "class Old {\n  int x = 2;\n}\n", StandardCharsets.UTF_8);
        gitWithDate(repo, "2026-12-02T10:00:00Z", "add", "src/main/java/demo/Old.java");
        gitWithDate(repo, "2026-12-02T10:00:00Z", "commit", "-m", "despues");

        registerRepo(ideClasses, home, "demo", repo);

        // Fecha como numero de serie Excel para 2026-12-01 (dias desde 1899-12-30 = 46357)
        Path xlsx = dir.resolve("serie.xlsx");
        writeRealShapeXlsx(xlsx, "SERIAL:46357",
                List.of(List.of("Rule name", "Count")),
                List.of(
                        List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                        List.of("MAJOR", "Algo", "Java", "BUG", "Old.java", "src/main/java/demo/Old.java", "2L", "")
                ),
                false);
        CliOut res = runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json");
        assertContains(res.stdout(), "2026-12-01", "debe decodificar fecha serie Excel 46357 -> 2026-12-01");
        assertContains(res.stdout(), "\"ficherosCambiadosTrasFecha\":1", "1 fichero cambiado tras la fecha");
        assertContains(res.stdout(), "\"filasEnFicherosCambiados\":1", "1 fila en fichero cambiado");
    }

    /** S4: si ninguna columna de Issues by Rule se llama Count, Issues, Incidencias o Total, cuenta la primera con numeros. */
    private static void testS4CuentaDeReglaSinNombreConocido(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        Path f = repo.resolve("src/main/java/demo/App.java");
        Files.createDirectories(f.getParent());
        Files.writeString(f, "package demo;\npublic class App {\n  int x = 1;\n}\n", StandardCharsets.UTF_8);
        git(repo, "add", "src");
        git(repo, "commit", "-m", "app");
        registerRepo(ideClasses, home, "demo", repo);

        List<List<String>> breakdown = List.of(
                List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                List.of("CRITICAL", "Fix bug", "Java", "BUG", "App.java", "src/main/java/demo/App.java", "3L", ""));

        // Columna de cuenta con un nombre que el lector no conoce: se toma la primera con numeros.
        Path otroNombre = dir.resolve("otro-nombre.xlsx");
        writeRealShapeXlsx(otroNombre, "2026-12-03",
                List.of(List.of("Rule name", "Descripcion", "Hallazgos", "Otra"),
                        List.of("java:S100", "texto", "12", "99"),
                        List.of("java:S101", "texto", "7", "98")),
                breakdown, false);
        CliOut out = runIde(ideClasses, home, "sonar", "demo", otroNombre.toString(), "--json");
        assertEquals(0, out.exitCode(), "S4: debe salir con 0: " + out.stdout() + out.stderr());
        assertContains(out.stdout(), "{\"ruleName\":\"java:S100\",\"count\":12}", "S4: java:S100 debe contar 12");
        assertContains(out.stdout(), "{\"ruleName\":\"java:S101\",\"count\":7}", "S4: java:S101 debe contar 7");

        // Con una columna de nombre conocido, manda esa aunque haya otra con numeros antes.
        Path conNombre = dir.resolve("con-nombre.xlsx");
        writeRealShapeXlsx(conNombre, "2026-12-03",
                List.of(List.of("Rule name", "Otra", "Count"),
                        List.of("java:S100", "99", "12")),
                breakdown, false);
        CliOut named = runIde(ideClasses, home, "sonar", "demo", conNombre.toString(), "--json");
        assertEquals(0, named.exitCode(), "S4: con Count debe salir con 0: " + named.stdout() + named.stderr());
        assertContains(named.stdout(), "{\"ruleName\":\"java:S100\",\"count\":12}", "S4: con Count manda Count");
    }

    private static void testNoPisaBuenoConMaloYSalidaTextoYDisplayName(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        List<List<String>> breakdown = new ArrayList<>();
        breakdown.add(List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"));
        for (int i = 1; i <= 12; i++) {
            String p = "src/main/java/demo/F" + i + ".java";
            Path f = repo.resolve(p);
            Files.createDirectories(f.getParent());
            Files.writeString(f, "package demo;\npublic class F" + i + " {\n  int x" + i + " = " + i + ";\n}\n", StandardCharsets.UTF_8);
            breakdown.add(List.of("CRITICAL", "Fix issue family_" + i, "Java", "BUG", "F" + i + ".java", p, "3", ""));
        }
        git(repo, "add", "src");
        git(repo, "commit", "-m", "12 files");
        registerRepo(ideClasses, home, "demo", repo);

        Path bueno = dir.resolve("bueno.xlsx");
        writeRealShapeXlsx(bueno, "2026-12-03",
                List.of(List.of("Rule name", "Count"), List.of("java:S100", "12")),
                breakdown,
                false);
        CliOut ok = runIde(ideClasses, home, "sonar", "demo", bueno.toString());
        assertEquals(0, ok.exitCode(), "bueno.xlsx debe salir con 0: " + ok.stdout() + ok.stderr());

        // S2: salida de texto completa con primeros 10
        assertContains(ok.stdout(), "Por tipo:", "S2 debe imprimir Por tipo:");
        assertContains(ok.stdout(), "Por gravedad:", "S2 debe imprimir Por gravedad:");
        assertContains(ok.stdout(), "Issues by Rule:", "S2 debe imprimir Issues by Rule:");
        assertContains(ok.stdout(), "java:S100", "S2 debe incluir regla");
        assertContains(ok.stdout(), "Por fichero (primeros 10):", "S2 debe imprimir Por fichero (primeros 10):");
        assertContains(ok.stdout(), "Por familia (primeros 10):", "S2 debe imprimir Por familia (primeros 10):");
        assertContains(ok.stdout(), "F10.java", "S2 debe incluir el 10o fichero");
        assertNotContains(ok.stdout(), "F11.java", "S2 no debe imprimir mas de 10 ficheros");

        byte[] buenoBytes = Files.readAllBytes(dir.resolve("home/repos/demo/sonar/ultimo.xlsx"));

        // S1: cargar malo (no zip y DOCTYPE) no pisa ultimo.xlsx
        Path maloZip = dir.resolve("malo.xlsx");
        Files.writeString(maloZip, "basura", StandardCharsets.UTF_8);
        CliOut bad1 = runIde(ideClasses, home, "sonar", "demo", maloZip.toString());
        assertEquals(2, bad1.exitCode(), "malo.xlsx debe salir con 2");
        assertContains(bad1.stderr(), "malo.xlsx", "debe nombrar malo.xlsx");
        assertNotContains(bad1.stderr(), "ultimo.xlsx", "no debe nombrar ultimo.xlsx");

        Path maloDoc = dir.resolve("malo_doc.xlsx");
        writeRealShapeXlsx(maloDoc, "2026-12-03",
                List.of(List.of("Rule name", "Count")),
                List.of(List.of("Severity", "Message", "Issue Type", "Path")),
                true);
        CliOut bad2 = runIde(ideClasses, home, "sonar", "demo", maloDoc.toString());
        assertEquals(2, bad2.exitCode(), "malo_doc.xlsx debe salir con 2");
        assertContains(bad2.stderr(), "malo_doc.xlsx: el fichero trae DOCTYPE y no se admite",
                "debe dar error literal DOCTYPE con malo_doc.xlsx");

        byte[] afterBytes = Files.readAllBytes(dir.resolve("home/repos/demo/sonar/ultimo.xlsx"));
        assertTrue(java.util.Arrays.equals(buenoBytes, afterBytes), "ultimo.xlsx no debe haberse pisado");

        // S3: XlsxReader.read con displayName
        boolean threwDoc = false;
        try {
            XlsxReader.read(maloDoc, SonarConfig.load(repo), "mi-informe.xlsx");
        } catch (XlsxReader.InvalidXlsxException e) {
            threwDoc = true;
            assertEquals("mi-informe.xlsx: el fichero trae DOCTYPE y no se admite", e.getMessage(),
                    "mensaje DOCTYPE con displayName");
        }
        assertTrue(threwDoc, "XlsxReader.read con DOCTYPE debe lanzar InvalidXlsxException");

        // S1: SonarService.uploadAndAnalyze mantiene ultimo.name y no pisa bueno con malo
        SonarService svc = new SonarService(AppConfig.load(home));
        RepoConfig rc = new RepoConfig("demo", repo, "", "java", "", "");
        SonarReport rep = svc.uploadAndAnalyze(rc, Files.readAllBytes(bueno), "subido-bueno.xlsx");
        assertEquals("subido-bueno.xlsx", rep.sourceFile(), "sourceFile debe usar displayName");
        boolean threwUpload = false;
        try {
            svc.uploadAndAnalyze(rc, "nozip".getBytes(StandardCharsets.UTF_8), "subido-malo.xlsx");
        } catch (XlsxReader.InvalidXlsxException e) {
            threwUpload = true;
            assertContains(e.getMessage(), "subido-malo.xlsx", "uploadAndAnalyze debe nombrar displayName");
        }
        assertTrue(threwUpload, "uploadAndAnalyze invalido debe lanzar InvalidXlsxException");
        SonarService.OptionalReport latest = svc.loadLatestIfPresent(rc);
        assertTrue(latest.loaded(), "debe seguir cargado el bueno");
        assertEquals("subido-bueno.xlsx", latest.report().sourceFile(), "sourceFile anterior debe seguir intacto");
    }

    /**
     * Escribe un .xlsx valido con las 5 hojas reales y strings compartidos.
     */
    public static void writeRealShapeXlsx(
            Path out,
            String fechaValor,
            List<List<String>> byRuleRows,
            List<List<String>> breakdownRows,
            boolean injectDoctype) throws IOException {
        Files.createDirectories(out.getParent());
        List<String> shared = new ArrayList<>();
        Map<String, Integer> sharedIdx = new LinkedHashMap<>();

        List<List<String>> execRows = new ArrayList<>();
        execRows.add(List.of("Executive Summary", ""));
        if (fechaValor != null && !fechaValor.isBlank()) {
            execRows.add(List.of("Fecha de Análisis", fechaValor));
        }

        String s1 = buildSheetXml(execRows, shared, sharedIdx);
        String s2 = buildSheetXml(byRuleRows, shared, sharedIdx);
        String s3 = buildSheetXml(breakdownRows, shared, sharedIdx);
        String s4 = buildSheetXml(List.of(List.of("Security Hotspots Breakdown")), shared, sharedIdx);
        String s5 = buildSheetXml(List.of(List.of("Reviewed Hotspots Breakdown")), shared, sharedIdx);

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out))) {
            writeZipEntry(zos, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/sharedStrings.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/>
                    </Types>
                    """);
            writeZipEntry(zos, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            String wbPrefix = injectDoctype
                    ? "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE foo [<!ENTITY xxe \"boom\">]>\n"
                    : "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
            writeZipEntry(zos, "xl/workbook.xml", wbPrefix + """
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets>
                        <sheet name="Executive Summary" sheetId="1" r:id="rId1"/>
                        <sheet name="Issues by Rule" sheetId="2" r:id="rId2"/>
                        <sheet name="Issues Breakdown" sheetId="3" r:id="rId3"/>
                        <sheet name="Security Hotspots Breakdown" sheetId="4" r:id="rId4"/>
                        <sheet name="Reviewed Hotspots Breakdown" sheetId="5" r:id="rId5"/>
                      </sheets>
                    </workbook>
                    """);
            writeZipEntry(zos, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
                      <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet3.xml"/>
                      <Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet4.xml"/>
                      <Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet5.xml"/>
                      <Relationship Id="rId6" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings" Target="sharedStrings.xml"/>
                    </Relationships>
                    """);
            writeZipEntry(zos, "xl/sharedStrings.xml", buildSharedStringsXml(shared));
            writeZipEntry(zos, "xl/worksheets/sheet1.xml", s1);
            writeZipEntry(zos, "xl/worksheets/sheet2.xml", s2);
            writeZipEntry(zos, "xl/worksheets/sheet3.xml", s3);
            writeZipEntry(zos, "xl/worksheets/sheet4.xml", s4);
            writeZipEntry(zos, "xl/worksheets/sheet5.xml", s5);
        }
    }

    private static String buildSheetXml(
            List<List<String>> rows, List<String> shared, Map<String, Integer> sharedIdx) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            int rowNum = r + 1;
            sb.append("<row r=\"").append(rowNum).append("\">");
            List<String> cols = rows.get(r);
            for (int c = 0; c < cols.size(); c++) {
                String val = cols.get(c);
                if (val == null || val.isEmpty()) {
                    continue;
                }
                String ref = colLetter(c) + rowNum;
                if (val.startsWith("SERIAL:")) {
                    sb.append("<c r=\"").append(ref).append("\"><v>")
                            .append(escXml(val.substring("SERIAL:".length()))).append("</v></c>");
                } else {
                    int idx = sharedIdx.computeIfAbsent(val, k -> {
                        shared.add(k);
                        return shared.size() - 1;
                    });
                    sb.append("<c r=\"").append(ref).append("\" t=\"s\"><v>").append(idx).append("</v></c>");
                }
            }
            sb.append("</row>");
        }
        sb.append("</sheetData></worksheet>");
        return sb.toString();
    }

    private static String buildSharedStringsXml(List<String> shared) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" count=\"")
                .append(shared.size()).append("\" uniqueCount=\"").append(shared.size()).append("\">");
        for (String s : shared) {
            sb.append("<si><t>").append(escXml(s)).append("</t></si>");
        }
        sb.append("</sst>");
        return sb.toString();
    }

    private static String colLetter(int idx) {
        StringBuilder sb = new StringBuilder();
        int n = idx + 1;
        while (n > 0) {
            int rem = (n - 1) % 26;
            sb.insert(0, (char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return sb.toString();
    }

    private static String escXml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static void writeZipEntry(ZipOutputStream zos, String name, String xml) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(xml.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    /** C4 y R5-2: el tope cuenta incidencias (filas de datos, sin la cabecera): 24.000 cargan con la memoria de la orden; 24.001 salen con 2 en menos de 5 s. */
    private static void testTopeDeFilasConLaMemoriaDelLanzador(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        registerRepo(ideClasses, home, "demo", repo);
        int tope = XlsxReader.MAX_INCIDENTS;
        String topeTexto = String.format(java.util.Locale.GERMANY, "%,d", tope);

        Path justo = dir.resolve("sonar-" + tope + ".xlsx");
        writeBigXlsx(justo, tope, "src/main/java/demo/App.java", 10, false, FILA_REAL_MENSAJE);
        CliOut ok = runIde(ideClasses, home, "sonar", "demo", justo.toString(), "--json");
        assertTrue(ok.exitCode() == 0 || ok.exitCode() == 1, topeTexto + " incidencias: salida " + ok.exitCode() + " " + ok.stderr());
        assertContains(ok.stdout(), "\"totalLeidas\":" + tope, topeTexto + " incidencias: las lee todas");
        assertNoTrace(ok, topeTexto + " incidencias");

        Path pasado = dir.resolve("sonar-" + (tope + 1) + ".xlsx");
        writeBigXlsx(pasado, tope + 1, "src/main/java/demo/App.java", 10, false, FILA_REAL_MENSAJE);
        long t0 = System.nanoTime();
        CliOut res = runIde(ideClasses, home, "sonar", "demo", pasado.toString());
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertEquals(2, res.exitCode(), "una incidencia mas que el tope con -Xmx96m debe salir con 2: " + res.stderr());
        assertContains(res.stderr(), topeTexto + " incidencias", "dice el tope de incidencias");
        assertContains(res.stderr(), "sonar-" + (tope + 1) + ".xlsx", "nombra el fichero");
        assertNoTrace(res, "una incidencia mas que el tope");
        assertTrue(ms < 5_000, "una incidencia mas que el tope se rechaza en menos de 5 s: " + ms + " ms");

        // D2: las filas vacias o con solo espacios que deja Excel no cuentan como incidencias (ni agotan la memoria)
        Path justoVacias = dir.resolve("sonar-" + tope + "-vacias.xlsx");
        addToSheet(justo, justoVacias, FILAS_VACIAS + unMillonDeFilasVacias());
        CliOut okVacias = runIde(ideClasses, home, "sonar", "demo", justoVacias.toString(), "--json");
        assertTrue(okVacias.exitCode() == 0 || okVacias.exitCode() == 1,
                topeTexto + " incidencias y filas vacias: salida " + okVacias.exitCode() + " " + okVacias.stderr());
        assertContains(okVacias.stdout(), "\"totalLeidas\":" + tope, topeTexto + " incidencias y filas vacias: las lee todas");
        assertNoTrace(okVacias, topeTexto + " incidencias y filas vacias");

        Path pasadoVacias = dir.resolve("sonar-" + (tope + 1) + "-vacias.xlsx");
        addToSheet(pasado, pasadoVacias, FILAS_VACIAS);
        long t1 = System.nanoTime();
        CliOut resVacias = runIde(ideClasses, home, "sonar", "demo", pasadoVacias.toString());
        long msVacias = (System.nanoTime() - t1) / 1_000_000;
        assertEquals(2, resVacias.exitCode(), "una incidencia mas que el tope, con filas vacias, sale con 2: " + resVacias.stderr());
        assertContains(resVacias.stderr(), topeTexto + " incidencias", "con filas vacias dice el tope de incidencias");
        assertNoTrace(resVacias, "una incidencia mas que el tope con filas vacias");
        assertTrue(msVacias < 5_000, "con filas vacias se rechaza en menos de 5 s: " + msVacias + " ms");
    }

    /** Lo que deja Excel al final de la hoja: una fila vacia con formato y otra con una celda de solo espacios. */
    static final String FILAS_VACIAS = "<row r=\"999998\" ht=\"15\" customHeight=\"1\"/>"
            + "<row r=\"999999\"><c r=\"A999999\" t=\"inlineStr\"><is><t xml:space=\"preserve\">   </t></is></c></row>";

    /** Un millon de filas vacias: no son incidencias y tampoco pueden guardarse (con -Xmx96m no cabrian). */
    static String unMillonDeFilasVacias() {
        StringBuilder sb = new StringBuilder(20_000_000);
        for (int r = 1_000_000; r < 2_000_000; r++) {
            sb.append("<row r=\"").append(r).append("\"/>");
        }
        return sb.toString();
    }

    /** Copia un .xlsx de {@link #writeBigXlsx} y anade {@code xml} al final de la hoja de datos. */
    static void addToSheet(Path in, Path out, String xml) throws IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(in.toFile());
                ZipOutputStream zos = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(out)))) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                byte[] bytes = zip.getInputStream(e).readAllBytes();
                if ("xl/worksheets/sheet1.xml".equals(e.getName())) {
                    bytes = new String(bytes, StandardCharsets.UTF_8).replace("</sheetData>", xml + "</sheetData>")
                            .getBytes(StandardCharsets.UTF_8);
                }
                zos.putNextEntry(new ZipEntry(e.getName()));
                zos.write(bytes);
                zos.closeEntry();
            }
        }
    }

    /**
     * R5-4: 24.000 incidencias con 5 entidades predefinidas en cada mensaje (120.000 en total) pasan de las 100.000 que el
     * JDK deja leer por defecto: se leen todas. El DOCTYPE sigue prohibido (lo prueba testSeguridadDoctypeYNoZip).
     */
    private static void testEntidadesPredefinidasSinLimite(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        registerRepo(ideClasses, home, "demo", repo);
        int filas = XlsxReader.MAX_INCIDENTS;

        Path xlsx = dir.resolve("entidades.xlsx");
        writeBigXlsx(xlsx, filas, "src/main/java/demo/App.java", 10, false, FILA_REAL_MENSAJE, " &quot;a&quot; &amp; &lt;b&gt;");
        CliOut res = runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json");
        assertTrue(res.exitCode() == 0 || res.exitCode() == 1, "24.000 incidencias con entidades se leen: " + res.exitCode() + " " + res.stderr());
        assertContains(res.stdout(), "\"totalLeidas\":" + filas, "las 24.000 leidas");
        assertNoTrace(res, "entidades");
    }

    private static void testTopeDe50MbConLaMemoriaDelLanzador(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        registerRepo(ideClasses, home, "demo", repo);

        Path gordo = dir.resolve("gordo.xlsx");
        writeXlsxWithHugeString(gordo, 60L * 1024L * 1024L);
        CliOut res = runIde(ideClasses, home, "sonar", "demo", gordo.toString());
        assertEquals(2, res.exitCode(), "60 MB descomprimidos con -Xmx96m debe salir con 2: " + res.stderr());
        assertContains(res.stderr(), "50 MB", "dice el tope de bytes");
        assertContains(res.stderr(), "gordo.xlsx", "nombra el fichero");
        assertNoTrace(res, "60 MB");
    }

    private static void testVeinteMilFilasConLaMemoriaDelLanzador(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        Path src = repo.resolve("src/main/java/demo/App.java");
        Files.createDirectories(src.getParent());
        StringBuilder code = new StringBuilder("package demo;\npublic class App {\n");
        for (int i = 3; i <= 2010; i++) {
            code.append("  int v").append(i).append(" = ").append(i).append(";\n");
        }
        Files.writeString(src, code.append("}\n").toString(), StandardCharsets.UTF_8);
        git(repo, "add", "src/main/java/demo/App.java");
        git(repo, "commit", "-m", "app");
        registerRepo(ideClasses, home, "demo", repo);

        Path xlsx = dir.resolve("sonar-20000.xlsx");
        writeBigXlsx(xlsx, 20_000, "src/main/java/demo/App.java", 2000, true);
        CliOut res = runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json");
        assertTrue(res.exitCode() == 0 || res.exitCode() == 1, "20.000 filas con -Xmx96m se cargan: " + res.exitCode() + " " + res.stderr());
        assertContains(res.stdout(), "\"totalFiltradas\":20000", "las 20.000 filas cargadas");
        assertNoTrace(res, "20.000 filas");
    }

    private static void assertNoTrace(CliOut res, String caso) {
        String all = res.stdout().length() > 2000 ? res.stderr() : res.stdout() + res.stderr();
        assertNotContains(all, "OutOfMemoryError", caso + ": sin OutOfMemoryError");
        assertNotContains(all, "Exception in thread", caso + ": sin traza");
        assertNotContains(all, "\tat ", caso + ": sin traza");
    }

    /**
     * Escribe, en streaming, un .xlsx con una sola hoja «Issues Breakdown» de {@code dataRows} filas de datos.
     * Cada fila lleva un mensaje propio (cadenas compartidas unicas, como en un informe real). Con
     * {@code requiredOnly} solo van las cuatro columnas obligatorias (filas mas cortas).
     */
    static void writeBigXlsx(Path out, int dataRows, String path, int maxLine, boolean requiredOnly) throws IOException {
        writeBigXlsx(out, dataRows, path, maxLine, requiredOnly, 0);
    }

    /** Como la anterior; con {@code messageChars} > 0 cada mensaje propio mide justo eso (un informe real: unos 120). */
    static void writeBigXlsx(Path out, int dataRows, String path, int maxLine, boolean requiredOnly, int messageChars)
            throws IOException {
        writeBigXlsx(out, dataRows, path, maxLine, requiredOnly, messageChars, "");
    }

    /** Como la anterior; {@code messageTail} (XML ya escapado, por ejemplo con entidades) se añade al final de cada mensaje propio. */
    static void writeBigXlsx(Path out, int dataRows, String path, int maxLine, boolean requiredOnly, int messageChars,
            String messageTail) throws IOException {
        Files.createDirectories(out.getParent());
        String[] fixed = {"Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags",
                "CRITICAL", "MAJOR", "Java", "BUG", "VULNERABILITY", "App.java", path, "bug"};
        try (ZipOutputStream zos = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(out)))) {
            writeZipEntry(zos, "[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
            writeZipEntry(zos, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Issues Breakdown\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            writeZipEntry(zos, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" "
                    + "Target=\"worksheets/sheet1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" "
                    + "Target=\"sharedStrings.xml\"/></Relationships>");

            zos.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            var sst = new java.io.BufferedWriter(new java.io.OutputStreamWriter(zos, StandardCharsets.UTF_8));
            sst.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?><sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
            for (String f : fixed) {
                sst.write("<si><t>" + escXml(f) + "</t></si>");
            }
            for (int i = 0; i < dataRows; i++) {
                sst.write("<si><t>" + message(i, messageChars) + messageTail + "</t></si>");
            }
            sst.write("</sst>");
            sst.flush();
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            var sheet = new java.io.BufferedWriter(new java.io.OutputStreamWriter(zos, StandardCharsets.UTF_8));
            sheet.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
            String[] header = requiredOnly
                    ? new String[]{"Severity", "Message", "Issue Type", "Path"}
                    : new String[]{"Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"};
            sheet.write("<row r=\"1\">");
            for (int c = 0; c < header.length; c++) {
                sheet.write("<c r=\"" + colLetter(c) + "1\" t=\"s\"><v>" + indexOf(fixed, header[c]) + "</v></c>");
            }
            sheet.write("</row>");
            for (int i = 0; i < dataRows; i++) {
                int r = i + 2;
                int sev = indexOf(fixed, i % 3 == 0 ? "CRITICAL" : "MAJOR");
                int type = indexOf(fixed, i % 2 == 0 ? "BUG" : "VULNERABILITY");
                int msg = fixed.length + i;
                sheet.write("<row r=\"" + r + "\">");
                if (requiredOnly) {
                    sheet.write(sCell("A", r, sev) + sCell("B", r, msg) + sCell("C", r, type) + sCell("D", r, indexOf(fixed, path)));
                } else {
                    sheet.write(sCell("A", r, sev) + sCell("B", r, msg) + sCell("C", r, indexOf(fixed, "Java"))
                            + sCell("D", r, type) + sCell("E", r, indexOf(fixed, "App.java"))
                            + sCell("F", r, indexOf(fixed, path))
                            + "<c r=\"G" + r + "\"><v>" + (3 + i % Math.max(1, maxLine - 2)) + "</v></c>"
                            + sCell("H", r, indexOf(fixed, "bug")));
                }
                sheet.write("</row>");
            }
            sheet.write("</sheetData></worksheet>");
            sheet.flush();
            zos.closeEntry();
        }
    }

    private static String message(int i, int chars) {
        String base = "Avoid magic number in method m" + i + " of the service";
        if (chars <= base.length()) {
            return base;
        }
        return base + " ".repeat(1) + "lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor ".repeat(4)
                .substring(0, chars - base.length() - 1);
    }

    /** Un .xlsx diminuto en disco (comprimido) con una sola cadena compartida de {@code chars} caracteres. */
    static void writeXlsxWithHugeString(Path out, long chars) throws IOException {
        Files.createDirectories(out.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out))) {
            writeZipEntry(zos, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Issues Breakdown\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            zos.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            byte[] chunk = "a".repeat(64 * 1024).getBytes(StandardCharsets.UTF_8);
            zos.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?><sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><si><t>".getBytes(StandardCharsets.UTF_8));
            for (long written = 0; written < chars; written += chunk.length) {
                zos.write(chunk);
            }
            zos.write("</t></si></sst>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }

    private static String sCell(String col, int row, int sharedIndex) {
        return "<c r=\"" + col + row + "\" t=\"s\"><v>" + sharedIndex + "</v></c>";
    }

    private static int indexOf(String[] arr, String v) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i].equals(v)) {
                return i;
            }
        }
        throw new IllegalArgumentException(v);
    }

    /** TP7: un Bug Critical en pom.xml o en un .kt cuenta; el motivo del Javadoc solo se aplica a .java. */
    private static void testSinFiltroDeLenguajeYJavadocSoloEnJava(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        String documented = "/**\n * Doc.\n */\nfun f() {}\n";
        Files.writeString(repo.resolve("pom.xml"), "<project>\n  <modelVersion>4.0.0</modelVersion>\n</project>\n",
                StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/kotlin"));
        Files.writeString(repo.resolve("src/main/kotlin/Foo.kt"), documented, StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/java/demo"));
        Files.writeString(repo.resolve("src/main/java/demo/Foo.java"), documented.replace("fun f()", "void f()"),
                StandardCharsets.UTF_8);
        git(repo, "add", "pom.xml", "src/main/kotlin/Foo.kt", "src/main/java/demo/Foo.java");
        git(repo, "commit", "-m", "files");
        registerRepo(ideClasses, home, "demo", repo);

        List<List<String>> rows = List.of(
                List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                List.of("CRITICAL", "Remove this", "XML", "BUG", "pom.xml", "pom.xml", "2", ""),
                List.of("MAJOR", "Document this public method.", "Kotlin", "CODE_SMELL", "Foo.kt", "src/main/kotlin/Foo.kt", "4", ""),
                List.of("MAJOR", "Document this public method.", "Java", "CODE_SMELL", "Foo.java", "src/main/java/demo/Foo.java", "4", ""),
                List.of("MINOR", "Rename this", "Kotlin", "CODE_SMELL", "Foo.kt", "src/main/kotlin/Foo.kt", "4", ""));
        Path xlsx = dir.resolve("varios-lenguajes.xlsx");
        writeRealShapeXlsx(xlsx, "2026-12-03", List.of(List.of("Rule name", "Count")), rows, false);

        CliOut res = runIde(ideClasses, home, "sonar", "demo", xlsx.toString(), "--json");
        assertContains(res.stdout(), "\"totalLeidas\":4", "las 4 filas leidas");
        assertContains(res.stdout(), "\"totalFiltradas\":3", "cuentan pom.xml, Foo.kt y Foo.java; la Minor queda fuera");
        assertContains(jsonRowOf(res.stdout(), "pom.xml"), "\"motivo\":\"cuadra\"", "pom.xml cuenta y cuadra");
        assertContains(jsonRowOf(res.stdout(), "src/main/kotlin/Foo.kt"), "\"motivo\":\"cuadra\"",
                "el motivo del Javadoc no se aplica a un .kt");
        assertContains(jsonRowOf(res.stdout(), "src/main/java/demo/Foo.java"), "pide Javadoc y ya está puesto",
                "en un .java el motivo del Javadoc sigue");
    }

    /** TP9: el dia y el mes llevan 1 o 2 cifras y la fecha se valida; una que no existe da «sin fecha legible» y sigue. */
    private static void testFechaConDiaDeUnaCifraYFechaInexistente(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"));
        Path f = repo.resolve("src/main/java/demo/Old.java");
        Files.createDirectories(f.getParent());
        Files.writeString(f, "class Old {\n  int x = 1;\n}\n", StandardCharsets.UTF_8);
        gitWithDate(repo, "2026-12-02T10:00:00Z", "add", "src/main/java/demo/Old.java");
        gitWithDate(repo, "2026-12-02T10:00:00Z", "commit", "-m", "despues");
        registerRepo(ideClasses, home, "demo", repo);

        List<List<String>> rows = List.of(
                List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                List.of("MAJOR", "Algo", "Java", "BUG", "Old.java", "src/main/java/demo/Old.java", "2", ""));

        Path unaCifra = dir.resolve("5-11.xlsx");
        writeRealShapeXlsx(unaCifra, "5/11/2026", List.of(List.of("Rule name", "Count")), rows, false);
        CliOut ok = runIde(ideClasses, home, "sonar", "demo", unaCifra.toString(), "--json");
        assertContains(ok.stdout(), "\"analysisDateIso\":\"2026-11-05\"", "5/11/2026 se lee como 5 de noviembre");
        assertContains(ok.stdout(), "\"ficherosCambiadosTrasFecha\":1", "con esa fecha, el commit de diciembre cuenta");

        for (String inexistente : List.of("45/45/2026", "31/02/2026", "2026-13-45")) {
            Path bad = dir.resolve("mala-" + inexistente.replace('/', '-') + ".xlsx");
            writeRealShapeXlsx(bad, inexistente, List.of(List.of("Rule name", "Count")), rows, false);
            CliOut json = runIde(ideClasses, home, "sonar", "demo", bad.toString(), "--json");
            assertContains(json.stdout(), "\"analysisDateIso\":\"\"", inexistente + " no es una fecha: sin fecha");
            assertContains(json.stdout(), "\"totalFiltradas\":1", inexistente + ": el informe se carga igual");
            CliOut text = runIde(ideClasses, home, "sonar", "demo", bad.toString());
            assertContains(text.stdout(), "Fecha de análisis no legible", inexistente + ": lo dice en texto");
            assertNotContains(text.stdout(), "el análisis es del día", inexistente + ": no inventa un dia");
        }
    }

    /** La fila del JSON de la orden cuyo path es {@code path}: desde su clave hasta el cierre del objeto. */
    private static String jsonRowOf(String json, String path) {
        int at = json.indexOf("\"path\":\"" + path + "\"");
        assertTrue(at >= 0, "el JSON lleva una fila con el path " + path);
        return json.substring(at, json.indexOf('}', at));
    }

    private static void registerRepo(Path ideClasses, Path home, String id, Path repo) throws Exception {
        CliOut res = runIde(ideClasses, home, "repo", "add", id, repo.toString());
        assertEquals(0, res.exitCode(), "repo add fallo: " + res.stderr());
    }

    private record CliOut(int exitCode, String stdout, String stderr) {}

    private static CliOut runIde(Path ideClasses, Path home, String... args)
            throws IOException, InterruptedException {
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        cmd.addAll(LAUNCHER_JVM_FLAGS);
        cmd.add("-cp");
        cmd.add(ideClasses.toString());
        cmd.add("ide.Ide");
        cmd.addAll(List.of(args));

        ExternalProcess.Result res = ExternalProcess.run(
                new ExternalProcess.Options(cmd, home,
                        e -> e.put("IDEFALSO_HOME", home.toAbsolutePath().toString()),
                        null, null, null, 5_000_000, 60_000L),
                null);
        return new CliOut(res.exitCode(), res.stdout(), res.stderr());
    }

    private static Path initRepo(Path dir) throws Exception {
        Files.createDirectories(dir);
        git(dir, "init", "-b", "main");
        git(dir, "config", "user.name", "Test");
        git(dir, "config", "user.email", "test@local");
        git(dir, "config", "commit.gpgsign", "false");
        Files.writeString(dir.resolve("README.md"), "init\n", StandardCharsets.UTF_8);
        git(dir, "add", "README.md");
        git(dir, "commit", "-m", "init");
        return dir;
    }

    private static void writePrProperties(Path repo, String content) throws IOException {
        Path p = repo.resolve(".idefalso/pr.properties");
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    private static void git(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        var res = ExternalProcess.run(cmd, dir, 15_000);
        if (res.exitCode() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " exit=" + res.exitCode()
                    + " err=" + res.stderr());
        }
    }

    private static void gitWithDate(Path dir, String isoDate, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        var res = ExternalProcess.run(new ExternalProcess.Options(
                cmd, dir, e -> {
                    e.put("GIT_AUTHOR_DATE", isoDate);
                    e.put("GIT_COMMITTER_DATE", isoDate);
                }, null, null, null, 1_000_000, 15_000L), null);
        if (res.exitCode() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " exit=" + res.exitCode()
                    + " err=" + res.stderr());
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | esperado=" + expected + " actual=" + actual);
        }
    }

    private static void assertContains(String haystack, String needle, String msg) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError(msg + " | falta '" + needle + "' en:\n" + haystack);
        }
    }

    private static void assertNotContains(String haystack, String needle, String msg) {
        if (haystack != null && haystack.contains(needle)) {
            throw new AssertionError(msg + " | no debia contener '" + needle + "' en:\n" + haystack);
        }
    }
}
