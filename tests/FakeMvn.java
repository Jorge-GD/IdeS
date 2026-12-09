import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Maven falso para probar prueba-vdi.ps1 sin Maven: solo conoce el repo de juguete de
 * tests/fixtures/vdi-maven. La meta «test» da verde si Calc.suma suma de verdad y rojo si resta, y escribe
 * el informe de surefire como lo haria Maven. Cualquier otra meta sale en verde.
 * Con FAKE_MVN_LOG_FILE apunta cada llamada.
 */
public final class FakeMvn {

    private static final Path CALC = Path.of("src", "main", "java", "demo", "Calc.java");

    private FakeMvn() {}

    public static void main(String[] args) throws IOException {
        List<String> argv = List.of(args);
        String log = System.getenv("FAKE_MVN_LOG_FILE");
        if (log != null && !log.isBlank()) {
            Files.writeString(Path.of(log), String.join("|", argv) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        if (!argv.contains("test") || !Files.isRegularFile(CALC)) {
            System.out.println("BUILD SUCCESS");
            return;
        }
        boolean verde = Files.readString(CALC, StandardCharsets.UTF_8).contains("a + b");
        Path reports = Path.of("target", "surefire-reports");
        Files.createDirectories(reports);
        Files.writeString(reports.resolve("TEST-demo.CalcTest.xml"), report(verde), StandardCharsets.UTF_8);
        if (verde) {
            System.out.println("BUILD SUCCESS");
            return;
        }
        System.out.println("[ERROR] Tests run: 1, Failures: 1, Errors: 0, Skipped: 0");
        System.out.println("BUILD FAILURE");
        System.exit(1);
    }

    private static String report(boolean verde) {
        String fallo = verde ? "" : """
                    <failure message="expected:&lt;5&gt; but was:&lt;-1&gt;" type="java.lang.AssertionError"><![CDATA[java.lang.AssertionError: expected:<5> but was:<-1>
                	at org.junit.Assert.assertEquals(Assert.java:647)
                	at demo.CalcTest.sumaDosYTres(CalcTest.java:11)
                ]]></failure>
                """;
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <testsuite name="demo.CalcTest" time="0.01" tests="1" errors="0" skipped="0" failures="%d">
                  <testcase name="sumaDosYTres" classname="demo.CalcTest" time="0.005">
                %s  </testcase>
                </testsuite>
                """.formatted(verde ? 0 : 1, fallo);
    }
}
