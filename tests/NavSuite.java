import ide.nav.DefinitionCandidate;
import ide.nav.FieldSymbol;
import ide.nav.FileOutline;
import ide.nav.IndexStats;
import ide.nav.JavaIndex;
import ide.nav.MethodSymbol;
import ide.nav.TypeKind;
import ide.nav.TypeSymbol;
import ide.nav.Usage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

public final class NavSuite {

    private static final Path WORKSPACE = Path.of("").toAbsolutePath().normalize();
    private static final Path FIXTURE = WORKSPACE.resolve("tests/fixtures/nav-repo");
    private static final Path SUITE_HOME = WORKSPACE.resolve(".test-home/nav-suite");

    private record DefCase(String label, String file, int line, int col, String expectedFile, int expectedLine,
                           DefinitionCandidate.Kind expectedKind, String expectedQualifiedName) {}

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--benchmark".equals(args[0])) {
            runBenchmark();
            return;
        }

        deleteTree(SUITE_HOME);
        Files.createDirectories(SUITE_HOME);

        List<TestCase> cases = List.of(
                new TestCase("01_outlineMatchesAllFixtureFiles", NavSuite::test01_outline),
                new TestCase("02_definitionAtTable27Cases", NavSuite::test02_definitionAtTable),
                new TestCase("03_incrementalUpdateAndDeletes", NavSuite::test03_incrementalAndDeletes),
                new TestCase("04_syntaxErrorTolerated", NavSuite::test04_syntaxErrorTolerated),
                new TestCase("05_usagesExactWordOnly", NavSuite::test05_usagesExactWordOnly),
                new TestCase("06_findTypeAndFindMethod", NavSuite::test06_findTypeAndFindMethod),
                new TestCase("07_javaLevelConfiguration", NavSuite::test07_javaLevelConfiguration)
        );

        int passed = 0;
        List<String> failures = new ArrayList<>();
        for (TestCase tc : cases) {
            Path workDir = SUITE_HOME.resolve(tc.name());
            Files.createDirectories(workDir);
            try {
                tc.fn().run(workDir);
                System.out.println("PASS " + tc.name());
                passed++;
            } catch (Throwable t) {
                System.out.println("FAIL " + tc.name() + ": " + t.getMessage());
                t.printStackTrace(System.out);
                failures.add(tc.name() + ": " + t.getMessage());
            }
        }

        System.out.println();
        System.out.println("Resumen: " + passed + "/" + cases.size() + " tests en verde.");
        if (!failures.isEmpty()) {
            System.exit(1);
        }
    }

    @FunctionalInterface
    private interface TestBody {
        void run(Path workDir) throws Exception;
    }

    private record TestCase(String name, TestBody fn) {}

    private static void test01_outline(Path workDir) throws Exception {
        JavaIndex index = JavaIndex.open(FIXTURE);
        IndexStats stats = index.update();
        assertEquals(13, stats.totalFiles(), "totalFiles en nav-repo");
        assertEquals(13, stats.parsedFiles(), "parsedFiles inicial");

        FileOutline orderOutline = index.outline(Path.of("src/com/acme/model/Order.java"));
        assertEquals("com.acme.model", orderOutline.packageName(), "paquete de Order");
        assertEquals(3, orderOutline.types().size(), "Order + LineItem + Summary");
        assertType(orderOutline.types().get(0), "Order", "com.acme.model.Order", TypeKind.CLASS, 6);
        assertType(orderOutline.types().get(1), "LineItem", "com.acme.model.Order.LineItem", TypeKind.CLASS, 48);
        assertType(orderOutline.types().get(2), "Summary", "com.acme.model.Order.Summary", TypeKind.CLASS, 64);

        MethodSymbol add1 = findOutlineMethod(orderOutline, "addItem", 1);
        assertEquals(List.of("LineItem item"), add1.parameters(), "parametros addItem(1)");
        assertEquals("void", add1.returnType(), "retorno addItem(1)");
        assertEquals(35, add1.startLine(), "startLine addItem(1)");
        assertEquals(38, add1.endLine(), "endLine addItem(1)");

        MethodSymbol add3 = findOutlineMethod(orderOutline, "addItem", 3);
        assertEquals(List.of("String sku", "Money price", "int qty"), add3.parameters(), "parametros addItem(3)");
        assertEquals(40, add3.startLine(), "startLine addItem(3)");
        assertEquals(42, add3.endLine(), "endLine addItem(3)");

        FileOutline moneyOutline = index.outline(Path.of("src/com/acme/model/Money.java"));
        assertEquals(1, moneyOutline.types().size(), "Money record");
        assertType(moneyOutline.types().get(0), "Money", "com.acme.model.Money", TypeKind.RECORD, 5);
        assertTrue(hasField(moneyOutline.fields(), "amount"), "Money tiene campo amount");
        assertTrue(hasField(moneyOutline.fields(), "currency"), "Money tiene campo currency");

        FileOutline statusOutline = index.outline(Path.of("src/com/acme/model/OrderStatus.java"));
        assertType(statusOutline.types().get(0), "OrderStatus", "com.acme.model.OrderStatus", TypeKind.ENUM, 3);
        assertTrue(hasField(statusOutline.fields(), "PAID"), "OrderStatus tiene constante PAID");

        FileOutline policyOutline = index.outline(Path.of("src/com/acme/pricing/DiscountPolicy.java"));
        assertType(policyOutline.types().get(0), "DiscountPolicy", "com.acme.pricing.DiscountPolicy", TypeKind.INTERFACE, 5);
        assertEquals(3, policyOutline.methods().size(), "compute + 2 apply default");

        FileOutline ctrlOutline = index.outline(Path.of("src/com/acme/web/OrderController.java"));
        TypeSymbol ctrlType = ctrlOutline.types().get(0);
        assertTrue(ctrlType.annotations().contains("RestController"), "OrderController tiene @RestController");
        MethodSymbol listOrders = findOutlineMethod(ctrlOutline, "listOrders", 0);
        assertTrue(listOrders.annotations().contains("GetMapping"), "listOrders tiene @GetMapping");
        assertEquals("List<Order>", listOrders.returnType(), "retorno listOrders");

        FileOutline svcOutline = index.outline(Path.of("src/org/springframework/stereotype/Service.java"));
        assertType(svcOutline.types().get(0), "Service", "org.springframework.stereotype.Service", TypeKind.ANNOTATION, 6);
    }

    private static void test02_definitionAtTable(Path workDir) throws Exception {
        JavaIndex index = JavaIndex.open(FIXTURE);
        index.update();

        String orderSvc = "src/com/acme/service/OrderService.java";
        String orderJava = "src/com/acme/model/Order.java";
        String moneyJava = "src/com/acme/model/Money.java";
        String statusJava = "src/com/acme/model/OrderStatus.java";
        String policyJava = "src/com/acme/pricing/DiscountPolicy.java";
        String vipJava = "src/com/acme/pricing/VipDiscountPolicy.java";
        String repoJava = "src/com/acme/repo/Repository.java";
        String helperJava = "src/com/acme/service/OrderHelper.java";
        String ctrlJava = "src/com/acme/web/OrderController.java";
        String serviceAnn = "src/org/springframework/stereotype/Service.java";
        String getMappingAnn = "src/org/springframework/web/bind/annotation/GetMapping.java";

        List<DefCase> table = List.of(
                new DefCase("anotacion @Service", orderSvc, 15, 2, serviceAnn, 6, DefinitionCandidate.Kind.TYPE, null),
                new DefCase("tipo importado Repository", orderSvc, 18, 19, repoJava, 5, DefinitionCandidate.Kind.TYPE, null),
                new DefCase("tipo importado Order", orderSvc, 18, 30, orderJava, 6, DefinitionCandidate.Kind.TYPE, null),
                new DefCase("tipo java.lang.String", orderSvc, 18, 37, null, 0, DefinitionCandidate.Kind.EXTERNAL_TYPE, "java.lang.String"),
                new DefCase("tipo mismo paquete OrderHelper", orderSvc, 20, 19, helperJava, 5, DefinitionCandidate.Kind.TYPE, null),
                new DefCase("sobrecarga misma clase 2 args", orderSvc, 29, 21, orderSvc, 32, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("sobrecarga misma clase 3 args", orderSvc, 33, 16, orderSvc, 36, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("constructor new Money", orderSvc, 33, 46, moneyJava, 5, DefinitionCandidate.Kind.TYPE, null),
                new DefCase("default interface apply 2 args", orderSvc, 37, 32, policyJava, 9, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("default interface apply 3 args", orderSvc, 38, 34, policyJava, 14, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("import estatico floorZero", orderSvc, 39, 16, vipJava, 15, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("metodo interfaz generica findById", orderSvc, 43, 33, repoJava, 7, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("clase interna importada LineItem", orderSvc, 44, 9, orderJava, 48, DefinitionCandidate.Kind.TYPE, null),
                new DefCase("sobrecarga addItem 1 arg", orderSvc, 45, 15, orderJava, 35, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("sobrecarga addItem 3 args", orderSvc, 46, 15, orderJava, 40, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("constante enum PAID", orderSvc, 47, 38, statusJava, 5, DefinitionCandidate.Kind.FIELD, null),
                new DefCase("format en Order", orderSvc, 48, 27, orderJava, 44, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("format en OrderStatus", orderSvc, 49, 24, statusJava, 13, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("format en Money", orderSvc, 50, 27, moneyJava, 28, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("componente record amount", orderSvc, 51, 32, moneyJava, 5, DefinitionCandidate.Kind.FIELD, null),
                new DefCase("clase interna calificada Summary", orderSvc, 52, 15, orderJava, 64, DefinitionCandidate.Kind.TYPE, null),
                new DefCase("order.items()", orderSvc, 53, 34, orderJava, 27, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("method reference LineItem::subtotal", orderSvc, 54, 75, orderJava, 59, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("encadenado helper.latestOrder", orderSvc, 55, 35, helperJava, 7, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("encadenado .total()", orderSvc, 55, 49, orderJava, 31, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("sobrecarga scale 1 arg en VipDiscountPolicy", vipJava, 12, 31, moneyJava, 16, DefinitionCandidate.Kind.METHOD, null),
                new DefCase("anotacion @GetMapping en OrderController", ctrlJava, 11, 6, getMappingAnn, 6, DefinitionCandidate.Kind.TYPE, null)
        );

        assertTrue(table.size() >= 20, "Debe haber al menos 20 casos");
        for (DefCase dc : table) {
            List<DefinitionCandidate> candidates = index.definitionAt(Path.of(dc.file()), dc.line(), dc.col());
            assertTrue(!candidates.isEmpty(), "Sin candidatos para " + dc.label() + " en " + dc.file() + ":" + dc.line() + ":" + dc.col());
            DefinitionCandidate top = candidates.get(0);
            if (dc.expectedKind() == DefinitionCandidate.Kind.EXTERNAL_TYPE) {
                assertEquals(DefinitionCandidate.Kind.EXTERNAL_TYPE, top.kind(), dc.label());
                assertEquals(dc.expectedQualifiedName(), top.qualifiedName(), dc.label());
            } else {
                String actualFile = top.file() == null ? "<null>" : top.file().toString().replace('\\', '/');
                assertEquals(dc.expectedFile(), actualFile, dc.label() + " fichero (top=" + top + ")");
                assertEquals(dc.expectedLine(), top.line(), dc.label() + " linea (top=" + top + ")");
            }
        }
    }

    private static void test03_incrementalAndDeletes(Path workDir) throws Exception {
        Path repo = workDir.resolve("inc-repo");
        copyTree(FIXTURE, repo);
        Files.createDirectories(repo.resolve("target/generated"));
        Files.writeString(repo.resolve("target/generated/IgnoredTarget.java"),
                "package ignored; public class IgnoredTarget {}\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("build/classes"));
        Files.writeString(repo.resolve("build/classes/IgnoredBuild.java"),
                "package ignored; public class IgnoredBuild {}\n", StandardCharsets.UTF_8);

        JavaIndex index = JavaIndex.open(repo);
        IndexStats s1 = index.update();
        assertEquals(13, s1.totalFiles(), "target/ y build/ deben ignorarse");
        assertEquals(13, s1.parsedFiles(), "primer parseo completo");
        assertEquals(0, s1.skippedFiles(), "ninguno saltado en primer parseo");
        assertTrue(index.findType("IgnoredTarget").isEmpty(), "IgnoredTarget no indexado");
        assertTrue(index.findType("IgnoredBuild").isEmpty(), "IgnoredBuild no indexado");

        IndexStats s2 = index.update();
        assertEquals(0, s2.parsedFiles(), "segundo update sin cambios");
        assertEquals(13, s2.skippedFiles(), "todos saltados");

        Path helper = repo.resolve("src/com/acme/service/OrderHelper.java");
        String orig = Files.readString(helper, StandardCharsets.UTF_8);
        String modified = orig.replace("}\n", "\n    public String addedMethod(String x) { return x; }\n}\n");
        Files.writeString(helper, modified, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(helper, FileTime.from(Instant.now().plusSeconds(5)));

        IndexStats s3 = index.update();
        assertEquals(1, s3.parsedFiles(), "solo 1 fichero reparseado");
        assertEquals(12, s3.skippedFiles(), "12 saltados");
        assertEquals(0, s3.removedFiles(), "ninguno borrado");
        assertTrue(!index.findMethod("addedMethod").isEmpty(), "addedMethod debe aparecer");

        Files.delete(helper);
        IndexStats s4 = index.update();
        assertEquals(12, s4.totalFiles(), "quedan 12 ficheros");
        assertEquals(0, s4.parsedFiles(), "ninguno reparseado al borrar");
        assertEquals(1, s4.removedFiles(), "1 eliminado");
        assertTrue(index.findType("OrderHelper").isEmpty(), "OrderHelper eliminado del indice");
        assertTrue(index.findMethod("addedMethod").isEmpty(), "addedMethod eliminado del indice");
    }

    private static void test04_syntaxErrorTolerated(Path workDir) throws Exception {
        JavaIndex index = JavaIndex.open(FIXTURE);
        IndexStats stats = index.update();
        assertTrue(stats.errorFiles() >= 1, "Debe reportar error en BrokenSyntax.java");

        FileOutline outline = index.outline(Path.of("src/com/acme/broken/BrokenSyntax.java"));
        assertTrue(!outline.types().isEmpty(), "Tipo BrokenSyntax indexado");
        assertTrue(outline.methods().stream().anyMatch(m -> "beforeError".equals(m.name())), "beforeError presente");
        assertTrue(outline.methods().stream().anyMatch(m -> "afterError".equals(m.name())), "afterError presente");
        assertTrue(!index.findMethod("afterError").isEmpty(), "afterError buscable");
    }

    private static void test05_usagesExactWordOnly(Path workDir) throws Exception {
        JavaIndex index = JavaIndex.open(FIXTURE);
        index.update();

        List<Usage> orderUsages = index.usages("Order");
        assertTrue(!orderUsages.isEmpty(), "Debe haber usos de Order");
        for (Usage u : orderUsages) {
            assertTrue(containsExactWord(u.snippet(), "Order"), "Snippet sin palabra exacta Order: " + u);
        }
        boolean leakedOrderHelper = orderUsages.stream()
                .anyMatch(u -> u.file().toString().endsWith("OrderHelper.java") && u.line() == 5);
        assertTrue(!leakedOrderHelper, "No debe hacer match parcial en 'public class OrderHelper'");

        List<Usage> formatUsages = index.usages("format");
        assertTrue(formatUsages.size() >= 6, "Debe encontrar definiciones y llamadas a format");
        boolean leakedFormattedSummary = formatUsages.stream()
                .anyMatch(u -> u.snippet().contains("formattedSummary"));
        assertTrue(!leakedFormattedSummary, "format no debe coincidir con formattedSummary");
    }

    private static void test06_findTypeAndFindMethod(Path workDir) throws Exception {
        JavaIndex index = JavaIndex.open(FIXTURE);
        index.update();

        List<TypeSymbol> exact = index.findType("Order");
        assertTrue(!exact.isEmpty() && "com.acme.model.Order".equals(exact.get(0).qualifiedName()), "findType simple");

        List<TypeSymbol> qualified = index.findType("com.acme.model.Order.LineItem");
        assertEquals(1, qualified.size(), "findType calificado interno");

        List<TypeSymbol> prefix = index.findType("Order");
        assertTrue(prefix.size() >= 4, "findType prefijo Order*");

        List<MethodSymbol> byOwner = index.findMethod("OrderService.calculate");
        assertEquals(3, byOwner.size(), "3 sobrecargas de OrderService.calculate");

        List<MethodSymbol> byPrefix = index.findMethod("calc");
        assertTrue(byPrefix.size() >= 3, "findMethod prefijo calc*");
    }

    private static void test07_javaLevelConfiguration(Path workDir) throws Exception {
        Path plainRepo = workDir.resolve("plain");
        Files.createDirectories(plainRepo);
        JavaIndex def = JavaIndex.open(plainRepo);
        assertEquals(21, def.javaLevel(), "Nivel por defecto 21");

        JavaIndex explicit = JavaIndex.open(plainRepo, 11);
        assertEquals(11, explicit.javaLevel(), "Nivel explicito 11");

        Path pomRepo = workDir.resolve("pom-repo");
        Files.createDirectories(pomRepo);
        Files.writeString(pomRepo.resolve("pom.xml"),
                "<project><properties><maven.compiler.release>17</maven.compiler.release></properties></project>",
                StandardCharsets.UTF_8);
        JavaIndex fromPom = JavaIndex.open(pomRepo);
        assertEquals(17, fromPom.javaLevel(), "Nivel detectado desde pom.xml");
    }

    private static void runBenchmark() throws Exception {
        Path benchDir = WORKSPACE.resolve(".test-home/nav-bench-3000");
        deleteTree(benchDir);
        Files.createDirectories(benchDir);

        int packages = 30;
        int classesPerPackage = 100;
        for (int p = 0; p < packages; p++) {
            Path pkgDir = benchDir.resolve("src/com/bench/p" + p);
            Files.createDirectories(pkgDir);
            for (int c = 0; c < classesPerPackage; c++) {
                String cls = "Class_" + p + "_" + c;
                StringBuilder sb = new StringBuilder(512);
                sb.append("package com.bench.p").append(p).append(";\n\n");
                sb.append("import java.util.List;\n\n");
                sb.append("public class ").append(cls).append(" {\n");
                sb.append("    private String name;\n");
                sb.append("    private int count;\n\n");
                sb.append("    public ").append(cls).append("(String name) { this.name = name; }\n");
                sb.append("    public String getName() { return name; }\n");
                sb.append("    public int compute(int a) { return a + count; }\n");
                sb.append("    public int compute(int a, int b) { return a + b; }\n");
                sb.append("    public List<String> tags() { return List.of(name); }\n");
                sb.append("}\n");
                Files.writeString(pkgDir.resolve(cls + ".java"), sb.toString(), StandardCharsets.UTF_8);
            }
        }

        long t0 = System.nanoTime();
        JavaIndex index = JavaIndex.open(benchDir, 21);
        IndexStats s1 = index.update();
        long firstMs = (System.nanoTime() - t0) / 1_000_000L;

        assertEquals(3000, s1.totalFiles(), "3000 ficheros totales");
        assertEquals(3000, s1.parsedFiles(), "3000 ficheros parseados");

        Path target = benchDir.resolve("src/com/bench/p15/Class_15_50.java");
        String updated = Files.readString(target, StandardCharsets.UTF_8)
                .replace("}\n", "    public void touched() {}\n}\n");
        Files.writeString(target, updated, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(target, FileTime.from(Instant.now().plusSeconds(5)));

        long t1 = System.nanoTime();
        IndexStats s2 = index.update();
        long incMs = (System.nanoTime() - t1) / 1_000_000L;

        assertEquals(1, s2.parsedFiles(), "solo 1 fichero reindexado");
        assertEquals(2999, s2.skippedFiles(), "2999 saltados");
        assertTrue(!index.findMethod("touched").isEmpty(), "metodo touched encontrado");

        System.gc();
        Thread.sleep(50);
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);

        System.out.println("BENCHMARK 3000 clases:");
        System.out.println("  Primer indice: " + firstMs + " ms (parsed=" + s1.parsedFiles() + ")");
        System.out.println("  Reindexado 1 fichero: " + incMs + " ms (parsed=" + s2.parsedFiles() + ", skipped=" + s2.skippedFiles() + ")");
        System.out.println("  Heap usado tras GC: " + usedMb + " MB");

        deleteTree(benchDir);
    }

    private static MethodSymbol findOutlineMethod(FileOutline outline, String name, int paramCount) {
        return outline.methods().stream()
                .filter(m -> name.equals(m.name()) && m.parameterCount() == paramCount)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Metodo no encontrado en outline: " + name + "/" + paramCount));
    }

    private static boolean hasField(List<FieldSymbol> fields, String name) {
        return fields.stream().anyMatch(f -> name.equals(f.name()));
    }

    private static void assertType(TypeSymbol t, String simple, String qualified, TypeKind kind, int line) {
        assertEquals(simple, t.simpleName(), "simpleName");
        assertEquals(qualified, t.qualifiedName(), "qualifiedName");
        assertEquals(kind, t.kind(), "kind");
        assertEquals(line, t.line(), "line de " + qualified);
    }

    private static boolean containsExactWord(String line, String word) {
        int idx = 0;
        while ((idx = line.indexOf(word, idx)) >= 0) {
            boolean leftOk = idx == 0 || !Character.isJavaIdentifierPart(line.charAt(idx - 1));
            int end = idx + word.length();
            boolean rightOk = end == line.length() || !Character.isJavaIdentifierPart(line.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            idx = end;
        }
        return false;
    }

    private static void copyTree(Path src, Path dst) throws IOException {
        try (Stream<Path> walk = Files.walk(src)) {
            for (Path p : walk.toList()) {
                Path rel = src.relativize(p);
                Path target = dst.resolve(rel);
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target);
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " -> esperado: " + expected + ", actual: " + actual);
        }
    }
}
