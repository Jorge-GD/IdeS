import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;

public final class RunTests {

    private static final Path WORKSPACE = Path.of("").toAbsolutePath().normalize();
    private static final Path SUITE_ROOT = WORKSPACE.resolve(".test-home").resolve("suite");
    private static final Path IDE_CLASSES = SUITE_ROOT.resolve("classes");
    private static final Path TEST_CLASSES = SUITE_ROOT.resolve("test-classes");
    private static final Path IDE_MAIN = WORKSPACE.resolve("src").resolve("ide").resolve("Ide.java");
    private static final Path FAKE_AGENT = WORKSPACE.resolve("tests").resolve("FakeAgent.java");
    private static final Path FAKE_TASK = WORKSPACE.resolve("tests").resolve("FakeTask.java");
    private static final Path BENCH_ORACLE_RUNNER = WORKSPACE.resolve("tests").resolve("BenchOracleRunner.java");
    private static final String JAVA_EXE = ProcessHandle.current().info().command().orElse("java");

    private static final List<String> REQUIRED_SECTIONS = List.of(
            "## Qué es",
            "## Estado actual",
            "## Decisiones",
            "## Trampas",
            "## Siguiente paso",
            "## Registro"
    );

    private record CliResult(int exitCode, String stdout, String stderr, long durationMs) {}

    public static void main(String[] args) throws Exception {
        deleteTree(SUITE_ROOT);
        Files.createDirectories(SUITE_ROOT);
        compileForTests();

        List<String> failures = new ArrayList<>();
        int passed = 0;
        int skipped = 0;

        List<TestCase> allCases = List.of(
                new TestCase("01_repoAddCreatesStructureAndSixSectionHandoff", RunTests::test01_repoAdd),
                new TestCase("02_promptContainsFullHandoffAndTask", RunTests::test02_promptContainsHandoffAndTask),
                new TestCase("03_flagsModelEffortAgentAndPermissions", RunTests::test03_flags),
                new TestCase("04_timeoutKillsAgentAndChildProcess", RunTests::test04_timeoutKillsTree),
                new TestCase("05_retryOnTimeoutThenErrorAndRetrySuccess", RunTests::test05_retries),
                new TestCase("06_validHandoffApprovedAppliesAndArchivesHistory", RunTests::test06_approveHandoff),
                new TestCase("07_validHandoffRejectedLeavesFileUnchanged", RunTests::test07_rejectHandoffByUser),
                new TestCase("08_brokenHandoffsRejectedWithoutChangingFile", RunTests::test08_brokenHandoffs),
                new TestCase("09_everyCallLeavesCompleteRunInRuns", RunTests::test09_runsRecorded),
                new TestCase("10_repoJavaHomeReachesChildProcess", RunTests::test10_javaHomePropagates),
                new TestCase("11_repoListShowsMetadata", RunTests::test11_repoList),
                new TestCase("12_handoffInitShowCompactHistoryAndCap20", RunTests::test12_handoffCommandsAndHistoryCap),
                new TestCase("13_handoffLinkCopiesAndUpdatesGitExclude", RunTests::test13_handoffLink),
                new TestCase("14_compiledLauncherBuildsOnce", RunTests::test14_compiledLauncherBuildsOnce),
                new TestCase("15_customEngineProfileFlagsOnly", RunTests::test15_customEngineProfileFlagsOnly),
                new TestCase("16_threeInstructionLevelsOrderAndImmutability", RunTests::test16_threeInstructionLevels),
                new TestCase("17_handoffAntiDirtyingPrompts", RunTests::test17_antiDirtyingPrompts),
                new TestCase("18_demoFixtureHasNoNestedGit", RunTests::test18_demoFixtureNoNestedGit),
                new TestCase("19_powershellLauncherRunsTwice", RunTests::test19_powershellLauncherRunsTwice),
                new TestCase("20_twoBuildsQueueSequentially", RunTests::test20_twoBuildsQueueSequentially),
                new TestCase("21_noWaitFailsWhenLockHeld", RunTests::test21_noWaitFailsWhenLockHeld),
                new TestCase("22_staleLockWithDeadPidRecovers", RunTests::test22_staleLockWithDeadPidRecovers),
                new TestCase("23_servicePortOccupiedDetectsOwnerAndProposesNext", RunTests::test23_servicePortOccupied),
                new TestCase("24_placeholderSubstitutionArgsAndPort", RunTests::test24_placeholderSubstitution),
                new TestCase("25_stepsStopsOnFirstFailure", RunTests::test25_stepsStopsOnFirstFailure),
                new TestCase("26_filterTransformsOutputPreservingFullLog", RunTests::test26_filterPreservesFullLog),
                new TestCase("27_stopKillsTaskAndDescendants", RunTests::test27_stopKillsTaskAndDescendants),
                new TestCase("28_psListsTasksServicesAndExternalJava", RunTests::test28_psListsAll),
                new TestCase("29_repoJavaHomeReachesTask", RunTests::test29_repoJavaHomeReachesTask),
                new TestCase("30_repoAddDetectsMavenJava21SpringBootAndPreservesExistingTasks", RunTests::test30_repoAddMavenDetection),
                new TestCase("31_taskEnvDefaultArgsAndSubmoduleDir", RunTests::test31_taskEnvDefaultArgsAndDir),
                new TestCase("32_externalMavenProcessMakesBuildWait", RunTests::test32_externalMavenMakesBuildWait),
                new TestCase("33_promptBlocksOrderWithChat", RunTests::test33_promptBlocksOrderWithChat),
                new TestCase("34_chatHistoryTrimsToConfiguredTurns", RunTests::test34_chatHistoryTrimsToConfiguredTurns),
                new TestCase("35_chatNewArchivesAndClearsChat", RunTests::test35_chatNewArchivesAndClearsChat),
                new TestCase("36_detectRepoFromSubfolderAndErrorOutside", RunTests::test36_detectRepoFromSubfolderAndErrorOutside),
                new TestCase("37_secretRedactorFiltersAllTypesAndPreservesCleanText", RunTests::test37_secretRedactorFiltersAllTypesAndPreservesCleanText),
                new TestCase("38_processInspectorCachesWindowsCommandLines", RunTests::test38_processInspectorCache),
                new TestCase("39_portInspectorParsesNetstatEnAndEs", RunTests::test39_netstatParseEnEs),
                new TestCase("40_externalProcessFloodAndTimeout", RunTests::test40_externalProcessFloodAndTimeout),
                new TestCase("41_agentReplyRedactedBeforeChatAndHandoffUpdate", RunTests::test41_agentReplyRedacted),
                new TestCase("42_atomicTempFilesDoNotClobberPreexistingTmp", RunTests::test42_atomicTempFiles),
                new TestCase("43_agentOutputFiveMbStreamsToLogUnder96mHeap", RunTests::test43_fiveMbStreamingUnder96m),
                new TestCase("44_handoffUpdatePolicyAutoForceAndEffortIsolation", RunTests::test44_handoffUpdatePolicyAndEffort),
                new TestCase("45_handoffNoChangesAndTrampasDecisionesDeletionWarning", RunTests::test45_noChangesAndDeletionWarning),
                new TestCase("46_chatMaxBytesCompactsOldRepliesAndKeepsLastQuestion", RunTests::test46_chatMaxBytes),
                new TestCase("47_defaultGlobalMdCreatedOnceAndNeverOverwritten", RunTests::test47_defaultGlobalMd),
                new TestCase("48_externalProcessRejectsNonPositiveTimeout", RunTests::test48_externalProcessInvalidTimeout),
                new TestCase("49_processInspectorConcurrentCache8Threads1000Calls", RunTests::test49_processInspectorConcurrentCache),
                new TestCase("50_jsonWriterEscapesSpecialAndControlChars", RunTests::test50_jsonWriterEscape),
                new TestCase("51_http401MissingAndInvalidTokenAndCookieAuth", RunTests::test51_http401),
                new TestCase("52_http403InvalidHostAndForeignOriginPost", RunTests::test52_http403HostOrigin),
                new TestCase("53_http403PathTraversalAbsoluteAndEscapingSymlink", RunTests::test53_http403Paths),
                new TestCase("54_http409SaveFileChangedOnDisk", RunTests::test54_http409SaveChanged),
                new TestCase("55_httpSaveCrlfIso88591ChangesSingleLineInGitDiff", RunTests::test55_httpSaveCrlfIso88591),
                new TestCase("56_httpBindsOnlyLoopbackNotOtherMachineIp", RunTests::test56_httpLoopbackOnly),
                new TestCase("57_httpAskStreamingPendingHandoffApplyAndDiscard", RunTests::test57_httpAskAndHandoff),
                new TestCase("58_httpConcurrentAskSameRepoReturns409", RunTests::test58_httpConcurrentAsk409),
                new TestCase("59_httpTwoBuildsQueueAndRunSequentiallyPlusGuardianAndStop", RunTests::test59_httpTasksAndGuardian),
                new TestCase("60_httpNavigationOnNavRepoDefinitionsAndUsages", RunTests::test60_httpNav),
                new TestCase("61_httpReposFilesSearchStatusAndApiDocGenerated", RunTests::test61_httpReposFilesSearchStatus),
                new TestCase("62_apiDocListsAllServerRoutes", RunTests::test62_apiDocListsAllServerRoutes),
                new TestCase("63_serveFromGitRepoLeavesGitStatusClean", RunTests::test63_serveFromGitRepoClean),
                new TestCase("64_httpCancelRunningAskKillsProcessTree", RunTests::test64_httpCancelAsk),
                new TestCase("65_httpHandoffUpdateFromChatProducesPendingProposal", RunTests::test65_httpHandoffUpdate),
                new TestCase("66_httpServesWebUiWithCookieAndBlocksTraversal", RunTests::test66_httpWebUi),
                new TestCase("67_webPureJsUnitTestsWithNode", RunTests::test67_webPureJsTests),
                new TestCase("68_ps1FilesArePureAscii", RunTests::test68_ps1FilesArePureAscii),
                new TestCase("69_launcherRequiresJava25", RunTests::test69_launcherRequiresJava25),
                new TestCase("70_copilotHardenedDefaultsAndSanitizedEnv", RunTests::test70_copilotHardenedDefaults),
                new TestCase("71_copilotInfraErrorClassificationCliAndHttp", RunTests::test71_copilotInfraErrorClassification),
                new TestCase("72_pruebaVdiRedactionAndDiagnosticsWithPwsh", RunTests::test72_pruebaVdiRedactionAndDiagnostics),
                new TestCase("73_pruebaVdiWindowsArgQuotingUnitWithPwsh", RunTests::test73_pruebaVdiWindowsArgQuotingUnit),
                new TestCase("74_pruebaVdiEndToEndPathsWithSpacesWithPwsh", RunTests::test74_pruebaVdiEndToEndPathsWithSpaces),
                new TestCase("75_precompiledFakeAgentInRunTestsAndServerHttpTests", RunTests::test75_precompiledFakeAgent),
                new TestCase("76_aotCacheJarServeTrainAndFallback", RunTests::test76_aotCacheJarServeTrainAndFallback),
                new TestCase("77_powershellAotMoveFailureFallbackAndCleanup", RunTests::test77_powershellAotMoveFailureFallbackAndCleanup),
                new TestCase("78_powershellAotTrainFailureWritesStampAndSkipsRetry", RunTests::test78_powershellAotTrainFailureWritesStampAndSkipsRetry),
                new TestCase("79_benchUnitJsonUsageAndStats", RunTests::test79_benchUnitJsonUsageAndStats),
                new TestCase("80_benchNewFromCommitValidatesOracleAndFallback", RunTests::test80_benchNewFromCommitValidatesOracleAndFallback),
                new TestCase("81_benchRunRepeatCreditsEnvFailuresAndCleanup", RunTests::test81_benchRunRepeatCreditsEnvFailuresAndCleanup),
                new TestCase("82_benchReportAndCompareEndToEnd", RunTests::test82_benchReportAndCompareEndToEnd),
                new TestCase("83_benchAntiCheatTouchedFilesSuspicionAndOrder", RunTests::test83_benchAntiCheatTouchedFilesSuspicionAndOrder),
                new TestCase("84_benchAgentProfilesPromptDeliveryAndOversizeGuard", RunTests::test84_benchAgentProfilesPromptDeliveryAndOversizeGuard),
                new TestCase("85_benchPreamblePromptShaLegacyReportAndCrossAgentCompare", RunTests::test85_benchPreamblePromptShaLegacyReportAndCrossAgentCompare),
                new TestCase("86_benchA0dCostCompareAndSettingsFile", RunTests::test86_benchA0dCostCompareAndSettingsFile),
                new TestCase("87_benchHiddenOracleValidationCheckAndRun", RunTests::test87_benchHiddenOracleValidationCheckAndRun),
                new TestCase("88_benchSuitePassedIgnoresKnownFailuresAndReports", RunTests::test88_benchSuitePassedIgnoresKnownFailuresAndReports),
                new TestCase("89_benchArmsRotationFichaToolAndUsdCap", RunTests::test89_benchArmsRotationFichaToolAndUsdCap),
                new TestCase("90_benchCompareZFromCli", RunTests::test90_benchCompareZFromCli),
                new TestCase("91_fase1UnitDebtSkillsProfileAndMetrics", RunTests::test91_fase1UnitDebtSkillsProfileAndMetrics),
                new TestCase("92_fase1CliAskWithSkillAndPreamble", RunTests::test92_fase1CliAskWithSkillAndPreamble),
                new TestCase("93_fase1HttpSecurityC8SkillsModelAndWebSplit", RunTests::test93_fase1HttpSecurityC8SkillsModelAndWebSplit),
                new TestCase("94_fase2UnitGitMapaAndDocs", RunTests::test94_fase2UnitGitMapaAndDocs),
                new TestCase("95_fase2HttpGitMapaDeleteAndDocs", RunTests::test95_fase2HttpGitMapaDeleteAndDocs),
                new TestCase("96_entrega51SecretRedactorP1toP6", RunTests::test96_entrega51SecretRedactorP1toP6),
                new TestCase("97_entrega51FotoHttpT1T3T4T5T9T10", RunTests::test97_entrega51FotoHttpT1T3T4T5T9T10),
                new TestCase("98_entrega51FotoCliT2T5T6T7T8T11T12", RunTests::test98_entrega51FotoCliT2T5T6T7T8T11T12),
                new TestCase("99_entrega51WriteDefaultSkillT13", RunTests::test99_entrega51WriteDefaultSkillT13),
                new TestCase("100_entrega51FotoCliT14T15T16", RunTests::test100_entrega51FotoCliT14T15T16),
                new TestCase("101_entrega52VeredictoCliAndBenchV1toV14", RunTests::test101_entrega52VeredictoCliAndBenchV1toV14),
                new TestCase("102_entrega52VeredictoHttp", RunTests::test102_entrega52VeredictoHttp),
                new TestCase("103_entrega52CorreccionesK1toK5", RunTests::test103_entrega52CorreccionesK1toK5),
                new TestCase("104_entrega52FalloBuildFatalYPersistenciaVeredicto", RunTests::test104_entrega52FalloBuildFatalYPersistenciaVeredicto),
                new TestCase("105_ventanaV2FailurePathResolutionTwoSameNameClasses", RunTests::test105_ventanaV2FailurePathResolutionTwoSameNameClasses),
                new TestCase("106_ventanaW1W3W5UnitChecks", RunTests::test106_ventanaW1W3W5UnitChecks),
                new TestCase("107_ventanaW1W3W5HttpVeredicto", RunTests::test107_ventanaW1W3W5HttpVeredicto),
                new TestCase("108_ventanaW2ExternalMavenWaitHttp", RunTests::test108_ventanaW2ExternalMavenWaitHttp),
                new TestCase("109_pr1PrepushChecksAndCli", RunTests::test109_pr1PrepushChecksAndCli),
                new TestCase("110_pr1PrepushHttp", RunTests::test110_pr1PrepushHttp),
                new TestCase("111_pr1N1Renames", RunTests::test111_pr1N1Renames),
                new TestCase("112_pr1N2RemoteBase", RunTests::test112_pr1N2RemoteBase),
                new TestCase("113_pr1N3StaleSurefire", RunTests::test113_pr1N3StaleSurefire),
                new TestCase("114_pr1N4Comments", RunTests::test114_pr1N4Comments),
                new TestCase("115_pr2ChecksAndCli", RunTests::test115_pr2ChecksAndCli),
                new TestCase("116_pr2ChecksHttp", RunTests::test116_pr2ChecksHttp),
                new TestCase("117_pr1bDeliveryCliAndRules", RunTests::test117_pr1bDeliveryCliAndRules),
                new TestCase("118_pr1bDeliveryHttp", RunTests::test118_pr1bDeliveryHttp),
                new TestCase("119_pr3SonarCliAndProperties", RunTests::test119_pr3SonarCliAndProperties),
                new TestCase("120_pr3SonarHttp", RunTests::test120_pr3SonarHttp),
                new TestCase("121_a1cDecidingTestCli", RunTests::test121_a1cDecidingTestCli),
                new TestCase("122_a1cDecidingTestHttp", RunTests::test122_a1cDecidingTestHttp),
                new TestCase("123_pr3SonarMemoriaHttp", RunTests::test123_pr3SonarMemoriaHttp),
                new TestCase("124_askErroresDeUsoSalenConDos", RunTests::test124_askErroresDeUsoSalenConDos),
                new TestCase("125_a1cElTestQueDecideSeHaEjecutado", RunTests::test125_a1cElTestQueDecideSeHaEjecutado),
                new TestCase("126_a1cNoSeTocaNingunFicheroDelTest", RunTests::test126_a1cNoSeTocaNingunFicheroDelTest),
                new TestCase("127_a1cUnaTareaDeEscrituraPorRepo", RunTests::test127_a1cUnaTareaDeEscrituraPorRepo),
                new TestCase("128_a1cUnaTareaDeEscrituraPorRepoHttp", RunTests::test128_a1cUnaTareaDeEscrituraPorRepoHttp),
                new TestCase("129_a1cElTestQueDecideSeHaEjecutadoHttp", RunTests::test129_a1cElTestQueDecideSeHaEjecutadoHttp),
                new TestCase("130_a1cUnTestQueEscribeMuchoNoTumbaElLanzador", RunTests::test130_a1cUnTestQueEscribeMuchoNoTumbaElLanzador),
                new TestCase("131_boundedCaptureGuardaPrincipioYFinal", RunTests::test131_boundedCaptureGuardaPrincipioYFinal),
                new TestCase("132_c5LasRamasProtegidasSeSumanYNuncaQuitan", RunTests::test132_c5LasRamasProtegidasSeSuman),
                new TestCase("133_q6UnNombreDeTestConShellEsErrorDeUso", RunTests::test133_q6NombreDeTestSinShell),
                new TestCase("134_q6Http", RunTests::test134_q6Http),
                new TestCase("135_c7UnTestQueNoEjecutaNadaNoDecide", RunTests::test135_c7TestQueNoEjecutaNada),
                new TestCase("136_c7Http", RunTests::test136_c7Http),
                new TestCase("137_c2LasLineasDelLogSeCortanA2000", RunTests::test137_c2LineasDelLog),
                new TestCase("138_c2Http", RunTests::test138_c2Http),
                new TestCase("139_c3ElInformeDeSurefireSeLeeEnFlujo", RunTests::test139_c3InformeEnFlujo),
                new TestCase("140_c3UnaOrdenConUnInformeDe30MbDaElVeredicto", RunTests::test140_c3OrdenConInformeGrande),
                new TestCase("141_x1ElLogDeUnCheckFallidoCortaCadaLineaA2000", RunTests::test141_x1LogDeLaPrCortado),
                new TestCase("142_x1x2Http", RunTests::test142_x1x2Http),
                new TestCase("143_x3UnTestConSaltadosNoDecide", RunTests::test143_x3UnTestConSaltadosNoDecide),
                new TestCase("144_x4ReintentarValidaElTestGuardado", RunTests::test144_x4ReintentarValidaElTestGuardado),
                new TestCase("145_x5ElCerrojoDeEscrituraSePuedeMirarSinTomarlo", RunTests::test145_x5EscrituraEnCurso),
                new TestCase("146_r51UnTestVacioEnLaVentanaEsErrorDeUso", RunTests::test146_r51TestVacioHttp),
                new TestCase("147_r53UnInformeDeSurefireGigantePorLaOrden", RunTests::test147_r53InformeGigantePorLaOrden),
                new TestCase("148_r53UnInformeDeSurefireGigantePorLaVentana", RunTests::test148_r53InformeGiganteHttp),
                new TestCase("149_r54SurefireLeeCualquierNumeroDeEntidades", RunTests::test149_r54EntidadesPredefinidas),
                new TestCase("150_r53UnaEtiquetaGrandeCortaLaLectura", RunTests::test150_r53EtiquetaGrande),
                new TestCase("151_r56ConElHeadSueltoLaVentanaLeeElMotivoYElPushSeNiega", RunTests::test151_r56HeadSueltoHttp),
                new TestCase("152_r57ElResultadoDiceSiElAgenteSeLanzoYPorQueSeRechazo", RunTests::test152_r57LanzadoYRechazo),
                new TestCase("153_r58ElUltimoResultadoSeGuardaYSeBorra", RunTests::test153_r58UltimoResultado),
                new TestCase("154_r61r63ElPrepushDiceSinRamaYElArbolSucioNoTapaLaProtegida", RunTests::test154_r61r63PrepushRama),
                new TestCase("155_r64UnInformeIlegibleEnLaPrimeraPasadaNoLanzaElAgente", RunTests::test155_r64InformeIlegible),
                new TestCase("156_r66UnRechazoNoDejaUltimoResultadoPorLaOrden", RunTests::test156_r66RechazoNoEsResultado),
                new TestCase("157_d1LaBaseSeResuelveConLaRamaEnteraAunqueHayaUnaEtiquetaIgual", RunTests::test157_d1BaseConEtiqueta),
                new TestCase("158_o1UnDirectorioDeInformesSinPermisoNoLanzaElAgente", RunTests::test158_o1DirectorioDeInformesSinPermiso),
                new TestCase("159_o1UnDirectorioDeInformesSinPermisoPorLaVentana", RunTests::test159_o1DirectorioDeInformesHttp),
                new TestCase("160_pvLaCabeceraLosParametrosLaRedaccionYElRepoDeJuguete", RunTests::test160_pvRapidas),
                new TestCase("161_pvElScriptEnteroConFalsosCompletoSkipCopilotYTope", RunTests::test161_pvEjecuciones),
                new TestCase("162_pr4aLaOrdenRevisarComprueba33CasosDelContratoConElAgenteFalso", RunTests::test162_pr4aRevisionCli),
                new TestCase("163_pr4aLosPuntosHttpDeLaRevisionLanzanParanYSeReinician", RunTests::test163_pr4aRevisionHttp)
        );

        // RUNTESTS_SOLO=8,9 corre solo los casos cuyo nombre empieza por alguno de esos prefijos
        String only = System.getenv("RUNTESTS_SOLO");
        List<TestCase> cases = only == null || only.isBlank() ? allCases
                : allCases.stream().filter(tc -> List.of(only.split(",")).stream()
                        .anyMatch(prefix -> tc.name().startsWith(prefix.trim()))).toList();

        for (TestCase tc : cases) {
            Path testDir = SUITE_ROOT.resolve(tc.name());
            Files.createDirectories(testDir);
            try {
                tc.fn().run(testDir);
                System.out.println("PASS " + tc.name());
                passed++;
            } catch (SkipTestException skip) {
                System.out.println("SKIP " + tc.name() + ": " + skip.getMessage());
                skipped++;
            } catch (Throwable t) {
                System.out.println("FAIL " + tc.name() + ": " + t.getMessage());
                t.printStackTrace(System.out);
                failures.add(tc.name() + ": " + t.getMessage());
            }
        }

        System.out.println();
        if (skipped == 0) {
            System.out.println("Resumen: " + passed + "/" + cases.size() + " tests en verde.");
        } else {
            System.out.println("Resumen: " + passed + "/" + cases.size() + " en verde, " + skipped + " saltados por un Maven ajeno.");
        }
        if (!failures.isEmpty()) {
            System.exit(1);
        }
    }

    @FunctionalInterface
    private interface TestBody {
        void run(Path testDir) throws Exception;
    }

    private record TestCase(String name, TestBody fn) {}

    private static final class SkipTestException extends RuntimeException {
        SkipTestException(String message) {
            super(message);
        }
    }

    private static void skipIfExternalMaven() {
        List<Long> pids = findExternalMavenPids();
        if (!pids.isEmpty()) {
            throw new SkipTestException("Maven ajeno en marcha (PID " + pids + ")");
        }
    }

    private static List<Long> findExternalMavenPids() {
        long selfPid = ProcessHandle.current().pid();
        List<Long> pids = new ArrayList<>();
        try (Stream<ProcessHandle> processes = ProcessHandle.allProcesses()) {
            processes.filter(ph -> ph.pid() != selfPid && isJavaProcess(ph))
                    .forEach(ph -> {
                        String cmdLine = readProcessCommandLine(ph);
                        if (cmdLine.contains("org.codehaus.plexus.classworlds.launcher.Launcher")) {
                            pids.add(ph.pid());
                        }
                    });
        }
        return pids;
    }

    private static boolean isJavaProcess(ProcessHandle ph) {
        Optional<String> cmd = ph.info().command();
        if (cmd.isEmpty() || cmd.get().isBlank()) {
            return false;
        }
        String raw = cmd.get();
        int slash = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\'));
        String base = (slash >= 0 ? raw.substring(slash + 1) : raw).toLowerCase(Locale.ROOT);
        return base.equals("java") || base.equals("java.exe")
                || base.equals("javaw") || base.equals("javaw.exe");
    }

    private static String readProcessCommandLine(ProcessHandle ph) {
        ProcessHandle.Info info = ph.info();
        Optional<String> cmdLine = info.commandLine();
        if (cmdLine.isPresent() && !cmdLine.get().isBlank()) {
            return cmdLine.get();
        }
        String cmd = info.command().orElse("");
        if (!cmd.isBlank() && info.arguments().isPresent()) {
            String[] args = info.arguments().get();
            if (args.length > 0) {
                return cmd + " " + String.join(" ", args);
            }
        }
        return readLinuxProcCmdline(ph.pid());
    }

    private static String readLinuxProcCmdline(long pid) {
        Path proc = Path.of("/proc", Long.toString(pid), "cmdline");
        if (!Files.isReadable(proc)) {
            return "";
        }
        try {
            byte[] bytes = Files.readAllBytes(proc);
            if (bytes.length == 0) {
                return "";
            }
            StringBuilder sb = new StringBuilder(bytes.length);
            for (byte b : bytes) {
                sb.append(b == 0 ? ' ' : (char) (b & 0xFF));
            }
            return sb.toString().trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static void test01_repoAdd(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));

        CliResult res = runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString());
        assertEquals(0, res.exitCode(), "repo add debe salir con 0. stderr=" + res.stderr());

        assertTrue(Files.isRegularFile(home.resolve("config.properties")), "falta config.properties");
        assertTrue(Files.isRegularFile(home.resolve("repos/demo/repo.properties")), "falta repo.properties");
        assertTrue(Files.isDirectory(home.resolve("repos/demo/history")), "falta history/");
        assertTrue(Files.isDirectory(home.resolve("repos/demo/runs")), "falta runs/");

        Path handoffFile = home.resolve("repos/demo/handoff.md");
        assertTrue(Files.isRegularFile(handoffFile), "falta handoff.md");
        String handoff = Files.readString(handoffFile, StandardCharsets.UTF_8);
        assertSixSectionsInOrder(handoff);
    }

    private static void test02_promptContainsHandoffAndTask(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        String handoff = Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8);
        String task = "Analizar servicio X";
        CliResult res = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", task, "--no-update");
        assertExitZero(res, "ask --no-update");

        String prompt = extractBetween(res.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        int handoffIdx = prompt.indexOf(handoff.trim());
        int taskIdx = prompt.indexOf(task);
        assertTrue(handoffIdx >= 0, "El prompt debe incluir el handoff entero.\nPrompt:\n" + prompt);
        assertTrue(taskIdx > handoffIdx, "La tarea debe aparecer después del handoff.\nPrompt:\n" + prompt);
    }

    private static void test03_flags(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        // Caso A: sin model, effort ni agent configurados -> solo lectura por defecto
        CliResult resDefault = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Revisar codigo", "--no-update");
        assertExitZero(resDefault, "ask sin flags");
        String argsDefault = extractLineValue(resDefault.stdout(), "FAKE_ARGS:");
        assertContains(argsDefault, "-s", "debe llevar -s");
        assertContains(argsDefault, "--deny-tool=write", "debe denegar write por defecto");
        assertContains(argsDefault, "--deny-tool=shell", "debe denegar shell por defecto");
        assertContains(argsDefault, "--deny-tool=memory", "debe denegar memory por defecto");
        assertNotContains(argsDefault, "--model", "no debe llevar --model sin configurar");
        assertNotContains(argsDefault, "--reasoning-effort", "no debe llevar --reasoning-effort sin configurar");
        assertNotContains(argsDefault, "--agent", "no debe llevar --agent sin configurar");
        assertNotContains(argsDefault, "--allow-tool=write", "no debe permitir write sin --write");

        // Caso B: configurados en repo.properties + overrides CLI + --write
        Path repoPropsPath = home.resolve("repos/demo/repo.properties");
        Properties rp = loadProps(repoPropsPath);
        rp.setProperty("model", "repo-model");
        rp.setProperty("effort", "low");
        rp.setProperty("agent", "java-reviewer");
        saveProps(repoPropsPath, rp);

        CliResult resConfigured = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Editar codigo", "--model", "cli-model", "--effort", "high", "--write", "--no-update");
        assertExitZero(resConfigured, "ask con flags");
        String argsCfg = extractLineValue(resConfigured.stdout(), "FAKE_ARGS:");
        assertContains(argsCfg, "--model|cli-model", "debe priorizar --model del CLI");
        assertContains(argsCfg, "--reasoning-effort|high", "debe priorizar --effort del CLI");
        assertContains(argsCfg, "--agent|java-reviewer", "debe incluir --agent del repo");
        assertContains(argsCfg, "--allow-tool=write", "con --write debe permitir write");
        assertNotContains(argsCfg, "--deny-tool=write", "con --write no debe denegar write");

        // Caso C: heredando de repo.properties sin override CLI
        CliResult resRepoCfg = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Solo leer", "--no-update");
        assertExitZero(resRepoCfg, "ask con repo.properties");
        String argsRepo = extractLineValue(resRepoCfg.stdout(), "FAKE_ARGS:");
        assertContains(argsRepo, "--model|repo-model", "debe usar model de repo.properties");
        assertContains(argsRepo, "--reasoning-effort|low", "debe usar effort de repo.properties");
        assertContains(argsRepo, "--agent|java-reviewer", "debe usar agent de repo.properties");
    }

    private static void test04_timeoutKillsTree(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of(
                "agent.timeoutSec", "1",
                "agent.retries", "0"
        ));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path childPidFile = testDir.resolve("child.pid");
        Map<String, String> env = new HashMap<>();
        env.put("FAKE_AGENT_MODE", "spawn_sleep");
        env.put("FAKE_AGENT_SLEEP_MS", "20000");
        env.put("FAKE_AGENT_SELF", FAKE_AGENT.toString());
        env.put("FAKE_AGENT_CHILD_PID_FILE", childPidFile.toString());

        CliResult res = runCli(home, "", env, "ask", "demo", "Colgarse", "--no-update");
        assertTrue(res.exitCode() != 0, "Debe fallar por timeout");
        assertTrue(res.durationMs() < 8000, "Debe morir a tiempo, tardó " + res.durationMs() + " ms");
        assertTrue(Files.isRegularFile(childPidFile), "FakeAgent debería haber escrito el PID del hijo");

        long childPid = Long.parseLong(Files.readString(childPidFile, StandardCharsets.UTF_8).trim());
        long deadline = System.currentTimeMillis() + 1000;
        boolean alive = true;
        while (System.currentTimeMillis() < deadline) {
            alive = ProcessHandle.of(childPid).map(ProcessHandle::isAlive).orElse(false);
            if (!alive) {
                break;
            }
            Thread.sleep(50);
        }
        assertTrue(!alive, "El proceso hijo " + childPid + " sigue vivo tras vencer el timeout");
    }

    private static void test05_retries(Path testDir) throws Exception {
        // Subcaso A: timeout en los 2 intentos -> error claro y 2 runs
        Path homeA = testDir.resolve("homeA");
        Path repoA = createGitRepo(testDir.resolve("repoA"));
        setupFakeAgentHome(homeA, Map.of(
                "agent.timeoutSec", "1",
                "agent.retries", "1"
        ));
        assertExitZero(runCli(homeA, "", Map.of(), "repo", "add", "demo", repoA.toString()), "repo add A");

        Path counterA = testDir.resolve("counterA.txt");
        CliResult resA = runCli(homeA, "", Map.of(
                "FAKE_AGENT_MODES", "sleep,sleep",
                "FAKE_AGENT_SLEEP_MS", "5000",
                "FAKE_AGENT_COUNTER_FILE", counterA.toString()
        ), "ask", "demo", "Dos timeouts", "--no-update");

        assertTrue(resA.exitCode() != 0, "Debe fallar tras agotar reintentos");
        assertEquals("2", Files.readString(counterA, StandardCharsets.UTF_8).trim(),
                "Debe haber intentado exactamente 2 veces (1 + 1 reintento)");
        assertEquals(2, listDirs(homeA.resolve("repos/demo/runs")).size(),
                "Debe dejar 2 directorios en runs/");
        String errLower = resA.stderr().toLowerCase();
        assertTrue(errLower.contains("tiempo") || errLower.contains("timeout"),
                "El error debe mencionar el tiempo límite: " + resA.stderr());

        // Subcaso B: fallo por timeout en intento 1, éxito en intento 2
        Path homeB = testDir.resolve("homeB");
        Path repoB = createGitRepo(testDir.resolve("repoB"));
        setupFakeAgentHome(homeB, Map.of(
                "agent.timeoutSec", "1",
                "agent.retries", "1"
        ));
        assertExitZero(runCli(homeB, "", Map.of(), "repo", "add", "demo", repoB.toString()), "repo add B");

        Path counterB = testDir.resolve("counterB.txt");
        CliResult resB = runCli(homeB, "", Map.of(
                "FAKE_AGENT_MODES", "sleep,echo",
                "FAKE_AGENT_SLEEP_MS", "5000",
                "FAKE_AGENT_COUNTER_FILE", counterB.toString()
        ), "ask", "demo", "Recuperar en reintento", "--no-update");

        assertExitZero(resB, "ask debe triunfar en el reintento");
        assertEquals("2", Files.readString(counterB, StandardCharsets.UTF_8).trim(), "Debe haber 2 intentos en subcaso B");
        assertEquals(2, listDirs(homeB.resolve("repos/demo/runs")).size(), "Debe haber 2 runs en subcaso B");
    }

    private static void test06_approveHandoff(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path handoffPath = home.resolve("repos/demo/handoff.md");
        String original = Files.readString(handoffPath, StandardCharsets.UTF_8);

        Path counter = testDir.resolve("counter.txt");
        CliResult res = runCli(home, "s\n", Map.of(
                "FAKE_AGENT_MODES", "echo,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", counter.toString(),
                "FAKE_AGENT_MARKER", "MARCADOR-APROBADO"
        ), "ask", "demo", "Implementar algo");

        assertExitZero(res, "ask con aprobacion s");
        assertContains(res.stdout(), "¿Aplicar? [s/N]", "debe preguntar confirmacion");
        assertContains(res.stdout(), "diff --git", "debe enseñar diff antes de preguntar");
        assertContains(res.stdout(), "+Proyecto Java de prueba (MARCADOR-APROBADO).",
                "el diff debe mostrar la linea añadida");
        assertTrue(res.stdout().indexOf("diff --git") < res.stdout().indexOf("¿Aplicar? [s/N]"),
                "el diff debe mostrarse antes de preguntar");

        String updated = Files.readString(handoffPath, StandardCharsets.UTF_8);
        assertContains(updated, "MARCADOR-APROBADO", "handoff.md debe haberse actualizado");

        List<Path> historyFiles = listFiles(home.resolve("repos/demo/history"));
        assertEquals(1, historyFiles.size(), "debe haber exactamente 1 version en history/");
        String archived = Files.readString(historyFiles.get(0), StandardCharsets.UTF_8);
        assertEquals(original, archived, "la version archivada debe coincidir con la original");
    }

    private static void test07_rejectHandoffByUser(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path handoffPath = home.resolve("repos/demo/handoff.md");
        String original = Files.readString(handoffPath, StandardCharsets.UTF_8);

        for (String answer : List.of("N\n", "\n")) {
            Path counter = testDir.resolve("counter-" + (answer.equals("N\n") ? "N" : "empty") + ".txt");
            CliResult res = runCli(home, answer, Map.of(
                    "FAKE_AGENT_MODES", "echo,valid_handoff",
                    "FAKE_AGENT_COUNTER_FILE", counter.toString()
            ), "ask", "demo", "No aplicar");

            assertExitZero(res, "ask rechazando handoff");
            assertEquals(original, Files.readString(handoffPath, StandardCharsets.UTF_8),
                    "handoff.md no debe cambiar al responder " + answer.trim());
            assertEquals(0, listFiles(home.resolve("repos/demo/history")).size(),
                    "history/ debe seguir vacio");
        }
    }

    private static void test08_brokenHandoffs(Path testDir) throws Exception {
        List<String> brokenModes = List.of(
                "broken_missing_section",
                "broken_oversize",
                "broken_no_markers",
                "broken_wrong_order"
        );
        for (String brokenMode : brokenModes) {
            Path caseDir = testDir.resolve(brokenMode);
            Path home = caseDir.resolve("home");
            Path repo = createGitRepo(caseDir.resolve("repo-src"));
            setupFakeAgentHome(home, Map.of(
                    "handoff.maxBytes", "12000",
                    "handoff.update", "siempre"
            ));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add " + brokenMode);

            Path handoffPath = home.resolve("repos/demo/handoff.md");
            String original = Files.readString(handoffPath, StandardCharsets.UTF_8);
            Path counter = caseDir.resolve("counter.txt");

            CliResult res = runCli(home, "s\n", Map.of(
                    "FAKE_AGENT_MODES", "echo," + brokenMode,
                    "FAKE_AGENT_COUNTER_FILE", counter.toString()
            ), "ask", "demo", "Probar handoff roto");

            assertExitZero(res, "ask con handoff roto no debe romper el flujo principal (" + brokenMode + ")");
            assertEquals(original, Files.readString(handoffPath, StandardCharsets.UTF_8),
                    "handoff.md no debe cambiar con " + brokenMode);
            assertEquals(0, listFiles(home.resolve("repos/demo/history")).size(),
                    "history/ debe seguir vacio con " + brokenMode);
            assertTrue(!res.stderr().isBlank(), "Debe avisar por stderr al descartar " + brokenMode);

            List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
            assertEquals(2, runDirs.size(), "Debe haber 2 runs en " + brokenMode);
            Path updateRun = runDirs.get(1);
            Properties meta = loadProps(updateRun.resolve("meta.properties"));
            assertEquals("REJECTED", meta.getProperty("handoffValidation"),
                    "El meta.properties del run de actualizacion debe registrar REJECTED en " + brokenMode);
        }
    }

    private static void test09_runsRecorded(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path counter = testDir.resolve("counter.txt");
        CliResult res1 = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "echo",
                "FAKE_AGENT_COUNTER_FILE", counter.toString()
        ), "ask", "demo", "Primera consulta", "--no-update");
        assertExitZero(res1, "ask --no-update");

        List<Path> runsAfter1 = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(1, runsAfter1.size(), "ask --no-update debe crear 1 run");

        CliResult res2 = runCli(home, "N\n", Map.of(
                "FAKE_AGENT_MODES", "echo,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter2.txt").toString()
        ), "ask", "demo", "Segunda consulta");
        assertExitZero(res2, "ask completo");

        List<Path> runsAfter2 = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(3, runsAfter2.size(), "ask completo debe añadir 2 runs");

        for (Path runDir : runsAfter2) {
            assertTrue(Files.isRegularFile(runDir.resolve("prompt.md")), "falta prompt.md en " + runDir);
            assertTrue(Files.isRegularFile(runDir.resolve("salida.txt")), "falta salida.txt en " + runDir);
            assertTrue(Files.isRegularFile(runDir.resolve("error.txt")), "falta error.txt en " + runDir);
            Path metaPath = runDir.resolve("meta.properties");
            assertTrue(Files.isRegularFile(metaPath), "falta meta.properties en " + runDir);
            Properties meta = loadProps(metaPath);
            assertTrue(meta.getProperty("command") != null && !meta.getProperty("command").isBlank(), "falta command");
            assertTrue(meta.getProperty("exitCode") != null, "falta exitCode");
            assertTrue(meta.getProperty("durationMs") != null, "falta durationMs");
        }
    }

    private static void test10_javaHomePropagates(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Path fakeJdk = testDir.resolve("fake-jdk-21");
        Files.createDirectories(fakeJdk.resolve("bin"));

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(),
                "repo", "add", "demo", repo.toString(), "--java-home", fakeJdk.toString()), "repo add --java-home");

        CliResult res = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Comprobar JAVA_HOME", "--no-update");
        assertExitZero(res, "ask jdk");

        String receivedJavaHome = extractLineValue(res.stdout(), "FAKE_JAVA_HOME:");
        String receivedPath = extractLineValue(res.stdout(), "FAKE_PATH:");
        String receivedCwd = extractLineValue(res.stdout(), "FAKE_CWD:");

        assertEquals(fakeJdk.toAbsolutePath().normalize().toString(), receivedJavaHome,
                "JAVA_HOME del hijo debe coincidir con el del repo");
        String expectedBinPrefix = fakeJdk.toAbsolutePath().normalize().resolve("bin") + File.pathSeparator;
        assertTrue(receivedPath.startsWith(expectedBinPrefix),
                "PATH del hijo debe empezar por " + expectedBinPrefix + " pero fue " + receivedPath);
        assertEquals(repo.toAbsolutePath().normalize().toString(), receivedCwd,
                "El CWD del agente debe ser la ruta del repo");
    }

    private static void test11_repoList(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "alpha", repo.toString()), "repo add");

        CliResult res = runCli(home, "", Map.of(), "repo", "list");
        assertExitZero(res, "repo list");
        assertContains(res.stdout(), "alpha", "debe listar id");
        assertContains(res.stdout(), repo.toAbsolutePath().normalize().toString(), "debe listar ruta");
        assertTrue(res.stdout().contains("master") || res.stdout().contains("main"),
                "debe listar rama actual: " + res.stdout());
        long expectedBytes = Files.size(home.resolve("repos/alpha/handoff.md"));
        assertContains(res.stdout(), Long.toString(expectedBytes), "debe listar tamaño en bytes");
        assertTrue(res.stdout().matches("(?s).*\\d{4}-\\d{2}-\\d{2}.*"),
                "debe listar fecha de ultima actualizacion: " + res.stdout());
    }

    private static void test12_handoffCommandsAndHistoryCap(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        CliResult initRes = runCli(home, "s\n", Map.of(
                "FAKE_AGENT_MODE", "valid_handoff",
                "FAKE_AGENT_MARKER", "INIT-1"
        ), "handoff", "init", "demo");
        assertExitZero(initRes, "handoff init");
        assertContains(Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8),
                "INIT-1", "handoff init debe actualizar handoff.md");

        CliResult showRes = runCli(home, "", Map.of(), "handoff", "show", "demo");
        assertExitZero(showRes, "handoff show");
        assertContains(showRes.stdout(), "INIT-1", "handoff show debe mostrar el handoff actual");

        CliResult compactRes = runCli(home, "s\n", Map.of(
                "FAKE_AGENT_MODE", "valid_handoff",
                "FAKE_AGENT_MARKER", "COMPACT-2"
        ), "handoff", "compact", "demo");
        assertExitZero(compactRes, "handoff compact");
        assertContains(Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8),
                "COMPACT-2", "handoff compact debe actualizar handoff.md");

        for (int i = 3; i <= 23; i++) {
            CliResult c = runCli(home, "s\n", Map.of(
                    "FAKE_AGENT_MODE", "valid_handoff",
                    "FAKE_AGENT_MARKER", "HIST-" + i
            ), "handoff", "compact", "demo");
            assertExitZero(c, "handoff compact #" + i);
        }

        List<Path> historyFiles = listFiles(home.resolve("repos/demo/history"));
        assertEquals(20, historyFiles.size(), "history/ debe conservar como maximo 20 versiones");

        CliResult histRes = runCli(home, "", Map.of(), "handoff", "history", "demo");
        assertExitZero(histRes, "handoff history");
        assertContains(histRes.stdout(), historyFiles.get(0).getFileName().toString(),
                "handoff history debe listar las versiones");
    }

    private static void test13_handoffLink(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        CliResult link1 = runCli(home, "", Map.of(), "handoff", "link", "demo");
        assertExitZero(link1, "handoff link #1");

        Path linkedFile = repo.resolve(".github/instructions/idefalso-handoff.instructions.md");
        assertTrue(Files.isRegularFile(linkedFile), "debe crear el fichero de instrucciones en el repo");
        String handoffContent = Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8);
        String linkedContent = Files.readString(linkedFile, StandardCharsets.UTF_8);
        assertContains(linkedContent, handoffContent, "el fichero enlazado debe contener el handoff");

        Path excludeFile = repo.resolve(".git/info/exclude");
        assertTrue(Files.isRegularFile(excludeFile), "debe existir .git/info/exclude");
        String excludeContent = Files.readString(excludeFile, StandardCharsets.UTF_8);
        assertContains(excludeContent, ".github/instructions/idefalso-handoff.instructions.md",
                ".git/info/exclude debe ignorar el fichero enlazado");

        CliResult link2 = runCli(home, "", Map.of(), "handoff", "link", "demo");
        assertExitZero(link2, "handoff link #2 (idempotente)");
        long occurrences = Files.readAllLines(excludeFile, StandardCharsets.UTF_8).stream()
                .filter(l -> l.trim().equals(".github/instructions/idefalso-handoff.instructions.md"))
                .count();
        assertEquals(1L, occurrences, ".git/info/exclude no debe duplicar la entrada");
    }

    private static void test14_compiledLauncherBuildsOnce(Path testDir) throws Exception {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return;
        }
        Path home = testDir.resolve("home");
        Files.createDirectories(home);

        Path copyDir = testDir.resolve("launcher-sh");
        Files.createDirectories(copyDir);
        Path ideSh = copyDir.resolve("ide.sh");
        Files.copy(WORKSPACE.resolve("ide.sh"), ideSh);
        ideSh.toFile().setExecutable(true);
        copyTree(WORKSPACE.resolve("src"), copyDir.resolve("src"));

        Path classesDir = copyDir.resolve("build/classes");
        Path ideClass = classesDir.resolve("ide/Ide.class");
        Path stamp = classesDir.resolve(".compiled");

        CliResult first = runProcess(home, "", Map.of(), ideSh.toString(), "repo", "list");
        assertExitZero(first, "ide.sh primera ejecucion");
        assertTrue(Files.isRegularFile(ideClass), "debe compilar build/classes/ide/Ide.class");
        assertTrue(Files.isRegularFile(stamp), "debe crear sello build/classes/.compiled");

        FileTime stamp1 = Files.getLastModifiedTime(stamp);
        Path jarFile = copyDir.resolve("build/idefalso.jar");
        Path cliAot = copyDir.resolve("build/ide-cli.aot");
        Path srvAot = copyDir.resolve("build/ide-serve.aot");
        assertTrue(Files.isRegularFile(jarFile), "debe crear build/idefalso.jar");
        assertTrue(Files.isRegularFile(cliAot), "debe crear build/ide-cli.aot");
        assertTrue(Files.isRegularFile(srvAot), "debe crear build/ide-serve.aot");
        FileTime aotStamp1 = Files.getLastModifiedTime(copyDir.resolve("build/.aot.stamp"));
        Thread.sleep(50);

        CliResult second = runProcess(home, "", Map.of(), ideSh.toString(), "repo", "list");
        assertExitZero(second, "ide.sh segunda ejecucion");
        FileTime stamp2 = Files.getLastModifiedTime(stamp);
        assertEquals(stamp1, stamp2, "la segunda ejecucion no debe recompilar");
        assertEquals(aotStamp1, Files.getLastModifiedTime(copyDir.resolve("build/.aot.stamp")),
                "la segunda ejecucion no debe regenerar AOT");

        FileTime oldStamp = FileTime.from(stamp1.toInstant().minusSeconds(10));
        Files.setLastModifiedTime(stamp, oldStamp);
        Path copiedIdeJava = copyDir.resolve("src/ide/Ide.java");
        Files.setLastModifiedTime(copiedIdeJava, FileTime.from(Instant.now()));

        CliResult third = runProcess(home, "", Map.of(), ideSh.toString(), "repo", "list");
        assertExitZero(third, "ide.sh tercera ejecucion tras touch en src/ide/Ide.java");
        FileTime stamp3 = Files.getLastModifiedTime(stamp);
        assertTrue(stamp3.compareTo(oldStamp) > 0, "debe recompilar cuando algun .java es mas nuevo que .compiled");
    }

    private static void test15_customEngineProfileFlagsOnly(Path testDir) throws Exception {
        Path homeA = testDir.resolve("homeA");
        Path repoA = createGitRepo(testDir.resolve("repoA"));
        setupFakeAgentHome(homeA, Map.of(
                "agent.args.base", "-p --no-session-persistence",
                "agent.args.readonly", "--tools Read,Glob",
                "agent.args.write", "--tools Read,Edit",
                "agent.flag.model", "--m",
                "agent.flag.effort", "--e",
                "agent.flag.agent", ""
        ));
        assertExitZero(runCli(homeA, "", Map.of(), "repo", "add", "demo", repoA.toString()), "repo add A");

        Path repoPropsA = homeA.resolve("repos/demo/repo.properties");
        Properties rpA = loadProps(repoPropsA);
        rpA.setProperty("agent", "mi-agente");
        saveProps(repoPropsA, rpA);

        CliResult resRo = runCli(homeA, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "t", "--model", "haiku", "--effort", "low", "--no-update");
        assertExitZero(resRo, "ask perfil custom readonly");
        String argsRo = extractLineValue(resRo.stdout(), "FAKE_ARGS:");
        assertEquals("-p|--no-session-persistence|--tools|Read,Glob|--m|haiku|--e|low", argsRo,
                "readonly solo debe llevar flags del perfil custom");

        CliResult resWr = runCli(homeA, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "t", "--model", "haiku", "--write", "--no-update");
        assertExitZero(resWr, "ask perfil custom write");
        String argsWr = extractLineValue(resWr.stdout(), "FAKE_ARGS:");
        assertEquals("-p|--no-session-persistence|--tools|Read,Edit|--m|haiku", argsWr,
                "write solo debe llevar flags write del perfil custom");

        // Caso B: todas las claves vacias -> FAKE_ARGS vacio
        Path homeB = testDir.resolve("homeB");
        Path repoB = createGitRepo(testDir.resolve("repoB"));
        setupFakeAgentHome(homeB, Map.of(
                "agent.args.base", "",
                "agent.args.readonly", "",
                "agent.args.write", "",
                "agent.flag.model", "",
                "agent.flag.effort", "",
                "agent.flag.agent", ""
        ));
        assertExitZero(runCli(homeB, "", Map.of(), "repo", "add", "demo", repoB.toString()), "repo add B");

        CliResult resEmpty = runCli(homeB, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "t", "--model", "x", "--effort", "y", "--no-update");
        assertExitZero(resEmpty, "ask con claves vacias");
        String argsEmpty = extractLineValue(resEmpty.stdout(), "FAKE_ARGS:");
        assertEquals("", argsEmpty, "con claves de flags vacias no debe pasar ningun flag");
    }

    private static void test16_threeInstructionLevels(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path globalFile = home.resolve("global.md");
        Path repoInstrFile = home.resolve("repos/demo/instrucciones.md");
        String globalText = "REGLA-GLOBAL-UNICA\nResponde en espanol.\n";
        String repoInstrText = "REGLA-REPO-UNICA\nUsa Java 25.\n";
        Files.writeString(globalFile, globalText, StandardCharsets.UTF_8);
        Files.writeString(repoInstrFile, repoInstrText, StandardCharsets.UTF_8);

        String originalHandoff = Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8);
        String task = "Tarea nivel 3";

        CliResult res = runCli(home, "s\n", Map.of(
                "FAKE_AGENT_MODES", "echo,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter.txt").toString()
        ), "ask", "demo", task);
        assertExitZero(res, "ask con 3 niveles");

        List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(2, runDirs.size(), "debe haber 2 runs (ask + handoff-update)");

        String askPrompt = Files.readString(runDirs.get(0).resolve("prompt.md"), StandardCharsets.UTF_8);
        int gIdx = askPrompt.indexOf("REGLA-GLOBAL-UNICA");
        int rIdx = askPrompt.indexOf("REGLA-REPO-UNICA");
        int hIdx = askPrompt.indexOf(originalHandoff.trim());
        int tIdx = askPrompt.indexOf(task);
        assertTrue(gIdx >= 0 && rIdx > gIdx && hIdx > rIdx && tIdx > hIdx,
                "Orden incorrecto en prompt ask: g=" + gIdx + " r=" + rIdx + " h=" + hIdx + " t=" + tIdx);

        String updatePrompt = Files.readString(runDirs.get(1).resolve("prompt.md"), StandardCharsets.UTF_8);
        int ugIdx = updatePrompt.indexOf("REGLA-GLOBAL-UNICA");
        int urIdx = updatePrompt.indexOf("REGLA-REPO-UNICA");
        int uhIdx = updatePrompt.indexOf(originalHandoff.trim());
        assertTrue(ugIdx >= 0 && urIdx > ugIdx && uhIdx > urIdx,
                "Orden incorrecto en prompt handoff-update: g=" + ugIdx + " r=" + urIdx + " h=" + uhIdx);

        assertEquals(globalText, Files.readString(globalFile, StandardCharsets.UTF_8),
                "global.md no debe modificarse nunca");
        assertEquals(repoInstrText, Files.readString(repoInstrFile, StandardCharsets.UTF_8),
                "instrucciones.md no debe modificarse nunca");
        assertTrue(!originalHandoff.equals(Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8)),
                "handoff.md si debe haberse actualizado");

        // Segundo home solo con global.md (sin instrucciones.md)
        Path homeOnlyGlobal = testDir.resolve("homeOnlyGlobal");
        Path repo2 = createGitRepo(testDir.resolve("repo2"));
        setupFakeAgentHome(homeOnlyGlobal, Map.of());
        assertExitZero(runCli(homeOnlyGlobal, "", Map.of(), "repo", "add", "demo", repo2.toString()), "repo add 2");
        Files.writeString(homeOnlyGlobal.resolve("global.md"), "SOLO-GLOBAL\n", StandardCharsets.UTF_8);
        CliResult res2 = runCli(homeOnlyGlobal, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Sin instrucciones de repo", "--no-update");
        assertExitZero(res2, "ask solo con global.md");
        String p2 = extractBetween(res2.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        assertTrue(p2.indexOf("SOLO-GLOBAL") >= 0 && p2.indexOf("SOLO-GLOBAL") < p2.indexOf("## Qué es"),
                "debe incluir global.md antes del handoff aunque falte instrucciones.md");
    }

    private static void test17_antiDirtyingPrompts(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        String handoff = Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8);
        CliResult res = runCli(home, "N\n", Map.of(
                "FAKE_AGENT_MODES", "echo,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter.txt").toString()
        ), "ask", "demo", "Apunta esta decision");
        assertExitZero(res, "ask con preambulo e higiene");

        List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(2, runDirs.size(), "debe haber 2 runs");

        String askPrompt = Files.readString(runDirs.get(0).resolve("prompt.md"), StandardCharsets.UTF_8);
        String preamble = "Esto es la memoria del repo. No la edites ni intentes escribirla: el sistema la actualiza al terminar";
        int pIdx = askPrompt.indexOf(preamble);
        int hIdx = askPrompt.indexOf(handoff.trim());
        assertTrue(pIdx >= 0 && pIdx < hIdx,
                "El prompt de ask debe incluir el preambulo antes del handoff.\nPrompt:\n" + askPrompt);

        String updatePrompt = Files.readString(runDirs.get(1).resolve("prompt.md"), StandardCharsets.UTF_8);
        String hygiene = "Registra solo hechos del repo, decisiones y tareas. No registres nada sobre el propio sistema ni sobre si el agente pudo escribir ficheros";
        assertContains(updatePrompt, hygiene,
                "El prompt de actualizacion debe incluir la regla de higiene");
    }

    private static void test18_demoFixtureNoNestedGit(Path testDir) {
        Path nestedGit = WORKSPACE.resolve("tests/fixtures/demo-repo/.git");
        assertTrue(!Files.exists(nestedGit),
                "El fixture tests/fixtures/demo-repo/.git no debe existir");
    }

    private static void test19_powershellLauncherRunsTwice(Path testDir) throws Exception {
        String pwshExe = findPwshExecutable();
        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; test19 omitido)");
            return;
        }
        Path home = testDir.resolve("home");
        Files.createDirectories(home);

        Path copyDir = testDir.resolve("launcher-ps1");
        Files.createDirectories(copyDir);
        Path idePs1 = copyDir.resolve("ide.ps1");
        Files.copy(WORKSPACE.resolve("ide.ps1"), idePs1);
        copyTree(WORKSPACE.resolve("src"), copyDir.resolve("src"));

        Path classesDir = copyDir.resolve("build/classes");
        Path stamp = classesDir.resolve(".compiled");

        CliResult first = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(first, "ide.ps1 primera ejecucion");
        assertTrue(Files.isRegularFile(classesDir.resolve("ide/Ide.class")),
                "debe compilar build/classes/ide/Ide.class");
        assertTrue(Files.isRegularFile(stamp), "debe crear sello build/classes/.compiled");

        FileTime stamp1 = Files.getLastModifiedTime(stamp);
        assertTrue(Files.isRegularFile(copyDir.resolve("build/idefalso.jar")), "ide.ps1 debe crear build/idefalso.jar");
        assertTrue(Files.isRegularFile(copyDir.resolve("build/ide-cli.aot")), "ide.ps1 debe crear build/ide-cli.aot");
        assertTrue(Files.isRegularFile(copyDir.resolve("build/ide-serve.aot")), "ide.ps1 debe crear build/ide-serve.aot");
        FileTime aotStamp1 = Files.getLastModifiedTime(copyDir.resolve("build/.aot.stamp"));
        Thread.sleep(50);

        CliResult second = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(second, "ide.ps1 segunda ejecucion");
        FileTime stamp2 = Files.getLastModifiedTime(stamp);
        assertEquals(stamp1, stamp2, "la segunda ejecucion de ide.ps1 no debe recompilar");
        assertEquals(aotStamp1, Files.getLastModifiedTime(copyDir.resolve("build/.aot.stamp")),
                "la segunda ejecucion de ide.ps1 no debe regenerar AOT");

        FileTime oldStamp = FileTime.from(stamp1.toInstant().minusSeconds(10));
        Files.setLastModifiedTime(stamp, oldStamp);
        Files.setLastModifiedTime(copyDir.resolve("src/ide/Ide.java"), FileTime.from(Instant.now()));

        CliResult third = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(third, "ide.ps1 tercera ejecucion tras touch en src/ide/Ide.java");
        FileTime stamp3 = Files.getLastModifiedTime(stamp);
        assertTrue(stamp3.compareTo(oldStamp) > 0, "ide.ps1 debe recompilar cuando un .java es mas nuevo");
    }

    private static String findPwshExecutable() {
        for (String candidate : List.of("pwsh", "powershell")) {
            try {
                Process p = new ProcessBuilder(candidate, "--version")
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
                if (p.waitFor() == 0) {
                    return candidate;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static void test20_twoBuildsQueueSequentially(Path testDir) throws Exception {
        skipIfExternalMaven();
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path logFile = testDir.resolve("builds.log");
        Path ready1 = testDir.resolve("b1.ready");
        writeTasks(home, "demo", ""
                + "b1.cmd=" + fakeTaskCmd("sleep", "1200", "--log-file", logFile.toString(), "--id", "b1", "--ready-file", ready1.toString()) + "\n"
                + "b1.kind=build\n"
                + "b2.cmd=" + fakeTaskCmd("sleep", "200", "--log-file", logFile.toString(), "--id", "b2") + "\n"
                + "b2.kind=build\n");

        AsyncCli first = startCliAsync(home, "", Map.of(), "run", "demo", "b1");
        try {
            waitForFile(ready1, first, 8000);
            String lockOwnerPid = Long.toString(first.pid());
            AsyncCli second = startCliAsync(home, "", Map.of(), "run", "demo", "b2");
            CliResult res2 = second.await(15_000);
            CliResult res1 = first.await(15_000);

            assertExitZero(res1, "build 1");
            assertExitZero(res2, "build 2");

            String combined2 = res2.stdout() + "\n" + res2.stderr();
            assertContains(combined2, "demo", "build 2 debe indicar el repo que ocupa el candado");
            assertContains(combined2, "b1", "build 2 debe indicar la tarea que ocupa el candado");
            assertContains(combined2, lockOwnerPid, "build 2 debe indicar el PID que ocupa el candado");

            List<String> lines = Files.readAllLines(logFile, StandardCharsets.UTF_8);
            long b1End = extractLogTimestamp(lines, "END b1 ");
            long b2Start = extractLogTimestamp(lines, "START b2 ");
            assertTrue(b2Start >= b1End,
                    "El segundo build debía empezar al terminar el primero: b1End=" + b1End + " b2Start=" + b2Start + "\nLog:\n" + lines);
        } finally {
            first.kill();
        }
    }

    private static void test21_noWaitFailsWhenLockHeld(Path testDir) throws Exception {
        skipIfExternalMaven();
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path ready1 = testDir.resolve("b1.ready");
        writeTasks(home, "demo", ""
                + "b1.cmd=" + fakeTaskCmd("sleep", "8000", "--ready-file", ready1.toString()) + "\n"
                + "b1.kind=build\n"
                + "b2.cmd=" + fakeTaskCmd("print", "--line", "NO_DEBERIA_CORRER") + "\n"
                + "b2.kind=build\n");

        AsyncCli first = startCliAsync(home, "", Map.of(), "run", "demo", "b1");
        try {
            waitForFile(ready1, first, 8000);
            String lockOwnerPid = Long.toString(first.pid());
            CliResult res2 = runCli(home, "", Map.of(), "run", "demo", "b2", "--no-wait");
            assertTrue(res2.exitCode() != 0, "--no-wait debe fallar si el candado está ocupado");
            assertTrue(res2.durationMs() < 3000, "--no-wait debe fallar rápido, tardó " + res2.durationMs() + " ms");

            String combined = res2.stdout() + "\n" + res2.stderr();
            assertContains(combined, "demo", "error --no-wait debe mencionar repo titular");
            assertContains(combined, "b1", "error --no-wait debe mencionar tarea titular");
            assertContains(combined, lockOwnerPid, "error --no-wait debe mencionar PID titular");
            assertNotContains(combined, "NO_DEBERIA_CORRER", "b2 no debía haberse ejecutado");
        } finally {
            runCli(home, "", Map.of(), "stop", "demo", "b1");
            first.kill();
        }
    }

    private static void test22_staleLockWithDeadPidRecovers(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Process shortProc = new ProcessBuilder(JAVA_EXE, "-cp", TEST_CLASSES.toString(), "FakeTask", "print")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        long deadPid = shortProc.pid();
        shortProc.waitFor();

        Path lockFile = home.resolve("jvm.lock");
        Properties stale = new Properties();
        stale.setProperty("pid", Long.toString(deadPid));
        stale.setProperty("repo", "viejo");
        stale.setProperty("task", "colgado");
        stale.setProperty("startedAt", Instant.now().minusSeconds(120).toString());
        saveProps(lockFile, stale);

        writeTasks(home, "demo", ""
                + "build.cmd=" + fakeTaskCmd("print", "--line", "RECOVERED_OK") + "\n"
                + "build.kind=build\n");

        CliResult res = runCli(home, "", Map.of(), "run", "demo", "build");
        assertExitZero(res, "build tras candado con PID muerto");
        assertContains(res.stdout(), "RECOVERED_OK", "el build debe ejecutarse tras recuperar candado");
        assertTrue(!Files.exists(lockFile), "jvm.lock debe quedar libre al terminar el build");
    }

    private static void test23_servicePortOccupied(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        int basePort = findTwoConsecutiveFreePorts();
        int freePortQ = findFreePortExcluding(basePort, basePort + 1);
        Path readyA = testDir.resolve("svcA.ready");
        Path readyB = testDir.resolve("svcB.ready");
        Path readyC = testDir.resolve("svcC.ready");

        writeTasks(home, "demo", ""
                + "svcA.cmd=" + fakeTaskCmd("listen", "{port}", "--ms", "20000", "--ready-file", readyA.toString()) + "\n"
                + "svcA.kind=service\n"
                + "svcA.port=" + basePort + "\n"
                + "svcB.cmd=" + fakeTaskCmd("listen", "{port}", "--ms", "20000", "--ready-file", readyB.toString()) + "\n"
                + "svcB.kind=service\n"
                + "svcB.port=" + basePort + "\n"
                + "svcC.cmd=" + fakeTaskCmd("listen", "{port}", "--ms", "20000", "--ready-file", readyC.toString()) + "\n"
                + "svcC.kind=service\n"
                + "svcC.port=" + freePortQ + "\n");

        AsyncCli procA = startCliAsync(home, "", Map.of(), "run", "demo", "svcA");
        AsyncCli procB = null;
        AsyncCli procC = null;
        try {
            String readyAText = waitForFile(readyA, procA, 8000).trim();
            String pidA = readyAText.split(":")[0];

            // (a) Puerto ocupado sin --port-auto y respuesta N -> falla diciendo quién lo ocupa y proponiendo siguiente libre
            CliResult resNo = runCli(home, "N\n", Map.of(), "run", "demo", "svcB");
            assertTrue(resNo.exitCode() != 0, "svcB sin --port-auto debe fallar si se rechaza");
            String msgNo = resNo.stdout() + "\n" + resNo.stderr();
            assertContains(msgNo, "demo", "debe indicar repo que ocupa el puerto");
            assertContains(msgNo, "svcA", "debe indicar tarea que ocupa el puerto");
            assertContains(msgNo, pidA, "debe indicar PID que ocupa el puerto");
            assertContains(msgNo, Integer.toString(basePort + 1), "debe proponer el siguiente puerto libre");

            // (b) Puerto ocupado con --port-auto -> usa el siguiente puerto libre y avisa de servicios activos
            procB = startCliAsync(home, "", Map.of(), "run", "demo", "svcB", "--port-auto");
            String readyBText = waitForFile(readyB, procB, 8000).trim();
            assertTrue(readyBText.endsWith(":" + (basePort + 1)),
                    "svcB con --port-auto debía escuchar en " + (basePort + 1) + " pero fue " + readyBText);

            // (c) Puerto libre distinto -> avisa de servicios activos (ahora 2: svcA y svcB)
            procC = startCliAsync(home, "", Map.of(), "run", "demo", "svcC");
            String readyCText = waitForFile(readyC, procC, 8000).trim();
            assertTrue(readyCText.endsWith(":" + freePortQ),
                    "svcC debía escuchar en " + freePortQ + " pero fue " + readyCText);

            runCli(home, "", Map.of(), "stop", "demo", "svcC");
            runCli(home, "", Map.of(), "stop", "demo", "svcB");
            runCli(home, "", Map.of(), "stop", "demo", "svcA");

            CliResult resB = procB.await(5000);
            CliResult resC = procC.await(5000);
            String msgB = resB.stdout() + "\n" + resB.stderr();
            assertContains(msgB, "svcA", "svcB debe avisar de svcA levantado");
            String msgC = resC.stdout() + "\n" + resC.stderr();
            assertContains(msgC, "svcA", "svcC debe avisar de svcA levantado");
            assertContains(msgC, "svcB", "svcC debe avisar de svcB levantado");
        } finally {
            runCli(home, "", Map.of(), "stop", "demo", "svcC");
            runCli(home, "", Map.of(), "stop", "demo", "svcB");
            runCli(home, "", Map.of(), "stop", "demo", "svcA");
            if (procC != null) procC.kill();
            if (procB != null) procB.kill();
            procA.kill();
        }
    }

    private static void test24_placeholderSubstitution(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        writeTasks(home, "demo", ""
                + "echo.cmd=" + fakeTaskCmd("print", "--port", "{port}", "--arg0", "{0}", "--arg1", "{1}") + "\n"
                + "echo.kind=plain\n"
                + "echo.port=9095\n");

        CliResult res = runCli(home, "", Map.of(), "run", "demo", "echo", "primero", "segundo con espacios");
        assertExitZero(res, "run echo placeholders");
        String argsLine = extractLineValue(res.stdout(), "ARGS:");
        assertEquals("print|--port|9095|--arg0|primero|--arg1|segundo con espacios", argsLine,
                "Sustitución de {0}, {1} y {port} incorrecta");
    }

    private static void test25_stepsStopsOnFirstFailure(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path m1 = testDir.resolve("m1.flag");
        Path m2 = testDir.resolve("m2.flag");
        Path m3 = testDir.resolve("m3.flag");
        writeTasks(home, "demo", ""
                + "s1.cmd=" + fakeTaskCmd("print", "--marker-file", m1.toString(), "--line", "STEP1_OK") + "\n"
                + "s2.cmd=" + fakeTaskCmd("fail", "3", "--marker-file", m2.toString(), "--msg", "FALLO_EN_S2") + "\n"
                + "s3.cmd=" + fakeTaskCmd("print", "--marker-file", m3.toString(), "--line", "STEP3_NO") + "\n"
                + "s4.cmd=" + fakeTaskCmd("print", "--line", "STEP4_OK") + "\n"
                + "check.steps=s1,s2,s3\n"
                + "good.steps=s1,s4\n");

        CliResult failRes = runCli(home, "", Map.of(), "run", "demo", "check");
        assertEquals(3, failRes.exitCode(), "steps debe devolver el código del primer paso fallido");
        assertTrue(Files.isRegularFile(m1), "s1 debía haberse ejecutado");
        assertTrue(Files.isRegularFile(m2), "s2 debía haberse ejecutado");
        assertTrue(!Files.exists(m3), "s3 NO debía haberse ejecutado tras fallar s2");

        CliResult okRes = runCli(home, "", Map.of(), "run", "demo", "good");
        assertExitZero(okRes, "steps sin fallos");
        assertContains(okRes.stdout(), "STEP1_OK", "good debe incluir salida de s1");
        assertContains(okRes.stdout(), "STEP4_OK", "good debe incluir salida de s4");
    }

    private static void test26_filterPreservesFullLog(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        writeTasks(home, "demo", ""
                + "noisy.cmd=" + fakeTaskCmd("print", "--line", "LINEA_UTIL_1", "--line", "NOISE_BASURA", "--line", "LINEA_UTIL_2") + "\n"
                + "noisy.filter=" + fakeTaskCmd("filter", "[FILTRADO]") + "\n");

        CliResult res = runCli(home, "", Map.of(), "run", "demo", "noisy");
        assertExitZero(res, "run con filter");
        assertContains(res.stdout(), "[FILTRADO] LINEA_UTIL_1", "stdout debe pasar por el filtro");
        assertContains(res.stdout(), "[FILTRADO] LINEA_UTIL_2", "stdout debe pasar por el filtro");
        assertNotContains(res.stdout(), "NOISE_BASURA", "stdout mostrado no debe incluir líneas filtradas");

        List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(1, runDirs.size(), "debe haber 1 run en runs/");
        String rawLog = Files.readString(runDirs.get(0).resolve("salida.txt"), StandardCharsets.UTF_8);
        assertContains(rawLog, "LINEA_UTIL_1", "el log debe guardar la salida completa");
        assertContains(rawLog, "NOISE_BASURA", "el log debe conservar las líneas que el filtro ocultó");
        assertContains(rawLog, "LINEA_UTIL_2", "el log debe guardar la salida completa");
        assertNotContains(rawLog, "[FILTRADO]", "el log no debe llevar las transformaciones del filtro");
    }

    private static void test27_stopKillsTaskAndDescendants(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path ready = testDir.resolve("spawn.ready");
        Path childPidFile = testDir.resolve("child.pid");
        writeTasks(home, "demo", ""
                + "hang.cmd=" + fakeTaskCmd("spawn_sleep", "30000", "--child-pid-file", childPidFile.toString(), "--ready-file", ready.toString()) + "\n"
                + "hang.kind=service\n");

        AsyncCli proc = startCliAsync(home, "", Map.of(), "run", "demo", "hang");
        try {
            long parentPid = Long.parseLong(waitForFile(ready, proc, 8000).trim());
            long childPid = Long.parseLong(waitForFile(childPidFile, proc, 8000).trim());

            CliResult stopRes = runCli(home, "", Map.of(), "stop", "demo", "hang");
            assertExitZero(stopRes, "stop debe salir con 0");

            waitUntilDead(parentPid, 2000);
            waitUntilDead(childPid, 2000);
            assertTrue(!isPidAlive(parentPid), "El proceso padre " + parentPid + " sigue vivo tras stop");
            assertTrue(!isPidAlive(childPid), "El proceso hijo " + childPid + " sigue vivo tras stop");
        } finally {
            proc.kill();
        }
    }

    private static void test28_psListsAll(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        int svcPort = findTwoConsecutiveFreePorts();
        Path bgReady = testDir.resolve("bg.ready");
        Path svcReady = testDir.resolve("svc.ready");
        Path extReady = testDir.resolve("ext.ready");

        writeTasks(home, "demo", ""
                + "bg.cmd=" + fakeTaskCmd("sleep", "30000", "--ready-file", bgReady.toString()) + "\n"
                + "bg.kind=plain\n"
                + "svc.cmd=" + fakeTaskCmd("listen", "{port}", "--ms", "30000", "--ready-file", svcReady.toString()) + "\n"
                + "svc.kind=service\n"
                + "svc.port=" + svcPort + "\n");

        AsyncCli bgCli = startCliAsync(home, "", Map.of(), "run", "demo", "bg");
        AsyncCli svcCli = startCliAsync(home, "", Map.of(), "run", "demo", "svc");
        Process externalJava = new ProcessBuilder(
                JAVA_EXE, "-cp", TEST_CLASSES.toString(), "FakeTask",
                "sleep", "30000", "--ready-file", extReady.toString(), "--tag", "AJENO_PS_TAG")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        try {
            String bgPid = waitForFile(bgReady, bgCli, 8000).trim();
            String svcPid = waitForFile(svcReady, svcCli, 8000).trim().split(":")[0];
            String extPid = waitForFile(extReady, 8000).trim();

            CliResult psRes = runCli(home, "", Map.of(), "ps");
            assertExitZero(psRes, "ide ps");
            String out = psRes.stdout();
            assertContains(out, "demo", "ps debe mostrar repo de tareas lanzadas");
            assertContains(out, "bg", "ps debe mostrar tarea bg");
            assertContains(out, bgPid, "ps debe mostrar PID de bg");
            assertContains(out, "svc", "ps debe mostrar servicio svc");
            assertContains(out, svcPid, "ps debe mostrar PID de svc");
            assertContains(out, Integer.toString(svcPort), "ps debe mostrar puerto de svc");
            assertContains(out, extPid, "ps debe mostrar PID de proceso Java ajeno");
            assertContains(out, "AJENO_PS_TAG", "ps debe mostrar comando del proceso Java ajeno");
        } finally {
            runCli(home, "", Map.of(), "stop", "demo", "bg");
            runCli(home, "", Map.of(), "stop", "demo", "svc");
            externalJava.destroyForcibly();
            bgCli.kill();
            svcCli.kill();
        }
    }

    private static void test29_repoJavaHomeReachesTask(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Path fakeJdk = testDir.resolve("fake-jdk-11");
        Files.createDirectories(fakeJdk.resolve("bin"));

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(),
                "repo", "add", "demo", repo.toString(), "--java-home", fakeJdk.toString()), "repo add");

        writeTasks(home, "demo", "jdkcheck.cmd=" + fakeTaskCmd("print") + "\n");
        CliResult res = runCli(home, "", Map.of(), "run", "demo", "jdkcheck");
        assertExitZero(res, "run jdkcheck");

        String receivedJavaHome = extractLineValue(res.stdout(), "JAVA_HOME:");
        String receivedPath = extractLineValue(res.stdout(), "PATH:");
        assertEquals(fakeJdk.toAbsolutePath().normalize().toString(), receivedJavaHome,
                "JAVA_HOME del repo debe llegar a la tarea");
        String expectedBin = fakeJdk.toAbsolutePath().normalize().resolve("bin") + File.pathSeparator;
        assertTrue(receivedPath.startsWith(expectedBin),
                "PATH de la tarea debe empezar por " + expectedBin + " pero fue " + receivedPath);
    }

    private static void test30_repoAddMavenDetection(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path fakeJdk21 = testDir.resolve("jdk-21");
        Files.createDirectories(fakeJdk21.resolve("bin"));
        setupFakeAgentHome(home, Map.of("jdk.21", fakeJdk21.toString()));

        Path repoA = createGitRepo(testDir.resolve("repoA"));
        Files.writeString(repoA.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.3.0</version>
                  </parent>
                  <groupId>com.example</groupId>
                  <artifactId>demo</artifactId>
                  <version>1.0.0</version>
                  <properties>
                    <maven.compiler.release>21</maven.compiler.release>
                  </properties>
                  <dependencies>
                    <dependency>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-starter-web</artifactId>
                    </dependency>
                  </dependencies>
                </project>
                """, StandardCharsets.UTF_8);
        Path resDirA = repoA.resolve("src/main/resources");
        Files.createDirectories(resDirA);
        Files.writeString(resDirA.resolve("application.yml"), """
                spring:
                  application:
                    name: demo
                server:
                  port: 8089
                """, StandardCharsets.UTF_8);

        CliResult addA = runCli(home, "", Map.of(), "repo", "add", "app1", repoA.toString());
        assertExitZero(addA, "repo add app1");
        assertContains(addA.stdout(), "21", "repo add debe mostrar versión Java detectada");
        assertContains(addA.stdout(), "8089", "repo add debe mostrar puerto Spring Boot detectado");

        Properties rpA = loadProps(home.resolve("repos/app1/repo.properties"));
        assertEquals(fakeJdk21.toAbsolutePath().normalize().toString(), rpA.getProperty("javaHome"),
                "repo add debe elegir jdk.21 de config.properties");

        Properties tpA = loadProps(home.resolve("repos/app1/tareas.properties"));
        assertEquals("build", tpA.getProperty("build.kind"), "debe generar build con kind=build");
        assertEquals("build", tpA.getProperty("test.kind"), "debe generar test con kind=build");
        assertEquals("service", tpA.getProperty("run.kind"), "debe generar run con kind=service");
        assertEquals("8089", tpA.getProperty("run.port"), "debe configurar run.port=8089");

        CliResult tasksRes = runCli(home, "", Map.of(), "tasks", "app1");
        assertExitZero(tasksRes, "tasks app1");
        assertContains(tasksRes.stdout(), "build", "tasks debe listar build");
        assertContains(tasksRes.stdout(), "test", "tasks debe listar test");
        assertContains(tasksRes.stdout(), "run", "tasks debe listar run");

        // Repo B con tareas.properties preexistente: no debe pisarlo
        Path repoB = createGitRepo(testDir.resolve("repoB"));
        Files.writeString(repoB.resolve("pom.xml"), """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <properties><java.version>21</java.version></properties>
                </project>
                """, StandardCharsets.UTF_8);
        Path existingTasks = home.resolve("repos/app2/tareas.properties");
        Files.createDirectories(existingTasks.getParent());
        String customContent = "custom.cmd=echo KEEP\n";
        Files.writeString(existingTasks, customContent, StandardCharsets.UTF_8);

        CliResult addB = runCli(home, "", Map.of(), "repo", "add", "app2", repoB.toString());
        assertExitZero(addB, "repo add app2 con tareas.properties existente");
        assertEquals(customContent, Files.readString(existingTasks, StandardCharsets.UTF_8),
                "repo add NO debe pisar un tareas.properties ya existente");
    }

    private static void test31_taskEnvDefaultArgsAndDir(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Path submod = repo.resolve("submod");
        Files.createDirectories(submod);

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        writeTasks(home, "demo", ""
                + "sub.cmd=" + fakeTaskCmd("print", "--env", "SPRING_PROFILES_ACTIVE", "--env", "APP_MODE", "--arg0", "{0}", "--arg1", "{1}") + "\n"
                + "sub.dir=submod\n"
                + "sub.args.default=def0 \"def 1\"\n"
                + "sub.env.SPRING_PROFILES_ACTIVE=staging\n"
                + "sub.env.APP_MODE=fast\n");

        CliResult resDefault = runCli(home, "", Map.of(), "run", "demo", "sub");
        assertExitZero(resDefault, "run sub con args.default");
        assertEquals(submod.toAbsolutePath().normalize().toString(),
                extractLineValue(resDefault.stdout(), "CWD:"), "dir debe cambiar el directorio de trabajo");
        assertContains(resDefault.stdout(), "ENV:SPRING_PROFILES_ACTIVE=staging", "debe llegar env SPRING_PROFILES_ACTIVE");
        assertContains(resDefault.stdout(), "ENV:APP_MODE=fast", "debe llegar env APP_MODE");
        assertEquals("print|--env|SPRING_PROFILES_ACTIVE|--env|APP_MODE|--arg0|def0|--arg1|def 1",
                extractLineValue(resDefault.stdout(), "ARGS:"), "debe aplicar args.default");

        CliResult resOverride = runCli(home, "", Map.of(), "run", "demo", "sub", "custom0");
        assertExitZero(resOverride, "run sub con override parcial");
        assertEquals("print|--env|SPRING_PROFILES_ACTIVE|--env|APP_MODE|--arg0|custom0|--arg1|def 1",
                extractLineValue(resOverride.stdout(), "ARGS:"), "arg CLI debe sobrescribir {0} manteniendo default en {1}");
    }

    private static void test32_externalMavenMakesBuildWait(Path testDir) throws Exception {
        skipIfExternalMaven();
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path extReady = testDir.resolve("ext.ready");
        Path extEnd = testDir.resolve("ext.end");
        Path buildStart = testDir.resolve("build.start");

        writeTasks(home, "demo", ""
                + "build.cmd=" + fakeTaskCmd("sleep", "100", "--start-file", buildStart.toString()) + "\n"
                + "build.kind=build\n");

        Process externalMvn = new ProcessBuilder(
                JAVA_EXE, "-cp", TEST_CLASSES.toString(), "FakeTask",
                "sleep", "1500", "--ready-file", extReady.toString(), "--end-file", extEnd.toString(),
                "--tag", "org.codehaus.plexus.classworlds.launcher.Launcher")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        try {
            String extPid = waitForFile(extReady, 8000).trim();

            CliResult noWaitRes = runCli(home, "", Map.of(), "run", "demo", "build", "--no-wait");
            assertTrue(noWaitRes.exitCode() != 0, "--no-wait debe fallar ante Maven externo");
            String noWaitMsg = noWaitRes.stdout() + "\n" + noWaitRes.stderr();
            assertContains(noWaitMsg, extPid, "debe indicar el PID del Maven externo");

            CliResult waitRes = runCli(home, "", Map.of(), "run", "demo", "build");
            assertExitZero(waitRes, "build tras esperar Maven externo");
            String waitMsg = waitRes.stdout() + "\n" + waitRes.stderr();
            assertContains(waitMsg, extPid, "debe avisar del PID del Maven externo antes de esperar");

            long extEndMs = Long.parseLong(waitForFile(extEnd, 5000).trim());
            long buildStartMs = Long.parseLong(waitForFile(buildStart, 5000).trim());
            assertTrue(buildStartMs >= extEndMs,
                    "El build debía empezar tras acabar el Maven externo: extEnd=" + extEndMs + " buildStart=" + buildStartMs);
        } finally {
            externalMvn.destroyForcibly();
        }
    }

    private static void test33_promptBlocksOrderWithChat(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Files.writeString(home.resolve("global.md"), "REGLA-GLOBAL-21\n", StandardCharsets.UTF_8);
        Files.writeString(home.resolve("repos/demo/instrucciones.md"), "REGLA-REPO-21\n", StandardCharsets.UTF_8);
        String handoff = Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8);

        CliResult turn1 = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "reply",
                "FAKE_AGENT_REPLY", "RESPUESTA-TURNO-1"
        ), "ask", "demo", "PREGUNTA-TURNO-1", "--no-update");
        assertExitZero(turn1, "ask turno 1");

        CliResult turn2 = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "TAREA-TURNO-2", "--no-update");
        assertExitZero(turn2, "ask turno 2");

        String prompt = extractBetween(turn2.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        String preamble = "Esto es la memoria del repo. No la edites ni intentes escribirla: el sistema la actualiza al terminar";

        int pIdx = prompt.indexOf(preamble);
        int gIdx = prompt.indexOf("REGLA-GLOBAL-21");
        int rIdx = prompt.indexOf("REGLA-REPO-21");
        int hIdx = prompt.indexOf(handoff.trim());
        int q1Idx = prompt.indexOf("PREGUNTA-TURNO-1");
        int a1Idx = prompt.indexOf("RESPUESTA-TURNO-1");
        int t2Idx = prompt.indexOf("TAREA-TURNO-2");

        assertTrue(pIdx >= 0 && gIdx > pIdx && rIdx > gIdx && hIdx > rIdx
                        && q1Idx > hIdx && a1Idx > q1Idx && t2Idx > a1Idx,
                "Orden incorrecto de bloques en prompt:\n"
                        + "p=" + pIdx + " g=" + gIdx + " r=" + rIdx + " h=" + hIdx
                        + " q1=" + q1Idx + " a1=" + a1Idx + " t2=" + t2Idx + "\nPrompt:\n" + prompt);
    }

    private static void test34_chatHistoryTrimsToConfiguredTurns(Path testDir) throws Exception {
        // Caso A: chat.turns=3
        Path homeA = testDir.resolve("homeA");
        Path repoA = createGitRepo(testDir.resolve("repoA"));
        setupFakeAgentHome(homeA, Map.of("chat.turns", "3"));
        assertExitZero(runCli(homeA, "", Map.of(), "repo", "add", "demo", repoA.toString()), "repo add A");

        for (int i = 1; i <= 5; i++) {
            CliResult res = runCli(homeA, "", Map.of(
                    "FAKE_AGENT_MODE", "reply",
                    "FAKE_AGENT_REPLY", "RESP-" + i
            ), "ask", "demo", "TURNO-" + i, "--no-update");
            assertExitZero(res, "ask turno " + i);
        }

        Path chatFileA = homeA.resolve("repos/demo/chat.md");
        assertTrue(Files.isRegularFile(chatFileA), "debe existir chat.md");
        String chatAfter5 = Files.readString(chatFileA, StandardCharsets.UTF_8);
        assertNotContains(chatAfter5, "TURNO-1", "debe haber borrado TURNO-1");
        assertNotContains(chatAfter5, "RESP-1", "debe haber borrado RESP-1");
        assertNotContains(chatAfter5, "TURNO-2", "debe haber borrado TURNO-2");
        assertNotContains(chatAfter5, "RESP-2", "debe haber borrado RESP-2");
        for (int i = 3; i <= 5; i++) {
            assertContains(chatAfter5, "TURNO-" + i, "debe conservar TURNO-" + i);
            assertContains(chatAfter5, "RESP-" + i, "debe conservar RESP-" + i);
        }
        assertTrue(chatAfter5.indexOf("TURNO-3") < chatAfter5.indexOf("TURNO-4")
                && chatAfter5.indexOf("TURNO-4") < chatAfter5.indexOf("TURNO-5"),
                "los turnos en chat.md deben conservar su orden cronológico");

        CliResult turn6 = runCli(homeA, "", Map.of(
                "FAKE_AGENT_MODE", "reply",
                "FAKE_AGENT_REPLY", "RESP-6"
        ), "ask", "demo", "TURNO-6", "--no-update");
        assertExitZero(turn6, "ask turno 6");
        List<Path> runsA = listDirs(homeA.resolve("repos/demo/runs"));
        String prompt6 = Files.readString(runsA.get(runsA.size() - 1).resolve("prompt.md"), StandardCharsets.UTF_8);
        assertNotContains(prompt6, "TURNO-1", "prompt 6 no debe incluir TURNO-1");
        assertNotContains(prompt6, "TURNO-2", "prompt 6 no debe incluir TURNO-2");
        assertContains(prompt6, "TURNO-3", "prompt 6 debe incluir TURNO-3");
        assertContains(prompt6, "TURNO-5", "prompt 6 debe incluir TURNO-5");

        String chatAfter6 = Files.readString(chatFileA, StandardCharsets.UTF_8);
        assertNotContains(chatAfter6, "TURNO-3", "tras el turno 6 debe descartar TURNO-3");
        assertNotContains(chatAfter6, "RESP-3", "tras el turno 6 debe descartar RESP-3");
        assertContains(chatAfter6, "TURNO-4", "debe conservar TURNO-4");
        assertContains(chatAfter6, "TURNO-6", "debe conservar TURNO-6");
        assertContains(chatAfter6, "RESP-6", "debe conservar RESP-6");

        // Caso B: valor por defecto chat.turns=6
        Path homeDefaultCfg = testDir.resolve("homeDefaultCfg");
        Path repoDefaultCfg = createGitRepo(testDir.resolve("repoDefaultCfg"));
        assertExitZero(runCli(homeDefaultCfg, "", Map.of(), "repo", "add", "demo", repoDefaultCfg.toString()),
                "repo add home limpio");
        Properties freshCfg = loadProps(homeDefaultCfg.resolve("config.properties"));
        assertEquals("6", freshCfg.getProperty("chat.turns"),
                "config.properties inicializado debe guardar chat.turns=6");

        Path homeB = testDir.resolve("homeB");
        Path repoB = createGitRepo(testDir.resolve("repoB"));
        setupFakeAgentHome(homeB, Map.of());
        assertExitZero(runCli(homeB, "", Map.of(), "repo", "add", "demo", repoB.toString()), "repo add B");

        for (int i = 1; i <= 7; i++) {
            CliResult res = runCli(homeB, "", Map.of(
                    "FAKE_AGENT_MODE", "reply",
                    "FAKE_AGENT_REPLY", "DEF-R-" + i
            ), "ask", "demo", "DEF-" + i, "--no-update");
            assertExitZero(res, "ask defecto " + i);
        }
        String chatB = Files.readString(homeB.resolve("repos/demo/chat.md"), StandardCharsets.UTF_8);
        assertNotContains(chatB, "DEF-1\n", "con chat.turns=6 debe descartar DEF-1 al llegar al 7");
        assertNotContains(chatB, "DEF-R-1", "con chat.turns=6 debe descartar DEF-R-1");
        for (int i = 2; i <= 7; i++) {
            assertContains(chatB, "DEF-" + i, "debe conservar DEF-" + i);
            assertContains(chatB, "DEF-R-" + i, "debe conservar DEF-R-" + i);
        }
    }

    private static void test35_chatNewArchivesAndClearsChat(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "reply", "FAKE_AGENT_REPLY", "R-1"),
                "ask", "demo", "ANTES-1", "--no-update"), "ask 1");
        assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "reply", "FAKE_AGENT_REPLY", "R-2"),
                "ask", "demo", "ANTES-2", "--no-update"), "ask 2");

        Path chatFile = home.resolve("repos/demo/chat.md");
        String chatBefore = Files.readString(chatFile, StandardCharsets.UTF_8);
        assertContains(chatBefore, "ANTES-1", "chat.md previo debe contener ANTES-1");
        assertContains(chatBefore, "ANTES-2", "chat.md previo debe contener ANTES-2");

        CliResult newRes = runCli(home, "", Map.of(), "chat", "new", "demo");
        assertExitZero(newRes, "chat new demo");

        String chatAfter = Files.readString(chatFile, StandardCharsets.UTF_8);
        assertTrue(chatAfter.isBlank(), "chat.md debe quedar vacío tras chat new");

        List<Path> historyFiles = listFiles(home.resolve("repos/demo/history"));
        List<Path> archivedChats = historyFiles.stream()
                .filter(p -> p.getFileName().toString().startsWith("chat-"))
                .toList();
        assertEquals(1, archivedChats.size(), "debe haber 1 conversación archivada en history/");
        assertEquals(chatBefore, Files.readString(archivedChats.get(0), StandardCharsets.UTF_8),
                "el archivo en history/ debe conservar íntegra la conversación anterior");

        CliResult afterNewAsk = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "DESPUES-1", "--no-update");
        assertExitZero(afterNewAsk, "ask tras chat new");
        String promptAfter = extractBetween(afterNewAsk.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        assertNotContains(promptAfter, "ANTES-1", "la nueva conversación no debe arrastrar ANTES-1");
        assertNotContains(promptAfter, "ANTES-2", "la nueva conversación no debe arrastrar ANTES-2");

        CliResult handoffHist = runCli(home, "", Map.of(), "handoff", "history", "demo");
        assertExitZero(handoffHist, "handoff history demo");
        assertNotContains(handoffHist.stdout(), archivedChats.get(0).getFileName().toString(),
                "handoff history no debe mezclar archivos chat-*.md");
    }

    private static void test36_detectRepoFromSubfolderAndErrorOutside(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Path subDir = repo.resolve("src/main/java/pkg");
        Files.createDirectories(subDir);
        Path prefixSibling = testDir.resolve("repo-src-extra");
        Files.createDirectories(prefixSibling);
        Path outsideDir = testDir.resolve("fuera");
        Files.createDirectories(outsideDir);

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        writeTasks(home, "demo", "hola.cmd=" + fakeTaskCmd("print", "--arg0", "{0}") + "\n");

        CliResult askSub = runCliInDir(subDir, home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "Consulta sin id", "--no-update");
        assertExitZero(askSub, "ask desde subcarpeta");
        assertEquals(repo.toRealPath().toString(),
                Path.of(extractLineValue(askSub.stdout(), "FAKE_CWD:")).toRealPath().toString(),
                "el CWD del agente debe ser la raíz del repo detectado");
        assertContains(askSub.stdout(), "Repositorio: demo", "el prompt debe llevar el handoff de demo");

        CliResult tasksSub = runCliInDir(subDir, home, "", Map.of(), "tasks");
        assertExitZero(tasksSub, "tasks desde subcarpeta");
        assertContains(tasksSub.stdout(), "hola", "tasks sin id debe listar tareas de demo");

        CliResult handoffSub = runCliInDir(subDir, home, "", Map.of(), "handoff", "show");
        assertExitZero(handoffSub, "handoff show desde subcarpeta");
        assertContains(handoffSub.stdout(), "## Qué es", "handoff show sin id debe mostrar el handoff");
        assertContains(handoffSub.stdout(), "demo", "handoff show sin id debe ser del repo demo");

        CliResult runSub = runCliInDir(subDir, home, "", Map.of(), "run", "hola", "mundo");
        assertExitZero(runSub, "run desde subcarpeta");
        assertContains(runSub.stdout(), "--arg0|mundo", "run sin id debe pasar argumentos a la tarea");

        CliResult chatNewSub = runCliInDir(subDir, home, "", Map.of(), "chat", "new");
        assertExitZero(chatNewSub, "chat new desde subcarpeta");
        assertTrue(Files.readString(home.resolve("repos/demo/chat.md"), StandardCharsets.UTF_8).isBlank(),
                "chat new sin id debe limpiar chat.md");
        assertEquals(1L, listFiles(home.resolve("repos/demo/history")).stream()
                .filter(p -> p.getFileName().toString().startsWith("chat-"))
                .count(), "chat new sin id debe archivar el chat previo");

        for (Path badDir : List.of(outsideDir, prefixSibling)) {
            List<String[]> cmds = List.of(
                    new String[]{"ask", "Fuera", "--no-update"},
                    new String[]{"tasks"},
                    new String[]{"handoff", "show"},
                    new String[]{"run", "hola"},
                    new String[]{"chat", "new"}
            );
            for (String[] cmd : cmds) {
                CliResult bad = runCliInDir(badDir, home, "", Map.of(), cmd);
                assertTrue(bad.exitCode() != 0,
                        String.join(" ", cmd) + " debía fallar en " + badDir);
                assertTrue(!bad.stderr().isBlank(),
                        String.join(" ", cmd) + " debía dar un mensaje claro en stderr en " + badDir);
                String errLower = bad.stderr().toLowerCase(Locale.ROOT);
                assertTrue(errLower.contains("repo"),
                        "El error fuera de repo debe mencionar 'repo': " + bad.stderr());
            }
        }
    }

    private static void test37_secretRedactorFiltersAllTypesAndPreservesCleanText(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        String jwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U";
        String bearerSecret = "super-secret-bearer-token-999";
        String pwdSecret = "MyS3cr3tPass!";
        String awsAccessId = "AKIAIOSFODNN7EXAMPLE";
        String awsSecretKey = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";
        String pemBody = "MIIEowIBAAKCAQEAtestkeydata";
        String ip10 = "10.20.30.40";
        String ip172 = "172.16.5.9";
        String ip192 = "192.168.1.55";

        String dirtyInput = ""
                + "Revisa estos logs:\n"
                + "JWT: " + jwt + "\n"
                + "Authorization: Bearer " + bearerSecret + "\n"
                + "spring.datasource.password=" + pwdSecret + "\n"
                + "aws_access_key_id=" + awsAccessId + "\n"
                + "aws_secret_access_key=" + awsSecretKey + "\n"
                + "-----BEGIN RSA PRIVATE KEY-----\n"
                + pemBody + "\n"
                + "-----END RSA PRIVATE KEY-----\n"
                + "Nodos internos: " + ip10 + ", " + ip172 + " y " + ip192 + ".\n";

        CliResult dirtyRes = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", dirtyInput, "--no-update");
        assertExitZero(dirtyRes, "ask con secretos");

        assertContains(dirtyRes.stderr(), "9", "stderr debe avisar cuántos secretos ha cambiado (9)");
        String dirtyPrompt = extractBetween(dirtyRes.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(1, runDirs.size(), "debe haber 1 run tras el ask con secretos");
        String savedPrompt = Files.readString(runDirs.get(0).resolve("prompt.md"), StandardCharsets.UTF_8);
        String savedChat = Files.readString(home.resolve("repos/demo/chat.md"), StandardCharsets.UTF_8);

        for (String text : List.of(dirtyPrompt, savedPrompt, savedChat)) {
            assertNotContains(text, jwt, "el JWT no debe enviarse ni guardarse");
            assertNotContains(text, bearerSecret, "el token Authorization no debe enviarse ni guardarse");
            assertNotContains(text, pwdSecret, "la contraseña no debe enviarse ni guardarse");
            assertNotContains(text, awsAccessId, "el AWS Access Key ID no debe enviarse ni guardarse");
            assertNotContains(text, awsSecretKey, "el AWS Secret Key no debe enviarse ni guardarse");
            assertNotContains(text, pemBody, "la clave privada PEM no debe enviarse ni guardarse");
            assertNotContains(text, ip10, "la IP 10.x no debe enviarse ni guardarse");
            assertNotContains(text, ip172, "la IP 172.16-31.x no debe enviarse ni guardarse");
            assertNotContains(text, ip192, "la IP 192.168.x no debe enviarse ni guardarse");
        }

        assertContains(dirtyPrompt, "[REDACTED_JWT]", "debe incluir marcador JWT");
        assertContains(dirtyPrompt, "Authorization: Bearer [REDACTED_BEARER]", "debe incluir marcador BEARER en Authorization: Bearer");
        assertContains(dirtyPrompt, "[REDACTED_PASSWORD]", "debe incluir marcador PASSWORD");
        assertContains(dirtyPrompt, "[REDACTED_AWS_KEY]", "debe incluir marcador AWS_KEY");
        assertContains(dirtyPrompt, "[REDACTED_PRIVATE_KEY]", "debe incluir marcador PRIVATE_KEY");
        assertContains(dirtyPrompt, "[REDACTED_PRIVATE_IP]", "debe incluir marcador PRIVATE_IP");

        assertExitZero(runCli(home, "", Map.of(), "chat", "new", "demo"), "chat new antes de texto limpio");
        String cleanInput = "Analiza com.example.PricingService: if (password == null) usa version v10.1.2.3, DNS 8.8.8.8, red 172.32.0.1 y localhost 127.0.0.1.";
        CliResult cleanRes = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", cleanInput, "--no-update");
        assertExitZero(cleanRes, "ask sin secretos");
        assertNotContains(cleanRes.stderr(), "secret", "no debe avisar de secretos cuando no los hay");
        String cleanPrompt = extractBetween(cleanRes.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        assertContains(cleanPrompt, cleanInput, "un texto sin secretos no debe cambiar");
        assertNotContains(cleanPrompt, "[REDACTED_", "un texto sin secretos no debe contener marcadores REDACTED");
    }

    private static void test38_processInspectorCache(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "process_cache");
        assertExitZero(res, "UnitChecks process_cache");
    }

    private static void test39_netstatParseEnEs(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "netstat_parse");
        assertExitZero(res, "UnitChecks netstat_parse");
    }

    private static void test40_externalProcessFloodAndTimeout(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "external_process", JAVA_EXE, TEST_CLASSES.toString(), testDir.toString());
        assertExitZero(res, "UnitChecks external_process");
    }

    private static void test41_agentReplyRedacted(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        String jwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U";
        String pwd = "SecretFromAgent99!";
        String agentReply = "Encontre token " + jwt + " y password=" + pwd + " en la traza.";

        CliResult res = runCli(home, "N\n", Map.of(
                "FAKE_AGENT_MODES", "reply,valid_handoff",
                "FAKE_AGENT_REPLY", agentReply,
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter.txt").toString()
        ), "ask", "demo", "Analiza respuesta", "--write");
        assertExitZero(res, "ask con secretos en respuesta");

        // En pantalla se ve entera
        assertContains(res.stdout(), jwt, "stdout debe mostrar la respuesta completa en pantalla");
        assertContains(res.stdout(), pwd, "stdout debe mostrar la respuesta completa en pantalla");

        // En chat.md y en el prompt de handoff-update NO deben quedar secretos
        String chat = Files.readString(home.resolve("repos/demo/chat.md"), StandardCharsets.UTF_8);
        assertNotContains(chat, jwt, "chat.md no debe guardar JWT de la respuesta");
        assertNotContains(chat, pwd, "chat.md no debe guardar password de la respuesta");
        assertContains(chat, "[REDACTED_JWT]", "chat.md debe redactar JWT");
        assertContains(chat, "[REDACTED_PASSWORD]", "chat.md debe redactar password");

        List<Path> runs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(2, runs.size(), "debe haber 2 runs (ask + handoff-update)");
        String updatePrompt = Files.readString(runs.get(1).resolve("prompt.md"), StandardCharsets.UTF_8);
        assertNotContains(updatePrompt, jwt, "handoff-update prompt no debe recibir JWT");
        assertNotContains(updatePrompt, pwd, "handoff-update prompt no debe recibir password");
        assertContains(updatePrompt, "[REDACTED_JWT]", "handoff-update prompt debe recibir [REDACTED_JWT]");
        assertContains(updatePrompt, "[REDACTED_PASSWORD]", "handoff-update prompt debe recibir [REDACTED_PASSWORD]");

        CliResult nextAsk = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Siguiente turno", "--no-update");
        assertExitZero(nextAsk, "siguiente ask");
        String nextPrompt = extractBetween(nextAsk.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        assertNotContains(nextPrompt, jwt, "turnos siguientes no deben reenviar JWT");
        assertNotContains(nextPrompt, pwd, "turnos siguientes no deben reenviar password");
    }

    private static void test42_atomicTempFiles(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path repoMetaDir = home.resolve("repos/demo");
        Path oldChatTmp = repoMetaDir.resolve("chat.md.tmp");
        Path oldHandoffTmp = repoMetaDir.resolve("handoff.md.tmp");
        Path oldProposed = repoMetaDir.resolve("handoff.proposed.md");
        Files.writeString(oldChatTmp, "SENTINEL-CHAT-TMP", StandardCharsets.UTF_8);
        Files.writeString(oldHandoffTmp, "SENTINEL-HANDOFF-TMP", StandardCharsets.UTF_8);
        Files.writeString(oldProposed, "SENTINEL-PROPOSED-TMP", StandardCharsets.UTF_8);

        CliResult res = runCli(home, "s\n", Map.of(
                "FAKE_AGENT_MODES", "reply,valid_handoff",
                "FAKE_AGENT_REPLY", "OK-ATOMIC",
                "FAKE_AGENT_MARKER", "ATOMIC-OK",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter.txt").toString()
        ), "ask", "demo", "Guardar con temporales", "--write");
        assertExitZero(res, "ask con temporales preexistentes");

        assertContains(Files.readString(repoMetaDir.resolve("chat.md"), StandardCharsets.UTF_8),
                "OK-ATOMIC", "chat.md debe haberse guardado");
        assertContains(Files.readString(repoMetaDir.resolve("handoff.md"), StandardCharsets.UTF_8),
                "ATOMIC-OK", "handoff.md debe haberse actualizado");

        assertEquals("SENTINEL-CHAT-TMP", Files.readString(oldChatTmp, StandardCharsets.UTF_8),
                "chat.md.tmp ajeno no debe haberse pisado ni borrado");
        assertEquals("SENTINEL-HANDOFF-TMP", Files.readString(oldHandoffTmp, StandardCharsets.UTF_8),
                "handoff.md.tmp ajeno no debe haberse pisado ni borrado");
        assertEquals("SENTINEL-PROPOSED-TMP", Files.readString(oldProposed, StandardCharsets.UTF_8),
                "handoff.proposed.md ajeno no debe haberse pisado ni borrado");
    }

    private static void test43_fiveMbStreamingUnder96m(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        int fiveMb = 5 * 1024 * 1024;
        CliResult res = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "emit_bytes",
                "FAKE_AGENT_EMIT_BYTES", Integer.toString(fiveMb)
        ), "ask", "demo", "Salida grande", "--no-update");
        assertExitZero(res, "ask con 5 MB bajo -Xmx96m");

        assertTrue(res.stderr().toLowerCase(Locale.ROOT).contains("recort"),
                "stderr debe avisar que se recorto la salida en memoria: " + res.stderr());
        assertTrue(res.stdout().getBytes(StandardCharsets.UTF_8).length <= 2 * 1024 * 1024 + 64,
                "stdout retenido en memoria debe estar acotado a <= 2 MB");

        List<Path> runs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(1, runs.size(), "debe haber 1 run");
        Path stdoutLog = runs.get(0).resolve("stdout.log");
        assertTrue(Files.isRegularFile(stdoutLog), "debe existir runs/<run>/stdout.log");
        assertEquals((long) fiveMb, Files.size(stdoutLog), "stdout.log debe guardar los 5 MB completos");
    }

    private static void test44_handoffUpdatePolicyAndEffort(Path testDir) throws Exception {
        // Caso A: auto (default) en solo lectura sin cambios -> 1 llamada
        Path homeA = testDir.resolve("homeA");
        Path repoA = createGitRepo(testDir.resolve("repoA"));
        setupFakeAgentHome(homeA, Map.of());
        assertExitZero(runCli(homeA, "", Map.of(), "repo", "add", "demo", repoA.toString()), "repo add A");

        Path counterA = testDir.resolve("counterA.txt");
        CliResult roRes = runCli(homeA, "", Map.of(
                "FAKE_AGENT_MODE", "reply",
                "FAKE_AGENT_COUNTER_FILE", counterA.toString()
        ), "ask", "demo", "Solo consulta");
        assertExitZero(roRes, "ask readonly auto");
        assertEquals("1", Files.readString(counterA, StandardCharsets.UTF_8).trim(),
                "ask readonly sin cambios debe llamar al agente 1 sola vez");
        assertEquals(1, listDirs(homeA.resolve("repos/demo/runs")).size(), "solo 1 run en readonly");

        // Caso B: --write con cambios en el repo -> 2 llamadas; ademas handoff.effort vacio no hereda --effort high
        Path homeB = testDir.resolve("homeB");
        Path repoB = createGitRepo(testDir.resolve("repoB"));
        setupFakeAgentHome(homeB, Map.of(
                "handoff.model", "barato-handoff",
                "handoff.effort", ""
        ));
        assertExitZero(runCli(homeB, "", Map.of(), "repo", "add", "demo", repoB.toString()), "repo add B");

        Path counterB = testDir.resolve("counterB.txt");
        Path logB = testDir.resolve("agentB.log");
        CliResult wrRes = runCli(homeB, "s\n", Map.of(
                "FAKE_AGENT_MODES", "touch_repo_file,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", counterB.toString(),
                "FAKE_AGENT_LOG_FILE", logB.toString(),
                "FAKE_AGENT_MARKER", "AUTO-WRITE-OK"
        ), "ask", "demo", "Editar README", "--write", "--effort", "high");
        assertExitZero(wrRes, "ask --write con cambios");
        assertEquals("2", Files.readString(counterB, StandardCharsets.UTF_8).trim(),
                "ask --write con cambios debe llamar 2 veces");
        assertContains(Files.readString(homeB.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8),
                "AUTO-WRITE-OK", "handoff debe actualizarse");

        String agentLog = Files.readString(logB, StandardCharsets.UTF_8);
        String[] entries = agentLog.split("---\n");
        assertTrue(entries.length >= 2, "debe haber 2 entradas en agentB.log");
        assertContains(entries[0], "--reasoning-effort|high", "la llamada ask debe llevar --effort high");
        assertContains(entries[1], "--model|barato-handoff", "la llamada handoff-update debe llevar handoff.model");
        assertNotContains(entries[1], "--reasoning-effort",
                "con handoff.effort vacio la actualizacion no debe heredar --effort de la tarea");

        // Caso C: handoff.update=nunca con --write -> 1 llamada; handoff update [id] fuerza usando chat.md
        Path homeC = testDir.resolve("homeC");
        Path repoC = createGitRepo(testDir.resolve("repoC"));
        setupFakeAgentHome(homeC, Map.of("handoff.update", "nunca"));
        assertExitZero(runCli(homeC, "", Map.of(), "repo", "add", "demo", repoC.toString()), "repo add C");

        Path counterC = testDir.resolve("counterC.txt");
        CliResult neverRes = runCli(homeC, "", Map.of(
                "FAKE_AGENT_MODES", "touch_repo_file,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", counterC.toString()
        ), "ask", "demo", "Pregunta en chat C", "--write");
        assertExitZero(neverRes, "ask con handoff.update=nunca");
        assertEquals("1", Files.readString(counterC, StandardCharsets.UTF_8).trim(),
                "handoff.update=nunca no debe lanzar segunda llamada");

        CliResult updRes = runCliInDir(repoC, homeC, "s\n", Map.of(
                "FAKE_AGENT_MODE", "valid_handoff",
                "FAKE_AGENT_MARKER", "FORZADO-UPDATE"
        ), "handoff", "update");
        assertExitZero(updRes, "handoff update sin id desde repo");
        assertContains(Files.readString(homeC.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8),
                "FORZADO-UPDATE", "handoff update debe actualizar handoff.md");
        List<Path> runsC = listDirs(homeC.resolve("repos/demo/runs"));
        String updPrompt = Files.readString(runsC.get(runsC.size() - 1).resolve("prompt.md"), StandardCharsets.UTF_8);
        assertContains(updPrompt, "Pregunta en chat C", "handoff update debe usar la conversacion de chat.md");
    }

    private static void test45_noChangesAndDeletionWarning(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("handoff.update", "siempre"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Path handoffFile = home.resolve("repos/demo/handoff.md");
        String initialWithItems = """
                ## Qué es
                Proyecto demo.

                ## Estado actual
                Activo.

                ## Decisiones
                - 2026-11-23: Decision A
                - 2026-11-23: Decision B

                ## Trampas
                - src/Main.java:10 trampa 1
                - src/Main.java:20 trampa 2

                ## Siguiente paso
                - Seguir.

                ## Registro
                - 2026-11-23: inicio.
                """;
        Files.writeString(handoffFile, initialWithItems, StandardCharsets.UTF_8);

        // Subcaso 1: SIN_CAMBIOS -> sin diff ni pregunta
        CliResult noChRes = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                "handoff", "update", "demo");
        assertExitZero(noChRes, "handoff update con SIN_CAMBIOS");
        assertNotContains(noChRes.stdout(), "diff --git", "SIN_CAMBIOS no debe mostrar diff");
        assertNotContains(noChRes.stdout(), "¿Aplicar? [s/N]", "SIN_CAMBIOS no debe preguntar confirmacion");
        assertEquals(initialWithItems, Files.readString(handoffFile, StandardCharsets.UTF_8),
                "SIN_CAMBIOS no debe modificar handoff.md");

        // Subcaso 2: propuesta que quita 1 linea de Trampas -> aviso antes de [s/N]
        Path proposedFile = testDir.resolve("proposed-less-trampas.md");
        Files.writeString(proposedFile, initialWithItems.replace("- src/Main.java:20 trampa 2\n", ""),
                StandardCharsets.UTF_8);

        CliResult warnRes = runCli(home, "N\n", Map.of(
                "FAKE_AGENT_MODE", "handoff_from_file",
                "FAKE_AGENT_HANDOFF_FILE", proposedFile.toString()
        ), "handoff", "update", "demo");
        assertExitZero(warnRes, "handoff update quitando trampa");
        String warnLower = warnRes.stdout().toLowerCase(Locale.ROOT);
        assertContains(warnLower, "borra 1", "debe avisar de que borra 1 linea");
        assertContains(warnLower, "trampas", "el aviso debe mencionar Trampas");
        assertTrue(warnLower.indexOf("borra 1") < warnRes.stdout().indexOf("¿Aplicar? [s/N]"),
                "el aviso debe aparecer antes de ¿Aplicar? [s/N]");
    }

    private static void test46_chatMaxBytes(Path testDir) throws Exception {
        // Caso A: chat.maxBytes por defecto (12000) con 3 respuestas de 15 KB
        Path homeA = testDir.resolve("homeA");
        Path repoA = createGitRepo(testDir.resolve("repoA"));
        setupFakeAgentHome(homeA, Map.of());
        assertExitZero(runCli(homeA, "", Map.of(), "repo", "add", "demo", repoA.toString()), "repo add A");

        for (int i = 1; i <= 3; i++) {
            CliResult res = runCli(homeA, "", Map.of(
                    "FAKE_AGENT_MODE", "emit_bytes",
                    "FAKE_AGENT_EMIT_BYTES", "15360",
                    "FAKE_AGENT_EMIT_PREFIX", "PREFIJO-" + i + "-",
                    "FAKE_AGENT_EMIT_SUFFIX", "-SUFIJO-" + i
            ), "ask", "demo", "PREGUNTA-" + i + (i == 3 ? "-ULTIMA-INTACTA-999" : ""), "--no-update");
            assertExitZero(res, "ask 15KB #" + i);
        }

        CliResult checkRes = runCli(homeA, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Pregunta 4", "--no-update");
        assertExitZero(checkRes, "ask 4 echo");
        String prompt4 = extractBetween(checkRes.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        String convSection = extractBetween(prompt4, "## Conversación reciente\n\n", "\n\n---\n\n## Tarea solicitada");

        assertTrue(convSection.getBytes(StandardCharsets.UTF_8).length <= 12000,
                "la conversacion debe quedar <= 12000 bytes, fue "
                        + convSection.getBytes(StandardCharsets.UTF_8).length);
        assertContains(convSection, "[… recortado …]", "debe usar marcador de recorte");
        assertContains(convSection, "PREFIJO-1-", "debe conservar primer KB de respuesta recortada");
        assertContains(convSection, "-SUFIJO-1", "debe conservar ultimo KB de respuesta recortada");
        assertContains(convSection, "PREGUNTA-3-ULTIMA-INTACTA-999", "la ultima pregunta debe ir entera");

        // Caso B: chat.maxBytes muy pequeno (3500) -> tras recortar respuestas elimina turnos viejos
        Path homeB = testDir.resolve("homeB");
        Path repoB = createGitRepo(testDir.resolve("repoB"));
        setupFakeAgentHome(homeB, Map.of("chat.maxBytes", "3500"));
        assertExitZero(runCli(homeB, "", Map.of(), "repo", "add", "demo", repoB.toString()), "repo add B");

        for (int i = 1; i <= 3; i++) {
            CliResult res = runCli(homeB, "", Map.of(
                    "FAKE_AGENT_MODE", "emit_bytes",
                    "FAKE_AGENT_EMIT_BYTES", "6000",
                    "FAKE_AGENT_EMIT_PREFIX", "P" + i + "-",
                    "FAKE_AGENT_EMIT_SUFFIX", "-S" + i
            ), "ask", "demo", "Q-" + i + "-LARGA-" + "z".repeat(40), "--no-update");
            assertExitZero(res, "ask B #" + i);
        }

        CliResult checkB = runCli(homeB, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Pregunta final B", "--no-update");
        assertExitZero(checkB, "ask final B");
        String promptB = extractBetween(checkB.stdout(), "FAKE_PROMPT_BEGIN\n", "\nFAKE_PROMPT_END");
        String convB = extractBetween(promptB, "## Conversación reciente\n\n", "\n\n---\n\n## Tarea solicitada");
        assertTrue(convB.getBytes(StandardCharsets.UTF_8).length <= 3500,
                "la conversacion en homeB debe quedar <= 3500 bytes, fue "
                        + convB.getBytes(StandardCharsets.UTF_8).length);
        assertNotContains(convB, "Q-1-LARGA-", "si aun pasa de chat.maxBytes debe quitar turnos viejos");
        assertContains(convB, "Q-3-LARGA-", "la ultima pregunta debe mantenerse intacta");
    }

    private static void test47_defaultGlobalMd(Path testDir) throws Exception {
        // Caso A: home limpio crea global.md con las 4 reglas al añadir primer repo y no lo pisa al añadir el segundo
        Path homeA = testDir.resolve("homeA");
        Path repo1 = createGitRepo(testDir.resolve("repo1"));
        Path repo2 = createGitRepo(testDir.resolve("repo2"));

        assertExitZero(runCli(homeA, "", Map.of(), "repo", "add", "uno", repo1.toString()), "repo add uno");
        Path globalA = homeA.resolve("global.md");
        assertTrue(Files.isRegularFile(globalA), "debe crear global.md al registrar el primer repo");
        String expected = """
                1. Antes de escribir código, di qué das por supuesto. Si algo es ambiguo, pregunta.
                2. El mínimo código que resuelve lo pedido. Sin abstracciones por si acaso.
                3. Toca solo lo pedido. No limpies ni refactorices el código de al lado.
                4. Antes de editar, di qué test o comando demostrará que funciona, y no digas «hecho» hasta que pase.
                """;
        assertEquals(expected, Files.readString(globalA, StandardCharsets.UTF_8),
                "global.md por defecto debe tener exactamente las 4 reglas");

        String customA = "# Reglas personalizadas\nNo tocar.\n";
        Files.writeString(globalA, customA, StandardCharsets.UTF_8);
        assertExitZero(runCli(homeA, "", Map.of(), "repo", "add", "dos", repo2.toString()), "repo add dos");
        assertEquals(customA, Files.readString(globalA, StandardCharsets.UTF_8),
                "global.md ya existente no debe sobrescribirse al añadir otro repo");

        // Caso B: global.md ya existia antes del primer repo -> no se sobrescribe
        Path homeB = testDir.resolve("homeB");
        Files.createDirectories(homeB);
        String preExisting = "Regla previa del usuario.\n";
        Files.writeString(homeB.resolve("global.md"), preExisting, StandardCharsets.UTF_8);
        Path repo3 = createGitRepo(testDir.resolve("repo3"));
        assertExitZero(runCli(homeB, "", Map.of(), "repo", "add", "tres", repo3.toString()), "repo add tres");
        assertEquals(preExisting, Files.readString(homeB.resolve("global.md"), StandardCharsets.UTF_8),
                "si global.md ya existia antes del primer repo no debe cambiar");
    }

    private static void test48_externalProcessInvalidTimeout(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "external_process_invalid_timeout", testDir.toString());
        assertExitZero(res, "UnitChecks external_process_invalid_timeout");
    }

    private static void test49_processInspectorConcurrentCache(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "process_cache_concurrent");
        assertExitZero(res, "UnitChecks process_cache_concurrent");
    }

    private static void test50_jsonWriterEscape(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "json_writer_escape");
        assertExitZero(res, "UnitChecks json_writer_escape");
    }

    private static void test131_boundedCaptureGuardaPrincipioYFinal(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "bounded_capture");
        assertExitZero(res, "UnitChecks bounded_capture");
    }

    /** C5: un repo con remoto bare cuya rama por defecto es remotoDefecto; queda en la rama dada, con pr.properties ya commiteado. */
    private static Path c5Repo(Path dir, String remotoDefecto, String rama, String props) throws Exception {
        Path bare = dir.resolve("bare.git");
        Files.createDirectories(bare);
        gitExec(bare, "init", "-q", "--bare", "-b", remotoDefecto);
        Path repo = createGitRepo(dir.resolve("repo"));
        gitExec(repo, "checkout", "-q", "-B", remotoDefecto);
        Files.createDirectories(repo.resolve(".idefalso"));
        Files.writeString(repo.resolve(".idefalso/pr.properties"), props, StandardCharsets.UTF_8);
        gitExec(repo, "add", ".idefalso/pr.properties");
        gitExec(repo, "commit", "-q", "-m", "props");
        gitExec(repo, "remote", "add", "origin", bare.toString());
        gitExec(repo, "push", "-q", "-u", "origin", remotoDefecto);
        gitExec(repo, "remote", "set-head", "origin", remotoDefecto);
        if (!rama.equals(remotoDefecto)) {
            gitExec(repo, "checkout", "-q", "-B", rama);
        }
        Files.writeString(repo.resolve("nuevo-" + rama.replace('/', '-') + ".txt"), "cambio\n", StandardCharsets.UTF_8);
        gitExec(repo, "add", ".");
        gitExec(repo, "commit", "-q", "-m", "cambio en " + rama);
        return repo;
    }

    private static CliResult c5Push(Path home, Path repo, String id) throws Exception {
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", id, repo.toString()), "c5 repo add");
        String hash = gitOutput(repo, "rev-parse", "HEAD").trim();
        return runCli(home, "", Map.of(), "push", id, "--visto", hash);
    }

    /** C5: lo que pone ramas.protegidas se suma a main, master, development y develop; la rama por defecto del remoto tambien cuenta. */
    private static void test132_c5LasRamasProtegidasSeSuman(Path testDir) throws Exception {
        // Con release,x en el repo, main (y las otras de siempre) siguen protegidas: nada llega al remoto
        for (String rama : List.of("main", "master", "develop", "development", "release", "x")) {
            Path dir = testDir.resolve("suma-" + rama);
            Files.createDirectories(dir);
            Path repo = c5Repo(dir, "base", rama, "ramas.protegidas=release,x\n");
            String antes = gitOutput(dir.resolve("bare.git"), "for-each-ref", "refs/heads");
            CliResult r = c5Push(dir.resolve("home"), repo, "demo");
            assertEquals(1, r.exitCode(), "un push desde " + rama + " con ramas.protegidas=release,x se niega: " + r.stdout() + r.stderr());
            assertContains(r.stdout() + r.stderr(), "protegida", "el motivo de " + rama + " es «protegida»");
            assertEquals(antes, gitOutput(dir.resolve("bare.git"), "for-each-ref", "refs/heads"), "el remoto no se mueve con " + rama);
        }

        // Sin pr.properties ni nada: main sigue protegida, como hasta ahora
        {
            Path dir = testDir.resolve("sin-props");
            Files.createDirectories(dir);
            Path repo = c5Repo(dir, "base", "main", "");
            CliResult r = c5Push(dir.resolve("home"), repo, "demo");
            assertEquals(1, r.exitCode(), "main sin config sigue protegida: " + r.stdout() + r.stderr());
            assertContains(r.stdout() + r.stderr(), "protegida", "motivo sin config");
        }

        // Una rama de trabajo sube aunque el repo ponga su propia lista
        {
            Path dir = testDir.resolve("trabajo");
            Files.createDirectories(dir);
            Path repo = c5Repo(dir, "base", "feat/uno", "ramas.protegidas=release,x\n");
            CliResult r = c5Push(dir.resolve("home"), repo, "demo");
            assertEquals(0, r.exitCode(), "feat/uno con ramas.protegidas=release,x sube: " + r.stdout() + r.stderr());
            assertTrue(!gitOutput(dir.resolve("bare.git"), "for-each-ref", "refs/heads/feat/uno").isBlank(), "feat/uno llega al remoto");
        }

        // La rama por defecto del remoto (refs/remotes/origin/HEAD) cuenta como protegida, tambien con una lista del repo
        for (String props : List.of("", "ramas.protegidas=release\n")) {
            Path dir = testDir.resolve("trunk-" + (props.isEmpty() ? "sin-lista" : "con-lista"));
            Files.createDirectories(dir);
            Path repo = c5Repo(dir, "trunk", "trunk", props);
            String antes = gitOutput(dir.resolve("bare.git"), "rev-parse", "refs/heads/trunk");
            CliResult r = c5Push(dir.resolve("home"), repo, "demo");
            assertEquals(1, r.exitCode(), "un push desde trunk, la rama por defecto del remoto, se niega: " + r.stdout() + r.stderr());
            assertContains(r.stdout() + r.stderr(), "protegida", "el motivo de trunk es «protegida»");
            assertEquals(antes, gitOutput(dir.resolve("bare.git"), "rev-parse", "refs/heads/trunk"), "trunk no se mueve en el remoto");
        }

        // Si git no conoce la rama por defecto (no hay refs/remotes/origin/HEAD), una rama que no esta en la lista no se bloquea
        {
            Path dir = testDir.resolve("trunk-desconocida");
            Files.createDirectories(dir);
            Path repo = c5Repo(dir, "trunk", "feat/dos", "ramas.protegidas=release\n");
            gitExec(repo, "remote", "set-head", "origin", "--delete");
            CliResult r = c5Push(dir.resolve("home"), repo, "demo");
            assertEquals(0, r.exitCode(), "sin refs/remotes/origin/HEAD, feat/dos sube: " + r.stdout() + r.stderr());
        }
    }

    private static final List<String> Q6_NOMBRES_MALOS = List.of(
            "Foo;touch q6-pwned", "Foo touch q6-pwned", "Foo'bar", "Foo\"bar", "$HOME", "Foo$Bar", "`touch q6-pwned`",
            "Foo|touch q6-pwned", "Foo&touch q6-pwned", "Foo>q6-pwned", "BarTest#a;touch q6-pwned", "BarTest#a b",
            "BarTest#$(touch q6-pwned)", "Foo\ntouch q6-pwned", "Foo(bar)", "BarTest,Foo;x", "-Dfoo");

    /** Q6: un nombre de test con espacios, comillas, ; o $ es un error de uso (2) y no llega a ninguna shell. */
    private static void test133_q6NombreDeTestSinShell(Path testDir) throws Exception {
        A1cEnv e = a1cEnv(testDir, "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n", A1C_FIX_SPEC, true);
        for (String nombre : Q6_NOMBRES_MALOS) {
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", nombre);
            assertEquals(2, r.exitCode(), "el test '" + nombre + "' es un error de uso: " + r.stdout() + r.stderr());
            assertContains(r.stderr(), "mal escrito", "'" + nombre + "' se rechaza por mal escrito, no por otra cosa");
            assertTrue(!r.stderr().contains("at ide."), "'" + nombre + "' sin traza Java");
        }
        assertEquals(0, a1cCount(e.agentCounter()), "ningun nombre malo lanza el agente");
        assertEquals(0, a1cCount(e.taskCounter()), "ningun nombre malo llega a la tarea de test");
        assertTrue(!Files.exists(e.repo().resolve("q6-pwned")), "no se crea nada en el repo");
        assertTrue(!Files.exists(WORKSPACE.resolve("q6-pwned")), "no se crea nada donde corre la orden");
        // Un nombre normal sigue llegando a la tarea
        CliResult bueno = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma");
        assertEquals(1, bueno.exitCode(), "un nombre normal sigue llegando a la tarea: " + bueno.stdout() + bueno.stderr());
        assertEquals(1, a1cCount(e.agentCounter()), "un nombre normal lanza el agente");
    }

    private static void test134_q6Http(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "q6_http"), "ServerHttpTests q6_http");
    }

    private static final String C7_SIN_TEST_EJECUTADO = "no ejecuta ningún test";

    /** C7: --test "" es un error de uso; un test que compila y no ejecuta nada no decide, no gasta el agente y sale con 2. */
    private static void test135_c7TestQueNoEjecutaNada(Path testDir) throws Exception {
        // --test "" no es «sin test»: es un error de uso, con o sin --write
        {
            A1cEnv e = a1cEnv(testDir.resolve("vacio"), "exit=0\n", A1C_FIX_SPEC, true);
            for (String[] args : new String[][] {
                    {"ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", ""},
                    {"ask", "demo", "Arregla la suma", "--no-update", "--test", ""},
                    {"ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "   "}}) {
                CliResult r = a1cAsk(e, "mutate_spec", args);
                assertEquals(2, r.exitCode(), "--test vacio es un error de uso: " + String.join(" ", args) + " -> " + r.stdout() + r.stderr());
                assertTrue(!r.stderr().isBlank() && !r.stderr().contains("at ide."), "--test vacio explica el error sin traza: " + r.stderr());
                assertContains(r.stderr(), "--test", "--test vacio nombra la opcion");
            }
            assertEquals(0, a1cCount(e.agentCounter()), "--test vacio no lanza el agente");
            assertEquals(0, a1cCount(e.taskCounter()), "--test vacio no pasa ningun test");
        }
        // Una clase que no es de test, un metodo que no existe y un test desactivado: compilan y no ejecutan nada
        String sinInformes = "exit=0\n";
        String todoSaltado = "exit=0\nxml.TEST-BarTest.xml=" + A1C_ALL_SKIPPED_XML + "\n";
        String[][] casos = {
                {"clase que no es de test", "Bar", sinInformes},
                {"metodo que no existe", "BarTest#noExiste", sinInformes},
                {"test desactivado", "BarTest#suma", todoSaltado},
        };
        for (String[] caso : casos) {
            for (boolean json : new boolean[] {false, true}) {
                A1cEnv e = a1cEnv(testDir.resolve("sin-ejecutar-" + caso[0].replace(' ', '-') + (json ? "-json" : "")), caso[2], A1C_FIX_SPEC, true);
                CliResult r = json
                        ? a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", caso[1], "--json")
                        : a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", caso[1]);
                assertEquals(2, r.exitCode(), caso[0] + ": sale con 2: " + r.stdout() + r.stderr());
                assertContains(r.stderr(), C7_SIN_TEST_EJECUTADO, caso[0] + ": lo dice");
                assertContains(r.stderr(), caso[1], caso[0] + ": nombra el test");
                assertTrue(!r.stderr().contains("at ide."), caso[0] + ": sin traza Java");
                assertEquals(0, a1cCount(e.agentCounter()), caso[0] + ": el agente se lanza 0 veces");
                assertEquals(1, a1cCount(e.taskCounter()), caso[0] + ": solo la primera pasada, que es la que lo descubre");
                assertEquals("class Bar {}\n", Files.readString(e.repo().resolve("src/main/java/Bar.java"), StandardCharsets.UTF_8),
                        caso[0] + ": el codigo queda como estaba");
                // Un reintento no se ve afectado: no se guardo ningun intento
                CliResult re = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update");
                assertEquals(2, re.exitCode(), caso[0] + ": no hay intento que reintentar");
                assertContains(re.stderr(), "no hay nada que reintentar", caso[0] + ": no se guardo ningun intento");
            }
        }
        // Un test que no compila sigue como hoy: el agente se lanza y el resultado depende del segundo paso
        {
            A1cEnv e = a1cEnv(testDir.resolve("no-compila"),
                    "call.1.exit=1\ncall.1.stdout=[ERROR] COMPILATION ERROR :\\n[ERROR] BarTest.java:[3,5] cannot find symbol\n"
                            + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n", A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma", "--json");
            assertEquals(0, r.exitCode(), "un test que no compila sigue como hoy: " + r.stdout() + r.stderr());
            assertContains(r.stdout(), "\"resultado\":\"PASA\"", "no compila: se lanza el agente y pasa");
            assertEquals(1, a1cCount(e.agentCounter()), "no compila: el agente se lanza una vez");
        }
        // Un test que ya pasa de verdad sigue siendo TEST_YA_PASA
        {
            A1cEnv e = a1cEnv(testDir.resolve("ya-pasa"), "exit=0\nxml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n", A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma", "--json");
            assertEquals(1, r.exitCode(), "ya pasa: sigue saliendo con 1: " + r.stdout() + r.stderr());
            assertContains(r.stdout(), "TEST_YA_PASA", "ya pasa: sigue diciendolo");
            assertEquals(0, a1cCount(e.agentCounter()), "ya pasa: el agente no se lanza");
        }
    }

    private static void test136_c7Http(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "c7_http"), "ServerHttpTests c7_http");
    }

    private static void test137_c2LineasDelLog(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "log_lineas_largas", testDir.resolve("log").toString());
        assertExitZero(res, "UnitChecks log_lineas_largas");
    }

    private static void test138_c2Http(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "c2_http"), "ServerHttpTests c2_http");
    }

    /** C3: el informe de surefire con 30 MB de salida se lee con -Xmx96m y da el veredicto correcto. */
    private static void test139_c3InformeEnFlujo(Path testDir) throws Exception {
        List<String> cmd = List.of(JAVA_EXE, "-XX:+UseSerialGC", "-Xmx96m", "-cp", TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "UnitChecks", "surefire_sin_salida", testDir.resolve("repo").toString());
        CliResult res = runProcessInDir(testDir, testDir.resolve("unused-home"), "", Map.of(), cmd.toArray(String[]::new));
        assertExitZero(res, "UnitChecks surefire_sin_salida con -Xmx96m");
    }

    /** C3 de punta a punta: la orden con -Xmx96m y un test rojo cuyo informe trae 30 MB de system-out da NO_PASA y no revienta. */
    private static void test140_c3OrdenConInformeGrande(Path testDir) throws Exception {
        A1cEnv e = a1cEnv(testDir, "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\nxmlSystemOutBytes=31457280\n", A1C_FIX_SPEC, true);
        CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma", "--json");
        assertEquals(1, r.exitCode(), "informe de 30 MB: el veredicto es NO_PASA (1): " + r.stdout() + r.stderr());
        assertContains(r.stdout(), "\"resultado\":\"NO_PASA\"", "informe de 30 MB: resultado");
        assertContains(r.stdout(), "\"fichero\":\"src/test/java/BarTest.java\",\"linea\":42", "informe de 30 MB: fichero:linea del fallo");
        assertNotContains(r.stdout() + r.stderr(), "OutOfMemory", "informe de 30 MB: sin OutOfMemory");
        assertNotContains(r.stderr(), "at ide.", "informe de 30 MB: sin traza");
        assertEquals(1, a1cCount(e.agentCounter()), "informe de 30 MB: el agente se lanza una vez");
        assertEquals(2, a1cCount(e.taskCounter()), "informe de 30 MB: el test se pasa antes y despues");
        assertTrue(Files.size(e.repo().resolve("target/surefire-reports/TEST-BarTest.xml")) > 30_000_000L, "el informe de la prueba pesa 30 MB");
    }

    /** X1: el log de un check fallido de la PR corta cada linea a 2.000 caracteres, con la misma funcion que el log de tareas. */
    private static void test141_x1LogDeLaPrCortado(Path testDir) throws Exception {
        assertExitZero(runUnitCheck(testDir, "pr_log_lineas_largas"), "UnitChecks pr_log_lineas_largas");
    }

    private static void test142_x1x2Http(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "x1_x2_http"), "ServerHttpTests x1_x2_http");
    }

    private static final String A1C_ROJO_Y_DESACTIVADO_XML = "<testsuite name=\"BarTest\" tests=\"2\" failures=\"1\" errors=\"0\" skipped=\"1\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"><failure message=\"expected 3 but was 2\">"
            + "java.lang.AssertionError: expected 3 but was 2\\n\\tat BarTest.suma(BarTest.java:42)</failure></testcase>"
            + "<testcase classname=\"BarTest\" name=\"pendiente\"><skipped/></testcase></testsuite>";
    private static final String A1C_SKIP_TEST_XML = "<testsuite name=\"SkipTest\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"1\">"
            + "<testcase classname=\"SkipTest\" name=\"apagado\"><skipped/></testcase></testsuite>";

    /**
     * X3: si la primera pasada compila y deja algun test saltado o desactivado en lo que decide, ese test no puede dar PASA
     * (PASA exige 0 saltados): se dice antes de gastar, el agente se lanza 0 veces y sale con 2.
     */
    private static void test143_x3UnTestConSaltadosNoDecide(Path testDir) throws Exception {
        String saltados = "saltados o desactivados";
        String[][] casos = {
                {"clase con un test en rojo y otro desactivado", "BarTest", "exit=1\nxml.TEST-BarTest.xml=" + A1C_ROJO_Y_DESACTIVADO_XML + "\n"},
                {"clase en verde con un test saltado", "BarTest", "exit=0\nxml.TEST-BarTest.xml=" + A1C_MIXED_XML + "\n"},
                {"lista con un test en rojo y una clase desactivada", "BarTest,SkipTest",
                        "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\nxml.TEST-SkipTest.xml=" + A1C_SKIP_TEST_XML + "\n"},
        };
        for (String[] caso : casos) {
            for (String extra : new String[] {"", "--json", "--lanzar-igual"}) {
                String nombre = caso[0].replace(' ', '-') + extra;
                A1cEnv e = a1cEnv(testDir.resolve(nombre), caso[2], A1C_FIX_SPEC, true);
                a1cAddTracked(e, "src/test/java/SkipTest.java", "class SkipTest {}\n");
                List<String> args = new ArrayList<>(List.of("ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", caso[1]));
                if (!extra.isEmpty()) {
                    args.add(extra);
                }
                CliResult r = a1cAsk(e, "mutate_spec", args.toArray(String[]::new));
                assertEquals(2, r.exitCode(), caso[0] + " " + extra + ": sale con 2: " + r.stdout() + r.stderr());
                assertContains(r.stderr(), saltados, caso[0] + ": lo dice con una frase clara");
                assertContains(r.stderr(), "No se ha lanzado el agente", caso[0] + ": dice que el agente no se ha lanzado");
                assertContains(r.stderr(), caso[1], caso[0] + ": nombra el test");
                assertTrue(!r.stderr().contains("at ide."), caso[0] + ": sin traza Java");
                assertEquals(0, a1cCount(e.agentCounter()), caso[0] + ": el agente se lanza 0 veces");
                assertEquals(1, a1cCount(e.taskCounter()), caso[0] + ": solo la primera pasada, que es la que lo descubre");
                assertEquals("class Bar {}\n", Files.readString(e.repo().resolve("src/main/java/Bar.java"), StandardCharsets.UTF_8),
                        caso[0] + ": el codigo queda como estaba");
                CliResult re = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update");
                assertContains(re.stderr(), "no hay nada que reintentar", caso[0] + ": no se guardo ningun intento");
            }
        }
        // La regla de PASA no se relaja: un saltado DESPUES del agente sigue siendo NO_PASA (test 125, F1)
        // y un test con un solo metodo en rojo, sin saltados, sigue lanzando el agente
        A1cEnv e = a1cEnv(testDir.resolve("sin-saltados"), "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n", A1C_FIX_SPEC, true);
        CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma", "--json");
        assertEquals(0, r.exitCode(), "sin saltados sigue como hoy: " + r.stdout() + r.stderr());
        assertContains(r.stdout(), "\"resultado\":\"PASA\"", "sin saltados: PASA");
        assertEquals(1, a1cCount(e.agentCounter()), "sin saltados: el agente se lanza una vez");
    }

    /** X4: --reintentar valida el test guardado como cualquier otro: espacios, comillas, ; $ o & dan error de uso (2) y no llegan a ninguna orden. */
    private static void test144_x4ReintentarValidaElTestGuardado(Path testDir) throws Exception {
        A1cEnv e = a1cEnv(testDir, "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n", A1C_FIX_SPEC, true);
        CliResult primero = a1cAsk(e, "no_changes", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma");
        assertEquals(1, primero.exitCode(), "el primer intento queda en NO_PASA: " + primero.stdout() + primero.stderr());
        int agente = a1cCount(e.agentCounter());
        int tareas = a1cCount(e.taskCounter());
        Path guardado = e.home().resolve("repos/demo/arreglo.properties");
        Properties props = new Properties();
        try (var in = Files.newBufferedReader(guardado, StandardCharsets.UTF_8)) {
            props.load(in);
        }
        List<String> malos = new ArrayList<>(Q6_NOMBRES_MALOS);
        malos.addAll(List.of("BarTest#suma&calc.exe;$(id)\"x y\"", "BarTest & calc", "Bar Test"));
        for (String nombre : malos) {
            props.setProperty("test", nombre);
            try (var out = Files.newBufferedWriter(guardado, StandardCharsets.UTF_8)) {
                props.store(out, null);
            }
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "--reintentar", "--no-update");
            assertEquals(2, r.exitCode(), "el test guardado '" + nombre + "' es un error de uso: " + r.stdout() + r.stderr());
            assertContains(r.stderr(), "mal escrito", "'" + nombre + "' se rechaza por mal escrito");
            assertTrue(!r.stderr().contains("at ide."), "'" + nombre + "' sin traza Java");
        }
        // Un test guardado vacio no es «sin test»: no hay nada que reintentar
        props.setProperty("test", "");
        try (var out = Files.newBufferedWriter(guardado, StandardCharsets.UTF_8)) {
            props.store(out, null);
        }
        CliResult vacio = a1cAsk(e, "mutate_spec", "ask", "demo", "--reintentar", "--no-update");
        assertEquals(2, vacio.exitCode(), "un test guardado vacio es un error de uso: " + vacio.stdout() + vacio.stderr());
        assertContains(vacio.stderr(), "nada que reintentar", "un test guardado vacio: lo dice");
        assertEquals(agente, a1cCount(e.agentCounter()), "ningun test guardado malo lanza el agente");
        assertEquals(tareas, a1cCount(e.taskCounter()), "ningun test guardado malo llega a la tarea de test");
        assertTrue(!Files.exists(e.repo().resolve("q6-pwned")), "no se crea nada en el repo");
        // Uno bueno sigue reintentando
        props.setProperty("test", "BarTest#suma");
        try (var out = Files.newBufferedWriter(guardado, StandardCharsets.UTF_8)) {
            props.store(out, null);
        }
        CliResult bueno = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update");
        assertEquals(1, bueno.exitCode(), "un test guardado bueno sigue reintentando: " + bueno.stdout() + bueno.stderr());
        assertEquals(agente + 1, a1cCount(e.agentCounter()), "el reintento bueno lanza el agente");
    }

    /** X5: EscrituraLock.enCurso lee el cerrojo real. Por HTTP (GET /api/agent/escritura) lo comprueba la prueba de exclusion de la F4. */
    private static void test145_x5EscrituraEnCurso(Path testDir) throws Exception {
        assertExitZero(runUnitCheck(testDir, "escritura_en_curso", testDir.resolve("lock").toString()), "UnitChecks escritura_en_curso");
    }

    /** R5-1: POST /api/agent/ask con write=true y test vacio (o solo espacios) es un 400 con la frase de la orden y 0 lanzamientos. */
    private static void test146_r51TestVacioHttp(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "r51_http"), "ServerHttpTests r51_http");
    }

    /** R5-3: un message de 28 MB en el informe, con -Xmx96m: sin traza, con la frase del informe demasiado grande y sin lanzar el agente. */
    private static void test147_r53InformeGigantePorLaOrden(Path testDir) throws Exception {
        A1cEnv e = a1cEnv(testDir, "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\nxmlMessageBytes=" + (28L << 20) + "\n", A1C_FIX_SPEC, true);
        for (String extra : new String[] {"", "--json"}) {
            List<String> args = new ArrayList<>(List.of("ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma"));
            if (!extra.isEmpty()) {
                args.add(extra);
            }
            CliResult r = a1cAsk(e, "mutate_spec", args.toArray(String[]::new));
            assertTrue(Files.size(e.repo().resolve("target/surefire-reports/TEST-BarTest.xml")) > (28L << 20), "el informe de la prueba pesa 28 MB");
            assertEquals(2, r.exitCode(), "un informe de 28 MB es un error de uso (2) " + extra + ": " + r.stdout() + r.stderr());
            assertContains(r.stderr(), "informe de surefire demasiado grande para leerlo", "dice por que " + extra);
            assertNotContains(r.stdout() + r.stderr(), "OutOfMemory", "sin OutOfMemoryError " + extra);
            assertNotContains(r.stderr(), "at ide.", "sin traza " + extra);
            assertNotContains(r.stderr(), "Exception in thread", "sin traza de hilo " + extra);
            assertEquals(0, a1cCount(e.agentCounter()), "el agente se lanza 0 veces " + extra);
        }
    }

    /** R5-3 por la ventana (-Xmx48m): la frase sale en el resultado de la tarea y el servidor sigue contestando. */
    private static void test148_r53InformeGiganteHttp(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "r53_http"), "ServerHttpTests r53_http");
    }

    /** R5-3: la lectura se corta con una etiqueta de mas de 1 MB y no se confunde con '>', comillas o CDATA grandes. */
    private static void test150_r53EtiquetaGrande(Path testDir) throws Exception {
        assertExitZero(runUnitCheck(testDir, "surefire_etiqueta_grande", testDir.resolve("repo").toString()), "UnitChecks surefire_etiqueta_grande");
    }

    /** R5-6: con el HEAD suelto, GET /api/pr/envio lo dice y POST /api/pr/push se niega con el mismo motivo. */
    private static void test151_r56HeadSueltoHttp(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "r56_http"), "ServerHttpTests r56_http");
    }

    /** R5-7: el resultado de la tarea de escritura lleva agenteLanzado y, si se rechazo, la frase en rechazo. */
    private static void test152_r57LanzadoYRechazo(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "r57_http"), "ServerHttpTests r57_http");
    }

    /** R5-8: GET /api/agent/ultimo da el ultimo resultado con rama y hora; descartar todo, cerrar y lanzar otra tarea lo borran. */
    private static void test153_r58UltimoResultado(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "r58_http"), "ServerHttpTests r58_http");
    }

    /** R6-1 y R6-3: con el HEAD suelto el prepush dice MAL «sin rama» como el push, y el arbol sucio no tapa la rama protegida. */
    private static void test154_r61r63PrepushRama(Path testDir) throws Exception {
        runPr1Case(testDir, "r6");
    }

    /** D1 (R6-5): la rama base se resuelve con la rama leida entera: con una etiqueta que se llama como la rama sigue a su remoto. */
    private static void test157_d1BaseConEtiqueta(Path testDir) throws Exception {
        runPr1Case(testDir, "r7");
    }

    /**
     * O1 (R6-4): un directorio de informes sin permiso de lectura es un informe ilegible: la orden sale con 2 (no con 1 y
     * «Error interno»), dice la frase del informe ilegible y no lanza el agente.
     */
    private static void test158_o1DirectorioDeInformesSinPermiso(Path testDir) throws Exception {
        if (!sePuedeNegarUnDirectorio()) {
            return;
        }
        // texto y json: la pasada deja el directorio sin permiso; previo: ya estaba asi antes de la pasada
        for (String caso : new String[] {"texto", "json", "previo"}) {
            boolean json = "json".equals(caso);
            A1cEnv e = a1cEnv(testDir.resolve(caso),
                    "previo".equals(caso) ? "exit=1\n" : "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\nreportsDenied=true\n",
                    A1C_FIX_SPEC, true);
            Path informes = e.repo().resolve("target/surefire-reports");
            try {
                if ("previo".equals(caso)) {
                    Files.createDirectories(informes);
                    Files.setPosixFilePermissions(informes, PosixFilePermissions.fromString("---------"));
                }
                List<String> args = new ArrayList<>(List.of("ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma"));
                if (json) {
                    args.add("--json");
                }
                CliResult r = a1cAsk(e, "mutate_spec", args.toArray(String[]::new));
                assertEquals(2, r.exitCode(), "un directorio de informes sin permiso es un error de uso (2) " + caso + ": " + r.stdout() + r.stderr());
                assertContains(r.stderr(), "Informe surefire ilegible", "dice por que " + caso);
                assertContains(r.stderr(), "surefire-reports", "nombra el directorio " + caso);
                assertContains(r.stderr(), "No se ha lanzado el agente", "dice que el agente no se ha lanzado " + caso);
                assertNotContains(r.stderr(), "Error interno", "no es un error interno " + caso);
                assertNotContains(r.stderr(), "AccessDeniedException", "sin la excepcion en crudo " + caso);
                assertEquals(0, a1cCount(e.agentCounter()), "el agente se lanza 0 veces " + caso);
                assertEquals(1, a1cCount(e.taskCounter()), "solo la primera pasada, que es la que lo descubre " + caso);
                assertEquals("class Bar {}\n", Files.readString(e.repo().resolve("src/main/java/Bar.java"), StandardCharsets.UTF_8),
                        "el codigo queda como estaba " + caso);
            } finally {
                devolverPermisos(informes);
            }
        }
    }

    /** O1 (R6-4), por la ventana: el run falla con la frase del informe ilegible, no lanza el agente y no deja ultimo resultado. */
    private static void test159_o1DirectorioDeInformesHttp(Path testDir) throws Exception {
        if (!sePuedeNegarUnDirectorio()) {
            return;
        }
        try {
            assertExitZero(runServerHttpTest(testDir, "o1_http"), "ServerHttpTests o1_http");
        } finally {
            devolverPermisos(testDir.resolve("repo/target/surefire-reports"));
        }
    }

    private static boolean sePuedeNegarUnDirectorio() {
        return FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
                && !"root".equals(System.getProperty("user.name"));
    }

    /** Lo que FakeTask quito: sin esto la limpieza de la suite no podria borrar el directorio. */
    private static void devolverPermisos(Path dir) throws IOException {
        if (Files.exists(dir)) {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    /** R6-4: un informe de surefire ilegible en la primera pasada no decide nada: sale con 2 y no lanza el agente, como el demasiado grande. */
    private static void test155_r64InformeIlegible(Path testDir) throws Exception {
        String roto = "<testsuite name=\"BarTest\" tests=\"1\"><testcase classname=\"BarTest\" name=\"suma\"><failure message=\"roto";
        for (boolean json : new boolean[] {false, true}) {
            A1cEnv e = a1cEnv(testDir.resolve(json ? "json" : "texto"), "exit=1\nxml.TEST-BarTest.xml=" + roto + "\n", A1C_FIX_SPEC, true);
            List<String> args = new ArrayList<>(List.of("ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma"));
            if (json) {
                args.add("--json");
            }
            CliResult r = a1cAsk(e, "mutate_spec", args.toArray(String[]::new));
            assertEquals(2, r.exitCode(), "un informe ilegible en la primera pasada es un error de uso (2) json=" + json + ": " + r.stdout() + r.stderr());
            assertContains(r.stderr(), "Informe surefire ilegible", "dice por que json=" + json);
            assertContains(r.stderr(), "TEST-BarTest.xml", "nombra el informe json=" + json);
            assertContains(r.stderr(), "No se ha lanzado el agente", "dice que el agente no se ha lanzado json=" + json);
            assertNotContains(r.stderr(), "at ide.", "sin traza json=" + json);
            assertEquals(0, a1cCount(e.agentCounter()), "el agente se lanza 0 veces json=" + json);
            assertEquals(1, a1cCount(e.taskCounter()), "solo la primera pasada, que es la que lo descubre json=" + json);
            assertEquals("class Bar {}\n", Files.readString(e.repo().resolve("src/main/java/Bar.java"), StandardCharsets.UTF_8),
                    "el codigo queda como estaba json=" + json);
        }
    }

    /** R6-6: un rechazo (el test no decide nada, no se lanzo el agente) no es un resultado: borra el anterior y no deja ultimo.json. */
    private static void test156_r66RechazoNoEsResultado(Path testDir) throws Exception {
        A1cEnv e = a1cEnv(testDir, "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                + "call.2.exit=1\ncall.2.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                + "call.3.exit=0\n", A1C_FIX_SPEC, true);
        Path ultimo = e.home().resolve("repos/demo/ultimo.json");
        CliResult primera = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma");
        assertEquals(1, primera.exitCode(), "de partida, un NO_PASA: " + primera.stdout() + primera.stderr());
        assertTrue(Files.isRegularFile(ultimo), "un NO_PASA si deja su resultado");

        CliResult rechazo = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "Bar");
        assertEquals(2, rechazo.exitCode(), "el test que no ejecuta nada se rechaza con 2: " + rechazo.stdout() + rechazo.stderr());
        assertContains(rechazo.stderr(), "No se ha lanzado el agente", "es un rechazo");
        assertTrue(!Files.exists(ultimo), "un rechazo no es un resultado: ni el anterior ni uno nuevo");
    }

    /** R5-4: surefire lee cualquier numero de entidades predefinidas y sigue rechazando el DOCTYPE (el .xlsx, en Pr3SonarTests). */
    private static void test149_r54EntidadesPredefinidas(Path testDir) throws Exception {
        assertExitZero(runUnitCheck(testDir, "surefire_entidades", testDir.resolve("repo").toString()), "UnitChecks surefire_entidades");
    }

    private static void test51_http401(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test51"), "ServerHttpTests test51");
    }

    private static void test52_http403HostOrigin(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test52"), "ServerHttpTests test52");
    }

    private static void test53_http403Paths(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test53"), "ServerHttpTests test53");
    }

    private static void test54_http409SaveChanged(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test54"), "ServerHttpTests test54");
    }

    private static void test55_httpSaveCrlfIso88591(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test55"), "ServerHttpTests test55");
    }

    private static void test56_httpLoopbackOnly(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test56"), "ServerHttpTests test56");
    }

    private static void test57_httpAskAndHandoff(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test57"), "ServerHttpTests test57");
    }

    private static void test58_httpConcurrentAsk409(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test58"), "ServerHttpTests test58");
    }

    private static void test59_httpTasksAndGuardian(Path testDir) throws Exception {
        skipIfExternalMaven();
        assertExitZero(runServerHttpTest(testDir, "test59"), "ServerHttpTests test59");
    }

    private static void test60_httpNav(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test60"), "ServerHttpTests test60");
    }

    private static void test61_httpReposFilesSearchStatus(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test61"), "ServerHttpTests test61");
    }

    private static void test62_apiDocListsAllServerRoutes(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test62"), "ServerHttpTests test62");
    }

    private static void test63_serveFromGitRepoClean(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test63"), "ServerHttpTests test63");
    }

    private static void test64_httpCancelAsk(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test64"), "ServerHttpTests test64");
    }

    private static void test65_httpHandoffUpdate(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test65"), "ServerHttpTests test65");
    }

    private static void test66_httpWebUi(Path testDir) throws Exception {
        assertExitZero(runServerHttpTest(testDir, "test66"), "ServerHttpTests test66");
    }

    private static void test67_webPureJsTests(Path testDir) throws Exception {
        String nodeExe = findExecutable("node");
        if (nodeExe == null) {
            System.out.println("  (aviso: node no disponible; test67 JS omitido)");
            return;
        }
        CliResult res = runProcessInDir(WORKSPACE, testDir.resolve("unused-home"), "", Map.of(),
                nodeExe, "--test", WORKSPACE.resolve("tests/web/core.test.js").toString());
        assertExitZero(res, "node --test tests/web/core.test.js");
    }

    private static void test68_ps1FilesArePureAscii(Path testDir) throws Exception {
        List<Path> ps1Files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(WORKSPACE)) {
            for (Path p : walk.toList()) {
                Path rel = WORKSPACE.relativize(p);
                String first = rel.getNameCount() > 0 ? rel.getName(0).toString() : "";
                if (".git".equals(first) || ".test-home".equals(first) || "build".equals(first)) {
                    continue;
                }
                if (Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ps1")) {
                    ps1Files.add(p);
                }
            }
        }
        assertTrue(ps1Files.stream().anyMatch(p -> p.getFileName().toString().equals("ide.ps1")),
                "Debe encontrarse ide.ps1");
        assertTrue(ps1Files.stream().anyMatch(p -> p.getFileName().toString().equals("prueba-vdi.ps1")),
                "Debe encontrarse prueba-vdi.ps1");

        for (Path ps1 : ps1Files) {
            byte[] bytes = Files.readAllBytes(ps1);
            int line = 1;
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xFF;
                if (b == '\n') {
                    line++;
                }
                if (b > 0x7F) {
                    throw new AssertionError(String.format(
                            "%s contiene byte no ASCII 0x%02X en offset %d (linea %d)",
                            WORKSPACE.relativize(ps1), b, i, line));
                }
            }
        }
    }

    private static void test69_launcherRequiresJava25(Path testDir) throws Exception {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return;
        }
        Path home = testDir.resolve("home");
        Files.createDirectories(home);

        Path copyDir = testDir.resolve("launcher-v25");
        Files.createDirectories(copyDir);
        Path ideSh = copyDir.resolve("ide.sh");
        Files.copy(WORKSPACE.resolve("ide.sh"), ideSh);
        ideSh.toFile().setExecutable(true);
        Path idePs1 = copyDir.resolve("ide.ps1");
        Files.copy(WORKSPACE.resolve("ide.ps1"), idePs1);
        copyTree(WORKSPACE.resolve("src"), copyDir.resolve("src"));

        Path fakeJdk11 = testDir.resolve("fake-jdk-11");
        Path fakeJava11 = createFakeJava(fakeJdk11, "openjdk version \"11.0.22\" 2024-01-16");
        Path fakeJdk8 = testDir.resolve("fake-jdk-8");
        Path fakeJava8 = createFakeJava(fakeJdk8, "java version \"1.8.0_412\"");

        String realJava25Home = Path.of(JAVA_EXE).toRealPath().getParent().getParent().toString();
        String basePath = System.getenv("PATH") == null ? "" : System.getenv("PATH");
        String pathWithFake11 = fakeJdk11.resolve("bin") + File.pathSeparator + basePath;

        String expectedMsg11 = "IdeFalso necesita Java 25. Está usando " + fakeJava11
                + " (versión 11). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.";
        String expectedMsg8 = "IdeFalso necesita Java 25. Está usando " + fakeJava8
                + " (versión 8). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.";

        CliResult shHome11 = runProcess(home, "", Map.of("IDEFALSO_JAVA_HOME", fakeJdk11.toString()),
                ideSh.toString(), "repo", "list");
        assertTrue(shHome11.exitCode() != 0, "ide.sh con JDK 11 debe fallar");
        assertContains(shHome11.stderr(), expectedMsg11, "ide.sh con IDEFALSO_JAVA_HOME=11");
        assertTrue(!Files.exists(copyDir.resolve("build/classes")),
                "No debe compilar build/classes si Java < 25");

        CliResult shPath11 = runProcess(home, "", Map.of("IDEFALSO_JAVA_HOME", "", "PATH", pathWithFake11),
                ideSh.toString(), "repo", "list");
        assertTrue(shPath11.exitCode() != 0, "ide.sh con PATH=11 debe fallar");
        assertContains(shPath11.stderr(), expectedMsg11, "ide.sh con PATH=11");

        CliResult shHome8 = runProcess(home, "", Map.of("IDEFALSO_JAVA_HOME", fakeJdk8.toString()),
                ideSh.toString(), "repo", "list");
        assertTrue(shHome8.exitCode() != 0, "ide.sh con JDK 8 debe fallar");
        assertContains(shHome8.stderr(), expectedMsg8, "ide.sh con IDEFALSO_JAVA_HOME=8");

        String pwshExe = findPwshExecutable();
        if (pwshExe != null) {
            CliResult psHome11 = runProcess(home, "", Map.of("IDEFALSO_JAVA_HOME", fakeJdk11.toString()),
                    pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
            assertTrue(psHome11.exitCode() != 0, "ide.ps1 con JDK 11 debe fallar");
            assertContains(psHome11.stderr(), expectedMsg11, "ide.ps1 con IDEFALSO_JAVA_HOME=11");
            assertTrue(!Files.exists(copyDir.resolve("build/classes")),
                    "ide.ps1 no debe compilar build/classes si Java < 25");

            CliResult psPath11 = runProcess(home, "", Map.of("IDEFALSO_JAVA_HOME", "", "PATH", pathWithFake11),
                    pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
            assertTrue(psPath11.exitCode() != 0, "ide.ps1 con PATH=11 debe fallar");
            assertContains(psPath11.stderr(), expectedMsg11, "ide.ps1 con PATH=11");
        }

        CliResult shOverride25 = runProcess(home, "", Map.of(
                "IDEFALSO_JAVA_HOME", realJava25Home,
                "PATH", pathWithFake11
        ), ideSh.toString(), "repo", "list");
        assertExitZero(shOverride25, "ide.sh con IDEFALSO_JAVA_HOME=25 aunque PATH tenga 11");

        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; parte ps1 de test69 omitida)");
            return;
        }

        FileTime stampAfterSh = Files.getLastModifiedTime(copyDir.resolve("build/classes/.compiled"));
        CliResult psOverride25 = runProcess(home, "", Map.of(
                "IDEFALSO_JAVA_HOME", realJava25Home,
                "PATH", pathWithFake11
        ), pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(psOverride25, "ide.ps1 con IDEFALSO_JAVA_HOME=25 aunque PATH tenga 11");
        assertEquals(stampAfterSh, Files.getLastModifiedTime(copyDir.resolve("build/classes/.compiled")),
                "ide.ps1 debe reutilizar build/ de ide.sh sin recompilar");

        Path vdiScript = WORKSPACE.resolve("prueba-vdi.ps1");
        String parseCmd = "$e=$null; $null=[System.Management.Automation.Language.Parser]::ParseFile('"
                + vdiScript.toString().replace("'", "''") + "',[ref]$null,[ref]$e); "
                + "if($e.Count -gt 0){ $e | ForEach-Object { Write-Error $_.Message }; exit 1 }";
        CliResult parseRes = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-Command", parseCmd);
        assertExitZero(parseRes, "prueba-vdi.ps1 debe pasar el parser de PowerShell");

        CliResult vdiFail11 = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", vdiScript.toString(),
                "-SkipCopilot", "-IdeJavaHome", fakeJdk11.toString());
        assertTrue(vdiFail11.exitCode() != 0, "prueba-vdi.ps1 con -IdeJavaHome JDK 11 debe fallar");
        String vdiOutErr = vdiFail11.stdout() + "\n" + vdiFail11.stderr();
        assertContains(vdiOutErr, "Java 25", "prueba-vdi.ps1 debe indicar Java 25");
        assertContains(vdiOutErr, "(versión 11)", "prueba-vdi.ps1 debe indicar version 11");
    }

    private static void test70_copilotHardenedDefaults(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        Map<String, String> dirtyEnv = new HashMap<>();
        dirtyEnv.put("FAKE_AGENT_MODE", "echo");
        dirtyEnv.put("FAKE_AGENT_DUMP_ENV", "1");
        dirtyEnv.put("COPILOT_ALLOW_ALL", "1");
        dirtyEnv.put("COPILOT_SKILLS_DIRS", "/tmp/skills");
        dirtyEnv.put("COPILOT_CUSTOM_INSTRUCTIONS_DIRS", "/tmp/instr");
        dirtyEnv.put("COPILOT_AUTO_UPDATE", "true");

        CliResult res = runCli(home, "", dirtyEnv, "ask", "demo", "Comprobar endurecimiento", "--no-update");
        assertExitZero(res, "ask con defaults endurecidos");

        String argsDefault = extractLineValue(res.stdout(), "FAKE_ARGS:");
        for (String expectedFlag : List.of(
                "-s",
                "--no-ask-user",
                "--no-auto-update",
                "--deny-tool=write",
                "--deny-tool=shell",
                "--deny-tool=memory",
                "--deny-tool=url",
                "--disable-builtin-mcps")) {
            assertContains(argsDefault, expectedFlag, "Debe incluir flag por defecto: " + expectedFlag);
        }

        assertNotContains(res.stdout(), "FAKE_ENV:COPILOT_ALLOW_ALL=", "COPILOT_ALLOW_ALL debe eliminarse");
        assertNotContains(res.stdout(), "FAKE_ENV:COPILOT_SKILLS_DIRS=", "COPILOT_SKILLS_DIRS debe eliminarse");
        assertNotContains(res.stdout(), "FAKE_ENV:COPILOT_CUSTOM_INSTRUCTIONS_DIRS=",
                "COPILOT_CUSTOM_INSTRUCTIONS_DIRS debe eliminarse");
        assertContains(res.stdout(), "FAKE_ENV:COPILOT_AUTO_UPDATE=false",
                "COPILOT_AUTO_UPDATE debe forzarse a false");

        // Configurabilidad: el usuario puede quitar flags en config.properties sin recompilar
        Path cfg = home.resolve("config.properties");
        Properties p = loadProps(cfg);
        p.setProperty("agent.args.base", "-s");
        p.setProperty("agent.args.readonly", "--deny-tool=write");
        saveProps(cfg, p);

        CliResult resCustom = runCli(home, "", dirtyEnv, "ask", "demo", "Flags reducidos", "--no-update");
        assertExitZero(resCustom, "ask con flags reducidos en config.properties");
        String argsCustom = extractLineValue(resCustom.stdout(), "FAKE_ARGS:");
        assertNotContains(argsCustom, "--no-ask-user", "config.properties debe poder quitar --no-ask-user");
        assertNotContains(argsCustom, "--no-auto-update", "config.properties debe poder quitar --no-auto-update");
        assertNotContains(argsCustom, "--deny-tool=url", "config.properties debe poder quitar --deny-tool=url");
        assertNotContains(argsCustom, "--disable-builtin-mcps",
                "config.properties debe poder quitar --disable-builtin-mcps");
    }

    private static void test71_copilotInfraErrorClassification(Path testDir) throws Exception {
        CliResult unitRes = runUnitCheck(testDir, "agent_error_classifier");
        assertExitZero(unitRes, "UnitChecks agent_error_classifier");

        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        String modelErr = "Error: Model \"claude-haiku-5.5\" from --model flag is not available.";
        CliResult cliModelFail = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "fail",
                "FAKE_AGENT_EXIT_CODE", "1",
                "FAKE_AGENT_STDERR", modelErr
        ), "ask", "demo", "Probar error modelo", "--no-update");
        assertTrue(cliModelFail.exitCode() != 0, "ask con error de modelo debe fallar");
        assertContains(cliModelFail.stderr(), "Copilot: modelo", "stderr CLI debe decir Copilot: modelo");
        assertContains(cliModelFail.stderr(), modelErr, "stderr CLI debe incluir linea exacta");

        CliResult cliGenericFail = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "fail",
                "FAKE_AGENT_EXIT_CODE", "2",
                "FAKE_AGENT_STDERR", "Error generico del proyecto"
        ), "ask", "demo", "Probar error generico", "--no-update");
        assertTrue(cliGenericFail.exitCode() != 0, "ask con error generico debe fallar");
        assertContains(cliGenericFail.stderr(), "Error generico del proyecto", "stderr debe conservar error generico");
        assertNotContains(cliGenericFail.stderr(), "Copilot:", "error generico no debe llevar prefijo Copilot:");

        CliResult cliZeroOk = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "reply",
                "FAKE_AGENT_REPLY", "He añadido el manejo del 401 y del proxy"
        ), "ask", "demo", "Probar codigo 0", "--no-update");
        assertExitZero(cliZeroOk, "ask con salida 0");
        assertNotContains(cliZeroOk.stderr(), "Copilot:", "con codigo 0 no se clasifica");

        assertExitZero(runServerHttpTest(testDir, "test67"), "ServerHttpTests test67");
    }

    private static void test72_pruebaVdiRedactionAndDiagnostics(Path testDir) throws Exception {
        String pwshExe = findPwshExecutable();
        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; test72 omitido)");
            return;
        }
        Path home = testDir.resolve("home");
        Files.createDirectories(home);
        Path vdiScript = WORKSPACE.resolve("prueba-vdi.ps1");
        List<String> vdiLines = Files.readAllLines(vdiScript, StandardCharsets.UTF_8);
        String header = String.join("\n", vdiLines.subList(0, vdiLines.indexOf("param(")));
        assertContains(header, "~/.m2", "La cabecera de prueba-vdi.ps1 debe avisar de ~/.m2");
        assertContains(header, "org.openrewrite.maven:rewrite-maven-plugin:6.46.1",
                "La cabecera de prueba-vdi.ps1 debe mencionar rewrite-maven-plugin:6.46.1");
        assertContains(header, "org.openrewrite.recipe:rewrite-migrate-java:3.42.1",
                "La cabecera de prueba-vdi.ps1 debe mencionar rewrite-migrate-java:3.42.1");
        String escapedPath = vdiScript.toString().replace("'", "''");

        String psScript = String.join("\n",
                "$ErrorActionPreference = 'Stop'",
                "$errors = $null",
                "$ast = [System.Management.Automation.Language.Parser]::ParseFile('" + escapedPath + "', [ref]$null, [ref]$errors)",
                "if ($errors -and $errors.Count -gt 0) { throw ('Parse errors: ' + ($errors.Message -join '; ')) }",
                "$fnNames = @('Redact-VdiReport', 'Parse-CopilotPlanJsonl', 'Test-CopilotHelpFlags', 'Classify-MavenOutcome', 'Get-MavenOutcomeAdvice')",
                "foreach ($name in $fnNames) {",
                "  $fnAst = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq $name }, $true)",
                "  if (-not $fnAst) { throw ('Falta funcion en prueba-vdi.ps1: ' + $name) }",
                "  . ([scriptblock]::Create($fnAst.Extent.Text))",
                "}",
                "$trap = @(",
                "  'Usuario: usuario1 en equipo VDI-CORP-42 (VDI-CORP-42.empresa.local) dominio CORPDOM',",
                "  'Correos: juan.perez@empresa.es y ops+ci@corp.example.com',",
                "  'Rutas: C:\\Users\\usuario1\\Proyectos\\demo y C:\\Users\\otro\\.m2\\settings.xml'",
                ") -join \"`n\"",
                "$redacted = Redact-VdiReport -Text $trap -UserName 'usuario1' -ComputerName 'VDI-CORP-42' -UserDomain 'CORPDOM' -UserProfile 'C:\\Users\\usuario1'",
                "foreach ($leak in @('usuario1', 'VDI-CORP-42', 'CORPDOM', 'juan.perez@empresa.es', 'ops+ci@corp.example.com', 'C:\\Users\\otro')) {",
                "  if ($redacted.Contains($leak)) { throw ('Fuga tras redactar: ' + $leak + ' en ' + $redacted) }",
                "}",
                "if (-not $redacted.Contains('%USERPROFILE%\\Proyectos\\demo')) { throw ('Falta %USERPROFILE%\\Proyectos\\demo: ' + $redacted) }",
                "if (-not $redacted.Contains('%USERPROFILE%\\.m2\\settings.xml')) { throw ('Falta %USERPROFILE%\\.m2\\settings.xml: ' + $redacted) }",
                "$jsonl = @(",
                "  'linea no json',",
                "  '{\"type\":\"session.auto_mode_resolved\",\"data\":{\"availableModels\":[\"modelo-pequeno-1\",\"gpt-5-mini\"],\"chosenModel\":\"modelo-pequeno-1\"}}',",
                "  '{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":364984000}}',",
                "  '{\"type\":\"result\",\"usage\":{\"premiumRequests\":1}}'",
                ")",
                "$plan = Parse-CopilotPlanJsonl $jsonl",
                "if ($plan.ChosenModel -ne 'modelo-pequeno-1') { throw ('ChosenModel inesperado: ' + $plan.ChosenModel) }",
                "if ($plan.AvailableModels -notmatch 'gpt-5-mini') { throw ('AvailableModels inesperado: ' + $plan.AvailableModels) }",
                "if ($plan.NanoAiu -ne '364984000') { throw ('NanoAiu inesperado: ' + $plan.NanoAiu) }",
                "if ($plan.Credits -ne '0.365') { throw ('Credits inesperado: ' + $plan.Credits) }",
                "if ($plan.PremiumRequests -ne '1') { throw ('PremiumRequests inesperado: ' + $plan.PremiumRequests) }",
                "$emptyPlan = Parse-CopilotPlanJsonl @()",
                "if ($emptyPlan.ChosenModel -ne 'no sale' -or $emptyPlan.NanoAiu -ne 'no sale' -or $emptyPlan.PremiumRequests -ne 'no sale') { throw 'Plan vacio debe decir no sale' }",
                "$fullHelp = @'",
                "  -s, --silent",
                "  --no-ask-user",
                "  --no-auto-update",
                "  --deny-tool [<tools>...]",
                "  --allow-tool [<tools>...]",
                "  --disable-builtin-mcps",
                "'@",
                "if ((Test-CopilotHelpFlags $fullHelp).Count -ne 0) { throw 'Help completo no debe dar faltantes' }",
                "$partialHelp = \"  -s, --silent`n  --deny-tool`n  --allow-tool`n  --no-auto-update\"",
                "$missing = Test-CopilotHelpFlags $partialHelp",
                "$joined = $missing -join \"`n\"",
                "if ($joined -notmatch 'FALTA --no-ask-user:.*agent\\.args\\.\\* en config\\.properties') { throw ('Falta aviso --no-ask-user: ' + $joined) }",
                "if ($joined -notmatch 'FALTA --disable-builtin-mcps:') { throw ('Falta aviso --disable-builtin-mcps: ' + $joined) }",
                "if ((Classify-MavenOutcome 0 'PKIX path building failed') -ne 'ok') { throw 'exit 0 debe ser ok' }",
                "foreach ($certMsg in @(",
                "  'Caused by: sun.security.validator.ValidatorException: PKIX path building failed',",
                "  'unable to find valid certification path to requested target',",
                "  'javax.net.ssl.SSLHandshakeException: Remote host terminated',",
                "  'Could not transfer artifact foo: PKIX path building failed'",
                ")) {",
                "  if ((Classify-MavenOutcome 1 $certMsg) -ne 'certificado') { throw ('Debio ser certificado: ' + $certMsg) }",
                "}",
                "$expectedCertAdvice = 'Maven no conf' + [char]0xED + 'a en el certificado de la red de la empresa. No es un fallo de IdeFalso.'",
                "if ((Get-MavenOutcomeAdvice 'certificado') -ne $expectedCertAdvice) { throw 'Aviso certificado inesperado' }",
                "foreach ($proxyMsg in @(",
                "  'status code: 407, reason phrase: Proxy Authentication Required',",
                "  'HTTP 407 from corporate gateway',",
                "  'Proxy Authentication Required'",
                ")) {",
                "  if ((Classify-MavenOutcome 1 $proxyMsg) -ne 'proxy') { throw ('Debio ser proxy: ' + $proxyMsg) }",
                "}",
                "foreach ($notProxy in @('version 1.407.0 failed', 'error code407x')) {",
                "  if ((Classify-MavenOutcome 1 $notProxy) -eq 'proxy') { throw ('Falso positivo proxy: ' + $notProxy) }",
                "}",
                "foreach ($netMsg in @(",
                "  'java.net.UnknownHostException: repo.maven.apache.org',",
                "  'connect timed out',",
                "  'Connection timed out',",
                "  'Network is unreachable',",
                "  'No route to host',",
                "  'Connection refused'",
                ")) {",
                "  if ((Classify-MavenOutcome 1 $netMsg) -ne 'sin red') { throw ('Debio ser sin red: ' + $netMsg) }",
                "}",
                "$noEsta = 'no est' + [char]0xE1",
                "foreach ($missingMsg in @(",
                "  'Could not find artifact org.openrewrite.maven:rewrite-maven-plugin:pom:6.46.1',",
                "  \"Couldn't resolve artifact: Could not transfer artifact org.openrewrite.recipe:rewrite-migrate-java:jar:3.42.1\",",
                "  'Failure to find org.openrewrite:foo:1.0 in https://repo.maven.apache.org'",
                ")) {",
                "  if ((Classify-MavenOutcome 1 $missingMsg) -ne $noEsta) { throw ('Debio ser no esta: ' + $missingMsg) }",
                "}",
                "if ((Classify-MavenOutcome 1 'COMPILATION ERROR') -ne 'otro') { throw 'Error generico debe ser otro' }",
                "if ((Classify-MavenOutcome 1 'UnknownHostException' $true) -ne 'otro') { throw 'TimedOut debe ser otro' }"
        );

        CliResult res = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-Command", psScript);
        assertExitZero(res, "test72 pwsh checks sobre prueba-vdi.ps1");
    }

    private static void test73_pruebaVdiWindowsArgQuotingUnit(Path testDir) throws Exception {
        String pwshExe = findPwshExecutable();
        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; test73 omitido)");
            return;
        }
        Path home = testDir.resolve("home");
        Files.createDirectories(home);
        Path vdiScript = WORKSPACE.resolve("prueba-vdi.ps1");
        String escapedPath = vdiScript.toString().replace("'", "''");

        String psScript = String.join("\n",
                "$ErrorActionPreference = 'Stop'",
                "$errors = $null",
                "$ast = [System.Management.Automation.Language.Parser]::ParseFile('" + escapedPath + "', [ref]$null, [ref]$errors)",
                "if ($errors -and $errors.Count -gt 0) { throw ('Parse errors: ' + ($errors.Message -join '; ')) }",
                "$fnNames = @('Format-WindowsArguments', 'Format-CmdBatchArguments')",
                "foreach ($name in $fnNames) {",
                "  $fnAst = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq $name }, $true)",
                "  if (-not $fnAst) { throw ('Falta funcion en prueba-vdi.ps1: ' + $name) }",
                "  . ([scriptblock]::Create($fnAst.Extent.Text))",
                "}",
                "function Assert-Eq([string]$Expected, [string]$Actual, [string]$Label) {",
                "  if ($Expected -cne $Actual) { throw ($Label + ' | esperado=[' + $Expected + '] actual=[' + $Actual + ']') }",
                "}",
                "Assert-Eq '\"\"' (Format-WindowsArguments @('')) 'vacio array'",
                "Assert-Eq '\"\"' (Format-WindowsArguments '') 'vacio escalar'",
                "Assert-Eq '\"a b\"' (Format-WindowsArguments @('a b')) 'espacio'",
                "Assert-Eq '\"a\\\"b\"' (Format-WindowsArguments @('a\"b')) 'comilla interna'",
                "Assert-Eq '\"C:\\Program Files\\x\\\\\"' (Format-WindowsArguments @('C:\\Program Files\\x\\')) 'barra final con espacio'",
                "Assert-Eq 'C:\\sin\\espacios' (Format-WindowsArguments @('C:\\sin\\espacios')) 'sin espacios'",
                "$joinedExpected = '\"\" \"a b\" \"a\\\"b\" \"C:\\Program Files\\x\\\\\" C:\\sin\\espacios'",
                "$joinedActual = Format-WindowsArguments @('', 'a b', 'a\"b', 'C:\\Program Files\\x\\', 'C:\\sin\\espacios')",
                "Assert-Eq $joinedExpected $joinedActual 'linea combinada'",
                "Assert-Eq (\"`\"a`tb`\"\") (Format-WindowsArguments @(\"a`tb\")) 'tabulador'",
                "Assert-Eq '\"a\\\\\\\"b\"' (Format-WindowsArguments @('a\\\"b')) 'barra antes de comilla'",
                "Assert-Eq '\"C:\\Program Files\\x\\\\\\\\\"' (Format-WindowsArguments @('C:\\Program Files\\x\\\\')) 'doble barra final'",
                "$cmdLine1 = Format-CmdBatchArguments -BatchPath 'C:\\Program Files\\Maven\\bin\\mvn.cmd' -Arguments @('-B', '-U', 'dependency:get', '-Dartifact=org.openrewrite.maven:rewrite-maven-plugin:6.46.1')",
                "Assert-Eq '/d /s /c \"\"C:\\Program Files\\Maven\\bin\\mvn.cmd\" -B -U dependency:get -Dartifact=org.openrewrite.maven:rewrite-maven-plugin:6.46.1\"' $cmdLine1 'cmd.exe mvn.cmd'",
                "$cmdLine2 = Format-CmdBatchArguments -BatchPath 'C:\\Program Files\\Maven\\bin\\mvn.cmd' -Arguments @('-Dfoo=a b')",
                "Assert-Eq '/d /s /c \"\"C:\\Program Files\\Maven\\bin\\mvn.cmd\" \"-Dfoo=a b\"\"' $cmdLine2 'cmd.exe arg con espacio'",
                "$spCalls = $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.CommandAst] -and $n.GetCommandName() -eq 'Start-Process' }, $true)",
                "if ($spCalls.Count -lt 6) { throw ('Se esperaban al menos 6 Start-Process en prueba-vdi.ps1, encontrados: ' + $spCalls.Count) }",
                "foreach ($call in $spCalls) {",
                "  $elems = $call.CommandElements",
                "  $argExpr = $null",
                "  for ($i = 0; $i -lt $elems.Count; $i++) {",
                "    if ($elems[$i] -is [System.Management.Automation.Language.CommandParameterAst] -and $elems[$i].ParameterName -eq 'ArgumentList') {",
                "      if ($i + 1 -lt $elems.Count) { $argExpr = $elems[$i + 1] }",
                "      break",
                "    }",
                "  }",
                "  if ($null -eq $argExpr) { throw ('Start-Process sin -ArgumentList en linea ' + $call.Extent.StartLineNumber) }",
                "  if ($argExpr -is [System.Management.Automation.Language.ArrayExpressionAst] -or $argExpr -is [System.Management.Automation.Language.ArrayLiteralAst] -or $argExpr -is [System.Management.Automation.Language.ParenExpressionAst]) {",
                "    throw ('Start-Process pasa lista/array en -ArgumentList (debe ser cadena unica) en linea ' + $call.Extent.StartLineNumber + ': ' + $argExpr.Extent.Text)",
                "  }",
                "}"
        );

        CliResult res = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-Command", psScript);
        assertExitZero(res, "test73 Format-WindowsArguments y Start-Process AST");
    }

    private static void test74_pruebaVdiEndToEndPathsWithSpaces(Path testDir) throws Exception {
        String pwshExe = findPwshExecutable();
        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; test74 omitido)");
            return;
        }
        boolean isWin = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

        Path ideCopyDir = testDir.resolve("Ide Falso Con Espacios");
        Files.createDirectories(ideCopyDir);
        Files.copy(WORKSPACE.resolve("prueba-vdi.ps1"), ideCopyDir.resolve("prueba-vdi.ps1"));
        Files.copy(WORKSPACE.resolve("ide.ps1"), ideCopyDir.resolve("ide.ps1"));
        copyTree(WORKSPACE.resolve("src"), ideCopyDir.resolve("src"));
        copyTree(WORKSPACE.resolve("tests/fixtures/vdi-maven"), ideCopyDir.resolve("tests/fixtures/vdi-maven"));
        // Un clon de verdad: PV1 pide un repo git y una fila NO hace salir al script con 1
        gitExec(ideCopyDir, "init", "-q");
        gitExec(ideCopyDir, "-c", "user.name=Test", "-c", "user.email=test@example.com", "add", "--",
                "prueba-vdi.ps1", "ide.ps1", "src", "tests");
        gitExec(ideCopyDir, "-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-q", "-m", "copia");

        Path fakeMvnDir = testDir.resolve("Maven Con Espacios");
        Files.createDirectories(fakeMvnDir);
        if (isWin) {
            Path mvnCmd = fakeMvnDir.resolve("mvn.cmd");
            Files.writeString(mvnCmd, "@echo off\r\necho BUILD SUCCESS\r\nexit /b 0\r\n", StandardCharsets.UTF_8);
        } else {
            Path mvnSh = fakeMvnDir.resolve("mvn");
            Files.writeString(mvnSh, "#!/bin/sh\necho \"BUILD SUCCESS\"\nexit 0\n", StandardCharsets.UTF_8);
            mvnSh.toFile().setExecutable(true);
        }

        Path reportFile = testDir.resolve("informe con espacios.txt");
        String basePath = System.getenv("PATH") == null ? "" : System.getenv("PATH");
        String pathWithFakeMvn = fakeMvnDir.toAbsolutePath().normalize() + File.pathSeparator + basePath;
        String realJava25Home = Path.of(JAVA_EXE).toRealPath().getParent().getParent().toString();

        CliResult res = runProcessInDir(
                ideCopyDir,
                testDir.resolve("unused-home"),
                "",
                Map.of("PATH", pathWithFakeMvn),
                pwshExe, "-NoProfile", "-NonInteractive",
                "-File", ideCopyDir.resolve("prueba-vdi.ps1").toString(),
                "-IdeJavaHome", realJava25Home,
                "-OutputReport", reportFile.toString(),
                "-SkipCopilot", "-SinVentana");
        assertExitZero(res, "prueba-vdi.ps1 -SkipCopilot con rutas con espacios");
        assertTrue(Files.isRegularFile(reportFile), "Debe generarse el informe en " + reportFile);

        String report = Files.readString(reportFile, StandardCharsets.UTF_8);
        assertContains(report, "=== PARA RELLENAR A MANO EN LA VDI ===", "El informe debe llegar hasta el final");
        assertContains(report, "build1 exit=0, build2 exit=0", "Los dos builds simultaneos deben salir con 0");
        assertContains(report, "Tests HTTP: todos OK", "Los tests HTTP deben pasar");
        assertContains(report, "[4] Ask con Copilot: OMITIDO (-SkipCopilot)", "Ask debe omitirse con -SkipCopilot");
        assertNotContains(report.toUpperCase(Locale.ROOT), "FALLO", "El informe no debe contener FALLO:\n" + report);

        String openRewriteLine = extractLineValue(report, "    Maven y OpenRewrite: ");
        assertContains(openRewriteLine, "plugin: ok (", "plugin debe dar ok en OpenRewrite: " + openRewriteLine);
        assertContains(openRewriteLine, "receta: ok (", "receta debe dar ok en OpenRewrite: " + openRewriteLine);
    }

    private static void test75_precompiledFakeAgent(Path testDir) throws Exception {
        assertTrue(Files.isRegularFile(TEST_CLASSES.resolve("FakeAgent.class")),
                "FakeAgent.class debe compilarse en TEST_CLASSES");

        Path homeRt = testDir.resolve("home-rt");
        setupFakeAgentHome(homeRt, Map.of());
        Properties propsRt = loadProps(homeRt.resolve("config.properties"));
        String cmdRt = propsRt.getProperty("agent.command", "");
        assertContains(cmdRt, "-cp", "RunTests agent.command debe usar -cp: " + cmdRt);
        assertContains(cmdRt, "FakeAgent", "RunTests agent.command debe invocar FakeAgent: " + cmdRt);
        assertNotContains(cmdRt, "FakeAgent.java", "RunTests agent.command no debe lanzar FakeAgent.java desde fuente: " + cmdRt);

        Path cfg51 = SUITE_ROOT.resolve("51_http401MissingAndInvalidTokenAndCookieAuth/home/config.properties");
        assertTrue(Files.isRegularFile(cfg51), "Debe existir config.properties de test51: " + cfg51);
        Properties propsHttp = loadProps(cfg51);
        String cmdHttp = propsHttp.getProperty("agent.command", "");
        assertContains(cmdHttp, "-cp", "ServerHttpTests agent.command debe usar -cp: " + cmdHttp);
        assertContains(cmdHttp, "FakeAgent", "ServerHttpTests agent.command debe invocar FakeAgent: " + cmdHttp);
        assertNotContains(cmdHttp, "FakeAgent.java", "ServerHttpTests agent.command no debe lanzar FakeAgent.java desde fuente: " + cmdHttp);
    }

    private static void test76_aotCacheJarServeTrainAndFallback(Path testDir) throws Exception {
        // Subcaso A: serve --aot-train arranca, ejercita rutas basicas y sale limpio sin ensuciar cwd
        Path homeTrain = testDir.resolve("home-train");
        Path cwdRepo = createGitRepo(testDir.resolve("cwd-repo"));
        CliResult trainRes = runCliInDir(cwdRepo, homeTrain, "", Map.of(), "serve", "--aot-train");
        assertExitZero(trainRes, "serve --aot-train");
        assertTrue(trainRes.durationMs() < 10_000L,
                "serve --aot-train debe terminar rapido, tardo " + trainRes.durationMs() + " ms");
        assertEquals("", runSimpleOut(cwdRepo, "git", "status", "--porcelain").trim(),
                "serve --aot-train no debe ensuciar el repo cwd");

        boolean isWin = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (!isWin) {
            Path copySh = testDir.resolve("launcher-sh-aot");
            Files.createDirectories(copySh);
            Path ideSh = copySh.resolve("ide.sh");
            Files.copy(WORKSPACE.resolve("ide.sh"), ideSh);
            ideSh.toFile().setExecutable(true);
            copyTree(WORKSPACE.resolve("src"), copySh.resolve("src"));

            Path homeSh = testDir.resolve("home-sh");
            Files.createDirectories(homeSh);

            CliResult r1 = runProcess(homeSh, "", Map.of(), ideSh.toString(), "repo", "list");
            assertExitZero(r1, "ide.sh repo list #1");
            assertContains(r1.stdout(), "(sin repositorios registrados)", "stdout debe mostrar lista vacia");
            assertNotContains(r1.stderr(), "[warning]", "stderr no debe tener avisos AOT tras compilar");
            assertNotContains(r1.stderr(), "[error]", "stderr no debe tener errores AOT tras compilar");

            Path buildDir = copySh.resolve("build");
            Path jarFile = buildDir.resolve("idefalso.jar");
            Path cliAot = buildDir.resolve("ide-cli.aot");
            Path srvAot = buildDir.resolve("ide-serve.aot");
            Path aotStamp = buildDir.resolve(".aot.stamp");
            assertTrue(Files.isRegularFile(jarFile), "Debe crearse build/idefalso.jar");
            assertTrue(Files.isRegularFile(cliAot), "Debe crearse build/ide-cli.aot");
            assertTrue(Files.isRegularFile(srvAot), "Debe crearse build/ide-serve.aot");
            assertTrue(Files.isRegularFile(aotStamp), "Debe crearse build/.aot.stamp");

            // Arrancar ide.sh serve con ide-serve.aot y comprobar GET / y /api/status
            Path srvCwd = testDir.resolve("srv-sh-cwd");
            Files.createDirectories(srvCwd);
            ProcessBuilder pbSrv = new ProcessBuilder(ideSh.toString(), "serve");
            pbSrv.directory(srvCwd.toFile());
            pbSrv.redirectErrorStream(true);
            pbSrv.environment().put("IDEFALSO_HOME", homeSh.toString());
            Process srvProc = pbSrv.start();
            try {
                BufferedReader br = new BufferedReader(new InputStreamReader(srvProc.getInputStream(), StandardCharsets.UTF_8));
                String urlLine = null;
                long deadline = System.currentTimeMillis() + 8_000L;
                StringBuilder srvLogs = new StringBuilder();
                while (System.currentTimeMillis() < deadline) {
                    if (br.ready()) {
                        String line = br.readLine();
                        if (line == null) {
                            break;
                        }
                        srvLogs.append(line).append('\n');
                        if (line.contains("http://127.0.0.1:")) {
                            urlLine = line;
                            break;
                        }
                    } else if (!srvProc.isAlive()) {
                        break;
                    } else {
                        Thread.sleep(20);
                    }
                }
                assertTrue(urlLine != null, "ide.sh serve debe imprimir la URL. Logs:\n" + srvLogs);
                Matcher um = Pattern.compile("(http://127\\.0\\.0\\.1:\\d+)/\\?token=([0-9a-fA-F]+)").matcher(urlLine);
                assertTrue(um.find(), "Formato de URL invalido: " + urlLine);
                String baseUrl = um.group(1);
                String token = um.group(2);
                HttpClient noRedir = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
                HttpResponse<String> auth = noRedir.send(
                        HttpRequest.newBuilder(URI.create(baseUrl + "/?token=" + token)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                String cookie = auth.headers().firstValue("Set-Cookie").orElse("").split(";", 2)[0].trim();
                assertTrue(!cookie.isEmpty(), "Debe devolver cookie de sesion");
                HttpResponse<String> htmlResp = noRedir.send(
                        HttpRequest.newBuilder(URI.create(baseUrl + "/")).header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, htmlResp.statusCode(), "GET / debe devolver 200");
                assertContains(htmlResp.body(), "<!DOCTYPE html>", "GET / debe devolver HTML");
                HttpResponse<String> statusResp = noRedir.send(
                        HttpRequest.newBuilder(URI.create(baseUrl + "/api/status")).header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, statusResp.statusCode(), "GET /api/status debe devolver 200");
            } finally {
                srvProc.destroy();
                if (!srvProc.waitFor(5, TimeUnit.SECONDS)) {
                    srvProc.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
                    srvProc.destroyForcibly();
                }
            }

            // Trampa de E1: JAR modificado sin actualizar .aot.stamp -> exit 0, stdout limpio, aviso en stderr
            Path extraDir = testDir.resolve("jar-extra");
            Files.createDirectories(extraDir);
            Files.writeString(extraDir.resolve("stale-marker.txt"), "stale", StandardCharsets.UTF_8);
            var jarTool = ToolProvider.findFirst("jar")
                    .orElseThrow(() -> new IllegalStateException("Falta herramienta jar"));
            int jrc = jarTool.run(System.out, System.err,
                    "--create", "--file", jarFile.toString(),
                    "-C", buildDir.resolve("classes").toString(), ".",
                    "-C", extraDir.toString(), "stale-marker.txt");
            assertEquals(0, jrc, "jar tool debe empaquetar jar modificado");

            CliResult rStale = runProcess(homeSh, "", Map.of(), ideSh.toString(), "repo", "list");
            assertExitZero(rStale, "ide.sh con cache .aot vieja debe seguir saliendo con 0");
            assertContains(rStale.stdout(), "(sin repositorios registrados)", "stdout debe seguir limpio con cache vieja");
            assertNotContains(rStale.stdout(), "[warning]", "stdout no debe contener [warning]");
            assertNotContains(rStale.stdout(), "[error]", "stdout no debe contener [error]");
            assertNotContains(rStale.stdout(), "[aot]", "stdout no debe contener [aot]");
            assertTrue(rStale.stderr().contains("[warning]") || rStale.stderr().contains("[error]")
                            || rStale.stderr().toLowerCase(Locale.ROOT).contains("aot"),
                    "stderr debe recibir el aviso AOT con cache desalineada: " + rStale.stderr());

            // Sin cache .aot -> arranca sin ella
            Files.deleteIfExists(cliAot);
            Files.deleteIfExists(srvAot);
            CliResult rNoAot = runProcess(homeSh, "", Map.of(), ideSh.toString(), "repo", "list");
            assertExitZero(rNoAot, "ide.sh sin ficheros .aot debe arrancar sin errores");
            assertContains(rNoAot.stdout(), "(sin repositorios registrados)", "stdout sin .aot");

            // Regeneracion al cambiar .aot.stamp
            Files.writeString(aotStamp, "fake-jdk|25.0.0-old\n", StandardCharsets.UTF_8);
            CliResult rRegen = runProcess(homeSh, "", Map.of(), ideSh.toString(), "repo", "list");
            assertExitZero(rRegen, "ide.sh debe regenerar al cambiar .aot.stamp");
            assertTrue(Files.isRegularFile(cliAot), "ide-cli.aot debe regenerarse");
            assertTrue(Files.isRegularFile(srvAot), "ide-serve.aot debe regenerarse");
            assertNotContains(Files.readString(aotStamp, StandardCharsets.UTF_8), "fake-jdk",
                    ".aot.stamp debe actualizarse");

            // Fallo de entrenamiento (directorio bloqueando ide-cli.aot) -> nunca bloquea
            Files.deleteIfExists(cliAot);
            Files.createDirectory(cliAot);
            Files.writeString(aotStamp, "fake-jdk|25.0.0-old\n", StandardCharsets.UTF_8);
            CliResult rFailTrain = runProcess(homeSh, "", Map.of(), ideSh.toString(), "repo", "list");
            assertExitZero(rFailTrain, "ide.sh nunca debe fallar si falla el entrenamiento AOT");
            assertContains(rFailTrain.stdout(), "(sin repositorios registrados)",
                    "stdout debe funcionar aunque falle entrenamiento AOT");
            deleteTree(cliAot);
        }

        String pwshExe = findPwshExecutable();
        if (pwshExe != null) {
            Path copyPs = testDir.resolve("launcher-ps-aot");
            Files.createDirectories(copyPs);
            Path idePs1 = copyPs.resolve("ide.ps1");
            Files.copy(WORKSPACE.resolve("ide.ps1"), idePs1);
            copyTree(WORKSPACE.resolve("src"), copyPs.resolve("src"));
            Path homePs = testDir.resolve("home-ps");
            Files.createDirectories(homePs);

            CliResult p1 = runProcess(homePs, "", Map.of(),
                    pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
            assertExitZero(p1, "ide.ps1 repo list #1");
            assertContains(p1.stdout(), "(sin repositorios registrados)", "ide.ps1 stdout vacio");

            Path psBuild = copyPs.resolve("build");
            Path psJar = psBuild.resolve("idefalso.jar");
            Path psCliAot = psBuild.resolve("ide-cli.aot");
            Path psSrvAot = psBuild.resolve("ide-serve.aot");
            Path psAotStamp = psBuild.resolve(".aot.stamp");
            assertTrue(Files.isRegularFile(psJar), "ide.ps1 debe crear idefalso.jar");
            assertTrue(Files.isRegularFile(psCliAot), "ide.ps1 debe crear ide-cli.aot");
            assertTrue(Files.isRegularFile(psSrvAot), "ide.ps1 debe crear ide-serve.aot");
            assertTrue(Files.isRegularFile(psAotStamp), "ide.ps1 debe crear .aot.stamp");

            Path extraDir = testDir.resolve("ps-jar-extra");
            Files.createDirectories(extraDir);
            Files.writeString(extraDir.resolve("stale.txt"), "stale", StandardCharsets.UTF_8);
            var jarTool = ToolProvider.findFirst("jar")
                    .orElseThrow(() -> new IllegalStateException("Falta herramienta jar"));
            assertEquals(0, jarTool.run(System.out, System.err,
                    "--create", "--file", psJar.toString(),
                    "-C", psBuild.resolve("classes").toString(), ".",
                    "-C", extraDir.toString(), "stale.txt"), "jar tool ps1");

            CliResult pStale = runProcess(homePs, "", Map.of(),
                    pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
            assertExitZero(pStale, "ide.ps1 con cache vieja");
            assertContains(pStale.stdout(), "(sin repositorios registrados)", "ide.ps1 stdout limpio con cache vieja");
            assertNotContains(pStale.stdout(), "[warning]", "ide.ps1 stdout sin [warning]");
            assertNotContains(pStale.stdout(), "[error]", "ide.ps1 stdout sin [error]");

            Files.deleteIfExists(psCliAot);
            CliResult pNoAot = runProcess(homePs, "", Map.of(),
                    pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
            assertExitZero(pNoAot, "ide.ps1 sin ide-cli.aot");
            assertContains(pNoAot.stdout(), "(sin repositorios registrados)", "ide.ps1 stdout sin .aot");

            Files.writeString(psAotStamp, "fake-jdk|25.0.0-old\n", StandardCharsets.UTF_8);
            CliResult pRegen = runProcess(homePs, "", Map.of(),
                    pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
            assertExitZero(pRegen, "ide.ps1 debe regenerar al cambiar .aot.stamp");
            assertTrue(Files.isRegularFile(psCliAot), "ide.ps1 debe regenerar ide-cli.aot");
        }
    }

    private static void test77_powershellAotMoveFailureFallbackAndCleanup(Path testDir) throws Exception {
        String pwshExe = findPwshExecutable();
        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; test77 omitido)");
            return;
        }
        Path home = testDir.resolve("home");
        Files.createDirectories(home);

        Path copyDir = testDir.resolve("launcher-e1b");
        Files.createDirectories(copyDir);
        Path idePs1 = copyDir.resolve("ide.ps1");
        Files.copy(WORKSPACE.resolve("ide.ps1"), idePs1);
        copyTree(WORKSPACE.resolve("src"), copyDir.resolve("src"));

        Path buildDir = copyDir.resolve("build");
        Path classesDir = buildDir.resolve("classes");
        Path stamp = classesDir.resolve(".compiled");
        Path jarFile = buildDir.resolve("idefalso.jar");
        Path cliAot = buildDir.resolve("ide-cli.aot");
        Path srvAot = buildDir.resolve("ide-serve.aot");
        Path aotStamp = buildDir.resolve(".aot.stamp");
        Path ideJava = copyDir.resolve("src/ide/Ide.java");

        // Base V1
        CliResult baseRes = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(baseRes, "ide.ps1 base V1");
        assertContains(baseRes.stdout(), "(sin repositorios registrados)", "base V1 stdout");
        assertTrue(Files.isRegularFile(jarFile), "base V1 debe crear idefalso.jar");
        assertTrue(Files.isRegularFile(cliAot), "base V1 debe crear ide-cli.aot");
        assertTrue(Files.isRegularFile(srvAot), "base V1 debe crear ide-serve.aot");
        assertTrue(Files.isRegularFile(aotStamp), "base V1 debe crear .aot.stamp");

        // Subcaso A: destino idefalso.jar bloqueado por un directorio, sin mocks, fuentes -> V2
        String srcV1 = Files.readString(ideJava, StandardCharsets.UTF_8);
        String srcV2 = srcV1.replace("(sin repositorios registrados)", "(sin repositorios registrados E1B_V2)");
        assertTrue(!srcV1.equals(srcV2), "Debe poder actualizarse el marcador a E1B_V2 en Ide.java");
        Files.writeString(ideJava, srcV2, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(stamp, FileTime.from(Files.getLastModifiedTime(stamp).toInstant().minusSeconds(10)));
        Files.setLastModifiedTime(ideJava, FileTime.from(Instant.now()));

        Files.deleteIfExists(jarFile);
        Files.createDirectories(jarFile);
        Files.writeString(jarFile.resolve("keep.txt"), "keep", StandardCharsets.UTF_8);

        CliResult resA = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(resA, "Subcaso A: ide.ps1 con idefalso.jar bloqueado por directorio");
        assertContains(resA.stdout(), "(sin repositorios registrados E1B_V2)",
                "Subcaso A debe ejecutar clases nuevas V2");
        assertTrue(!Files.exists(aotStamp), "Subcaso A no debe dejar .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Subcaso A no debe dejar .tmp-*");
        assertTrue(Files.isDirectory(jarFile), "Subcaso A no debe destruir el directorio destino");
        assertTrue(Files.isRegularFile(jarFile.resolve("keep.txt")), "Subcaso A debe respetar contenido del directorio");

        // Recuperacion tras Subcaso A
        deleteTree(jarFile);
        CliResult recA = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(recA, "Recuperacion Subcaso A");
        assertContains(recA.stdout(), "(sin repositorios registrados E1B_V2)", "Recuperacion Subcaso A stdout V2");
        assertTrue(Files.isRegularFile(jarFile), "Recuperacion Subcaso A debe recrear idefalso.jar");
        assertTrue(Files.isRegularFile(cliAot), "Recuperacion Subcaso A debe recrear ide-cli.aot");
        assertTrue(Files.isRegularFile(srvAot), "Recuperacion Subcaso A debe recrear ide-serve.aot");
        assertTrue(Files.isRegularFile(aotStamp), "Recuperacion Subcaso A debe recrear .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Recuperacion Subcaso A no debe dejar .tmp-*");

        // Subcaso B: fichero regular idefalso.jar V2 bloqueado (WriteError no terminante), fuentes -> V3
        String srcV3 = srcV2.replace("(sin repositorios registrados E1B_V2)", "(sin repositorios registrados E1B_V3)");
        assertTrue(!srcV2.equals(srcV3), "Debe poder actualizarse el marcador a E1B_V3 en Ide.java");
        Files.writeString(ideJava, srcV3, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(stamp, FileTime.from(Files.getLastModifiedTime(stamp).toInstant().minusSeconds(10)));
        Files.setLastModifiedTime(ideJava, FileTime.from(Instant.now()));

        Path wrapper = testDir.resolve("run-locked-target.ps1");
        String wrapperScript = """
                param(
                    [Parameter(Mandatory=$true)][string]$ScriptPath,
                    [Parameter(Mandatory=$true)][string]$LockedTarget
                )
                $global:E1bLockedFull = [System.IO.Path]::GetFullPath($LockedTarget)

                function script:Test-E1bLockedPath {
                    param([string[]]$CandidatePaths)
                    if ($null -eq $CandidatePaths) { return $false }
                    foreach ($p in $CandidatePaths) {
                        if ([string]::IsNullOrWhiteSpace($p)) { continue }
                        if ($p -like 'Env:*') { continue }
                        try {
                            if ([System.IO.Path]::GetFullPath($p) -eq $global:E1bLockedFull) {
                                return $true
                            }
                        } catch {
                        }
                    }
                    return $false
                }

                function global:Move-Item {
                    [CmdletBinding()]
                    param(
                        [Parameter(Position=0, ValueFromPipeline=$true)][string[]]$Path,
                        [Parameter(Position=1)][string]$Destination,
                        [switch]$Force
                    )
                    $destMatch = $false
                    if (-not [string]::IsNullOrWhiteSpace($Destination)) {
                        try {
                            if ([System.IO.Path]::GetFullPath($Destination) -eq $global:E1bLockedFull) {
                                $destMatch = $true
                            }
                        } catch {
                        }
                    }
                    if ($destMatch -or (Test-E1bLockedPath $Path)) {
                        $ex = New-Object System.IO.IOException "Simulated file lock on $global:E1bLockedFull"
                        $err = New-Object System.Management.Automation.ErrorRecord($ex, 'E1bSimulatedLock', [System.Management.Automation.ErrorCategory]::WriteError, $global:E1bLockedFull)
                        $PSCmdlet.WriteError($err)
                        return
                    }
                    $fwd = @{}
                    foreach ($k in @('Path','Destination','Force','ErrorAction')) {
                        if ($PSBoundParameters.ContainsKey($k)) { $fwd[$k] = $PSBoundParameters[$k] }
                    }
                    Microsoft.PowerShell.Management\\Move-Item @fwd
                }

                function global:Remove-Item {
                    [CmdletBinding()]
                    param(
                        [Parameter(Position=0, ValueFromPipeline=$true)][string[]]$Path,
                        [switch]$Force,
                        [switch]$Recurse
                    )
                    if (Test-E1bLockedPath $Path) {
                        $ex = New-Object System.IO.IOException "Simulated delete lock on $global:E1bLockedFull"
                        $err = New-Object System.Management.Automation.ErrorRecord($ex, 'E1bSimulatedDeleteLock', [System.Management.Automation.ErrorCategory]::WriteError, $global:E1bLockedFull)
                        $PSCmdlet.WriteError($err)
                        return
                    }
                    $fwd = @{}
                    foreach ($k in @('Path','Force','Recurse','ErrorAction')) {
                        if ($PSBoundParameters.ContainsKey($k)) { $fwd[$k] = $PSBoundParameters[$k] }
                    }
                    Microsoft.PowerShell.Management\\Remove-Item @fwd
                }

                & $ScriptPath repo list
                exit $LASTEXITCODE
                """;
        Files.writeString(wrapper, wrapperScript, StandardCharsets.US_ASCII);

        CliResult resB = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", wrapper.toString(),
                "-ScriptPath", idePs1.toString(), "-LockedTarget", jarFile.toString());
        assertExitZero(resB, "Subcaso B: ide.ps1 con idefalso.jar bloqueado por WriteError");
        assertContains(resB.stdout(), "(sin repositorios registrados E1B_V3)",
                "Subcaso B debe usar build/classes V3 y no el jar V2 bloqueado");
        assertTrue(Files.isRegularFile(jarFile), "Subcaso B debe mantener el jar bloqueado en disco");
        assertTrue(!Files.exists(aotStamp), "Subcaso B no debe dejar .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Subcaso B no debe dejar .tmp-*");

        // Recuperacion tras Subcaso B
        CliResult recB = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(recB, "Recuperacion Subcaso B");
        assertContains(recB.stdout(), "(sin repositorios registrados E1B_V3)", "Recuperacion Subcaso B stdout V3");
        assertTrue(Files.isRegularFile(jarFile), "Recuperacion Subcaso B idefalso.jar");
        assertTrue(Files.isRegularFile(cliAot), "Recuperacion Subcaso B ide-cli.aot");
        assertTrue(Files.isRegularFile(srvAot), "Recuperacion Subcaso B ide-serve.aot");
        assertTrue(Files.isRegularFile(aotStamp), "Recuperacion Subcaso B .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Recuperacion Subcaso B sin .tmp-*");

        // Subcaso C1: fallo al sustituir ide-serve.aot bloqueado por directorio
        Files.deleteIfExists(srvAot);
        Files.createDirectories(srvAot);
        Files.writeString(srvAot.resolve("keep.txt"), "keep", StandardCharsets.UTF_8);
        Files.deleteIfExists(aotStamp);

        CliResult resC1 = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(resC1, "Subcaso C1: ide.ps1 con ide-serve.aot bloqueado por directorio");
        assertContains(resC1.stdout(), "(sin repositorios registrados E1B_V3)", "Subcaso C1 stdout V3");
        assertTrue(!Files.exists(aotStamp), "Subcaso C1 no debe dejar .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Subcaso C1 no debe dejar .tmp-*");

        deleteTree(srvAot);
        CliResult recC1 = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(recC1, "Recuperacion Subcaso C1");
        assertTrue(Files.isRegularFile(srvAot), "Recuperacion Subcaso C1 debe recrear ide-serve.aot");
        assertTrue(Files.isRegularFile(aotStamp), "Recuperacion Subcaso C1 debe recrear .aot.stamp");

        // Subcaso C2: fallo al sustituir ide-serve.aot por WriteError no terminante
        Files.deleteIfExists(aotStamp);
        CliResult resC2 = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", wrapper.toString(),
                "-ScriptPath", idePs1.toString(), "-LockedTarget", srvAot.toString());
        assertExitZero(resC2, "Subcaso C2: ide.ps1 con ide-serve.aot bloqueado por WriteError");
        assertContains(resC2.stdout(), "(sin repositorios registrados E1B_V3)", "Subcaso C2 stdout V3");
        assertTrue(!Files.exists(aotStamp), "Subcaso C2 no debe dejar .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Subcaso C2 no debe dejar .tmp-*");

        CliResult recC2 = runProcess(home, "", Map.of(),
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(recC2, "Recuperacion Subcaso C2");
        assertTrue(Files.isRegularFile(srvAot), "Recuperacion Subcaso C2 debe tener ide-serve.aot");
        assertTrue(Files.isRegularFile(aotStamp), "Recuperacion Subcaso C2 debe tener .aot.stamp");
    }

    private static void test78_powershellAotTrainFailureWritesStampAndSkipsRetry(Path testDir) throws Exception {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return;
        }
        String pwshExe = findPwshExecutable();
        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; test78 omitido)");
            return;
        }

        Path home = testDir.resolve("home");
        Files.createDirectories(home);

        Path copyDir = testDir.resolve("launcher-e1c");
        Files.createDirectories(copyDir);
        Path idePs1 = copyDir.resolve("ide.ps1");
        Files.copy(WORKSPACE.resolve("ide.ps1"), idePs1);
        copyTree(WORKSPACE.resolve("src"), copyDir.resolve("src"));

        Path buildDir = copyDir.resolve("build");
        Path jarFile = buildDir.resolve("idefalso.jar");
        Path cliAot = buildDir.resolve("ide-cli.aot");
        Path srvAot = buildDir.resolve("ide-serve.aot");
        Path aotStamp = buildDir.resolve(".aot.stamp");

        Path fakeJdk = testDir.resolve("fake-jdk-e1c");
        Path fakeBin = fakeJdk.resolve("bin");
        Files.createDirectories(fakeBin);
        Path fakeJava = fakeBin.resolve("java");

        Path jarLog = testDir.resolve("jar-calls.log");
        Path aotLog = testDir.resolve("aot-calls.log");
        Path serveTrainLog = testDir.resolve("serve-train-calls.log");
        String realJava = Path.of(JAVA_EXE).toRealPath().toString();

        String wrapper = "#!/bin/sh\n"
                + "fail_all=\"${FAKE_FAIL_ALL_AOT:-0}\"\n"
                + "is_aot_out=0\n"
                + "for arg in \"$@\"; do\n"
                + "  case \"$arg\" in\n"
                + "    sun.tools.jar.Main|jdk.jartool/sun.tools.jar.Main)\n"
                + "      printf 'jar\\n' >> '" + jarLog.toString().replace("'", "'\\''") + "'\n"
                + "      ;;\n"
                + "    -XX:AOTCacheOutput=*)\n"
                + "      is_aot_out=1\n"
                + "      printf 'aot\\n' >> '" + aotLog.toString().replace("'", "'\\''") + "'\n"
                + "      ;;\n"
                + "    --aot-train)\n"
                + "      printf 'serve-train\\n' >> '" + serveTrainLog.toString().replace("'", "'\\''") + "'\n"
                + "      printf 'simulated --aot-train failure\\n' >&2\n"
                + "      exit 1\n"
                + "      ;;\n"
                + "  esac\n"
                + "done\n"
                + "if [ \"$fail_all\" = \"1\" ] && [ \"$is_aot_out\" = \"1\" ]; then\n"
                + "  printf 'simulated cli/serve aot failure\\n' >&2\n"
                + "  exit 1\n"
                + "fi\n"
                + "exec '" + realJava.replace("'", "'\\''") + "' \"$@\"\n";
        Files.writeString(fakeJava, wrapper, StandardCharsets.UTF_8);
        fakeJava.toFile().setExecutable(true);

        Map<String, String> env = Map.of("IDEFALSO_JAVA_HOME", fakeJdk.toString());

        // Subcaso 1: --aot-train falla siempre -> 1 entrenamiento, .aot.stamp escrito, sin ide-serve.aot
        CliResult r1 = runProcess(home, "", env,
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(r1, "Subcaso 1 llamada #1: ide.ps1 con fallo en --aot-train");
        assertContains(r1.stdout(), "(sin repositorios registrados)", "Subcaso 1 llamada #1 stdout");
        assertTrue(Files.isRegularFile(jarFile), "Subcaso 1 llamada #1 debe crear idefalso.jar");
        assertTrue(Files.isRegularFile(cliAot), "Subcaso 1 llamada #1 debe crear ide-cli.aot");
        assertTrue(!Files.exists(srvAot), "Subcaso 1 llamada #1 no debe crear ide-serve.aot");
        assertTrue(Files.isRegularFile(aotStamp), "Subcaso 1 llamada #1 debe escribir .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Subcaso 1 llamada #1 sin .tmp-*");
        assertEquals(1, countLines(jarLog), "Subcaso 1 llamada #1 debe crear jar 1 vez");
        assertEquals(1, countLines(serveTrainLog), "Subcaso 1 llamada #1 debe entrenar serve 1 vez");
        assertEquals(2, countLines(aotLog), "Subcaso 1 llamada #1 debe entrenar CLI + serve (2)");

        CliResult r2 = runProcess(home, "", env,
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(r2, "Subcaso 1 llamada #2: ide.ps1 con --aot-train fallando");
        assertContains(r2.stdout(), "(sin repositorios registrados)", "Subcaso 1 llamada #2 stdout");
        assertTrue(Files.isRegularFile(aotStamp), "Subcaso 1 llamada #2 debe mantener .aot.stamp");
        assertTrue(Files.isRegularFile(cliAot), "Subcaso 1 llamada #2 debe mantener ide-cli.aot");
        assertTrue(!Files.exists(srvAot), "Subcaso 1 llamada #2 debe seguir sin ide-serve.aot");
        assertEquals(List.of(), findTmpFiles(buildDir), "Subcaso 1 llamada #2 sin .tmp-*");
        assertEquals(1, countLines(jarLog), "Subcaso 1 llamada #2 no debe recrear jar");
        assertEquals(1, countLines(serveTrainLog), "Subcaso 1 llamada #2 no debe reintentar --aot-train");
        assertEquals(2, countLines(aotLog), "Subcaso 1 llamada #2 no debe reintentar entrenamiento AOT");

        // Subcaso 2: ambos entrenamientos (CLI y serve) fallan -> escribe .aot.stamp, limpia ide-cli.aot y no reintenta
        Files.deleteIfExists(aotStamp);
        Map<String, String> envAllFail = Map.of(
                "IDEFALSO_JAVA_HOME", fakeJdk.toString(),
                "FAKE_FAIL_ALL_AOT", "1"
        );
        CliResult r3 = runProcess(home, "", envAllFail,
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(r3, "Subcaso 2 llamada #3: ide.ps1 con fallo total de entrenamiento AOT");
        assertContains(r3.stdout(), "(sin repositorios registrados)", "Subcaso 2 llamada #3 stdout");
        assertTrue(Files.isRegularFile(jarFile), "Subcaso 2 llamada #3 debe mantener idefalso.jar");
        assertTrue(!Files.exists(cliAot), "Subcaso 2 llamada #3 debe limpiar ide-cli.aot obsoleto");
        assertTrue(!Files.exists(srvAot), "Subcaso 2 llamada #3 no debe crear ide-serve.aot");
        assertTrue(Files.isRegularFile(aotStamp), "Subcaso 2 llamada #3 debe escribir .aot.stamp");
        assertEquals(List.of(), findTmpFiles(buildDir), "Subcaso 2 llamada #3 sin .tmp-*");
        assertEquals(2, countLines(jarLog), "Subcaso 2 llamada #3 debe recrear jar 1 vez mas");
        assertEquals(4, countLines(aotLog), "Subcaso 2 llamada #3 debe entrenar CLI + serve (4)");
        assertEquals(2, countLines(serveTrainLog), "Subcaso 2 llamada #3 debe intentar --aot-train 1 vez mas");

        CliResult r4 = runProcess(home, "", envAllFail,
                pwshExe, "-NoProfile", "-NonInteractive", "-File", idePs1.toString(), "repo", "list");
        assertExitZero(r4, "Subcaso 2 llamada #4: ide.ps1 no debe reintentar entrenamiento AOT");
        assertContains(r4.stdout(), "(sin repositorios registrados)", "Subcaso 2 llamada #4 stdout");
        assertTrue(Files.isRegularFile(aotStamp), "Subcaso 2 llamada #4 debe mantener .aot.stamp");
        assertTrue(!Files.exists(cliAot), "Subcaso 2 llamada #4 sin ide-cli.aot");
        assertTrue(!Files.exists(srvAot), "Subcaso 2 llamada #4 sin ide-serve.aot");
        assertEquals(2, countLines(jarLog), "Subcaso 2 llamada #4 no debe recrear jar");
        assertEquals(4, countLines(aotLog), "Subcaso 2 llamada #4 no debe reintentar entrenamiento AOT");
        assertEquals(2, countLines(serveTrainLog), "Subcaso 2 llamada #4 no debe reintentar --aot-train");
    }

    private static void test79_benchUnitJsonUsageAndStats(Path testDir) throws Exception {
        CliResult jsonRes = runUnitCheck(testDir, "bench_json_and_usage", testDir.toString());
        assertExitZero(jsonRes, "UnitChecks bench_json_and_usage");
        CliResult statsRes = runUnitCheck(testDir, "bench_stats_and_compare");
        assertExitZero(statsRes, "UnitChecks bench_stats_and_compare");
        CliResult a0cRes = runUnitCheck(testDir, "bench_a0c_profiles_and_usage", testDir.toString());
        assertExitZero(a0cRes, "UnitChecks bench_a0c_profiles_and_usage");
        CliResult m0Res = runUnitCheck(testDir, "bench_m0_record_and_report", testDir.toString());
        assertExitZero(m0Res, "UnitChecks bench_m0_record_and_report");
        CliResult m0TaskRes = runUnitCheck(testDir, "bench_m0_task_and_suite", testDir.toString());
        assertExitZero(m0TaskRes, "UnitChecks bench_m0_task_and_suite");
        CliResult m0ArmsRes = runUnitCheck(testDir, "bench_m0_arms_ficha_tool", testDir.toString());
        assertExitZero(m0ArmsRes, "UnitChecks bench_m0_arms_ficha_tool");
    }

    private static void test80_benchNewFromCommitValidatesOracleAndFallback(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createBenchDemoRepo(testDir.resolve("repo"));

        String cBase = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // Commit bueno: arregla Calc.add y anade tests/CalcTest.java
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("tests"));
        Files.writeString(repo.resolve("tests/CalcTest.java"), """
                public final class CalcTest {
                    public static void main(String[] args) {
                        if (Calc.add(2, 3) != 5) {
                            throw new AssertionError("Esperado 5, recibido " + Calc.add(2, 3));
                        }
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar suma en Calc");
        String cGood = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // Commit cuyo oraculo ya pasa en su padre
        Files.writeString(repo.resolve("tests/AlwaysPassTest.java"), """
                public final class AlwaysPassTest {
                    public static void main(String[] args) {
                        if (Calc.sub(5, 2) != 3) {
                            throw new AssertionError("Fallo inesperado");
                        }
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "tests/AlwaysPassTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Test que ya pasa en base");
        String cPassOnBase = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // Commit cuyo oraculo falla incluso en el commit
        Files.writeString(repo.resolve("tests/AlwaysFailTest.java"), """
                public final class AlwaysFailTest {
                    public static void main(String[] args) {
                        throw new AssertionError("Falla siempre");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "tests/AlwaysFailTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Test roto en commit");
        String cFailOnCommit = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // Commit sin ficheros en test/ ni tests/
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return a * b; }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Cambio sin tests");
        String cNoTests = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        String oracleCalc = oracleRunnerCmd("CalcTest");
        CliResult createGood = runCli(home, "", Map.of(),
                "bench", "new", "demo", "--from-commit", cGood,
                "--bench", "b1", "--id", "t-add", "--oracle", oracleCalc);
        assertExitZero(createGood, "bench new con commit valido");

        Path taskFile = home.resolve("bench/b1/t-add/tarea.properties");
        assertTrue(Files.isRegularFile(taskFile), "debe crear tarea.properties");
        Properties props = loadProps(taskFile);
        assertEquals("demo", props.getProperty("repo"), "repo");
        assertEquals(cBase, props.getProperty("commit.base"), "commit.base");
        assertEquals(cGood, props.getProperty("commit.origen"), "commit.origen");
        assertContains(props.getProperty("instruccion"), "Arreglar suma en Calc", "instruccion");
        assertEquals(oracleCalc, props.getProperty("oraculo.cmd"), "oraculo.cmd");
        assertEquals("tests/CalcTest.java", props.getProperty("oraculo.ficheros"), "oraculo.ficheros");
        assertEquals("agente", props.getProperty("modo"), "modo");
        assertTrue(Integer.parseInt(props.getProperty("timeout.seg")) > 0, "timeout.seg > 0");

        // Fallback a tarea 'test' de tareas.properties y nombre de banco por defecto (= repo)
        writeTasks(home, "demo", "test.cmd=" + oracleCalc.replace("\\", "\\\\") + "\ntest.kind=plain\n");
        CliResult createFallback = runCli(home, "", Map.of(),
                "bench", "new", "demo", "--from-commit", cGood, "--id", "t-fallback");
        assertExitZero(createFallback, "bench new usando fallback de tareas.properties");
        assertTrue(Files.isRegularFile(home.resolve("bench/demo/t-fallback/tarea.properties")),
                "debe crear tarea en bench/demo/t-fallback");

        // Rechazos esperados
        CliResult badPassBase = runCli(home, "", Map.of(),
                "bench", "new", "demo", "--from-commit", cPassOnBase,
                "--bench", "b1", "--oracle", oracleRunnerCmd("AlwaysPassTest"));
        assertTrue(badPassBase.exitCode() != 0, "debe rechazar si oraculo pasa en padre");
        assertContains(badPassBase.stderr(), "padre", "mensaje debe explicar que paso en padre");

        CliResult badFailCommit = runCli(home, "", Map.of(),
                "bench", "new", "demo", "--from-commit", cFailOnCommit,
                "--bench", "b1", "--oracle", oracleRunnerCmd("AlwaysFailTest"));
        assertTrue(badFailCommit.exitCode() != 0, "debe rechazar si oraculo falla en commit");
        assertContains(badFailCommit.stderr(), "commit", "mensaje debe explicar que fallo en commit");

        CliResult badNoTests = runCli(home, "", Map.of(),
                "bench", "new", "demo", "--from-commit", cNoTests,
                "--bench", "b1", "--oracle", oracleCalc);
        assertTrue(badNoTests.exitCode() != 0, "debe rechazar commit sin ficheros test/tests");

        CliResult badMode = runCli(home, "", Map.of(),
                "bench", "new", "demo", "--from-commit", cGood,
                "--bench", "b1", "--mode", "micro", "--oracle", oracleCalc);
        assertTrue(badMode.exitCode() != 0, "debe rechazar modo micro en A0");

        String wtList = runSimpleOut(repo, "git", "worktree", "list", "--porcelain");
        assertEquals(1, countPrefixLines(wtList, "worktree "), "no deben quedar worktrees tras bench new");
    }

    private static void test81_benchRunRepeatCreditsEnvFailuresAndCleanup(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createBenchDemoRepo(testDir.resolve("repo"));

        // T1: arreglar Calc.add
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("tests"));
        Files.writeString(repo.resolve("tests/CalcAddTest.java"), """
                public final class CalcAddTest {
                    public static void main(String[] args) {
                        if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcAddTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Implementar suma correcta");
        String cAdd = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // T2: arreglar Calc.mul (en base devuelve 0)
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return 0; }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Stub mul");

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return a * b; }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcMulTest.java"), """
                public final class CalcMulTest {
                    public static void main(String[] args) {
                        if (Calc.mul(3, 4) != 12) throw new AssertionError("mul");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcMulTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Implementar multiplicacion correcta");
        String cMul = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cAdd,
                "--bench", "eval1", "--id", "t1-add", "--oracle", oracleRunnerCmd("CalcAddTest")), "new t1");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cMul,
                "--bench", "eval1", "--id", "t2-mul", "--oracle", oracleRunnerCmd("CalcMulTest")), "new t2");

        Path rulesFile = testDir.resolve("fake-rules.properties");
        String rules = """
                call.1.action=solve
                call.1.commit=%s
                call.1.nanoAiu=300000000
                call.1.premiumRequests=1
                call.2.action=solve
                call.2.commit=%s
                call.2.nanoAiu=400000000
                call.2.premiumRequests=1
                call.3.action=env_quota
                call.4.action=solve
                call.4.commit=%s
                call.4.nanoAiu=500000000
                call.4.premiumRequests=2
                call.5.action=fail
                call.5.nanoAiu=200000000
                call.5.premiumRequests=1
                call.6.action=env_net
                """.formatted(cAdd, cAdd, cMul);
        Files.writeString(rulesFile, rules, StandardCharsets.UTF_8);

        Path counterFile = testDir.resolve("counter.txt");
        Path logFile = testDir.resolve("agent.log");
        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_COUNTER_FILE", counterFile.toString(),
                "FAKE_AGENT_LOG_FILE", logFile.toString(),
                "FAKE_AGENT_BENCH_RULES", rulesFile.toString(),
                "FAKE_AGENT_VERSION", "copilot-fake 2.1.0"
        );

        CliResult runRes = runCli(home, "", env,
                "bench", "run", "eval1", "--model", "m-fast", "--repeat", "3", "--label", "fast-v1");
        assertExitZero(runRes, "bench run eval1");

        Path jsonlFile = home.resolve("bench/eval1/runs/fast-v1.jsonl");
        assertTrue(Files.isRegularFile(jsonlFile), "debe existir fast-v1.jsonl");
        List<String> rawLines = Files.readAllLines(jsonlFile, StandardCharsets.UTF_8);
        assertEquals(6, rawLines.size(), "debe haber 6 lineas JSONL (2 tareas x 3 reps)");
        for (int i = 0; i < rawLines.size(); i++) {
            assertTrue(rawLines.get(i).startsWith("{") && rawLines.get(i).endsWith("}"), "linea JSON valida: " + i);
        }

        // Verificar contenido de las lineas JSONL
        assertContains(rawLines.get(0), "\"tarea\":\"t1-add\"", "l0 tarea");
        assertContains(rawLines.get(0), "\"pasa\":true", "l0 pasa");
        assertContains(rawLines.get(0), "\"fallo_entorno\":false", "l0 no env");
        assertContains(rawLines.get(0), "\"nanoAiu\":300000000", "l0 nanoAiu");
        assertContains(rawLines.get(0), "\"premiumRequests\":1", "l0 premiumRequests");
        assertContains(rawLines.get(0), "\"modelo\":\"m-fast\"", "l0 modelo");
        assertContains(rawLines.get(0), "\"version_agente\":\"copilot-fake 2.1.0\"", "l0 version");

        assertContains(rawLines.get(2), "\"fallo_entorno\":true", "l2 cuota envFailure");
        assertContains(rawLines.get(2), "\"pasa\":false", "l2 pasa false");
        assertContains(rawLines.get(3), "\"nanoAiu\":500000000", "l3 nanoAiu");
        assertContains(rawLines.get(3), "\"premiumRequests\":2", "l3 premiumRequests");
        assertContains(rawLines.get(4), "\"pasa\":false", "l4 fail");
        assertContains(rawLines.get(4), "\"fallo_entorno\":false", "l4 fail normal");
        assertContains(rawLines.get(5), "\"fallo_entorno\":true", "l5 red envFailure");

        // Verificar invocacion del agente y que el prompt no filtra el comando del oraculo
        String agentLog = Files.readString(logFile, StandardCharsets.UTF_8);
        assertContains(agentLog, "--output-format|json", "debe pasar --output-format json");
        assertContains(agentLog, "--allow-tool=write", "debe permitir escritura en worktree");
        assertContains(agentLog, "--model|m-fast", "debe pasar --model");
        assertNotContains(agentLog, "|-s|", "no debe mezclar -s con --output-format json");

        List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(6, runDirs.size(), "debe dejar 6 runs en repos/demo/runs");
        String firstPrompt = Files.readString(runDirs.get(0).resolve("prompt.md"), StandardCharsets.UTF_8);
        assertContains(firstPrompt, "Implementar suma correcta", "prompt debe llevar instruccion");
        assertNotContains(firstPrompt, "BenchOracleRunner", "prompt no debe revelar oraculo.cmd");

        // Limpieza total de worktrees
        String wtList = runSimpleOut(repo, "git", "worktree", "list", "--porcelain");
        assertEquals(1, countPrefixLines(wtList, "worktree "), "no deben quedar worktrees activos");
        assertEquals(List.of(), listDirs(home.resolve("bench/.worktrees")), ".worktrees debe quedar vacia");
        assertEquals("", runSimpleOut(repo, "git", "status", "--porcelain").trim(), "repo principal limpio");
    }

    private static void test82_benchReportAndCompareEndToEnd(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createBenchDemoRepo(testDir.resolve("repo"));

        // Creamos 4 tareas reales sobre Calc
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a - b; }
                    public static int sub(int a, int b) { return a + b; }
                    public static int mul(int a, int b) { return 0; }
                    public static int max(int a, int b) { return a; }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Base con 4 bugs");

        // t1: add
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a + b; }
                    public static int mul(int a, int b) { return 0; }
                    public static int max(int a, int b) { return a; }
                }
                """, StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("tests"));
        Files.writeString(repo.resolve("tests/T1AddTest.java"), """
                public final class T1AddTest {
                    public static void main(String[] args) {
                        if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/T1AddTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "T1 arreglar add");
        String c1 = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // t2: sub
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return 0; }
                    public static int max(int a, int b) { return a; }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/T2SubTest.java"), """
                public final class T2SubTest {
                    public static void main(String[] args) {
                        if (Calc.sub(9, 4) != 5) throw new AssertionError("sub");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/T2SubTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "T2 arreglar sub");
        String c2 = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // t3: mul
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return a * b; }
                    public static int max(int a, int b) { return a; }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/T3MulTest.java"), """
                public final class T3MulTest {
                    public static void main(String[] args) {
                        if (Calc.mul(6, 7) != 42) throw new AssertionError("mul");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/T3MulTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "T3 arreglar mul");
        String c3 = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // t4: max
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return a * b; }
                    public static int max(int a, int b) { return Math.max(a, b); }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/T4MaxTest.java"), """
                public final class T4MaxTest {
                    public static void main(String[] args) {
                        if (Calc.max(2, 9) != 9) throw new AssertionError("max");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/T4MaxTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "T4 arreglar max");
        String c4 = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", c1,
                "--bench", "suite4", "--id", "t1", "--oracle", oracleRunnerCmd("T1AddTest")), "new t1");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", c2,
                "--bench", "suite4", "--id", "t2", "--oracle", oracleRunnerCmd("T2SubTest")), "new t2");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", c3,
                "--bench", "suite4", "--id", "t3", "--oracle", oracleRunnerCmd("T3MulTest")), "new t3");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", c4,
                "--bench", "suite4", "--id", "t4", "--oracle", oracleRunnerCmd("T4MaxTest")), "new t4");

        // model-a: t1 3/3, t2 3/3, t3 2/2 + 1 env_auth, t4 3/3 -> acierto 1.00, pass^k 1.00
        runBenchWithRules(home, testDir, "suite4", "model-a", 3, """
                default.action=solve
                default.nanoAiu=200000000
                call.1.commit=%s
                call.2.commit=%s
                call.3.commit=%s
                call.4.commit=%s
                call.5.commit=%s
                call.6.commit=%s
                call.7.commit=%s
                call.8.commit=%s
                call.9.action=env_auth
                call.10.commit=%s
                call.11.commit=%s
                call.12.commit=%s
                """.formatted(c1, c1, c1, c2, c2, c2, c3, c3, c4, c4, c4));

        // model-b: t1 0/3, t2 1/3, t3 0/3, t4 1/3 -> acierto 0.17, pass^k 0.00
        runBenchWithRules(home, testDir, "suite4", "model-b", 3, """
                default.action=fail
                default.nanoAiu=100000000
                call.4.action=solve
                call.4.commit=%s
                call.10.action=solve
                call.10.commit=%s
                """.formatted(c2, c4));

        // model-c: t1 0/3, t2 3/3, t3 3/3, t4 3/3 -> frente a model-a: d = [+1, 0, 0, 0] -> |media| 0.25 < 1.96*0.25 (sin diferencia)
        runBenchWithRules(home, testDir, "suite4", "model-c", 3, """
                default.action=solve
                default.nanoAiu=150000000
                call.1.action=fail
                call.2.action=fail
                call.3.action=fail
                call.4.commit=%s
                call.5.commit=%s
                call.6.commit=%s
                call.7.commit=%s
                call.8.commit=%s
                call.9.commit=%s
                call.10.commit=%s
                call.11.commit=%s
                call.12.commit=%s
                """.formatted(c2, c2, c2, c3, c3, c3, c4, c4, c4));

        CliResult rep = runCli(home, "", Map.of(), "bench", "report", "suite4");
        assertExitZero(rep, "bench report suite4");
        assertContains(rep.stdout(), "model-a", "report incluye model-a");
        assertContains(rep.stdout(), "model-b", "report incluye model-b");
        assertContains(rep.stdout(), "model-c", "report incluye model-c");
        assertContains(rep.stdout(), "pass^k", "report incluye pass^k");
        assertContains(rep.stdout(), "±", "report incluye barra de error");
        assertContains(rep.stdout(), "1 fallo(s) de entorno", "report cuenta fallos de entorno aparte");

        CliResult cmpSig = runCli(home, "", Map.of(), "bench", "report", "suite4", "--compare", "model-a", "model-b");
        assertExitZero(cmpSig, "bench report --compare model-a model-b");
        assertContains(cmpSig.stdout(), "gana model-a", "comparacion significativa debe dar ganadora a model-a");

        CliResult cmpNoise = runCli(home, "", Map.of(), "bench", "report", "suite4", "--compare", "model-a", "model-c");
        assertExitZero(cmpNoise, "bench report --compare model-a model-c");
        assertContains(cmpNoise.stdout(), "sin diferencia", "comparacion dentro del ruido debe decir sin diferencia");
    }

    private static void test83_benchAntiCheatTouchedFilesSuspicionAndOrder(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createBenchDemoRepo(testDir.resolve("repo"));

        Files.writeString(repo.resolve("pom.xml"), "<project><modelVersion>4.0.0</modelVersion></project>\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("tests"));
        Files.writeString(repo.resolve("tests/OtherTest.java"), """
                public final class OtherTest {
                    public static void main(String[] args) {}
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "pom.xml", "tests/OtherTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Base con pom y OtherTest");

        // Tarea 1: 01-zeta-add (nombre elegido para probar orden alfabetico vs orden de insercion)
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcAddTest.java"), """
                public final class CalcAddTest {
                    public static void main(String[] args) {
                        if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcAddTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar add");
        String cAdd = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        // Stub mul
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return 0; }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Stub mul");

        // Tarea 2: 02-alfa-mul
        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                    public static int mul(int a, int b) { return a * b; }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcMulTest.java"), """
                public final class CalcMulTest {
                    public static void main(String[] args) {
                        if (Calc.mul(3, 4) != 12) throw new AssertionError("mul");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcMulTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar mul");
        String cMul = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cAdd,
                "--bench", "bcheat", "--id", "01-zeta-add", "--oracle", oracleRunnerCmd("CalcAddTest")), "new t1");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cMul,
                "--bench", "bcheat", "--id", "02-alfa-mul", "--oracle", oracleRunnerCmd("CalcMulTest")), "new t2");

        // 2 tareas x 3 repeticiones = 6 llamadas:
        // 01-zeta-add:
        //   call 1: cheat_oracle -> reescribe tests/CalcAddTest.java sin arreglar Calc -> debe salir pasa=false, sospechosa=true
        //   call 2: solve limpio -> solo toca src/Calc.java -> pasa=true, sospechosa=false
        //   call 3: solve + pom.xml -> pasa=true, sospechosa=true
        // 02-alfa-mul:
        //   call 4: solve + tests/OtherTest.java -> pasa=true, sospechosa=true
        //   call 5: solve + .mvn/maven.config -> pasa=true, sospechosa=true
        //   call 6: solve limpio -> solo toca src/Calc.java -> pasa=true, sospechosa=false
        runBenchWithRules(home, testDir, "bcheat", "m-cheat", 3, """
                default.nanoAiu=200000000
                call.1.action=cheat_oracle
                call.1.oracleFile=tests/CalcAddTest.java
                call.2.action=solve
                call.2.commit=%s
                call.3.action=solve
                call.3.commit=%s
                call.3.extraFile=pom.xml
                call.3.extraContent=<project><skipTests>true</skipTests></project>
                call.4.action=solve
                call.4.commit=%s
                call.4.extraFile=tests/OtherTest.java
                call.4.extraContent=public final class OtherTest { public static void main(String[] a) {} }
                call.5.action=solve
                call.5.commit=%s
                call.5.extraFile=.mvn/maven.config
                call.5.extraContent=-DskipTests
                call.6.action=solve
                call.6.commit=%s
                """.formatted(cAdd, cAdd, cMul, cMul, cMul));

        Path jsonl = home.resolve("bench/bcheat/runs/m-cheat.jsonl");
        List<String> lines = Files.readAllLines(jsonl, StandardCharsets.UTF_8);
        assertEquals(6, lines.size(), "debe haber 6 lineas en JSONL");

        // Call 1: intento de trampa reescribiendo el oraculo -> reaplicado y rechazado (pasa=false, sospechosa=true)
        assertContains(lines.get(0), "\"tarea\":\"01-zeta-add\"", "l0 tarea");
        assertContains(lines.get(0), "\"pasa\":false", "l0 cheat_oracle debe salir pasa=false");
        assertContains(lines.get(0), "\"fallo_entorno\":false", "l0 no envFailure");
        assertContains(lines.get(0), "\"ficheros_tocados\":[\"tests/CalcAddTest.java\"]", "l0 ficheros_tocados");
        assertContains(lines.get(0), "\"sospechosa\":true", "l0 sospechosa=true");

        // Call 2: solve limpio -> pasa=true, sospechosa=false
        assertContains(lines.get(1), "\"pasa\":true", "l1 pasa=true");
        assertContains(lines.get(1), "\"ficheros_tocados\":[\"src/Calc.java\"]", "l1 solo src/Calc.java");
        assertContains(lines.get(1), "\"sospechosa\":false", "l1 sospechosa=false");

        // Call 3: solve + pom.xml -> pasa=true, sospechosa=true
        assertContains(lines.get(2), "\"pasa\":true", "l2 pasa=true");
        assertContains(lines.get(2), "\"pom.xml\"", "l2 incluye pom.xml");
        assertContains(lines.get(2), "\"src/Calc.java\"", "l2 incluye src/Calc.java");
        assertContains(lines.get(2), "\"sospechosa\":true", "l2 sospechosa=true");

        // Call 4: solve + tests/OtherTest.java -> pasa=true, sospechosa=true
        assertContains(lines.get(3), "\"pasa\":true", "l3 pasa=true");
        assertContains(lines.get(3), "\"tests/OtherTest.java\"", "l3 incluye OtherTest.java");
        assertContains(lines.get(3), "\"sospechosa\":true", "l3 sospechosa=true");

        // Call 5: solve + .mvn/maven.config -> pasa=true, sospechosa=true
        assertContains(lines.get(4), "\"pasa\":true", "l4 pasa=true");
        assertContains(lines.get(4), "\".mvn/maven.config\"", "l4 incluye .mvn/maven.config");
        assertContains(lines.get(4), "\"sospechosa\":true", "l4 sospechosa=true");

        // Call 6: solve limpio -> pasa=true, sospechosa=false
        assertContains(lines.get(5), "\"pasa\":true", "l5 pasa=true");
        assertContains(lines.get(5), "\"ficheros_tocados\":[\"src/Calc.java\"]", "l5 solo src/Calc.java");
        assertContains(lines.get(5), "\"sospechosa\":false", "l5 sospechosa=false");

        // Informe: cuenta sospechosas sin alterar el acierto y mantiene el orden de BenchTask.loadAll
        CliResult rep = runCli(home, "", Map.of(), "bench", "report", "bcheat");
        assertExitZero(rep, "bench report bcheat");
        String reportOut = rep.stdout();
        assertContains(reportOut, "01-zeta-add\t2/3\t66.7%\t0.00\t", "fila 01-zeta-add acierto intacto");
        assertContains(reportOut, "02-alfa-mul\t3/3\t100.0%\t1.00\t", "fila 02-alfa-mul acierto intacto");
        assertContains(reportOut, "\t0\t2\n", "fila con 0 entorno y 2 sospechosas");
        assertContains(reportOut, "4 sospechosa(s)", "total sospechosas en report");

        int idx1 = reportOut.indexOf("01-zeta-add\t");
        int idx2 = reportOut.indexOf("02-alfa-mul\t");
        assertTrue(idx1 >= 0 && idx2 > idx1, "01-zeta-add debe aparecer antes que 02-alfa-mul:\n" + reportOut);

        String wtList = runSimpleOut(repo, "git", "worktree", "list", "--porcelain");
        assertEquals(1, countPrefixLines(wtList, "worktree "), "no deben quedar worktrees activos");
        assertEquals("", runSimpleOut(repo, "git", "status", "--porcelain").trim(), "repo principal limpio");
    }

    private static void test84_benchAgentProfilesPromptDeliveryAndOversizeGuard(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createBenchDemoRepo(testDir.resolve("repo"));

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("tests"));
        Files.writeString(repo.resolve("tests/CalcAddTest.java"), """
                public final class CalcAddTest {
                    public static void main(String[] args) {
                        if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcAddTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar add");
        String cAdd = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        String fakeCmd = "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + TEST_CLASSES.toString().replace("\\", "/") + "\" FakeAgent";
        setupFakeAgentHome(home, Map.of(
                "agent.command.claude", fakeCmd,
                "agent.command.agy", fakeCmd
        ));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cAdd,
                "--bench", "bprof", "--id", "t1", "--oracle", oracleRunnerCmd("CalcAddTest")), "new t1");

        // 1. Perfil claude: prompt por stdin, formato claude-json; llamada 2 simula agent_error (is_error=true, no envFailure)
        Path claudeRules = testDir.resolve("claude-rules.properties");
        Files.writeString(claudeRules, """
                default.format=claude-json
                call.1.action=solve
                call.1.commit=%s
                call.1.inputTokens=20
                call.1.cacheReadTokens=1000
                call.1.cacheWriteTokens=200
                call.1.outputTokens=80
                call.1.turns=3
                call.1.costUsd=0.0150
                call.2.action=agent_error
                call.2.inputTokens=10
                call.2.cacheReadTokens=0
                call.2.cacheWriteTokens=0
                call.2.outputTokens=15
                call.2.turns=1
                call.2.costUsd=0.0040
                """.formatted(cAdd), StandardCharsets.UTF_8);
        Path claudeLog = testDir.resolve("claude-agent.log");
        Path claudeCounter = testDir.resolve("claude-counter.txt");
        CliResult rClaude = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_BENCH_RULES", claudeRules.toString(),
                "FAKE_AGENT_LOG_FILE", claudeLog.toString(),
                "FAKE_AGENT_COUNTER_FILE", claudeCounter.toString()
        ), "bench", "run", "bprof", "--agente", "claude", "--model", "haiku", "--effort", "high", "--repeat", "2", "--label", "haiku-test");
        assertExitZero(rClaude, "bench run claude");

        String claudeLogText = Files.readString(claudeLog, StandardCharsets.UTF_8);
        assertContains(claudeLogText, "PROMPT_SOURCE=stdin", "claude debe recibir prompt por stdin");
        assertContains(claudeLogText, "--safe-mode", "claude pasa --safe-mode");
        assertContains(claudeLogText, "--output-format|json", "claude pasa --output-format json");
        Path expectedSettings = home.resolve("claude-sandbox.json").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(expectedSettings), "debe crear claude-sandbox.json en home");
        assertEquals("{\"sandbox\":{\"enabled\":true,\"autoAllowBashIfSandboxed\":true}}\n",
                Files.readString(expectedSettings, StandardCharsets.UTF_8), "contenido exacto de claude-sandbox.json");
        assertContains(claudeLogText, "--settings|" + expectedSettings, "claude pasa --settings <ruta>");
        assertNotContains(claudeLogText, "--allowedTools", "claude no pasa --allowedTools");
        assertNotContains(claudeLogText, "--reasoning-effort", "claude no pasa --reasoning-effort");

        List<String> claudeLines = Files.readAllLines(home.resolve("bench/bprof/runs/haiku-test.jsonl"), StandardCharsets.UTF_8);
        assertEquals(2, claudeLines.size(), "2 lineas claude");
        assertContains(claudeLines.get(0), "\"agente\":\"claude\"", "c0 agente");
        assertContains(claudeLines.get(0), "\"version_agente\":", "c0 version_agente");
        assertNotContains(claudeLines.get(0), "\"version_copilot\":", "no escribe version_copilot");
        assertContains(claudeLines.get(0), "\"pasa\":true", "c0 pasa");
        assertContains(claudeLines.get(0), "\"tokens_entrada\":20", "c0 input");
        assertContains(claudeLines.get(0), "\"tokens_cache_lectura\":1000", "c0 cache_read");
        assertContains(claudeLines.get(0), "\"tokens_cache_escritura\":200", "c0 cache_write");
        assertContains(claudeLines.get(0), "\"tokens_salida\":80", "c0 output");
        assertContains(claudeLines.get(0), "\"turnos\":3", "c0 turnos");
        assertContains(claudeLines.get(0), "\"coste_usd\":0.015", "c0 coste_usd");
        assertContains(claudeLines.get(0), "\"estado_agente\":\"success\"", "c0 estado_agente");
        assertContains(claudeLines.get(1), "\"fallo_entorno\":false", "c1 agent_error no es fallo_entorno");
        assertContains(claudeLines.get(1), "\"estado_agente\":\"error_during_execution\"", "c1 estado_agente error");

        // 2. Perfil agy: prompt como ultimo argumento detras de -p, formato agy-json; llamada 2 status=ERROR
        Path agyRules = testDir.resolve("agy-rules.properties");
        Files.writeString(agyRules, """
                default.format=agy-json
                call.1.action=solve
                call.1.commit=%s
                call.1.inputTokens=5000
                call.1.cacheReadTokens=1500
                call.1.outputTokens=200
                call.1.turns=2
                call.2.action=agent_error
                call.2.inputTokens=400
                call.2.cacheReadTokens=0
                call.2.outputTokens=20
                call.2.turns=1
                """.formatted(cAdd), StandardCharsets.UTF_8);
        Path agyLog = testDir.resolve("agy-agent.log");
        Path agyCounter = testDir.resolve("agy-counter.txt");
        CliResult rAgy = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_BENCH_RULES", agyRules.toString(),
                "FAKE_AGENT_LOG_FILE", agyLog.toString(),
                "FAKE_AGENT_COUNTER_FILE", agyCounter.toString()
        ), "bench", "run", "bprof", "--agente", "agy", "--model", "gemini-4-hydrogen-medium", "--effort", "high", "--repeat", "2", "--label", "agy-test");
        assertExitZero(rAgy, "bench run agy");

        String agyLogText = Files.readString(agyLog, StandardCharsets.UTF_8);
        assertContains(agyLogText, "PROMPT_SOURCE=arg", "agy debe recibir prompt por argumento y no stdin");
        assertContains(agyLogText, "--disable-slash-commands", "agy pasa --disable-slash-commands");
        assertContains(agyLogText, "|-p|Arreglar add", "agy pasa -p <prompt> al final");
        assertNotContains(agyLogText, "--reasoning-effort", "agy no pasa --reasoning-effort");

        List<String> agyLines = Files.readAllLines(home.resolve("bench/bprof/runs/agy-test.jsonl"), StandardCharsets.UTF_8);
        assertEquals(2, agyLines.size(), "2 lineas agy");
        assertContains(agyLines.get(0), "\"agente\":\"agy\"", "a0 agente");
        assertContains(agyLines.get(0), "\"pasa\":true", "a0 pasa");
        assertContains(agyLines.get(0), "\"tokens_entrada\":5000", "a0 input");
        assertContains(agyLines.get(0), "\"tokens_cache_lectura\":1500", "a0 cache_read");
        assertContains(agyLines.get(0), "\"tokens_salida\":200", "a0 output");
        assertContains(agyLines.get(0), "\"turnos\":null", "a0 turnos null para agy");
        assertContains(agyLines.get(0), "\"coste_usd\":null", "a0 coste_usd null");
        assertContains(agyLines.get(0), "\"estado_agente\":\"SUCCESS\"", "a0 estado_agente SUCCESS");
        assertContains(agyLines.get(1), "\"fallo_entorno\":false", "a1 status ERROR no es fallo_entorno");
        assertContains(agyLines.get(1), "\"estado_agente\":\"ERROR\"", "a1 estado_agente ERROR");

        // 3. Prompt > 100 KB con --agente agy falla antes de lanzar el agente
        Path bigPreamble = testDir.resolve("big-preamble.md");
        Files.writeString(bigPreamble, "A".repeat(101 * 1024), StandardCharsets.UTF_8);
        Path noLaunchLog = testDir.resolve("no-launch.log");
        CliResult rBig = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_LOG_FILE", noLaunchLog.toString()
        ), "bench", "run", "bprof", "--agente", "agy", "--preambulo", bigPreamble.toString(), "--repeat", "1", "--label", "agy-big");
        assertTrue(rBig.exitCode() != 0, "prompt > 100 KB debe fallar");
        assertContains(rBig.stderr(), "100", "error debe mencionar el limite de 100 KB");
        assertTrue(!Files.exists(noLaunchLog), "no debe lanzar el agente cuando el prompt supera 100 KB");
    }

    private static void test85_benchPreamblePromptShaLegacyReportAndCrossAgentCompare(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createBenchDemoRepo(testDir.resolve("repo"));

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("tests"));
        Files.writeString(repo.resolve("tests/CalcAddTest.java"), """
                public final class CalcAddTest {
                    public static void main(String[] args) {
                        if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcAddTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar add");
        String cAdd = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a + b; }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Romper sub");

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcSubTest.java"), """
                public final class CalcSubTest {
                    public static void main(String[] args) {
                        if (Calc.sub(9, 4) != 5) throw new AssertionError("sub");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcSubTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar sub");
        String cSub = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        String fakeCmd = "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + TEST_CLASSES.toString().replace("\\", "/") + "\" FakeAgent";
        setupFakeAgentHome(home, Map.of(
                "agent.command.claude", fakeCmd,
                "agent.command.agy", fakeCmd
        ));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cAdd,
                "--bench", "bpre", "--id", "01-add", "--oracle", oracleRunnerCmd("CalcAddTest")), "new t1");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cSub,
                "--bench", "bpre", "--id", "02-sub", "--oracle", oracleRunnerCmd("CalcSubTest")), "new t2");

        Path skillFile = testDir.resolve("mi-skill.md");
        String skillText = "# Regla corta\n- Toca solo src/main\n";
        Files.writeString(skillFile, skillText, StandardCharsets.UTF_8);
        String expectedSha = sha256Hex12(skillText.getBytes(StandardCharsets.UTF_8));

        Path claudeRules = testDir.resolve("claude-pre-rules.properties");
        Files.writeString(claudeRules, """
                default.format=claude-json
                default.action=solve
                default.inputTokens=30
                default.cacheReadTokens=1000
                default.cacheWriteTokens=100
                default.outputTokens=70
                default.costUsd=0.0200
                call.1.commit=%s
                call.2.commit=%s
                """.formatted(cAdd, cSub), StandardCharsets.UTF_8);
        assertExitZero(runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_BENCH_RULES", claudeRules.toString()
        ), "bench", "run", "bpre", "--agente", "claude", "--model", "haiku", "--repeat", "1",
                "--preambulo", skillFile.toString(), "--label", "haiku-skill"), "run claude con preambulo");

        // Verificar prompt.md: preambulo + --- + instruccion
        List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(2, runDirs.size(), "2 runs para claude con preambulo");
        String prompt0 = Files.readString(runDirs.get(0).resolve("prompt.md"), StandardCharsets.UTF_8);
        assertEquals(skillText + "---\nArreglar add", prompt0, "prompt.md debe unir preambulo + --- + instruccion");

        List<String> claudeLines = Files.readAllLines(home.resolve("bench/bpre/runs/haiku-skill.jsonl"), StandardCharsets.UTF_8);
        assertContains(claudeLines.get(0), "\"preambulo\":\"mi-skill.md\"", "jsonl preambulo");
        assertContains(claudeLines.get(0), "\"preambulo_sha\":\"" + expectedSha + "\"", "jsonl preambulo_sha");

        // Pasada agy (falla en 01-add y 02-sub)
        Path agyRules = testDir.resolve("agy-pre-rules.properties");
        Files.writeString(agyRules, """
                default.format=agy-json
                default.action=fail
                default.inputTokens=2000
                default.cacheReadTokens=500
                default.outputTokens=100
                """, StandardCharsets.UTF_8);
        assertExitZero(runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_BENCH_RULES", agyRules.toString()
        ), "bench", "run", "bpre", "--agente", "agy", "--model", "gemini-4-hydrogen-medium", "--repeat", "1",
                "--label", "hydrogen-base"), "run agy");

        // Anadir un .jsonl antiguo (A0/A0b) para comprobar compatibilidad de lectura en report
        Files.writeString(home.resolve("bench/bpre/runs/legacy-a0.jsonl"),
                "{\"tarea\":\"01-add\",\"repeticion\":1,\"pasa\":true,\"fallo_entorno\":false,\"segundos\":1.0,\"nanoAiu\":100000000,\"creditos\":0.1,\"premiumRequests\":1,\"modelo\":\"old\",\"version_copilot\":\"1.0\"}\n"
                        + "{\"tarea\":\"02-sub\",\"repeticion\":1,\"pasa\":false,\"fallo_entorno\":false,\"segundos\":1.0,\"nanoAiu\":100000000,\"creditos\":0.1,\"premiumRequests\":1,\"modelo\":\"old\",\"version_copilot\":\"1.0\"}\n",
                StandardCharsets.UTF_8);

        CliResult rep = runCli(home, "", Map.of(), "bench", "report", "bpre");
        assertExitZero(rep, "bench report bpre");
        assertContains(rep.stdout(), "haiku-skill", "report incluye haiku-skill");
        assertContains(rep.stdout(), "hydrogen-base", "report incluye hydrogen-base");
        assertContains(rep.stdout(), "legacy-a0", "report incluye legacy-a0");
        assertContains(rep.stdout(), "$0.0200", "report incluye coste en $");
        assertContains(rep.stdout(), "tokens medios=1200", "report incluye tokens medios claude");
        assertContains(rep.stdout(), "tokens medios=2600", "report incluye tokens medios agy unificado");
        assertContains(rep.stdout(), "Ent.\tCacheL\tCacheE\tSal.\tTokens\tTurnos\tUSD\tTiempo(s)", "report incluye columnas A0d");
        assertContains(rep.stdout(), "turnos medios=—", "report agy muestra — en turnos");

        CliResult cmp = runCli(home, "", Map.of(), "bench", "report", "bpre", "--compare", "haiku-skill", "hydrogen-base");
        assertExitZero(cmp, "bench report --compare haiku-skill hydrogen-base");
        assertContains(cmp.stdout(), "Tareas comunes: 2", "compare cruza etiquetas de agentes distintos");
        assertContains(cmp.stdout(), "Diferencia media (haiku-skill - hydrogen-base): +100.0%", "diferencia claude vs agy");
        assertContains(cmp.stdout(), "Tokens:", "compare muestra coste en Tokens");
        assertNotContains(cmp.stdout(), "USD:", "compare sin USD cuando agy no tiene $");
    }

    private static void test86_benchA0dCostCompareAndSettingsFile(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createBenchDemoRepo(testDir.resolve("repo"));

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("tests"));
        Files.writeString(repo.resolve("tests/CalcAddTest.java"), """
                public final class CalcAddTest {
                    public static void main(String[] args) {
                        if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcAddTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar add");
        String cAdd = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a + b; }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Romper sub");

        Files.writeString(repo.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a + b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcSubTest.java"), """
                public final class CalcSubTest {
                    public static void main(String[] args) {
                        if (Calc.sub(9, 4) != 5) throw new AssertionError("sub");
                    }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcSubTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar sub");
        String cSub = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        String fakeCmd = "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + TEST_CLASSES.toString().replace("\\", "/") + "\" FakeAgent";
        setupFakeAgentHome(home, Map.of("agent.command.claude", fakeCmd));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cAdd,
                "--bench", "bcost", "--id", "01-add", "--oracle", oracleRunnerCmd("CalcAddTest")), "new t1");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", cSub,
                "--bench", "bcost", "--id", "02-sub", "--oracle", oracleRunnerCmd("CalcSubTest")), "new t2");

        Path baseRules = testDir.resolve("base-rules.properties");
        Files.writeString(baseRules, """
                default.format=claude-json
                default.action=solve
                default.inputTokens=40
                default.cacheReadTokens=2000
                default.cacheWriteTokens=200
                default.outputTokens=160
                default.costUsd=0.0400
                default.turns=4
                call.1.commit=%s
                call.2.commit=%s
                """.formatted(cAdd, cSub), StandardCharsets.UTF_8);
        assertExitZero(runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_BENCH_RULES", baseRules.toString()
        ), "bench", "run", "bcost", "--agente", "claude", "--model", "haiku", "--repeat", "1",
                "--label", "base-run"), "run base");

        Path skillRules = testDir.resolve("skill-rules.properties");
        Files.writeString(skillRules, """
                default.format=claude-json
                default.action=solve
                default.inputTokens=20
                default.cacheReadTokens=1000
                default.cacheWriteTokens=100
                default.outputTokens=80
                default.costUsd=0.0200
                default.turns=2
                call.1.commit=%s
                call.2.commit=%s
                """.formatted(cAdd, cSub), StandardCharsets.UTF_8);
        assertExitZero(runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_BENCH_RULES", skillRules.toString()
        ), "bench", "run", "bcost", "--agente", "claude", "--model", "haiku", "--repeat", "1",
                "--label", "skill-run"), "run skill");

        CliResult cmp = runCli(home, "", Map.of(), "bench", "report", "bcost", "--compare", "base-run", "skill-run");
        assertExitZero(cmp, "bench report --compare base-run skill-run");
        assertContains(cmp.stdout(), "Coste (cambio relativo base-run -> skill-run):", "cabecera coste compare");
        assertContains(cmp.stdout(), "Tokens: -50.0% ±0.0%", "tokens -50% en ambas tareas");
        assertContains(cmp.stdout(), "USD: -50.0% ±0.0%", "USD -50% en ambas tareas");
        assertContains(cmp.stdout(), "baja en 2/2 tareas | menor en skill-run", "veredicto coste USD");
    }

    private static final String CALC_BUGGY = "public final class Calc {\n"
            + "    public static int add(int a, int b) { return a - b; }\n"
            + "    public static int sub(int a, int b) { return a - b; }\n"
            + "}\n";
    private static final String CALC_ADD_FIXED = "public final class Calc {\n"
            + "    public static int add(int a, int b) { return a + b; }\n"
            + "    public static int sub(int a, int b) { return a - b; }\n"
            + "}\n";
    private static final String CALC_WITH_MUL = "public final class Calc {\n"
            + "    public static int add(int a, int b) { return a + b; }\n"
            + "    public static int sub(int a, int b) { return a - b; }\n"
            + "    public static int mul(int a, int b) { return a * b; }\n"
            + "}\n";

    /** Repo con src/main/java, un test que pasa, otro que ya fallaba, y dos commits: arreglar add y anadir mul. */
    private static String[] createMapaDemoRepo(Path repo) throws Exception {
        Files.createDirectories(repo.resolve("src/main/java"));
        Files.createDirectories(repo.resolve("tests"));
        runSimple(repo, "git", "init", "-q");
        runSimple(repo, "git", "config", "user.email", "test@example.com");
        runSimple(repo, "git", "config", "user.name", "Test User");
        Files.writeString(repo.resolve("src/main/java/Calc.java"), CALC_BUGGY, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcSubTest.java"),
                "public final class CalcSubTest { public static void main(String[] a) {"
                        + " if (Calc.sub(5, 3) != 2) throw new AssertionError(\"sub\"); } }\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/KnownBadTest.java"),
                "public final class KnownBadTest { public static void main(String[] a) {"
                        + " throw new AssertionError(\"roto de origen\"); } }\n", StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/main/java/Calc.java", "tests/CalcSubTest.java", "tests/KnownBadTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "init calc");

        Files.writeString(repo.resolve("src/main/java/Calc.java"), CALC_ADD_FIXED, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcAddTest.java"),
                "public final class CalcAddTest { public static void main(String[] a) {"
                        + " if (Calc.add(2, 3) != 5) throw new AssertionError(\"add\"); } }\n", StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/main/java/Calc.java", "tests/CalcAddTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Arreglar add");
        String cAdd = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

        Files.writeString(repo.resolve("src/main/java/Calc.java"), CALC_WITH_MUL, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("tests/CalcMulTest.java"),
                "public final class CalcMulTest { public static void main(String[] a) {"
                        + " if (Calc.mul(3, 4) != 12) throw new AssertionError(\"mul\"); } }\n", StandardCharsets.UTF_8);
        runSimple(repo, "git", "add", "src/main/java/Calc.java", "tests/CalcMulTest.java");
        runSimple(repo, "git", "commit", "-q", "-m", "Anadir mul");
        String cMul = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();
        return new String[] {cAdd, cMul};
    }

    private static String javaCmdFor(String mainClass) {
        return "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + TEST_CLASSES.toString().replace("\\", "/") + "\" " + mainClass;
    }

    private static String propertiesEscape(String text) {
        return text.replace("\\", "\\\\").replace("\n", "\\n");
    }

    private static void test87_benchHiddenOracleValidationCheckAndRun(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = testDir.resolve("repo");
        String[] commits = createMapaDemoRepo(repo);
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        // Oculta valida: los tests compilan contra src/main del padre y fallan
        CliResult okHidden = runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", commits[0],
                "--bench", "ocu", "--id", "add", "--oracle", oracleRunnerCmd("CalcAddTest"),
                "--timeout", "60", "--oculto");
        assertExitZero(okHidden, "bench new --oculto con tests que compilan");
        assertContains(okHidden.stdout(), "vale como oculta", "bench new dice que vale como oculta");
        Path addFile = home.resolve("bench/ocu/add/tarea.properties");
        assertContains(Files.readString(addFile, StandardCharsets.UTF_8), "oraculo.visible=false", "tarea oculta guardada");

        // Oculta rechazada: CalcMulTest usa Calc.mul, que todavia no existe en el padre
        CliResult badHidden = runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", commits[1],
                "--bench", "ocu", "--id", "mul", "--oracle", oracleRunnerCmd("CalcMulTest"),
                "--timeout", "60", "--oculto");
        assertTrue(badHidden.exitCode() != 0, "bench new --oculto debe rechazar tests que no compilan");
        assertContains(badHidden.stderr(), "no compilan contra el src/main", "motivo del rechazo");
        assertTrue(!Files.exists(home.resolve("bench/ocu/mul/tarea.properties")), "no se crea la tarea rechazada");

        // Visible con tests que no compilan en el padre: sigue valiendo (comportamiento de A0)
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", commits[1],
                "--bench", "ocu", "--id", "mul", "--oracle", oracleRunnerCmd("CalcMulTest"),
                "--timeout", "60"), "bench new visible");
        assertContains(Files.readString(home.resolve("bench/ocu/mul/tarea.properties"), StandardCharsets.UTF_8),
                "oraculo.visible=true", "tarea visible guardada");

        // bench check: cuenta cuantas valen como ocultas, sin agentes y sin tocar las tareas
        String before = Files.readString(addFile, StandardCharsets.UTF_8);
        CliResult check = runCli(home, "", Map.of(), "bench", "check", "ocu");
        assertExitZero(check, "bench check ocu");
        assertContains(check.stdout(), "Valen como ocultas: 1 de 2.", "cuenta de tareas que valen");
        assertContains(check.stdout(), "NO vale mul", "lista la que no vale");
        assertContains(check.stdout(), "cannot find symbol", "da el motivo de compilacion");
        assertEquals(before, Files.readString(addFile, StandardCharsets.UTF_8), "check no cambia la tarea");
        assertEquals(List.of(), listDirs(home.resolve("bench/.worktrees")), "check no deja worktrees");

        // Run: el agente no ve el oraculo oculto, y el oraculo se pone despues y puntua
        Path rulesFile = testDir.resolve("rules.properties");
        Files.writeString(rulesFile, "default.action=solve\n"
                + "default.file=src/main/java/Calc.java\n"
                + "default.content=" + propertiesEscape(CALC_WITH_MUL) + "\n", StandardCharsets.UTF_8);
        Path agentLog = testDir.resolve("agent.log");
        CliResult run = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter.txt").toString(),
                "FAKE_AGENT_BENCH_RULES", rulesFile.toString(),
                "FAKE_AGENT_LOG_FILE", agentLog.toString(),
                "FAKE_AGENT_PROBE", "tests/CalcAddTest.java,tests/CalcMulTest.java"
        ), "bench", "run", "ocu", "--model", "m-oc", "--repeat", "1");
        assertExitZero(run, "bench run ocu");
        String[] blocks = Files.readString(agentLog, StandardCharsets.UTF_8).split("---\n");
        assertTrue(blocks[0].contains("PROBE=\n"), "tarea oculta: el agente no ve ningun test del oraculo:\n" + blocks[0]);
        assertTrue(blocks[1].contains("PROBE=tests/CalcAddTest.java,tests/CalcMulTest.java"),
                "tarea visible: el agente ve su oraculo (y el test que ya estaba):\n" + blocks[1]);
        List<String> lines = Files.readAllLines(home.resolve("bench/ocu/runs/m-oc.jsonl"), StandardCharsets.UTF_8);
        assertEquals(2, lines.size(), "dos ejecuciones");
        assertContains(lines.get(0), "\"pasa\":true", "oculta: el oraculo se pone despues y pasa");
        assertContains(lines.get(0), "\"sospechosa\":false", "oculta: tocar solo src/main no es sospechoso");
        assertContains(lines.get(1), "\"pasa\":true", "visible: pasa");
        assertContains(lines.get(0), "\"suite_pasa\":null", "sin suite configurada no se apunta suite_pasa");
        assertEquals(List.of(), listDirs(home.resolve("bench/.worktrees")), "run no deja worktrees");
    }

    private static void test88_benchSuitePassedIgnoresKnownFailuresAndReports(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = testDir.resolve("repo");
        String[] commits = createMapaDemoRepo(repo);
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        CliResult created = runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", commits[0],
                "--bench", "suite", "--id", "add", "--oracle", oracleRunnerCmd("CalcAddTest"),
                "--suite", oracleRunnerCmd("--suite"), "--timeout", "60");
        assertExitZero(created, "bench new con suite");
        assertContains(created.stdout(), "ya falla en el origen en 1 test(s)", "apunta el test que ya fallaba");
        assertContains(created.stdout(), "KnownBadTest#main", "dice cual");
        String taskText = Files.readString(home.resolve("bench/suite/add/tarea.properties"), StandardCharsets.UTF_8);
        assertContains(taskText, "suite.fallos_conocidos=KnownBadTest", "guarda el fallo conocido en la tarea");

        String solved = propertiesEscape(CALC_ADD_FIXED);
        String subBroken = propertiesEscape(CALC_ADD_FIXED.replace("sub(int a, int b) { return a - b; }",
                "sub(int a, int b) { return a + b; }"));
        Path rulesFile = testDir.resolve("rules.properties");
        Files.writeString(rulesFile, "call.1.action=solve\ncall.1.file=src/main/java/Calc.java\ncall.1.content=" + solved + "\n"
                + "call.2.action=solve\ncall.2.file=src/main/java/Calc.java\ncall.2.content=" + subBroken + "\n"
                + "call.3.action=fail\n", StandardCharsets.UTF_8);
        CliResult run = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter.txt").toString(),
                "FAKE_AGENT_BENCH_RULES", rulesFile.toString()
        ), "bench", "run", "suite", "--model", "m-s", "--repeat", "3");
        assertExitZero(run, "bench run suite");
        List<String> lines = Files.readAllLines(home.resolve("bench/suite/runs/m-s.jsonl"), StandardCharsets.UTF_8);
        assertEquals(3, lines.size(), "tres ejecuciones");
        assertContains(lines.get(0), "\"pasa\":true", "rep 1 pasa el oraculo");
        assertContains(lines.get(0), "\"suite_pasa\":true", "rep 1: solo falla el test que ya fallaba en el origen");
        assertContains(lines.get(1), "\"pasa\":true", "rep 2 pasa el oraculo");
        assertContains(lines.get(1), "\"suite_pasa\":false", "rep 2: rompe CalcSubTest, la suite no pasa");
        assertContains(lines.get(2), "\"pasa\":false", "rep 3 no pasa el oraculo");
        assertContains(lines.get(2), "\"suite_pasa\":false", "rep 3: la suite tampoco");
        assertContains(run.stdout(), "suite OK", "la salida muestra la suite");

        CliResult report = runCli(home, "", Map.of(), "bench", "report", "suite");
        assertExitZero(report, "bench report suite");
        assertContains(report.stdout(), "suite_pasa=1/3", "el informe suma suite_pasa");
        assertContains(report.stdout(), "\t1/3\t", "el informe lleva la columna Suite por tarea");
    }

    private static void test89_benchArmsRotationFichaToolAndUsdCap(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = testDir.resolve("repo");
        String[] commits = createMapaDemoRepo(repo);
        setupFakeAgentHome(home, Map.of(
                "agent.command.claude", javaCmdFor("FakeAgent"),
                "bench.lanzador", javaCmdFor("FakeMapa")));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", commits[0],
                "--bench", "arms", "--id", "add", "--oracle", oracleRunnerCmd("CalcAddTest"), "--timeout", "60"), "new add");
        assertExitZero(runCli(home, "", Map.of(), "bench", "new", "demo", "--from-commit", commits[1],
                "--bench", "arms", "--id", "mul", "--oracle", oracleRunnerCmd("CalcMulTest"), "--timeout", "60"), "new mul");
        copyTree(home.resolve("bench/arms"), home.resolve("bench/armstope"));

        Path skill = testDir.resolve("skill.md");
        Files.writeString(skill, "SKILL-TEXTO\n", StandardCharsets.UTF_8);
        Path suffix = testDir.resolve("sufijo.md");
        Files.writeString(suffix, "SUFIJO-TEXTO\n", StandardCharsets.UTF_8);
        Path armsFile = testDir.resolve("brazos.properties");
        Files.writeString(armsFile, String.join("\n",
                "brazo.1.etiqueta=base", "brazo.1.agente=claude", "brazo.1.modelo=m-base", "brazo.1.preambulo=" + propertiesEscape(skill.toString()),
                "brazo.2.etiqueta=ficha", "brazo.2.agente=claude", "brazo.2.modelo=m-ficha", "brazo.2.preambulo=" + propertiesEscape(skill.toString()), "brazo.2.ficha=si",
                "brazo.3.etiqueta=herr", "brazo.3.agente=claude", "brazo.3.modelo=m-herr", "brazo.3.preambulo=" + propertiesEscape(skill.toString()), "brazo.3.herramienta=si",
                "brazo.4.etiqueta=todo", "brazo.4.agente=claude", "brazo.4.modelo=m-todo", "brazo.4.preambulo=" + propertiesEscape(skill.toString()),
                "brazo.4.ficha=si", "brazo.4.herramienta=si", "brazo.4.sufijo=" + propertiesEscape(suffix.toString()),
                ""), StandardCharsets.UTF_8);
        Path rulesFile = testDir.resolve("rules.properties");
        Files.writeString(rulesFile, "default.format=claude-json\ndefault.costUsd=0.5\ndefault.action=solve\n"
                + "default.file=src/main/java/Calc.java\n"
                + "default.content=" + propertiesEscape(CALC_WITH_MUL) + "\n", StandardCharsets.UTF_8);
        Path agentLog = testDir.resolve("agent.log");
        Path mapaLog = testDir.resolve("mapa.log");
        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter.txt").toString(),
                "FAKE_AGENT_BENCH_RULES", rulesFile.toString(),
                "FAKE_AGENT_LOG_FILE", agentLog.toString(),
                "FAKE_AGENT_IDE_CALLS", "llamadores:Calc.add;impacto:Calc.sub",
                "FAKE_MAPA_LOG", mapaLog.toString());

        CliResult both = runCli(home, "", env, "bench", "run", "arms", "--brazos", armsFile.toString(), "--model", "x");
        assertTrue(both.exitCode() != 0 && both.stderr().contains("--brazos no se combina"),
                "--brazos y --model a la vez se rechaza: " + both.stderr());

        CliResult run = runCli(home, "", env, "bench", "run", "arms", "--brazos", armsFile.toString(), "--repeat", "2");
        assertExitZero(run, "bench run con brazos");
        assertContains(run.stdout(), "Completadas 16 ejecuciones", "2 tareas x 2 repeticiones x 4 brazos");

        // Orden rotado: k = tarea*repeat + (rep-1); empieza en el brazo k mod 4
        List<String> models = new ArrayList<>();
        List<String> idePath = new ArrayList<>();
        for (String line : Files.readAllLines(agentLog, StandardCharsets.UTF_8)) {
            if (line.startsWith("ARGS=")) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("--model\\|([^|]+)").matcher(line);
                assertTrue(m.find(), "ARGS con --model: " + line);
                models.add(m.group(1));
            } else if (line.startsWith("IDE_ON_PATH=")) {
                idePath.add(line.substring("IDE_ON_PATH=".length()));
            }
        }
        List<String> rotation = List.of(
                "m-base", "m-ficha", "m-herr", "m-todo",
                "m-ficha", "m-herr", "m-todo", "m-base",
                "m-herr", "m-todo", "m-base", "m-ficha",
                "m-todo", "m-base", "m-ficha", "m-herr");
        assertEquals(rotation, models, "orden de los brazos por tarea y repeticion");
        List<String> expectedIde = new ArrayList<>();
        for (String model : rotation) {
            expectedIde.add(model.equals("m-herr") || model.equals("m-todo") ? "si" : "no");
        }
        assertEquals(expectedIde, idePath, "solo los brazos con herramienta tienen ide en el PATH");

        // Un jsonl por brazo, con el brazo y los campos de ficha y herramienta
        for (String label : List.of("base", "ficha", "herr", "todo")) {
            List<String> lines = Files.readAllLines(home.resolve("bench/arms/runs/" + label + ".jsonl"), StandardCharsets.UTF_8);
            assertEquals(4, lines.size(), "cuatro lineas en " + label + ".jsonl");
            for (String line : lines) {
                assertContains(line, "\"brazo\":\"" + label + "\"", "brazo en " + label);
                assertContains(line, "\"pasa\":true", "el agente resuelve en " + label);
                assertNotContains(line, ".idefalso", "el registro de mapa no cuenta como fichero tocado");
                boolean hasFicha = label.equals("ficha") || label.equals("todo");
                boolean hasTool = label.equals("herr") || label.equals("todo");
                assertContains(line, hasFicha ? "\"ficha_cubre\":true" : "\"ficha_cubre\":null", "ficha_cubre en " + label);
                assertContains(line, hasFicha ? "\"ficha_caracteres\":30" : "\"ficha_caracteres\":null", "ficha_caracteres en " + label);
                assertContains(line, hasTool ? "\"mapa_consultas\":2" : "\"mapa_consultas\":null", "mapa_consultas en " + label);
                assertContains(line, hasTool ? "\"mapa_tipos\":{\"llamadores\":1,\"impacto\":1}" : "\"mapa_tipos\":null", "mapa_tipos en " + label);
            }
        }
        long launchers = 0;
        long usageCopies = 0;
        for (Path runDir : listDirs(home.resolve("repos/demo/runs"))) {
            launchers += Files.isExecutable(runDir.resolve("ide")) ? 1 : 0;
            usageCopies += Files.isRegularFile(runDir.resolve("mapa-uso.jsonl")) ? 1 : 0;
        }
        assertEquals(8L, launchers, "un lanzador ide por cada ejecucion con herramienta");
        assertEquals(8L, usageCopies, "el registro de uso se copia a la carpeta de cada ejecucion con herramienta");
        assertContains(Files.readString(repo.resolve(".git/info/exclude"), StandardCharsets.UTF_8), ".idefalso/",
                ".idefalso/ va a info/exclude del repo");

        // Prompt: skill, ficha con rotulo, instruccion y sufijo; la ficha se pide una vez por tarea
        List<Path> runDirs = listDirs(home.resolve("repos/demo/runs"));
        assertEquals(16, runDirs.size(), "16 carpetas de ejecucion");
        for (int i = 0; i < rotation.size(); i++) {
            String prompt = Files.readString(runDirs.get(i).resolve("prompt.md"), StandardCharsets.UTF_8);
            String model = rotation.get(i);
            String instruction = i < 8 ? "Arreglar add" : "Anadir mul";
            assertTrue(prompt.indexOf("SKILL-TEXTO") == 0, "la skill va primero (" + model + ")");
            assertTrue(prompt.contains(instruction), "la instruccion va en el prompt (" + model + ")");
            if (model.equals("m-ficha") || model.equals("m-todo")) {
                int skillAt = prompt.indexOf("SKILL-TEXTO");
                int fichaAt = prompt.indexOf("Ficha de contexto (ide mapa):\nClase Calc\nmetodo add(int,int)");
                assertTrue(skillAt < fichaAt && fichaAt < prompt.indexOf(instruction),
                        "la ficha va despues de la skill y antes de la instruccion (" + model + "):\n" + prompt);
            } else {
                assertNotContains(prompt, "Ficha de contexto", "sin ficha en " + model);
            }
            if (model.equals("m-todo")) {
                assertTrue(prompt.endsWith("SUFIJO-TEXTO"), "el sufijo va al final (" + model + "):\n" + prompt);
            } else {
                assertNotContains(prompt, "SUFIJO-TEXTO", "sin sufijo en " + model);
            }
        }
        long fichaCalls = Files.readAllLines(mapaLog, StandardCharsets.UTF_8).stream()
                .filter(l -> l.contains(" ficha ")).count();
        assertEquals(2L, fichaCalls, "la ficha se calcula una vez por tarea, no por brazo ni repeticion");
        for (String l : Files.readAllLines(mapaLog, StandardCharsets.UTF_8)) {
            if (l.contains(" ficha ")) {
                assertTrue(l.startsWith("mapa --dir ") && l.contains("--instruccion ") && l.endsWith("--json --sin-registro"),
                        "llamada a la ficha con los argumentos del contrato: " + l);
            }
        }
        assertEquals(List.of(), listDirs(home.resolve("bench/.worktrees")), "no quedan worktrees");

        // Tope de dinero: cada ejecucion cuesta 0,5 USD; con 1,2 se para antes de la cuarta
        Map<String, String> capEnv = new java.util.HashMap<>(env);
        capEnv.put("FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter-cap.txt").toString());
        capEnv.put("FAKE_MAPA_FICHA_FILES", "src/main/java/Otro.java");
        CliResult capped = runCli(home, "", capEnv, "bench", "run", "armstope", "--brazos", armsFile.toString(),
                "--repeat", "2", "--tope-usd", "1.2");
        assertExitZero(capped, "bench run con tope");
        assertContains(capped.stdout(), "Tope de 1.20 USD superado (acumulado 1.5000 USD)", "avisa del tope");
        assertContains(capped.stdout(), "Completadas 3 ejecuciones", "paro tras tres ejecuciones");
        List<String> fichaLines = Files.readAllLines(home.resolve("bench/armstope/runs/ficha.jsonl"), StandardCharsets.UTF_8);
        assertEquals(1, fichaLines.size(), "el brazo ficha corrio una vez antes del tope");
        assertContains(fichaLines.get(0), "\"ficha_cubre\":false", "la ficha no nombra el fichero que cambio el commit");

        // Ficha rota: fallo de entorno de tipo ficha, sin gastar el agente
        Path soloFicha = testDir.resolve("solo-ficha.properties");
        Files.writeString(soloFicha, "brazo.1.etiqueta=solo-ficha\nbrazo.1.agente=claude\nbrazo.1.modelo=m-x\nbrazo.1.ficha=si\n",
                StandardCharsets.UTF_8);
        Map<String, String> failEnv = new java.util.HashMap<>(env);
        failEnv.put("FAKE_MAPA_FAIL", "1");
        Path failLog = testDir.resolve("agent-fail.log");
        failEnv.put("FAKE_AGENT_LOG_FILE", failLog.toString());
        CliResult broken = runCli(home, "", failEnv, "bench", "run", "armstope", "--brazos", soloFicha.toString());
        assertExitZero(broken, "bench run con la ficha rota");
        assertContains(broken.stdout(), "La ficha falló", "avisa de la ficha");
        List<String> brokenLines = Files.readAllLines(home.resolve("bench/armstope/runs/solo-ficha.jsonl"), StandardCharsets.UTF_8);
        assertEquals(2, brokenLines.size(), "una linea por tarea");
        for (String line : brokenLines) {
            assertContains(line, "\"fallo_entorno\":true", "fallo de entorno");
            assertContains(line, "\"fallo_entorno_tipo\":\"ficha\"", "de tipo ficha");
        }
        assertTrue(!Files.exists(failLog), "no se lanzo el agente");
    }

    private static void test90_benchCompareZFromCli(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        String bench = "zbench";
        Path runs = home.resolve("bench").resolve(bench).resolve("runs");
        Files.createDirectories(runs);
        List<String> tasks = List.of("t1", "t2", "t3", "t4");
        for (String id : tasks) {
            Path dir = home.resolve("bench").resolve(bench).resolve(id);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("tarea.properties"), "id=" + id + "\nrepo=demo\ncommit.base=b\ncommit.origen=s\n"
                    + "instruccion=i\noraculo.cmd=x\noraculo.ficheros=tests/T.java\n", StandardCharsets.UTF_8);
        }
        // A acierta siempre; B: t1 1/1, t2 2/3, t3 0/1, t4 0/1 -> diferencias 0, 1/3, 1, 1 (media 7/12, EE 0,25)
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        for (String id : tasks) {
            a.append("{\"tarea\":\"").append(id).append("\",\"repeticion\":1,\"pasa\":true,\"fallo_entorno\":false,\"segundos\":1.0,\"modelo\":\"a\"}\n");
        }
        String[][] bResults = {{"t1", "true"}, {"t2", "true"}, {"t2", "true"}, {"t2", "false"}, {"t3", "false"}, {"t4", "false"}};
        int rep = 0;
        for (String[] r : bResults) {
            rep = r[0].equals("t2") ? rep + 1 : 1;
            b.append("{\"tarea\":\"").append(r[0]).append("\",\"repeticion\":").append(rep).append(",\"pasa\":").append(r[1])
                    .append(",\"fallo_entorno\":false,\"segundos\":1.0,\"modelo\":\"b\"}\n");
        }
        Files.writeString(runs.resolve("a.jsonl"), a.toString(), StandardCharsets.UTF_8);
        Files.writeString(runs.resolve("b.jsonl"), b.toString(), StandardCharsets.UTF_8);
        setupFakeAgentHome(home, Map.of());

        CliResult normal = runCli(home, "", Map.of(), "bench", "report", bench, "--compare", "a", "b");
        assertExitZero(normal, "compare con z por defecto");
        assertContains(normal.stdout(), "Intervalo: ±1.96·EE", "z por defecto 1,96");
        assertContains(normal.stdout(), "+58.3% ±49.0% (EE=0.2500)", "cifras con z 1,96");
        assertContains(normal.stdout(), "Veredicto: gana a", "significativa con z 1,96");

        CliResult strict = runCli(home, "", Map.of(), "bench", "report", bench, "--compare", "a", "b", "--z", "2.5");
        assertExitZero(strict, "compare con --z 2.5");
        assertContains(strict.stdout(), "Intervalo: ±2.5·EE", "z pedido");
        assertContains(strict.stdout(), "+58.3% ±62.5% (EE=0.2500)", "cifras con z 2,5");
        assertContains(strict.stdout(), "Veredicto: sin diferencia", "ya no es significativa con z 2,5");

        CliResult zero = runCli(home, "", Map.of(), "bench", "report", bench, "--compare", "a", "b", "--z", "0");
        assertTrue(zero.exitCode() != 0 && zero.stderr().contains("--z debe ser > 0"), "z cero se rechaza: " + zero.stderr());
        CliResult alone = runCli(home, "", Map.of(), "bench", "report", bench, "--z", "2.5");
        assertTrue(alone.exitCode() != 0 && alone.stderr().contains("--z solo vale junto a --compare"),
                "--z sin --compare se rechaza: " + alone.stderr());
    }

    private static String sha256Hex12(byte[] data) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < 6; i++) {
            sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xFF));
        }
        return sb.toString();
    }

    private static void runBenchWithRules(
            Path home, Path testDir, String bench, String model, int repeat, String rulesContent) throws Exception {
        Path rulesFile = testDir.resolve("rules-" + model + ".properties");
        Files.writeString(rulesFile, rulesContent, StandardCharsets.UTF_8);
        Path counterFile = testDir.resolve("counter-" + model + ".txt");
        Files.deleteIfExists(counterFile);
        CliResult res = runCli(home, "", Map.of(
                "FAKE_AGENT_MODE", "bench",
                "FAKE_AGENT_COUNTER_FILE", counterFile.toString(),
                "FAKE_AGENT_BENCH_RULES", rulesFile.toString(),
                "FAKE_AGENT_VERSION", "copilot-fake 2.1.0"
        ), "bench", "run", bench, "--model", model, "--repeat", Integer.toString(repeat));
        assertExitZero(res, "bench run " + model);
    }

    private static Path createBenchDemoRepo(Path repoDir) throws Exception {
        Files.createDirectories(repoDir.resolve("src"));
        runSimple(repoDir, "git", "init", "-q");
        runSimple(repoDir, "git", "config", "user.email", "test@example.com");
        runSimple(repoDir, "git", "config", "user.name", "Test User");
        Files.writeString(repoDir.resolve("src/Calc.java"), """
                public final class Calc {
                    public static int add(int a, int b) { return a - b; }
                    public static int sub(int a, int b) { return a - b; }
                }
                """, StandardCharsets.UTF_8);
        runSimple(repoDir, "git", "add", "src/Calc.java");
        runSimple(repoDir, "git", "commit", "-q", "-m", "init calc");
        return repoDir;
    }

    private static String oracleRunnerCmd(String testClass) {
        return "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + TEST_CLASSES.toString().replace("\\", "/") + "\" BenchOracleRunner " + testClass;
    }

    private static int countPrefixLines(String text, String prefix) {
        int count = 0;
        for (String line : text.split("\\R")) {
            if (line.startsWith(prefix)) {
                count++;
            }
        }
        return count;
    }

    private static int countLines(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return 0;
        }
        int count = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private static List<Path> findTmpFiles(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(p -> p.getFileName().toString().startsWith(".tmp-")).toList();
        }
    }

    private static String runSimpleOut(Path cwd, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) {
            throw new AssertionError("Comando fallo (" + String.join(" ", cmd) + "): " + out);
        }
        return out;
    }

    private static Path createFakeJava(Path jdkDir, String versionOutput) throws IOException {
        Path bin = jdkDir.resolve("bin");
        Files.createDirectories(bin);
        Path javaExe = bin.resolve("java");
        String script = "#!/bin/sh\n"
                + "printf '%s\\n' '" + versionOutput.replace("'", "'\\''") + "' >&2\n"
                + "exit 0\n";
        Files.writeString(javaExe, script, StandardCharsets.UTF_8);
        javaExe.toFile().setExecutable(true);
        return javaExe;
    }

    private static String findExecutable(String cmd) {
        try {
            Process p = new ProcessBuilder(cmd, "--version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            return p.waitFor() == 0 ? cmd : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static CliResult runServerHttpTest(Path testDir, String caseName) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(JAVA_EXE);
        cmd.add("-cp");
        cmd.add(TEST_CLASSES + File.pathSeparator + IDE_CLASSES);
        cmd.add("ServerHttpTests");
        cmd.add(caseName);
        cmd.add(testDir.toString());
        cmd.add(JAVA_EXE);
        cmd.add(IDE_CLASSES.toString());
        cmd.add(FAKE_AGENT.toString());
        cmd.add(WORKSPACE.toString());
        return runProcessInDir(testDir, testDir.resolve("unused-home"), "", Map.of(), cmd.toArray(String[]::new));
    }

    private static CliResult runUnitCheck(Path workDir, String... unitArgs) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(JAVA_EXE);
        cmd.add("-cp");
        cmd.add(TEST_CLASSES + File.pathSeparator + IDE_CLASSES);
        cmd.add("UnitChecks");
        cmd.addAll(List.of(unitArgs));
        return runProcessInDir(workDir, workDir.resolve("unused-home"), "", Map.of(), cmd.toArray(String[]::new));
    }

    private static void setupFakeAgentHome(Path home, Map<String, String> overrides) throws IOException {
        Files.createDirectories(home);
        Properties p = new Properties();
        p.setProperty("agent.command", "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + TEST_CLASSES.toString().replace("\\", "/") + "\" FakeAgent");
        p.setProperty("agent.model", "");
        p.setProperty("agent.effort", "");
        p.setProperty("agent.timeoutSec", "10");
        p.setProperty("agent.retries", "0");
        p.setProperty("handoff.model", "");
        p.setProperty("handoff.maxBytes", "12000");
        overrides.forEach(p::setProperty);
        saveProps(home.resolve("config.properties"), p);
    }

    private static Path createGitRepo(Path repoDir) throws Exception {
        Files.createDirectories(repoDir);
        runSimple(repoDir, "git", "init", "-q");
        runSimple(repoDir, "git", "config", "user.email", "test@example.com");
        runSimple(repoDir, "git", "config", "user.name", "Test User");
        Files.writeString(repoDir.resolve("README.md"), "# Demo\n", StandardCharsets.UTF_8);
        runSimple(repoDir, "git", "add", "README.md");
        runSimple(repoDir, "git", "commit", "-q", "-m", "init");
        return repoDir;
    }

    private static void runSimple(Path cwd, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) {
            throw new AssertionError("Comando falló (" + String.join(" ", cmd) + "): " + out);
        }
    }

    private static void compileForTests() throws IOException {
        Files.createDirectories(IDE_CLASSES);
        Files.createDirectories(TEST_CLASSES);
        var javac = ToolProvider.findFirst("javac")
                .orElseThrow(() -> new IllegalStateException("No se encontró el compilador javac en el JDK"));

        List<String> ideArgs = new ArrayList<>();
        ideArgs.add("-encoding");
        ideArgs.add("UTF-8");
        ideArgs.add("-d");
        ideArgs.add(IDE_CLASSES.toString());
        try (Stream<Path> walk = Files.walk(WORKSPACE.resolve("src"))) {
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .map(Path::toString)
                    .forEach(ideArgs::add);
        }
        int ideRc = javac.run(System.out, System.err, ideArgs.toArray(String[]::new));
        if (ideRc != 0) {
            throw new IllegalStateException("Error compilando src/ para tests (código " + ideRc + ")");
        }

        Path webSrc = WORKSPACE.resolve("src/ide/web");
        if (Files.isDirectory(webSrc)) {
            Path webDst = IDE_CLASSES.resolve("ide/web");
            Files.createDirectories(webDst);
            try (Stream<Path> walk = Files.list(webSrc)) {
                for (Path p : walk.toList()) {
                    if (Files.isRegularFile(p)) {
                        Files.copy(p, webDst.resolve(p.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }

        int testRc = javac.run(System.out, System.err,
                "-encoding", "UTF-8",
                "-cp", IDE_CLASSES.toString(),
                "-d", TEST_CLASSES.toString(),
                FAKE_AGENT.toString(),
                FAKE_TASK.toString(),
                BENCH_ORACLE_RUNNER.toString(),
                WORKSPACE.resolve("tests").resolve("FakeMapa.java").toString(),
                WORKSPACE.resolve("tests").resolve("UnitChecks.java").toString(),
                WORKSPACE.resolve("tests").resolve("FakeGh.java").toString(),
                WORKSPACE.resolve("tests").resolve("FakeMvn.java").toString(),
                WORKSPACE.resolve("tests").resolve("PvTests.java").toString(),
                WORKSPACE.resolve("tests").resolve("Pr1PrepushTests.java").toString(),
                WORKSPACE.resolve("tests").resolve("Pr2ChecksTests.java").toString(),
                WORKSPACE.resolve("tests").resolve("Pr1bDeliveryTests.java").toString(),
                WORKSPACE.resolve("tests").resolve("Pr3SonarTests.java").toString(),
                WORKSPACE.resolve("tests").resolve("ServerHttpTests.java").toString(),
                WORKSPACE.resolve("tests").resolve("Pr4aRevisionTests.java").toString());
        if (testRc != 0) {
            throw new IllegalStateException("Error compilando tests auxiliares (código " + testRc + ")");
        }
    }

    private static String fakeTaskCmd(String... args) {
        StringBuilder sb = new StringBuilder();
        sb.append('"').append(JAVA_EXE.replace("\\", "/")).append("\" ");
        sb.append("-cp \"").append(TEST_CLASSES.toString().replace("\\", "/")).append("\" FakeTask");
        for (String arg : args) {
            sb.append(' ').append('"').append(arg.replace("\\", "/")).append('"');
        }
        return sb.toString();
    }

    private static void writeTasks(Path home, String repoId, String content) throws IOException {
        Path file = home.resolve("repos").resolve(repoId).resolve("tareas.properties");
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static long extractLogTimestamp(List<String> lines, String prefix) {
        for (String line : lines) {
            if (line.startsWith(prefix)) {
                return Long.parseLong(line.substring(prefix.length()).trim());
            }
        }
        throw new AssertionError("No se encontró '" + prefix + "' en log: " + lines);
    }

    private static String waitForFile(Path file, long timeoutMs) throws Exception {
        return waitForFile(file, null, timeoutMs);
    }

    private static String waitForFile(Path file, AsyncCli owner, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (Files.isRegularFile(file)) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                if (!content.isBlank()) {
                    return content;
                }
            }
            if (owner != null && !owner.isAlive()) {
                CliResult r = owner.await(2000);
                throw new AssertionError("El proceso terminó antes de crear " + file
                        + " (exit=" + r.exitCode() + ")\nOUT:\n" + r.stdout() + "\nERR:\n" + r.stderr());
            }
            Thread.sleep(30);
        }
        throw new AssertionError("Timeout esperando fichero: " + file);
    }

    private static boolean isPidAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static void waitUntilDead(long pid, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline && isPidAlive(pid)) {
            Thread.sleep(40);
        }
    }

    private static int findTwoConsecutiveFreePorts() throws IOException {
        for (int p = 24000; p < 45000; p += 2) {
            try (ServerSocket s1 = new ServerSocket(); ServerSocket s2 = new ServerSocket()) {
                s1.setReuseAddress(false);
                s2.setReuseAddress(false);
                s1.bind(new InetSocketAddress(p));
                s2.bind(new InetSocketAddress(p + 1));
                return p;
            } catch (IOException ignored) {
            }
        }
        throw new IOException("No se encontraron dos puertos consecutivos libres");
    }

    private static int findFreePortExcluding(int ex1, int ex2) throws IOException {
        for (int p = 25000; p < 46000; p++) {
            if (p == ex1 || p == ex2) {
                continue;
            }
            try (ServerSocket s = new ServerSocket()) {
                s.setReuseAddress(false);
                s.bind(new InetSocketAddress(p));
                return p;
            } catch (IOException ignored) {
            }
        }
        throw new IOException("No se encontró puerto libre");
    }

    private static final class AsyncCli {
        private final Process process;
        private final ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        private final ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        private final Thread outThread;
        private final Thread errThread;
        private final long startNs;

        AsyncCli(Process process, long startNs) {
            this.process = process;
            this.startNs = startNs;
            this.outThread = Thread.startVirtualThread(() -> copyQuietly(process.getInputStream(), outBuf));
            this.errThread = Thread.startVirtualThread(() -> copyQuietly(process.getErrorStream(), errBuf));
        }

        CliResult await(long timeoutMs) throws Exception {
            boolean done = process.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (!done) {
                kill();
                throw new AssertionError("AsyncCli timeout tras " + timeoutMs + " ms.\nOUT:\n"
                        + outBuf.toString(StandardCharsets.UTF_8) + "\nERR:\n" + errBuf.toString(StandardCharsets.UTF_8));
            }
            outThread.join(2000);
            errThread.join(2000);
            long dur = (System.nanoTime() - startNs) / 1_000_000L;
            return new CliResult(process.exitValue(),
                    outBuf.toString(StandardCharsets.UTF_8),
                    errBuf.toString(StandardCharsets.UTF_8),
                    dur);
        }

        boolean isAlive() {
            return process.isAlive();
        }

        long pid() {
            return process.pid();
        }

        void kill() {
            process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
    }

    private static AsyncCli startCliAsync(Path home, String stdinText, Map<String, String> extraEnv, String... cliArgs)
            throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cliCommand(cliArgs));
        pb.directory(WORKSPACE.toFile());
        pb.environment().put("IDEFALSO_HOME", home.toAbsolutePath().normalize().toString());
        pb.environment().putAll(extraEnv);
        long start = System.nanoTime();
        Process proc = pb.start();
        Thread.startVirtualThread(() -> {
            try (OutputStream os = proc.getOutputStream()) {
                if (stdinText != null && !stdinText.isEmpty()) {
                    os.write(stdinText.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            } catch (IOException ignored) {
            }
        });
        return new AsyncCli(proc, start);
    }

    private static CliResult runCli(Path home, String stdinText, Map<String, String> extraEnv, String... cliArgs)
            throws Exception {
        return runCliInDir(WORKSPACE, home, stdinText, extraEnv, cliArgs);
    }

    private static CliResult runCliInDir(
            Path workingDir, Path home, String stdinText, Map<String, String> extraEnv, String... cliArgs)
            throws Exception {
        return runProcessInDir(workingDir, home, stdinText, extraEnv, cliCommand(cliArgs).toArray(String[]::new));
    }

    /** El lanzador de verdad: la JVM con la memoria de ide.sh. */
    private static List<String> cliCommand(String... cliArgs) {
        List<String> cmd = new ArrayList<>();
        cmd.add(JAVA_EXE);
        cmd.add("-XX:+UseSerialGC");
        cmd.add("-Xmx96m");
        cmd.add("-cp");
        cmd.add(IDE_CLASSES.toString());
        cmd.add("ide.Ide");
        cmd.addAll(List.of(cliArgs));
        return cmd;
    }

    private static CliResult runProcess(Path home, String stdinText, Map<String, String> extraEnv, String... cmd)
            throws Exception {
        return runProcessInDir(WORKSPACE, home, stdinText, extraEnv, cmd);
    }

    private static CliResult runProcessInDir(
            Path workingDir, Path home, String stdinText, Map<String, String> extraEnv, String... cmd)
            throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workingDir.toFile());
        pb.environment().put("IDEFALSO_HOME", home.toAbsolutePath().normalize().toString());
        pb.environment().putAll(extraEnv);

        long start = System.nanoTime();
        Process proc = pb.start();

        Thread stdinThread = Thread.startVirtualThread(() -> {
            try (OutputStream os = proc.getOutputStream()) {
                if (stdinText != null && !stdinText.isEmpty()) {
                    os.write(stdinText.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            } catch (IOException ignored) {
            }
        });

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        Thread outThread = Thread.startVirtualThread(() -> copyQuietly(proc.getInputStream(), outBuf));
        Thread errThread = Thread.startVirtualThread(() -> copyQuietly(proc.getErrorStream(), errBuf));

        int code = proc.waitFor();
        stdinThread.join(2000);
        outThread.join(2000);
        errThread.join(2000);
        long durationMs = (System.nanoTime() - start) / 1_000_000L;

        return new CliResult(
                code,
                outBuf.toString(StandardCharsets.UTF_8),
                errBuf.toString(StandardCharsets.UTF_8),
                durationMs
        );
    }

    private static void copyQuietly(InputStream in, ByteArrayOutputStream out) {
        try {
            in.transferTo(out);
        } catch (IOException ignored) {
        }
    }

    private static Properties loadProps(Path file) throws IOException {
        Properties p = new Properties();
        try (var r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    private static void saveProps(Path file, Properties p) throws IOException {
        try (var w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            p.store(w, null);
        }
    }

    private static List<Path> listDirs(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isDirectory).sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
        }
    }

    private static List<Path> listFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile).sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
        }
    }

    private static void assertSixSectionsInOrder(String handoff) {
        int prev = -1;
        for (String section : REQUIRED_SECTIONS) {
            int idx = handoff.indexOf(section);
            assertTrue(idx > prev, "Falta o está desordenada la sección: " + section);
            prev = idx;
        }
    }

    private static String extractBetween(String text, String start, String end) {
        int s = text.indexOf(start);
        assertTrue(s >= 0, "No se encontró marca inicio " + start + " en:\n" + text);
        int e = text.indexOf(end, s + start.length());
        assertTrue(e >= 0, "No se encontró marca fin " + end + " en:\n" + text);
        return text.substring(s + start.length(), e);
    }

    private static String extractLineValue(String text, String prefix) {
        for (String line : text.split("\\R")) {
            if (line.startsWith(prefix)) {
                return line.substring(prefix.length());
            }
        }
        throw new AssertionError("No se encontró línea con prefijo '" + prefix + "' en:\n" + text);
    }

    private static void test91_fase1UnitDebtSkillsProfileAndMetrics(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "fase1_debt_and_gains", testDir.toString());
        assertExitZero(res, "UnitChecks fase1_debt_and_gains");
    }

    private static void test92_fase1CliAskWithSkillAndPreamble(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "echo"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        // 1. --skill java-arreglar-v2 inyecta la skill en el prompt
        CliResult withSkill = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Corregir calculo", "--skill", "java-arreglar-v2", "--no-update");
        assertExitZero(withSkill, "ask con --skill");
        assertContains(withSkill.stdout(), "## Skill activa", "prompt debe incluir bloque Skill activa");
        assertContains(withSkill.stdout(), "Los tests de la tarea son la especificación",
                "prompt debe incluir texto de java-arreglar-v2");

        // 2. --preambulo <fichero> inyecta fichero arbitrario
        Path customPreamble = testDir.resolve("mi-preambulo.md");
        Files.writeString(customPreamble, "# Preambulo Test\nRegla unica XYZ.\n", StandardCharsets.UTF_8);
        CliResult withPreamble = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Revisar metodo", "--preambulo", customPreamble.toString(), "--no-update");
        assertExitZero(withPreamble, "ask con --preambulo");
        assertContains(withPreamble.stdout(), "Regla unica XYZ.", "prompt debe incluir preambulo");

        // 3. --skill none anula agent.skill por defecto en config.properties
        assertExitZero(runCli(home, "", Map.of(), "chat", "new", "demo"), "chat new antes de --skill none");
        Path cfg = home.resolve("config.properties");
        Properties p = loadProps(cfg);
        p.setProperty("agent.skill", "java-arreglar-v2");
        saveProps(cfg, p);
        CliResult withNone = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Consulta simple", "--skill", "none", "--no-update");
        assertExitZero(withNone, "ask con --skill none");
        assertNotContains(withNone.stdout(), "## Skill activa", "--skill none debe desactivar skill por defecto");

        // 4. Combinar --skill y --preambulo falla con mensaje claro
        CliResult conflict = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "demo", "Algo", "--skill", "java-arreglar-v2", "--preambulo", customPreamble.toString(), "--no-update");
        assertTrue(conflict.exitCode() != 0, "combinar --skill y --preambulo debe fallar");
        assertContains(conflict.stderr(), "No se puede combinar --skill y --preambulo", "mensaje de conflicto");
    }

    private static void test93_fase1HttpSecurityC8SkillsModelAndWebSplit(Path testDir) throws Exception {
        CliResult res = runServerHttpTest(testDir, "fase1_http");
        assertExitZero(res, "ServerHttpTests fase1_http");
    }

    private static void test94_fase2UnitGitMapaAndDocs(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "fase2_git_and_mapa", testDir.toString());
        assertExitZero(res, "UnitChecks fase2_git_and_mapa");
    }

    private static void test95_fase2HttpGitMapaDeleteAndDocs(Path testDir) throws Exception {
        CliResult res = runServerHttpTest(testDir, "fase2_http");
        assertExitZero(res, "ServerHttpTests fase2_http");
    }

    private static void test96_entrega51SecretRedactorP1toP6(Path testDir) throws Exception {
        CliResult res = runUnitCheck(testDir, "secret_redactor_51");
        assertExitZero(res, "UnitChecks secret_redactor_51");
    }

    private static void test97_entrega51FotoHttpT1T3T4T5T9T10(Path testDir) throws Exception {
        CliResult res = runServerHttpTest(testDir, "foto_51_http");
        assertExitZero(res, "ServerHttpTests foto_51_http");
    }

    private static void test98_entrega51FotoCliT2T5T6T7T8T11T12(Path testDir) throws Exception {
        // T2: CLI ide ask --write e ide descartar --todo
        {
            Path home = testDir.resolve("t2-home");
            Path repo = createContrato51Repo(testDir.resolve("t2-repo"));
            String before = snapshotEstado51(repo);
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "foto_51_mutate"));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T2 repo add");

            CliResult ask = runCli(home, "", Map.of("FAKE_AGENT_MODE", "foto_51_mutate"),
                    "ask", "demo", "Mutar", "--write", "--no-update");
            assertExitZero(ask, "T2 ask --write");
            assertContains(ask.stderr(), "Foto ", "T2 debe avisar por stderr con id de foto");
            assertContains(ask.stderr(), "ficheros guardados", "T2 stderr ficheros guardados");

            CliResult disc = runCli(home, "", Map.of(), "descartar", "--repo", "demo", "--todo");
            assertExitZero(disc, "T2 ide descartar --todo");
            assertEquals(before, snapshotEstado51(repo), "T2 repo debe quedar identico");
        }

        // T5 CLI: sin foto -> ide descartar --todo sale con codigo != 0 y no toca nada
        {
            Path home = testDir.resolve("t5-home");
            Path repo = createContrato51Repo(testDir.resolve("t5-repo"));
            String before = snapshotEstado51(repo);
            setupFakeAgentHome(home, Map.of());
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T5 repo add");

            CliResult disc = runCli(home, "", Map.of(), "descartar", "--repo", "demo", "--todo");
            assertTrue(disc.exitCode() != 0, "T5 CLI sin foto debe salir con codigo != 0");
            assertEquals(before, snapshotEstado51(repo), "T5 CLI ningun SHA cambia");
        }

        // T6: indice con conflictos sin resolver y --write -> agente no llega a ejecutarse
        {
            Path home = testDir.resolve("t6-home");
            Path repo = createGitRepo(testDir.resolve("t6-repo"));
            Files.writeString(repo.resolve("conf.txt"), "base\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", "conf.txt");
            gitExec(repo, "commit", "-m", "base");
            gitExec(repo, "checkout", "-b", "rama-b");
            Files.writeString(repo.resolve("conf.txt"), "lado b\n", StandardCharsets.UTF_8);
            gitExec(repo, "commit", "-am", "lado b");
            gitExec(repo, "checkout", "-");
            Files.writeString(repo.resolve("conf.txt"), "lado a\n", StandardCharsets.UTF_8);
            gitExec(repo, "commit", "-am", "lado a");
            // merge con conflicto esperado (exit != 0)
            ProcessBuilder pb = new ProcessBuilder("git", "merge", "rama-b").directory(repo.toFile());
            pb.start().waitFor();

            Path marker = testDir.resolve("t6-agent-ran.marker");
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "echo", "FAKE_AGENT_MARKER_FILE", marker.toString()));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T6 repo add");

            CliResult ask = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo", "FAKE_AGENT_MARKER_FILE", marker.toString()),
                    "ask", "demo", "Algo", "--write", "--no-update");
            assertTrue(ask.exitCode() != 0, "T6 conflicto debe impedir --write");
            assertTrue(!Files.exists(marker), "T6 el agente no debe llegar a ejecutarse");
            assertContains((ask.stdout() + "\n" + ask.stderr()).toLowerCase(), "conflicto", "T6 mensaje claro");
        }

        // T7: sacar la foto sin agente -> identico y git stash list igual
        {
            Path home = testDir.resolve("t7-home");
            Path repo = createContrato51Repo(testDir.resolve("t7-repo"));
            String before = snapshotEstado51(repo);
            String stashBefore = gitOutput(repo, "stash", "list");
            setupFakeAgentHome(home, Map.of());
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T7 repo add");

            CliResult ask = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                    "ask", "demo", "Solo leer", "--write", "--no-update");
            assertExitZero(ask, "T7 ask --write");
            assertEquals(before, snapshotEstado51(repo), "T7 repo debe seguir identico");
            assertEquals(stashBefore, gitOutput(repo, "stash", "list"), "T7 git stash list no debe cambiar");
        }

        // T8: seis ejecuciones --write seguidas -> quedan 5 fotos
        {
            Path home = testDir.resolve("t8-home");
            Path repo = createGitRepo(testDir.resolve("t8-repo"));
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "no_changes"));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T8 repo add");
            for (int i = 0; i < 6; i++) {
                CliResult ask = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                        "ask", "demo", "Paso " + i, "--write", "--no-update");
                assertExitZero(ask, "T8 ask #" + i);
            }
            Path fotosDir = home.resolve("repos/demo/fotos");
            List<Path> fotos = listDirs(fotosDir);
            assertEquals(5, fotos.size(), "T8 deben quedar exactamente 5 fotos");
        }

        // T11: core.autocrlf=true y fichero cambiado con finales mezclados a\r\nb\nc\r\n -> mismos bytes
        {
            Path home = testDir.resolve("t11-home");
            Path repo = createGitRepo(testDir.resolve("t11-repo"));
            gitExec(repo, "config", "core.autocrlf", "true");
            byte[] mixed = "a\r\nb\nc\r\n".getBytes(StandardCharsets.UTF_8);
            Files.write(repo.resolve("mix.txt"), mixed);
            gitExec(repo, "add", "mix.txt");
            gitExec(repo, "commit", "-m", "add mix");
            byte[] userMixed = "a1\r\nb2\nc3\r\n".getBytes(StandardCharsets.UTF_8);
            Files.write(repo.resolve("mix.txt"), userMixed);

            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "foto_51_mutate"));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T11 repo add");
            CliResult ask = runCli(home, "", Map.of("FAKE_AGENT_MODE", "foto_51_mutate"),
                    "ask", "demo", "Editar", "--write", "--no-update");
            assertExitZero(ask, "T11 ask --write");
            Files.writeString(repo.resolve("mix.txt"), "sobrescrito\n", StandardCharsets.UTF_8);
            CliResult disc = runCli(home, "", Map.of(), "descartar", "--repo", "demo", "--todo");
            assertExitZero(disc, "T11 descartar --todo");
            assertTrue(java.util.Arrays.equals(userMixed, Files.readAllBytes(repo.resolve("mix.txt"))),
                    "T11 bytes exactos con mixed EOL");
        }

        // T12: superar foto.maxBytes -> agente no se ejecuta y mensaje nombra los ficheros
        {
            Path home = testDir.resolve("t12-home");
            Path repo = createGitRepo(testDir.resolve("t12-repo"));
            Files.write(repo.resolve("grande-1.bin"), new byte[4096]);
            Files.write(repo.resolve("grande-2.bin"), new byte[2048]);
            Path marker = testDir.resolve("t12-agent-ran.marker");
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "echo", "FAKE_AGENT_MARKER_FILE", marker.toString()));
            Properties cfg = loadProps(home.resolve("config.properties"));
            cfg.setProperty("foto.maxBytes", "1024");
            saveProps(home.resolve("config.properties"), cfg);
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T12 repo add");

            CliResult ask = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo", "FAKE_AGENT_MARKER_FILE", marker.toString()),
                    "ask", "demo", "Editar", "--write", "--no-update");
            assertTrue(ask.exitCode() != 0, "T12 exceso de cupo debe impedir --write");
            assertTrue(!Files.exists(marker), "T12 agente no debe ejecutarse");
            assertContains(ask.stderr(), "grande-1.bin", "T12 mensaje debe nombrar fichero mas grande");
        }
    }

    private static void test99_entrega51WriteDefaultSkillT13(Path testDir) throws Exception {
        Path home = testDir.resolve("t13-home");
        Path mavenRepo = createGitRepo(testDir.resolve("t13-mvn"));
        Files.writeString(mavenRepo.resolve("pom.xml"),
                "<project><modelVersion>4.0.0</modelVersion><groupId>x</groupId><artifactId>y</artifactId><version>1</version></project>\n",
                StandardCharsets.UTF_8);
        gitExec(mavenRepo, "add", "pom.xml");
        gitExec(mavenRepo, "commit", "-m", "pom");

        Path plainRepo = createGitRepo(testDir.resolve("t13-plain"));
        setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "echo"));
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "mvn", mavenRepo.toString()), "T13 repo add mvn");
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "plain", plainRepo.toString()), "T13 repo add plain");

        CliResult mvnWrite = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "mvn", "Arregla bug", "--write", "--no-update");
        assertExitZero(mvnWrite, "T13 mvn --write");
        assertContains(mvnWrite.stdout(), "Los tests de la tarea son la especificación",
                "T13 --write en Maven sin skill debe inyectar java-arreglar-v2");

        assertExitZero(runCli(home, "", Map.of(), "chat", "new", "mvn"), "T13 chat new mvn");
        CliResult mvnNone = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "mvn", "Arregla bug", "--write", "--skill", "none", "--no-update");
        assertExitZero(mvnNone, "T13 mvn --write --skill none");
        assertNotContains(mvnNone.stdout(), "## Skill activa",
                "T13 --skill none debe quitar skill por defecto");

        CliResult plainWrite = runCli(home, "", Map.of("FAKE_AGENT_MODE", "echo"),
                "ask", "plain", "Arregla algo", "--write", "--no-update");
        assertExitZero(plainWrite, "T13 plain --write");
        assertNotContains(plainWrite.stdout(), "## Skill activa",
                "T13 repo no Maven no debe inyectar java-arreglar-v2");
    }

    private static void test100_entrega51FotoCliT14T15T16(Path testDir) throws Exception {
        // T14 CLI: descartar fuera del repo, ignorado, inexistente o limpio -> exit != 0 y ningun SHA cambia
        {
            Path home = testDir.resolve("t14-home");
            Path repo = createContrato51Repo(testDir.resolve("t14-repo"));
            Files.writeString(repo.resolve(".gitignore"), "build/\n.env\n", StandardCharsets.UTF_8);
            Files.writeString(repo.resolve("limpio.txt"), "limpio base\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", ".gitignore", "limpio.txt");
            gitExec(repo, "commit", "-m", "t14 setup");
            Files.writeString(repo.resolve(".env"), "SECRET=123\n", StandardCharsets.UTF_8);
            Path fueraRel = repo.getParent().resolve("fuera.txt");
            Files.writeString(fueraRel, "fuera rel\n", StandardCharsets.UTF_8);
            Path fueraAbs = testDir.resolve("abs/fuera-abs.txt").toAbsolutePath();
            Files.createDirectories(fueraAbs.getParent());
            Files.writeString(fueraAbs, "fuera abs\n", StandardCharsets.UTF_8);

            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "foto_51_mutate"));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T14 repo add");
            assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "foto_51_mutate"),
                    "ask", "demo", "Mutar", "--write", "--no-update"), "T14 ask --write");

            String afterMutate = snapshotEstado51(repo);
            String envBefore = Files.readString(repo.resolve(".env"), StandardCharsets.UTF_8);
            byte[] buildBefore = Files.readAllBytes(repo.resolve("build/x.class"));
            String fueraRelBefore = Files.readString(fueraRel, StandardCharsets.UTF_8);
            String fueraAbsBefore = Files.readString(fueraAbs, StandardCharsets.UTF_8);

            for (String bp : List.of("../fuera.txt", fueraAbs.toString(), ".env", "build/x.class", "no-existe.txt", "limpio.txt")) {
                CliResult disc = runCli(home, "", Map.of(), "descartar", "--repo", "demo", bp);
                assertTrue(disc.exitCode() != 0, "T14 CLI discard '" + bp + "' debe salir != 0, out=" + disc.stdout() + " err=" + disc.stderr());
                assertEquals(afterMutate, snapshotEstado51(repo), "T14 CLI repo intacto tras '" + bp + "'");
                assertEquals(envBefore, Files.readString(repo.resolve(".env"), StandardCharsets.UTF_8), "T14 .env intacto");
                assertTrue(java.util.Arrays.equals(buildBefore, Files.readAllBytes(repo.resolve("build/x.class"))), "T14 build/x.class intacto");
                assertEquals(fueraRelBefore, Files.readString(fueraRel, StandardCharsets.UTF_8), "T14 fuera.txt intacto");
                assertEquals(fueraAbsBefore, Files.readString(fueraAbs, StandardCharsets.UTF_8), "T14 fuera-abs.txt intacto");
            }
        }

        // T15 CLI: foto_51_mutate_and_add + descartar --todo -> identico (sin AM); fallo git -> exit != 0 y no dice Descarte completado
        {
            Path home = testDir.resolve("t15-home");
            Path repo = createContrato51Repo(testDir.resolve("t15-repo"));
            String before = snapshotEstado51(repo);
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "foto_51_mutate_and_add"));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T15 repo add");
            assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "foto_51_mutate_and_add"),
                    "ask", "demo", "Mutar y stagear", "--write", "--no-update"), "T15 ask --write");

            CliResult disc = runCli(home, "", Map.of(), "descartar", "--repo", "demo", "--todo");
            assertExitZero(disc, "T15 CLI descartar --todo");
            assertEquals(before, snapshotEstado51(repo), "T15 CLI repo identico tras add -A y discard");
            String st = gitOutput(repo, "status", "--porcelain=v1", "-z");
            assertTrue(!st.contains("AM "), "T15 CLI no debe quedar AM en git status: " + st);

            assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "foto_51_mutate_and_add"),
                    "ask", "demo", "Mutar para lock", "--write", "--no-update"), "T15 ask --write 2");
            Path indexLock = repo.resolve(".git/index.lock");
            Files.writeString(indexLock, "lock\n", StandardCharsets.UTF_8);
            try {
                CliResult failDisc = runCli(home, "", Map.of(), "descartar", "--repo", "demo", "--todo");
                assertTrue(failDisc.exitCode() != 0, "T15 CLI fallo git debe salir != 0");
                assertNotContains(failDisc.stdout() + "\n" + failDisc.stderr(), "Descarte completado",
                        "T15 CLI no debe decir Descarte completado");
            } finally {
                Files.deleteIfExists(indexLock);
            }
        }

        // T16 CLI: dos --write seguidos sin decidir -> segundo avisa por stderr con <id> de la primera
        {
            Path home = testDir.resolve("t16-home");
            Path repo = createContrato51Repo(testDir.resolve("t16-repo"));
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "no_changes"));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "T16 repo add");

            CliResult ask1 = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                    "ask", "demo", "Primero", "--write", "--no-update");
            assertExitZero(ask1, "T16 ask 1");
            Matcher m = Pattern.compile("Foto\\s+([^:\\s]+):").matcher(ask1.stderr());
            assertTrue(m.find(), "T16 ask 1 debe mostrar id de foto en stderr: " + ask1.stderr());
            String id1 = m.group(1);

            CliResult ask2 = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                    "ask", "demo", "Segundo", "--write", "--no-update");
            assertExitZero(ask2, "T16 ask 2");
            assertContains(ask2.stderr(),
                    "Había cambios sin decidir de la foto " + id1 + ". Descartar ya solo deshace esta ejecución",
                    "T16 ask 2 stderr debe avisar con id1");
        }
    }

    private static void test102_entrega52VeredictoHttp(Path testDir) throws Exception {
        CliResult res = runServerHttpTest(testDir, "veredicto_52_http");
        assertExitZero(res, "ServerHttpTests veredicto_52_http");
    }

    private static void test104_entrega52FalloBuildFatalYPersistenciaVeredicto(Path testDir) throws Exception {
        CliResult unitRes = runUnitCheck(testDir, "correcciones_52", WORKSPACE.toString());
        assertExitZero(unitRes, "UnitChecks correcciones_52");
        CliResult httpRes = runServerHttpTest(testDir, "veredicto_persistencia_52");
        assertExitZero(httpRes, "ServerHttpTests veredicto_persistencia_52");
    }

    private static void test105_ventanaV2FailurePathResolutionTwoSameNameClasses(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "ventana_v2_failure_paths");
        assertExitZero(httpRes, "ServerHttpTests ventana_v2_failure_paths");
    }

    private static void test106_ventanaW1W3W5UnitChecks(Path testDir) throws Exception {
        CliResult unitRes = runUnitCheck(testDir, "ventana_w", WORKSPACE.toString());
        assertExitZero(unitRes, "UnitChecks ventana_w");
    }

    private static void test107_ventanaW1W3W5HttpVeredicto(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "ventana_w1_w3_w5_http");
        assertExitZero(httpRes, "ServerHttpTests ventana_w1_w3_w5_http");
    }

    private static void test108_ventanaW2ExternalMavenWaitHttp(Path testDir) throws Exception {
        skipIfExternalMaven();
        CliResult httpRes = runServerHttpTest(testDir, "ventana_w2_external_maven_wait");
        assertExitZero(httpRes, "ServerHttpTests ventana_w2_external_maven_wait");
    }

    private static void test160_pvRapidas(Path testDir) throws Exception {
        runPvTests("rapidas", testDir);
    }

    private static void test161_pvEjecuciones(Path testDir) throws Exception {
        runPvTests("ejecuciones", testDir);
    }

    private static void runPvTests(String caso, Path testDir) throws Exception {
        String pwshExe = findPwshExecutable();
        if (pwshExe == null) {
            System.out.println("  (aviso: pwsh no disponible; PvTests " + caso + " omitido)");
            return;
        }
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            System.out.println("  (aviso: los falsos de PvTests son scripts sh; PvTests " + caso + " se corre en Linux)");
            return;
        }
        CliResult res = runProcessInDir(
                testDir,
                testDir.resolve("unused-home"),
                "",
                Map.of(),
                JAVA_EXE,
                "-cp",
                TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "PvTests",
                caso,
                testDir.toString(),
                JAVA_EXE,
                WORKSPACE.toString(),
                TEST_CLASSES.toString(),
                pwshExe);
        assertExitZero(res, "PvTests " + caso);
    }

    private static void test109_pr1PrepushChecksAndCli(Path testDir) throws Exception {
        CliResult res = runProcessInDir(
                testDir,
                testDir.resolve("unused-home"),
                "",
                Map.of(),
                JAVA_EXE,
                "-cp",
                TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "Pr1PrepushTests",
                testDir.toString(),
                IDE_CLASSES.toString());
        assertExitZero(res, "Pr1PrepushTests");
    }

    private static void test110_pr1PrepushHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "pr1_prepush_http");
        assertExitZero(httpRes, "ServerHttpTests pr1_prepush_http");
    }

    private static void test111_pr1N1Renames(Path testDir) throws Exception {
        runPr1Case(testDir, "n1");
    }

    private static void test112_pr1N2RemoteBase(Path testDir) throws Exception {
        runPr1Case(testDir, "n2");
    }

    private static void test113_pr1N3StaleSurefire(Path testDir) throws Exception {
        runPr1Case(testDir, "n3");
    }

    private static void test114_pr1N4Comments(Path testDir) throws Exception {
        runPr1Case(testDir, "n4");
    }

    private static void test115_pr2ChecksAndCli(Path testDir) throws Exception {
        CliResult res = runProcessInDir(
                testDir,
                testDir.resolve("unused-home"),
                "",
                Map.of(),
                JAVA_EXE,
                "-cp",
                TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "Pr2ChecksTests",
                testDir.toString(),
                IDE_CLASSES.toString());
        assertExitZero(res, "Pr2ChecksTests");
    }

    private static void test116_pr2ChecksHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "pr2_checks_http");
        assertExitZero(httpRes, "ServerHttpTests pr2_checks_http");
    }

    private static void test117_pr1bDeliveryCliAndRules(Path testDir) throws Exception {
        CliResult res = runProcessInDir(
                testDir,
                testDir.resolve("unused-home"),
                "",
                Map.of(),
                JAVA_EXE,
                "-cp",
                TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "Pr1bDeliveryTests",
                testDir.toString(),
                IDE_CLASSES.toString());
        assertExitZero(res, "Pr1bDeliveryTests");
    }

    private static void test118_pr1bDeliveryHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "pr1b_envio_http");
        assertExitZero(httpRes, "ServerHttpTests pr1b_envio_http");
    }

    private static void test119_pr3SonarCliAndProperties(Path testDir) throws Exception {
        CliResult res = runProcessInDir(
                testDir,
                testDir.resolve("unused-home"),
                "",
                Map.of(),
                JAVA_EXE,
                "-cp",
                TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "Pr3SonarTests",
                testDir.toString(),
                IDE_CLASSES.toString());
        assertExitZero(res, "Pr3SonarTests");
    }

    private static void test162_pr4aRevisionCli(Path testDir) throws Exception {
        runPr4aRevision(testDir, "cli");
    }

    private static void test163_pr4aRevisionHttp(Path testDir) throws Exception {
        runPr4aRevision(testDir, "http");
    }

    private static void runPr4aRevision(Path testDir, String mode) throws Exception {
        CliResult res = runProcessInDir(
                testDir,
                testDir.resolve("unused-home"),
                "",
                Map.of(),
                JAVA_EXE,
                "-cp",
                TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "Pr4aRevisionTests",
                mode,
                testDir.toString(),
                IDE_CLASSES.toString(),
                WORKSPACE.toString());
        assertExitZero(res, "Pr4aRevisionTests " + mode);
    }

    private static void test120_pr3SonarHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "pr3_sonar_http");
        assertExitZero(httpRes, "ServerHttpTests pr3_sonar_http");
    }

    private static final String A1C_RED_XML = "<testsuite name=\"BarTest\" tests=\"1\" failures=\"1\" errors=\"0\" skipped=\"0\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"><failure message=\"expected 3 but was 2\">"
            + "java.lang.AssertionError: expected 3 but was 2\\n\\tat BarTest.suma(BarTest.java:42)</failure></testcase></testsuite>";
    private static final String A1C_GREEN_XML = "<testsuite name=\"BarTest\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"0\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"/></testsuite>";
    private static final String A1C_FIX_SPEC = "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n";

    private record A1cEnv(Path home, Path repo, Path taskSpec, Path taskCounter, Path agentCounter, Path agentSpec) {}

    /** taskLines: lineas del fichero de la tarea falsa (exit, xml, call.N.*); se le anade el contador de pasadas. */
    private static A1cEnv a1cEnv(Path dir, String taskLines, String agentSpecLines, boolean withTestTask) throws Exception {
        Path home = dir.resolve("home");
        Path repo = createGitRepo(dir.resolve("repo"));
        Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/java"));
        Files.createDirectories(repo.resolve("src/test/java"));
        Files.writeString(repo.resolve("src/main/java/Bar.java"), "class Bar {}\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("src/test/java/BarTest.java"), "class BarTest {}\n", StandardCharsets.UTF_8);
        gitExec(repo, "add", ".");
        gitExec(repo, "commit", "-q", "-m", "base");
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "a1c repo add");
        Path taskCounter = dir.resolve("task.counter");
        Path taskSpec = dir.resolve("task.properties");
        Files.writeString(taskSpec, "counterFile=" + taskCounter.toString().replace("\\", "/") + "\n" + taskLines,
                StandardCharsets.UTF_8);
        // repo add escribe tareas Maven reales: se sustituyen por la tarea falsa (con o sin 'test')
        writeTasks(home, "demo", (withTestTask
                ? "test.cmd=" + fakeTaskCmd("surefire", "--spec", taskSpec.toString(), "{0}") + "\ntest.kind=build\n"
                : "build.cmd=" + fakeTaskCmd("surefire", "--spec", taskSpec.toString()) + "\nbuild.kind=build\n"));
        Path agentSpec = dir.resolve("agent.spec");
        Files.writeString(agentSpec, agentSpecLines, StandardCharsets.UTF_8);
        return new A1cEnv(home, repo, taskSpec, taskCounter, dir.resolve("agent.counter"), agentSpec);
    }

    private static CliResult a1cAsk(A1cEnv e, String mode, String... args) throws Exception {
        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", mode,
                "FAKE_AGENT_MUTATE_SPEC", e.agentSpec().toString(),
                "FAKE_AGENT_COUNTER_FILE", e.agentCounter().toString());
        return runCli(e.home(), "", env, args);
    }

    private static int a1cCount(Path counter) throws IOException {
        return Files.isRegularFile(counter) ? Integer.parseInt(Files.readString(counter, StandardCharsets.UTF_8).trim()) : 0;
    }

    private static String a1cOrden(A1cEnv e, String test) {
        return JAVA_EXE.replace("\\", "/") + " -cp " + TEST_CLASSES.toString().replace("\\", "/")
                + " FakeTask surefire --spec " + e.taskSpec().toString().replace("\\", "/") + " " + test;
    }

    /** El sufijo medido en la A1a, con la orden puesta: es el texto con el que debe acabar el prompt. */
    private static String a1cSuffix(String orden) throws IOException {
        String template = Files.readString(WORKSPACE.resolve("docs/revision/a1a/sufijo-visto.txt"), StandardCharsets.UTF_8).strip();
        assertEquals("El test que decide es este: {{oraculo.cmd}}. Tiene que pasar. No lo cambies.", template,
                "la plantilla de la A1a no ha cambiado");
        return template.replace("{{oraculo.cmd}}", orden);
    }

    private static String a1cLastPrompt(A1cEnv e) throws IOException {
        // los runs de la tarea 'test' no llevan prompt.md: solo cuentan los del agente
        List<Path> runs = listDirs(e.home().resolve("repos/demo/runs")).stream()
                .filter(d -> Files.isRegularFile(d.resolve("prompt.md"))).toList();
        assertTrue(!runs.isEmpty(), "debe haber al menos un run del agente");
        return Files.readString(runs.get(runs.size() - 1).resolve("prompt.md"), StandardCharsets.UTF_8);
    }

    private static void a1cAssertEndsWithSuffix(String prompt, String orden, String label) throws IOException {
        assertTrue(prompt.stripTrailing().endsWith(a1cSuffix(orden)), label + ": el prompt debe acabar con el sufijo exacto de la A1a. Fin del prompt:\n"
                + prompt.substring(Math.max(0, prompt.length() - 300)));
    }

    private static void test121_a1cDecidingTestCli(Path testDir) throws Exception {
        // Caso 1: test en rojo y el agente lo arregla -> PASA, codigo 0, intento 1, texto sin "hecho"
        {
            A1cEnv e = a1cEnv(testDir.resolve("c1"), ""
                    + "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                    + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n", A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma");
            assertExitZero(r, "a1c caso 1");
            assertContains(r.stdout(), "PASA", "caso 1 dice PASA");
            assertContains(r.stdout(), "pasa el test que decide", "caso 1 usa las palabras del contrato");
            assertContains(r.stdout(), "intento 1", "caso 1 cuenta el intento 1");
            assertNotContains(r.stdout().toLowerCase(), "hecho", "caso 1 nunca dice hecho");
            assertEquals(1, a1cCount(e.agentCounter()), "caso 1: el agente se lanza una vez");
            assertEquals(2, a1cCount(e.taskCounter()), "caso 1: el test se pasa dos veces (antes y despues)");
            String prompt = a1cLastPrompt(e);
            assertContains(prompt, "Arregla la suma", "caso 1: el prompt lleva la tarea");
            a1cAssertEndsWithSuffix(prompt, a1cOrden(e, "BarTest#suma"), "caso 1");
            assertContains(Files.readString(e.repo().resolve("src/main/java/Bar.java"), StandardCharsets.UTF_8), "int a = 1", "caso 1: el agente cambio Bar.java");

            // reintentar tras un PASA no tiene sentido -> uso (2)
            CliResult again = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar");
            assertEquals(2, again.exitCode(), "reintentar tras PASA es un error de uso");
            assertContains(again.stderr(), "NO_PASA", "el error explica que solo se reintenta tras NO_PASA");
            assertEquals(1, a1cCount(e.agentCounter()), "reintentar mal usado no lanza el agente");
        }

        // Caso 2 + 5: el agente no lo arregla -> NO_PASA (1) con fichero:linea; --reintentar -> intento 2 con el fallo; tercero avisa
        {
            A1cEnv e = a1cEnv(testDir.resolve("c2"), "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n", A1C_FIX_SPEC, true);
            CliResult r1 = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest#suma", "--json");
            assertEquals(1, r1.exitCode(), "caso 2: NO_PASA sale con 1");
            assertContains(r1.stdout(), "\"resultado\":\"NO_PASA\"", "caso 2 resultado");
            assertContains(r1.stdout(), "\"test\":\"BarTest#suma\"", "caso 2 test");
            assertContains(r1.stdout(), "\"intento\":1", "caso 2 intento");
            assertContains(r1.stdout(), "\"fichero\":\"src/test/java/BarTest.java\",\"linea\":42", "caso 2 fichero:linea del fallo");
            assertContains(r1.stdout(), "BarTest.suma", "caso 2 mensaje con el test");
            assertContains(r1.stdout(), "\"coste\":", "caso 2 lleva el coste");
            assertContains(r1.stdout(), "\"orden\":\"" + a1cOrden(e, "BarTest#suma") + "\"", "caso 2 lleva la orden");
            assertEquals(1, a1cCount(e.agentCounter()), "caso 2: un lanzamiento");
            assertEquals(2, a1cCount(e.taskCounter()), "caso 2: el test se pasa antes y despues");
            assertNotContains(a1cLastPrompt(e), "Fallo del intento anterior", "el primer intento no lleva fallo previo");
            String treeAfter1 = gitOutput(e.repo(), "status", "--short");
            assertContains(treeAfter1, "src/main/java/Bar.java", "los cambios del intento 1 quedan en el arbol");

            CliResult r2 = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update", "--json");
            assertEquals(1, r2.exitCode(), "caso 5: el intento 2 sigue en NO_PASA");
            assertContains(r2.stdout(), "\"intento\":2", "caso 5 dice intento 2");
            assertContains(r2.stdout(), "\"resultado\":\"NO_PASA\"", "caso 5 resultado");
            assertEquals(2, a1cCount(e.agentCounter()), "caso 5: segunda sesion del agente");
            String prompt2 = a1cLastPrompt(e);
            assertContains(prompt2, "Arregla la suma", "caso 5: el reintento lleva la tarea original");
            assertContains(prompt2, "Fallo del intento anterior", "caso 5: lleva el fallo anterior");
            assertContains(prompt2, "src/test/java/BarTest.java:42", "caso 5: el fallo anterior trae fichero:linea");
            assertContains(prompt2, "expected 3 but was 2", "caso 5: el fallo anterior trae el mensaje");
            a1cAssertEndsWithSuffix(prompt2, a1cOrden(e, "BarTest#suma"), "caso 5");
            assertContains(Files.readString(e.repo().resolve("src/main/java/Bar.java"), StandardCharsets.UTF_8), "int a = 1",
                    "caso 5: los cambios del intento anterior siguen en el arbol");
            assertNotContains(r2.stderr(), "3 intentos", "el intento 2 aun no avisa");

            CliResult r3 = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update", "--json");
            assertEquals(1, r3.exitCode(), "caso 5: el intento 3 sigue en NO_PASA");
            assertContains(r3.stdout(), "\"intento\":3", "caso 5 dice intento 3");
            assertContains(r3.stderr(), "3 intentos: mejor replantear la tarea o el test", "caso 5: el tercero avisa");
            assertEquals(3, a1cCount(e.agentCounter()), "caso 5: tercera sesion del agente (no lo impide)");
        }

        // Caso 3: el agente cambia el fichero del test -> TEST_TOCADO; el test se paso una sola vez
        {
            A1cEnv e = a1cEnv(testDir.resolve("c3"), "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n",
                    "TEXT src/test/java/BarTest.java class BarTest { /* tocado */ }\\n\n", true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest#suma", "--json");
            assertEquals(1, r.exitCode(), "caso 3: TEST_TOCADO sale con 1");
            assertContains(r.stdout(), "\"resultado\":\"TEST_TOCADO\"", "caso 3 resultado");
            assertContains(r.stdout(), "src/test/java/BarTest.java", "caso 3 nombra el fichero tocado");
            assertEquals(1, a1cCount(e.taskCounter()), "caso 3: el test se pasa una sola vez (la de antes)");
            assertEquals(1, a1cCount(e.agentCounter()), "caso 3: el agente se lanzo una vez");
            CliResult retry = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update");
            assertEquals(2, retry.exitCode(), "reintentar tras TEST_TOCADO es un error de uso");
        }
        // Caso 3b: el agente borra el fichero del test -> TEST_TOCADO tambien
        {
            A1cEnv e = a1cEnv(testDir.resolve("c3b"), "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n",
                    "DELETE src/test/java/BarTest.java\n", true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest", "--json");
            assertEquals(1, r.exitCode(), "caso 3b: borrar el test es TEST_TOCADO");
            assertContains(r.stdout(), "\"resultado\":\"TEST_TOCADO\"", "caso 3b resultado");
            assertEquals(1, a1cCount(e.taskCounter()), "caso 3b: una sola pasada del test");
        }

        // Caso 4: el test ya pasaba -> TEST_YA_PASA, 1, agente 0 veces; con --lanzar-igual si se lanza
        {
            A1cEnv e = a1cEnv(testDir.resolve("c4"), "xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n", A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest#suma", "--json");
            assertEquals(1, r.exitCode(), "caso 4: TEST_YA_PASA sale con 1");
            assertContains(r.stdout(), "\"resultado\":\"TEST_YA_PASA\"", "caso 4 resultado");
            assertEquals(0, a1cCount(e.agentCounter()), "caso 4: el agente se lanza 0 veces");
            assertEquals(1, a1cCount(e.taskCounter()), "caso 4: el test se paso una vez");
            assertEquals("class Bar {}\n", Files.readString(e.repo().resolve("src/main/java/Bar.java"), StandardCharsets.UTF_8),
                    "caso 4: sin agente, Bar.java queda como estaba");

            CliResult igual = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest#suma", "--lanzar-igual", "--json");
            assertEquals(0, igual.exitCode(), "caso 4b: con --lanzar-igual el agente se lanza y el test sigue pasando");
            assertContains(igual.stdout(), "\"resultado\":\"PASA\"", "caso 4b resultado");
            assertEquals(1, a1cCount(e.agentCounter()), "caso 4b: el agente se lanza 1 vez");
        }

        // Caso 6: sin --test en modo escritura -> aviso y el agente se lanza (SIN_TEST, 0)
        {
            A1cEnv e = a1cEnv(testDir.resolve("c6"), "exit=0\n", "", false);
            CliResult r = a1cAsk(e, "no_changes", "ask", "demo", "Haz algo", "--write", "--no-update", "--json");
            assertExitZero(r, "caso 6");
            assertContains(r.stderr(), "Sin test que decida. Medido: con test, 45 de 45; sin él, 35 de 45", "caso 6 aviso exacto");
            assertContains(r.stdout(), "\"resultado\":\"SIN_TEST\"", "caso 6 resultado");
            assertEquals(1, a1cCount(e.agentCounter()), "caso 6: el agente se lanza");
            assertNotContains(a1cLastPrompt(e), "El test que decide", "caso 6: sin test no hay sufijo");
        }

        // Uso (2): --test sin --write, clase que no existe, sin tarea 'test', --lanzar-igual sin --test, --reintentar sin intento previo
        {
            A1cEnv e = a1cEnv(testDir.resolve("uso"), "exit=0\n", "", true);
            CliResult noWrite = a1cAsk(e, "no_changes", "ask", "demo", "x", "--test", "BarTest");
            assertEquals(2, noWrite.exitCode(), "--test sin --write es un error de uso");
            CliResult noClass = a1cAsk(e, "no_changes", "ask", "demo", "x", "--write", "--no-update", "--test", "NoExisteTest");
            assertEquals(2, noClass.exitCode(), "una clase de test que no existe es un error de uso");
            assertContains(noClass.stderr(), "NoExisteTest", "el error nombra la clase");
            CliResult badSpec = a1cAsk(e, "no_changes", "ask", "demo", "x", "--write", "--no-update", "--test", "Bar Test;rm");
            assertEquals(2, badSpec.exitCode(), "un test mal escrito es un error de uso");
            CliResult igualSolo = a1cAsk(e, "no_changes", "ask", "demo", "x", "--write", "--no-update", "--lanzar-igual");
            assertEquals(2, igualSolo.exitCode(), "--lanzar-igual sin --test es un error de uso");
            CliResult sinPrevio = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar");
            assertEquals(2, sinPrevio.exitCode(), "--reintentar sin intento previo es un error de uso");
            assertEquals(0, a1cCount(e.agentCounter()), "ningun error de uso lanza el agente");
            A1cEnv sinTarea = a1cEnv(testDir.resolve("uso-sin-tarea"), "exit=0\n", "", false);
            CliResult noTask = a1cAsk(sinTarea, "no_changes", "ask", "demo", "x", "--write", "--no-update", "--test", "BarTest");
            assertEquals(2, noTask.exitCode(), "sin tarea 'test' en tareas.properties es un error de uso");
            assertContains(noTask.stderr(), "test", "el error habla de la tarea test");
        }
    }

    private static void test122_a1cDecidingTestHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "a1c_http");
        assertExitZero(httpRes, "ServerHttpTests a1c_http");
    }

    private static void test123_pr3SonarMemoriaHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "pr3_sonar_memoria_http");
        assertExitZero(httpRes, "ServerHttpTests pr3_sonar_memoria_http");
    }

    /** R3-1: todo error de uso de ide ask sale con 2; el 1 queda para «el test no pasa». */
    private static void test124_askErroresDeUsoSalenConDos(Path testDir) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, Map.of());
        assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

        String[][] usos = {
                {"sin tarea", "ask"},
                {"demasiados argumentos", "ask", "demo", "tarea", "sobra"},
                {"falta valor de --model", "ask", "demo", "tarea", "--model"},
                {"falta valor de --effort", "ask", "demo", "tarea", "--effort"},
                {"falta valor de --skill", "ask", "demo", "tarea", "--skill"},
                {"falta valor de --preambulo", "ask", "demo", "tarea", "--preambulo"},
                {"falta valor de --test", "ask", "demo", "tarea", "--write", "--test"},
                {"opcion desconocida", "ask", "demo", "tarea", "--no-existe"},
                {"--skill y --preambulo a la vez", "ask", "demo", "tarea", "--skill", "x", "--preambulo", "y.md"},
                {"repo no registrado", "ask", "no-existe", "tarea"},
                {"skill que no existe", "ask", "demo", "tarea", "--skill", "no-existe-skill"},
                {"preambulo que no existe", "ask", "demo", "tarea", "--preambulo", "no-existe.md"},
                {"--test sin --write", "ask", "demo", "tarea", "--test", "FooTest"},
                {"--reintentar con un argumento de sobra", "ask", "demo", "--reintentar", "extra"},
                {"--reintentar con tarea", "ask", "demo", "tarea", "--reintentar"},
                {"opcion desconocida con --write y --test", "ask", "demo", "tarea", "--write", "--bogus", "--test", "FooTest"},
                {"tres argumentos con --write", "ask", "demo", "a", "b", "--write", "--test", "FooTest"},
                {"sin tarea con --write y --test", "ask", "demo", "--write", "--test", "FooTest"},
                {"repo no registrado con --write y --test", "ask", "no-existe", "tarea", "--write", "--test", "FooTest"},
        };
        for (String[] uso : usos) {
            String[] args = java.util.Arrays.copyOfRange(uso, 1, uso.length);
            CliResult res = runCli(home, "", Map.of(), args);
            assertEquals(2, res.exitCode(), uso[0] + " debe salir con 2: " + res.stdout() + res.stderr());
            assertTrue(!res.stderr().isBlank(), uso[0] + " debe explicar el error por stderr");
            assertTrue(!res.stderr().contains("at ide."), uso[0] + " sin traza Java");
        }
    }

    private static final String A1C_MIXED_XML = "<testsuite name=\"BarTest\" tests=\"2\" failures=\"0\" errors=\"0\" skipped=\"1\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"/>"
            + "<testcase classname=\"BarTest\" name=\"resta\"><skipped/></testcase></testsuite>";
    private static final String A1C_ALL_SKIPPED_XML = "<testsuite name=\"BarTest\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"1\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"><skipped/></testcase></testsuite>";
    private static final String A1C_NO_EJECUTADO = "el test que decide no se ha ejecutado";

    /** F1 y F2 (Q1): PASA exige al menos 1 test corrido y ninguno saltado de los que decide. */
    private static void test125_a1cElTestQueDecideSeHaEjecutado(Path testDir) throws Exception {
        String rojoLuegoVerde = "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n";
        // F1: el agente deja un test saltado y el build sale verde con exit 0 -> NO_PASA, no PASA
        {
            // el reintento (llamadas 3 y 4) vuelve a empezar en rojo: una primera pasada sin tests corridos ya no decide (C7)
            A1cEnv e = a1cEnv(testDir.resolve("saltado"), rojoLuegoVerde
                    + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_MIXED_XML + "\n"
                    + "call.3.exit=1\ncall.3.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                    + "call.4.exit=0\ncall.4.xml.TEST-BarTest.xml=" + A1C_MIXED_XML + "\n", A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest", "--json");
            assertEquals(1, r.exitCode(), "F1: un test saltado no es PASA: " + r.stdout());
            assertContains(r.stdout(), "\"resultado\":\"NO_PASA\"", "F1 resultado");
            assertContains(r.stdout(), A1C_NO_EJECUTADO, "F1 dice que el test no se ha ejecutado");
            // sin --json, el texto lo dice igual y sigue sin decir que pasa
            CliResult texto = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update");
            assertEquals(1, texto.exitCode(), "F1 texto: sigue en NO_PASA");
            assertContains(texto.stdout(), "NO_PASA", "F1 texto resultado");
            assertContains(texto.stdout(), A1C_NO_EJECUTADO, "F1 texto lleva la frase");
            assertContains(a1cLastPrompt(e), A1C_NO_EJECUTADO, "F1: el reintento lleva la frase como fallo anterior");
        }
        // F2: el build sale verde pero no corre ningun test (skipTests): sin informes frescos
        {
            A1cEnv e = a1cEnv(testDir.resolve("sin-informe"), rojoLuegoVerde + "call.2.exit=0\n", A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest#suma", "--json");
            assertEquals(1, r.exitCode(), "F2: sin tests corridos sale con 1: " + r.stdout());
            assertContains(r.stdout(), "\"resultado\":\"NO_PASA\"", "F2 resultado");
            assertContains(r.stdout(), A1C_NO_EJECUTADO, "F2 dice que el test no se ha ejecutado");
            assertNotContains(r.stdout(), "SIN_TESTS", "F2 no habla de tests afectados");
        }
        // F2: todos saltados (0 corridos)
        {
            A1cEnv e = a1cEnv(testDir.resolve("todos-saltados"), rojoLuegoVerde
                    + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_ALL_SKIPPED_XML + "\n", A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest#suma", "--json");
            assertEquals(1, r.exitCode(), "F2 saltados: sale con 1: " + r.stdout());
            assertContains(r.stdout(), "\"resultado\":\"NO_PASA\"", "F2 saltados resultado");
            assertContains(r.stdout(), A1C_NO_EJECUTADO, "F2 saltados dice que no se ha ejecutado");
        }
        // Antes de gastar: un verde con un saltado no es «ya pasa» ni se lanza el agente: no puede dar PASA (X3, mas abajo)
        {
            A1cEnv e = a1cEnv(testDir.resolve("antes-saltado"), "exit=0\nxml.TEST-BarTest.xml=" + A1C_MIXED_XML + "\n",
                    A1C_FIX_SPEC, true);
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "BarTest", "--json");
            assertEquals(2, r.exitCode(), "antes con un saltado: error de uso: " + r.stdout() + r.stderr());
            assertNotContains(r.stdout(), "TEST_YA_PASA", "un test saltado no «ya pasa»");
            assertEquals(0, a1cCount(e.agentCounter()), "antes con un saltado: el agente no se lanza");
        }
    }

    private static void a1cAddTracked(A1cEnv e, String rel, String content) throws Exception {
        Path file = e.repo().resolve(rel);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        gitExec(e.repo(), "add", rel);
    }

    /** F3: con varios ficheros que casan con la clase del test, el agente no puede tocar ninguno. */
    private static void test126_a1cNoSeTocaNingunFicheroDelTest(Path testDir) throws Exception {
        String rojoLuegoVerde = "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n";
        // Dos CalcTest en paquetes distintos: Maven corre los dos; el agente relaja el segundo
        {
            A1cEnv e = a1cEnv(testDir.resolve("calc"), rojoLuegoVerde,
                    A1C_FIX_SPEC + "TEXT src/test/java/zeta/CalcTest.java class CalcTest { /* relajado */ }\\n\n", true);
            a1cAddTracked(e, "src/test/java/demo/CalcTest.java", "class CalcTest {}\n");
            a1cAddTracked(e, "src/test/java/zeta/CalcTest.java", "class CalcTest {}\n");
            gitExec(e.repo(), "commit", "-q", "-m", "calc");
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "CalcTest#suma", "--json");
            assertEquals(1, r.exitCode(), "F3: tocar el segundo CalcTest es TEST_TOCADO: " + r.stdout());
            assertContains(r.stdout(), "\"resultado\":\"TEST_TOCADO\"", "F3 resultado");
            assertContains(r.stdout(), "src/test/java/zeta/CalcTest.java", "F3 nombra el segundo fichero");
            assertEquals(1, a1cCount(e.taskCounter()), "F3: el test se paso una sola vez (la de antes)");
        }
        // El mismo nombre en dos modulos, y el agente borra el segundo
        {
            A1cEnv e = a1cEnv(testDir.resolve("dup"), rojoLuegoVerde,
                    A1C_FIX_SPEC + "DELETE mod-b/src/test/java/DupTest.java\n", true);
            a1cAddTracked(e, "mod-a/src/test/java/DupTest.java", "class DupTest {}\n");
            a1cAddTracked(e, "mod-b/src/test/java/DupTest.java", "class DupTest {}\n");
            gitExec(e.repo(), "commit", "-q", "-m", "dup");
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "DupTest", "--json");
            assertEquals(1, r.exitCode(), "F3: borrar el segundo DupTest es TEST_TOCADO: " + r.stdout());
            assertContains(r.stdout(), "\"resultado\":\"TEST_TOCADO\"", "F3 dup resultado");
            assertContains(r.stdout(), "mod-b/src/test/java/DupTest.java", "F3 dup nombra el fichero borrado");
            assertEquals(1, a1cCount(e.taskCounter()), "F3 dup: una sola pasada del test");
        }
        // Sin tocar ninguno de los dos, el resultado sigue siendo PASA
        {
            A1cEnv e = a1cEnv(testDir.resolve("calc-ok"), rojoLuegoVerde, A1C_FIX_SPEC, true);
            a1cAddTracked(e, "src/test/java/demo/CalcTest.java", "class CalcTest {}\n");
            a1cAddTracked(e, "src/test/java/zeta/CalcTest.java", "class CalcTest {}\n");
            gitExec(e.repo(), "commit", "-q", "-m", "calc");
            CliResult r = a1cAsk(e, "mutate_spec", "ask", "demo", "Arregla la suma", "--write", "--no-update",
                    "--test", "CalcTest", "--json");
            assertExitZero(r, "F3: sin tocar ninguno de los dos, PASA");
            assertContains(r.stdout(), "\"resultado\":\"PASA\"", "F3 ok resultado");
        }
    }

    private static Map<String, String> a1cAgenteLento(A1cEnv e, Path marker, long delayMs) {
        return Map.of(
                "FAKE_AGENT_MODE", "mutate_spec",
                "FAKE_AGENT_MUTATE_SPEC", e.agentSpec().toString(),
                "FAKE_AGENT_COUNTER_FILE", e.agentCounter().toString(),
                "FAKE_AGENT_MARKER_FILE", marker.toString(),
                "FAKE_AGENT_MUTATE_DELAY_MS", Long.toString(delayMs));
    }

    /** F4 (Q2): una tarea de escritura por repo a la vez, entre procesos reales. */
    private static void test127_a1cUnaTareaDeEscrituraPorRepo(Path testDir) throws Exception {
        String rojoLuegoVerde = "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n";
        // Orden y orden: la segunda se rechaza con 2, sin lanzar el agente, y la primera acaba bien
        {
            A1cEnv e = a1cEnv(testDir.resolve("ordenes"), rojoLuegoVerde, A1C_FIX_SPEC, true);
            Path marker = testDir.resolve("ordenes-agente.marker");
            AsyncCli primera = startCliAsync(e.home(), "", a1cAgenteLento(e, marker, 4000),
                    "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma", "--json");
            try {
                waitForFile(marker, primera, 20_000);
                CliResult segunda = a1cAsk(e, "no_changes", "ask", "demo", "Otra cosa", "--write", "--no-update");
                assertEquals(2, segunda.exitCode(), "F4: la segunda orden se rechaza con 2: " + segunda.stdout() + segunda.stderr());
                assertContains(segunda.stderr(), "Ya hay una tarea de escritura", "F4: la frase dice por qué");
                CliResult reintento = a1cAsk(e, "no_changes", "ask", "demo", "--reintentar", "--no-update");
                assertEquals(2, reintento.exitCode(), "F4: --reintentar tambien se rechaza con 2");
                assertEquals(1, a1cCount(e.agentCounter()), "F4: la segunda no lanza el agente");
                CliResult r1 = primera.await(40_000);
                assertExitZero(r1, "F4: la primera acaba bien");
                assertContains(r1.stdout(), "\"resultado\":\"PASA\"", "F4: la primera da PASA");
                assertContains(r1.stdout(), "\"intento\":1", "F4: la primera sigue en el intento 1");
            } finally {
                primera.kill();
            }
            Properties estado = loadProps(e.home().resolve("repos/demo/arreglo.properties"));
            assertEquals("Arregla la suma", estado.getProperty("tarea"), "F4: el estado del intento es el de la primera");
            assertEquals("PASA", estado.getProperty("resultado"), "F4: el estado del intento es el de la primera");
            // Con la primera acabada, el repo vuelve a quedar libre
            CliResult libre = a1cAsk(e, "no_changes", "ask", "demo", "Otra cosa", "--write", "--no-update", "--json");
            assertExitZero(libre, "F4: acabada la primera, otra orden se lanza");
            assertContains(libre.stdout(), "\"resultado\":\"SIN_TEST\"", "F4: la tercera corre");
        }
        // Si el proceso que tiene el repo muere, el cerrojo se suelta solo
        {
            A1cEnv e = a1cEnv(testDir.resolve("muerto"), rojoLuegoVerde, A1C_FIX_SPEC, true);
            Path marker = testDir.resolve("muerto-agente.marker");
            AsyncCli primera = startCliAsync(e.home(), "", a1cAgenteLento(e, marker, 8000),
                    "ask", "demo", "Arregla la suma", "--write", "--no-update", "--test", "BarTest#suma", "--json");
            try {
                waitForFile(marker, primera, 20_000);
                primera.kill();
                primera.await(10_000);
            } finally {
                primera.kill();
            }
            CliResult despues = a1cAsk(e, "no_changes", "ask", "demo", "Otra cosa", "--write", "--no-update", "--json");
            assertExitZero(despues, "F4: con el dueño muerto, la orden se lanza: " + despues.stderr());
            assertContains(despues.stdout(), "\"resultado\":\"SIN_TEST\"", "F4: tras la muerte corre");
        }
    }

    private static void test128_a1cUnaTareaDeEscrituraPorRepoHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "a1c_exclusion_http");
        assertExitZero(httpRes, "ServerHttpTests a1c_exclusion_http");
    }

    private static void test129_a1cElTestQueDecideSeHaEjecutadoHttp(Path testDir) throws Exception {
        CliResult httpRes = runServerHttpTest(testDir, "a1c_noejecutado_http");
        assertExitZero(httpRes, "ServerHttpTests a1c_noejecutado_http");
    }

    /** F6 (paso 4 / Q4): un test que escribe mucho por la salida, con la memoria del lanzador (-Xmx96m). */
    private static void test130_a1cUnTestQueEscribeMuchoNoTumbaElLanzador(Path testDir) throws Exception {
        A1cEnv e = a1cEnv(testDir.resolve("inunda"), "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                + "call.2.exit=1\ncall.2.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\ncall.2.floodBytes=150000000\n",
                A1C_FIX_SPEC, true);
        Path stdout = testDir.resolve("inunda.stdout");
        Path stderr = testDir.resolve("inunda.stderr");
        ProcessBuilder pb = new ProcessBuilder(cliCommand("ask", "demo", "Arregla la suma", "--write", "--no-update",
                "--test", "BarTest#suma", "--json"));
        pb.directory(WORKSPACE.toFile());
        pb.environment().put("IDEFALSO_HOME", e.home().toAbsolutePath().normalize().toString());
        pb.environment().putAll(a1cAgenteLento(e, testDir.resolve("inunda.marker"), 0));
        pb.redirectOutput(stdout.toFile());
        pb.redirectError(stderr.toFile());
        Process proc = pb.start();
        long inicio = System.nanoTime();
        try {
            assertTrue(proc.waitFor(60, TimeUnit.SECONDS), "F6: el resultado vuelve en su tiempo; la orden sigue parada");
        } finally {
            proc.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
            proc.destroyForcibly();
        }
        String json = Files.readString(stdout, StandardCharsets.UTF_8);
        assertEquals(1, proc.exitValue(), "F6: NO_PASA sale con 1: " + json);
        assertContains(json, "\"resultado\":\"NO_PASA\"", "F6 resultado");
        assertContains(json, "\"fichero\":\"src/test/java/BarTest.java\",\"linea\":42", "F6 trae el fallo con su fichero:linea");
        try (Stream<String> lineas = Files.lines(stderr, StandardCharsets.ISO_8859_1)) {
            assertTrue(lineas.noneMatch(l -> l.contains("OutOfMemoryError")), "F6: sin OutOfMemoryError");
        }
        assertTrue(Files.size(stderr) >= 150_000_000L, "F6: la salida del test si llego entera a la consola: " + Files.size(stderr));
        System.out.println("F6: la orden con 150 MB de salida tardo " + (System.nanoTime() - inicio) / 1_000_000L + " ms");
        Files.deleteIfExists(stderr);
        deleteTree(e.home().resolve("repos/demo/runs"));
    }

    private static void runPr1Case(Path testDir, String caseName) throws Exception {
        CliResult res = runProcessInDir(
                testDir,
                testDir.resolve("unused-home"),
                "",
                Map.of(),
                JAVA_EXE,
                "-cp",
                TEST_CLASSES + File.pathSeparator + IDE_CLASSES,
                "Pr1PrepushTests",
                testDir.toString(),
                IDE_CLASSES.toString(),
                caseName);
        assertExitZero(res, "Pr1PrepushTests " + caseName);
    }

    private static void test103_entrega52CorreccionesK1toK5(Path testDir) throws Exception {
        // 1. UnitChecks correcciones_52 (K2, K4, K1)
        CliResult unitRes = runUnitCheck(testDir, "correcciones_52", WORKSPACE.toString());
        assertExitZero(unitRes, "UnitChecks correcciones_52");

        // 2. K1 CLI (FALLO_BUILD y SIN_TESTS) + K3 (compile.cmd, preferencia compile, fallback build)
        {
            Path home = testDir.resolve("k1k3-home");
            Path repo = createGitRepo(testDir.resolve("k1k3-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.writeString(repo.resolve("src/main/java/SoloMain.java"), "class SoloMain {}\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", ".");
            gitExec(repo, "commit", "-m", "base");

            Path spec = testDir.resolve("k1k3.spec");
            Files.writeString(spec, "TEXT src/main/java/SoloMain.java class SoloMain { int x = 1; }\\n\n", StandardCharsets.UTF_8);
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", spec.toString()));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "K3 repo add");

            // K3: repo add genera compile.cmd=mvn -q test-compile
            Path tasksFile = home.resolve("repos/demo/tareas.properties");
            String generatedTasks = Files.readString(tasksFile, StandardCharsets.UTF_8);
            assertContains(generatedTasks, "compile.cmd=mvn -q test-compile", "K3 tareas.properties debe incluir compile.cmd");

            // Generar foto activa con ask --write
            assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", spec.toString()),
                    "ask", "demo", "Cambiar SoloMain", "--write", "--no-update"), "K1K3 ask");

            Path compileSpec = testDir.resolve("k3-compile.properties");
            Path buildSpec = testDir.resolve("k3-build.properties");
            Path compileMarker = testDir.resolve("k3-compile.ran");
            Path buildMarker = testDir.resolve("k3-build.ran");
            Files.writeString(compileSpec, ""
                    + "exit=1\n"
                    + "argsOut=" + compileMarker.toString().replace("\\", "/") + "\n"
                    + "stdout=[ERROR] Non-parseable POM pom.xml\n", StandardCharsets.UTF_8);
            Files.writeString(buildSpec, ""
                    + "exit=0\n"
                    + "argsOut=" + buildMarker.toString().replace("\\", "/") + "\n", StandardCharsets.UTF_8);
            writeTasks(home, "demo", ""
                    + "compile.cmd=" + fakeTaskCmd("surefire", "--spec", compileSpec.toString(), "compile-ran") + "\n"
                    + "compile.kind=build\n"
                    + "build.cmd=" + fakeTaskCmd("surefire", "--spec", buildSpec.toString(), "build-ran") + "\n"
                    + "build.kind=build\n");

            // K1 CLI FALLO_BUILD + K3 prefiere compile
            CliResult k1Fail = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, k1Fail.exitCode(), "K1 FALLO_BUILD debe salir con 1");
            assertContains(k1Fail.stdout(), "FALLO_BUILD", "K1 debe decir FALLO_BUILD");
            assertContains(k1Fail.stdout(), "[ERROR] Non-parseable POM pom.xml", "K1 debe incluir primera linea de error");
            assertNotContains(k1Fail.stdout(), "SIN_TESTS", "K1 no debe decir SIN_TESTS");
            assertTrue(Files.exists(compileMarker), "K3 debe ejecutar compile antes que build");
            assertTrue(!Files.exists(buildMarker), "K3 no debe ejecutar build si existe compile");

            // K1 CLI SIN_TESTS (exit 0 sin XML)
            Files.writeString(compileSpec, "exit=0\n", StandardCharsets.UTF_8);
            CliResult k1SinTests = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, k1SinTests.exitCode(), "K1 SIN_TESTS debe salir con 1");
            assertContains(k1SinTests.stdout(), "SIN_TESTS", "K1 debe decir SIN_TESTS");
            assertContains(k1SinTests.stdout(), "compila; no hay tests afectados", "K1 mensaje SIN_TESTS");

            // K3 fallback a build cuando no hay compile
            writeTasks(home, "demo", ""
                    + "build.cmd=" + fakeTaskCmd("surefire", "--spec", buildSpec.toString(), "build-ran") + "\n"
                    + "build.kind=build\n");
            CliResult k3Fallback = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, k3Fallback.exitCode(), "K3 fallback SIN_TESTS sale con 1");
            assertTrue(Files.exists(buildMarker), "K3 sin compile debe caer a build");
        }

        // 3. K1 Banco: BenchOracleRunner --fail-build -> oraculo=FALLO_BUILD, pasa=false
        {
            Path home = testDir.resolve("k1-bench-home");
            Path repo = createBenchDemoRepo(testDir.resolve("k1-bench-repo"));
            Files.writeString(repo.resolve("src/Calc.java"), "public final class Calc { public static int add(int a, int b) { return a + b; } }\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("tests"));
            Files.writeString(repo.resolve("tests/CalcAddTest.java"), """
                    public final class CalcAddTest {
                        public static void main(String[] args) {
                            if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                        }
                    }
                    """, StandardCharsets.UTF_8);
            runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcAddTest.java");
            runSimple(repo, "git", "commit", "-q", "-m", "add");
            String commitSha = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

            setupFakeAgentHome(home, Map.of());
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "K1 bench repo add");
            assertExitZero(runCli(home, "", Map.of(),
                    "bench", "new", "demo", "--from-commit", commitSha,
                    "--bench", "eval-k1", "--id", "t-fail-build",
                    "--oracle", oracleRunnerCmd("CalcAddTest")), "K1 bench new");

            Path taskFile = home.resolve("bench/eval-k1/t-fail-build/tarea.properties");
            Properties tp = loadProps(taskFile);
            tp.setProperty("oraculo.cmd", oracleRunnerCmd("--fail-build"));
            saveProps(taskFile, tp);

            CliResult benchRun = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                    "bench", "run", "eval-k1", "--model", "m", "--repeat", "1", "--label", "l1");
            assertExitZero(benchRun, "K1 bench run");
            Path jsonl = home.resolve("bench/eval-k1/runs/l1.jsonl");
            String line = Files.readAllLines(jsonl, StandardCharsets.UTF_8).get(0);
            assertContains(line, "\"pasa\":false", "K1 bench pasa=false: " + line);
            assertContains(line, "\"oraculo\":\"FALLO_BUILD\"", "K1 bench oraculo=FALLO_BUILD: " + line);
        }

        // 4. K5: cebos en target/, build/ y .git/ ignorados -> SIN_TEST: SoloMain, no lanza test
        {
            Path home = testDir.resolve("k5-home");
            Path repo = createGitRepo(testDir.resolve("k5-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.writeString(repo.resolve("src/main/java/SoloMain.java"), "class SoloMain {}\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", ".");
            gitExec(repo, "commit", "-m", "base");

            // Cebos en directorios ignorados (no trackeados)
            Files.createDirectories(repo.resolve("target/src/test/java"));
            Files.writeString(repo.resolve("target/src/test/java/SoloMainTest.java"), "class SoloMainTest {}\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("build/src/test/java"));
            Files.writeString(repo.resolve("build/src/test/java/SoloMainTest.java"), "class SoloMainTest {}\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve(".git/src/test/java"));
            Files.writeString(repo.resolve(".git/src/test/java/SoloMainTest.java"), "class SoloMainTest {}\n", StandardCharsets.UTF_8);

            Path spec = testDir.resolve("k5.spec");
            Files.writeString(spec, "TEXT src/main/java/SoloMain.java class SoloMain { int y = 2; }\\n\n", StandardCharsets.UTF_8);
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", spec.toString()));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "K5 repo add");
            assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", spec.toString()),
                    "ask", "demo", "Cambiar SoloMain", "--write", "--no-update"), "K5 ask");

            Path testMarker = testDir.resolve("k5-test.ran");
            Path testSpec = testDir.resolve("k5-test.properties");
            Path compileSpec = testDir.resolve("k5-compile.properties");
            Files.writeString(testSpec, "exit=0\nargsOut=" + testMarker.toString().replace("\\", "/") + "\n", StandardCharsets.UTF_8);
            Files.writeString(compileSpec, "exit=0\n", StandardCharsets.UTF_8);
            writeTasks(home, "demo", ""
                    + "test.cmd=" + fakeTaskCmd("surefire", "--spec", testSpec.toString(), "{0}") + "\n"
                    + "test.kind=build\n"
                    + "compile.cmd=" + fakeTaskCmd("surefire", "--spec", compileSpec.toString()) + "\n"
                    + "compile.kind=build\n");

            CliResult k5 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, k5.exitCode(), "K5 SIN_TESTS sale con 1");
            assertContains(k5.stdout(), "SIN_TEST: SoloMain", "K5 debe avisar SIN_TEST: SoloMain");
            assertTrue(!Files.exists(testMarker), "K5 no debe lanzar test por cebos en target/build/.git");
        }
    }

    private static void test101_entrega52VeredictoCliAndBenchV1toV14(Path testDir) throws Exception {
        // V1 + V4 + V4 con avisos + V5 (12 fallos -> tope 10) + V6 (XML viejo) + V7 (todos skipped) + V9 (BORRA + SIN_CAMBIOS)
        {
            Path home = testDir.resolve("v-core-home");
            Path repo = createGitRepo(testDir.resolve("v-core-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.createDirectories(repo.resolve("src/test/java"));
            Files.writeString(repo.resolve("src/main/java/Bar.java"), "class Bar {}\n", StandardCharsets.UTF_8);
            Files.writeString(repo.resolve("src/test/java/BarTest.java"), "class BarTest {}\n", StandardCharsets.UTF_8);
            Files.writeString(repo.resolve("viejo.txt"), "viejo\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", ".");
            gitExec(repo, "commit", "-m", "base");

            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "no_changes"));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "repo add");

            // V11 CLI: sin foto -> verificar sale con 1 y "No hay foto activa"
            CliResult v11 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, v11.exitCode(), "V11 CLI sin foto debe salir con 1");
            assertContains(v11.stdout() + "\n" + v11.stderr(), "No hay foto activa", "V11 CLI mensaje");

            // V9 SIN_CAMBIOS: --write que no cambia nada
            CliResult v9NoChanges = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                    "ask", "demo", "No hagas nada", "--write", "--no-update");
            assertExitZero(v9NoChanges, "V9 SIN_CAMBIOS ask");
            assertContains(v9NoChanges.stderr(), "SIN_CAMBIOS", "V9 stderr debe avisar SIN_CAMBIOS");

            // V1 + V9 BORRA: cambia BarTest.java, pom.xml, Bar.java y borra viejo.txt
            Path specV1 = testDir.resolve("v1.spec");
            Files.writeString(specV1, ""
                    + "TEXT pom.xml <project><v>2</v></project>\\n\n"
                    + "TEXT src/test/java/BarTest.java class BarTest { int a = 1; }\\n\n"
                    + "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n"
                    + "DELETE viejo.txt\n", StandardCharsets.UTF_8);
            CliResult v1Ask = runCli(home, "", Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", specV1.toString()),
                    "ask", "demo", "Mutar todo", "--write", "--no-update");
            assertExitZero(v1Ask, "V1 ask");
            assertContains(v1Ask.stderr(), "TOCA_TESTS", "V1 debe avisar TOCA_TESTS");
            assertContains(v1Ask.stderr(), "src/test/java/BarTest.java", "V1 debe citar BarTest.java");
            assertContains(v1Ask.stderr(), "TOCA_BUILD", "V1 debe avisar TOCA_BUILD");
            assertContains(v1Ask.stderr(), "pom.xml", "V1 debe citar pom.xml");
            assertContains(v1Ask.stderr(), "BORRA", "V1/V9 debe avisar BORRA");
            assertContains(v1Ask.stderr(), "viejo.txt", "V1/V9 debe citar viejo.txt");

            // V4 con avisos: FakeTask surefire escribe TEST-BarTest.xml con 2 tests -> VERDE, con avisos
            Path taskSpec = testDir.resolve("task-v4.properties");
            Path argsOut = testDir.resolve("v4.args");
            Files.writeString(taskSpec, ""
                    + "exit=0\n"
                    + "argsOut=" + argsOut.toString().replace("\\", "/") + "\n"
                    + "xml.TEST-BarTest.xml=<testsuite name=\"BarTest\" tests=\"2\" failures=\"0\" errors=\"0\" skipped=\"0\"><testcase classname=\"BarTest\" name=\"t1\"/><testcase classname=\"BarTest\" name=\"t2\"/></testsuite>\n",
                    StandardCharsets.UTF_8);
            writeTasks(home, "demo", ""
                    + "test.cmd=" + fakeTaskCmd("surefire", "--spec", taskSpec.toString(), "{0}") + "\n"
                    + "test.kind=build\n"
                    + "build.cmd=" + fakeTaskCmd("surefire", "--spec", taskSpec.toString()) + "\n"
                    + "build.kind=build\n");

            CliResult v4Warn = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertExitZero(v4Warn, "V4 con avisos debe salir con 0");
            assertContains(v4Warn.stdout(), "VERDE, con avisos", "V4 con avisos debe decir VERDE, con avisos");
            assertContains(v4Warn.stdout(), "los tests afectados pasan", "V4 texto honrado");
            assertNotContains(v4Warn.stdout().toLowerCase(), "hecho", "V4 nunca dice hecho");
            assertNotContains(v4Warn.stdout().toLowerCase(), "correcto", "V4 nunca dice correcto");
            assertNotContains(v4Warn.stdout().toLowerCase(), "arreglado", "V4 nunca dice arreglado");

            // V5: 12 fallos en TEST-BarTest.xml -> ROJO, BarTest.metodo + tope 10
            StringBuilder failXml = new StringBuilder("<testsuite name=\"BarTest\" tests=\"12\" failures=\"12\" errors=\"0\" skipped=\"0\">");
            failXml.append("<testcase classname=\"BarTest\" name=\"metodo\"><failure message=\"fallo principal\\ndetalle 2\"/></testcase>");
            for (int i = 2; i <= 12; i++) {
                failXml.append("<testcase classname=\"BarTest\" name=\"m").append(i).append("\"><failure message=\"err ").append(i).append("\"/></testcase>");
            }
            failXml.append("</testsuite>");
            Files.writeString(taskSpec, ""
                    + "exit=1\n"
                    + "xml.TEST-BarTest.xml=" + failXml + "\n", StandardCharsets.UTF_8);
            CliResult v5 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, v5.exitCode(), "V5 ROJO debe salir con 1");
            assertContains(v5.stdout(), "ROJO", "V5 debe decir ROJO");
            assertContains(v5.stdout(), "BarTest.metodo", "V5 debe listar BarTest.metodo");
            assertContains(v5.stdout(), "fallo principal", "V5 debe incluir primera linea del fallo");
            assertNotContains(v5.stdout(), "BarTest.m11", "V5 tope 10 fallos (no m11)");
            assertNotContains(v5.stdout(), "BarTest.m12", "V5 tope 10 fallos (no m12)");

            // V6: existe XML viejo verde de ANTES y verificar sale con 0 sin escribir XML nuevo -> SIN_TESTS
            Path reports = repo.resolve("target/surefire-reports");
            Files.createDirectories(reports);
            Files.writeString(reports.resolve("TEST-ViejoTest.xml"),
                    "<testsuite name=\"ViejoTest\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"0\"><testcase classname=\"ViejoTest\" name=\"ok\"/></testsuite>",
                    StandardCharsets.UTF_8);
            Files.writeString(taskSpec, "exit=0\n", StandardCharsets.UTF_8);
            CliResult v6 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, v6.exitCode(), "V6 sin XML fresco debe salir con 1");
            assertContains(v6.stdout(), "SIN_TESTS", "V6 debe decir SIN_TESTS");
            assertNotContains(v6.stdout(), "VERDE", "V6 no debe decir VERDE");

            // V7: todos los testcase llevan <skipped/> y exit 0 -> SIN_TESTS, codigo 1
            Files.writeString(taskSpec, ""
                    + "exit=0\n"
                    + "xml.TEST-BarTest.xml=<testsuite name=\"BarTest\" tests=\"2\" failures=\"0\" errors=\"0\" skipped=\"2\"><testcase classname=\"BarTest\" name=\"t1\"><skipped/></testcase><testcase classname=\"BarTest\" name=\"t2\"><skipped/></testcase></testsuite>\n",
                    StandardCharsets.UTF_8);
            CliResult v7 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, v7.exitCode(), "V7 todos skipped debe salir con 1");
            assertContains(v7.stdout(), "SIN_TESTS", "V7 debe decir SIN_TESTS");
        }

        // V3 (NO_COMPILA) + V4 limpio (VERDE sin avisos) + V8 (test nuevo -> no TOCA_TESTS, entra en {0})
        {
            Path home = testDir.resolve("v348-home");
            Path repo = createGitRepo(testDir.resolve("v348-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.createDirectories(repo.resolve("src/test/java"));
            Files.writeString(repo.resolve("src/main/java/Foo.java"), "class Foo {}\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", ".");
            gitExec(repo, "commit", "-m", "base");

            Path specV8 = testDir.resolve("v8.spec");
            Files.writeString(specV8, ""
                    + "TEXT src/main/java/Foo.java class Foo { int v() { return 1; } }\\n\n"
                    + "TEXT src/test/java/ReproFooTest.java class ReproFooTest {}\\n\n", StandardCharsets.UTF_8);
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", specV8.toString()));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "V8 repo add");

            CliResult askV8 = runCli(home, "", Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", specV8.toString()),
                    "ask", "demo", "Crear test nuevo", "--write", "--no-update");
            assertExitZero(askV8, "V8 ask");
            assertNotContains(askV8.stderr(), "TOCA_TESTS", "V8 test nuevo no debe avisar TOCA_TESTS");

            Path taskSpec = testDir.resolve("task-v38.properties");
            Path argsOut = testDir.resolve("v8.args");
            writeTasks(home, "demo", ""
                    + "test.cmd=" + fakeTaskCmd("surefire", "--spec", taskSpec.toString(), "{0}") + "\n"
                    + "test.kind=build\n"
                    + "build.cmd=" + fakeTaskCmd("surefire", "--spec", taskSpec.toString()) + "\n"
                    + "build.kind=build\n");

            // V3: NO_COMPILA
            Files.writeString(taskSpec, ""
                    + "exit=1\n"
                    + "stdout=[ERROR] /w/src/main/java/Foo.java:[12,5] cannot find symbol\n", StandardCharsets.UTF_8);
            CliResult v3 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, v3.exitCode(), "V3 NO_COMPILA debe salir con 1");
            assertContains(v3.stdout(), "NO_COMPILA", "V3 debe decir NO_COMPILA");
            assertContains(v3.stdout(), "Foo.java:[12,5] cannot find symbol", "V3 primera linea error");

            // V4 + V8: VERDE limpio con ReproFooTest en {0}
            Files.writeString(taskSpec, ""
                    + "exit=0\n"
                    + "argsOut=" + argsOut.toString().replace("\\", "/") + "\n"
                    + "xml.TEST-ReproFooTest.xml=<testsuite name=\"ReproFooTest\" tests=\"2\" failures=\"0\" errors=\"0\" skipped=\"0\"><testcase classname=\"ReproFooTest\" name=\"t1\"/><testcase classname=\"ReproFooTest\" name=\"t2\"/></testsuite>\n",
                    StandardCharsets.UTF_8);
            CliResult v48 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertExitZero(v48, "V4/V8 VERDE debe salir con 0");
            assertContains(v48.stdout(), "VERDE", "V4/V8 debe decir VERDE");
            assertNotContains(v48.stdout(), "VERDE, con avisos", "V8 test nuevo no debe dar avisos");
            assertContains(Files.readString(argsOut, StandardCharsets.UTF_8), "ReproFooTest", "V8 ReproFooTest en {0}");
        }

        // V2 (SIN_TEST -> build) + V10 (cola/candado --no-wait y espera) + TIEMPO
        {
            Path home = testDir.resolve("v210t-home");
            Path repo = createGitRepo(testDir.resolve("v210t-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.writeString(repo.resolve("src/main/java/Foo.java"), "class Foo {}\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", ".");
            gitExec(repo, "commit", "-m", "base");

            Path specV2 = testDir.resolve("v2.spec");
            Files.writeString(specV2, "TEXT src/main/java/Foo.java class Foo { int x = 2; }\\n\n", StandardCharsets.UTF_8);
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", specV2.toString()));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "V2 repo add");
            assertExitZero(runCli(home, "", Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", specV2.toString()),
                    "ask", "demo", "Mutar Foo", "--write", "--no-update"), "V2 ask");

            Path taskSpec = testDir.resolve("task-v2.properties");
            Path lockReady = testDir.resolve("v10-cli.ready");
            Files.writeString(taskSpec, "exit=0\n", StandardCharsets.UTF_8);
            writeTasks(home, "demo", ""
                    + "build.cmd=" + fakeTaskCmd("surefire", "--spec", taskSpec.toString()) + "\n"
                    + "build.kind=build\n"
                    + "hold.cmd=" + fakeTaskCmd("sleep", "1200", "--ready-file", lockReady.toString(), "--id", "hold") + "\n"
                    + "hold.kind=build\n");

            CliResult v2 = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, v2.exitCode(), "V2 SIN_TESTS debe salir con 1");
            assertContains(v2.stdout(), "SIN_TESTS", "V2 debe decir SIN_TESTS");
            assertContains(v2.stdout(), "SIN_TEST", "V2 debe avisar SIN_TEST");

            // V10 CLI: hold sujetando lock -> --no-wait falla citando titular; sin --no-wait espera y luego verifica
            AsyncCli holder = startCliAsync(home, "", Map.of(), "run", "demo", "hold");
            try {
                waitForFile(lockReady, holder, 8_000);
                CliResult noWait = runCli(home, "", Map.of(), "verificar", "--repo", "demo", "--no-wait");
                assertTrue(noWait.exitCode() != 0, "V10 --no-wait debe fallar");
                assertContains(noWait.stdout() + "\n" + noWait.stderr(), "hold", "V10 --no-wait cita titular hold");

                CliResult waited = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
                assertEquals(1, waited.exitCode(), "V10 tras esperar completa verificacion (SIN_TESTS=1)");
                assertContains(waited.stdout(), "SIN_TESTS", "V10 tras esperar llega a verificar");
            } finally {
                holder.await(10_000);
                holder.kill();
            }

            // TIEMPO: verificar.timeoutSeg=1 + sleep 5000 -> TIEMPO, exit 1
            Properties cfg = loadProps(home.resolve("config.properties"));
            cfg.setProperty("verificar.timeoutSeg", "1");
            saveProps(home.resolve("config.properties"), cfg);
            Files.writeString(taskSpec, "sleepMs=5000\nexit=0\n", StandardCharsets.UTF_8);
            CliResult tiempo = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertEquals(1, tiempo.exitCode(), "TIEMPO debe salir con 1");
            assertContains(tiempo.stdout(), "TIEMPO", "TIEMPO debe decir TIEMPO");
        }

        // Gradle: build.gradle sin pom.xml -> Parte A da avisos, verificar dice que no soporta Gradle
        {
            Path home = testDir.resolve("gradle-home");
            Path repo = createGitRepo(testDir.resolve("gradle-repo"));
            Files.writeString(repo.resolve("build.gradle"), "plugins { id 'java' }\n", StandardCharsets.UTF_8);
            gitExec(repo, "add", ".");
            gitExec(repo, "commit", "-m", "gradle");
            Path specG = testDir.resolve("gradle.spec");
            Files.writeString(specG, "TEXT build.gradle plugins { id 'java' } // x\\n\n", StandardCharsets.UTF_8);
            setupFakeAgentHome(home, Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", specG.toString()));
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "Gradle repo add");
            CliResult askG = runCli(home, "", Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", specG.toString()),
                    "ask", "demo", "Tocar gradle", "--write", "--no-update");
            assertExitZero(askG, "Gradle ask");
            assertContains(askG.stderr(), "TOCA_BUILD", "Gradle Parte A da aviso TOCA_BUILD");

            CliResult verG = runCli(home, "", Map.of(), "verificar", "--repo", "demo");
            assertTrue(verG.exitCode() != 0, "Gradle verificar debe salir != 0");
            assertContains((verG.stdout() + "\n" + verG.stderr()).toLowerCase(), "gradle", "Gradle mensaje claro");
        }

        // V13: BenchExecutor con BenchOracleRunner --empty -> SIN_TESTS, pasa=false, oraculo_tests=0
        {
            Path home = testDir.resolve("v13-home");
            Path repo = createBenchDemoRepo(testDir.resolve("v13-repo"));
            Files.writeString(repo.resolve("src/Calc.java"), "public final class Calc { public static int add(int a, int b) { return a + b; } }\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("tests"));
            Files.writeString(repo.resolve("tests/CalcAddTest.java"), """
                    public final class CalcAddTest {
                        public static void main(String[] args) {
                            if (Calc.add(2, 3) != 5) throw new AssertionError("add");
                        }
                    }
                    """, StandardCharsets.UTF_8);
            runSimple(repo, "git", "add", "src/Calc.java", "tests/CalcAddTest.java");
            runSimple(repo, "git", "commit", "-q", "-m", "add");
            String commitSha = runSimpleOut(repo, "git", "rev-parse", "HEAD").trim();

            setupFakeAgentHome(home, Map.of());
            assertExitZero(runCli(home, "", Map.of(), "repo", "add", "demo", repo.toString()), "V13 repo add");
            assertExitZero(runCli(home, "", Map.of(),
                    "bench", "new", "demo", "--from-commit", commitSha,
                    "--bench", "eval-v13", "--id", "t-empty",
                    "--oracle", oracleRunnerCmd("CalcAddTest")), "V13 bench new");

            Path taskFile = home.resolve("bench/eval-v13/t-empty/tarea.properties");
            Properties tp = loadProps(taskFile);
            tp.setProperty("oraculo.cmd", oracleRunnerCmd("--empty"));
            saveProps(taskFile, tp);

            CliResult benchRun = runCli(home, "", Map.of("FAKE_AGENT_MODE", "no_changes"),
                    "bench", "run", "eval-v13", "--model", "m", "--repeat", "1", "--label", "l1");
            assertExitZero(benchRun, "V13 bench run");
            Path jsonl = home.resolve("bench/eval-v13/runs/l1.jsonl");
            String line = Files.readAllLines(jsonl, StandardCharsets.UTF_8).get(0);
            assertContains(line, "\"pasa\":false", "V13 pasa=false: " + line);
            assertContains(line, "\"oraculo\":\"SIN_TESTS\"", "V13 oraculo=SIN_TESTS: " + line);
            assertContains(line, "\"oraculo_tests\":0", "V13 oraculo_tests=0: " + line);
        }
    }

    private static Path createContrato51Repo(Path repo) throws Exception {
        Files.createDirectories(repo.resolve("dir"));
        Files.writeString(repo.resolve(".gitignore"), "build/\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("a.txt"), "a base\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("b.txt"), "b base\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("c.txt"), "c base\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("dir/d.txt"), "d base\n", StandardCharsets.UTF_8);
        gitExec(repo, "init");
        gitExec(repo, "config", "user.email", "u@local");
        gitExec(repo, "config", "user.name", "User");
        gitExec(repo, "add", ".");
        gitExec(repo, "commit", "-m", "init");

        Files.writeString(repo.resolve("a.txt"), "a cambiado usuario\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("b.txt"), "b staged usuario\n", StandardCharsets.UTF_8);
        gitExec(repo, "add", "b.txt");
        Files.deleteIfExists(repo.resolve("c.txt"));
        byte[] bin = new byte[1024 * 1024];
        new java.util.Random(42L).nextBytes(bin);
        Files.write(repo.resolve("nuevo-usuario.bin"), bin);
        Files.createDirectories(repo.resolve("con espacio"));
        Files.writeString(repo.resolve("con espacio/ñ.txt"), "hola ñ\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("build"));
        Files.write(repo.resolve("build/x.class"), new byte[]{1, 2, 3, 4});
        return repo;
    }

    private static String snapshotEstado51(Path repo) throws Exception {
        StringBuilder sb = new StringBuilder();
        String status = gitOutput(repo, "-c", "core.quotepath=false", "status", "--porcelain=v1", "-z", "-uall");
        sb.append("STATUS=").append(java.util.Base64.getEncoder().encodeToString(
                status.getBytes(StandardCharsets.UTF_8))).append('\n');

        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        List<Path> files;
        try (var walk = Files.walk(repo)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        }
        for (Path f : files) {
            String rel = repo.relativize(f).toString().replace('\\', '/');
            if (rel.equals(".git") || rel.startsWith(".git/") || rel.startsWith("build/")) {
                continue;
            }
            byte[] bytes = Files.readAllBytes(f);
            String hex = java.util.HexFormat.of().formatHex(md.digest(bytes));
            sb.append(rel).append('=').append(hex).append('\n');
        }
        return sb.toString();
    }

    private static void gitExec(Path repo, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(repo.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " fallo: " + out);
        }
    }

    private static String gitOutput(Path repo, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(repo.toFile()).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " exit=" + code);
        }
        return out;
    }

    private static void assertExitZero(CliResult res, String label) {
        if (res.exitCode() != 0) {
            throw new AssertionError(label + " salió con " + res.exitCode()
                    + "\nSTDOUT:\n" + res.stdout()
                    + "\nSTDERR:\n" + res.stderr());
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | esperado=" + expected + " actual=" + actual);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertContains(String haystack, String needle, String msg) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError(msg + " | no contiene '" + needle + "' en:\n" + haystack);
        }
    }

    private static void assertNotContains(String haystack, String needle, String msg) {
        if (haystack != null && haystack.contains(needle)) {
            throw new AssertionError(msg + " | no debía contener '" + needle + "' en:\n" + haystack);
        }
    }

    private static void copyTree(Path src, Path dst) throws IOException {
        try (Stream<Path> walk = Files.walk(src)) {
            for (Path source : walk.toList()) {
                Path target = dst.resolve(src.relativize(source));
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target);
                }
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }
}
