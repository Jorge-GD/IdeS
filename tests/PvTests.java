import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Bateria de «PV: la prueba real en el trabajo»: corre prueba-vdi.ps1 entero con pwsh, un agente falso, un gh falso y un
 * Maven falso, y comprueba lo que el usuario vera en la VDI. Sin red, sin Copilot real, sin gh real y sin Maven.
 *
 * <p>Casos: {@code ejecuciones} (corridas enteras: completa, con -SkipCopilot, con -TopeCreditos 1, con el entorno de git
 * hostil, con gh y el Excel rotos, con un git que falla y con la ventana abierta y hablada por HTTP) y
 * {@code rapidas} (cabecera, parametros mal puestos, redaccion y repo de juguete).
 */
public final class PvTests {

    private static String javaExe;
    private static Path workspace;
    private static Path testClasses;
    private static String pwsh;
    /** Donde van las salidas de los procesos: nunca dentro del repo ni del codigo. */
    private static Path scratch;

    private record Run(int code, String out, String err) {
        String all() {
            return out + "\n" + err;
        }
    }

    /** Casos de Redact-VdiReport: un nombre, un texto, lo que no puede salir y lo que si debe salir. */
    private static final String REDACCION_CASOS = """
            $ErrorActionPreference = 'Stop'
            $errors = $null
            $ast = [System.Management.Automation.Language.Parser]::ParseFile('@@SCRIPT@@', [ref]$null, [ref]$errors)
            if ($errors -and $errors.Count -gt 0) { throw ('Parse errors: ' + ($errors.Message -join '; ')) }
            $fn = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Redact-VdiReport' }, $true)
            . ([scriptblock]::Create($fn.Extent.Text))
            $script:fallos = @()
            function T([string]$n, [string]$txt, [string[]]$no, [string[]]$si = @(), [string[]]$extra = @(), [string]$u = 'jperez',
                       [string]$prof = 'C:\\Users\\jperez', [string]$clon = '', [string]$jdk = '') {
              $r = Redact-VdiReport -Text $txt -UserName $u -ComputerName 'VDIPC0421' -UserDomain 'CORPACME' -UserProfile $prof -ExtraNames $extra -ClonPath $clon -JdkPath $jdk
              $fugas = @($no | Where-Object { $_ -and $r -match [regex]::Escape($_) })
              $faltan = @($si | Where-Object { $_ -and -not $r.Contains($_) })
              if ($fugas.Count -gt 0 -or $faltan.Count -gt 0) {
                $script:fallos += ($n + ' | fuga=' + ($fugas -join ',') + ' | faltan=' + ($faltan -join ',') + ' | salida=[' + $r + ']')
              }
            }
            $pr = @('acme/widgets', 'acme', 'widgets')
            T 'ruta en el perfil' 'IDEFALSO_HOME aislado: C:\\Users\\jperez\\IdeS\\.test-home\\x' @('jperez') @('%USERPROFILE%\\IdeS')
            T 'A-R1 perfil con espacio' 'IDEFALSO_HOME aislado: C:\\Users\\Jorge Garcia\\IdeS\\.test-home\\vdi-run-1\\home' @('Jorge', 'Garcia') @('%USERPROFILE%\\IdeS') @() 'Jorge Garcia' 'C:\\Users\\Jorge Garcia'
            T 'B perfil con espacio' 'Salida repo add: C:\\Users\\Juan Perez\\IdeS\\x' @('Perez', 'Juan') @('%USERPROFILE%\\IdeS') @() 'Juan Perez' 'C:\\Users\\Juan Perez'
            T 'B perfil redirigido con espacio' 'en E:\\Perfiles\\Juan Perez\\IdeS' @('Perez') @('%USERPROFILE%\\IdeS') @() 'Juan Perez' 'E:\\Perfiles\\Juan Perez'
            T 'B ruta fuera del perfil (D:)' 'IDEFALSO_HOME aislado: D:\\Proyectos\\ClienteZafiro\\IdeS\\.test-home\\vdi-run\\home' @('ClienteZafiro', 'Proyectos') @('<ruta>')
            T 'B ruta UNC' 'Java IdeFalso: \\\\srv-fich01.corp.local\\herramientas$\\equipo-pagos\\jdk-25\\bin\\java.exe' @('srv-fich01', 'equipo-pagos', 'herramientas') @('<ruta>')
            T 'A-R4 UNC con usuario' 'IDEFALSO_HOME aislado: \\\\fs-corp01\\home$\\jperez\\IdeS\\.test-home' @('fs-corp01', 'jperez') @('<ruta>')
            T 'A-R6 ruta de usuario en D:' 'D:\\Perfiles\\jperez\\IdeS' @('jperez')
            T 'ruta con espacios fuera del perfil' 'en D:\\Mis Cosas\\Cliente Zafiro\\x.txt y sigue' @('Zafiro', 'Cosas') @('<ruta>', 'y sigue')
            T '<clon> y <jdk>' 'IDEFALSO_HOME aislado: D:\\Proyectos\\Cliente Zafiro\\IdeS\\.test-home\\vdi-run\\home | Java IdeFalso: D:\\Herramientas\\jdk 25\\bin\\java.exe' @('Zafiro', 'Herramientas', 'Proyectos') @('<clon>\\.test-home', '<jdk>\\bin\\java.exe') @() 'jperez' 'C:\\Users\\jperez' 'D:\\Proyectos\\Cliente Zafiro\\IdeS' 'D:\\Herramientas\\jdk 25'
            T '<clon> con barras' 'ver D:/Proyectos/IdeS/.test-home/x' @('Proyectos') @('<clon>/.test-home') @() 'jperez' 'C:\\Users\\jperez' 'D:\\Proyectos\\IdeS'
            T 'B remoto ssh://' 'remote ssh://git@ghe.corp.example/zafiro/pagos.git' @('zafiro', 'pagos', 'ghe.corp') @('<remoto>')
            T 'B remoto scp sin punto' 'remote git@ghe-interno:zafiro/pagos.git' @('zafiro', 'pagos', 'ghe-interno') @('<remoto>')
            T 'B remoto scp con punto' 'remote git@ghe.corp.example:zafiro/pagos.git' @('zafiro', 'pagos', 'ghe.corp')
            T 'B url https' 'ver https://ghe.corp.example/zafiro/pagos/pull/7 fin' @('zafiro', 'ghe.corp')
            T 'B git:// y file://' 'git://ghe.corp.example/zafiro/pagos.git file:///D:/repos/zafiro' @('zafiro', 'pagos', 'ghe.corp', 'repos')
            T 'A-R5 remoto ssh sin usuario' 'remoto ssh://git.corp-secreta.example/acme/widgets.git' @('corp-secreta', 'acme', 'widgets') @('<remoto>') $pr
            T 'B host sin esquema' 'error connecting to ghe.corp.example' @('ghe.corp.example') @('<host>')
            T 'A-R2 host suelto (error de gh)' 'gh ha fallado: error connecting to github.corp-secreta.example' @('corp-secreta') @('<host>') $pr
            T 'A-R3 nombre del Excel' 'ide sonar no cargo el Excel: Sonar ProyectoClienteY.xlsx no se puede leer' @('ClienteY') @('<excel>')
            T 'B nombre del Excel con parentesis' 'carga fallida de zafiro-pagos (v2).xlsx y de otro.xls' @('zafiro', 'otro') @('<excel>')
            T 'B PrRepo y partes' 'repo acme/widgets y Acme-Widgets y acme_widgets' @('acme', 'widgets') @() $pr
            T 'B usuario dentro de palabra' 'jperez2 xjperez jperez_adm CORPACME\\jperez' @('jperez')
            T 'B usuario en mayusculas' 'JPEREZ en vdipc0421.corpacme.local' @('JPEREZ', 'vdipc0421')
            T 'B url localhost falsa' 'http://localhost.corp.example/zafiro http://127.0.0.1.evil.example/zafiro' @('zafiro')
            T 'B token de la ventana' 'http://127.0.0.1:8123/?token=abcdef0123' @('abcdef0123') @('http://127.0.0.1:8123/')
            T 'B usuario de 1 letra' 'C:\\Trabajo\\j\\x' @('\\j\\') @() @() 'j' 'C:\\Trabajo\\j'
            T 'B correo' 'autor maria.lopez@corpacme.example' @('maria')
            T 'B ruta linux' '/home/jperez/IdeS' @('jperez')
            $igual = 'gh version 2.91.0 (2025-01-01) | pom.xml | Calc.java | 0.75 | NOTAS-VDI.txt | prueba-vdi.ps1 | config.properties | Unix 7.2.11-200.fc44.x86_64 | Microsoft Windows NT 10.0.19045.0 | build1 exit=0 | http://127.0.0.1:8080/'
            $r = Redact-VdiReport -Text $igual -UserName 'jperez' -ComputerName 'VDIPC0421' -UserDomain 'CORPACME' -UserProfile 'C:\\Users\\jperez'
            if ($r -ne $igual) { $script:fallos += ('sobre-redaccion: [' + $r + ']') }
            if ($script:fallos.Count -gt 0) { throw ("`n" + ($script:fallos -join "`n")) }
            """;

    /** Con `ejecuciones:<corrida>` solo corre esa corrida (para ver un fallo sin esperar a las demas). */
    private static String solo;

    private static boolean toca(String corrida) {
        return solo == null || solo.equals(corrida);
    }

    private PvTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 6) {
            throw new IllegalArgumentException("Uso: PvTests <caso> <testDir> <java> <workspace> <testClasses> <pwsh>");
        }
        Path dir = Path.of(args[1]);
        javaExe = args[2];
        workspace = Path.of(args[3]);
        testClasses = Path.of(args[4]);
        pwsh = args[5];
        scratch = Files.createDirectories(dir);
        String caso = args[0];
        int dosPuntos = caso.indexOf(':');
        if (dosPuntos > 0) {
            solo = caso.substring(dosPuntos + 1);
            caso = caso.substring(0, dosPuntos);
        }
        switch (caso) {
            case "ejecuciones" -> ejecuciones(dir);
            case "rapidas" -> rapidas(dir);
            default -> throw new IllegalArgumentException("Caso desconocido: " + args[0]);
        }
        System.out.println("PvTests " + args[0] + ": OK");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Tres corridas enteras, con una sola copia del codigo (se compila una vez)
    // ---------------------------------------------------------------------------------------------------------------

    private static void ejecuciones(Path dir) throws Exception {
        Path ide = prepararCopia(dir);
        Path bin = prepararFalsos(dir);
        Path real = prepararRepoReal(dir.resolve("repo real del usuario"));
        String antes = fotoDelRepo(real);
        String commitCodigo = git(ide, "rev-parse", "--short", "HEAD").trim();

        if (toca("completa")) {
            corridaCompleta(dir, ide, bin, real, commitCodigo);
            assertEq(antes, fotoDelRepo(real), "el repo real del usuario cambio (git status o refs) tras la corrida completa");
        }

        if (toca("skip")) {
            corridaSkipCopilot(dir, ide, bin, real);
            assertEq(antes, fotoDelRepo(real), "el repo real del usuario cambio tras la corrida con -SkipCopilot");
        }

        if (toca("tope")) {
            corridaConTope(dir, ide, bin, real);
            assertEq(antes, fotoDelRepo(real), "el repo real del usuario cambio tras la corrida con tope");
        }

        if (toca("entorno")) {
            corridaEntornoGitHostil(dir, ide, bin, real, commitCodigo);
            assertEq(antes, fotoDelRepo(real), "el repo real del usuario cambio con GIT_DIR y compania en el entorno");
        }

        if (toca("fallos")) {
            corridaGhYExcelRotos(dir, ide, bin, real);
            assertEq(antes, fotoDelRepo(real), "el repo real del usuario cambio tras la corrida con gh y Excel rotos");
        }

        if (toca("gitinit")) {
            corridaGitInitFalla(dir, ide, bin, real);
            assertEq(antes, fotoDelRepo(real), "el repo real del usuario cambio tras la corrida con git init roto");
        }

        if (toca("ventana")) {
            corridaVentana(dir, ide, bin, real);
            assertEq(antes, fotoDelRepo(real), "el repo real del usuario cambio tras la corrida con la ventana");
        }
    }

    private static void corridaCompleta(Path dir, Path ide, Path bin, Path real, String commitCodigo) throws Exception {
        Path agentLog = dir.resolve("agente-completa.log");
        Path ghLog = dir.resolve("gh-completa.log");
        Path excel = dir.resolve("informe-sonar-inventado.xlsx");
        escribirExcelInventado(excel);
        Map<String, String> env = entorno(bin, agentLog, ghLog);
        env.put("FAKE_AGENT_MODE", "bench");
        env.put("FAKE_AGENT_SOLVE_NEEDS_ARG", "--allow-tool=write");
        env.put("FAKE_AGENT_BENCH_RULES", escribirReglasDeArreglo(dir.resolve("reglas-arreglo.properties"), ide).toString());

        Path informe = dir.resolve("informe-completa.txt");
        Run r = pwsh(ide, real, env, "-Modelo", "fake-m", "-ModeloRevision", "fake-r",
                "-PrNumero", "7", "-PrRepo", "acme/widgets", "-SonarExcel", excel.toString(), "-Revision",
                "-SinVentana", "-IdeJavaHome", javaHome(), "-OutputReport", informe.toString());
        assertEq(0, r.code(), "la corrida completa debe salir con 0:\n" + r.all());
        String rep = Files.readString(informe, StandardCharsets.UTF_8);

        // Una fila por PV
        assertTrue(fila(rep, "PV1").startsWith("PV1 SI"), "PV1: " + fila(rep, "PV1"));
        assertTrue(fila(rep, "PV1").contains(commitCodigo), "PV1 dice el commit " + commitCodigo + ": " + fila(rep, "PV1"));
        assertTrue(fila(rep, "PV2").startsWith("PV2 SI"), "PV2: " + fila(rep, "PV2") + "\n" + rep);
        assertTrue(fila(rep, "PV2").contains("PASA") && fila(rep, "PV2").contains("VERDE"),
                "PV2 dice PASA y VERDE: " + fila(rep, "PV2"));
        assertTrue(fila(rep, "PV3").startsWith("PV3 SI"), "PV3: " + fila(rep, "PV3") + "\n" + rep);
        // PV3 (punto 6): el arreglo VERDE se acepta (como el boton de la ventana) y se commitea; el prepush no sale MAL
        // (ni "desactualizado") y el push no necesita --confirmar-mal
        assertTrue(fila(rep, "PV3").contains("arreglo aceptado") && fila(rep, "PV3").contains("rama=BIEN")
                        && fila(rep, "PV3").contains("tests=BIEN") && !fila(rep, "PV3").contains("=MAL"),
                "PV3: el prepush del camino normal no sale MAL: " + fila(rep, "PV3"));
        assertTrue(!rep.contains("confirmar-mal"), "PV3: el camino normal no usa --confirmar-mal:\n" + rep);
        assertTrue(fila(rep, "PV4").startsWith("PV4 SI"), "PV4: " + fila(rep, "PV4") + "\n" + rep);
        assertTrue(fila(rep, "PV4").contains("pass=1") && fila(rep, "PV4").contains("fail=1")
                && fila(rep, "PV4").contains("skipping=1"), "PV4 cuenta los checks por bucket: " + fila(rep, "PV4"));
        assertTrue(fila(rep, "PV5").startsWith("PV5 SI"), "PV5: " + fila(rep, "PV5") + "\n" + rep);
        assertTrue(fila(rep, "PV5").contains("filas=3") && fila(rep, "PV5").contains("ficheros=2")
                && fila(rep, "PV5").contains("2026-11-20"), "PV5 da filas, ficheros y fecha: " + fila(rep, "PV5"));
        boolean revisarExiste = Files.readString(workspace.resolve("src/ide/Ide.java"), StandardCharsets.UTF_8)
                .contains("case \"revisar\"");
        if (revisarExiste) {
            assertTrue(fila(rep, "PV6").matches("PV6 (SI|NO)\\b.*"), "PV6: " + fila(rep, "PV6"));
        } else {
            assertTrue(fila(rep, "PV6").startsWith("PV6 OMITIDO") && fila(rep, "PV6").contains("revisar"),
                    "PV6 sin 'ide revisar' en esta copia debe decir OMITIDO y por que: " + fila(rep, "PV6"));
        }
        assertTrue(fila(rep, "PV7").startsWith("PV7 SI"), "PV7: " + fila(rep, "PV7"));
        assertTrue(fila(rep, "PV8").startsWith("PV8 OMITIDO"), "PV8 con -SinVentana: " + fila(rep, "PV8"));
        assertTrue(rep.contains(revisarExiste ? "Creditos totales: " : "Creditos totales: 0.75 de un tope de 10"),
                "tres llamadas de 0.25 creditos suman 0.75:\n" + rep);

        // Cada llamada al agente: --model explicito, nunca auto, y con tope de creditos
        List<String> llamadas = argumentosDeLlamadas(agentLog);
        // sonda, ask de solo lectura y arreglo; con `ide revisar` en el codigo, la revision suma las suyas
        assertTrue(revisarExiste ? llamadas.size() >= 3 : llamadas.size() == 3, "llamadas al agente: " + llamadas);
        for (String a : llamadas) {
            assertTrue(a.contains("--model|fake-"), "toda llamada lleva un --model explicito: " + a);
            assertTrue(a.contains("--max-ai-credits|"), "toda llamada lleva --max-ai-credits: " + a);
            assertTrue(!a.contains("|auto"), "ninguna llamada usa auto: " + a);
        }
        assertTrue(llamadas.stream().noneMatch(a -> a.contains("push") && a.contains("--force")), "el agente no empuja");

        // El gh falso solo recibe lecturas
        List<String> gh = Files.readAllLines(ghLog, StandardCharsets.UTF_8);
        assertTrue(gh.stream().anyMatch(l -> l.startsWith("pr|checks|")), "debe haber leido los checks: " + gh);
        for (String l : gh) {
            assertTrue(l.matches("--version|(pr\\|(view|checks)|run\\|(view|list)|auth\\|status)(\\|.*)?"),
                    "gh solo recibe lecturas, y recibio: " + l);
        }

        // El push de la copia: la rama del remoto local esta en el commit de la copia; nada mas se movio
        Path corrida = ultimaCorrida(ide);
        String headCopia = git(corrida.resolve("vdi-maven"), "rev-parse", "HEAD").trim();
        String ramaRemota = gitDir(corrida.resolve("remoto-vdi.git"), "rev-parse", "refs/heads/feature/vdi-prueba").trim();
        assertEq(headCopia, ramaRemota, "la rama del remoto local debe estar en el HEAD de la copia");
        String refs = gitDir(corrida.resolve("remoto-vdi.git"), "for-each-ref", "--format=%(refname)");
        assertEq("refs/heads/development\nrefs/heads/feature/vdi-prueba", refs.trim(), "el remoto local solo tiene esas dos ramas");

        // El informe se puede pegar: sin el repo ni el remoto de la PR, sin URL
        for (String secreto : List.of("acme", "widgets", "github.example", "informe-sonar-inventado")) {
            assertTrue(!rep.contains(secreto), "el informe no debe traer '" + secreto + "':\n" + rep);
        }
        // Rutas (punto 2): el clon sale como <clon> y el JDK como <jdk>; ninguna ruta de la maquina
        assertTrue(rep.contains("<clon>") && rep.contains("<jdk>"), "el informe usa <clon> y <jdk>:\n" + rep);
        for (String ruta : List.of(ide.toString(), "Ide Falso PV", javaHome(), dir.toString())) {
            assertTrue(!rep.contains(ruta), "el informe no debe traer la ruta '" + ruta + "':\n" + rep);
        }
        assertTrue(rep.contains("=== PARA RELLENAR A MANO EN LA VDI"), "el informe acaba con la lista a mano");
    }

    private static void corridaSkipCopilot(Path dir, Path ide, Path bin, Path real) throws Exception {
        Path agentLog = dir.resolve("agente-skip.log");
        Path ghLog = dir.resolve("gh-skip.log");
        Map<String, String> env = entorno(bin, agentLog, ghLog);
        env.put("FAKE_AGENT_MODE", "bench");

        Path informe = dir.resolve("informe-skip.txt");
        Run r = pwsh(ide, real, env, "-SkipCopilot", "-SinVentana", "-IdeJavaHome", javaHome(),
                "-OutputReport", informe.toString());
        assertEq(0, r.code(), "la corrida con -SkipCopilot debe salir con 0:\n" + r.all());
        String rep = Files.readString(informe, StandardCharsets.UTF_8);

        assertTrue(!Files.exists(agentLog) || !Files.readString(agentLog, StandardCharsets.UTF_8).contains("CALL="),
                "con -SkipCopilot el agente falso registra 0 llamadas");
        for (String pv : List.of("PV2", "PV4", "PV5", "PV6", "PV7", "PV8")) {
            assertTrue(fila(rep, pv).startsWith(pv + " OMITIDO"), pv + " debe decir OMITIDO: " + fila(rep, pv) + "\n" + rep);
        }
        assertTrue(fila(rep, "PV3").startsWith("PV3 SI"), "PV3 no necesita a Copilot: " + fila(rep, "PV3") + "\n" + rep);
        assertTrue(rep.contains("Creditos totales: 0 de un tope de 10"), "sin llamadas, 0 creditos:\n" + rep);
        assertTrue(!Files.exists(ghLog) || Files.readAllLines(ghLog, StandardCharsets.UTF_8).stream()
                        .noneMatch(l -> l.startsWith("pr|")),
                "sin -PrNumero no se pregunta por ninguna PR");
    }

    private static void corridaConTope(Path dir, Path ide, Path bin, Path real) throws Exception {
        Path agentLog = dir.resolve("agente-tope.log");
        Path ghLog = dir.resolve("gh-tope.log");
        Map<String, String> env = entorno(bin, agentLog, ghLog);
        env.put("FAKE_AGENT_MODE", "bench");
        env.put("FAKE_AGENT_NANO_AIU", "1000000000");

        Path informe = dir.resolve("informe-tope.txt");
        Run r = pwsh(ide, real, env, "-Modelo", "fake-m", "-TopeCreditos", "1", "-SinVentana",
                "-IdeJavaHome", javaHome(), "-OutputReport", informe.toString());
        assertEq(0, r.code(), "la corrida con tope debe salir con 0:\n" + r.all());
        String rep = Files.readString(informe, StandardCharsets.UTF_8);

        assertEq(1, argumentosDeLlamadas(agentLog).size(), "con tope 1 y 1 credito por llamada, una sola llamada");
        assertTrue(rep.contains("TOPE"), "el informe dice que llego al tope:\n" + rep);
        assertTrue(rep.contains("Creditos totales: 1 de un tope de 1"), "suma 1 credito:\n" + rep);
        assertTrue(fila(rep, "PV2").startsWith("PV2 OMITIDO") && fila(rep, "PV2").contains("TOPE"),
                "PV2 no se hizo por el tope: " + fila(rep, "PV2"));
        assertTrue(fila(rep, "PV7").startsWith("PV7 SI"), "PV7 con el tope respetado: " + fila(rep, "PV7"));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Corridas de seguridad: el entorno de git, las herramientas que fallan y la ventana
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * GIT_DIR y compania apuntando al repo del usuario, un HOME con hooks y firma de commits, -TopeCreditos 2,5 y un
     * -OutputReport relativo: nada de eso debe tocar el repo del usuario ni ensuciar la carpeta desde donde se lanza.
     */
    private static void corridaEntornoGitHostil(Path dir, Path ide, Path bin, Path real, String commitCodigo) throws Exception {
        Map<String, String> env = entorno(bin, dir.resolve("agente-gitenv.log"), dir.resolve("gh-gitenv.log"));
        env.put("FAKE_AGENT_MODE", "bench");
        Path home = Files.createDirectories(dir.resolve("home hostil"));
        Path hooks = Files.createDirectories(dir.resolve("hooks hostiles"));
        Path marca = dir.resolve("marca-de-hook.txt");
        for (String h : List.of("pre-commit", "commit-msg", "post-commit", "pre-push")) {
            Path f = hooks.resolve(h);
            Files.writeString(f, "#!/bin/sh\necho " + h + " >> '" + marca + "'\nexit 1\n", StandardCharsets.UTF_8);
            f.toFile().setExecutable(true);
        }
        Path gitconfig = home.resolve(".gitconfig");
        Files.writeString(gitconfig, "[core]\n\thooksPath = " + hooks + "\n[commit]\n\tgpgsign = true\n[gpg]\n\tprogram = /bin/false\n",
                StandardCharsets.UTF_8);
        env.put("HOME", home.toString());
        Path gitReal = real.resolve(".git");
        env.put("GIT_DIR", gitReal.toString());
        env.put("GIT_WORK_TREE", real.toString());
        env.put("GIT_INDEX_FILE", gitReal.resolve("index").toString());
        env.put("GIT_OBJECT_DIRECTORY", gitReal.resolve("objects").toString());
        env.put("GIT_COMMON_DIR", gitReal.toString());
        env.put("GIT_CONFIG_COUNT", "2");
        env.put("GIT_CONFIG_KEY_0", "user.name");
        env.put("GIT_CONFIG_VALUE_0", "Intruso");
        env.put("GIT_CONFIG_KEY_1", "core.hooksPath");
        env.put("GIT_CONFIG_VALUE_1", hooks.toString());
        env.put("GIT_CONFIG_GLOBAL", gitconfig.toString());

        Run r = pwsh(ide, real, env, "-SkipCopilot", "-TopeCreditos", "2,5", "-SinVentana", "-IdeJavaHome", javaHome(),
                "-OutputReport", "informe-relativo.txt");
        assertEq(0, r.code(), "la corrida con el entorno de git hostil debe salir con 0:\n" + r.all());
        // Punto 1: un -OutputReport relativo cae en la carpeta de salida del script, no donde se lanzo
        Path enSalida = ide.resolve(".test-home").resolve("informe-relativo.txt");
        assertTrue(Files.isRegularFile(enSalida), "el informe relativo va a la carpeta de salida del script: " + enSalida);
        assertTrue(!Files.exists(real.resolve("informe-relativo.txt")), "el informe relativo no se escribe en el repo del usuario");
        String rep = Files.readString(enSalida, StandardCharsets.UTF_8);
        // Punto 4: 2,5 es dos y medio
        assertTrue(rep.contains("tope total: 2.5 creditos") && rep.contains("Creditos totales: 0 de un tope de 2.5"),
                "-TopeCreditos 2,5 es 2.5:\n" + rep);
        // Punto 1: las ordenes de git no ven el entorno del usuario y el repo de humo no corre sus hooks ni firma
        assertTrue(fila(rep, "PV1").startsWith("PV1 SI") && fila(rep, "PV1").contains(commitCodigo),
                "PV1 dice el commit de la copia, no el del repo del usuario: " + fila(rep, "PV1"));
        assertTrue(fila(rep, "PV3").startsWith("PV3 SI"), "PV3: " + fila(rep, "PV3") + "\n" + rep);
        assertTrue(rep.contains("Tests HTTP: todos OK"), "el repo de humo se prepara con los hooks y la firma del usuario:\n" + rep);
        assertTrue(!rep.contains("ERROR"), "sin errores en el informe:\n" + rep);
        assertTrue(!Files.exists(marca), "los hooks del usuario no corren en la prueba");
        assertTrue(!Files.exists(home.resolve(".idefalso")), "no se crea ~/.idefalso");
        assertEq("PV Test", git(ide, "config", "--local", "user.name").trim(), "el repo de la copia conserva su configuracion");
    }

    /** gh falla con un texto lleno de nombres de empresa y el Excel no se puede leer: ese texto no va al informe. */
    private static void corridaGhYExcelRotos(Path dir, Path ide, Path bin, Path real) throws Exception {
        Map<String, String> env = entorno(bin, dir.resolve("agente-fallos.log"), dir.resolve("gh-fallos.log"));
        env.put("FAKE_AGENT_MODE", "bench");
        String error = "error connecting to github.corp-secreta.example (usuario mlopez-corp, rama zafiro-secreto)";
        ajustarSpecGh(env, Map.of(
                "pr.view.exit", "1", "pr.view.stdout", "", "pr.view.stderr", error,
                "pr.checks.exit", "1", "pr.checks.stdout", "", "pr.checks.stderr", error));
        Path excel = dir.resolve("Sonar ProyectoClienteY roto.xlsx");
        Files.writeString(excel, "esto no es un xlsx\n", StandardCharsets.UTF_8);

        Path informe = dir.resolve("informe-fallos.txt");
        Run r = pwsh(ide, real, env, "-SkipCopilot", "-PrNumero", "7", "-PrRepo", "acme/widgets", "-SonarExcel", excel.toString(),
                "-SinVentana", "-IdeJavaHome", javaHome(), "-OutputReport", informe.toString());
        // Punto 8: con filas en NO el script sale con 1
        assertEq(1, r.code(), "con una fila en NO el script sale con 1:\n" + r.all());
        String rep = Files.readString(informe, StandardCharsets.UTF_8);
        assertTrue(fila(rep, "PV4").startsWith("PV4 NO"), "PV4 con gh roto: " + fila(rep, "PV4"));
        assertTrue(fila(rep, "PV5").startsWith("PV5 NO"), "PV5 con el Excel roto: " + fila(rep, "PV5"));
        // Punto 2: el informe da una categoria, nunca el texto de gh ni el nombre del Excel
        for (String fuga : List.of("corp-secreta", "mlopez", "zafiro", "ClienteY", "roto.xlsx", ".xlsx", "acme", "widgets")) {
            assertTrue(!rep.contains(fuga), "el informe no debe traer '" + fuga + "':\n" + rep);
        }
        assertTrue(fila(rep, "PV4").contains("gh") && fila(rep, "PV4").contains("consola"), "PV4 manda a la consola: " + fila(rep, "PV4"));
        assertTrue(fila(rep, "PV5").contains("consola"), "PV5 manda a la consola: " + fila(rep, "PV5"));
        // ...y la consola si trae el detalle: lo que la fila promete es verdad
        assertTrue(r.out().contains("corp-secreta"), "la consola muestra el error de gh:\n" + r.out());
        assertTrue(r.out().contains("ProyectoClienteY"), "la consola muestra el error del Excel:\n" + r.out());
    }

    /** `git init` del repo de humo falla: no se sigue con config, add y commit (irian al repo que lo contiene), y `gh pr checks` falla. */
    private static void corridaGitInitFalla(Path dir, Path ide, Path bin, Path real) throws Exception {
        Map<String, String> env = entorno(bin, dir.resolve("agente-gitroto.log"), dir.resolve("gh-gitroto.log"));
        env.put("FAKE_AGENT_MODE", "bench");
        Path shimDir = Files.createDirectories(dir.resolve("git roto bin"));
        Path shimLog = dir.resolve("git-roto.log");
        String gitReal = new String(new ProcessBuilder("sh", "-c", "command -v git").start().getInputStream().readAllBytes(),
                StandardCharsets.UTF_8).trim();
        Path shim = shimDir.resolve("git");
        Files.writeString(shim, "#!/bin/sh\necho \"$*\" >> '" + shimLog + "'\ncase \"$*\" in\n"
                + "  *smoke-repo*init*|*init*smoke-repo*) echo 'fatal: git init de mentira' >&2; exit 128;;\nesac\n"
                + "exec '" + gitReal + "' \"$@\"\n", StandardCharsets.UTF_8);
        shim.toFile().setExecutable(true);
        env.put("PATH", shimDir + File.pathSeparator + env.get("PATH"));
        // IdeFalso ve la PR y 0 checks; el `gh pr checks` directo del script falla
        ajustarSpecGh(env, Map.of("pr.checks.stdout", "[]", "pr.checks.exit", "0",
                "pr.checks.bucket.exit", "1", "pr.checks.bucket.stdout", "",
                "pr.checks.bucket.stderr", "error connecting to ghe.corp-secreta.example"));
        String antesConfig = Files.readString(ide.resolve(".git/config"), StandardCharsets.UTF_8);

        Path informe = dir.resolve("informe-gitroto.txt");
        Run r = pwsh(ide, real, env, "-SkipCopilot", "-PrNumero", "7", "-PrRepo", "acme/widgets", "-SinVentana",
                "-IdeJavaHome", javaHome(), "-OutputReport", informe.toString());
        String rep = Files.readString(informe, StandardCharsets.UTF_8);

        // Punto 1: si `git init` falla, nada mas toca el repo de humo
        assertTrue(r.out().contains("ERROR preparando el repo de humo"), "se dice que el repo de humo no se preparo:\n" + r.out());
        long llamadasAlHumo = Files.readAllLines(shimLog, StandardCharsets.UTF_8).stream().filter(l -> l.contains("smoke-repo")).count();
        assertEq(1L, llamadasAlHumo, "tras el fallo de `git init` no hay mas ordenes sobre el repo de humo");
        assertEq(antesConfig, Files.readString(ide.resolve(".git/config"), StandardCharsets.UTF_8),
                "el repo que contiene al de humo (el clon) no cambia su configuracion");
        assertEq("1", git(ide, "rev-list", "--count", "HEAD").trim(), "el clon no recibe ningun commit");
        assertEq(1, r.code(), "un repo de humo que no se prepara hace salir con 1:\n" + r.all());
        // Punto 7: si `gh pr checks` falla, la fila es NO y no «coinciden 0 = 0»
        assertTrue(fila(rep, "PV4").startsWith("PV4 NO"), "PV4 con `gh pr checks` roto: " + fila(rep, "PV4"));
        assertTrue(!fila(rep, "PV4").contains("coinciden") && fila(rep, "PV4").contains("consola"),
                "PV4 dice que gh fallo: " + fila(rep, "PV4"));
        assertTrue(!rep.contains("corp-secreta"), "el informe no trae el host de gh:\n" + rep);
    }

    /**
     * La ventana abierta (PV8) y hablada por HTTP, con el script esperando el Intro por la entrada estandar: el envoltorio de
     * copilot rechaza `model=auto`, apunta cada llamada y se niega a pasar del tope total; al cerrar, el gasto se suma.
     */
    private static void corridaVentana(Path dir, Path ide, Path bin, Path real) throws Exception {
        Path agentLog = dir.resolve("agente-ventana.log");
        Map<String, String> env = entorno(bin, agentLog, dir.resolve("gh-ventana.log"));
        env.put("FAKE_AGENT_MODE", "bench");
        env.put("FAKE_AGENT_SOLVE_NEEDS_ARG", "--allow-tool=write");
        env.put("FAKE_AGENT_BENCH_RULES", escribirReglasDeArreglo(dir.resolve("reglas-ventana.properties"), ide).toString());
        Path informe = dir.resolve("informe-ventana.txt");
        Path salida = dir.resolve("ventana.out");
        Path errores = dir.resolve("ventana.err");
        List<String> cmd = List.of(pwsh, "-NoProfile", "-NonInteractive", "-File", ide.resolve("prueba-vdi.ps1").toString(),
                "-Modelo", "fake-m", "-TopeCreditos", "6", "-IdeJavaHome", javaHome(), "-OutputReport", informe.toString());
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(real.toFile());
        pb.environment().putAll(env);
        pb.redirectOutput(salida.toFile()).redirectError(errores.toFile());
        Process p = pb.start();
        try {
            esperarTexto(p, salida, "pulsa Intro", 240);
            String consola = Files.readString(salida, StandardCharsets.UTF_8);
            // Punto 5 (D8): la consola muestra la direccion con el token, que es lo que el aviso promete
            Matcher url = Pattern.compile("http://127\\.0\\.0\\.1:(\\d+)/\\?token=([0-9a-fA-F]+)").matcher(consola);
            assertTrue(url.find(), "la consola muestra la direccion de la ventana con el token:\n" + consola);
            String base = "http://127.0.0.1:" + url.group(1);
            String token = url.group(2);
            long antes = argumentosDeLlamadas(agentLog).size();
            assertEq(3L, antes, "hasta aqui, las tres llamadas del script");

            HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
            HttpResponse<String> entrada = http.send(HttpRequest.newBuilder(URI.create(base + "/?token=" + token)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            String cookie = entrada.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];

            // Una con model=auto: el envoltorio la rechaza antes de que llegue al agente
            preguntarYEsperar(http, base, cookie, "&model=auto", "hola auto");
            assertEq(antes, (long) argumentosDeLlamadas(agentLog).size(), "model=auto no llega al agente");
            // Quedan 5.25 de 6: caben dos llamadas con tope 2 (4) y la tercera (6) no
            preguntarYEsperar(http, base, cookie, "", "hola 1");
            preguntarYEsperar(http, base, cookie, "", "hola 2");
            preguntarYEsperar(http, base, cookie, "", "hola 3");
            List<String> deLaVentana = argumentosDeLlamadas(agentLog).subList((int) antes, argumentosDeLlamadas(agentLog).size());
            assertEq(2, deLaVentana.size(), "el tope total deja pasar dos llamadas de la ventana: " + deLaVentana);
            double topes = 0;
            for (String a : deLaVentana) {
                assertTrue(a.contains("--model|fake-m") && !a.contains("|auto"), "con --model explicito: " + a);
                Matcher c = Pattern.compile("--max-ai-credits\\|(\\d+)").matcher(a);
                assertTrue(c.find(), "con --max-ai-credits: " + a);
                topes += Double.parseDouble(c.group(1));
            }
            assertTrue(0.75 + topes <= 6.0, "gastado + topes de la ventana <= -TopeCreditos: 0.75 + " + topes);
            Path ventanaTxt = ultimaCorrida(ide).resolve("copilot-ventana.txt");
            List<String> libro = Files.readAllLines(ventanaTxt, StandardCharsets.UTF_8);
            assertEq(2L, libro.stream().filter(l -> l.startsWith("R|")).count(), "el envoltorio apunta las dos llamadas: " + libro);
            assertEq(2L, libro.stream().filter(l -> l.startsWith("X|")).count(), "y las dos rechazadas: " + libro);

            // Cerrar la ventana: Intro
            p.getOutputStream().write('\n');
            p.getOutputStream().flush();
            p.getOutputStream().close();
            assertTrue(p.waitFor(120, TimeUnit.SECONDS), "el script acaba tras el Intro");
            assertEq(0, p.exitValue(), "la corrida con ventana sale con 0:\n" + Files.readString(salida) + Files.readString(errores));
        } finally {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
        }
        String rep = Files.readString(informe, StandardCharsets.UTF_8);
        // Punto 3: el gasto de la ventana entra en el total (0.75 del script + 2 llamadas de 0.25)
        assertTrue(rep.contains("Creditos totales: 1.25 de un tope de 6"), "el total incluye lo gastado en la ventana:\n" + rep);
        assertTrue(rep.contains("La ventana al cerrarla") && rep.contains("2 llamada(s)") && rep.contains("2 rechazada(s)"),
                "el informe cuenta lo que paso en la ventana:\n" + rep);
        assertTrue(fila(rep, "PV7").startsWith("PV7 SI"), "PV7: " + fila(rep, "PV7"));
        assertTrue(fila(rep, "PV8").startsWith("PV8 SI"), "PV8: " + fila(rep, "PV8"));
        // Punto 5 (D8): el aviso dice la verdad y el token no sale en el informe
        assertTrue(rep.contains("consola"), "el aviso remite a la consola:\n" + rep);
        assertTrue(!rep.matches("(?s).*token=[0-9a-fA-F]{6,}.*"), "el token de la ventana no va al informe:\n" + rep);
    }

    private static void preguntarYEsperar(HttpClient http, String base, String cookie, String extra, String texto) throws Exception {
        HttpRequest ask = HttpRequest.newBuilder(URI.create(base + "/api/agent/ask?repo=vdi-demo&noUpdate=true" + extra))
                .header("Cookie", cookie).header("Origin", base).header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(texto)).build();
        HttpResponse<String> resp = http.send(ask, HttpResponse.BodyHandlers.ofString());
        assertEq(202, resp.statusCode(), "POST /api/agent/ask: " + resp.body());
        Matcher id = Pattern.compile("\"runId\"\\s*:\\s*\"([^\"]+)\"").matcher(resp.body());
        assertTrue(id.find(), "la respuesta trae runId: " + resp.body());
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (System.nanoTime() < limite) {
            HttpRequest out = HttpRequest.newBuilder(URI.create(base + "/api/agent/runs/" + id.group(1) + "/output"))
                    .header("Cookie", cookie).header("Origin", base).GET().build();
            String body = http.send(out, HttpResponse.BodyHandlers.ofString()).body();
            if (Pattern.compile("\"done\"\\s*:\\s*true").matcher(body).find()) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("la llamada del agente no acabo: " + texto);
    }

    private static void esperarTexto(Process proceso, Path fichero, String texto, int segundos) throws Exception {
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(segundos);
        while (System.nanoTime() < limite) {
            boolean acabado = !proceso.isAlive();
            if (Files.exists(fichero) && Files.readString(fichero, StandardCharsets.UTF_8).contains(texto)) {
                return;
            }
            if (acabado) {
                break;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("no salio '" + texto + "' en " + fichero + ":\n"
                + (Files.exists(fichero) ? Files.readString(fichero, StandardCharsets.UTF_8) : "(sin fichero)"));
    }

    /** Cambia claves del guion del gh falso (FAKE_GH_SPEC) de una corrida. */
    private static void ajustarSpecGh(Map<String, String> env, Map<String, String> cambios) throws IOException {
        Path spec = Path.of(env.get("FAKE_GH_SPEC"));
        Properties p = new Properties();
        try (var r = Files.newBufferedReader(spec, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        cambios.forEach(p::setProperty);
        try (var w = Files.newBufferedWriter(spec, StandardCharsets.UTF_8)) {
            p.store(w, null);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Pruebas rapidas: sin compilar el IDE
    // ---------------------------------------------------------------------------------------------------------------

    private static void rapidas(Path dir) throws Exception {
        Path script = workspace.resolve("prueba-vdi.ps1");
        List<String> lineas = Files.readAllLines(script, StandardCharsets.UTF_8);

        // La cabecera trae una sola orden para lanzarlo
        int param = lineas.indexOf("param(");
        assertTrue(param > 0, "prueba-vdi.ps1 debe tener un bloque param(");
        List<String> cabecera = lineas.subList(0, param);
        List<String> ordenes = cabecera.stream().filter(l -> l.contains("-File prueba-vdi.ps1")).toList();
        assertEq(1, ordenes.size(), "la cabecera trae una sola orden para lanzarlo: " + ordenes);
        assertTrue(ordenes.get(0).contains("-ExecutionPolicy Bypass") && ordenes.get(0).contains("-Modelo"),
                "la orden pide -Modelo: " + ordenes.get(0));
        String cab = String.join("\n", cabecera);
        for (String dato : List.of("~/.m2", "org.openrewrite.maven:rewrite-maven-plugin:6.46.1",
                "org.openrewrite.recipe:rewrite-migrate-java:3.42.1", "-TopeCreditos", "-PrNumero", "-SonarExcel", "-Revision")) {
            assertTrue(cab.contains(dato), "la cabecera debe mencionar " + dato);
        }

        // Parametros mal puestos: paran antes de gastar nada
        Path real = prepararRepoReal(dir.resolve("repo real del usuario"));
        Map<String, String> env = new java.util.HashMap<>();
        Run sinModelo = pwsh(workspace, real, env, "-SinVentana");
        assertTrue(sinModelo.code() != 0 && sinModelo.all().contains("-Modelo"), "sin -Modelo ni -SkipCopilot: " + sinModelo.all());
        Run auto = pwsh(workspace, real, env, "-Modelo", "auto");
        assertTrue(auto.code() != 0 && auto.all().contains("auto"), "-Modelo auto no vale: " + auto.all());
        Run sinRepo = pwsh(workspace, real, env, "-SkipCopilot", "-PrNumero", "5");
        assertTrue(sinRepo.code() != 0 && sinRepo.all().contains("-PrRepo"), "-PrNumero sin -PrRepo: " + sinRepo.all());
        Run tope0 = pwsh(workspace, real, env, "-SkipCopilot", "-TopeCreditos", "0");
        assertTrue(tope0.code() != 0 && tope0.all().contains("-TopeCreditos"), "-TopeCreditos 0: " + tope0.all());
        Run sinExcel = pwsh(workspace, real, env, "-SkipCopilot", "-SonarExcel", dir.resolve("no-existe.xlsx").toString());
        assertTrue(sinExcel.code() != 0 && sinExcel.all().contains("-SonarExcel"), "-SonarExcel que no existe: " + sinExcel.all());

        // -TopeCreditos (punto 4): solo numeros con punto o coma decimal, de 1 en adelante; lo demas, 2 antes de crear nada
        Path copia = Files.createDirectories(dir.resolve("copia rapida"));
        Files.copy(script, copia.resolve("prueba-vdi.ps1"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(workspace.resolve("ide.ps1"), copia.resolve("ide.ps1"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if (toca("tope")) {
            for (String malo : List.of("NaN", "Infinity", "-Infinity", "-2", "0", "0,5", "abc", "1,2,3", "1e3", "0x10", "1.5.2", " ")) {
                Run r = malo.startsWith("-")
                        ? pwsh(copia, real, env, "-SkipCopilot", "-SinVentana", "-TopeCreditos:" + malo)
                        : pwsh(copia, real, env, "-SkipCopilot", "-SinVentana", "-TopeCreditos", malo);
                assertEq(2, r.code(), "-TopeCreditos " + malo + " debe salir con 2:\n" + r.all());
                assertTrue(r.all().contains("-TopeCreditos"), "-TopeCreditos " + malo + " dice cual es el parametro: " + r.all());
            }
            Run negativo = pwsh(copia, real, env, "-SkipCopilot", "-SinVentana", "-TopeCreditos", "-2");
            assertEq(2, negativo.code(), "-TopeCreditos -2 debe salir con 2:\n" + negativo.all());
            assertTrue(!Files.exists(copia.resolve(".test-home")), "un -TopeCreditos malo no crea nada");
        }

        // Redaccion: el informe no lleva nombres de repo ni de remoto
        String ps = String.join("\n",
                "$ErrorActionPreference = 'Stop'",
                "$errors = $null",
                "$ast = [System.Management.Automation.Language.Parser]::ParseFile('" + script.toString().replace("'", "''")
                        + "', [ref]$null, [ref]$errors)",
                "if ($errors -and $errors.Count -gt 0) { throw ('Parse errors: ' + ($errors.Message -join '; ')) }",
                "$fnAst = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Redact-VdiReport' }, $true)",
                "if (-not $fnAst) { throw 'Falta Redact-VdiReport' }",
                ". ([scriptblock]::Create($fnAst.Extent.Text))",
                "$t = @(",
                "  'PR en acme/widgets (repo widgets, dueno ACME)',",
                "  'remoto git@github.example:acme/widgets.git y https://github.example/acme/widgets/pull/7',",
                "  'remoto ssh://git@git.corp.example/acme/widgets.git',",
                "  'ventana en http://127.0.0.1:8080/ y http://localhost:9/'",
                ") -join \"`n\"",
                "$r = Redact-VdiReport -Text $t -UserName 'u1' -ComputerName 'PC-9' -UserDomain 'DOM' -UserProfile 'C:\\Users\\u1' -ExtraNames @('acme/widgets', 'acme', 'widgets')",
                "foreach ($leak in @('acme', 'widgets', 'github.example', 'git.corp.example', 'ACME')) {",
                "  if ($r -match [regex]::Escape($leak)) { throw ('Fuga tras redactar: ' + $leak + ' en ' + $r) }",
                "}",
                "if (-not $r.Contains('http://127.0.0.1:8080/') -or -not $r.Contains('http://localhost:9/')) { throw ('Se redacto la ventana local: ' + $r) }",
                "$sin = Redact-VdiReport -Text 'nada que ocultar' -UserName 'u1' -ComputerName 'PC-9' -UserDomain 'DOM' -UserProfile 'C:\\Users\\u1'",
                "if ($sin -ne 'nada que ocultar') { throw ('Sin ExtraNames cambio el texto: ' + $sin) }");
        Run red = run(workspace, Map.of(), pwsh, "-NoProfile", "-NonInteractive", "-Command", ps);
        assertEq(0, red.code(), "Redact-VdiReport con nombres de repo y de remoto:\n" + red.all());

        // Redaccion por principio (punto 2): casos de los verificadores A (R1-R6) y B (D1, D1b, D7), mas los nuevos <clon> y <jdk>
        String casos = REDACCION_CASOS.replace("@@SCRIPT@@", script.toString().replace("'", "''"));
        Run casosRun = run(workspace, Map.of(), pwsh, "-NoProfile", "-NonInteractive", "-Command", casos);
        assertEq(0, casosRun.code(), "casos de redaccion:\n" + casosRun.all());

        // El repo de juguete: un fallo y el test que lo pilla, y compila
        Path toy = workspace.resolve("tests/fixtures/vdi-maven");
        String pom = Files.readString(toy.resolve("pom.xml"), StandardCharsets.UTF_8);
        assertTrue(pom.contains("<artifactId>junit</artifactId>"), "el pom del juguete lleva JUnit");
        String calc = Files.readString(toy.resolve("src/main/java/demo/Calc.java"), StandardCharsets.UTF_8);
        assertTrue(calc.contains("a - b"), "Calc.suma resta: es el fallo");
        String test = Files.readString(toy.resolve("src/test/java/demo/CalcTest.java"), StandardCharsets.UTF_8);
        assertTrue(test.contains("assertEquals(5, Calc.suma(2, 3))"), "CalcTest pilla el fallo");
        assertTrue(Files.readString(toy.resolve(".gitignore"), StandardCharsets.UTF_8).contains("target/"), "target/ fuera de git");
        assertTrue(Files.readString(toy.resolve(".idefalso/pr.properties"), StandardCharsets.UTF_8).contains("rama.base=development"),
                "la rama base del juguete es development");
        Path salida = Files.createDirectories(dir.resolve("juguete-compilado"));
        var compilador = javax.tools.ToolProvider.getSystemJavaCompiler();
        assertEq(0, compilador.run(null, null, null, "-d", salida.toString(), toy.resolve("src/main/java/demo/Calc.java").toString()),
                "Calc.java compila");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Montaje
    // ---------------------------------------------------------------------------------------------------------------

    /** Una copia del codigo de IdeFalso en una carpeta con espacios, como un clon: con git, para que PV1 diga el commit. */
    private static Path prepararCopia(Path dir) throws Exception {
        Path ide = dir.resolve("Ide Falso PV");
        Files.createDirectories(ide);
        Files.copy(workspace.resolve("prueba-vdi.ps1"), ide.resolve("prueba-vdi.ps1"));
        Files.copy(workspace.resolve("ide.ps1"), ide.resolve("ide.ps1"));
        copyTree(workspace.resolve("src"), ide.resolve("src"));
        copyTree(workspace.resolve("skills"), ide.resolve("skills"));
        copyTree(workspace.resolve("tests/fixtures/vdi-maven"), ide.resolve("tests/fixtures/vdi-maven"));
        git(ide, "init", "-q");
        git(ide, "config", "user.email", "pv@example.com");
        git(ide, "config", "user.name", "PV Test");
        git(ide, "add", "--", "prueba-vdi.ps1", "ide.ps1");
        git(ide, "commit", "-q", "-m", "copia del codigo");
        return ide;
    }

    /** Los falsos que el script encuentra en el PATH: copilot, gh y mvn. */
    private static Path prepararFalsos(Path dir) throws IOException {
        Path bin = Files.createDirectories(dir.resolve("falsos bin"));
        escribirFalso(bin, "copilot", "FakeAgent");
        escribirFalso(bin, "gh", "FakeGh");
        escribirFalso(bin, "mvn", "FakeMvn");
        // `ide serve --open` abre el navegador con xdg-open: aqui no abre nada
        Path xdg = bin.resolve("xdg-open");
        Files.writeString(xdg, "#!/bin/sh\nexit 0\n", StandardCharsets.UTF_8);
        if (!xdg.toFile().setExecutable(true)) {
            throw new IOException("No se pudo hacer ejecutable " + xdg);
        }
        return bin;
    }

    private static void escribirFalso(Path bin, String nombre, String clase) throws IOException {
        Path f = bin.resolve(nombre);
        // Un solo hilo de GC y de compilacion: la prueba corre en una jaula con tope de hilos y cada falso es una JVM mas
        String lanza = "exec \"" + javaExe + "\" -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:CICompilerCount=1 -cp \""
                + testClasses + "\" " + clase + " \"$@\"";
        // El copilot de verdad no lee la entrada cuando recibe -p; el falso la leeria entera y se quedaria esperando la del script
        String sinEntrada = "copilot".equals(nombre)
                ? "for a in \"$@\"; do\n  if [ \"$a\" = \"-p\" ]; then " + lanza + " </dev/null; fi\ndone\n"
                : "";
        Files.writeString(f, "#!/bin/sh\n" + sinEntrada + lanza + "\n", StandardCharsets.UTF_8);
        if (!f.toFile().setExecutable(true)) {
            throw new IOException("No se pudo hacer ejecutable " + f);
        }
    }

    /** Un repo «del usuario» con un commit, una rama de mas y un fichero sin seguir: el script no debe tocar nada. */
    private static Path prepararRepoReal(Path repo) throws Exception {
        if (Files.isDirectory(repo)) {
            return repo;
        }
        Files.createDirectories(repo);
        git(repo, "init", "-q");
        git(repo, "config", "user.email", "real@example.com");
        git(repo, "config", "user.name", "Real User");
        Files.writeString(repo.resolve("trabajo.txt"), "trabajo del usuario\n", StandardCharsets.UTF_8);
        git(repo, "add", "--", "trabajo.txt");
        git(repo, "commit", "-q", "-m", "trabajo");
        git(repo, "branch", "rama-del-usuario");
        Files.writeString(repo.resolve("sin-seguir.txt"), "a medias\n", StandardCharsets.UTF_8);
        return repo;
    }

    private static String fotoDelRepo(Path repo) throws Exception {
        return git(repo, "status", "--porcelain=v1", "--untracked-files=all") + "--\n"
                + git(repo, "for-each-ref", "--format=%(refname) %(objectname)") + "--\n"
                + git(repo, "rev-parse", "HEAD") + "--\n"
                + Files.readString(repo.resolve(".git/config"), StandardCharsets.UTF_8) + "--\n"
                + Files.readString(repo.resolve("sin-seguir.txt"), StandardCharsets.UTF_8);
    }

    private static Map<String, String> entorno(Path bin, Path agentLog, Path ghLog) throws IOException {
        Map<String, String> env = new java.util.HashMap<>();
        env.put("PATH", bin + File.pathSeparator + System.getenv("PATH"));
        env.put("FAKE_AGENT_LOG_FILE", agentLog.toString());
        env.put("FAKE_GH_LOG", ghLog.toString());
        Path spec = ghLog.resolveSibling(ghLog.getFileName() + ".spec.properties");
        Properties p = new Properties();
        p.setProperty("pr.view.stdout", "{\"number\":7,\"title\":\"Titulo inventado\",\"url\":\"https://github.example/acme/widgets/pull/7\","
                + "\"isDraft\":false,\"baseRefName\":\"development\",\"state\":\"OPEN\"}");
        p.setProperty("pr.checks.stdout", "[{\"name\":\"build\",\"state\":\"SUCCESS\",\"bucket\":\"pass\",\"workflow\":\"ci\","
                + "\"link\":\"https://github.example/acme/widgets/actions/runs/101/job/1\"},"
                + "{\"name\":\"quality\",\"state\":\"FAILURE\",\"bucket\":\"fail\",\"workflow\":\"ci\","
                + "\"link\":\"https://github.example/acme/widgets/actions/runs/102/job/2\"},"
                + "{\"name\":\"security\",\"state\":\"SKIPPED\",\"bucket\":\"skipping\",\"workflow\":\"ci\","
                + "\"link\":\"https://github.example/acme/widgets/actions/runs/103/job/3\"}]");
        p.setProperty("pr.checks.exit", "0");
        p.setProperty("run.view.stdout", "linea 1\nlinea 2\n[ERROR] Quality gate failed\nlinea 4");
        try (var w = Files.newBufferedWriter(spec, StandardCharsets.UTF_8)) {
            p.store(w, null);
        }
        env.put("FAKE_GH_SPEC", spec.toString());
        return env;
    }

    /** El agente falso arregla Calc.suma, pero solo en una llamada que pueda escribir. 0,25 creditos por llamada. */
    private static Path escribirReglasDeArreglo(Path file, Path ide) throws IOException {
        String calc = Files.readString(ide.resolve("tests/fixtures/vdi-maven/src/main/java/demo/Calc.java"), StandardCharsets.UTF_8);
        Properties p = new Properties();
        p.setProperty("default.action", "solve");
        p.setProperty("default.nanoAiu", "250000000");
        p.setProperty("default.file", "src/main/java/demo/Calc.java");
        p.setProperty("default.content", calc.replace("a - b", "a + b"));
        try (var w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            p.store(w, null);
        }
        return file;
    }

    private static void escribirExcelInventado(Path xlsx) throws IOException {
        List<List<String>> filas = List.of(
                List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                List.of("MAJOR", "Mensaje inventado 1", "Java", "BUG", "Calc.java", "src/main/java/demo/Calc.java", "9L", ""),
                List.of("CRITICAL", "Mensaje inventado 2", "Java", "VULNERABILITY", "Calc.java", "src/main/java/demo/Calc.java", "10L", ""),
                List.of("MAJOR", "Mensaje inventado 3", "Java", "BUG", "Otra.java", "src/main/java/demo/Otra.java", "3L", ""));
        Pr3SonarTests.writeRealShapeXlsx(xlsx, "2026-11-20",
                List.of(List.of("Rule name", "Count"), List.of("java:S109", "3")), filas, false);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Lectura de resultados
    // ---------------------------------------------------------------------------------------------------------------

    private static String fila(String informe, String pv) {
        Matcher m = Pattern.compile("(?m)^" + pv + " .*$").matcher(informe);
        if (!m.find()) {
            throw new AssertionError("El informe no tiene la fila " + pv + ":\n" + informe);
        }
        return m.group();
    }

    /** La linea ARGS= de cada llamada que registro el agente falso. */
    private static List<String> argumentosDeLlamadas(Path log) throws IOException {
        if (!Files.exists(log)) {
            return List.of();
        }
        return Files.readAllLines(log, StandardCharsets.UTF_8).stream().filter(l -> l.startsWith("ARGS=")).toList();
    }

    private static Path ultimaCorrida(Path ide) throws IOException {
        try (Stream<Path> s = Files.list(ide.resolve(".test-home"))) {
            return s.filter(p -> p.getFileName().toString().startsWith("vdi-run-")).sorted().reduce((a, b) -> b)
                    .orElseThrow(() -> new AssertionError("No hay carpeta vdi-run-* en .test-home"));
        }
    }

    private static String javaHome() {
        return Path.of(javaExe).toAbsolutePath().getParent().getParent().toString();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Procesos
    // ---------------------------------------------------------------------------------------------------------------

    /** Corre prueba-vdi.ps1 con pwsh desde cwd (el «repo real» del usuario: el script no debe tocarlo). */
    private static Run pwsh(Path ideOWorkspace, Path cwd, Map<String, String> env, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(pwsh, "-NoProfile", "-NonInteractive", "-File",
                ideOWorkspace.resolve("prueba-vdi.ps1").toString()));
        cmd.addAll(List.of(args));
        return run(cwd, env, cmd.toArray(String[]::new));
    }

    private static Run run(Path cwd, Map<String, String> env, String... cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(cwd.toFile());
        pb.environment().putAll(env);
        Path out = Files.createTempFile(scratch, "pv-out", ".txt");
        Path err = Files.createTempFile(scratch, "pv-err", ".txt");
        pb.redirectOutput(out.toFile()).redirectError(err.toFile()).redirectInput(ProcessBuilder.Redirect.from(nullInput()));
        Process p = pb.start();
        if (!p.waitFor(540, TimeUnit.SECONDS)) {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            throw new AssertionError("El proceso tardo mas de 540 s: " + String.join(" ", cmd));
        }
        Run r = new Run(p.exitValue(), Files.readString(out, StandardCharsets.UTF_8), Files.readString(err, StandardCharsets.UTF_8));
        Files.deleteIfExists(out);
        Files.deleteIfExists(err);
        return r;
    }

    private static File nullInput() {
        return new File(System.getProperty("os.name", "").toLowerCase().contains("win") ? "NUL" : "/dev/null");
    }

    private static String git(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toString()));
        cmd.addAll(List.of(args));
        return gitRun(cmd);
    }

    private static String gitDir(Path gitDir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("git", "--git-dir", gitDir.toString()));
        cmd.addAll(List.of(args));
        return gitRun(cmd);
    }

    private static String gitRun(List<String> cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0) {
            throw new AssertionError("git fallo (" + String.join(" ", cmd) + "): " + out);
        }
        return out;
    }

    private static void copyTree(Path src, Path dst) throws IOException {
        try (Stream<Path> walk = Files.walk(src)) {
            for (Path source : walk.toList()) {
                Path target = dst.resolve(src.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target);
                }
            }
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (!expected.equals(actual)) {
            throw new AssertionError(msg + "\nesperado: " + expected + "\nactual:   " + actual);
        }
    }
}
