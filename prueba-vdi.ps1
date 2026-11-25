# IdeFalso - Script de verificacion en VDI Windows
#
# Uso:
#   powershell -NoProfile -ExecutionPolicy Bypass -File prueba-vdi.ps1 -RepoPath C:\ruta\al\repo [-IdeJavaHome C:\ruta\jdk-25]
#
# Opciones adicionales:
#   -RepoId <id>            Id del repo (por defecto, nombre de la carpeta)
#   -JavaHome <ruta>        JDK del repo real (p. ej. JDK 8/11/21) para tareas Maven
#   -BuildTask <tarea>      Nombre de la tarea build (por defecto: build)
#   -OutputReport <ruta>    Ruta del informe de texto
#   -SkipCopilot            Omite la llamada final a Copilot
#
# Que toca este script:
#   - Ejecuta la tarea 'build' sobre el repo real, que escribe en target/.
#   - Registra el repo en una carpeta propia (.test-home/vdi-run-...), sin tocar ~/.idefalso.
#   - Gasta hasta 2 peticiones de Copilot (1 mas que en la 3.1), salvo con -SkipCopilot:
#     1 llamada minima de plan (--model auto --output-format json) + 1 'ask' de solo lectura (--no-update).
#   - Lee configuracion del sistema (git config y claves de registro HKLM/HKCU en Windows, solo lectura).
#   - Comprueba Maven/OpenRewrite en una carpeta vacia (sin pom.xml), descargando en ~/.m2
#     org.openrewrite.maven:rewrite-maven-plugin:6.46.1 y org.openrewrite.recipe:rewrite-migrate-java:3.42.1.
#   - Solo mata procesos que ha lanzado el.

param(
    [Parameter(Mandatory = $true)]
    [string]$RepoPath,
    [string]$RepoId = "",
    [string]$JavaHome = "",
    [string]$IdeJavaHome = "",
    [string]$BuildTask = "build",
    [string]$OutputReport = "",
    [switch]$SkipCopilot
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$IdePs1 = Join-Path $ScriptDir "ide.ps1"
if ($PSVersionTable.PSEdition -eq "Core") {
    $ShellExe = (Get-Command pwsh).Source
} else {
    $ShellExe = (Get-Command powershell).Source
}

if (-not (Test-Path $RepoPath -PathType Container)) {
    throw "No existe la carpeta del repositorio: $RepoPath"
}
$ResolvedRepo = (Resolve-Path $RepoPath).Path
if ([string]::IsNullOrWhiteSpace($RepoId)) {
    $RepoId = ((Split-Path -Leaf $ResolvedRepo) -replace '[^a-zA-Z0-9._-]', '-')
}

$PrevIdeJavaHome = $env:IDEFALSO_JAVA_HOME
if (-not [string]::IsNullOrWhiteSpace($IdeJavaHome)) {
    if (-not (Test-Path $IdeJavaHome -PathType Container)) {
        throw "No existe la carpeta de IdeJavaHome: $IdeJavaHome"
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

function Redact-VdiReport(
    [string]$Text,
    [string]$UserName = $env:USERNAME,
    [string]$ComputerName = $env:COMPUTERNAME,
    [string]$UserDomain = $env:USERDOMAIN,
    [string]$UserProfile = $env:USERPROFILE
) {
    if ([string]::IsNullOrEmpty($Text)) {
        return $Text
    }
    $out = $Text
    $out = [regex]::Replace($out, '(?i)\b[A-Z]:[\\/]+Users[\\/]+[^\\/\s"''<>|:*?]+', '%USERPROFILE%')
    if (-not [string]::IsNullOrWhiteSpace($UserProfile)) {
        $out = [regex]::Replace($out, [regex]::Escape($UserProfile), '%USERPROFILE%', [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)
    }
    $out = [regex]::Replace($out, '[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)+', '<redactado>')

    $nameSet = New-Object System.Collections.Generic.HashSet[string]([System.StringComparer]::OrdinalIgnoreCase)
    foreach ($raw in @($UserName, $ComputerName, $UserDomain)) {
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
    }
    $sortedNames = @($nameSet | Sort-Object { $_.Length } -Descending)
    foreach ($n in $sortedNames) {
        $pat = '(?<![A-Za-z0-9])' + [regex]::Escape($n) + '(?![A-Za-z0-9])'
        $out = [regex]::Replace($out, $pat, '<redactado>', [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)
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
    New-Item -ItemType Directory -Force -Path $HomeDir | Out-Null
    New-Item -ItemType Directory -Force -Path $SmokeRepo | Out-Null

    if ([string]::IsNullOrWhiteSpace($OutputReport)) {
        $OutputReport = Join-Path $TestHomeBase "informe-vdi-$RunStamp.txt"
    }

    if ($PSVersionTable.PSVersion.Major -lt 6) {
        Add-Type -AssemblyName System.Net.Http
    }

    $Report = New-Object System.Collections.Generic.List[string]
    function Add-Line([string]$Text) {
        $Report.Add($Text)
        Write-Host $Text
    }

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

    function Assert-Cond([bool]$Cond, [string]$Msg) {
        if (-not $Cond) {
            throw "ASERCION FALLIDA: $Msg"
        }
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
            try {
                if ($IsLinux -or $IsMacOS) {
                    $rawPids = & ps -o pid= --ppid $($proc.Id) 2>$null
                    foreach ($line in $rawPids) {
                        $tp = ($line -as [string]).Trim()
                        if ($tp -match '^\d+$') { Stop-Process -Id ([int]$tp) -Force -ErrorAction SilentlyContinue }
                    }
                } else {
                    $children = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($proc.Id)" -ErrorAction SilentlyContinue
                    foreach ($c in $children) { Stop-Process -Id $c.ProcessId -Force -ErrorAction SilentlyContinue }
                }
                if (-not $proc.HasExited) {
                    Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
                }
            } catch {}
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

    Add-Line "=== IdeFalso - Informe de prueba VDI ($RunStamp) ==="
    Add-Line "Java IdeFalso: $IdeJavaExe | $IdeJavaVerLine"
    Add-Line "SO: $([System.Environment]::OSVersion.VersionString) | PowerShell: $($PSVersionTable.PSVersion)"
    Add-Line "Repo real: $ResolvedRepo (id=$RepoId)"
    Add-Line "IDEFALSO_HOME aislado: $HomeDir"
    Add-Line ""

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

    $copilotCmd = Get-Command copilot -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $copilotCmd) {
        Add-Line "    Copilot CLI: no encontrado en PATH"
    } else {
        $prevEapCop = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $copVer = ((& $copilotCmd.Source --version 2>&1 | ForEach-Object { $_.ToString() }) -join " ").Trim()
            $copHelp = ((& $copilotCmd.Source --help 2>&1 | ForEach-Object { $_.ToString() }) -join "`n")
        } finally {
            $ErrorActionPreference = $prevEapCop
        }
        Add-Line "    Copilot version: $copVer"
        $missingFlags = Test-CopilotHelpFlags $copHelp
        if ($missingFlags.Count -eq 0) {
            Add-Line "    Flags agent.args.* en copilot --help: OK"
        } else {
            foreach ($mf in $missingFlags) {
                Add-Line "    $mf"
            }
        }

        if ($SkipCopilot) {
            Add-Line "    Plan de Copilot (--model auto): OMITIDO (-SkipCopilot)"
        } else {
            $prevEapPlan = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            try {
                $planLines = & $copilotCmd.Source -p "Responde solo ok" --model auto --output-format json --no-ask-user --deny-tool=write --deny-tool=shell 2>&1 | ForEach-Object { $_.ToString() }
                $planExit = $LASTEXITCODE
            } finally {
                $ErrorActionPreference = $prevEapPlan
            }
            $plan = Parse-CopilotPlanJsonl $planLines
            Add-Line "    Plan de Copilot (exit=$planExit): availableModels=$($plan.AvailableModels) | chosenModel=$($plan.ChosenModel) | totalNanoAiu=$($plan.NanoAiu) (creditos=$($plan.Credits)) | usage.premiumRequests=$($plan.PremiumRequests)"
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

    # 1. Registrar repo real
    $addArgs = @("repo", "add", $RepoId, $ResolvedRepo)
    if (-not [string]::IsNullOrWhiteSpace($JavaHome)) {
        $addArgs += @("--java-home", $JavaHome)
    }
    $addRes = Invoke-IdeMeasured $addArgs $ScriptDir "repo-add"
    Assert-Cond ($addRes.ExitCode -eq 0) "repo add fallo (exit=$($addRes.ExitCode)): $($addRes.Stderr)"
    $tasksRes = Invoke-IdeMeasured @("tasks", $RepoId) $ScriptDir "tasks"
    Add-Line "[1] repo add: exit=$($addRes.ExitCode), duracion=$($addRes.DurationMs) ms, picoProceso=$($addRes.PeakSelfMb) MB, picoArbol=$($addRes.PeakTreeMb) MB"
    Add-Line "    Salida repo add: $($addRes.Stdout.Trim())"
    Add-Line "    Tareas detectadas:`n$($tasksRes.Stdout.Trim())"
    Add-Line ""

    # 2. Dos builds a la vez para comprobar la cola
    Add-Line "[2] Cola de dos builds simultaneos (tarea '$BuildTask'):"
    $env:IDEFALSO_HOME = $HomeDir
    $b1Out = Join-Path $WorkRoot "b1.out"
    $b1Err = Join-Path $WorkRoot "b1.err"
    $b2Out = Join-Path $WorkRoot "b2.out"
    $b2Err = Join-Path $WorkRoot "b2.err"
    $swBuilds = [System.Diagnostics.Stopwatch]::StartNew()
    $buildArgLine = Format-WindowsArguments @("-NoProfile", "-NonInteractive", "-File", $IdePs1, "run", $RepoId, $BuildTask)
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
    Add-Line ""

    # Preparar repo temporal de humo para probar escritura 409 / CRLF / ISO-8859-1 sin tocar el repo real
    Push-Location $SmokeRepo
    try {
        & git init -q
        & git config user.email "vdi@example.com"
        & git config user.name "VDI Test"
        [System.IO.File]::WriteAllBytes((Join-Path $SmokeRepo "datos.txt"), [System.Text.Encoding]::GetEncoding("ISO-8859-1").GetBytes("caf$([char]0xE9)`r`nni$([char]0xF1)o`r`ncanci$([char]0xF3)n`r`n"))
        & git add datos.txt
        & git commit -q -m "init smoke"
    } finally {
        Pop-Location
    }
    $smokeAdd = Invoke-IdeMeasured @("repo", "add", "vdi-smoke", $SmokeRepo) $ScriptDir "smoke-add"
    Assert-Cond ($smokeAdd.ExitCode -eq 0) "repo add vdi-smoke fallo"

    if (-not ($IsLinux -or $IsMacOS)) {
        $ecoDir = Join-Path $WorkRoot "Herramientas (x86) Prueba"
        New-Item -ItemType Directory -Force -Path $ecoDir | Out-Null
        $ecoCmd = Join-Path $ecoDir "eco.cmd"
        [System.IO.File]::WriteAllText($ecoCmd, "@echo off`r`necho ARG1=%~1`r`n", [System.Text.Encoding]::ASCII)
        $ecoTasksFile = Join-Path (Join-Path (Join-Path $HomeDir "repos") "vdi-smoke") "tareas.properties"
        $escapedEcoCmd = $ecoCmd.Replace("\", "\\")
        $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
        [System.IO.File]::WriteAllText($ecoTasksFile, "eco.cmd=`"$escapedEcoCmd`" {0}`neco.kind=plain`n", $utf8NoBom)
        $ecoRes = Invoke-IdeMeasured @("run", "vdi-smoke", "eco", "hola mundo con espacios") $ScriptDir "eco-cmd"
        Assert-Cond ($ecoRes.ExitCode -eq 0 -and $ecoRes.Stdout -match "ARG1=hola mundo con espacios") "Prueba eco.cmd fallo (exit=$($ecoRes.ExitCode)): $($ecoRes.Stdout) $($ecoRes.Stderr)"
        Add-Line "    Prueba eco.cmd (espacios y parentesis): OK (exit=$($ecoRes.ExitCode), duracion=$($ecoRes.DurationMs) ms)"
    } else {
        Add-Line "    Prueba eco.cmd (espacios y parentesis): omitida (solo Windows)"
    }

    # 3. Arrancar servidor y repetir tests HTTP
    Add-Line "[3] Servidor HTTP local y pruebas API/Seguridad:"
    $srvOut = Join-Path $WorkRoot "serve.out"
    $srvErr = Join-Path $WorkRoot "serve.err"
    $serveArgLine = Format-WindowsArguments @("-NoProfile", "-NonInteractive", "-File", $IdePs1, "serve")
    $srvProc = Start-Process -FilePath $ShellExe -ArgumentList $serveArgLine `
        -WorkingDirectory $SmokeRepo -RedirectStandardOutput $srvOut -RedirectStandardError $srvErr -PassThru

    $serverUrl = ""
    $deadline = [DateTime]::UtcNow.AddSeconds(20)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($srvProc.HasExited) {
            $errTxt = if (Test-Path $srvErr) { Get-Content -Raw -Path $srvErr } else { "" }
            throw "ide serve termino prematuramente (exit=$($srvProc.ExitCode)): $errTxt"
        }
        if (Test-Path $srvOut) {
            $txt = Get-Content -Raw -Path $srvOut -Encoding UTF8 -ErrorAction SilentlyContinue
            if ($txt -match 'http://127\.0\.0\.1:(\d+)/\?token=([0-9a-fA-F]+)') {
                $serverUrl = "http://127.0.0.1:$($Matches[1])"
                $token = $Matches[2]
                $port = [int]$Matches[1]
                break
            }
        }
        Start-Sleep -Milliseconds 100
    }
    Assert-Cond (-not [string]::IsNullOrWhiteSpace($serverUrl)) "Timeout esperando URL de ide serve"

    $handler = New-Object System.Net.Http.HttpClientHandler
    $handler.AllowAutoRedirect = $false
    $handler.UseCookies = $false
    $client = New-Object System.Net.Http.HttpClient($handler)

    try {
        $r401 = Invoke-HttpRaw $client "GET" "$serverUrl/api/repos"
        Assert-Cond ($r401.Status -eq 401) "Esperado 401 sin token, fue $($r401.Status)"

        $r401Bad = Invoke-HttpRaw $client "GET" "$serverUrl/api/repos?token=0000falso"
        Assert-Cond ($r401Bad.Status -eq 401) "Esperado 401 token falso, fue $($r401Bad.Status)"

        $rAuth = Invoke-HttpRaw $client "GET" "$serverUrl/?token=$token"
        Assert-Cond ($rAuth.Status -eq 302) "Esperado 302 con token, fue $($rAuth.Status)"
        Assert-Cond ($rAuth.SetCookie -match 'idefalso_token=' -and $rAuth.SetCookie -match 'HttpOnly' -and $rAuth.SetCookie -match 'SameSite=Strict') "Set-Cookie invalida: $($rAuth.SetCookie)"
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
        Assert-Cond ($rRepos.Status -eq 200 -and $rRepos.Body -match [regex]::Escape($RepoId)) "GET /api/repos debe listar $RepoId"

        $rTree = Invoke-HttpRaw $client "GET" "$serverUrl/api/files/tree?repo=$RepoId" @{ Cookie = $cookie }
        Assert-Cond ($rTree.Status -eq 200) "GET /api/files/tree debe dar 200"

        $rTasks = Invoke-HttpRaw $client "GET" "$serverUrl/api/tasks?repo=$RepoId" @{ Cookie = $cookie }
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

        # Comprobar git status en smoke-repo (serve se lanzo ahi; no debe crear docs/api.md)
        Assert-Cond (-not (Test-Path (Join-Path $SmokeRepo "docs/api.md"))) "serve no debe escribir docs/api.md en cwd"

        $srvRamMb = 0.0
        $childJavaPids = @()
        if ($IsLinux -or $IsMacOS) {
            $rawPids = & ps -o pid= --ppid $($srvProc.Id) 2>$null
            foreach ($line in $rawPids) {
                $trimPid = ($line -as [string]).Trim()
                if ($trimPid -match '^\d+$') { $childJavaPids += [int]$trimPid }
            }
        } else {
            try {
                $children = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($srvProc.Id)" -ErrorAction SilentlyContinue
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
    } finally {
        $client.Dispose()
        try {
            if ($IsLinux -or $IsMacOS) {
                $rawPids = & ps -o pid= --ppid $($srvProc.Id) 2>$null
                foreach ($line in $rawPids) {
                    $trimPid = ($line -as [string]).Trim()
                    if ($trimPid -match '^\d+$') { Stop-Process -Id ([int]$trimPid) -Force -ErrorAction SilentlyContinue }
                }
            } else {
                $children = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($srvProc.Id)" -ErrorAction SilentlyContinue
                foreach ($c in $children) { Stop-Process -Id $c.ProcessId -Force -ErrorAction SilentlyContinue }
            }
            if ($srvProc -and -not $srvProc.HasExited) {
                Stop-Process -Id $srvProc.Id -Force -ErrorAction SilentlyContinue
            }
        } catch {}
    }
    Add-Line ""

    # 4. Ask real con Copilot
    if ($SkipCopilot) {
        Add-Line "[4] Ask con Copilot: OMITIDO (-SkipCopilot)"
    } else {
        Add-Line "[4] Ask real con Copilot:"
        $askRes = Invoke-IdeMeasured @("ask", $RepoId, "Resume brevemente que hace este proyecto y su clase principal.", "--no-update") $ScriptDir "copilot-ask"
        Add-Line "    exit=$($askRes.ExitCode), duracion=$($askRes.DurationMs) ms, picoProceso=$($askRes.PeakSelfMb) MB, picoArbol=$($askRes.PeakTreeMb) MB"
        Add-Line "    Salida: $($askRes.Stdout.Trim())"
        if (-not [string]::IsNullOrWhiteSpace($askRes.Stderr)) {
            Add-Line "    Stderr: $($askRes.Stderr.Trim())"
        }
    }
    Add-Line ""

    # 5. Seccion manual en la VDI
    Add-Line "=== PARA RELLENAR A MANO EN LA VDI ==="
    Add-Line "- Memoria de la pestana de IdeFalso en Edge (Shift+Esc): ________ MB"
    Add-Line "- Comprobacion de atajos en Edge (marcar OK / bloqueado por navegador o VDI):"
    foreach ($sc in @("Ctrl+K", "Ctrl+P", "Ctrl+Shift+O", "Ctrl+G", "F12", "Shift+F12", "Ctrl+S", "Alt+Z", "Ctrl+B", "Ctrl+Shift+B", "Ctrl+J")) {
        Add-Line "  [ ] $sc"
    }

    $RedactedReport = Redact-VdiReport ($Report -join [Environment]::NewLine)
    $RedactedReport | Set-Content -Path $OutputReport -Encoding UTF8
    Write-Host ""
    Write-Host "Informe guardado (redactado) en: $OutputReport"
} finally {
    $env:IDEFALSO_JAVA_HOME = $PrevIdeJavaHome
}
