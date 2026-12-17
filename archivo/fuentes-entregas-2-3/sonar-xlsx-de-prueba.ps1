
# ============================ M10: PASO SONAR ============================
# El informe de Sonar (.xlsx) se FABRICA aqui con System.IO.Compression: nunca hay un binario en el repo. Paquetes y mensajes inventados.
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

function Xml-Esc([string]$T) { return [System.Security.SecurityElement]::Escape($T) }
function Letra-Col([int]$I) { return [string][char](65 + $I) }

# Escribe un .xlsx. $Hojas: lista de @{ Nombre; Filas }. Una fila es una lista de valores (columnas A, B, C...; $null = sin celda; un entero es un
# numero; @{ Partes = ... } es un texto enriquecido con varios <r><t>) o @{ Celdas = @(@('I', valor), @('A', valor)) }: columnas explicitas y en ese
# orden. Las cadenas van en sharedStrings. El fichero de cada hoja se numera al reves de su posicion, para que quien lea por posicion falle.
# $Nota entra en otro miembro del zip: cambia el hash del fichero sin tocar las hojas.
function Nuevo-Xlsx([string]$Ruta, $Hojas, [string]$Nota = '') {
  $comp = New-Object System.Collections.Generic.List[string]
  $indice = @{}
  $comparte = {
    param([string]$Interior)
    if (-not $indice.ContainsKey($Interior)) { $indice[$Interior] = $comp.Count; $comp.Add($Interior) }
    return $indice[$Interior]
  }
  $ns = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
  $rel = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
  $cab = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
  $miembros = [ordered]@{}
  $hojasXml = ''
  $relsXml = ''
  $n = @($Hojas).Count
  $i = 0
  foreach ($h in $Hojas) {
    $i++
    $k = $n - $i + 1
    $filasXml = ''
    $num = 0
    foreach ($f in $h.Filas) {
      $num++
      $pares = @()
      if ($f -is [hashtable]) { $pares = @($f.Celdas) }
      else { for ($c = 0; $c -lt $f.Count; $c++) { $pares += , @((Letra-Col $c), $f[$c]) } }
      $celdas = ''
      foreach ($p in $pares) {
        $v = $p[1]
        $ref = $p[0] + $num
        if ($null -eq $v) { continue }
        if ($v -is [int]) { $celdas += '<c r="' + $ref + '"><v>' + $v + '</v></c>'; continue }
        if ($v -is [hashtable]) { $interior = (@($v.Partes | ForEach-Object { '<r><rPr><b/></rPr><t xml:space="preserve">' + (Xml-Esc $_) + '</t></r>' }) -join '') }
        else { $interior = '<t xml:space="preserve">' + (Xml-Esc "$v") + '</t>' }
        $celdas += '<c r="' + $ref + '" t="s"><v>' + (& $comparte $interior) + '</v></c>'
      }
      $filasXml += '<row r="' + $num + '">' + $celdas + '</row>'
    }
    $miembros["xl/worksheets/sheet$k.xml"] = $cab + '<worksheet xmlns="' + $ns + '"><sheetData>' + $filasXml + '</sheetData></worksheet>'
    $hojasXml += '<sheet name="' + (Xml-Esc $h.Nombre) + '" sheetId="' + $i + '" r:id="rId' + $i + '"/>'
    $relsXml += '<Relationship Id="rId' + $i + '" Type="' + $rel + '/worksheet" Target="worksheets/sheet' + $k + '.xml"/>'
  }
  $relsXml += '<Relationship Id="rId' + ($n + 1) + '" Type="' + $rel + '/sharedStrings" Target="sharedStrings.xml"/>'
  $miembros['xl/workbook.xml'] = $cab + '<workbook xmlns="' + $ns + '" xmlns:r="' + $rel + '"><sheets>' + $hojasXml + '</sheets></workbook>'
  $miembros['xl/_rels/workbook.xml.rels'] = $cab + '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + $relsXml + '</Relationships>'
  $miembros['xl/sharedStrings.xml'] = $cab + '<sst xmlns="' + $ns + '" count="' + $comp.Count + '" uniqueCount="' + $comp.Count + '">' + ((@($comp | ForEach-Object { '<si>' + $_ + '</si>' })) -join '') + '</sst>'
  $miembros['[Content_Types].xml'] = $cab + '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="xml" ContentType="application/xml"/></Types>'
  if ($Nota) { $miembros['docProps/nota.txt'] = $Nota }
  $fs = [System.IO.File]::Create($Ruta)
  $zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Create)
  foreach ($nombre in $miembros.Keys) {
    $e = $zip.CreateEntry($nombre)
    $sw = New-Object System.IO.StreamWriter($e.Open(), (New-Object System.Text.UTF8Encoding($false)))
    $sw.Write([string]$miembros[$nombre])
    $sw.Dispose()
  }
  $zip.Dispose()
  $fs.Dispose()
}

$CabSonar = @('Severity', 'Message', 'Language', 'Issue Type', 'Resource', 'Path', 'Line Number', 'Tags')

# Una incidencia (una fila de Issues Breakdown).
function Inc([string]$Sev, [string]$Msg, [string]$Tipo, [string]$Rec, [string]$Ruta, [string]$Linea = '', [string]$Lang = 'Java') {
  return , @($Sev, $Msg, $Lang, $Tipo, $Rec, $Ruta, $Linea, 'cwe, owasp')
}

# Un informe como el de Sonar: Summary, Issues Breakdown y Hotspots. $Incs: lista de Inc.
function Informe-Sonar([string]$Ruta, $Incs, [string]$Nota = '') {
  $lista = @($Incs)
  if ($lista.Count -gt 0 -and $lista[0] -is [string]) { $lista = @(, $lista) }
  $filas = New-Object System.Collections.ArrayList
  [void]$filas.Add($CabSonar)
  foreach ($x in $lista) { [void]$filas.Add($x) }
  Nuevo-Xlsx $Ruta @(
    @{ Nombre = 'Summary'; Filas = @(, @('Project', 'batch')) },
    @{ Nombre = 'Issues Breakdown'; Filas = $filas.ToArray() },
    @{ Nombre = 'Hotspots'; Filas = @(, @('Rule', 'Count')) }) $Nota
}

function Linea-De([string]$Texto, [string]$Frag) {
  $l = @($Texto -split "`r?`n")
  for ($i = 0; $i -lt $l.Count; $i++) { if ($l[$i].Contains($Frag)) { return ($i + 1) } }
