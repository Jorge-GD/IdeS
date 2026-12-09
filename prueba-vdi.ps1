# IdeFalso - La prueba real en el trabajo (VDI Windows con Maven, Copilot y gh reales)
#
# Una orden, una vez, y un informe que se puede pegar:
#   powershell -NoProfile -ExecutionPolicy Bypass -File prueba-vdi.ps1 -Modelo <modelo> [-TopeCreditos 10] [-PrNumero <n> -PrRepo <dueno/repo>] [-SonarExcel <ruta.xlsx>] [-Revision]
#
# Opciones:
#   -Modelo <modelo>        Modelo de Copilot. Siempre explicito: nunca se llama con --model auto.
#   -ModeloRevision <m>     Modelo de la revision (-Revision). Por defecto, el de -Modelo.
#   -TopeCreditos <n>       Tope total de creditos de Copilot (por defecto 10; punto o coma decimal; 1 o mas).
#                           Cada llamada lleva --max-ai-credits; el informe suma lo gastado y, al llegar al tope,
#                           no hay mas llamadas. Tambien las del chat de la ventana (PV8): su envoltorio de copilot
#                           rechaza --model auto y se niega a lanzar una llamada que pase del tope total.
#   -PrNumero <n> -PrRepo <dueno/repo>
#                           Lee los checks de una PR que ya existe (gh solo en lectura) y los compara con
#                           'gh pr checks'. El script no crea ninguna PR: la primera PR en borrador se prueba a mano.
#   -SonarExcel <ruta>      Carga ese informe de Sonar (.xlsx) y da filas, ficheros y fecha. No copia nada al informe.
#   -Revision               Prueba la revision antes del push (solo si este codigo trae 'ide revisar').
#   -SkipCopilot            Sin llamadas al modelo: el resto de la prueba se hace igual.
#   -SinVentana             No abre la ventana en el navegador (la ventana es la fila PV8).
#   -JavaHome <ruta>        JDK que usa Maven en el repo de juguete (p. ej. JDK 8/11/21).
#   -IdeJavaHome <ruta>     JDK 25 con el que corre IdeFalso (o IDEFALSO_JAVA_HOME).
#   -BuildTask <tarea>      Tarea de los dos builds simultaneos (por defecto: compile; 'build' usa mvn -o).
#   -OutputReport <ruta>    Ruta del informe de texto (una ruta relativa cuelga de la carpeta .test-home del script).
#
# Que toca este script:
#   - Nunca toca tu repo real: ni lo recibe. Trabaja en una copia del repo de juguete (tests/fixtures/vdi-maven)
#     en .test-home/vdi-run-... con un remoto local (git clone --bare). El 'push' va a ese remoto, nunca a otro.
#   - Registra la copia en un IDEFALSO_HOME propio, sin tocar ~/.idefalso.
#   - Gasta como mucho -TopeCreditos creditos de Copilot: una sonda, un 'ask' de solo lectura y un arreglo con el
#     test que decide (mas la revision con -Revision). Nunca --model auto. Sin -SkipCopilot, necesita -Modelo.
#   - gh va por un envoltorio que solo deja leer ('pr view', 'pr checks', 'run view', 'auth status'). Nunca crea
#     una PR, nunca la junta ni la marca lista. Ningun texto del agente lanza commit, push ni PR.
#   - Lee configuracion del sistema (git config y claves de registro HKLM/HKCU en Windows, solo lectura).
#   - Comprueba Maven/OpenRewrite en una carpeta vacia (sin pom.xml), descargando en ~/.m2
#     org.openrewrite.maven:rewrite-maven-plugin:6.46.1 y org.openrewrite.recipe:rewrite-migrate-java:3.42.1.
#   - Solo mata procesos que ha lanzado el.
#   - El informe sale redactado por principio: nunca lleva texto de fuera (lo que dicen gh, ide sonar, Maven o
#     Copilot se ve en la consola, no en el informe), ni el nombre del Excel. Rutas: <clon>, <jdk>, %USERPROFILE% y
#     <ruta>; remotos: <remoto>; servidores: <host>. Una fila SI, NO u OMITIDO por cada PV y los creditos totales.
#   - No usa el entorno de git del usuario (GIT_DIR, GIT_WORK_TREE, GIT_CONFIG*...): lo quita al empezar.
#   - Sale con 1 si alguna fila es NO (o un paso se rompe); con 0 si todas son SI u OMITIDO.
#   - Con la ventana abierta espera un Intro (tambien con la entrada redirigida) y al cerrarla suma lo que gasto.

param(
    [string]$Modelo = "",
    [string]$ModeloRevision = "",
    [string]$TopeCreditos = "10",
    [int]$PrNumero = 0,
    [string]$PrRepo = "",
    [string]$SonarExcel = "",
    [switch]$Revision,
    [switch]$SkipCopilot,
    [switch]$SinVentana,
    [string]$JavaHome = "",
    [string]$IdeJavaHome = "",
    [string]$BuildTask = "compile",
    [string]$OutputReport = ""
)

$ErrorActionPreference = "Stop"

function Stop-Validacion([string]$Mensaje) {
    [Console]::Error.WriteLine("prueba-vdi.ps1: " + $Mensaje)
    exit 2
}

# El tope de creditos: un numero de 1 o mas con punto o coma decimal. NaN, Infinity, negativos, 0 y lo que no sea un numero se rechazan.
function ConvertTo-Tope([string]$Texto) {
    if ($null -eq $Texto) {
        return $null
    }
    $t = $Texto.Trim()
    if ($t -notmatch '^\d+(?:[.,]\d+)?$') {
        return $null
    }
    $v = [double]::Parse($t.Replace(',', '.'), [System.Globalization.NumberStyles]::Float, [System.Globalization.CultureInfo]::InvariantCulture)
    if ([double]::IsNaN($v) -or [double]::IsInfinity($v) -or $v -lt 1) {
        return $null
    }
    return $v
}

# Los parametros mal puestos paran antes de crear nada y antes de gastar nada.
if (-not $SkipCopilot -and [string]::IsNullOrWhiteSpace($Modelo)) {
    Stop-Validacion "falta -Modelo <modelo>: la prueba nunca llama a Copilot sin un modelo explicito (o usa -SkipCopilot)."
}
foreach ($m in @($Modelo, $ModeloRevision)) {
    if ([string]::IsNullOrWhiteSpace($m)) {
        continue
    }
    if ($m.Trim() -ieq "auto") {
        Stop-Validacion "-Modelo auto no vale: la prueba necesita un modelo explicito, no 'auto'."
    }
    if ($m -notmatch '^[A-Za-z0-9._:/-]+$') {
        Stop-Validacion "el nombre del modelo ('$m') solo puede llevar letras, cifras y . _ : / -"
    }
}
$Tope = ConvertTo-Tope $TopeCreditos
if ($null -eq $Tope) {
    Stop-Validacion "-TopeCreditos debe ser un numero de 1 o mas, con punto o coma decimal (llegaste con '$TopeCreditos')."
}
if ($PrNumero -lt 0) {
    Stop-Validacion "-PrNumero debe ser un numero de PR positivo."
}
if ($PrNumero -gt 0 -and [string]::IsNullOrWhiteSpace($PrRepo)) {
    Stop-Validacion "con -PrNumero hace falta -PrRepo <dueno/repo>: gh se llama siempre con -R y nunca sobre el repo de la carpeta."
}
if (-not [string]::IsNullOrWhiteSpace($PrRepo) -and $PrRepo -notmatch '^([A-Za-z0-9.-]+/)?[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$') {
    Stop-Validacion "-PrRepo debe tener la forma dueno/repo."
}
if ($BuildTask -notmatch '^[A-Za-z0-9._-]+$') {
    Stop-Validacion "-BuildTask solo puede llevar letras, cifras y . _ -"
}
if (-not [string]::IsNullOrWhiteSpace($SonarExcel) -and -not (Test-Path -LiteralPath $SonarExcel -PathType Leaf)) {
    Stop-Validacion "-SonarExcel no apunta a un fichero que exista."
}

# El entorno de git del usuario no puede desviar ninguna orden de la prueba (ni las de IdeFalso, que hereda este entorno)
# hacia otro repo ni otra configuracion: se quita aqui, antes de crear nada.
foreach ($gitVar in @(Get-ChildItem -Path Env: | Where-Object { $_.Name -match '^GIT_(DIR|WORK_TREE|INDEX_FILE|OBJECT_DIRECTORY|ALTERNATE_OBJECT_DIRECTORIES|COMMON_DIR|NAMESPACE|PREFIX|CEILING_DIRECTORIES|TEMPLATE_DIR|CONFIG.*|AUTHOR_.*|COMMITTER_.*)$' })) {
    Remove-Item -LiteralPath ("Env:" + $gitVar.Name) -ErrorAction SilentlyContinue
}

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$IdePs1 = Join-Path $ScriptDir "ide.ps1"
if ($PSVersionTable.PSEdition -eq "Core") {
    $ShellExe = (Get-Command pwsh).Source
} else {
    $ShellExe = (Get-Command powershell).Source
}

$PrevIdeJavaHome = $env:IDEFALSO_JAVA_HOME
if (-not [string]::IsNullOrWhiteSpace($IdeJavaHome)) {
    if (-not (Test-Path $IdeJavaHome -PathType Container)) {
        Stop-Validacion "no existe la carpeta de -IdeJavaHome: $IdeJavaHome"
    }
    $env:IDEFALSO_JAVA_HOME = (Resolve-Path $IdeJavaHome).Path
}

function Test-CopilotHelpFlags([string]$HelpText) {
    $defaultFlags = @(
        "-s",
        "--no-ask-user",
        "--no-auto-update",
        "--deny-tool=write",
        "--deny-tool=shell",
        "--deny-tool=memory",
        "--deny-tool=url",
        "--disable-builtin-mcps",
        "--allow-tool=write"
    )
    $missing = New-Object System.Collections.Generic.List[string]
    $safeHelp = if ($null -eq $HelpText) { "" } else { $HelpText }
    foreach ($flag in $defaultFlags) {
        $opt = ($flag -split '=', 2)[0]
        $pattern = "(?m)(?:^|[\s,])" + [regex]::Escape($opt) + "(?=$|[\s,=\[])"
        if ($safeHelp -notmatch $pattern) {
            $missing.Add("FALTA ${flag}: qu$([char]0xED)talo de agent.args.* en config.properties")
        }
    }
    return @($missing.ToArray())
}

function Parse-CopilotPlanJsonl([string[]]$Lines) {
    $availableModels = "no sale"
    $chosenModel = "no sale"
    $nanoAiu = "no sale"
    $credits = "no sale"
    $premiumRequests = "no sale"

    if ($null -ne $Lines) {
        foreach ($rawLine in $Lines) {
            if ([string]::IsNullOrWhiteSpace($rawLine)) {
                continue
            }
            $ev = $null
            try {
                $ev = $rawLine | ConvertFrom-Json
            } catch {
                continue
            }
            if ($null -eq $ev) {
                continue
            }
            $evType = [string]$ev.type
            if ($evType -eq "session.auto_mode_resolved") {
                $d = if ($null -ne $ev.data) { $ev.data } else { $ev }
                if ($null -ne $d.availableModels) {
                    $modelsArr = @($d.availableModels | ForEach-Object { [string]$_ } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
                    if ($modelsArr.Count -gt 0) {
                        $availableModels = ($modelsArr -join ", ")
                    }
                }
                if (-not [string]::IsNullOrWhiteSpace([string]$d.chosenModel)) {
                    $chosenModel = [string]$d.chosenModel
                }
            } elseif ($evType -eq "session.usage_checkpoint") {
                $d = if ($null -ne $ev.data) { $ev.data } else { $ev }
                if ($null -ne $d.totalNanoAiu) {
                    $numVal = 0.0
                    if ([double]::TryParse([string]$d.totalNanoAiu, [System.Globalization.NumberStyles]::Float, [System.Globalization.CultureInfo]::InvariantCulture, [ref]$numVal)) {
                        $nanoAiu = [string]$d.totalNanoAiu
                        $credits = ($numVal / 1e9).ToString("0.###", [System.Globalization.CultureInfo]::InvariantCulture)
                    }
                }
            } elseif ($evType -eq "result") {
                $u = if ($null -ne $ev.usage) { $ev.usage } elseif ($null -ne $ev.data -and $null -ne $ev.data.usage) { $ev.data.usage } else { $null }
                if ($null -ne $u -and $null -ne $u.premiumRequests) {
                    $premiumRequests = [string]$u.premiumRequests
                }
            }
        }
    }

    return [pscustomobject]@{
        AvailableModels = $availableModels
        ChosenModel     = $chosenModel
        NanoAiu         = $nanoAiu
        Credits         = $credits
        PremiumRequests = $premiumRequests
    }
}

function Classify-MavenOutcome([int]$ExitCode, [string]$LogText, [bool]$TimedOut = $false) {
    if ($TimedOut) {
        return "otro"
    }
    if ($ExitCode -eq 0) {
        return "ok"
    }
    $safe = if ($null -eq $LogText) { "" } else { $LogText }
    if ($safe -match '(?i)PKIX path building failed|unable to find valid certification path|SSLHandshakeException') {
        return "certificado"
    }
    if ($safe -match '(?i)(?<![\w.])407(?![\w.])|Proxy Authentication Required') {
        return "proxy"
    }
    if ($safe -match '(?i)UnknownHostException|connect timed out|Connection timed out|Network is unreachable|No route to host|Connection refused') {
        return "sin red"
    }
    if ($safe -match "(?i)Could not find artifact|Failure to find|Couldn't resolve artifact|Could not resolve (?:artifact|dependencies)|The following artifacts could not be resolved|Could not transfer artifact|(?:status code|Return code is):\s*404\b") {
        return "no est$([char]0xE1)"
    }
    return "otro"
}

function Get-MavenOutcomeAdvice([string]$Category) {
    if ($Category -eq "certificado") {
        return "Maven no conf$([char]0xED)a en el certificado de la red de la empresa. No es un fallo de IdeFalso."
    }
    if ($Category -eq "proxy") {
        return "Maven requiere autenticacion de proxy (407). Revisa <proxies> en ~/.m2/settings.xml."
    }
    if ($Category -eq "sin red") {
        return "Maven no llega a ningun repositorio (sin red)."
    }
    if ($Category -eq ("no est$([char]0xE1)")) {
        return "El repositorio configurado no tiene el artefacto solicitado."
    }
    return ""
}

function Get-RegistryPolicyValueNames([string]$RegPath, [string]$Prefix = "", [int]$Depth = 1) {
    if ($IsLinux -or $IsMacOS) {
        return @()
    }
    if ($Depth -gt 4) {
        return @()
    }
    if (-not (Test-Path $RegPath)) {
        return @()
    }
    $key = Get-Item -Path $RegPath -ErrorAction SilentlyContinue
    if ($null -eq $key) {
        return @()
    }
    $names = New-Object System.Collections.Generic.List[string]
    try {
        foreach ($vn in $key.GetValueNames()) {
            $label = if ([string]::IsNullOrEmpty($vn)) { "(predeterminado)" } else { $vn }
            $names.Add("$Prefix$label")
        }
        foreach ($sub in $key.GetSubKeyNames()) {
            $subPath = Join-Path $RegPath $sub
            foreach ($childName in (Get-RegistryPolicyValueNames -RegPath $subPath -Prefix "$Prefix$sub." -Depth ($Depth + 1))) {
                $names.Add($childName)
            }
        }
    } finally {
        if ($key -is [System.IDisposable]) {
            $key.Dispose()
        }
    }
    return @($names.ToArray())
}

# El informe no lleva texto de fuera: de lo que se conoce (el clon, el JDK, el perfil) pone una marca exacta; el resto
# (rutas, remotos, servidores, correos, URLs, usuario, equipo, dominio y nombres de repo) lo quita por forma.
function Redact-VdiReport(
    [string]$Text,
    [string]$UserName = $env:USERNAME,
    [string]$ComputerName = $env:COMPUTERNAME,
    [string]$UserDomain = $env:USERDOMAIN,
    [string]$UserProfile = $env:USERPROFILE,
    [string[]]$ExtraNames = @(),
    [string]$ClonPath = "",
    [string]$JdkPath = ""
) {
    if ([string]::IsNullOrEmpty($Text)) {
        return $Text
    }
    $ic = [System.Text.RegularExpressions.RegexOptions]::IgnoreCase
    $out = $Text

    # 1. Rutas que se conocen, exactas y antes de cualquier regex (con espacios tambien): la mas larga primero,
    #    porque el clon puede estar dentro del perfil. Con barras de las dos formas y con las barras dobladas del JSON.
    $conocidas = New-Object System.Collections.Generic.List[object]
    foreach ($par in @(@($ClonPath, '<clon>'), @($JdkPath, '<jdk>'), @($UserProfile, '%USERPROFILE%'))) {
        $ruta = [string]$par[0]
        if ([string]::IsNullOrWhiteSpace($ruta)) {
            continue
        }
        $ruta = $ruta.Trim().TrimEnd('\', '/')
        if ($ruta.Length -lt 3) {
            continue
        }
        $conocidas.Add([pscustomobject]@{ Ruta = $ruta; Marca = [string]$par[1] })
    }
    foreach ($c in @($conocidas | Sort-Object { $_.Ruta.Length } -Descending)) {
        $variantes = @($c.Ruta, $c.Ruta.Replace('\', '/'), $c.Ruta.Replace('/', '\'), $c.Ruta.Replace('\', '\\')) | Select-Object -Unique
        foreach ($v in @($variantes | Sort-Object { $_.Length } -Descending)) {
            $out = [regex]::Replace($out, [regex]::Escape($v) + '(?![A-Za-z0-9])', $c.Marca, $ic)
        }
    }
    $out = [regex]::Replace($out, '(?i)(?<![A-Za-z0-9])[A-Z]:[\\/]+Users[\\/]+[^\\/\s"''<>|:*?]+', '%USERPROFILE%')

    # 2. Remotos (ssh://, git://, file://, git@host:dueno/repo.git), correos, URLs web (salvo la de la ventana local) y el
    #    token de la ventana.
    $out = [regex]::Replace($out, '(?i)\b(?:ssh|git|file|git\+ssh|ssh\+git)://[^\s"''<>)]+', '<remoto>')
    $out = [regex]::Replace($out, '(?<![\w.%+\-])[\w.\-]+@[\w.\-]+:(?![\\/]{2})[^\s"''<>)]+', '<remoto>')
    $out = [regex]::Replace($out, '[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)+', '<redactado>')
    $out = [regex]::Replace($out, '(?i)\bhttps?://(?!(?:127\.0\.0\.1|localhost)(?:[:/]|$))[^\s"''<>)]+', '<url>')
    $out = [regex]::Replace($out, '(?i)(token=)[0-9a-f]+', '${1}<oculto>')

    # 3. Cualquier otra ruta absoluta: de unidad o UNC. Las carpetas de en medio pueden llevar espacios; la ultima, no.
    $carpeta = '[^\\/:*?"<>|\r\n]+'
    $out = [regex]::Replace($out, '(?<![A-Za-z0-9<])[A-Za-z]:[\\/](?:' + $carpeta + '[\\/])*[^\\/:*?"<>|\s]*', '<ruta>')
    $out = [regex]::Replace($out, '(?<![\\\w])\\\\[^\\/:*?"<>|\s]+(?:[\\/](?:' + $carpeta + '[\\/])*[^\\/:*?"<>|\s]*)?', '<ruta>')

    # 3b. Un nombre de Excel (hasta tres palabras antes de la extension, con espacios): no se puede conocer, se quita por forma.
    $out = [regex]::Replace($out, '(?i)(?:[^\s:;,"''<>|*?\\/]+ ){0,3}[^\s:;,"''<>|*?\\/]+\.xls[xmb]?(?![\w])', '<excel>')

    # 4. Un servidor suelto (un error de gh, por ejemplo): tres etiquetas o mas con un final que no sea de fichero, o dos
    #    con un final de red conocido. Los ficheros (pom.xml, prueba-vdi.ps1) y las versiones (2.91.0) no se tocan.
    $ficheros = 'java|xml|txt|json|jar|class|properties|md|log|out|err|cmd|bat|exe|ps1|sh|xlsx|xls|yml|yaml|html|css|js|zip|gz|lock|sql|csv|tmp|bak|git|ini|cfg|conf'
    $redes = 'com|net|org|io|dev|local|lan|corp|internal|intranet|example|test|es|eu|gov|edu|int|cloud|app'
    $out = [regex]::Replace($out, '(?i)(?<![\w.\-@/\\%<])(?:[a-z][a-z0-9\-]*\.){2,}(?!(?:' + $ficheros + ')\b)[a-z]{2,24}(?![\w\-]|\.\w)', '<host>')
    $out = [regex]::Replace($out, '(?i)(?<![\w.\-@/\\%<])[a-z][a-z0-9\-]*\.(?:' + $redes + ')(?![\w\-]|\.\w)', '<host>')

    # 5. Nombres: usuario, equipo, dominio y lo que se pase (el repo de la PR...). Los de 5 letras o mas se quitan en
    #    cualquier sitio (jperez2, xjperez); los cortos, solo si no van pegados a una letra.
    $nameSet = New-Object System.Collections.Generic.HashSet[string]([System.StringComparer]::OrdinalIgnoreCase)
    foreach ($raw in (@($UserName, $ComputerName, $UserDomain) + @($ExtraNames))) {
        if ([string]::IsNullOrWhiteSpace($raw)) {
            continue
        }
        $clean = $raw.Trim().TrimStart('\')
        if ($clean.Length -ge 2) {
            $null = $nameSet.Add($clean)
        }
        if ($clean.Contains('.')) {
            $short = ($clean -split '\.', 2)[0]
            if ($short.Length -ge 2) {
                $null = $nameSet.Add($short)
            }
        }
        if ($clean -match '\s') {
            foreach ($parte in ($clean -split '\s+')) {
                if ($parte.Length -ge 3) {
                    $null = $nameSet.Add($parte)
                }
            }
        }
    }
    $sortedNames = @($nameSet | Sort-Object { $_.Length } -Descending)
    foreach ($n in $sortedNames) {
        $pat = if ($n.Length -ge 5) { [regex]::Escape($n) } else { '(?<![A-Za-z])' + [regex]::Escape($n) + '(?![A-Za-z])' }
        $out = [regex]::Replace($out, $pat, '<redactado>', $ic)
    }
    return $out
}

function Format-WindowsArguments {
    param(
        [AllowEmptyString()]
        [AllowEmptyCollection()]
        [string[]]$Arguments
    )
    if ($null -eq $Arguments -or $Arguments.Count -eq 0) {
        return ""
    }
    $parts = New-Object System.Collections.Generic.List[string]
    foreach ($arg in $Arguments) {
        if ($null -eq $arg -or $arg.Length -eq 0) {
            $parts.Add('""')
            continue
        }
        if ($arg -notmatch '[\s"]') {
            $parts.Add($arg)
            continue
        }
        $sb = New-Object System.Text.StringBuilder
        $null = $sb.Append([char]'"')
        $backslashes = 0
        for ($i = 0; $i -lt $arg.Length; $i++) {
            $ch = $arg[$i]
            if ($ch -eq [char]'\') {
                $backslashes++
            } elseif ($ch -eq [char]'"') {
                if ($backslashes -gt 0) {
                    $null = $sb.Append([char]'\', $backslashes * 2)
                    $backslashes = 0
                }
                $null = $sb.Append('\"')
            } else {
                if ($backslashes -gt 0) {
                    $null = $sb.Append([char]'\', $backslashes)
                    $backslashes = 0
                }
                $null = $sb.Append($ch)
            }
        }
        if ($backslashes -gt 0) {
            $null = $sb.Append([char]'\', $backslashes * 2)
        }
        $null = $sb.Append([char]'"')
        $parts.Add($sb.ToString())
    }
    return ($parts -join ' ')
}

function Format-CmdBatchArguments {
    param(
        [string]$BatchPath,
        [AllowEmptyString()]
        [AllowEmptyCollection()]
        [string[]]$Arguments
    )
    $quotedExe = '"' + $BatchPath + '"'
    $argLine = Format-WindowsArguments $Arguments
    $inner = if ([string]::IsNullOrEmpty($argLine)) { $quotedExe } else { "$quotedExe $argLine" }
    return '/d /s /c "' + $inner + '"'
}

$script:Report = New-Object System.Collections.Generic.List[string]
$script:Pv = [ordered]@{}
foreach ($k in 1..8) {
    $script:Pv["PV$k"] = [pscustomobject]@{ Estado = "OMITIDO"; Detalle = "no se llego a esta prueba" }
}
$script:Llamadas = New-Object System.Collections.Generic.List[object]
$script:CreditosGastados = 0.0
$script:TopeAlcanzado = $false
$script:CopilotMotivo = ""
$script:Servidores = New-Object System.Collections.Generic.List[object]
$script:Abortado = ""
$script:Fallos = New-Object System.Collections.Generic.List[string]
$extraNames = New-Object System.Collections.Generic.List[string]
$ventana = $null
$script:ToyListo = $false
$script:ToyMotivo = "no se preparo el repo de juguete"
$script:ToyAceptable = $false
$script:SmokeFallo = ""
$script:VentanaCerrada = $false
$script:VentanaLlamadas = 0
$script:VentanaRechazadas = 0
$script:VentanaCreditos = 0.0

# Una linea del informe (tambien sale por la consola). Nada de lo que dicen gh, ide sonar, Maven o Copilot entra por aqui.
function Add-Line([string]$Text) {
    $script:Report.Add($Text)
    Write-Host $Text
}

# Detalle solo para la consola: lo que dijo la herramienta de fuera, para quien esta delante. No va al informe.
function Add-Consola([string]$Text) {
    Write-Host $Text
}

# El motivo de un fallo, apto para el informe: las aserciones traen un texto fijo; cualquier otra excepcion se resume por su
# tipo y su mensaje va solo a la consola.
function Get-MotivoSeguro($Err) {
    $msg = [string]$Err.Exception.Message
    if ($msg.StartsWith("ASERCION FALLIDA: ")) {
        return $msg.Substring(18)
    }
    Add-Consola ("    [detalle] " + $msg)
    return "error inesperado ($($Err.Exception.GetType().Name)); mira la consola"
}

# Un valor que sale de fuera (un modelo, una fecha) solo entra al informe si tiene forma de dato.
function Get-ValorSeguro([string]$Valor, [string]$Patron = '^[A-Za-z0-9 ._:/,+\-]{1,400}$') {
    if ($Valor -match $Patron) {
        return $Valor
    }
    return "no legible"
}

function Set-Pv([string]$Id, [string]$Estado, [string]$Detalle) {
    $script:Pv[$Id] = [pscustomobject]@{ Estado = $Estado; Detalle = $Detalle }
}

function Format-Num([double]$Value) {
    return $Value.ToString("0.###", [System.Globalization.CultureInfo]::InvariantCulture)
}

function Format-Minutos([long]$Ms) {
    return ([double]$Ms / 60000.0).ToString("0.0", [System.Globalization.CultureInfo]::InvariantCulture)
}

function Get-NormPath([string]$Path) {
    return ([System.IO.Path]::GetFullPath($Path)).TrimEnd('\', '/').Replace('\', '/').ToLowerInvariant()
}

# Una orden nativa (git, gh, mvn...) sin que su stderr rompa un $ErrorActionPreference = "Stop" en PowerShell 5.1.
function Invoke-Native([string]$Exe, [string[]]$NativeArgs) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $lines = @(& $Exe @NativeArgs 2>&1 | ForEach-Object { $_.ToString() })
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    return [pscustomobject]@{ ExitCode = $code; Lines = $lines; Output = ($lines -join "`n") }
}

# git de la prueba: sin los hooks del usuario (una carpeta vacia) y sin firmar commits, pase lo que pase en su configuracion.
function Invoke-Git([string[]]$GitArgs) {
    $seguro = @()
    if (-not [string]::IsNullOrWhiteSpace($script:NoHooksDir)) {
        $seguro = @("-c", "core.hooksPath=$($script:NoHooksDir)", "-c", "commit.gpgsign=false")
    }
    return (Invoke-Native "git" ($seguro + $GitArgs))
}

# Una orden de git que tiene que salir bien: si no, para el paso con un texto fijo y deja lo que dijo git en la consola.
function Invoke-GitOk([string[]]$GitArgs, [string]$De) {
    $r = Invoke-Git $GitArgs
    if ($r.ExitCode -ne 0) {
        $verbo = "?"
        for ($gi = 0; $gi -lt $GitArgs.Count; $gi++) {
            if ($GitArgs[$gi] -in @("-C", "-c", "--git-dir")) {
                $gi++
            } else {
                $verbo = $GitArgs[$gi]
                break
            }
        }
        Add-Consola ("    [detalle] " + $r.Output)
        throw "ASERCION FALLIDA: git $verbo $De termino con codigo $($r.ExitCode)"
    }
    return $r
}

# Cuanto se puede gastar en esta llamada: el menor entre el limite de su tipo y los creditos enteros que quedan.
# 0 quiere decir que ya no hay tope para llamar.
function Get-CapLlamada([int]$MaxPorLlamada) {
    $rest = $Tope - $script:CreditosGastados
    if ($rest -lt 1) {
        $script:TopeAlcanzado = $true
        return 0
    }
    return [int][math]::Min([math]::Floor($rest), $MaxPorLlamada)
}

# Apunta los creditos de una llamada al modelo. Si la salida no dice cuanto costo, cuenta el tope de esa llamada.
function Register-LlamadaModelo([string]$Que, [int]$Cap, [string[]]$Lines) {
    $p = Parse-CopilotPlanJsonl $Lines
    $cred = [double]$Cap
    $estimado = $true
    if ($p.Credits -ne "no sale") {
        $v = 0.0
        if ([double]::TryParse($p.Credits, [System.Globalization.NumberStyles]::Float, [System.Globalization.CultureInfo]::InvariantCulture, [ref]$v)) {
            $cred = $v
            $estimado = $false
        }
    }
    $script:CreditosGastados += $cred
    $script:Llamadas.Add([pscustomobject]@{ Que = $Que; Cap = $Cap; Creditos = $cred; Estimado = $estimado })
    if ($script:CreditosGastados -ge $Tope) {
        $script:TopeAlcanzado = $true
    }
    return $cred
}

function Update-Pv7 {
    if ($script:Llamadas.Count -eq 0) {
        $motivo7 = if ($SkipCopilot) { "con -SkipCopilot" } elseif (-not [string]::IsNullOrWhiteSpace($script:CopilotMotivo)) { $script:CopilotMotivo } else { "no hubo llamadas" }
        Set-Pv "PV7" "OMITIDO" "sin llamadas al modelo ($motivo7)"
    } else {
        $estimadas = @($script:Llamadas | Where-Object { $_.Estimado }).Count
        $nota = if ($estimadas -gt 0) { "; $estimadas sin coste legible, contadas al tope de su llamada" } else { "" }
        $topeTxt = if ($script:TopeAlcanzado) { "; TOPE alcanzado: no hay mas llamadas" } else { "" }
        $deVentana = @($script:Llamadas | Where-Object { $_.Que -eq "ventana" }).Count
        $ventanaTxt = if ($deVentana -gt 0) { " (con $deVentana de la ventana)" } else { "" }
        Set-Pv "PV7" "SI" "$($script:Llamadas.Count) llamada(s)$ventanaTxt, todas con --model $Modelo y --max-ai-credits; creditos $(Format-Num $script:CreditosGastados) de $(Format-Num $Tope)$nota$topeTxt"
    }
}

function Stop-ChildTree($Proc) {
    try {
        if ($IsLinux -or $IsMacOS) {
            $rawPids = & ps -o pid= --ppid $($Proc.Id) 2>$null
            foreach ($line in $rawPids) {
                $tp = ($line -as [string]).Trim()
                if ($tp -match '^\d+$') { Stop-Process -Id ([int]$tp) -Force -ErrorAction SilentlyContinue }
            }
        } else {
            $children = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($Proc.Id)" -ErrorAction SilentlyContinue
            foreach ($c in $children) { Stop-Process -Id $c.ProcessId -Force -ErrorAction SilentlyContinue }
        }
        if ($Proc -and -not $Proc.HasExited) {
            Stop-Process -Id $Proc.Id -Force -ErrorAction SilentlyContinue
        }
    } catch {}
}

try {
    if (-not [string]::IsNullOrWhiteSpace($env:IDEFALSO_JAVA_HOME)) {
        $ideBinDir = Join-Path $env:IDEFALSO_JAVA_HOME "bin"
        $candExe = Join-Path $ideBinDir "java.exe"
        $candBin = Join-Path $ideBinDir "java"
        if (Test-Path $candExe -PathType Leaf) {
            $IdeJavaExe = $candExe
        } elseif (Test-Path $candBin -PathType Leaf) {
            $IdeJavaExe = $candBin
        } else {
            [Console]::Error.WriteLine("IdeFalso necesita Java 25. No se encontr$([char]0xF3) java en IDEFALSO_JAVA_HOME ($ideBinDir). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.")
            exit 1
        }
    } else {
        $javaCmd = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if (-not $javaCmd) {
            [Console]::Error.WriteLine("IdeFalso necesita Java 25. No se encontr$([char]0xF3) java en el PATH. Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.")
            exit 1
        }
        $IdeJavaExe = $javaCmd.Source
    }

    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $verLines = & $IdeJavaExe -version 2>&1 | ForEach-Object { $_.ToString() }
    } finally {
        $ErrorActionPreference = $prevEap
    }
    $verText = ($verLines -join "`n")
    $verStr = ""
    if ($verText -match 'version\s+"([^"]+)"') {
        $verStr = $Matches[1]
    } elseif ($verText -match '"([^"]+)"') {
        $verStr = $Matches[1]
    }
    $IdeJavaMajor = 0
    $verLabel = "desconocida"
    if ($verStr -match '^1\.(\d+)') {
        $IdeJavaMajor = [int]$Matches[1]
        $verLabel = $Matches[1]
    } elseif ($verStr -match '^(\d+)') {
        $IdeJavaMajor = [int]$Matches[1]
        $verLabel = $Matches[1]
    }
    $IdeJavaVerLine = ($verLines | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -First 1)
    if ([string]::IsNullOrWhiteSpace($IdeJavaVerLine)) {
        $IdeJavaVerLine = "version $verLabel"
    }
    if ($IdeJavaMajor -lt 25) {
        [Console]::Error.WriteLine("IdeFalso necesita Java 25. Est$([char]0xE1) usando $IdeJavaExe (versi$([char]0xF3)n $verLabel). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.")
        exit 1
    }

    $RunStamp = Get-Date -Format "yyyyMMdd-HHmmss"
    $TestHomeBase = Join-Path $ScriptDir ".test-home"
    $WorkRoot = Join-Path $TestHomeBase "vdi-run-$RunStamp"
    $HomeDir = Join-Path $WorkRoot "home"
    $SmokeRepo = Join-Path $WorkRoot "smoke-repo"
    $ToyDir = Join-Path $WorkRoot "vdi-maven"
    $RemoteDir = Join-Path $WorkRoot "remoto-vdi.git"
    $NoHooksDir = Join-Path $WorkRoot "sin-hooks"
    $ToyId = "vdi-demo"
    $ToyBranch = "feature/vdi-prueba"
    $ToyBase = "development"
    New-Item -ItemType Directory -Force -Path $HomeDir | Out-Null
    New-Item -ItemType Directory -Force -Path $SmokeRepo | Out-Null
    New-Item -ItemType Directory -Force -Path $NoHooksDir | Out-Null

    # Un -OutputReport relativo cuelga de la carpeta de salida del script, nunca de la carpeta desde donde se lanza (el repo del usuario).
    if ([string]::IsNullOrWhiteSpace($OutputReport)) {
        $OutputReport = Join-Path $TestHomeBase "informe-vdi-$RunStamp.txt"
    } elseif (-not [System.IO.Path]::IsPathRooted($OutputReport)) {
        $OutputReport = Join-Path $TestHomeBase $OutputReport
    }
    $RunWatch = [System.Diagnostics.Stopwatch]::StartNew()

    if ($PSVersionTable.PSVersion.Major -lt 6) {
        Add-Type -AssemblyName System.Net.Http
    }

    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $RevisionModelo = if ([string]::IsNullOrWhiteSpace($ModeloRevision)) { $Modelo } else { $ModeloRevision }

    function Invoke-IdeMeasured([string[]]$IdeArgs, [string]$WorkDir, [string]$Label) {
        $prevHome = $env:IDEFALSO_HOME
        $env:IDEFALSO_HOME = $HomeDir
        $stdoutFile = Join-Path $WorkRoot ("out-" + ($Label -replace '[^a-zA-Z0-9_-]', '_') + ".txt")
        $stderrFile = Join-Path $WorkRoot ("err-" + ($Label -replace '[^a-zA-Z0-9_-]', '_') + ".txt")

        $argLine = Format-WindowsArguments (@("-NoProfile", "-NonInteractive", "-File", $IdePs1) + $IdeArgs)
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $proc = Start-Process -FilePath $ShellExe -ArgumentList $argLine -WorkingDirectory $WorkDir `
            -RedirectStandardOutput $stdoutFile -RedirectStandardError $stderrFile -PassThru

        $peakSelfMb = 0.0
        $peakTreeMb = 0.0
        while (-not $proc.HasExited) {
            try {
                $proc.Refresh()
                $ws = [math]::Round($proc.WorkingSet64 / 1MB, 1)
                $pws = [math]::Round($proc.PeakWorkingSet64 / 1MB, 1)
                if ($pws -gt $peakSelfMb) { $peakSelfMb = $pws }
                $childSum = $ws
                $javaProcs = Get-Process -Name "java" -ErrorAction SilentlyContinue
                foreach ($jp in $javaProcs) {
                    $childSum += ($jp.WorkingSet64 / 1MB)
                }
                $childSum = [math]::Round($childSum, 1)
                if ($childSum -gt $peakTreeMb) { $peakTreeMb = $childSum }
            } catch {}
            Start-Sleep -Milliseconds 100
        }
        $proc.WaitForExit()
        $sw.Stop()
        $env:IDEFALSO_HOME = $prevHome

        $stdout = if (Test-Path $stdoutFile) { Get-Content -Raw -Path $stdoutFile -Encoding UTF8 } else { "" }
        $stderr = if (Test-Path $stderrFile) { Get-Content -Raw -Path $stderrFile -Encoding UTF8 } else { "" }
        if ($null -eq $stdout) { $stdout = "" }
        if ($null -eq $stderr) { $stderr = "" }
        return [pscustomobject]@{
            ExitCode   = $proc.ExitCode
            DurationMs = $sw.ElapsedMilliseconds
            PeakSelfMb = $peakSelfMb
            PeakTreeMb = $peakTreeMb
            Stdout     = $stdout
            Stderr     = $stderr
        }
    }

    function Invoke-HttpRaw([System.Net.Http.HttpClient]$Client, [string]$Method, [string]$Url,
            [hashtable]$Headers = @{}, [string]$Body = $null) {
        $req = New-Object System.Net.Http.HttpRequestMessage ([System.Net.Http.HttpMethod]::new($Method)), $Url
        foreach ($k in $Headers.Keys) {
            $null = $req.Headers.TryAddWithoutValidation($k, [string]$Headers[$k])
        }
        if ($null -ne $Body) {
            $req.Content = New-Object System.Net.Http.StringContent($Body, [System.Text.Encoding]::UTF8, "text/plain")
        }
        $resp = $Client.SendAsync($req).GetAwaiter().GetResult()
        $respBody = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        $setCookie = ""
        $vals = $null
        if ($resp.Headers.TryGetValues("Set-Cookie", [ref]$vals)) {
            $setCookie = ($vals -join "; ")
        }
        return [pscustomobject]@{
            Status    = [int]$resp.StatusCode
            Body      = $respBody
            SetCookie = $setCookie
            Headers   = $resp.Headers
        }
    }

    # $Msg es un texto fijo (va al informe); $Detalle, lo que dijo la herramienta de fuera, solo a la consola.
    function Assert-Cond([bool]$Cond, [string]$Msg, [string]$Detalle = "") {
        if (-not $Cond) {
            if (-not [string]::IsNullOrWhiteSpace($Detalle)) {
                Add-Consola ("    [detalle] " + $Detalle.Trim())
            }
            throw "ASERCION FALLIDA: $Msg"
        }
    }

    # El JSON que da ide --json; si no hay uno legible, para el paso con un texto fijo y deja lo recibido en la consola.
    function Read-IdeJson([string]$Texto, [string]$Que, [int]$Codigo) {
        $json = $null
        try {
            $json = $Texto | ConvertFrom-Json
        } catch {
            $json = $null
        }
        Assert-Cond ($null -ne $json) "$Que no dio un JSON legible (codigo $Codigo)" $Texto
        return $json
    }

    function Invoke-MavenGetProbe([string]$MvnExe, [string]$Coord, [string]$WorkDir, [int]$TimeoutSec, [string]$Label) {
        $outFile = Join-Path $WorkRoot ("mvn-" + $Label + ".out")
        $errFile = Join-Path $WorkRoot ("mvn-" + $Label + ".err")
        $mvnArgs = @("-B", "-U", "dependency:get", "-Dartifact=$Coord")
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        if ($MvnExe -match '\.(cmd|bat)$') {
            $cmdArgLine = Format-CmdBatchArguments -BatchPath $MvnExe -Arguments $mvnArgs
            $proc = Start-Process -FilePath "cmd.exe" -ArgumentList $cmdArgLine `
                -WorkingDirectory $WorkDir -RedirectStandardOutput $outFile -RedirectStandardError $errFile -PassThru
        } else {
            $mvnArgLine = Format-WindowsArguments $mvnArgs
            $proc = Start-Process -FilePath $MvnExe -ArgumentList $mvnArgLine `
                -WorkingDirectory $WorkDir -RedirectStandardOutput $outFile -RedirectStandardError $errFile -PassThru
        }
        $finished = $proc.WaitForExit($TimeoutSec * 1000)
        $timedOut = -not $finished
        if ($timedOut) {
            Stop-ChildTree $proc
        }
        $proc.WaitForExit()
        $sw.Stop()
        $outTxt = if (Test-Path $outFile) { Get-Content -Raw -Path $outFile -Encoding UTF8 } else { "" }
        $errTxt = if (Test-Path $errFile) { Get-Content -Raw -Path $errFile -Encoding UTF8 } else { "" }
        $exitCode = if ($timedOut) { 124 } else { [int]$proc.ExitCode }
        return [pscustomobject]@{
            ExitCode    = $exitCode
            TimedOut    = $timedOut
            DurationSec = [math]::Round($sw.Elapsed.TotalSeconds, 1)
            Output      = ($outTxt + "`n" + $errTxt)
        }
    }

    # Escribe config.properties del IDEFALSO_HOME propio: modelo explicito, tope de esta llamada, sin reintentos
    # (un reintento gastaria otra vez) y gh por el envoltorio de solo lectura. Con cap 0 el agente queda apagado.
    function Set-IdeConfig([int]$CapCreditos, [bool]$ConGuard = $false) {
        $lines = New-Object System.Collections.Generic.List[string]
        $lines.Add("agent.timeoutSec=600")
        $lines.Add("agent.retries=0")
        if ($CapCreditos -gt 0 -and -not $SkipCopilot) {
            if ($ConGuard) {
                $copilotLine = '"' + $ShellExe + '" -NoProfile -NonInteractive -File "' + $CopilotGuard + '"'
                $lines.Add("agent.command=" + $copilotLine.Replace("\", "\\"))
            }
            $lines.Add("agent.model=$Modelo")
            $lines.Add("agent.args.base=--no-ask-user --no-auto-update --output-format json --max-ai-credits $CapCreditos")
            $lines.Add("revision.model=$RevisionModelo")
            $lines.Add("revision.maxCredits=$CapCreditos")
        } else {
            $lines.Add("agent.command=idefalso-sin-copilot")
        }
        $ghLine = '"' + $ShellExe + '" -NoProfile -NonInteractive -File "' + $GhGuard + '"'
        $lines.Add("gh.command=" + $ghLine.Replace("\", "\\"))
        [System.IO.File]::WriteAllText((Join-Path $HomeDir "config.properties"), (($lines -join "`n") + "`n"), $utf8NoBom)
    }

    # gh por aqui solo lee: 'pr view', 'pr checks', 'run view' y 'auth status'. Pone el numero de la PR y -R a las dos
    # primeras y -R a la tercera. Sin -PrNumero no deja pasar ninguna.
    function Write-GhGuard([string]$Path, [int]$Numero, [string]$Repo) {
        $texto = @(
            '# Generado por prueba-vdi.ps1: gh solo en lectura, siempre sobre la PR y el repo indicados.',
            '$ErrorActionPreference = "Stop"',
            ('$n = "' + $(if ($Numero -gt 0) { [string]$Numero } else { "" }) + '"'),
            ('$repo = "' + $Repo + '"'),
            '$a = @($args)',
            'if ($a.Count -eq 1 -and $a[0] -eq "--version") { & gh --version; exit $LASTEXITCODE }',
            '$cmd = ""',
            'if ($a.Count -ge 2) { $cmd = $a[0] + " " + $a[1] }',
            '$permitido = ($cmd -eq "pr view" -or $cmd -eq "pr checks" -or $cmd -eq "run view" -or $cmd -eq "auth status")',
            'if (-not $permitido -or $n -eq "" -or $repo -eq "") {',
            '    [Console]::Error.WriteLine("gh-guard: orden no permitida (gh solo en lectura y con -PrNumero): " + $cmd)',
            '    exit 2',
            '}',
            '$rest = @()',
            'if ($a.Count -gt 2) { $rest = @($a[2..($a.Count - 1)]) }',
            'if ($cmd -eq "pr view" -or $cmd -eq "pr checks") { $nuevo = @($a[0], $a[1], $n) + $rest + @("-R", $repo) }',
            'elseif ($cmd -eq "run view") { $nuevo = @($a[0], $a[1]) + $rest + @("-R", $repo) }',
            'else { $nuevo = $a }',
            '& gh @nuevo',
            'exit $LASTEXITCODE'
        )
        [System.IO.File]::WriteAllText($Path, (($texto -join "`r`n") + "`r`n"), $utf8NoBom)
    }

    # El chat de la ventana llama a copilot por aqui: nunca sin --model o con --model auto, y nunca una llamada cuyo tope pase de
    # lo que queda del tope total. Cuenta en un fichero (el libro): cada llamada admitida reserva su tope (R), las rechazadas
    # se apuntan (X) y, si la salida dice cuanto costo, tambien (C). Al cerrar la ventana, la prueba suma el libro al total.
    function Write-CopilotGuard([string]$Path, [string]$CopilotExe, [double]$Antes, [double]$CapMax) {
        $ci = [System.Globalization.CultureInfo]::InvariantCulture
        $plantilla = @'
# Generado por prueba-vdi.ps1: copilot solo con un modelo explicito y dentro del tope total de creditos.
$ErrorActionPreference = "Stop"
$ci = [System.Globalization.CultureInfo]::InvariantCulture
$copilot = '@@COPILOT@@'
$libro = '@@LIBRO@@'
$tope = [double]::Parse('@@TOPE@@', $ci)
$antes = [double]::Parse('@@ANTES@@', $ci)
$capMax = [double]::Parse('@@CAPMAX@@', $ci)
$utf8 = New-Object System.Text.UTF8Encoding($false)
try { [Console]::OutputEncoding = $utf8 } catch {}
$a = @($args)

function Abre-Libro {
    for ($i = 0; $i -lt 100; $i++) {
        try {
            return [System.IO.File]::Open($libro, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
        } catch {
            Start-Sleep -Milliseconds 100
        }
    }
    return $null
}
function Escribe-Libro($Flujo, [string]$Linea) {
    $null = $Flujo.Seek(0, [System.IO.SeekOrigin]::End)
    $b = $utf8.GetBytes($Linea + "`n")
    $Flujo.Write($b, 0, $b.Length)
}
function Apunta([string]$Linea) {
    $fs = Abre-Libro
    if ($null -eq $fs) { return }
    try { Escribe-Libro $fs $Linea } finally { $fs.Dispose() }
}
function Rechaza([string]$Motivo) {
    Apunta ("X|" + $Motivo)
    [Console]::Error.WriteLine("copilot-guard: llamada rechazada: " + $Motivo)
    exit 2
}

$modelos = @()
$cap = ""
for ($i = 0; $i -lt $a.Count; $i++) {
    $x = [string]$a[$i]
    if ($x -eq "--model" -and $i + 1 -lt $a.Count) { $modelos += [string]$a[$i + 1] }
    elseif ($x -like "--model=*") { $modelos += $x.Substring(8) }
    elseif ($x -eq "--max-ai-credits" -and $i + 1 -lt $a.Count) { $cap = [string]$a[$i + 1] }
    elseif ($x -like "--max-ai-credits=*") { $cap = $x.Substring(17) }
}
if ($modelos.Count -eq 0) { Rechaza "sin --model explicito" }
foreach ($m in $modelos) {
    if ([string]::IsNullOrWhiteSpace($m) -or $m.Trim() -ieq "auto") { Rechaza "--model auto no vale: la prueba necesita un modelo explicito" }
}
$capV = 0.0
if (-not [double]::TryParse($cap, [System.Globalization.NumberStyles]::Float, $ci, [ref]$capV) -or $capV -lt 1 -or $capV -gt $capMax) {
    Rechaza "falta --max-ai-credits o pasa del tope de una llamada"
}

# Reservar el tope de esta llamada, con el libro bloqueado para que dos llamadas a la vez no se pisen
$id = [guid]::NewGuid().ToString("N").Substring(0, 8)
$motivo = ""
$fs = Abre-Libro
if ($null -eq $fs) {
    $motivo = "no se pudo abrir el libro de cuentas"
} else {
    try {
        $sr = New-Object System.IO.StreamReader($fs, $utf8, $false, 1024, $true)
        $texto = $sr.ReadToEnd()
        $reservado = 0.0
        foreach ($l in ($texto -split "`n")) {
            $p = $l.Trim().Split('|')
            $v = 0.0
            if ($p.Count -ge 3 -and $p[0] -eq 'R' -and [double]::TryParse($p[2], [System.Globalization.NumberStyles]::Float, $ci, [ref]$v)) { $reservado += $v }
        }
        if ($antes + $reservado + $capV -gt $tope + 0.000001) {
            $motivo = "el tope total de creditos no deja otra llamada de " + $capV.ToString("0.###", $ci) + " (ya hay " + ($antes + $reservado).ToString("0.###", $ci) + " de " + $tope.ToString("0.###", $ci) + ")"
        } else {
            Escribe-Libro $fs ("R|" + $id + "|" + $capV.ToString("R", $ci))
        }
    } finally {
        $fs.Dispose()
    }
}
if ($motivo -ne "") { Rechaza $motivo }

$script:nano = 0.0
& $copilot @a | ForEach-Object {
    $linea = [string]$_
    if ($linea -match '"totalNanoAiu"\s*:\s*(\d+)') { $script:nano = [double]::Parse($Matches[1], $ci) }
    $linea
}
$codigo = $LASTEXITCODE
if ($script:nano -gt 0) { Apunta ("C|" + $id + "|" + ($script:nano / 1e9).ToString("R", $ci)) }
exit $codigo
'@
        $texto = $plantilla.Replace('@@COPILOT@@', $CopilotExe.Replace("'", "''")).Replace('@@LIBRO@@', $CopilotLibro.Replace("'", "''"))
        $texto = $texto.Replace('@@TOPE@@', $Tope.ToString("R", $ci)).Replace('@@ANTES@@', $Antes.ToString("R", $ci)).Replace('@@CAPMAX@@', $CapMax.ToString("R", $ci))
        [System.IO.File]::WriteAllText($Path, (($texto -split "\r?\n") -join "`r`n"), $utf8NoBom)
    }

    function Start-IdeServer([string]$Cwd, [bool]$Open, [string]$Etiqueta = "") {
        $tag = if (-not [string]::IsNullOrWhiteSpace($Etiqueta)) { $Etiqueta } elseif ($Open) { "abierto" } else { "http" }
        $srvOut = Join-Path $WorkRoot "serve-$tag.out"
        $srvErr = Join-Path $WorkRoot "serve-$tag.err"
        $serveArgs = @("-NoProfile", "-NonInteractive", "-File", $IdePs1, "serve")
        if ($Open) { $serveArgs += "--open" }
        $env:IDEFALSO_HOME = $HomeDir
        $serveArgLine = Format-WindowsArguments $serveArgs
        $proc = Start-Process -FilePath $ShellExe -ArgumentList $serveArgLine `
            -WorkingDirectory $Cwd -RedirectStandardOutput $srvOut -RedirectStandardError $srvErr -PassThru
        $srv = [pscustomobject]@{ Proc = $proc; Url = ""; Token = ""; Port = 0; Err = $srvErr }
        $script:Servidores.Add($srv)
        $deadline = [DateTime]::UtcNow.AddSeconds(20)
        while ([DateTime]::UtcNow -lt $deadline) {
            if ($proc.HasExited) {
                $errTxt = if (Test-Path $srvErr) { Get-Content -Raw -Path $srvErr } else { "" }
                Assert-Cond $false "ide serve termino antes de dar su direccion (codigo $($proc.ExitCode))" $errTxt
            }
            if (Test-Path $srvOut) {
                $txt = Get-Content -Raw -Path $srvOut -Encoding UTF8 -ErrorAction SilentlyContinue
                if ($txt -match 'http://127\.0\.0\.1:(\d+)/\?token=([0-9a-fA-F]+)') {
                    $srv.Port = [int]$Matches[1]
                    $srv.Url = "http://127.0.0.1:$($Matches[1])"
                    $srv.Token = $Matches[2]
                    break
                }
            }
            Start-Sleep -Milliseconds 100
        }
        Assert-Cond (-not [string]::IsNullOrWhiteSpace($srv.Url)) "Timeout esperando URL de ide serve"
        return $srv
    }

    function Stop-IdeServer($Srv) {
        Stop-ChildTree $Srv.Proc
    }

    # El repo de juguete: una copia de tests/fixtures/vdi-maven con git, un remoto local y una rama de trabajo.
    function New-ToyRepo {
        $fixture = Join-Path $ScriptDir "tests\fixtures\vdi-maven"
        Assert-Cond (Test-Path (Join-Path $fixture "pom.xml") -PathType Leaf) "falta el repo de juguete en tests/fixtures/vdi-maven (pom.xml)"
        $gitCmd = Get-Command git -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        Assert-Cond ($null -ne $gitCmd) "git no esta en el PATH"
        Copy-Item -LiteralPath $fixture -Destination $ToyDir -Recurse -Force
        $steps = @(
            @("-C", $ToyDir, "init", "-q"),
            @("-C", $ToyDir, "symbolic-ref", "HEAD", "refs/heads/$ToyBase"),
            @("-C", $ToyDir, "config", "user.email", "vdi@example.com"),
            @("-C", $ToyDir, "config", "user.name", "VDI Test"),
            @("-C", $ToyDir, "config", "commit.gpgsign", "false"),
            @("-C", $ToyDir, "config", "core.hooksPath", $NoHooksDir),
            @("-C", $ToyDir, "add", "--", "pom.xml", "src", ".gitignore", ".idefalso"),
            @("-C", $ToyDir, "commit", "-q", "-m", "repo de juguete de la prueba VDI"),
            @("clone", "--bare", "-q", $ToyDir, $RemoteDir),
            @("-C", $ToyDir, "remote", "add", "origin", $RemoteDir),
            @("-C", $ToyDir, "fetch", "-q", "origin"),
            @("-C", $ToyDir, "checkout", "-q", "-b", $ToyBranch)
        )
        foreach ($st in $steps) {
            $null = Invoke-GitOk $st "del repo de juguete"
        }
        # El remoto local tampoco corre los hooks del usuario
        $null = Invoke-GitOk @("--git-dir", $RemoteDir, "config", "core.hooksPath", $NoHooksDir) "del remoto local"
        [System.IO.File]::WriteAllText((Join-Path $ToyDir "NOTAS-VDI.txt"), "Prueba de la VDI`n", $utf8NoBom)
        $null = Invoke-GitOk @("-C", $ToyDir, "add", "--", "NOTAS-VDI.txt") "del repo de juguete"
        $null = Invoke-GitOk @("-C", $ToyDir, "commit", "-q", "-m", "notas de la prueba VDI") "del repo de juguete"
    }

    # Aceptar los cambios del agente, como el boton Aceptar de la ventana: la foto se cierra y el veredicto de esos cambios
    # deja de medirse. Sin esto, el commit cambia lo que ve el veredicto (VERDE) y el prepush lo da por desactualizado.
    # La orden no existe en la linea de ordenes: va por HTTP contra un servidor de un momento sobre la copia.
    function Invoke-AceptarCambios {
        $srvAcc = $null
        $clientAcc = $null
        try {
            $srvAcc = Start-IdeServer $ToyDir $false "aceptar"
            $handlerAcc = New-Object System.Net.Http.HttpClientHandler
            $handlerAcc.AllowAutoRedirect = $false
            $handlerAcc.UseCookies = $false
            $clientAcc = New-Object System.Net.Http.HttpClient($handlerAcc)
            $rEntra = Invoke-HttpRaw $clientAcc "GET" "$($srvAcc.Url)/?token=$($srvAcc.Token)"
            Assert-Cond ($rEntra.Status -eq 302) "el servidor de un momento no dejo entrar (HTTP $($rEntra.Status))"
            $cookieAcc = ($rEntra.SetCookie -split ';', 2)[0].Trim()
            $rAcepta = Invoke-HttpRaw $clientAcc "POST" "$($srvAcc.Url)/api/git/accept?repo=$ToyId" @{ Cookie = $cookieAcc; Origin = $srvAcc.Url } ""
            Assert-Cond ($rAcepta.Status -eq 200) "aceptar los cambios del agente termino con HTTP $($rAcepta.Status)" $rAcepta.Body
        } finally {
            if ($null -ne $clientAcc) { $clientAcc.Dispose() }
            if ($null -ne $srvAcc) { Stop-IdeServer $srvAcc }
        }
    }

    # El commit del arreglo, con ide commit y los ficheros cambiados uno a uno.
    function Save-ToyCommit {
        $porcelain = (Invoke-Git @("-C", $ToyDir, "status", "--porcelain", "--untracked-files=all")).Output
        $cambiados = @(($porcelain -split "\r?\n") | Where-Object { $_.Length -gt 3 } | ForEach-Object { $_.Substring(3).Trim().Trim('"') })
        if ($cambiados.Count -eq 0) {
            return "sin cambios que subir"
        }
        $comRes = Invoke-IdeMeasured (@("commit", $ToyId, "-m", "PV: arreglo de la prueba VDI") + $cambiados) $ScriptDir "commit"
        Assert-Cond ($comRes.ExitCode -eq 0) "ide commit termino con codigo $($comRes.ExitCode)" ($comRes.Stderr + " " + $comRes.Stdout)
        return "commit de $($cambiados.Count) fichero(s) cambiados hecho"
    }

    function Get-BucketCounts([string[]]$Buckets) {
        $c = [ordered]@{ pass = 0; fail = 0; pending = 0; skipping = 0; cancel = 0; otro = 0 }
        foreach ($b in $Buckets) {
            $key = ([string]$b).ToLowerInvariant()
            if ($c.Contains($key)) { $c[$key] = $c[$key] + 1 } else { $c["otro"] = $c["otro"] + 1 }
        }
        return $c
    }

    function Format-BucketCounts($Counts) {
        return (($Counts.Keys | ForEach-Object { "$_=$($Counts[$_])" }) -join " ")
    }

    $GhGuard = Join-Path $WorkRoot "gh-guard.ps1"
    $CopilotGuard = Join-Path $WorkRoot "copilot-guard.ps1"
    $CopilotLibro = Join-Path $WorkRoot "copilot-ventana.txt"
    Write-GhGuard $GhGuard $PrNumero $PrRepo
    Set-IdeConfig 0

    if (-not [string]::IsNullOrWhiteSpace($PrRepo)) {
        $extraNames.Add($PrRepo)
        foreach ($part in ($PrRepo -split '/')) { $extraNames.Add($part) }
    }

    Add-Line "=== IdeFalso - Informe de prueba VDI ($RunStamp) ==="
    Add-Line "Java IdeFalso: $IdeJavaExe | $(Get-ValorSeguro $IdeJavaVerLine '^[A-Za-z0-9 ._:/,+()"\-]{1,200}$')"
    Add-Line "SO: $([System.Environment]::OSVersion.VersionString) | PowerShell: $($PSVersionTable.PSVersion)"
    Add-Line "Repo de la prueba: copia de tests/fixtures/vdi-maven (id=$ToyId); tu repo real no se toca"
    Add-Line "IDEFALSO_HOME aislado: $HomeDir"
    $modeloTxt = if ($SkipCopilot) { "sin llamadas (-SkipCopilot)" } else { $Modelo }
    Add-Line "Modelo: $modeloTxt | tope total: $(Format-Num $Tope) creditos"
    Add-Line ""

    # PV1. El codigo de IdeFalso que hay en la VDI: el commit del clon
    try {
        $top = Invoke-Git @("-C", $ScriptDir, "rev-parse", "--show-toplevel")
        $esClon = ($top.ExitCode -eq 0) -and ((Get-NormPath $top.Output.Trim()) -eq (Get-NormPath $ScriptDir))
        if ($esClon) {
            $hash = (Invoke-Git @("-C", $ScriptDir, "rev-parse", "--short", "HEAD")).Output.Trim()
            $sucio = (Invoke-Git @("-C", $ScriptDir, "status", "--porcelain", "--untracked-files=no")).Output.Trim()
            $sufijo = if ([string]::IsNullOrWhiteSpace($sucio)) { "" } else { " (con cambios sin commit en ficheros seguidos)" }
            Set-Pv "PV1" "SI" "el codigo es el del commit $hash$sufijo"
        } else {
            Set-Pv "PV1" "NO" "la carpeta del script no es un clon de git: no se puede decir de que commit es el codigo"
        }
    } catch {
        Set-Pv "PV1" "NO" "no se pudo leer el commit: $($_.Exception.Message)"
    }

    # 0. Diagnostico del sistema y Copilot (solo lectura)
    Add-Line "[0] Sistema y Copilot (solo lectura):"
    if ($IsLinux -or $IsMacOS) {
        Add-Line "    LongPathsEnabled (registro): no aplica (no Windows)"
    } else {
        $lpVal = "sin dato"
        try {
            $fsItem = Get-ItemProperty -Path "HKLM:\SYSTEM\CurrentControlSet\Control\FileSystem" -Name "LongPathsEnabled" -ErrorAction SilentlyContinue
            if ($null -ne $fsItem -and $null -ne $fsItem.LongPathsEnabled) {
                $lpVal = [string]$fsItem.LongPathsEnabled
            } else {
                $lpVal = "no definido (0)"
            }
        } catch {
            $lpVal = "error al leer"
        }
        Add-Line "    LongPathsEnabled (HKLM): $lpVal"
    }

    $gitLongPaths = "sin definir"
    $gitAutoCrlf = "sin definir"
    $prevEapGit = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        Push-Location $WorkRoot
        try {
            $lpOut = (& git config --get core.longpaths 2>$null | Out-String).Trim()
            if (-not [string]::IsNullOrWhiteSpace($lpOut)) { $gitLongPaths = $lpOut }
            $crlfOut = (& git config --get core.autocrlf 2>$null | Out-String).Trim()
            if (-not [string]::IsNullOrWhiteSpace($crlfOut)) { $gitAutoCrlf = $crlfOut }
        } finally {
            Pop-Location
        }
    } finally {
        $ErrorActionPreference = $prevEapGit
    }
    Add-Line "    Git: core.longpaths=$gitLongPaths | core.autocrlf=$gitAutoCrlf"

    if ($IsLinux -or $IsMacOS) {
        Add-Line "    Directivas Copilot (registro HKLM/HKCU): no aplica (no Windows)"
    } else {
        $hklmPolicies = Get-RegistryPolicyValueNames "HKLM:\SOFTWARE\Policies\GitHubCopilot"
        $hkcuPolicies = Get-RegistryPolicyValueNames "HKCU:\SOFTWARE\Policies\GitHubCopilot"
        $hklmStr = if ($hklmPolicies.Count -gt 0) { $hklmPolicies -join ", " } else { "no hay" }
        $hkcuStr = if ($hkcuPolicies.Count -gt 0) { $hkcuPolicies -join ", " } else { "no hay" }
        Add-Line "    Directivas Copilot HKLM: $hklmStr"
        Add-Line "    Directivas Copilot HKCU: $hkcuStr"
    }

    $ghCmd = Get-Command gh -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $ghCmd) {
        $ghCmd = Get-Command gh -ErrorAction SilentlyContinue | Select-Object -First 1
    }
    if (-not $ghCmd) {
        Add-Line "    gh: no encontrado en PATH"
    } elseif ($PrNumero -le 0) {
        Add-Line "    gh: encontrado en PATH (no se usa sin -PrNumero)"
    } else {
        $ghVer = Invoke-Native $ghCmd.Source @("--version")
        $ghVerLine = Get-ValorSeguro ([string]($ghVer.Lines | Select-Object -First 1)) '^gh version [0-9][0-9A-Za-z.+\-]*(?: \([0-9-]+\))?$'
        Add-Line "    gh: $ghVerLine"
    }

    $copilotCmd = Get-Command copilot -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $copilotCmd) {
        Add-Line "    Copilot CLI: no encontrado en PATH"
        $script:CopilotMotivo = "copilot no esta en el PATH"
    } else {
        $prevEapCop = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $copVer = ((& $copilotCmd.Source --version 2>&1 | ForEach-Object { $_.ToString() }) -join " ").Trim()
            $copHelp = ((& $copilotCmd.Source --help 2>&1 | ForEach-Object { $_.ToString() }) -join "`n")
        } finally {
            $ErrorActionPreference = $prevEapCop
        }
        $copVerTxt = if ($copVer -match '\d+\.\d+\.\d+[0-9A-Za-z.+\-]*') { $Matches[0].TrimEnd('.') } else { "no legible" }
        Add-Line "    Copilot version: $copVerTxt"
        $missingFlags = Test-CopilotHelpFlags $copHelp
        if ($missingFlags.Count -eq 0) {
            Add-Line "    Flags agent.args.* en copilot --help: OK"
        } else {
            foreach ($mf in $missingFlags) {
                Add-Line "    $mf"
            }
        }
        $hasCapFlag = ($copHelp -match '(?m)(?:^|[\s,])--max-ai-credits(?=$|[\s,=\[<])')
        if (-not $hasCapFlag) {
            Add-Line "    copilot --help no lista --max-ai-credits"
        }

        if ($SkipCopilot) {
            $script:CopilotMotivo = "con -SkipCopilot"
            Add-Line "    Sonda de Copilot (--model explicito): OMITIDO (-SkipCopilot)"
        } elseif (-not $hasCapFlag) {
            $script:CopilotMotivo = "copilot --help no lista --max-ai-credits: sin tope no se llama al modelo"
            Add-Line "    Sonda de Copilot: OMITIDA (sin --max-ai-credits no hay tope que poner)"
        } else {
            $capSonda = Get-CapLlamada 1
            if ($capSonda -lt 1) {
                $script:CopilotMotivo = "TOPE de creditos"
                Add-Line "    Sonda de Copilot: OMITIDA (TOPE de creditos)"
            } else {
                Push-Location $WorkRoot
                try {
                    $planRes = Invoke-Native $copilotCmd.Source @("-p", "Responde solo ok", "--model", $Modelo, "--output-format", "json",
                        "--no-ask-user", "--deny-tool=write", "--deny-tool=shell", "--max-ai-credits", [string]$capSonda)
                } finally {
                    Pop-Location
                }
                $planExit = $planRes.ExitCode
                $plan = Parse-CopilotPlanJsonl $planRes.Lines
                $null = Register-LlamadaModelo "sonda" $capSonda $planRes.Lines
                $planModelos = Get-ValorSeguro $plan.AvailableModels
                $planElegido = Get-ValorSeguro $plan.ChosenModel
                $planNano = Get-ValorSeguro $plan.NanoAiu '^[0-9.eE+\-]{1,30}$|^no sale$'
                $planCred = Get-ValorSeguro $plan.Credits '^[0-9.]{1,12}$|^no sale$'
                $planPremium = Get-ValorSeguro $plan.PremiumRequests '^[0-9.]{1,12}$|^no sale$'
                Add-Line "    Sonda de Copilot (exit=$planExit, --model $Modelo, tope $capSonda): availableModels=$planModelos | chosenModel=$planElegido | totalNanoAiu=$planNano (creditos=$planCred) | usage.premiumRequests=$planPremium"
                if ($planExit -ne 0) {
                    $script:CopilotMotivo = "la sonda de Copilot termino con exit=$planExit"
                }
            }
        }
    }

    $MavenCwd = Join-Path $WorkRoot "maven-cwd"
    New-Item -ItemType Directory -Force -Path $MavenCwd | Out-Null
    $mvnCmd = Get-Command mvn -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $mvnCmd) {
        $mvnCmd = Get-Command mvn -ErrorAction SilentlyContinue | Select-Object -First 1
    }
    if (-not $mvnCmd) {
        Add-Line "    Maven y OpenRewrite: mvn no encontrado en PATH (omitido)"
    } else {
        $orArtifacts = @(
            @{ Name = "plugin"; Coord = "org.openrewrite.maven:rewrite-maven-plugin:6.46.1" },
            @{ Name = "receta"; Coord = "org.openrewrite.recipe:rewrite-migrate-java:3.42.1" }
        )
        $orAdvices = New-Object System.Collections.Generic.HashSet[string]
        $orParts = New-Object System.Collections.Generic.List[string]
        foreach ($art in $orArtifacts) {
            $probe = Invoke-MavenGetProbe -MvnExe $mvnCmd.Source -Coord $art.Coord -WorkDir $MavenCwd -TimeoutSec 120 -Label $art.Name
            $cat = Classify-MavenOutcome -ExitCode $probe.ExitCode -LogText $probe.Output -TimedOut $probe.TimedOut
            $durStr = $probe.DurationSec.ToString("0.0", [System.Globalization.CultureInfo]::InvariantCulture)
            $detailTag = if ($probe.TimedOut) { "timeout" } else { "exit=$($probe.ExitCode)" }
            $orParts.Add("$($art.Name): $cat ($detailTag, $durStr s)")
            if ($cat -ne "ok") {
                $adv = Get-MavenOutcomeAdvice $cat
                if (-not [string]::IsNullOrWhiteSpace($adv)) {
                    $null = $orAdvices.Add($adv)
                }
            }
        }
        Add-Line ("    Maven y OpenRewrite: " + ($orParts -join "; "))
        foreach ($adv in $orAdvices) {
            Add-Line "    $adv"
        }
    }
    Add-Line ""

    # 1. Preparar la copia del repo de juguete y registrarla
    Add-Line "[1] Repo de juguete (copia en la carpeta de la prueba, con remoto local):"
    try {
        New-ToyRepo
        $addArgs = @("repo", "add", $ToyId, $ToyDir)
        if (-not [string]::IsNullOrWhiteSpace($JavaHome)) {
            $addArgs += @("--java-home", $JavaHome)
        }
        $addRes = Invoke-IdeMeasured $addArgs $ScriptDir "repo-add"
        Assert-Cond ($addRes.ExitCode -eq 0) "ide repo add termino con codigo $($addRes.ExitCode)" $addRes.Stderr
        $tasksRes = Invoke-IdeMeasured @("tasks", $ToyId) $ScriptDir "tasks"
        Add-Line "[1] repo add: exit=$($addRes.ExitCode), duracion=$($addRes.DurationMs) ms, picoProceso=$($addRes.PeakSelfMb) MB, picoArbol=$($addRes.PeakTreeMb) MB"
        Add-Line "    Salida repo add: $($addRes.Stdout.Trim())"
        Add-Line "    Tareas detectadas:`n$($tasksRes.Stdout.Trim())"
        $script:ToyListo = $true
    } catch {
        $script:ToyMotivo = "el repo de juguete no se pudo preparar: $(Get-MotivoSeguro $_)"
        Add-Line "    ERROR: $($script:ToyMotivo)"
    }
    Add-Line ""

    # 2. Dos builds a la vez para comprobar la cola
    Add-Line "[2] Cola de dos builds simultaneos (tarea '$BuildTask'):"
    if (-not $script:ToyListo) {
        Add-Line "    OMITIDO ($($script:ToyMotivo))"
    } else {
        try {
            $env:IDEFALSO_HOME = $HomeDir
            $b1Out = Join-Path $WorkRoot "b1.out"
            $b1Err = Join-Path $WorkRoot "b1.err"
            $b2Out = Join-Path $WorkRoot "b2.out"
            $b2Err = Join-Path $WorkRoot "b2.err"
            $swBuilds = [System.Diagnostics.Stopwatch]::StartNew()
            $buildArgLine = Format-WindowsArguments @("-NoProfile", "-NonInteractive", "-File", $IdePs1, "run", $ToyId, $BuildTask)
            $p1 = Start-Process -FilePath $ShellExe -ArgumentList $buildArgLine `
                -WorkingDirectory $ScriptDir -RedirectStandardOutput $b1Out -RedirectStandardError $b1Err -PassThru
            $lockPath = Join-Path $HomeDir "jvm.lock"
            $lockDeadline = [DateTime]::UtcNow.AddSeconds(60)
            while (-not $p1.HasExited -and -not (Test-Path $lockPath) -and ([DateTime]::UtcNow -lt $lockDeadline)) {
                Start-Sleep -Milliseconds 25
            }
            $p2 = Start-Process -FilePath $ShellExe -ArgumentList $buildArgLine `
                -WorkingDirectory $ScriptDir -RedirectStandardOutput $b2Out -RedirectStandardError $b2Err -PassThru

            $peakBuildsMb = 0.0
            while (-not ($p1.HasExited -and $p2.HasExited)) {
                try {
                    $sum = 0.0
                    foreach ($jp in (Get-Process -Name "java" -ErrorAction SilentlyContinue)) {
                        $sum += ($jp.WorkingSet64 / 1MB)
                    }
                    $sum = [math]::Round($sum, 1)
                    if ($sum -gt $peakBuildsMb) { $peakBuildsMb = $sum }
                } catch {}
                Start-Sleep -Milliseconds 150
            }
            $p1.WaitForExit()
            $p2.WaitForExit()
            $swBuilds.Stop()
            $b1Txt = ""
            if (Test-Path $b1Out) { $b1Txt += (Get-Content -Raw -Path $b1Out -Encoding UTF8) + "`n" }
            if (Test-Path $b1Err) { $b1Txt += (Get-Content -Raw -Path $b1Err -Encoding UTF8) + "`n" }
            $b2Txt = ""
            if (Test-Path $b2Out) { $b2Txt += (Get-Content -Raw -Path $b2Out -Encoding UTF8) + "`n" }
            if (Test-Path $b2Err) { $b2Txt += (Get-Content -Raw -Path $b2Err -Encoding UTF8) + "`n" }
            $queuedDetected = ($b2Txt -match "cola|esper|candado|lock|ocupado")
            Add-Line "    build1 exit=$($p1.ExitCode), build2 exit=$($p2.ExitCode), duracionTotal=$($swBuilds.ElapsedMilliseconds) ms, picoJava=$($peakBuildsMb) MB"
            Add-Line "    Cola detectada en salida de build2: $queuedDetected"
            if ($p1.ExitCode -ne 0 -or $p2.ExitCode -ne 0) {
                $buildClass = Classify-MavenOutcome -ExitCode 1 -LogText ($b1Txt + "`n" + $b2Txt)
                Add-Line "    Clasificacion fallo build: $buildClass"
                $buildAdvice = Get-MavenOutcomeAdvice $buildClass
                if (-not [string]::IsNullOrWhiteSpace($buildAdvice)) {
                    Add-Line "    $buildAdvice"
                }
            }
        } catch {
            Add-Line "    ERROR en la cola de builds: $(Get-MotivoSeguro $_)"
            $script:Fallos.Add("cola de builds")
        }
    }
    Add-Line ""

    # Preparar repo temporal de humo para probar escritura 409 / CRLF / ISO-8859-1 sin tocar ningun repo de verdad
    $smokeOk = $false
    try {
        # Cada orden con -C sobre el repo de humo y con su codigo comprobado: si `git init` falla, nada mas se hace
        # (config, add y commit irian al repo que lo contiene).
        $null = Invoke-GitOk @("-C", $SmokeRepo, "init", "-q") "del repo de humo"
        $null = Invoke-GitOk @("-C", $SmokeRepo, "config", "user.email", "vdi@example.com") "del repo de humo"
        $null = Invoke-GitOk @("-C", $SmokeRepo, "config", "user.name", "VDI Test") "del repo de humo"
        $null = Invoke-GitOk @("-C", $SmokeRepo, "config", "commit.gpgsign", "false") "del repo de humo"
        $null = Invoke-GitOk @("-C", $SmokeRepo, "config", "core.hooksPath", $NoHooksDir) "del repo de humo"
        [System.IO.File]::WriteAllBytes((Join-Path $SmokeRepo "datos.txt"), [System.Text.Encoding]::GetEncoding("ISO-8859-1").GetBytes("caf$([char]0xE9)`r`nni$([char]0xF1)o`r`ncanci$([char]0xF3)n`r`n"))
        $null = Invoke-GitOk @("-C", $SmokeRepo, "add", "--", "datos.txt") "del repo de humo"
        $null = Invoke-GitOk @("-C", $SmokeRepo, "commit", "-q", "-m", "init smoke") "del repo de humo"
        $smokeAdd = Invoke-IdeMeasured @("repo", "add", "vdi-smoke", $SmokeRepo) $ScriptDir "smoke-add"
        Assert-Cond ($smokeAdd.ExitCode -eq 0) "ide repo add vdi-smoke termino con codigo $($smokeAdd.ExitCode)" $smokeAdd.Stderr
        $smokeOk = $true

        if (-not ($IsLinux -or $IsMacOS)) {
            $ecoDir = Join-Path $WorkRoot "Herramientas (x86) Prueba"
            New-Item -ItemType Directory -Force -Path $ecoDir | Out-Null
            $ecoCmd = Join-Path $ecoDir "eco.cmd"
            [System.IO.File]::WriteAllText($ecoCmd, "@echo off`r`necho ARG1=%~1`r`n", [System.Text.Encoding]::ASCII)
            $ecoTasksFile = Join-Path (Join-Path (Join-Path $HomeDir "repos") "vdi-smoke") "tareas.properties"
            $escapedEcoCmd = $ecoCmd.Replace("\", "\\")
            [System.IO.File]::WriteAllText($ecoTasksFile, "eco.cmd=`"$escapedEcoCmd`" {0}`neco.kind=plain`n", $utf8NoBom)
            $ecoRes = Invoke-IdeMeasured @("run", "vdi-smoke", "eco", "hola mundo con espacios") $ScriptDir "eco-cmd"
            Assert-Cond ($ecoRes.ExitCode -eq 0 -and $ecoRes.Stdout -match "ARG1=hola mundo con espacios") "la prueba de eco.cmd fallo (codigo $($ecoRes.ExitCode))" ($ecoRes.Stdout + " " + $ecoRes.Stderr)
            Add-Line "    Prueba eco.cmd (espacios y parentesis): OK (exit=$($ecoRes.ExitCode), duracion=$($ecoRes.DurationMs) ms)"
        } else {
            Add-Line "    Prueba eco.cmd (espacios y parentesis): omitida (solo Windows)"
        }
    } catch {
        $script:SmokeFallo = Get-MotivoSeguro $_
        Add-Line "    ERROR preparando el repo de humo: $($script:SmokeFallo)"
    }

    # 3. Arrancar servidor y repetir tests HTTP
    Add-Line "[3] Servidor HTTP local y pruebas API/Seguridad:"
    if (-not $smokeOk) {
        Add-Line "    OMITIDO (el repo de humo no se preparo)"
    } else {
        $srv = $null
        $client = $null
        try {
            $srv = Start-IdeServer $SmokeRepo $false
            $serverUrl = $srv.Url
            $token = $srv.Token
            $port = $srv.Port

            $handler = New-Object System.Net.Http.HttpClientHandler
            $handler.AllowAutoRedirect = $false
            $handler.UseCookies = $false
            $client = New-Object System.Net.Http.HttpClient($handler)

            $r401 = Invoke-HttpRaw $client "GET" "$serverUrl/api/repos"
            Assert-Cond ($r401.Status -eq 401) "Esperado 401 sin token, fue $($r401.Status)"

            $r401Bad = Invoke-HttpRaw $client "GET" "$serverUrl/api/repos?token=0000falso"
            Assert-Cond ($r401Bad.Status -eq 401) "Esperado 401 token falso, fue $($r401Bad.Status)"

            $rAuth = Invoke-HttpRaw $client "GET" "$serverUrl/?token=$token"
            Assert-Cond ($rAuth.Status -eq 302) "Esperado 302 con token, fue $($rAuth.Status)"
            Assert-Cond ($rAuth.SetCookie -match 'idefalso_token=' -and $rAuth.SetCookie -match 'HttpOnly' -and $rAuth.SetCookie -match 'SameSite=Strict') "la cookie de la ventana no es HttpOnly y SameSite=Strict"
            $cookie = ($rAuth.SetCookie -split ';', 2)[0].Trim()

            $rHtml = Invoke-HttpRaw $client "GET" "$serverUrl/" @{ Cookie = $cookie }
            Assert-Cond ($rHtml.Status -eq 200 -and $rHtml.Body -match '<!DOCTYPE html>') "GET / debe devolver HTML real"

            foreach ($asset in @("/web/styles.css", "/web/core.js", "/web/app.js")) {
                $ra = Invoke-HttpRaw $client "GET" "$serverUrl$asset" @{ Cookie = $cookie }
                Assert-Cond ($ra.Status -eq 200) "GET $asset fallo: $($ra.Status)"
            }

            $rHost = Invoke-HttpRaw $client "GET" "$serverUrl/api/repos" @{ Cookie = $cookie; Host = "evil.example:$port" }
            Assert-Cond ($rHost.Status -eq 403) "Host ajeno debe dar 403, fue $($rHost.Status)"

            $rOrigin = Invoke-HttpRaw $client "POST" "$serverUrl/api/agent/chat/new?repo=vdi-smoke" @{ Cookie = $cookie; Origin = "http://evil.example" } ""
            Assert-Cond ($rOrigin.Status -eq 403) "Origin ajeno debe dar 403, fue $($rOrigin.Status)"

            $rTrav = Invoke-HttpRaw $client "GET" "$serverUrl/api/files/read?repo=vdi-smoke&path=../secreto.txt" @{ Cookie = $cookie }
            Assert-Cond ($rTrav.Status -eq 403) "Traversal .. debe dar 403, fue $($rTrav.Status)"

            $rAbs = Invoke-HttpRaw $client "GET" "$serverUrl/api/files/read?repo=vdi-smoke&path=C:/Windows/System32/drivers/etc/hosts" @{ Cookie = $cookie }
            Assert-Cond ($rAbs.Status -eq 403) "Ruta absoluta debe dar 403, fue $($rAbs.Status)"

            $rRepos = Invoke-HttpRaw $client "GET" "$serverUrl/api/repos" @{ Cookie = $cookie }
            $reposEsperado = if ($script:ToyListo) { $ToyId } else { "vdi-smoke" }
            Assert-Cond ($rRepos.Status -eq 200 -and $rRepos.Body -match [regex]::Escape($reposEsperado)) "GET /api/repos debe listar $reposEsperado"

            $rTree = Invoke-HttpRaw $client "GET" "$serverUrl/api/files/tree?repo=vdi-smoke" @{ Cookie = $cookie }
            Assert-Cond ($rTree.Status -eq 200) "GET /api/files/tree debe dar 200"

            $rTasks = Invoke-HttpRaw $client "GET" "$serverUrl/api/tasks?repo=vdi-smoke" @{ Cookie = $cookie }
            Assert-Cond ($rTasks.Status -eq 200) "GET /api/tasks debe dar 200"

            $rGuard = Invoke-HttpRaw $client "GET" "$serverUrl/api/guardian/status" @{ Cookie = $cookie }
            Assert-Cond ($rGuard.Status -eq 200) "GET /api/guardian/status debe dar 200"

            $rStatus = Invoke-HttpRaw $client "GET" "$serverUrl/api/status" @{ Cookie = $cookie }
            Assert-Cond ($rStatus.Status -eq 200) "GET /api/status debe dar 200"

            # Prueba 409 + CRLF ISO-8859-1 en smoke-repo
            $rRead = Invoke-HttpRaw $client "GET" "$serverUrl/api/files/read?repo=vdi-smoke&path=datos.txt" @{ Cookie = $cookie }
            Assert-Cond ($rRead.Status -eq 200) "Lectura smoke datos.txt"
            $readJson = $rRead.Body | ConvertFrom-Json
            Assert-Cond ($readJson.encoding -eq "ISO-8859-1" -and $readJson.eol -eq "CRLF") "Esperado ISO-8859-1 CRLF"

            $rPutOk = Invoke-HttpRaw $client "PUT" "$serverUrl/api/files/write?repo=vdi-smoke&path=datos.txt&expectedMtime=$($readJson.mtime)" @{ Cookie = $cookie } "cafe`nnino-editado`ncancion`n"
            Assert-Cond ($rPutOk.Status -eq 200) "PUT con mtime actual debe dar 200"

            Start-Sleep -Milliseconds 1100
            $rPut409 = Invoke-HttpRaw $client "PUT" "$serverUrl/api/files/write?repo=vdi-smoke&path=datos.txt&expectedMtime=$($readJson.mtime)" @{ Cookie = $cookie } "otro"
            Assert-Cond ($rPut409.Status -eq 409) "PUT con mtime viejo debe dar 409, fue $($rPut409.Status)"

            # serve se lanzo en el repo de humo: no debe crear docs/api.md
            Assert-Cond (-not (Test-Path (Join-Path $SmokeRepo "docs/api.md"))) "serve no debe escribir docs/api.md en cwd"

            $srvRamMb = 0.0
            $childJavaPids = @()
            if ($IsLinux -or $IsMacOS) {
                $rawPids = & ps -o pid= --ppid $($srv.Proc.Id) 2>$null
                foreach ($line in $rawPids) {
                    $trimPid = ($line -as [string]).Trim()
                    if ($trimPid -match '^\d+$') { $childJavaPids += [int]$trimPid }
                }
            } else {
                try {
                    $children = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($srv.Proc.Id)" -ErrorAction SilentlyContinue
                    foreach ($c in $children) { $childJavaPids += [int]$c.ProcessId }
                } catch {}
            }
            foreach ($jp in (Get-Process -Name "java" -ErrorAction SilentlyContinue)) {
                if ($childJavaPids -contains $jp.Id) {
                    $wsMb = [math]::Round($jp.WorkingSet64 / 1MB, 1)
                    if ($wsMb -gt $srvRamMb) { $srvRamMb = $wsMb }
                }
            }
            Add-Line "    Tests HTTP: todos OK (401, cookie, HTML/JS/CSS, 403 Host/Origin/path, API, 409, ISO-8859-1 CRLF)"
            Add-Line "    RAM proceso Java servidor observado: $srvRamMb MB"
        } catch {
            $script:SmokeFallo = Get-MotivoSeguro $_
            Add-Line "    ERROR en los tests HTTP: $($script:SmokeFallo)"
        } finally {
            if ($null -ne $client) { $client.Dispose() }
            if ($null -ne $srv) { Stop-IdeServer $srv }
        }
    }
    Add-Line ""

    # 4. Ask real con Copilot, de solo lectura
    if ($SkipCopilot) {
        Add-Line "[4] Ask con Copilot: OMITIDO (-SkipCopilot)"
    } elseif (-not $script:ToyListo) {
        Add-Line "[4] Ask con Copilot: OMITIDO ($($script:ToyMotivo))"
    } elseif (-not [string]::IsNullOrWhiteSpace($script:CopilotMotivo) -and $script:CopilotMotivo -ne "TOPE de creditos") {
        Add-Line "[4] Ask con Copilot: OMITIDO ($($script:CopilotMotivo))"
    } else {
        $capAsk = Get-CapLlamada 2
        if ($capAsk -lt 1) {
            Add-Line "[4] Ask con Copilot: OMITIDO (TOPE de creditos: ya se gastaron $(Format-Num $script:CreditosGastados) de $(Format-Num $Tope))"
        } else {
            Add-Line "[4] Ask real con Copilot (solo lectura, --model $Modelo, tope $capAsk):"
            try {
                Set-IdeConfig $capAsk
                $askRes = Invoke-IdeMeasured @("ask", $ToyId, "Resume brevemente que hace este proyecto y su clase principal.", "--model", $Modelo, "--no-update") $ScriptDir "copilot-ask"
                $askLines = @(($askRes.Stdout + "`n" + $askRes.Stderr) -split "\r?\n")
                $credAsk = Register-LlamadaModelo "ask" $capAsk $askLines
                Add-Line "    exit=$($askRes.ExitCode), duracion=$($askRes.DurationMs) ms, picoProceso=$($askRes.PeakSelfMb) MB, picoArbol=$($askRes.PeakTreeMb) MB, creditos=$(Format-Num $credAsk)"
                # Lo que dijo el agente se ve en la consola; el informe solo dice cuanto fue
                $askOut = $askRes.Stdout.Trim()
                if ($askOut.Length -gt 600) { $askOut = $askOut.Substring(0, 600) + "..." }
                Add-Consola "    Salida del agente: $askOut"
                if (-not [string]::IsNullOrWhiteSpace($askRes.Stderr)) {
                    $askErr = $askRes.Stderr.Trim()
                    if ($askErr.Length -gt 600) { $askErr = $askErr.Substring(0, 600) + "..." }
                    Add-Consola "    Stderr del agente: $askErr"
                }
                Add-Line "    Salida del agente: $($askRes.Stdout.Trim().Length) caracteres, stderr: $($askRes.Stderr.Trim().Length) caracteres (el texto sale en la consola, no en el informe)"
            } catch {
                Add-Line "    ERROR en el ask: $(Get-MotivoSeguro $_)"
                $script:Fallos.Add("ask")
            }
        }
    }
    Add-Line ""

    # 5. PV2: arreglar con el test que decide (A1c), la foto y el veredicto (5.1 y 5.2)
    Add-Line "[5] Arreglo con el test que decide (PV2):"
    if ($SkipCopilot) {
        Set-Pv "PV2" "OMITIDO" "con -SkipCopilot (no hay llamadas al modelo)"
    } elseif (-not $script:ToyListo) {
        Set-Pv "PV2" "NO" $script:ToyMotivo
    } elseif (-not [string]::IsNullOrWhiteSpace($script:CopilotMotivo) -and $script:CopilotMotivo -ne "TOPE de creditos") {
        Set-Pv "PV2" "OMITIDO" $script:CopilotMotivo
    } else {
        $capFix = Get-CapLlamada 4
        if ($capFix -lt 1) {
            Set-Pv "PV2" "OMITIDO" "TOPE de creditos: ya se gastaron $(Format-Num $script:CreditosGastados) de $(Format-Num $Tope)"
        } else {
            try {
                Set-IdeConfig $capFix
                $fixRes = Invoke-IdeMeasured @("ask", $ToyId, "Arregla Calc.suma para que el test CalcTest#sumaDosYTres pase. No cambies el test.",
                    "--write", "--test", "CalcTest#sumaDosYTres", "--model", $Modelo, "--json", "--no-update") $ScriptDir "copilot-arreglo"
                $fixLines = @(($fixRes.Stdout + "`n" + $fixRes.Stderr) -split "\r?\n")
                $credFix = Register-LlamadaModelo "arreglo" $capFix $fixLines
                $resultado = "sin dato"
                try {
                    $fixJson = $fixRes.Stdout | ConvertFrom-Json
                    if ($null -ne $fixJson.resultado) { $resultado = Get-ValorSeguro ([string]$fixJson.resultado) '^[A-Za-z_]{2,24}$' }
                } catch {}
                $fixMin = Format-Minutos $fixRes.DurationMs
                Add-Line "    ask --write --test: exit=$($fixRes.ExitCode), resultado=$resultado, minutos=$fixMin, creditos=$(Format-Num $credFix)"
                $veredicto = "no se hizo"
                $verMin = "0.0"
                if ($resultado -eq "PASA") {
                    $verRes = Invoke-IdeMeasured @("verificar", "--repo", $ToyId) $ScriptDir "verificar"
                    $verMin = Format-Minutos $verRes.DurationMs
                    # La salida trae primero lo que escribio Maven; el veredicto es la ultima linea que empieza por su estado.
                    $verLineas = @(($verRes.Stdout -split "\r?\n") | Where-Object { $_.Trim().Length -gt 0 })
                    $veredicto = "sin salida"
                    for ($vi = $verLineas.Count - 1; $vi -ge 0; $vi--) {
                        if ($verLineas[$vi] -match '^(VERDE|ROJO|SIN_TESTS|NO_COMPILA|FALLO_BUILD|TIEMPO)\b') {
                            $veredicto = $verLineas[$vi]
                            break
                        }
                    }
                    $veredicto = if (([string]$veredicto).Trim() -match '^(VERDE|ROJO|SIN_TESTS|NO_COMPILA|FALLO_BUILD|TIEMPO)\b') { $Matches[1] } else { "sin salida" }
                    Add-Line "    verificar: exit=$($verRes.ExitCode), $veredicto, minutos=$verMin"
                    $verde = ($verRes.ExitCode -eq 0 -and $veredicto -match '^VERDE')
                    $script:ToyAceptable = $verde
                    $tot = Format-Minutos ($fixRes.DurationMs + $verRes.DurationMs)
                    if ($verde) {
                        Set-Pv "PV2" "SI" "arreglo=$resultado, veredicto=VERDE, minutos=$tot, creditos=$(Format-Num $credFix)"
                    } else {
                        Set-Pv "PV2" "NO" "arreglo=$resultado pero el veredicto no es VERDE ($veredicto), minutos=$tot, creditos=$(Format-Num $credFix)"
                    }
                } else {
                    Set-Pv "PV2" "NO" "arreglo=$resultado (esperado PASA), veredicto=$veredicto, minutos=$fixMin, creditos=$(Format-Num $credFix)"
                }
            } catch {
                Set-Pv "PV2" "NO" "error: $(Get-MotivoSeguro $_)"
            }
        }
    }
    Add-Line "    PV2 $($script:Pv['PV2'].Estado): $($script:Pv['PV2'].Detalle)"
    Add-Line ""

    # 6. PV3: antes del push (PR1) y el push (PR1b), al remoto local
    Add-Line "[6] Antes del push y push al remoto local (PV3):"
    if (-not $script:ToyListo) {
        Set-Pv "PV3" "NO" $script:ToyMotivo
    } else {
        try {
            Set-IdeConfig 0
            # Un arreglo que paso su test y salio VERDE se acepta (como en la ventana) y se commitea: asi el prepush y el push no ven
            # un veredicto desactualizado. Si no, el veredicto se queda como esta y, si sale MAL, lo dice la fila.
            $aceptadoTxt = ""
            if ($script:ToyAceptable) {
                Invoke-AceptarCambios
                $aceptadoTxt = "arreglo aceptado (como el boton Aceptar de la ventana); "
            }
            $commitTxt = $aceptadoTxt + (Save-ToyCommit)
            $preRes = Invoke-IdeMeasured @("prepush", $ToyId, "--json") $ScriptDir "prepush"
            $preJson = Read-IdeJson $preRes.Stdout "ide prepush" $preRes.ExitCode
            # Cada comprobacion como id=ESTADO; en las que salen MAL, tambien por que (corto).
            $checks = @($preJson.checks | ForEach-Object {
                $d = ""
                if ($_.estado -eq "MAL") {
                    $dt = ([string]$_.detalle)
                    if ($dt.Length -gt 90) { $dt = $dt.Substring(0, 90) }
                    $d = " ($dt)"
                }
                "$($_.id)=$($_.estado)$d"
            })
            Assert-Cond ($checks.Count -gt 0) "ide prepush no dio ninguna comprobacion (codigo $($preRes.ExitCode))" $preRes.Stderr
            Add-Line "    prepush: exit=$($preRes.ExitCode), $($checks -join ' ')"
            $head = (Invoke-Git @("-C", $ToyDir, "rev-parse", "HEAD")).Output.Trim()
            $pushRes = Invoke-IdeMeasured @("push", $ToyId, "--visto", $head, "--remoto", "origin") $ScriptDir "push"
            $conConfirmar = ""
            if ($pushRes.ExitCode -ne 0 -and (($pushRes.Stdout + $pushRes.Stderr) -match 'confirmar-mal')) {
                $malIds = @($preJson.checks | Where-Object { $_.estado -eq "MAL" } | ForEach-Object { [string]$_.id })
                $pushRes = Invoke-IdeMeasured @("push", $ToyId, "--visto", $head, "--remoto", "origin", "--confirmar-mal") $ScriptDir "push-confirmado"
                $conConfirmar = " (con --confirmar-mal por: $($malIds -join ','))"
            }
            Add-Line "    push al remoto local: exit=$($pushRes.ExitCode)$conConfirmar"
            $enRemoto = (Invoke-Git @("--git-dir", $RemoteDir, "rev-parse", "refs/heads/$ToyBranch")).Output.Trim()
            if ($pushRes.ExitCode -eq 0 -and $enRemoto -eq $head) {
                Set-Pv "PV3" "SI" "$commitTxt; prepush: $($checks -join ' '); push al remoto local de la rama de trabajo hecho$conConfirmar"
            } else {
                Set-Pv "PV3" "NO" "$commitTxt; prepush: $($checks -join ' '); push exit=$($pushRes.ExitCode), rama en el remoto local: $(if ($enRemoto -eq $head) { 'al dia' } else { 'distinta del HEAD' })"
            }
        } catch {
            Set-Pv "PV3" "NO" "error: $(Get-MotivoSeguro $_)"
        }
    }
    Add-Line "    PV3 $($script:Pv['PV3'].Estado): $($script:Pv['PV3'].Detalle)"
    Add-Line ""

    # 7. PV4: gh real, en solo lectura (PR2)
    Add-Line "[7] Checks de una PR que ya existe, con gh en solo lectura (PV4):"
    if ($PrNumero -le 0) {
        Set-Pv "PV4" "OMITIDO" "sin -PrNumero"
    } elseif (-not $script:ToyListo) {
        Set-Pv "PV4" "NO" $script:ToyMotivo
    } elseif (-not $ghCmd) {
        Set-Pv "PV4" "NO" "gh no esta en el PATH"
    } else {
        try {
            Set-IdeConfig 0
            $prRes = Invoke-IdeMeasured @("pr", $ToyId, "--json") $ScriptDir "pr-checks"
            $prJson = Read-IdeJson $prRes.Stdout "ide pr" $prRes.ExitCode
            Assert-Cond ($prJson.ghAvailable) "IdeFalso no pudo usar gh; mira la consola" ("$($prJson.ghError) $($prRes.Stderr)")
            Assert-Cond ($prJson.hasPr) "gh no encontro la PR (codigo $($prRes.ExitCode)); mira la consola" $prRes.Stderr
            Assert-Cond ([int]$prJson.prNumber -eq $PrNumero) "IdeFalso leyo la PR $([int]$prJson.prNumber) y no la $PrNumero"
            $ideCounts = Get-BucketCounts @($prJson.checks | ForEach-Object { [string]$_.bucket })
            $ghRes = Invoke-Native $ghCmd.Source @("pr", "checks", [string]$PrNumero, "-R", $PrRepo, "--json", "bucket")
            # Como IdeFalso: 0 y 8 (pendientes) valen, y 1 con datos (checks que fallan) o sin checks tambien; lo demas es que gh fallo.
            $ghVale = ($ghRes.ExitCode -in @(0, 8)) -or ($ghRes.Output -match '(?m)^\s*\[') -or ($ghRes.Output -match '(?i)no checks reported')
            Assert-Cond $ghVale "gh pr checks fallo (codigo $($ghRes.ExitCode)); mira la consola" $ghRes.Output
            $ghBuckets = @()
            foreach ($mt in [regex]::Matches($ghRes.Output, '"bucket"\s*:\s*"([^"]*)"')) { $ghBuckets += $mt.Groups[1].Value }
            $ghCounts = Get-BucketCounts $ghBuckets
            $ideTxt = Format-BucketCounts $ideCounts
            $ghTxt = Format-BucketCounts $ghCounts
            $mismo = ($ideTxt -eq $ghTxt)
            Add-Line "    IdeFalso: estado=$(Get-ValorSeguro ([string]$prJson.estado) '^[A-Za-z_ ]{1,30}$'), $ideTxt"
            Add-Line "    gh pr checks: $ghTxt"
            if ($mismo) {
                Set-Pv "PV4" "SI" "estado $(Get-ValorSeguro ([string]$prJson.estado) '^[A-Za-z_ ]{1,30}$'); IdeFalso lee $ideTxt; gh pr checks da $ghTxt; coinciden"
            } else {
                Set-Pv "PV4" "NO" "IdeFalso lee $ideTxt y gh pr checks da ${ghTxt}: no coinciden"
            }
        } catch {
            Set-Pv "PV4" "NO" "error: $(Get-MotivoSeguro $_)"
        }
    }
    Add-Line "    PV4 $($script:Pv['PV4'].Estado): $($script:Pv['PV4'].Detalle)"
    Add-Line ""

    # 8. PV5: Sonar (PR3)
    Add-Line "[8] Informe de Sonar (PV5):"
    if ([string]::IsNullOrWhiteSpace($SonarExcel)) {
        Set-Pv "PV5" "OMITIDO" "sin -SonarExcel"
    } elseif (-not $script:ToyListo) {
        Set-Pv "PV5" "NO" $script:ToyMotivo
    } else {
        try {
            Set-IdeConfig 0
            $xlsxFull = (Resolve-Path -LiteralPath $SonarExcel).Path
            $sonRes = Invoke-IdeMeasured @("sonar", $ToyId, $xlsxFull, "--json") $ScriptDir "sonar"
            $sonTxt = $sonRes.Stdout
            Assert-Cond ($sonTxt -match '"loaded"\s*:\s*true') "ide sonar no cargo el Excel (codigo $($sonRes.ExitCode)); mira la consola" ("Excel: $xlsxFull; ide sonar dijo: $($sonRes.Stderr) $sonTxt")
            $filas = if ($sonTxt -match '"totalFiltradas"\s*:\s*(\d+)') { $Matches[1] } else { "sin dato" }
            $leidas = if ($sonTxt -match '"totalLeidas"\s*:\s*(\d+)') { $Matches[1] } else { "sin dato" }
            $fecha = if ($sonTxt -match '"analysisDateIso"\s*:\s*"(\d{4}-\d{2}-\d{2}[0-9T:.+Z\-]{0,30})"') { $Matches[1] } else { "no legible" }
            $ficheros = "sin dato"
            if ($sonTxt -match '(?s)"byFile"\s*:\s*\[(.*?)\]\s*,\s*"byFamily"') {
                $ficheros = [string]([regex]::Matches($Matches[1], '"noCuadran"\s*:')).Count
            }
            $viejo = if ($sonTxt -match '"pareceViejo"\s*:\s*true') { "si" } else { "no" }
            Add-Line "    ide sonar: exit=$($sonRes.ExitCode), filas=$filas de $leidas leidas, ficheros=$ficheros, fecha=$fecha, parece viejo=$viejo, minutos=$(Format-Minutos $sonRes.DurationMs)"
            Set-Pv "PV5" "SI" "filas=$filas ficheros=$ficheros fecha=$fecha (parece viejo: $viejo); no se copia nada del Excel al informe"
        } catch {
            Set-Pv "PV5" "NO" "error: $(Get-MotivoSeguro $_)"
        }
    }
    Add-Line "    PV5 $($script:Pv['PV5'].Estado): $($script:Pv['PV5'].Detalle)"
    Add-Line ""

    # 9. PV6: revision antes del push (PR4a), cuando este en master
    Add-Line "[9] Revision antes del push (PV6):"
    $ideJavaSrc = Join-Path $ScriptDir "src\ide\Ide.java"
    $trae = $false
    if (Test-Path $ideJavaSrc -PathType Leaf) {
        $trae = [bool](Select-String -Path $ideJavaSrc -Pattern 'case "revisar"' -SimpleMatch -Quiet)
    }
    if (-not $Revision) {
        Set-Pv "PV6" "OMITIDO" "sin -Revision"
    } elseif ($SkipCopilot) {
        Set-Pv "PV6" "OMITIDO" "con -SkipCopilot (no hay llamadas al modelo)"
    } elseif (-not $trae) {
        Set-Pv "PV6" "OMITIDO" "este codigo no trae 'ide revisar' (PR4a aun no esta en esta rama)"
    } elseif (-not $script:ToyListo) {
        Set-Pv "PV6" "NO" $script:ToyMotivo
    } elseif (-not [string]::IsNullOrWhiteSpace($script:CopilotMotivo) -and $script:CopilotMotivo -ne "TOPE de creditos") {
        Set-Pv "PV6" "OMITIDO" $script:CopilotMotivo
    } else {
        $capRev = Get-CapLlamada 4
        if ($capRev -lt 1) {
            Set-Pv "PV6" "OMITIDO" "TOPE de creditos: ya se gastaron $(Format-Num $script:CreditosGastados) de $(Format-Num $Tope)"
        } else {
            try {
                Set-IdeConfig $capRev
                $revRes = Invoke-IdeMeasured @("revisar", $ToyId, "--json") $ScriptDir "revisar"
                $revLines = @(($revRes.Stdout + "`n" + $revRes.Stderr) -split "\r?\n")
                $credRev = Register-LlamadaModelo "revision" $capRev $revLines
                $hallazgos = "sin dato"
                try {
                    $revJson = $revRes.Stdout | ConvertFrom-Json
                    if ($null -ne $revJson.hallazgos) { $hallazgos = [string]@($revJson.hallazgos).Count }
                } catch {}
                $alTope = if (($revRes.Stdout + $revRes.Stderr) -match '(?i)tope|max-ai-credits|limite|limit') { "si" } else { "no" }
                $detalle = "hallazgos=$hallazgos, minutos=$(Format-Minutos $revRes.DurationMs), creditos=$(Format-Num $credRev), al llegar al tope dijo algo: $alTope, exit=$($revRes.ExitCode)"
                if ($revRes.ExitCode -eq 0 -or $revRes.ExitCode -eq 1) {
                    Set-Pv "PV6" "SI" $detalle
                } else {
                    Set-Pv "PV6" "NO" $detalle
                }
            } catch {
                Set-Pv "PV6" "NO" "error: $(Get-MotivoSeguro $_)"
            }
        }
    }
    Add-Line "    PV6 $($script:Pv['PV6'].Estado): $($script:Pv['PV6'].Detalle)"
    Add-Line ""

    # PV7. El gasto: cada llamada con modelo explicito y tope, y la suma (se vuelve a calcular al cerrar la ventana)
    Update-Pv7

    # 10. PV8: la ventana de hoy en Edge
    Add-Line "[10] La ventana (PV8):"
    if ($SinVentana) {
        Set-Pv "PV8" "OMITIDO" "con -SinVentana"
    } elseif (-not $script:ToyListo) {
        Set-Pv "PV8" "NO" $script:ToyMotivo
    } else {
        try {
            # El chat de la ventana tambien llama al agente, pero por el envoltorio de copilot: con modelo explicito, con el
            # tope de una llamada y dentro del tope total; o apagado si no se puede llamar.
            $capVentana = 0
            if (-not $SkipCopilot -and [string]::IsNullOrWhiteSpace($script:CopilotMotivo)) { $capVentana = Get-CapLlamada 2 }
            if ($capVentana -gt 0) {
                Write-CopilotGuard $CopilotGuard $copilotCmd.Source $script:CreditosGastados $capVentana
            }
            Set-IdeConfig $capVentana ($capVentana -gt 0)
            $ventana = Start-IdeServer $ToyDir $true
            Set-Pv "PV8" "SI" "ide serve --open sobre la copia, en $($ventana.Url); la lista de abajo se marca a mano"
            Add-Line "    La ventana esta abierta en $($ventana.Url) (si no se abrio sola, usa la direccion con el token: sale solo en la consola, no en el informe)."
            Add-Consola "    Direccion de la ventana con su token: $($ventana.Url)/?token=$($ventana.Token)"
        } catch {
            Set-Pv "PV8" "NO" "error: $(Get-MotivoSeguro $_)"
        }
    }
    # Las pruebas HTTP del servidor local tambien son de la ventana: si no pasaron, la fila es NO
    if (-not [string]::IsNullOrWhiteSpace($script:SmokeFallo)) {
        $pv8Antes = $script:Pv["PV8"]
        Set-Pv "PV8" "NO" "el servidor local no paso sus pruebas ($($script:SmokeFallo)); la ventana: $($pv8Antes.Estado) $($pv8Antes.Detalle)"
    }
    Add-Line "    PV8 $($script:Pv['PV8'].Estado): $($script:Pv['PV8'].Detalle)"
    Add-Line ""
} catch {
    $script:Abortado = Get-MotivoSeguro $_
    Add-Line "ERROR: la prueba se paro antes de acabar: $($script:Abortado)"
} finally {
    $env:IDEFALSO_JAVA_HOME = $PrevIdeJavaHome
}

# Lo que gasto la ventana: el libro del envoltorio de copilot (una linea R por llamada admitida, C con lo que costo, X por
# cada rechazada). Se suma al total al cerrarla; una llamada sin coste legible cuenta por su tope.
function Close-Ventana {
    if ($script:VentanaCerrada -or $null -eq $ventana) {
        return
    }
    $script:VentanaCerrada = $true
    Stop-IdeServer $ventana
    $ci = [System.Globalization.CultureInfo]::InvariantCulture
    $reservas = New-Object System.Collections.Generic.List[object]
    if (Test-Path -LiteralPath $CopilotLibro -PathType Leaf) {
        foreach ($linea in @(Get-Content -LiteralPath $CopilotLibro -Encoding UTF8)) {
            $p = ([string]$linea).Trim().Split('|')
            $v = 0.0
            if ($p.Count -ge 3 -and $p[0] -eq "R" -and [double]::TryParse($p[2], [System.Globalization.NumberStyles]::Float, $ci, [ref]$v)) {
                $reservas.Add([pscustomobject]@{ Id = $p[1]; Cap = $v; Cred = $null })
            } elseif ($p.Count -ge 3 -and $p[0] -eq "C" -and [double]::TryParse($p[2], [System.Globalization.NumberStyles]::Float, $ci, [ref]$v)) {
                foreach ($r in $reservas) {
                    if ($r.Id -eq $p[1]) { $r.Cred = $v }
                }
            } elseif ($p[0] -eq "X") {
                $script:VentanaRechazadas++
            }
        }
    }
    foreach ($r in $reservas) {
        $cred = if ($null -ne $r.Cred) { [double]$r.Cred } else { [double]$r.Cap }
        $script:CreditosGastados += $cred
        $script:VentanaCreditos += $cred
        $script:VentanaLlamadas++
        $script:Llamadas.Add([pscustomobject]@{ Que = "ventana"; Cap = [int]$r.Cap; Creditos = $cred; Estimado = ($null -eq $r.Cred) })
    }
    if ($script:CreditosGastados -ge $Tope) {
        $script:TopeAlcanzado = $true
    }
    Update-Pv7
}

# El cierre del informe: una fila por PV, los creditos y la lista a mano. Con la ventana abierta aun no suma lo que gaste; al
# cerrarla se vuelve a escribir con el total y esa frase cambia.
function Get-LineasCierre {
    $l = New-Object System.Collections.Generic.List[string]
    $l.Add("=== RESUMEN (una fila por prueba) ===")
    foreach ($id in $script:Pv.Keys) {
        $l.Add("$id $($script:Pv[$id].Estado) $($script:Pv[$id].Detalle)")
    }
    $topeLinea = if ($script:TopeAlcanzado) { " | TOPE alcanzado" } else { "" }
    if ($null -ne $ventana -and -not $script:VentanaCerrada) {
        $l.Add("Creditos hasta abrir la ventana: $(Format-Num $script:CreditosGastados) de un tope de $(Format-Num $Tope)$topeLinea (lo que gaste la ventana se suma al cerrarla)")
    } else {
        $l.Add("Creditos totales: $(Format-Num $script:CreditosGastados) de un tope de $(Format-Num $Tope)$topeLinea")
    }
    if ($script:VentanaCerrada) {
        $l.Add("La ventana al cerrarla: $($script:VentanaLlamadas) llamada(s) al agente ($(Format-Num $script:VentanaCreditos) creditos), $($script:VentanaRechazadas) rechazada(s) por el envoltorio de copilot")
    }
    if ($script:Llamadas.Count -gt 0) {
        $partes = @($script:Llamadas | ForEach-Object { "$($_.Que)=$(Format-Num $_.Creditos)$(if ($_.Estimado) { ' (al tope)' } else { '' })" })
        $l.Add("Llamadas al modelo: $($partes -join ', ')")
    } else {
        $l.Add("Llamadas al modelo: ninguna")
    }
    if ($script:Fallos.Count -gt 0) {
        $l.Add("Pasos que se rompieron: $($script:Fallos -join ', ') (el detalle sale en la consola)")
    }
    if (-not [string]::IsNullOrWhiteSpace($script:Abortado)) {
        $l.Add("La prueba se paro antes de acabar: $($script:Abortado)")
    }
    $l.Add("Duracion total: $(Format-Minutos $RunWatch.ElapsedMilliseconds) min")
    $l.Add("")
    $l.Add("=== PARA RELLENAR A MANO EN LA VDI ===")
    $l.Add("- Ventana de hoy en Edge (PV8): marca lo que ves (OK / no sale / falla):")
    foreach ($item in @("Entrega (revisar, commit y push desde la ventana)", "Editor (abrir, editar y guardar un fichero)", "Chat con el agente (pasa por el envoltorio de copilot: sin --model auto y dentro del tope total; al cerrar la ventana, el informe suma lo que gasto)", "Tema claro y oscuro")) {
        $l.Add("  [ ] $item")
    }
    $l.Add("- Memoria de la pestana de IdeFalso en Edge (Shift+Esc): ________ MB")
    $l.Add("- Comprobacion de atajos en Edge (marcar OK / bloqueado por navegador o VDI):")
    foreach ($sc in @("Ctrl+K", "Ctrl+P", "Ctrl+Shift+O", "Ctrl+G", "F12", "Shift+F12", "Ctrl+S", "Alt+Z", "Ctrl+B", "Ctrl+Shift+B", "Ctrl+J")) {
        $l.Add("  [ ] $sc")
    }
    return @($l.ToArray())
}

# Escribe el informe redactado. La primera vez tambien lo saca por la consola; la segunda (tras cerrar la ventana) lo reescribe.
function Write-Informe([bool]$Consola) {
    $cierre = Get-LineasCierre
    if ($Consola) {
        foreach ($linea in $cierre) { Write-Host $linea }
    }
    $jdkHome = ""
    if (-not [string]::IsNullOrWhiteSpace($IdeJavaExe)) {
        $binJdk = Split-Path -Parent $IdeJavaExe
        if (-not [string]::IsNullOrWhiteSpace($binJdk) -and (Split-Path -Leaf $binJdk) -ieq "bin") {
            $jdkHome = Split-Path -Parent $binJdk
        }
    }
    $redactado = Redact-VdiReport (($script:Report.ToArray() + $cierre) -join [Environment]::NewLine) -ExtraNames $extraNames.ToArray() -ClonPath $ScriptDir -JdkPath $jdkHome
    $dir = Split-Path -Parent $OutputReport
    if (-not [string]::IsNullOrWhiteSpace($dir)) {
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
    }
    $redactado | Set-Content -Path $OutputReport -Encoding UTF8
    Write-Host ""
    Write-Host "Informe guardado (redactado) en: $OutputReport"
}

try {
    Write-Informe $true
    $noRows = @($script:Pv.Keys | Where-Object { $script:Pv[$_].Estado -eq "NO" })
    if ($noRows.Count -gt 0) {
        Write-Host ("Filas en NO: " + ($noRows -join ", ") + ". Pega el informe tal cual: dice por que.")
    }
    if ($null -ne $ventana) {
        Write-Host ""
        Write-Host "La ventana sigue abierta. Marca la lista de arriba y pulsa Intro aqui para cerrarla."
        # Con la entrada redirigida tambien espera una linea (y el fin de la entrada la cierra)
        if ([Console]::IsInputRedirected) {
            $null = [Console]::In.ReadLine()
        } else {
            $null = Read-Host
        }
        Close-Ventana
        Write-Informe $false
        Write-Host "Creditos totales con lo que gasto la ventana: $(Format-Num $script:CreditosGastados) de un tope de $(Format-Num $Tope)"
    }
} finally {
    foreach ($s in $script:Servidores.ToArray()) {
        Stop-IdeServer $s
    }
}
$filasNo = @($script:Pv.Keys | Where-Object { $script:Pv[$_].Estado -eq "NO" })
if (-not [string]::IsNullOrWhiteSpace($script:Abortado) -or $filasNo.Count -gt 0 -or $script:Fallos.Count -gt 0) {
    exit 1
}
