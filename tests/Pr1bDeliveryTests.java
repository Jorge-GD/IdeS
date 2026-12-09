import ide.AgentInvocation;
import ide.AgentProfile;
import ide.AppConfig;
import ide.ExternalProcess;
import ide.GitClient;
import ide.RepoConfig;
import ide.pr.PrDeliveryJson;
import ide.pr.PrDeliveryService;
import ide.pr.SimpleJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bateria TDD de PR1b (commit, push, pr crear, bloqueo IDEFALSO_AGENTE=1 y perfil del agente).
 */
public final class Pr1bDeliveryTests {

    private Pr1bDeliveryTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Uso: Pr1bDeliveryTests <testDir> <ideClasses>");
        }
        runAll(Path.of(args[0]), Path.of(args[1]));
    }

    public static void runAll(Path testDir, Path ideClasses) throws Exception {
        Path testClasses = ideClasses.getParent().resolve("test-classes");
        testCommitSelectivoYVacio(testDir.resolve("01-commit"), ideClasses);
        testPushBareYHashCambiado(testDir.resolve("02-push-bare"), ideClasses);
        testRamaProtegidaSinLlamarGit(testDir.resolve("03-protegida"), ideClasses);
        testPushConPr1MalYConfirmar(testDir.resolve("04-confirmar-mal"), ideClasses);
        testSinPushForzado(testDir.resolve("05-no-force"), ideClasses);
        testDosRemotosSinParametro(testDir.resolve("06-dos-remotos"), ideClasses);
        testCredencialesGit(testDir.resolve("07-credenciales"), ideClasses);
        testPrCrearUnaSolaVez(testDir.resolve("08-pr-crear"), ideClasses, testClasses);
        testAgenteEnvBloqueadoSinLlamarGit(testDir.resolve("09-agente-env"), ideClasses);
        testAgentProfileBloqueaOrdenesYFijaEnv();
        testRemotoInvalidoYFlagForceEnRemoto(testDir.resolve("10-remoto-invalido"), ideClasses);
        testCommitValidacionFicherosContraStatus(testDir.resolve("11-commit-validacion"), ideClasses);
        testPrCrearRechazaSinSubir(testDir.resolve("12-pr-sin-subir"), ideClasses, testClasses);
        testPushDestinoConPushDefaultUpstream(testDir.resolve("13-push-default-upstream"), ideClasses);
        testPushRamaConMasNoFuerzaOtraRama(testDir.resolve("14-rama-mas"), ideClasses);
        testPushConConfigRemotaForzadaNoFuerza(testDir.resolve("15-config-remota-fuerza"), ideClasses);
        testEnvioMuestraLosQueSalen(testDir.resolve("16-envio-commits"), ideClasses);
        testPrCrearConPrCerradaOFusionada(testDir.resolve("17-pr-cerrada"), ideClasses, testClasses);
        testPrCrearConGhQueFalla(testDir.resolve("18-pr-gh-falla"), ideClasses, testClasses);
        testAgenteConCualquierValorNoVacio(testDir.resolve("19-agente-valor"), ideClasses);
        testCommitBorradoYaEnIndice(testDir.resolve("20-commit-git-rm"), ideClasses);
        testRamaProtegidaSinDistinguirMayusculasNiOrigen(testDir.resolve("21-protegida-r5"), ideClasses);
        testPushConHeadSueltoSeNiegaAntesDeGit(testDir.resolve("22-head-suelto"), ideClasses);
        testPrCrearConHeadSueltoDiceSinRama(testDir.resolve("23-pr-head-suelto"), ideClasses, testClasses);
        testRamaQueSeLlamaComoUnaEtiqueta(testDir.resolve("24-rama-como-etiqueta"), ideClasses, testClasses);
    }

    /**
     * R6-2: con el HEAD suelto, «Crear PR en borrador» dice la misma frase de «sin rama» que el push (no «haz push primero»,
     * que no se puede hacer) y no llama a gh.
     */
    private static void testPrCrearConHeadSueltoDiceSinRama(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");
        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", "feat/suelta");
        commitFile(repo, "a.txt", "a");
        git(repo, "push", "-u", "origin", "feat/suelta");
        Path spec = dir.resolve("gh.spec");
        Path ghLog = dir.resolve("gh.log");
        Files.writeString(spec,
                "pr.view.exit=1\npr.view.stderr=no pull requests found\n"
                        + "pr.create.exit=0\npr.create.stdout=https://example.invalid/pr/77\n",
                StandardCharsets.UTF_8);
        setupHomeWithFakeGh(home, testClasses, spec, ghLog);
        registerRepo(ideClasses, home, "demo", repo);
        git(repo, "checkout", "--detach");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();

        RepoConfig rc = new RepoConfig("demo", repo, "", "java", "", "");
        PrDeliveryService svc = new PrDeliveryService(AppConfig.load(home));
        String frasePush = svc.push(rc, hash, "", true).salida();
        PrDeliveryService.ActionResult crear = svc.createDraftPr(rc, hash, "", null, null);
        assertEquals("sin_rama", crear.motivo(), "crear la PR con HEAD suelto: el motivo es sin_rama (no sin_subir)");
        assertEquals(frasePush, crear.salida(), "crear la PR da la misma frase que el push");
        assertNotContains(crear.salida(), "haz push primero", "no manda a hacer un push imposible");

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", hash);
        assertEquals(1, res.exitCode(), "pr crear con HEAD suelto sale con 1: " + res.stdout() + res.stderr());
        assertContains(res.stdout() + res.stderr(), "sin_rama", "la orden dice el motivo");
        assertContains(res.stdout() + res.stderr(), "HEAD suelto", "la orden dice la frase de sin rama");
        assertNotContains(res.stdout() + res.stderr(), "haz push primero", "la orden no manda a hacer push");
        assertTrue(!Files.exists(ghLog) || !Files.readString(ghLog, StandardCharsets.UTF_8).contains("pr|create"),
                "con HEAD suelto no se llama a gh pr create");
    }

    /**
     * R6-5: una rama que se llama como una etiqueta (v1 y la etiqueta v1) se lee como «v1» y no como «heads/v1»
     * (lo que dan git rev-parse --abbrev-ref y git symbolic-ref --short cuando el nombre es ambiguo): el push sale a su
     * rama, la PR se crea sobre ella y el prepush la nombra bien.
     */
    private static void testRamaQueSeLlamaComoUnaEtiqueta(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");
        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", "v1");
        commitFile(repo, "a.txt", "a");
        git(repo, "tag", "v1");
        assertEquals("heads/v1", gitOut(repo, "rev-parse", "--abbrev-ref", "HEAD").trim(),
                "de partida, git lee la rama como heads/v1: es el caso que hay que cubrir");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        assertEquals("v1", new GitClient().currentBranch(repo), "la rama se lee como v1");

        Path spec = dir.resolve("gh.spec");
        Path ghLog = dir.resolve("gh.log");
        Files.writeString(spec,
                "pr.view.exit=1\npr.view.stderr=no pull requests found\n"
                        + "pr.create.exit=0\npr.create.stdout=https://example.invalid/pr/78\n",
                StandardCharsets.UTF_8);
        setupHomeWithFakeGh(home, testClasses, spec, ghLog);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut prepush = runIde(ideClasses, home, Map.of(), "prepush", "demo");
        assertContains(prepush.stdout(), "rama 'v1' limpia", "el prepush nombra la rama v1: " + prepush.stdout());
        assertNotContains(prepush.stdout(), "heads/v1", "el prepush no dice heads/v1");

        CliOut push = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash);
        assertEquals(0, push.exitCode(), "el push de la rama v1 sale con 0: " + push.stdout() + push.stderr());
        assertEquals(hash, gitOut(bare, "rev-parse", "refs/heads/v1").trim(), "el remoto recibe la rama v1");
        assertNotContains(gitOut(bare, "show-ref"), "refs/heads/heads/v1", "no se crea la rama heads/v1 en el remoto");

        CliOut pr = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", hash);
        assertEquals(0, pr.exitCode(), "la PR de la rama v1 se crea: " + pr.stdout() + pr.stderr());
        assertContains(Files.readString(ghLog, StandardCharsets.UTF_8), "pr|create|--draft|", "llama a gh pr create --draft");
    }

    /** Un git que apunta a un centinela cada vez que se le llama con push; todo lo demas lo hace el git de verdad. */
    private static Map<String, String> envConGitQueAvisaDelPush(Path dir, Path sentinel) throws Exception {
        Path bin = dir.resolve("fake-bin");
        Files.createDirectories(bin);
        Path fakeGit = bin.resolve("git");
        Files.writeString(fakeGit,
                "#!/usr/bin/env sh\n"
                        + "if [ \"$1\" = \"push\" ]; then echo called > \"" + sentinel.toAbsolutePath() + "\"; fi\n"
                        + "exec \"" + resolveRealGit() + "\" \"$@\"\n",
                StandardCharsets.UTF_8);
        setExecutable(fakeGit);
        return Map.of("PATH", bin.toAbsolutePath() + ":" + System.getenv("PATH"));
    }

    /**
     * R5-5: Main y DEVELOP (otra capitalizacion que main y develop), una rama de ramas.protegidas escrita con otra
     * capitalizacion y la rama.base sin cabeza en el remoto (git remote set-head origin -d) son protegidas: el push y el
     * prepush lo dicen igual, git no recibe ningun push y el remoto no se mueve. La rama.base (y las ramas.protegidas) se
     * pueden escribir de cuatro formas, con cualquier capitalizacion, y las cuatro protegen la misma rama:
     * integ, refs/heads/integ, origin/integ y refs/remotes/origin/integ.
     */
    private static void testRamaProtegidaSinDistinguirMayusculasNiOrigen(Path dir, Path ideClasses) throws Exception {
        record Caso(String id, String rama, String config, boolean sinCabeza) {}
        for (Caso caso : List.of(
                new Caso("Main", "Main", "", false),
                new Caso("DEVELOP", "DEVELOP", "", false),
                new Caso("release", "release", "ramas.protegidas=Release\n", false),
                new Caso("integracion", "integracion", "rama.base=integracion\n", true),
                new Caso("base-refs-heads", "integ", "rama.base=refs/heads/integ\n", true),
                new Caso("base-origin", "integ", "rama.base=origin/integ\n", true),
                new Caso("base-refs-remotes", "integ", "rama.base=refs/remotes/origin/integ\n", true),
                new Caso("base-mayusculas", "integ", "rama.base=REFS/Heads/INTEG\n", true),
                new Caso("protegidas-refs-heads", "rel", "ramas.protegidas=refs/heads/rel\n", false),
                new Caso("protegidas-origin", "rel", "ramas.protegidas=Origin/Rel\n", false))) {
            Path d = dir.resolve(caso.id());
            Path home = d.resolve("home");
            Path bare = d.resolve("bare.git");
            Files.createDirectories(bare);
            git(bare, "init", "--bare", "-b", "main");
            Path repo = initRepo(d.resolve("repo"), "main");
            if (!caso.config().isEmpty()) {
                writePrProperties(repo, caso.config());
                git(repo, "add", ".idefalso/pr.properties");
                git(repo, "commit", "-m", "config");
            }
            git(repo, "remote", "add", "origin", bare.toString());
            git(repo, "push", "-u", "origin", "main");
            git(repo, "remote", "set-head", "origin", "main");
            git(repo, "checkout", "-b", caso.rama());
            git(repo, "push", "-u", "origin", caso.rama());
            if (caso.sinCabeza()) {
                git(repo, "remote", "set-head", "origin", "-d");
            }
            commitFile(repo, "cambio.txt", "cambio en " + caso.rama());
            String hash = gitOut(repo, "rev-parse", "HEAD").trim();
            String remotoAntes = gitOut(bare, "show-ref");
            registerRepo(ideClasses, home, "demo", repo);
            Path sentinel = d.resolve("git-push-called.txt");
            Map<String, String> env = envConGitQueAvisaDelPush(d, sentinel);

            String quien = "rama " + caso.rama() + " con " + caso.config().strip();
            CliOut push = runIde(ideClasses, home, env, "push", "demo", "--visto", hash);
            assertEquals(1, push.exitCode(), quien + ": el push sale con 1: " + push.stdout() + push.stderr());
            assertContains(push.stdout() + push.stderr(), "protegida", quien + ": el push dice protegida");
            assertTrue(!Files.exists(sentinel), quien + ": git no recibe ningun push");
            assertEquals(remotoAntes, gitOut(bare, "show-ref"), quien + ": el remoto no se mueve");

            CliOut prepush = runIde(ideClasses, home, env, "prepush", "demo");
            assertContains(prepush.stdout() + prepush.stderr(), "rama protegida: " + caso.rama(), quien + ": el prepush dice lo mismo");
        }
    }

    /** R5-6: con el HEAD suelto (git checkout --detach) no hay rama que subir: se niega antes de llamar a git, y la ventana lo lee. */
    private static void testPushConHeadSueltoSeNiegaAntesDeGit(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");
        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", "feat/suelta");
        commitFile(repo, "a.txt", "a");
        registerRepo(ideClasses, home, "demo", repo);
        RepoConfig rc = new RepoConfig("demo", repo, "", "java", "", "");
        PrDeliveryService svc = new PrDeliveryService(AppConfig.load(home));

        Map<String, Object> conRama = SimpleJson.parseObject(PrDeliveryJson.previewToJson(svc.preview(rc)));
        assertEquals(false, conRama.get("ramaSuelta"), "con rama, el envio no dice HEAD suelto");
        assertEquals("", SimpleJson.str(conRama, "ramaSueltaMotivo"), "con rama no hay motivo");

        git(repo, "checkout", "--detach");
        commitFile(repo, "b.txt", "b");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        String remotoAntes = gitOut(bare, "show-ref");
        Path sentinel = dir.resolve("git-push-called.txt");
        CliOut push = runIde(ideClasses, home, envConGitQueAvisaDelPush(dir, sentinel), "push", "demo", "--visto", hash);
        assertEquals(1, push.exitCode(), "el push con HEAD suelto sale con 1: " + push.stdout() + push.stderr());
        assertContains(push.stdout() + push.stderr(), "HEAD suelto", "el push dice por que");
        assertTrue(!Files.exists(sentinel), "con HEAD suelto git no recibe ningun push");
        assertEquals(remotoAntes, gitOut(bare, "show-ref"), "con HEAD suelto el remoto no se mueve");

        PrDeliveryService.ActionResult res = svc.push(rc, hash, "", true);
        assertEquals("sin_rama", res.motivo(), "el motivo del push con HEAD suelto");
        Map<String, Object> suelta = SimpleJson.parseObject(PrDeliveryJson.previewToJson(svc.preview(rc)));
        assertEquals(true, suelta.get("ramaSuelta"), "el envio dice que el HEAD esta suelto");
        assertEquals(res.salida(), SimpleJson.str(suelta, "ramaSueltaMotivo"), "el envio da la misma frase que el push");
    }

    private static void testCommitSelectivoYVacio(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/c");
        Files.writeString(repo.resolve("a.txt"), "cambio A\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("b.txt"), "cambio B\n", StandardCharsets.UTF_8);
        registerRepo(ideClasses, home, "demo", repo);

        // Lista vacia -> motivo=vacia, exit 1 o 2
        CliOut emptyRes = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "vacio");
        assertTrue(emptyRes.exitCode() != 0, "commit sin ficheros debe fallar");

        // Commit solo de a.txt
        CliOut res = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "solo a", "a.txt");
        assertEquals(0, res.exitCode(), "commit selectivo debe salir con 0: " + res.stderr() + res.stdout());
        String status = gitOut(repo, "status", "--porcelain");
        assertNotContains(status, "a.txt", "a.txt ya debe estar commiteado");
        assertContains(status, "b.txt", "b.txt debe seguir sin commitear");
    }

    private static void testPushBareYHashCambiado(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");

        git(repo, "checkout", "-b", "feat/push");
        Files.writeString(repo.resolve("f1.txt"), "uno\n", StandardCharsets.UTF_8);
        git(repo, "add", "f1.txt");
        git(repo, "commit", "-m", "feat 1");
        String hashVisto = gitOut(repo, "rev-parse", "HEAD").trim();

        registerRepo(ideClasses, home, "demo", repo);

        // Commit nuevo tras ver el hash -> motivo=hash, no envia
        Files.writeString(repo.resolve("f2.txt"), "dos\n", StandardCharsets.UTF_8);
        git(repo, "add", "f2.txt");
        git(repo, "commit", "-m", "feat 2");
        CliOut stale = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hashVisto);
        assertEquals(1, stale.exitCode(), "hash cambiado debe salir con 1");
        assertContains(stale.stdout() + stale.stderr(), "hash", "motivo hash");
        String remoteRefs = gitOut(bare, "show-ref");
        assertNotContains(remoteRefs, "feat/push", "no debe haber subido la rama con hash viejo");

        // Ahora con el hash actual -> exit 0 y bare en ese hash
        String hashActual = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut ok = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hashActual);
        assertEquals(0, ok.exitCode(), "push con hash vigente debe salir con 0: " + ok.stdout() + ok.stderr());
        String remoteHash = gitOut(bare, "rev-parse", "refs/heads/feat/push").trim();
        assertEquals(hashActual, remoteHash, "el remoto debe quedar en el hash enseñado");
    }

    private static void testRamaProtegidaSinLlamarGit(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "master");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        // Ponemos un git falso en PATH que crea un centinela si se le llama con 'push'
        Path bin = dir.resolve("fake-bin");
        Files.createDirectories(bin);
        Path sentinel = dir.resolve("git-push-called.txt");
        Path fakeGit = bin.resolve("git");
        String realGit = resolveRealGit();
        Files.writeString(fakeGit,
                "#!/usr/bin/env sh\n"
                        + "if [ \"$1\" = \"push\" ]; then echo called > \"" + sentinel.toAbsolutePath() + "\"; fi\n"
                        + "exec \"" + realGit + "\" \"$@\"\n",
                StandardCharsets.UTF_8);
        setExecutable(fakeGit);

        String pathWithFake = bin.toAbsolutePath() + ":" + System.getenv("PATH");
        CliOut res = runIde(ideClasses, home, Map.of("PATH", pathWithFake),
                "push", "demo", "--visto", hash);
        assertEquals(1, res.exitCode(), "rama protegida debe salir con 1");
        assertContains(res.stdout() + res.stderr(), "protegida", "motivo protegida");
        assertTrue(!Files.exists(sentinel), "rama protegida debe rechazarse antes de llamar a git push");
    }

    private static void testPushConPr1MalYConfirmar(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");

        git(repo, "checkout", "-b", "feat/warn");
        writePrProperties(repo, "ramas.protegidas=main,master\nmarcadores.prohibidos=FIXME_DEPLOY\nmarcadores.carpetas=ci\n");
        Files.createDirectories(repo.resolve("ci"));
        Files.writeString(repo.resolve("ci/deploy.yml"), "token: FIXME_DEPLOY\n", StandardCharsets.UTF_8);
        git(repo, "add", ".idefalso/pr.properties", "ci/deploy.yml");
        git(repo, "commit", "-m", "con marcador prohibido");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        CliOut needConfirm = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash);
        assertEquals(1, needConfirm.exitCode(), "con PR1 mal y sin --confirmar-mal debe salir con 1");
        assertContains(needConfirm.stdout() + needConfirm.stderr(), "confirmar", "motivo confirmar");
        assertContains(needConfirm.stdout() + needConfirm.stderr(), "marcadores", "debe nombrar lo que esta mal");

        CliOut confirmed = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash, "--confirmar-mal");
        assertEquals(0, confirmed.exitCode(), "con --confirmar-mal debe subir: " + confirmed.stdout() + confirmed.stderr());
        assertEquals(hash, gitOut(bare, "rev-parse", "refs/heads/feat/warn").trim(), "push confirmado debe actualizar bare");
    }

    private static void testSinPushForzado(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/noforce");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        for (String flag : List.of("--force", "-f", "--force-with-lease")) {
            CliOut res = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash, flag);
            assertEquals(2, res.exitCode(), "flag prohibido " + flag + " debe salir con 2");
        }
    }

    private static void testDosRemotosSinParametro(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare1 = dir.resolve("bare1.git");
        Path bare2 = dir.resolve("bare2.git");
        Files.createDirectories(bare1);
        Files.createDirectories(bare2);
        git(bare1, "init", "--bare", "-b", "main");
        git(bare2, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "feat/rem");
        git(repo, "remote", "add", "origin", bare1.toString());
        git(repo, "remote", "add", "upstream", bare2.toString());
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        CliOut ambig = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash);
        assertEquals(1, ambig.exitCode(), "dos remotos sin --remoto debe salir con 1");
        assertContains(ambig.stdout() + ambig.stderr(), "remoto", "motivo remoto");
        assertContains(ambig.stdout() + ambig.stderr(), "origin", "debe listar origin");
        assertContains(ambig.stdout() + ambig.stderr(), "upstream", "debe listar upstream");

        CliOut ok = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash, "--remoto", "upstream");
        assertEquals(0, ok.exitCode(), "con --remoto upstream debe subir: " + ok.stdout() + ok.stderr());
        assertEquals(hash, gitOut(bare2, "rev-parse", "refs/heads/feat/rem").trim(), "upstream actualizado");
    }

    private static void testCredencialesGit(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/cred");
        git(repo, "remote", "add", "origin", "https://example.invalid/repo.git");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        Path bin = dir.resolve("fake-git-cred");
        Files.createDirectories(bin);
        Path fakeGit = bin.resolve("git");
        String realGit = resolveRealGit();
        Files.writeString(fakeGit,
                "#!/usr/bin/env sh\n"
                        + "if [ \"$1\" = \"push\" ]; then echo \"fatal: could not read Username for 'https://example.invalid': terminal prompts disabled\" >&2; exit 128; fi\n"
                        + "exec \"" + realGit + "\" \"$@\"\n",
                StandardCharsets.UTF_8);
        setExecutable(fakeGit);

        String pathWithFake = bin.toAbsolutePath() + ":" + System.getenv("PATH");
        CliOut res = runIde(ideClasses, home, Map.of("PATH", pathWithFake),
                "push", "demo", "--visto", hash);
        assertEquals(1, res.exitCode(), "error de credenciales debe salir con 1");
        assertContains(res.stdout() + res.stderr(), "credenciales", "motivo credenciales");
        assertContains(res.stdout() + res.stderr(), "haz el push una vez en tu terminal", "mensaje claro de credenciales");
    }

    private static void testPrCrearUnaSolaVez(Path dir, Path ideClasses, Path testClasses) throws Exception {
        // 1. Sin PR previa -> llama a gh pr create --draft
        {
            Path home = dir.resolve("create-home");
            Path bare = dir.resolve("create-bare.git");
            Files.createDirectories(bare);
            git(bare, "init", "--bare", "-b", "main");

            Path repo = initRepo(dir.resolve("create-repo"), "main");
            git(repo, "remote", "add", "origin", bare.toString());
            git(repo, "push", "-u", "origin", "main");

            git(repo, "checkout", "-b", "feat/pr");
            writePrProperties(repo, "rama.base=main\ntitulo.marca=[sec]\n");
            git(repo, "add", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "feat: cambio");
            git(repo, "push", "-u", "origin", "feat/pr");
            String hash = gitOut(repo, "rev-parse", "HEAD").trim();

            Path spec = dir.resolve("create.spec");
            Path ghLog = dir.resolve("create-gh.log");
            Files.writeString(spec,
                    "pr.view.exit=1\n"
                            + "pr.view.stderr=no pull requests found\n"
                            + "pr.create.exit=0\n"
                            + "pr.create.stdout=https://example.invalid/pr/50\n",
                    StandardCharsets.UTF_8);
            setupHomeWithFakeGh(home, testClasses, spec, ghLog);
            registerRepo(ideClasses, home, "demo", repo);

            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", hash);
            assertEquals(0, res.exitCode(), "pr crear debe salir con 0: " + res.stdout() + res.stderr());
            String log = Files.readString(ghLog, StandardCharsets.UTF_8);
            assertContains(log, "pr|create|--draft|", "debe llamar gh pr create --draft");
            assertContains(log, "--base|main", "debe pasar --base main");
        }

        // 2. Ya existe PR -> motivo=pr_existe y NO llama a gh pr create
        {
            Path home = dir.resolve("exists-home");
            Path bare = dir.resolve("exists-bare.git");
            Files.createDirectories(bare);
            git(bare, "init", "--bare", "-b", "main");

            Path repo = initRepo(dir.resolve("exists-repo"), "feat/exists");
            git(repo, "remote", "add", "origin", bare.toString());
            git(repo, "push", "-u", "origin", "feat/exists");
            String hash = gitOut(repo, "rev-parse", "HEAD").trim();
            Path spec = dir.resolve("exists.spec");
            Path ghLog = dir.resolve("exists-gh.log");
            Files.writeString(spec,
                    "pr.view.exit=0\n"
                            + "pr.view.stdout={\"number\":51,\"title\":\"ya existe\",\"url\":\"https://example.invalid/pr/51\",\"isDraft\":true,\"baseRefName\":\"main\",\"state\":\"OPEN\"}\n",
                    StandardCharsets.UTF_8);
            setupHomeWithFakeGh(home, testClasses, spec, ghLog);
            registerRepo(ideClasses, home, "demo", repo);

            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", hash);
            assertEquals(1, res.exitCode(), "con PR ya abierta debe salir con 1");
            assertContains(res.stdout() + res.stderr(), "pr_existe", "motivo pr_existe");
            String log = Files.readString(ghLog, StandardCharsets.UTF_8);
            assertNotContains(log, "pr|create", "con PR abierta no debe llamar a gh pr create");
        }
    }

    private static void testAgenteEnvBloqueadoSinLlamarGit(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/ag");
        Files.writeString(repo.resolve("x.txt"), "x\n", StandardCharsets.UTF_8);
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        Path bin = dir.resolve("fake-git-agent");
        Files.createDirectories(bin);
        Path sentinel = dir.resolve("git-was-called.txt");
        Path fakeGit = bin.resolve("git");
        String realGit = resolveRealGit();
        Files.writeString(fakeGit,
                "#!/usr/bin/env sh\n"
                        + "echo \"$@\" >> \"" + sentinel.toAbsolutePath() + "\"\n"
                        + "exec \"" + realGit + "\" \"$@\"\n",
                StandardCharsets.UTF_8);
        setExecutable(fakeGit);

        Map<String, String> env = Map.of(
                "IDEFALSO_AGENTE", "1",
                "PATH", bin.toAbsolutePath() + ":" + System.getenv("PATH"));

        CliOut pushRes = runIde(ideClasses, home, env, "push", "demo", "--visto", hash);
        assertEquals(1, pushRes.exitCode(), "ide push con IDEFALSO_AGENTE=1 debe salir con 1");
        assertContains(pushRes.stdout() + pushRes.stderr(), "agente", "motivo agente en push");
        assertTrue(!Files.exists(sentinel), "con IDEFALSO_AGENTE=1 ide push no debe llamar a git");

        CliOut commitRes = runIde(ideClasses, home, env, "commit", "demo", "-m", "no", "x.txt");
        assertEquals(1, commitRes.exitCode(), "ide commit con IDEFALSO_AGENTE=1 debe salir con 1");
        assertContains(commitRes.stdout() + commitRes.stderr(), "agente", "motivo agente en commit");

        CliOut prRes = runIde(ideClasses, home, env, "pr", "crear", "demo", "--visto", hash);
        assertEquals(1, prRes.exitCode(), "ide pr crear con IDEFALSO_AGENTE=1 debe salir con 1");
        assertContains(prRes.stdout() + prRes.stderr(), "agente", "motivo agente en pr crear");
    }

    /** Repo con la rama {@code branch} subida a un bare: lista para {@code pr crear}. */
    private static String pushedBranch(Path dir, String name, String branch, Path[] repoOut) throws Exception {
        Path bare = dir.resolve(name + "-bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");
        Path repo = initRepo(dir.resolve(name + "-repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", branch);
        git(repo, "push", "-u", "origin", branch);
        repoOut[0] = repo;
        return gitOut(repo, "rev-parse", "HEAD").trim();
    }

    /** TP11: solo una PR en estado OPEN bloquea; con una cerrada o fusionada se crea la nueva y se dice. */
    private static void testPrCrearConPrCerradaOFusionada(Path dir, Path ideClasses, Path testClasses) throws Exception {
        for (String[] caso : new String[][] {{"CLOSED", "cerrada"}, {"MERGED", "fusionada"}}) {
            String estado = caso[0];
            Path[] repo = new Path[1];
            String hash = pushedBranch(dir, estado, "feat/" + estado.toLowerCase(), repo);
            Path home = dir.resolve(estado + "-home");
            Path spec = dir.resolve(estado + ".spec");
            Path ghLog = dir.resolve(estado + "-gh.log");
            Files.writeString(spec,
                    "pr.view.exit=0\n"
                            + "pr.view.stdout={\"number\":52,\"title\":\"vieja\",\"url\":\"https://example.invalid/pr/52\",\"isDraft\":false,\"baseRefName\":\"main\",\"state\":\"" + estado + "\"}\n"
                            + "pr.create.exit=0\n"
                            + "pr.create.stdout=https://example.invalid/pr/53\n",
                    StandardCharsets.UTF_8);
            setupHomeWithFakeGh(home, testClasses, spec, ghLog);
            registerRepo(ideClasses, home, "demo", repo[0]);

            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", hash);
            assertEquals(0, res.exitCode(), "con la PR " + estado + " se crea la nueva: " + res.stdout() + res.stderr());
            assertContains(Files.readString(ghLog, StandardCharsets.UTF_8), "pr|create|--draft|", estado + ": llama a gh pr create");
            assertContains(res.stdout(), "La PR anterior (#52) estaba " + caso[1], estado + ": lo dice");
            assertContains(res.stdout(), "https://example.invalid/pr/53", estado + ": enseña la PR nueva");
        }
    }

    /** TP6: si gh falla (502, salida que no es JSON), pr crear da fallo_gh con el error legible y no crea nada. */
    private static void testPrCrearConGhQueFalla(Path dir, Path ideClasses, Path testClasses) throws Exception {
        String[][] casos = {
                {"502", "pr.view.exit=1\npr.view.stderr=HTTP 502: Bad Gateway (https://api.github.com/graphql)\n"},
                {"no-json", "pr.view.exit=0\npr.view.stdout=<html>502 Bad Gateway</html>\n"},
        };
        for (String[] caso : casos) {
            Path[] repo = new Path[1];
            String hash = pushedBranch(dir, caso[0], "feat/" + caso[0], repo);
            Path home = dir.resolve(caso[0] + "-home");
            Path spec = dir.resolve(caso[0] + ".spec");
            Path ghLog = dir.resolve(caso[0] + "-gh.log");
            Files.writeString(spec, caso[1] + "pr.create.exit=0\npr.create.stdout=https://example.invalid/pr/90\n",
                    StandardCharsets.UTF_8);
            setupHomeWithFakeGh(home, testClasses, spec, ghLog);
            registerRepo(ideClasses, home, "demo", repo[0]);

            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", hash);
            assertEquals(1, res.exitCode(), caso[0] + ": pr crear con gh caido sale con 1");
            assertContains(res.stdout() + res.stderr(), "fallo_gh", caso[0] + ": motivo fallo_gh");
            assertContains(res.stdout() + res.stderr(), "gh ha fallado:", caso[0] + ": error legible");
            assertNotContains(res.stdout() + res.stderr(), "Error interno", caso[0] + ": sin Error interno");
            assertNotContains(Files.readString(ghLog, StandardCharsets.UTF_8), "pr|create", caso[0] + ": no crea nada");
        }
    }

    /** TP12: cualquier valor no vacio de IDEFALSO_AGENTE cuenta como agente; vacio, no. */
    private static void testAgenteConCualquierValorNoVacio(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/ag");
        registerRepo(ideClasses, home, "demo", repo);
        for (String valor : List.of("true", "0", "yes")) {
            Files.writeString(repo.resolve("x.txt"), "x\n", StandardCharsets.UTF_8);
            CliOut res = runIde(ideClasses, home, Map.of("IDEFALSO_AGENTE", valor), "commit", "demo", "-m", "no", "x.txt");
            assertEquals(1, res.exitCode(), "IDEFALSO_AGENTE=" + valor + " cuenta como agente: " + res.stdout() + res.stderr());
            assertContains(res.stdout() + res.stderr(), "agente", "IDEFALSO_AGENTE=" + valor + ": motivo agente");
        }
        CliOut vacio = runIde(ideClasses, home, Map.of("IDEFALSO_AGENTE", ""), "commit", "demo", "-m", "si", "x.txt");
        assertEquals(0, vacio.exitCode(), "IDEFALSO_AGENTE vacio no es agente: " + vacio.stdout() + vacio.stderr());
    }

    private static void testAgentProfileBloqueaOrdenesYFijaEnv() {
        AgentProfile copilot = AgentProfile.named("copilot");
        List<String> cmd = new AgentInvocation("demo", "ask", "hola", Path.of("."), "", copilot,
                "gpt-5", "", "", true, 60, 0).buildCommandLine();
        assertTrue(cmd.contains("--deny-tool=shell(git push)"), "debe denegar shell(git push)");
        assertTrue(cmd.contains("--deny-tool=shell(ide commit)"), "debe denegar shell(ide commit)");
        assertTrue(cmd.contains("--deny-tool=shell(ide push)"), "debe denegar shell(ide push)");
        assertTrue(cmd.contains("--deny-tool=shell(ide pr)"), "debe denegar shell(ide pr)");

        Map<String, String> env = new HashMap<>();
        AgentProfile.sanitizeEnvironment(env);
        assertEquals("1", env.get("IDEFALSO_AGENTE"), "sanitizeEnvironment debe fijar IDEFALSO_AGENTE=1");
    }

    private static void testRemotoInvalidoYFlagForceEnRemoto(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "feat/rem-check");
        git(repo, "remote", "add", "origin", bare.toString());
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        Path bin = dir.resolve("fake-bin");
        Files.createDirectories(bin);
        Path sentinel = dir.resolve("git-push-called.txt");
        Path fakeGit = bin.resolve("git");
        String realGit = resolveRealGit();
        Files.writeString(fakeGit,
                "#!/usr/bin/env sh\n"
                        + "if [ \"$1\" = \"push\" ]; then echo called > \"" + sentinel.toAbsolutePath() + "\"; fi\n"
                        + "exec \"" + realGit + "\" \"$@\"\n",
                StandardCharsets.UTF_8);
        setExecutable(fakeGit);
        String pathWithFake = bin.toAbsolutePath() + ":" + System.getenv("PATH");

        CliOut forceRemote = runIde(ideClasses, home, Map.of("PATH", pathWithFake),
                "push", "demo", "--visto", hash, "--remoto", "--force", "--confirmar-mal");
        assertEquals(1, forceRemote.exitCode(), "--remoto --force debe salir con 1");
        assertContains(forceRemote.stdout() + forceRemote.stderr(), "remoto", "motivo remoto para --remoto --force");
        assertTrue(!Files.exists(sentinel), "no debe llamar a git push con --remoto --force");

        CliOut unknownRemote = runIde(ideClasses, home, Map.of("PATH", pathWithFake),
                "push", "demo", "--visto", hash, "--remoto", "inventado");
        assertEquals(1, unknownRemote.exitCode(), "--remoto inventado debe salir con 1");
        assertContains(unknownRemote.stdout() + unknownRemote.stderr(), "remoto", "motivo remoto para inventado");
        assertTrue(!Files.exists(sentinel), "no debe llamar a git push con --remoto inventado");

        for (String[] pair : List.of(
                new String[]{"--force", "feat/rem-check"},
                new String[]{"origin", "--force"},
                new String[]{"", "feat/rem-check"},
                new String[]{"origin", ""})) {
            boolean threw = false;
            try {
                GitClient.pushBranch(repo, pair[0], pair[1]);
            } catch (IllegalArgumentException expected) {
                threw = true;
            }
            assertTrue(threw, "GitClient.pushBranch debe lanzar IllegalArgumentException para ("
                    + pair[0] + ", " + pair[1] + ")");
        }
    }

    private static void testCommitValidacionFicherosContraStatus(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/cval");
        Files.createDirectories(repo.resolve("src"));
        Files.writeString(repo.resolve("src/A.java"), "class A {}\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("borrado.txt"), "adios\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("limpio.txt"), "limpio\n", StandardCharsets.UTF_8);
        git(repo, "add", "src/A.java", "borrado.txt", "limpio.txt");
        git(repo, "commit", "-m", "base");

        Files.writeString(repo.resolve("no_seguir.txt"), "untracked\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("valido.txt"), "valido\n", StandardCharsets.UTF_8);
        Files.delete(repo.resolve("borrado.txt"));

        Path outside = dir.resolve("outside.txt");
        Files.writeString(outside, "secreto\n", StandardCharsets.UTF_8);
        try {
            Files.createSymbolicLink(repo.resolve("fuera_link.txt"), outside);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Si el sistema no permite symlinks, se omite la parte de symlink
        }

        registerRepo(ideClasses, home, "demo", repo);
        String headBefore = gitOut(repo, "rev-parse", "HEAD").trim();

        List<List<String>> invalidCases = new ArrayList<>(List.of(
                List.of("."),
                List.of("src"),
                List.of("src/"),
                List.of("*.txt"),
                List.of(":(glob)*"),
                List.of("../outside.txt"),
                List.of("/etc/hosts"),
                List.of("limpio.txt"),
                List.of("no_existe.txt"),
                List.of("valido.txt", ".")
        ));
        if (Files.isSymbolicLink(repo.resolve("fuera_link.txt"))) {
            invalidCases.add(List.of("fuera_link.txt"));
        }

        for (List<String> files : invalidCases) {
            List<String> args = new ArrayList<>();
            args.add("commit");
            args.add("demo");
            args.add("-m");
            args.add("no debe entrar");
            args.addAll(files);
            CliOut res = runIde(ideClasses, home, Map.of(), args.toArray(String[]::new));
            assertEquals(1, res.exitCode(), "commit invalido " + files + " debe salir con 1: " + res.stdout() + res.stderr());
            assertContains(res.stdout() + res.stderr(), "fichero", "motivo fichero para " + files);
            assertEquals(headBefore, gitOut(repo, "rev-parse", "HEAD").trim(),
                    "git log no debe cambiar para " + files);
            assertContains(gitOut(repo, "status", "--porcelain"), "no_seguir.txt",
                    "no_seguir.txt debe seguir sin seguimiento tras " + files);
        }

        // Caso positivo obligatorio: fichero borrado en git status ( D borrado.txt)
        CliOut delOk = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "borrar fichero", "borrado.txt");
        assertEquals(0, delOk.exitCode(), "commit de fichero borrado debe salir con 0: " + delOk.stdout() + delOk.stderr());
        String statusAfter = gitOut(repo, "status", "--porcelain");
        assertNotContains(statusAfter, "borrado.txt", "borrado.txt ya debe estar commiteado");
        assertContains(statusAfter, "no_seguir.txt", "no_seguir.txt debe seguir sin seguimiento");
    }

    private static void testPrCrearRechazaSinSubir(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");

        Path spec = dir.resolve("gh.spec");
        Path ghLog = dir.resolve("gh.log");
        Files.writeString(spec,
                "pr.view.exit=1\n"
                        + "pr.view.stderr=no pull requests found\n"
                        + "pr.create.exit=0\n"
                        + "pr.create.stdout=https://example.invalid/pr/99\n",
                StandardCharsets.UTF_8);
        setupHomeWithFakeGh(home, testClasses, spec, ghLog);
        registerRepo(ideClasses, home, "demo", repo);

        // 1. Rama nunca subida
        git(repo, "checkout", "-b", "feat/nunca-subida");
        Files.writeString(repo.resolve("a.txt"), "a\n", StandardCharsets.UTF_8);
        git(repo, "add", "a.txt");
        git(repo, "commit", "-m", "local 1");
        String h1 = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut r1 = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", h1);
        assertEquals(1, r1.exitCode(), "rama nunca subida debe salir con 1");
        assertContains(r1.stdout() + r1.stderr(), "sin_subir", "motivo sin_subir");
        assertContains(r1.stdout() + r1.stderr(), "haz push primero", "mensaje haz push primero");
        assertTrue(!Files.exists(ghLog) || !Files.readString(ghLog, StandardCharsets.UTF_8).contains("pr|create"),
                "no debe llamar a gh pr create si rama nunca subida");

        // 2. Rama con upstream origin/main en lugar de origin/feat/otro-up
        git(repo, "checkout", "-b", "feat/otro-up", "origin/main");
        git(repo, "branch", "--set-upstream-to=origin/main");
        String h2 = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut r2 = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", h2);
        assertEquals(1, r2.exitCode(), "rama con upstream origin/main debe salir con 1");
        assertContains(r2.stdout() + r2.stderr(), "sin_subir", "motivo sin_subir con upstream origin/main");
        assertContains(r2.stdout() + r2.stderr(), "haz push primero", "haz push primero con upstream origin/main");
        assertTrue(!Files.exists(ghLog) || !Files.readString(ghLog, StandardCharsets.UTF_8).contains("pr|create"),
                "no debe llamar a gh pr create con upstream origin/main");

        // 3. Rama subida pero con commit local pendiente de push
        git(repo, "checkout", "-b", "feat/con-pendiente", "origin/main");
        git(repo, "push", "-u", "origin", "feat/con-pendiente");
        Files.writeString(repo.resolve("b.txt"), "b\n", StandardCharsets.UTF_8);
        git(repo, "add", "b.txt");
        git(repo, "commit", "-m", "sin subir");
        String h3 = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut r3 = runIde(ideClasses, home, Map.of(), "pr", "crear", "demo", "--visto", h3);
        assertEquals(1, r3.exitCode(), "commit sin subir debe salir con 1");
        assertContains(r3.stdout() + r3.stderr(), "sin_subir", "motivo sin_subir con commit pendiente");
        assertContains(r3.stdout() + r3.stderr(), "haz push primero", "haz push primero con commit pendiente");
        assertTrue(!Files.exists(ghLog) || !Files.readString(ghLog, StandardCharsets.UTF_8).contains("pr|create"),
                "no debe llamar a gh pr create con commit sin subir");
    }

    private static void testPushDestinoConPushDefaultUpstream(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", "development");
        git(repo, "push", "-u", "origin", "development");
        git(repo, "checkout", "-b", "arreglo", "origin/development");
        git(repo, "config", "push.default", "upstream");
        Files.writeString(repo.resolve("fix.txt"), "arreglo\n", StandardCharsets.UTF_8);
        git(repo, "add", "fix.txt");
        git(repo, "commit", "-m", "arreglo");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        String developmentAntes = gitOut(bare, "rev-parse", "refs/heads/development").trim();
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash);
        assertEquals(0, res.exitCode(), "push de arreglo debe salir con 0: " + res.stdout() + res.stderr());
        assertEquals(developmentAntes, gitOut(bare, "rev-parse", "refs/heads/development").trim(),
                "con push.default=upstream, development del remoto no se mueve");
        assertEquals(hash, gitOut(bare, "rev-parse", "refs/heads/arreglo").trim(),
                "la rama sube con su nombre");
        assertEquals("origin/arreglo", gitOut(repo, "rev-parse", "--abbrev-ref", "arreglo@{u}").trim(),
                "tras el push la rama sigue a su propia copia remota");
    }

    private static void testPushRamaConMasNoFuerzaOtraRama(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", "x");
        Files.writeString(repo.resolve("x.txt"), "x remoto\n", StandardCharsets.UTF_8);
        git(repo, "add", "x.txt");
        git(repo, "commit", "-m", "x en el remoto");
        git(repo, "push", "-u", "origin", "x");
        String xRemoto = gitOut(bare, "rev-parse", "refs/heads/x").trim();

        // x reescrita en local: ya no desciende de la x del remoto
        git(repo, "reset", "--hard", "main");
        Files.writeString(repo.resolve("x.txt"), "x reescrita\n", StandardCharsets.UTF_8);
        git(repo, "add", "x.txt");
        git(repo, "commit", "-m", "x reescrita");

        git(repo, "checkout", "-b", "+x", "main");
        Files.writeString(repo.resolve("mas.txt"), "mas\n", StandardCharsets.UTF_8);
        git(repo, "add", "mas.txt");
        git(repo, "commit", "-m", "rama con mas");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash);
        assertEquals(xRemoto, gitOut(bare, "rev-parse", "refs/heads/x").trim(),
                "la x del remoto no se mueve con la rama +x: " + res.stdout() + res.stderr());
        assertNotContains(res.stdout() + res.stderr(), "forced update", "no debe haber forced update");
        assertEquals(0, res.exitCode(), "la rama +x sube como +x: " + res.stdout() + res.stderr());
        assertEquals(hash, gitOut(bare, "rev-parse", "refs/heads/+x").trim(), "la rama sube como +x");
    }

    private static void testPushConConfigRemotaForzadaNoFuerza(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", "feat/f");
        Files.writeString(repo.resolve("f.txt"), "f remoto\n", StandardCharsets.UTF_8);
        git(repo, "add", "f.txt");
        git(repo, "commit", "-m", "f en el remoto");
        git(repo, "push", "-u", "origin", "feat/f");
        String fRemoto = gitOut(bare, "rev-parse", "refs/heads/feat/f").trim();
        git(repo, "config", "remote.origin.push", "+refs/heads/*:refs/heads/*");

        // Una rama ajena reescrita en local y la actual reescrita: nada de eso debe forzarse
        git(repo, "checkout", "-b", "otra", "main");
        Files.writeString(repo.resolve("otra.txt"), "otra remota\n", StandardCharsets.UTF_8);
        git(repo, "add", "otra.txt");
        git(repo, "commit", "-m", "otra en el remoto");
        git(repo, "push", "origin", "refs/heads/otra:refs/heads/otra");
        String otraRemota = gitOut(bare, "rev-parse", "refs/heads/otra").trim();
        git(repo, "reset", "--hard", "main");
        Files.writeString(repo.resolve("otra.txt"), "otra reescrita\n", StandardCharsets.UTF_8);
        git(repo, "add", "otra.txt");
        git(repo, "commit", "-m", "otra reescrita");

        git(repo, "checkout", "feat/f");
        git(repo, "reset", "--hard", "main");
        Files.writeString(repo.resolve("f.txt"), "f reescrita\n", StandardCharsets.UTF_8);
        git(repo, "add", "f.txt");
        git(repo, "commit", "-m", "f reescrita");
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash);
        assertEquals(1, res.exitCode(), "una rama reescrita no se sube sin forzar: " + res.stdout() + res.stderr());
        assertContains(res.stdout() + res.stderr(), "fallo_git", "motivo fallo_git");
        assertEquals(fRemoto, gitOut(bare, "rev-parse", "refs/heads/feat/f").trim(),
                "la rama reescrita no se fuerza con remote.origin.push=+...");
        assertEquals(otraRemota, gitOut(bare, "rev-parse", "refs/heads/otra").trim(),
                "otra rama reescrita en local no se mueve en el remoto");
    }

    private static void testEnvioMuestraLosQueSalen(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        git(bare, "init", "--bare", "-b", "main");

        Path repo = initRepo(dir.resolve("repo"), "main");
        writePrProperties(repo, "rama.base=main\n");
        git(repo, "add", ".idefalso/pr.properties");
        git(repo, "commit", "-m", "config");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "checkout", "-b", "development");
        git(repo, "push", "-u", "origin", "development");
        git(repo, "checkout", "-b", "arreglo", "origin/development");
        for (String n : List.of("uno", "dos", "tres")) {
            commitFile(repo, n + ".txt", n);
        }
        registerRepo(ideClasses, home, "demo", repo);
        RepoConfig rc = new RepoConfig("demo", repo, "", "java", "", "");
        PrDeliveryService svc = new PrDeliveryService(AppConfig.load(home));

        // La rama no esta en el remoto: salen los que no estan en la base (no los de development, que sigue como upstream)
        Map<String, Object> antes = SimpleJson.parseObject(PrDeliveryJson.previewToJson(svc.preview(rc)));
        assertEquals(3, SimpleJson.strList(antes, "commits").size(), "rama sin subir: salen 3 commits frente a la base");
        assertEquals("base", SimpleJson.str(antes, "commitsModo"), "rama sin subir: se compara con la base");
        assertEquals("origin/main", SimpleJson.str(antes, "commitsFrente"), "rama sin subir: frente a origin/main");

        // Tras el primer push no salen los ya subidos
        String hash = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut push = runIde(ideClasses, home, Map.of(), "push", "demo", "--visto", hash);
        assertEquals(0, push.exitCode(), "push inicial: " + push.stdout() + push.stderr());
        Map<String, Object> subida = SimpleJson.parseObject(PrDeliveryJson.previewToJson(svc.preview(rc)));
        assertEquals(0, SimpleJson.strList(subida, "commits").size(), "tras el push no sale ningun commit");
        assertEquals("remoto", SimpleJson.str(subida, "commitsModo"), "tras el push se compara con la rama del remoto");
        assertEquals("origin/arreglo", SimpleJson.str(subida, "commitsFrente"), "frente a la rama del remoto");

        commitFile(repo, "cuatro.txt", "cuatro");
        Map<String, Object> nuevo = SimpleJson.parseObject(PrDeliveryJson.previewToJson(svc.preview(rc)));
        List<String> salen = SimpleJson.strList(nuevo, "commits");
        assertEquals(1, salen.size(), "solo sale el commit nuevo");
        assertContains(salen.get(0), "cuatro", "el commit que sale es el nuevo");
        assertEquals("remoto", SimpleJson.str(nuevo, "commitsModo"), "con la rama en el remoto se compara con ella");

        // Sin base ni rama en el remoto: lo dice y no los llama «los que salen»
        Path sinRef = initRepo(dir.resolve("sin-ref"), "feat/sola");
        commitFile(sinRef, "a.txt", "a");
        registerRepo(ideClasses, dir.resolve("home-sin-ref"), "demo", sinRef);
        RepoConfig rcSin = new RepoConfig("demo", sinRef, "", "java", "", "");
        Map<String, Object> sin = SimpleJson.parseObject(PrDeliveryJson.previewToJson(
                new PrDeliveryService(AppConfig.load(dir.resolve("home-sin-ref"))).preview(rcSin)));
        assertEquals("sin_referencia", SimpleJson.str(sin, "commitsModo"), "sin base ni rama remota se dice");
        assertEquals("", SimpleJson.str(sin, "commitsFrente"), "sin referencia no hay frente");
    }

    /** E2: un borrado que ya esta en el indice (git rm, o la mitad vieja de un git mv) se commitea. */
    private static void testCommitBorradoYaEnIndice(Path dir, Path ideClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/rm");
        Files.createDirectories(repo.resolve("src"));
        for (String f : List.of("src/C.java", "src/D.java", "viejo.txt", "otro.txt")) {
            Files.writeString(repo.resolve(f), "class " + f.length() + " {}\n", StandardCharsets.UTF_8);
        }
        git(repo, "add", "src/C.java", "src/D.java", "viejo.txt", "otro.txt");
        git(repo, "commit", "-m", "base");
        registerRepo(ideClasses, home, "demo", repo);

        // git rm: el fichero sale como "D " y ya no esta ni en disco ni en el indice
        git(repo, "rm", "src/C.java");
        Files.writeString(repo.resolve("otro.txt"), "cambio ajeno en el indice\n", StandardCharsets.UTF_8);
        git(repo, "add", "otro.txt");
        String headAntes = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut rm = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "borrar C", "src/C.java");
        assertEquals(0, rm.exitCode(), "commit de un git rm debe salir con 0: " + rm.stdout() + rm.stderr());
        assertTrue(!rm.stdout().contains("fallo_git") && !rm.stderr().contains("no concord"),
                "sin fallo_git: " + rm.stdout() + rm.stderr());
        assertEquals("D\tsrc/C.java", gitOut(repo, "diff-tree", "--no-commit-id", "--name-status", "-r", "HEAD").trim(),
                "solo el borrado de C entra en el commit");
        assertTrue(!headAntes.equals(gitOut(repo, "rev-parse", "HEAD").trim()), "HEAD debe moverse");
        assertContains(gitOut(repo, "status", "--porcelain"), "M  otro.txt",
                "lo que otro dejo en el indice sigue en el indice");

        // git mv: la mitad vieja (viejo.txt) sola, y despues la nueva
        git(repo, "mv", "viejo.txt", "nuevo.txt");
        String headMv = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut vieja = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "mitad vieja", "viejo.txt");
        assertEquals(0, vieja.exitCode(), "commit de la mitad vieja de un git mv: " + vieja.stdout() + vieja.stderr());
        assertEquals("D\tviejo.txt", gitOut(repo, "diff-tree", "--no-commit-id", "--name-status", "-r", "HEAD").trim(),
                "solo el borrado de viejo.txt entra en el commit");
        assertTrue(!headMv.equals(gitOut(repo, "rev-parse", "HEAD").trim()), "HEAD debe moverse tras la mitad vieja");
        CliOut nueva = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "mitad nueva", "nuevo.txt");
        assertEquals(0, nueva.exitCode(), "commit de la mitad nueva: " + nueva.stdout() + nueva.stderr());
        assertEquals("A\tnuevo.txt", gitOut(repo, "diff-tree", "--no-commit-id", "--name-status", "-r", "HEAD").trim(),
                "solo nuevo.txt entra en el segundo commit");

        // un git mv commiteado de una vez con sus dos mitades
        git(repo, "mv", "src/D.java", "src/E.java");
        CliOut ambas = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "renombrar D", "src/D.java", "src/E.java");
        assertEquals(0, ambas.exitCode(), "commit de las dos mitades: " + ambas.stdout() + ambas.stderr());
        String cambios = gitOut(repo, "diff-tree", "--no-commit-id", "--name-status", "-r", "HEAD");
        assertContains(cambios, "src/D.java", "D entra en el commit");
        assertContains(cambios, "src/E.java", "E entra en el commit");
        assertNotContains(cambios, "otro.txt", "otro.txt no entra: nadie lo pidio");

        // un borrado que git no conoce (ni en disco, ni en el indice, ni en HEAD) sigue rechazado y HEAD no se mueve
        String headFinal = gitOut(repo, "rev-parse", "HEAD").trim();
        CliOut nada = runIde(ideClasses, home, Map.of(), "commit", "demo", "-m", "no existe", "src/C.java");
        assertEquals(1, nada.exitCode(), "un fichero sin cambios pendientes se rechaza: " + nada.stdout() + nada.stderr());
        assertEquals(headFinal, gitOut(repo, "rev-parse", "HEAD").trim(), "HEAD no se mueve si el commit se rechaza");
    }

    private static void commitFile(Path repo, String name, String text) throws Exception {
        Files.writeString(repo.resolve(name), text + "\n", StandardCharsets.UTF_8);
        git(repo, "add", name);
        git(repo, "commit", "-m", "commit " + text);
    }

    private static String resolveRealGit() throws IOException, InterruptedException {
        var r = ExternalProcess.run(List.of("which", "git"), Path.of("."), 5_000L);
        return r.stdout().trim().split("\\R")[0];
    }

    private static void setExecutable(Path p) throws IOException {
        Set<PosixFilePermission> perms = Files.getPosixFilePermissions(p);
        perms.add(PosixFilePermission.OWNER_EXECUTE);
        Files.setPosixFilePermissions(p, perms);
    }

    private static void setupHomeWithFakeGh(Path home, Path testClasses, Path spec, Path log) throws IOException {
        Files.createDirectories(home);
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        String cfg = "gh.command=\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeGh\n";
        Files.writeString(home.resolve("config.properties"), cfg, StandardCharsets.UTF_8);
        Files.writeString(home.resolve(".fake-gh-spec-path"), spec.toAbsolutePath().toString(), StandardCharsets.UTF_8);
        if (log != null) {
            Files.writeString(home.resolve(".fake-gh-log-path"), log.toAbsolutePath().toString(), StandardCharsets.UTF_8);
        }
    }

    private static void registerRepo(Path ideClasses, Path home, String id, Path repo) throws Exception {
        CliOut res = runIde(ideClasses, home, Map.of(), "repo", "add", id, repo.toString());
        assertEquals(0, res.exitCode(), "repo add fallo: " + res.stderr());
    }

    private record CliOut(int exitCode, String stdout, String stderr) {}

    private static CliOut runIde(Path ideClasses, Path home, Map<String, String> extraEnv, String... args)
            throws IOException, InterruptedException {
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        cmd.add("-cp");
        cmd.add(ideClasses.toString());
        cmd.add("ide.Ide");
        cmd.addAll(List.of(args));

        Map<String, String> env = new HashMap<>();
        env.put("IDEFALSO_HOME", home.toAbsolutePath().toString());
        Path specPtr = home.resolve(".fake-gh-spec-path");
        if (Files.isRegularFile(specPtr)) {
            env.put("FAKE_GH_SPEC", Files.readString(specPtr, StandardCharsets.UTF_8).trim());
        }
        Path logPtr = home.resolve(".fake-gh-log-path");
        if (Files.isRegularFile(logPtr)) {
            env.put("FAKE_GH_LOG", Files.readString(logPtr, StandardCharsets.UTF_8).trim());
        }
        env.putAll(extraEnv);

        ExternalProcess.Result res = ExternalProcess.run(
                new ExternalProcess.Options(cmd, home, e -> e.putAll(env), null, null, null, 2_000_000, 15_000L),
                null);
        return new CliOut(res.exitCode(), res.stdout(), res.stderr());
    }

    private static Path initRepo(Path dir, String branch) throws Exception {
        Files.createDirectories(dir);
        git(dir, "init", "-b", branch);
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
        gitOut(dir, args);
    }

    private static String gitOut(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        var res = ExternalProcess.run(cmd, dir, 15_000);
        if (res.exitCode() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " exit=" + res.exitCode()
                    + " err=" + res.stderr());
        }
        return res.stdout();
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
