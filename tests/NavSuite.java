import ide.bench.BenchJson;
import ide.mapa.MapaCommand;
import ide.nav.DefinitionCandidate;
import ide.nav.FieldSymbol;
import ide.nav.FileOutline;
import ide.nav.IndexStats;
import ide.nav.JavaIndex;
import ide.nav.MethodSymbol;
import ide.nav.TypeKind;
import ide.nav.TypeSymbol;
import ide.nav.Usage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
                new TestCase("07_javaLevelConfiguration", NavSuite::test07_javaLevelConfiguration),
                new TestCase("08_mapaLlamadoresYLlamados", NavSuite::test08_mapaLlamadoresYLlamados),
                new TestCase("09_mapaCaminoEImpacto", NavSuite::test09_mapaCaminoEImpacto),
                new TestCase("10_mapaTopeDe30YDetallado", NavSuite::test10_mapaTopeDe30YDetallado),
                new TestCase("11_mapaFichaTextoYJson", NavSuite::test11_mapaFichaTextoYJson),
                new TestCase("12_mapaFichaPresupuestoYFormato", NavSuite::test12_mapaFichaPresupuestoYFormato),
                new TestCase("13_mapaFichaIgnoraTestYSinNombres", NavSuite::test13_mapaFichaIgnoraTestYSinNombres),
                new TestCase("14_mapaRegistroDeUso", NavSuite::test14_mapaRegistroDeUso),
                new TestCase("15_mapaErroresYAyuda", NavSuite::test15_mapaErroresYAyuda),
                new TestCase("16_mapaCastEntreParentesisYTipoHeredado", NavSuite::test16_mapaCastEntreParentesisYTipoHeredado),
                new TestCase("17_mapaFichaClaseSinConstantesYMetodoSuelto", NavSuite::test17_mapaFichaClaseSinConstantesYMetodoSuelto)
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

    private static final Path MAPA_FIXTURE = WORKSPACE.resolve("tests/fixtures/mapa-repo");
    private static final String MAIN = "src/main/java/demo/";

    private record MapaRun(int code, String out, String err) {}

    private static MapaRun mapa(Path cwd, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = MapaCommand.handle(args, cwd,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new MapaRun(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static String mapaOut(String... args) {
        MapaRun run = mapa(MAPA_FIXTURE, args);
        assertEquals(0, run.code(), "codigo de salida de " + String.join(" ", args) + " (err: " + run.err() + ")");
        return run.out();
    }

    private static void test08_mapaLlamadoresYLlamados(Path workDir) throws Exception {
        // llamada estatica (Strings.shout) y llamada dentro de metodo normal
        assertEquals("""
                App.banner/0 %sApp.java:20
                EnglishGreeter.greet/1 %sEnglishGreeter.java:4
                SpanishGreeter.greet/1 %sSpanishGreeter.java:4
                """.formatted(MAIN, MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Strings.shout"),
                "llamadores Strings.shout");

        // llamada dentro de una lambda cuenta para el metodo que la contiene
        assertEquals("App.run/1 " + MAIN + "App.java:14\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Greeter.greet"),
                "llamadores Greeter.greet (lambda)");

        // interfaz con dos implementaciones: el destino de la interfaz es firme; las implementaciones, con ?
        assertEquals("App.run/1 " + MAIN + "App.java:14 ?\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "EnglishGreeter.greet"),
                "llamadores EnglishGreeter.greet");
        assertEquals("App.run/1 " + MAIN + "App.java:14 ?\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "SpanishGreeter.greet"),
                "llamadores SpanishGreeter.greet");

        // cadena a().b().c(): el receptor se resuelve por el tipo de retorno
        assertEquals("App.run/1 " + MAIN + "App.java:14\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Printer.prefix"),
                "llamadores Printer.prefix (cadena)");

        // sobrecarga: la aridad separa print/2 de print/1; print/1 es dudoso entre print(String) y print(Object)
        assertEquals("App.run/1 " + MAIN + "App.java:14\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Printer.print/2"),
                "llamadores Printer.print/2");
        assertEquals("""
                App.run/1 %sApp.java:14 ?
                Printer.print/2 %sPrinter.java:9 ?
                """.formatted(MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Printer.print/1"),
                "llamadores Printer.print/1");
        assertEquals("""
                App.run/1 %sApp.java:14
                Printer.print/2 %sPrinter.java:9 ?
                """.formatted(MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Printer.print"),
                "llamadores Printer.print (todas las sobrecargas)");

        // nadie llama a Main.main
        assertEquals("Sin resultados.\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Main.main"),
                "llamadores sin resultados");

        // llamados: primero los firmes, despues los dudosos; las llamadas al JDK no salen
        assertEquals("""
                Greeter.greet/1 %sGreeter.java:4
                Printer.print/2 %sPrinter.java:9
                Printer.indent/1 %sPrinter.java:19
                Printer.prefix/1 %sPrinter.java:23
                EnglishGreeter.greet/1 %sEnglishGreeter.java:4 ?
                Printer.print/1 %sPrinter.java:5 ?
                Printer.print/1 %sPrinter.java:15 ?
                SpanishGreeter.greet/1 %sSpanishGreeter.java:4 ?
                """.formatted(MAIN, MAIN, MAIN, MAIN, MAIN, MAIN, MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamados", "App.run"),
                "llamados App.run");
        assertEquals("""
                App.run/1 %sApp.java:14
                App.banner/0 %sApp.java:20
                """.formatted(MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamados", "Main.main"),
                "llamados Main.main");
    }

    private static void test09_mapaCaminoEImpacto(Path workDir) throws Exception {
        assertEquals("""
                Main.main/1 %sMain.java:7
                App.banner/0 %sApp.java:20
                Strings.shout/1 %sStrings.java:13
                """.formatted(MAIN, MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "camino", "Main.main", "Strings.shout"),
                "camino Main.main -> Strings.shout");

        // solo hay camino por una arista dudosa: el ultimo metodo sale con ?
        assertEquals("""
                Main.main/1 %sMain.java:7
                App.run/1 %sApp.java:14
                EnglishGreeter.greet/1 %sEnglishGreeter.java:4 ?
                """.formatted(MAIN, MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "camino", "Main.main", "EnglishGreeter.greet"),
                "camino por arista dudosa");

        assertEquals("No hay camino de Strings.shout a Main.main en 6 saltos o menos.\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "camino", "Strings.shout", "Main.main"),
                "camino inexistente");

        assertEquals("""
                Main.main/1 %sMain.java:7
                [test] AppTest src/test/java/demo/AppTest.java:5
                """.formatted(MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "impacto", "App.run"),
                "impacto App.run");

        assertEquals("""
                App.banner/0 %sApp.java:20
                EnglishGreeter.greet/1 %sEnglishGreeter.java:4
                SpanishGreeter.greet/1 %sSpanishGreeter.java:4
                Main.main/1 %sMain.java:7
                App.run/1 %sApp.java:14 ?
                [test] AppTest src/test/java/demo/AppTest.java:5 ?
                """.formatted(MAIN, MAIN, MAIN, MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "impacto", "Strings.shout"),
                "impacto Strings.shout (2 saltos)");

        // impacto de un fichero: los llamadores de sus metodos, sin contar los del propio fichero
        assertEquals("""
                App.banner/0 %sApp.java:20
                EnglishGreeter.greet/1 %sEnglishGreeter.java:4
                SpanishGreeter.greet/1 %sSpanishGreeter.java:4
                Main.main/1 %sMain.java:7
                App.run/1 %sApp.java:14 ?
                [test] AppTest src/test/java/demo/AppTest.java:5 ?
                """.formatted(MAIN, MAIN, MAIN, MAIN, MAIN),
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "impacto", MAIN + "Strings.java"),
                "impacto por fichero");
    }

    private static void test10_mapaTopeDe30YDetallado(Path workDir) throws Exception {
        Path repo = workDir.resolve("tope");
        Path pkg = repo.resolve("src/main/java/t");
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("Target.java"),
                "package t;\n\npublic class Target {\n    public void hit() {\n    }\n}\n", StandardCharsets.UTF_8);
        for (int i = 1; i <= 35; i++) {
            String name = String.format("Caller%02d", i);
            Files.writeString(pkg.resolve(name + ".java"),
                    "package t;\n\npublic class " + name + " {\n    public void go() {\n        new Target().hit();\n    }\n}\n",
                    StandardCharsets.UTF_8);
        }
        String out = mapaOut("--dir", repo.toString(), "--sin-registro", "llamadores", "Target.hit");
        List<String> lines = List.of(out.split("\n"));
        assertEquals(31, lines.size(), "30 resultados y la linea de resto");
        assertEquals("Caller01.go/0 src/main/java/t/Caller01.java:4", lines.get(0), "primera linea");
        assertEquals("Caller30.go/0 src/main/java/t/Caller30.java:4", lines.get(29), "linea 30");
        assertEquals("+5 más", lines.get(30), "resto");

        String detailed = mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Strings.shout", "--detallado");
        assertEquals("""
                App.banner/0 %sApp.java:20 | String banner()
                EnglishGreeter.greet/1 %sEnglishGreeter.java:4 | String greet(String name)
                SpanishGreeter.greet/1 %sSpanishGreeter.java:4 | String greet(String name)
                """.formatted(MAIN, MAIN, MAIN), detailed, "--detallado añade la firma");
    }

    private static final String INSTRUCTION = "Corrige App.run: el separador sale mal. Mira banner() y Strings.\n";

    private static final String FICHA_F1 = """
            App %sApp.java:5
            App.run/1 %sApp.java:14
              llamado por: Main.main/1
              llama a: Greeter.greet/1, Printer.print/2, Printer.indent/1, Printer.prefix/1, EnglishGreeter.greet/1?, Printer.print/1?, SpanishGreeter.greet/1?
            App.banner/0 %sApp.java:20
              llamado por: Main.main/1
              llama a: Strings.shout/1
            Strings %sStrings.java:3
              constantes: SEPARATOR, LIMIT, SECRET
            """.formatted(MAIN, MAIN, MAIN, MAIN);

    private static Path writeInstruction(Path workDir, String text) throws IOException {
        Path file = workDir.resolve("instruccion.md");
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    private static void test11_mapaFichaTextoYJson(Path workDir) throws Exception {
        Path instruction = writeInstruction(workDir, INSTRUCTION);
        assertEquals(FICHA_F1,
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "ficha", "--instruccion", instruction.toString()),
                "ficha F1 en texto");

        String json = mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "ficha",
                "--instruccion", instruction.toString(), "--json");
        assertTrue(json.endsWith("\n") && json.indexOf('\n') == json.length() - 1, "--json imprime una sola linea");
        Map<String, Object> parsed = BenchJson.parseObject(json.trim()).orElseThrow(
                () -> new AssertionError("--json no es un objeto JSON: " + json));
        assertEquals(FICHA_F1, parsed.get("texto"), "texto del JSON");
        assertEquals(List.of(
                MAIN + "App.java", MAIN + "Main.java", MAIN + "Greeter.java", MAIN + "Printer.java",
                MAIN + "EnglishGreeter.java", MAIN + "SpanishGreeter.java", MAIN + "Strings.java"),
                parsed.get("ficheros"), "ficheros de src/main que salen en la ficha");
    }

    private static void test12_mapaFichaPresupuestoYFormato(Path workDir) throws Exception {
        Path instruction = writeInstruction(workDir, INSTRUCTION);
        String base = "--dir";

        // 80 tokens (320 caracteres): caben la clase y el primer metodo; el segundo no cabe ni recortado y se corta ahi
        String firstBlockOnly = """
                App %sApp.java:5
                App.run/1 %sApp.java:14
                  llamado por: Main.main/1
                  llama a: Greeter.greet/1, Printer.print/2, Printer.indent/1, Printer.prefix/1, EnglishGreeter.greet/1?, Printer.print/1?, SpanishGreeter.greet/1?
                """.formatted(MAIN, MAIN);
        assertEquals(firstBlockOnly,
                mapaOut(base, MAPA_FIXTURE.toString(), "--sin-registro", "ficha", "--instruccion", instruction.toString(),
                        "--presupuesto", "80"),
                "presupuesto 80: solo la clase y el primer metodo");

        // 55 tokens (220 caracteres): el bloque del metodo se recorta quitando destinos de «llama a»
        String trimmed = """
                App %sApp.java:5
                App.run/1 %sApp.java:14
                  llamado por: Main.main/1
                  llama a: Greeter.greet/1, Printer.print/2, Printer.indent/1, Printer.prefix/1, EnglishGreeter.greet/1? +2 más
                """.formatted(MAIN, MAIN);
        String trimmedJson = mapaOut(base, MAPA_FIXTURE.toString(), "--sin-registro", "ficha",
                "--instruccion", instruction.toString(), "--presupuesto", "55", "--json");
        Map<String, Object> parsed = BenchJson.parseObject(trimmedJson.trim()).orElseThrow();
        assertEquals(trimmed, parsed.get("texto"), "presupuesto 55: bloque recortado");
        assertEquals(List.of(MAIN + "App.java", MAIN + "Main.java", MAIN + "Greeter.java", MAIN + "Printer.java",
                MAIN + "EnglishGreeter.java"), parsed.get("ficheros"), "ficheros solo de lo que sale");
        assertTrue(((String) parsed.get("texto")).length() <= 55 * 4, "texto dentro del presupuesto");

        // formato F2: una arista por linea
        assertEquals("""
                App %sApp.java:5
                Main.main/1 -> App.run/1
                App.run/1 -> Greeter.greet/1
                App.run/1 -> Printer.print/2
                App.run/1 -> Printer.indent/1
                App.run/1 -> Printer.prefix/1
                App.run/1 -> EnglishGreeter.greet/1?
                App.run/1 -> Printer.print/1?
                App.run/1 -> SpanishGreeter.greet/1?
                Main.main/1 -> App.banner/0
                App.banner/0 -> Strings.shout/1
                Strings %sStrings.java:3
                  constantes: SEPARATOR, LIMIT, SECRET
                """.formatted(MAIN, MAIN),
                mapaOut(base, MAPA_FIXTURE.toString(), "--sin-registro", "ficha", "--instruccion", instruction.toString(),
                        "--formato", "f2"),
                "ficha F2");
    }

    private static void test13_mapaFichaIgnoraTestYSinNombres(Path workDir) throws Exception {
        // AppTest y runsApp() solo existen en src/test: la ficha no los ve
        Path onlyTests = writeInstruction(workDir, "Revisa AppTest y runsApp() porque falla.\n");
        assertEquals("{\"texto\":\"\",\"ficheros\":[]}\n",
                mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "ficha",
                        "--instruccion", onlyTests.toString(), "--json"),
                "sin nombres reconocidos con --json");
        assertEquals("", mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "ficha",
                "--instruccion", onlyTests.toString()), "sin nombres reconocidos en texto");

        // App.run lo llama AppTest, pero la ficha no lo cuenta como llamador
        Path instruction = writeInstruction(workDir, "Cambia App.run\n");
        String out = mapaOut("--dir", MAPA_FIXTURE.toString(), "--sin-registro", "ficha", "--instruccion", instruction.toString());
        assertTrue(!out.contains("AppTest") && !out.contains("runsApp"), "la ficha no usa src/test: " + out);
    }

    private static void test14_mapaRegistroDeUso(Path workDir) throws Exception {
        Path repo = workDir.resolve("registro");
        copyTree(MAPA_FIXTURE, repo);
        Path log = repo.resolve(".idefalso/mapa-uso.jsonl");

        MapaRun first = mapa(workDir, "--dir", repo.toString(), "llamadores", "Strings.shout");
        assertEquals(0, first.code(), "llamadores con registro");
        assertTrue(Files.isRegularFile(log), "crea .idefalso/mapa-uso.jsonl");

        Path instruction = writeInstruction(workDir, INSTRUCTION);
        MapaRun silent = mapa(workDir, "--dir", repo.toString(), "--sin-registro", "ficha",
                "--instruccion", instruction.toString(), "--json");
        assertEquals(0, silent.code(), "ficha --sin-registro");
        assertEquals(1, Files.readAllLines(log, StandardCharsets.UTF_8).size(), "--sin-registro no escribe");

        MapaRun ficha = mapa(workDir, "--dir", repo.toString(), "ficha", "--instruccion", instruction.toString());
        assertEquals(0, ficha.code(), "ficha con registro");
        List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
        assertEquals(2, lines.size(), "una linea por llamada");

        Map<String, Object> one = BenchJson.parseObject(lines.get(0)).orElseThrow();
        assertEquals("llamadores", one.get("pregunta"), "pregunta");
        assertEquals(List.of("Strings.shout"), one.get("args"), "args");
        assertEquals(3L, ((Number) one.get("resultados")).longValue(), "resultados");
        assertEquals((long) first.out().length(), ((Number) one.get("caracteres")).longValue(), "caracteres de la salida");
        assertTrue(((Number) one.get("ms")).longValue() >= 0, "ms");
        assertTrue(one.get("ts") instanceof String s && s.startsWith("20") && s.endsWith("Z"), "ts ISO-8601: " + one.get("ts"));

        Map<String, Object> two = BenchJson.parseObject(lines.get(1)).orElseThrow();
        assertEquals("ficha", two.get("pregunta"), "pregunta de la ficha");
        assertEquals(4L, ((Number) two.get("resultados")).longValue(), "bloques de la ficha: 2 clases y 2 metodos");

        // lee el codigo actual en cada llamada: sin cache dentro del repo
        Path banner = repo.resolve("src/main/java/demo/App.java");
        Files.writeString(banner, Files.readString(banner, StandardCharsets.UTF_8)
                .replace("return Strings.shout(\"app\");", "return \"app\";"), StandardCharsets.UTF_8);
        MapaRun after = mapa(workDir, "--dir", repo.toString(), "--sin-registro", "llamadores", "Strings.shout");
        assertTrue(!after.out().contains("App.banner"), "el cambio en App.java se ve en la siguiente llamada: " + after.out());
        assertTrue(!Files.exists(repo.resolve(".idefalso/cache")), "sin cache dentro del repo");
    }

    private static void test15_mapaErroresYAyuda(Path workDir) throws Exception {
        MapaRun help = mapa(workDir, "--help");
        assertEquals(0, help.code(), "--help");
        assertTrue(help.out().contains("ide mapa llamadores") && help.out().contains("Ejemplo"),
                "--help lleva un ejemplo: " + help.out());

        MapaRun unknown = mapa(workDir, "--dir", MAPA_FIXTURE.toString(), "--sin-registro", "inventada");
        assertEquals(1, unknown.code(), "pregunta desconocida");
        assertTrue(unknown.err().contains("Pregunta desconocida"), "mensaje en español: " + unknown.err());

        MapaRun missing = mapa(workDir, "--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores", "Nada.noExiste");
        assertEquals(1, missing.code(), "metodo inexistente");
        assertTrue(missing.err().contains("No encuentro"), "mensaje de no encontrado: " + missing.err());

        MapaRun noArgs = mapa(workDir, "--dir", MAPA_FIXTURE.toString(), "--sin-registro", "llamadores");
        assertEquals(1, noArgs.code(), "falta el argumento");
        assertTrue(noArgs.err().contains("Uso:"), "muestra el uso: " + noArgs.err());
    }

    /** Dos fallos reales del resolutor que la bateria con jsoup y commons-lang destapo. */
    private static void test16_mapaCastEntreParentesisYTipoHeredado(Path workDir) throws Exception {
        Path repo = workDir.resolve("casos");
        Path pkg = repo.resolve("src/main/java/c");
        Files.createDirectories(pkg);
        write(pkg, "Node", "package c;\n\npublic class Node {\n    public void remove() {\n    }\n}\n");
        write(pkg, "Other", "package c;\n\npublic class Other {\n    public void remove() {\n    }\n}\n");
        write(pkg, "Caster", "package c;\n\npublic class Caster {\n    public void run(Object o) {\n"
                + "        ((Node) o).remove();\n    }\n}\n");
        write(pkg, "Task", "package c;\n\npublic interface Task {\n    void run();\n}\n");
        write(pkg, "Gadget", "package c;\n\npublic interface Gadget {\n    void run();\n}\n");
        write(pkg, "Base", "package c;\n\npublic class Base {\n    public abstract static class Inner implements Task {\n    }\n}\n");
        write(pkg, "Fake", "package c;\n\npublic class Fake {\n    public abstract static class Inner implements Gadget {\n"
                + "        public void run() {\n        }\n    }\n}\n");
        write(pkg, "Child", "package c;\n\npublic class Child extends Base {\n    public static class Impl extends Inner {\n"
                + "        public void run() {\n        }\n    }\n}\n");
        write(pkg, "Runner", "package c;\n\npublic class Runner {\n    public void go(Gadget g) {\n        g.run();\n    }\n}\n");
        String dir = repo.toString();

        assertEquals("Caster.run/1 src/main/java/c/Caster.java:4\n",
                mapaOut("--dir", dir, "--sin-registro", "llamadores", "Node.remove"), "el cast entre parentesis fija el receptor");
        assertEquals("""
                Gadget.run/0 src/main/java/c/Gadget.java:4
                Fake.Inner.run/0 src/main/java/c/Fake.java:5 ?
                """, mapaOut("--dir", dir, "--sin-registro", "llamados", "Runner.go"),
                "Child.Impl extiende Base.Inner (Task), no el homonimo Fake.Inner (Gadget)");
    }

    /** Cada clase que nombra la instruccion sale con su fichero, tenga o no constantes; y un metodo suelto con muchos duenos se queda con los nombrados. */
    private static void test17_mapaFichaClaseSinConstantesYMetodoSuelto(Path workDir) throws Exception {
        Path repo = workDir.resolve("ficha");
        Path pkg = repo.resolve("src/main/java/f");
        Files.createDirectories(pkg);
        write(pkg, "Tag", "package f;\n\npublic class Tag {\n    public void close() {\n    }\n}\n");
        write(pkg, "Opts", "package f;\n\npublic class Opts {\n    private static final long serialVersionUID = 1L;\n"
                + "    public static final int A = 1;\n    public static final int B = 2;\n}\n");
        for (String name : List.of("Range", "DoubleRange", "LongRange", "IntRange", "Other")) {
            write(pkg, name, "package f;\n\npublic class " + name + " {\n    public boolean contains(int v) {\n        return true;\n    }\n}\n");
        }
        String dir = repo.toString();
        String f = "src/main/java/f/";

        Path tags = writeInstruction(workDir, "Anade Tag.Recover y revisa Opts.\n");
        assertEquals("""
                Tag %sTag.java:3
                Opts %sOpts.java:3
                  constantes: A, B
                """.formatted(f, f), mapaOut("--dir", dir, "--sin-registro", "ficha", "--instruccion", tags.toString()),
                "una clase sin constantes sale con su fichero; serialVersionUID no es una constante que contar");
        assertEquals(List.of(f + "Tag.java", f + "Opts.java"), BenchJson.parseObject(
                mapaOut("--dir", dir, "--sin-registro", "ficha", "--instruccion", tags.toString(), "--json").trim())
                .orElseThrow().get("ficheros"), "los ficheros de las clases salen en --json");

        Path named = writeInstruction(workDir, "Corrige DoubleRange y Range: contains() falla.\n");
        assertEquals("""
                DoubleRange %sDoubleRange.java:3
                Range %sRange.java:3
                DoubleRange.contains/1 %sDoubleRange.java:4
                  llamado por: -
                  llama a: -
                Range.contains/1 %sRange.java:4
                  llamado por: -
                  llama a: -
                """.formatted(f, f, f, f), mapaOut("--dir", dir, "--sin-registro", "ficha", "--instruccion", named.toString()),
                "contains() existe en 5 clases: solo salen las que nombra la instruccion");

        Path unnamed = writeInstruction(workDir, "Revisa contains() porque falla.\n");
        assertEquals("", mapaOut("--dir", dir, "--sin-registro", "ficha", "--instruccion", unnamed.toString()),
                "un metodo suelto en 5 clases y sin ninguna nombrada se descarta");
    }

    private static void write(Path pkg, String name, String source) throws IOException {
        Files.writeString(pkg.resolve(name + ".java"), source, StandardCharsets.UTF_8);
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
