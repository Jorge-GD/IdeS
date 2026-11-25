$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$SrcDir = Join-Path $ScriptDir "src"
$BuildDir = Join-Path $ScriptDir "build"
$ClassesDir = Join-Path $BuildDir "classes"
$Stamp = Join-Path $ClassesDir ".compiled"
$JarFile = Join-Path $BuildDir "idefalso.jar"
$AotCli = Join-Path $BuildDir "ide-cli.aot"
$AotSrv = Join-Path $BuildDir "ide-serve.aot"
$AotStamp = Join-Path $BuildDir ".aot.stamp"

if (-not [string]::IsNullOrWhiteSpace($env:IDEFALSO_JAVA_HOME)) {
    $BinDir = Join-Path $env:IDEFALSO_JAVA_HOME "bin"
    $CandExe = Join-Path $BinDir "java.exe"
    $CandBin = Join-Path $BinDir "java"
    if (Test-Path $CandExe -PathType Leaf) {
        $JavaExe = $CandExe
    } elseif (Test-Path $CandBin -PathType Leaf) {
        $JavaExe = $CandBin
    } else {
        [Console]::Error.WriteLine("IdeFalso necesita Java 25. No se encontr$([char]0xF3) java en IDEFALSO_JAVA_HOME ($BinDir). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.")
        exit 1
    }
} else {
    $JavaCmd = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $JavaCmd) {
        [Console]::Error.WriteLine("IdeFalso necesita Java 25. No se encontr$([char]0xF3) java en el PATH. Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.")
        exit 1
    }
    $JavaExe = $JavaCmd.Source
}

$prevEap = $ErrorActionPreference
$ErrorActionPreference = "Continue"
try {
    $verLines = & $JavaExe -version 2>&1 | ForEach-Object { $_.ToString() }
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
$javaMajor = 0
$verLabel = "desconocida"
if ($verStr -match '^1\.(\d+)') {
    $javaMajor = [int]$Matches[1]
    $verLabel = $Matches[1]
} elseif ($verStr -match '^(\d+)') {
    $javaMajor = [int]$Matches[1]
    $verLabel = $Matches[1]
}
if ($javaMajor -lt 25) {
    [Console]::Error.WriteLine("IdeFalso necesita Java 25. Est$([char]0xE1) usando $JavaExe (versi$([char]0xF3)n $verLabel). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.")
    exit 1
}

$WebDir = Join-Path (Join-Path $SrcDir "ide") "web"
$Sources = Get-ChildItem -Path $SrcDir -Filter "*.java" -Recurse -File
$WebAssets = if (Test-Path $WebDir) { Get-ChildItem -Path $WebDir -File } else { @() }
$NeedsBuild = -not (Test-Path $Stamp)
if (-not $NeedsBuild) {
    $StampTime = (Get-Item -Force $Stamp).LastWriteTimeUtc
    foreach ($f in ($Sources + $WebAssets)) {
        if ($f.LastWriteTimeUtc -gt $StampTime) {
            $NeedsBuild = $true
            break
        }
    }
}

if ($NeedsBuild) {
    if (Test-Path $ClassesDir) {
        Remove-Item -Recurse -Force $ClassesDir
    }
    New-Item -ItemType Directory -Force -Path $ClassesDir | Out-Null
    $SourcePaths = @($Sources | ForEach-Object { $_.FullName })
    & $JavaExe --module jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -d $ClassesDir @SourcePaths
    if ($LASTEXITCODE -ne 0) {
        exit $LASTEXITCODE
    }
    if (Test-Path $WebDir) {
        $DestWeb = Join-Path (Join-Path $ClassesDir "ide") "web"
        New-Item -ItemType Directory -Force -Path $DestWeb | Out-Null
        Copy-Item -Path (Join-Path $WebDir "*") -Destination $DestWeb -Force
    }
    Set-Content -Force -Path $Stamp -Value "" -NoNewline
    foreach ($stale in @($JarFile, $AotCli, $AotSrv, $AotStamp)) {
        if (Test-Path $stale -PathType Leaf) {
            Remove-Item -Force $stale -ErrorAction SilentlyContinue
        }
    }
}

$JarReady = (Test-Path $JarFile -PathType Leaf)
$CliAotReady = (Test-Path $AotCli -PathType Leaf)
$SrvAotReady = (Test-Path $AotSrv -PathType Leaf)

$AotKey = "$JavaExe|$verStr"
$SavedAotKey = ""
if (Test-Path $AotStamp -PathType Leaf) {
    $rawKey = Get-Content -Raw -Path $AotStamp -ErrorAction SilentlyContinue
    if ($null -ne $rawKey) {
        $SavedAotKey = $rawKey.Trim()
    }
}

$NeedsAot = $NeedsBuild -or (-not (Test-Path $JarFile -PathType Leaf)) -or (-not (Test-Path $AotStamp -PathType Leaf)) -or ($SavedAotKey -cne $AotKey)
if (-not $NeedsAot) {
    $CompiledTime = (Get-Item -Force $Stamp).LastWriteTimeUtc
    $AotStampTime = (Get-Item -Force $AotStamp).LastWriteTimeUtc
    if ($CompiledTime -gt $AotStampTime) {
        $NeedsAot = $true
    }
}

if ($NeedsAot) {
    $JarReady = $false
    $CliAotReady = $false
    $SrvAotReady = $false
    $TmpJar = Join-Path $BuildDir ".tmp-idefalso-$PID.jar"
    $TmpCli = Join-Path $BuildDir ".tmp-cli-$PID.aot"
    $TmpSrv = Join-Path $BuildDir ".tmp-srv-$PID.aot"
    $TrainHome = Join-Path $BuildDir ".aot-train-home-$PID"
    foreach ($tmp in @($TmpJar, $TmpCli, $TmpSrv, $TrainHome)) {
        if (Test-Path $tmp) {
            Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
        }
    }

    $prevAotEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $prevIdeHome = $env:IDEFALSO_HOME
    $hasPrevIdeHome = Test-Path Env:IDEFALSO_HOME
    try {
        & $JavaExe --module jdk.jartool/sun.tools.jar.Main --create --file $TmpJar -C $ClassesDir . 2>&1 | Out-Null
        if ($LASTEXITCODE -eq 0 -and (Test-Path $TmpJar -PathType Leaf) -and (-not (Test-Path $JarFile -PathType Container))) {
            Move-Item -Force -Path $TmpJar -Destination $JarFile -ErrorAction Stop
            $JarReady = $true
            $AotMoveOk = $true
            New-Item -ItemType Directory -Force -Path $TrainHome -ErrorAction Stop | Out-Null
            $env:IDEFALSO_HOME = $TrainHome

            & $JavaExe -XX:+UseSerialGC -Xmx96m -Xlog:disable -Xlog:all=warning:stderr "-XX:AOTCacheOutput=$TmpCli" -cp $JarFile ide.Ide repo list 2>&1 | Out-Null
            if ($LASTEXITCODE -eq 0 -and (Test-Path $TmpCli -PathType Leaf)) {
                if (Test-Path $AotCli -PathType Container) {
                    $AotMoveOk = $false
                    if (Test-Path $TmpCli -PathType Leaf) { Remove-Item -Force $TmpCli -ErrorAction SilentlyContinue }
                } else {
                    try {
                        Move-Item -Force -Path $TmpCli -Destination $AotCli -ErrorAction Stop
                        $CliAotReady = $true
                    } catch {
                        $AotMoveOk = $false
                        if (Test-Path $TmpCli -PathType Leaf) { Remove-Item -Force $TmpCli -ErrorAction SilentlyContinue }
                        if (Test-Path $AotCli -PathType Leaf) { Remove-Item -Force $AotCli -ErrorAction SilentlyContinue }
                    }
                }
            } else {
                if (Test-Path $TmpCli -PathType Leaf) { Remove-Item -Force $TmpCli -ErrorAction SilentlyContinue }
                if (Test-Path $AotCli -PathType Leaf) { Remove-Item -Force $AotCli -ErrorAction SilentlyContinue }
            }

            & $JavaExe -XX:+UseSerialGC -Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m -Xlog:disable -Xlog:all=warning:stderr "-XX:AOTCacheOutput=$TmpSrv" -cp $JarFile ide.Ide serve --aot-train 2>&1 | Out-Null
            if ($LASTEXITCODE -eq 0 -and (Test-Path $TmpSrv -PathType Leaf)) {
                if (Test-Path $AotSrv -PathType Container) {
                    $AotMoveOk = $false
                    if (Test-Path $TmpSrv -PathType Leaf) { Remove-Item -Force $TmpSrv -ErrorAction SilentlyContinue }
                } else {
                    try {
                        Move-Item -Force -Path $TmpSrv -Destination $AotSrv -ErrorAction Stop
                        $SrvAotReady = $true
                    } catch {
                        $AotMoveOk = $false
                        if (Test-Path $TmpSrv -PathType Leaf) { Remove-Item -Force $TmpSrv -ErrorAction SilentlyContinue }
                        if (Test-Path $AotSrv -PathType Leaf) { Remove-Item -Force $AotSrv -ErrorAction SilentlyContinue }
                    }
                }
            } else {
                if (Test-Path $TmpSrv -PathType Leaf) { Remove-Item -Force $TmpSrv -ErrorAction SilentlyContinue }
                if (Test-Path $AotSrv -PathType Leaf) { Remove-Item -Force $AotSrv -ErrorAction SilentlyContinue }
            }

            if ($AotMoveOk) {
                Set-Content -Force -Path $AotStamp -Value $AotKey -Encoding ASCII -ErrorAction Stop
            } else {
                if (Test-Path $AotStamp -PathType Leaf) { Remove-Item -Force $AotStamp -ErrorAction SilentlyContinue }
            }
        } else {
            foreach ($f in @($TmpJar, $JarFile, $AotCli, $AotSrv, $AotStamp)) {
                if (Test-Path $f -PathType Leaf) { Remove-Item -Force $f -ErrorAction SilentlyContinue }
            }
        }
    } catch {
        $cleanupTargets = if (-not $JarReady) { @($TmpJar, $JarFile, $AotCli, $AotSrv, $AotStamp) } else { @($TmpJar, $TmpCli, $TmpSrv, $AotStamp) }
        foreach ($f in $cleanupTargets) {
            if (Test-Path $f -PathType Leaf) { Remove-Item -Force $f -ErrorAction SilentlyContinue }
        }
    } finally {
        foreach ($tmp in @($TmpJar, $TmpCli, $TmpSrv)) {
            if (Test-Path $tmp -PathType Leaf) { Remove-Item -Force $tmp -ErrorAction SilentlyContinue }
        }
        if ($hasPrevIdeHome) {
            $env:IDEFALSO_HOME = $prevIdeHome
        } else {
            Remove-Item Env:IDEFALSO_HOME -ErrorAction SilentlyContinue
        }
        if (Test-Path $TrainHome) {
            Remove-Item -Recurse -Force $TrainHome -ErrorAction SilentlyContinue
        }
        $ErrorActionPreference = $prevAotEap
    }
}

$ClassPath = if ($JarReady) { $JarFile } else { $ClassesDir }
$IsServe = ($args.Count -gt 0 -and $args[0] -eq "serve")
$IsTrain = ($args.Count -gt 1 -and $args[1] -eq "--aot-train")

if ($IsServe) {
    $JvmArgs = @("-XX:+UseSerialGC", "-Xmx48m", "-XX:TieredStopAtLevel=1", "-XX:ReservedCodeCacheSize=16m", "-Xlog:disable", "-Xlog:all=warning:stderr")
    if (($ClassPath -eq $JarFile) -and (-not $IsTrain) -and $SrvAotReady) {
        $JvmArgs += "-XX:AOTCache=$AotSrv"
    }
} else {
    $JvmArgs = @("-XX:+UseSerialGC", "-Xmx96m", "-Xlog:disable", "-Xlog:all=warning:stderr")
    if (($ClassPath -eq $JarFile) -and $CliAotReady) {
        $JvmArgs += "-XX:AOTCache=$AotCli"
    }
}
$JvmArgs += @("-cp", $ClassPath, "ide.Ide")

$prevRunEap = $ErrorActionPreference
$ErrorActionPreference = "Continue"
try {
    & $JavaExe @JvmArgs @args
    $exitCode = $LASTEXITCODE
} finally {
    $ErrorActionPreference = $prevRunEap
}
exit $exitCode
