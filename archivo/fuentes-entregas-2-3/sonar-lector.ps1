# Java: no necesita plantilla ni original. Aqui van, primero, las funciones puras (leer el xlsx, filtrar, la "unidad" de una
# incidencia y las puertas del diff), que prueba el banco sin lanzar el script, y despues lo que cuelga del repo (la base, el estado de
# cada incidencia, los prompts, las puertas del intento y la lista de lo que falta).

# Un texto sin tildes, en minusculas y con los espacios de los bordes fuera y los de dentro en uno: para comparar cabeceras.
function Get-SonarPlegado([string]$Texto) {
  $t = "$Texto".Normalize([System.Text.NormalizationForm]::FormD)
  $sb = New-Object System.Text.StringBuilder
  foreach ($c in $t.ToCharArray()) {
    if ([System.Globalization.CharUnicodeInfo]::GetUnicodeCategory($c) -ne [System.Globalization.UnicodeCategory]::NonSpacingMark) { [void]$sb.Append($c) }
  }
  return (($sb.ToString().ToLowerInvariant()) -replace '\s+', ' ').Trim()
}

# El texto de un <si> o un <is>: sus <t> y los <t> de sus <r> (texto enriquecido). La fonetica (<rPh>) no cuenta.
function Get-SonarTextoRico($Nodo) {
  $sb = New-Object System.Text.StringBuilder
  foreach ($c in $Nodo.ChildNodes) {
    if ($c.NodeType -ne [System.Xml.XmlNodeType]::Element) { continue }
    if ($c.LocalName -eq 't') { [void]$sb.Append($c.InnerText) }
    elseif ($c.LocalName -eq 'r') {
      foreach ($t in $c.ChildNodes) {
        if ($t.NodeType -eq [System.Xml.XmlNodeType]::Element -and $t.LocalName -eq 't') { [void]$sb.Append($t.InnerText) }
      }
    }
  }
  return $sb.ToString()
}

# Un miembro XML del zip, sin DTD ni recursos externos. $null si el miembro no esta.
function Read-SonarXml($Zip, [string]$Nombre) {
  $e = $Zip.GetEntry($Nombre)
  if ($null -eq $e) { return $null }
  $ajustes = New-Object System.Xml.XmlReaderSettings
  $ajustes.DtdProcessing = [System.Xml.DtdProcessing]::Prohibit
  $ajustes.XmlResolver = $null
  $flujo = $e.Open()
  try {
    $lector = [System.Xml.XmlReader]::Create($flujo, $ajustes)
    try {
      $doc = New-Object System.Xml.XmlDocument
      $doc.PreserveWhitespace = $true
      $doc.Load($lector)
    }
    finally { $lector.Dispose() }
  }
  finally { $flujo.Dispose() }
  return , $doc
}

# Las celdas de una hoja: numero de fila -> (numero de columna, desde 1 -> texto). Las celdas se leen por su referencia (B7), no por su
# orden. $Compartidas: las cadenas compartidas del libro.
function Get-SonarCeldasHoja($Doc, $Compartidas) {
  $filas = @{}
  $datos = $null
  foreach ($c in $Doc.DocumentElement.ChildNodes) {
    if ($c.NodeType -eq [System.Xml.XmlNodeType]::Element -and $c.LocalName -eq 'sheetData') { $datos = $c; break }
  }
  if ($null -eq $datos) { return $filas }
  $ultima = 0
  foreach ($fila in $datos.ChildNodes) {
    if ($fila.NodeType -ne [System.Xml.XmlNodeType]::Element -or $fila.LocalName -ne 'row') { continue }
    $num = $ultima + 1
    $r = 0
    if ([int]::TryParse($fila.GetAttribute('r'), [ref]$r) -and $r -ge 1) { $num = $r }
    $ultima = $num
    $celdas = @{}
    $pos = 0
    foreach ($celda in $fila.ChildNodes) {
      if ($celda.NodeType -ne [System.Xml.XmlNodeType]::Element -or $celda.LocalName -ne 'c') { continue }
      $pos++
      $ref = $celda.GetAttribute('r')
      $m = [regex]::Match($ref, '^([A-Za-z]+)')
      if ($m.Success) {
        $pos = 0
        foreach ($ch in $m.Groups[1].Value.ToUpperInvariant().ToCharArray()) { $pos = $pos * 26 + ([int]$ch - 64) }
      }
      $tipo = $celda.GetAttribute('t')
      $texto = $null
      if ($tipo -eq 'inlineStr') {
        foreach ($h in $celda.ChildNodes) {
          if ($h.NodeType -eq [System.Xml.XmlNodeType]::Element -and $h.LocalName -eq 'is') { $texto = Get-SonarTextoRico $h }
        }
      }
      else {
        foreach ($h in $celda.ChildNodes) {
          if ($h.NodeType -ne [System.Xml.XmlNodeType]::Element -or $h.LocalName -ne 'v') { continue }
          $t = $h.InnerText
          if ($tipo -eq 's') {
            $idx = 0
            if (-not [int]::TryParse($t, [ref]$idx) -or $idx -lt 0 -or $idx -ge @($Compartidas).Count) { throw "Cadena compartida invalida en la celda $ref." }
            $texto = $Compartidas[$idx]
          }
          elseif ($tipo -eq '' -or $tipo -eq 'n') {
            # un numero entero sale sin decimales (7 y no 7.0)
            $x = 0.0
            if ([double]::TryParse($t, [System.Globalization.NumberStyles]::Float, [System.Globalization.CultureInfo]::InvariantCulture, [ref]$x) -and $x -eq [math]::Floor($x) -and [math]::Abs($x) -lt 1e15) {
              $texto = ([long]$x).ToString([System.Globalization.CultureInfo]::InvariantCulture)
            }
            else { $texto = $t }
          }
          else { $texto = $t }
        }
      }
      if ($null -ne $texto) { $celdas[$pos] = $texto }
    }
    $filas[$num] = $celdas
  }
  return $filas
}

# La fila de cabecera de una hoja: la que lleva mas columnas obligatorias (Severity, Message, Issue Type, Path), buscadas por sus alias
# ($Columnas: nombre -> alias; el nombre mismo vale siempre; da igual mayusculas, tildes y espacios de los bordes). Devuelve Fila,
# Cols (nombre -> columna) y Faltan (las obligatorias que no estan), o $null si la hoja no tiene ninguna.
function Get-SonarCabecera($Filas, $Columnas) {
  $nombres = @('Severity', 'Message', 'Issue Type', 'Path', 'Line Number', 'Resource', 'Tags', 'Language')
  $obligatorias = @('Severity', 'Message', 'Issue Type', 'Path')
  $alias = @{}
  foreach ($n in $nombres) {
    $lista = New-Object System.Collections.Generic.List[string]
    $lista.Add((Get-SonarPlegado $n))
    $v = $null
    if ($Columnas -is [System.Collections.IDictionary]) { if ($Columnas.Contains($n)) { $v = $Columnas[$n] } }
    elseif ($null -ne $Columnas) { $p = $Columnas.PSObject.Properties[$n]; if ($null -ne $p) { $v = $p.Value } }
    foreach ($a in @($v)) { if ($null -ne $a) { $lista.Add((Get-SonarPlegado "$a")) } }
    $alias[$n] = $lista
  }
  $mejor = $null
  foreach ($num in @($Filas.Keys | Sort-Object { [int]$_ })) {
    $celdas = $Filas[$num]
    $cols = @{}
    $usadas = @{}
    foreach ($n in $nombres) {
      foreach ($col in @($celdas.Keys | Sort-Object { [int]$_ })) {
        if ($usadas.ContainsKey($col)) { continue }
        if ($alias[$n] -contains (Get-SonarPlegado $celdas[$col])) { $cols[$n] = $col; $usadas[$col] = $true; break }
      }
    }
    $faltan = @($obligatorias | Where-Object { -not $cols.ContainsKey($_) })
    $buenas = $obligatorias.Count - $faltan.Count
    if ($buenas -eq 0) { continue }
    if ($null -eq $mejor -or $buenas -gt $mejor.Buenas -or ($buenas -eq $mejor.Buenas -and $cols.Count -gt $mejor.Cols.Count)) {
      $mejor = [pscustomobject]@{ Fila = [int]$num; Cols = $cols; Faltan = $faltan; Buenas = $buenas }
    }
  }
  return $mejor
}

# El numero de linea de una celda: 'L32', '32L' o 32 dan 32; el guion, vacio o lo que no trae numero, 0.
function Get-SonarNumeroLinea([string]$Texto) {
  $m = [regex]::Match("$Texto", '\d+')
  if ($m.Success) { return [int]$m.Value }
  return 0
}

# Las incidencias de un informe de Sonar (.xlsx): objetos con Fila (la fila de la hoja, desde 1), Severidad, Mensaje, Lenguaje, Tipo,
# Recurso, Ruta, Linea y Etiquetas. La hoja es 'Issues Breakdown' o, si no esta o no sirve, la primera con las columnas obligatorias. Si
# ninguna sirve, lanza un error que dice cual falta.
function Read-SonarXlsx([string]$Ruta, $Columnas) {
  Add-Type -AssemblyName System.IO.Compression
  $nombre = Split-Path $Ruta -Leaf
  $fs = [System.IO.File]::Open($Ruta, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
  $zip = $null
  try {
    try { $zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Read) }
    catch { throw "$nombre no es un .xlsx (no es un zip)." }
    $libro = Read-SonarXml $zip 'xl/workbook.xml'
    if ($null -eq $libro) { throw "$nombre no es un .xlsx (le falta xl/workbook.xml)." }
    $hojas = New-Object System.Collections.Generic.List[object]
    foreach ($n in $libro.GetElementsByTagName('*')) {
      if ($n.LocalName -ne 'sheet') { continue }
      $id = ''
      foreach ($a in $n.Attributes) { if ($a.LocalName -eq 'id') { $id = $a.Value } }
      $hojas.Add([pscustomobject]@{ Nombre = $n.GetAttribute('name'); Id = $id; Pos = ($hojas.Count + 1) })
    }
    # relaciones del libro: id -> miembro del zip (la ruta del Target, contra xl/)
    $rels = @{}
    $compartidasEn = 'xl/sharedStrings.xml'
    $docRels = Read-SonarXml $zip 'xl/_rels/workbook.xml.rels'
    if ($null -ne $docRels) {
      foreach ($n in $docRels.GetElementsByTagName('*')) {
        if ($n.LocalName -ne 'Relationship') { continue }
        $t = $n.GetAttribute('Target')
        if ($t.StartsWith('/')) { $t = $t.TrimStart('/') } else { $t = 'xl/' + $t }
        $partes = New-Object System.Collections.Generic.List[string]
        foreach ($s in $t.Split('/')) {
          if ($s -eq '..') { if ($partes.Count -gt 0) { $partes.RemoveAt($partes.Count - 1) } }
          elseif ($s -and $s -ne '.') { $partes.Add($s) }
        }
        $t = ($partes -join '/')
        $rels[$n.GetAttribute('Id')] = $t
        if ($n.GetAttribute('Type') -like '*/sharedStrings') { $compartidasEn = $t }
      }
    }
    $compartidas = New-Object System.Collections.Generic.List[string]
    $docComp = Read-SonarXml $zip $compartidasEn
    if ($null -ne $docComp) {
      foreach ($n in $docComp.DocumentElement.ChildNodes) {
        if ($n.NodeType -eq [System.Xml.XmlNodeType]::Element -and $n.LocalName -eq 'si') { $compartidas.Add((Get-SonarTextoRico $n)) }
      }
    }
    # la hoja: Issues Breakdown primero, y si no sirve, la primera con las columnas obligatorias
    $buscada = Get-SonarPlegado 'Issues Breakdown'
    $orden = @(@($hojas | Where-Object { (Get-SonarPlegado $_.Nombre) -eq $buscada }) + @($hojas | Where-Object { (Get-SonarPlegado $_.Nombre) -ne $buscada }))
    $elegida = $null
    $falloBuscada = ''
    foreach ($h in $orden) {
      $miembro = "xl/worksheets/sheet$($h.Pos).xml"
      if ($h.Id -and $rels.ContainsKey($h.Id)) { $miembro = $rels[$h.Id] }
      $doc = Read-SonarXml $zip $miembro
      if ($null -eq $doc) { continue }
      $celdas = Get-SonarCeldasHoja $doc $compartidas
      $cab = Get-SonarCabecera $celdas $Columnas
      $faltan = @('Severity', 'Message', 'Issue Type', 'Path')
      if ($null -ne $cab) { $faltan = @($cab.Faltan) }
      if ($faltan.Count -eq 0) { $elegida = [pscustomobject]@{ Celdas = $celdas; Cab = $cab }; break }
      if ((Get-SonarPlegado $h.Nombre) -eq $buscada) { $falloBuscada = "la hoja '$($h.Nombre)' no sirve: " + ((@($faltan | ForEach-Object { "falta la columna obligatoria '$_'" })) -join ', ') }
    }
    if ($null -eq $elegida) {
      if ($falloBuscada) { throw "En $nombre $falloBuscada." }
      throw "En $nombre no hay ninguna hoja 'Issues Breakdown' ni otra con las columnas obligatorias: Severity, Message, Issue Type y Path."
    }
    $cols = $elegida.Cab.Cols
    $coger = {
      param($c, [string]$n)
      if ($cols.ContainsKey($n) -and $c.ContainsKey($cols[$n])) { return [string]$c[$cols[$n]] }
      return ''
    }
    $res = New-Object System.Collections.Generic.List[object]
    foreach ($num in @($elegida.Celdas.Keys | Sort-Object { [int]$_ })) {
      if ([int]$num -le $elegida.Cab.Fila) { continue }
      $c = $elegida.Celdas[$num]
      $sev = (& $coger $c 'Severity').Trim()
      $msg = & $coger $c 'Message'
      $rut = & $coger $c 'Path'
      if (-not $sev -and -not $msg -and -not $rut) { continue }
      $tags = @((& $coger $c 'Tags').Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ })
      $res.Add([pscustomobject]@{
          Fila = [int]$num; Severidad = $sev; Mensaje = $msg; Lenguaje = (& $coger $c 'Language').Trim(); Tipo = (& $coger $c 'Issue Type').Trim()
          Recurso = (& $coger $c 'Resource').Trim(); Ruta = $rut; Linea = (Get-SonarNumeroLinea (& $coger $c 'Line Number')); Etiquetas = $tags })
    }
    return $res.ToArray()
  }
  finally {
    if ($null -ne $zip) { $zip.Dispose() }
    $fs.Dispose()
  }
}

# Las incidencias que se arreglan: Java (por su lenguaje o, si no lo trae, por acabar en .java) y, o de una severidad de
# $Cfg.SonarSeveridades, o de un tipo de $Cfg.SonarTipos con una severidad que no sea MINOR ni INFO.
function Get-SonarFiltradas($Filas) {
  $tipos = @($Cfg.SonarTipos | ForEach-Object { "$_".Trim().ToUpperInvariant() })
  $sevs = @($Cfg.SonarSeveridades | ForEach-Object { "$_".Trim().ToUpperInvariant() })
  foreach ($f in @($Filas)) {
    $esJava = ("$($f.Lenguaje)".Trim() -ieq 'Java') -or (-not "$($f.Lenguaje)".Trim() -and "$($f.Ruta)".Trim() -match '(?i)\.java$')
    if (-not $esJava) { continue }
    $sev = "$($f.Severidad)".Trim().ToUpperInvariant()
    $tipo = "$($f.Tipo)".Trim().ToUpperInvariant()
    if (($sevs -contains $sev) -or (($tipos -contains $tipo) -and @('MINOR', 'INFO') -notcontains $sev)) { $f }
  }
}

# Codigo sin comentarios que no sean Javadoc y sin ningun espacio: lo que queda es lo que hace el codigo (y su Javadoc). Reformatear no
# lo cambia; cambiar el codigo o anadir un Javadoc, si.
function Get-SonarNormal([string]$Texto) {
  $sin = $script:RxLexico.Replace($Texto, [System.Text.RegularExpressions.MatchEvaluator] {
      param($m)
      $v = $m.Value
      if ($v.StartsWith('/**') -and $v.Length -gt 4) { return $v }
      if ($v.StartsWith('/')) { return '' }
      return $v
    })
  return ($sin -replace '\s+', '')
}

# La unidad de una incidencia: su linea marcada o, si esa linea abre un bloque { que no cierra en ella, el bloque entero hasta su llave de
# cierre, con las anotaciones y el Javadoc que lleva pegados encima. Normalizada (Get-SonarNormal). SinDoc dice que un bloque no tenia
# Javadoc (si despues aparece uno encima, la incidencia ya no esta). Sin linea (0) o fuera de rango, el fichero entero.
function Get-SonarUnidad([string]$Texto, [int]$Linea) {
  $orig = @($Texto -split "`r?`n")
  $entero = [pscustomobject]@{ Unidad = (Get-SonarNormal $Texto); SinDoc = $false }
  if ($Linea -lt 1 -or $Linea -gt $orig.Count) { return $entero }
  $limp = @((Get-Limpio $Texto) -split "`r?`n")
  if ($limp.Count -ne $orig.Count) { return $entero }
  $i = $Linea - 1
  $abiertas = 0
  foreach ($ch in $limp[$i].ToCharArray()) {
    if ($ch -eq '{') { $abiertas++ }
    elseif ($ch -eq '}' -and $abiertas -gt 0) { $abiertas-- }
  }
  if ($abiertas -eq 0) {
    $u = Get-SonarNormal $orig[$i]
    if (-not $u) { return $entero }   # una linea sin codigo (en blanco, de comentario): cualquier cambio del fichero vale
    return [pscustomobject]@{ Unidad = $u; SinDoc = $false }
  }
  # hasta la llave que cierra el bloque (la linea entera)
  $fin = $i
  $d = $abiertas
  for ($k = $i + 1; $k -lt $limp.Count -and $d -gt 0; $k++) {
    foreach ($ch in $limp[$k].ToCharArray()) {
      if ($ch -eq '{') { $d++ }
      elseif ($ch -eq '}') { $d--; if ($d -eq 0) { break } }
    }
    $fin = $k
  }
  # hacia arriba: las anotaciones, y encima de ellas, si lo hay, el Javadoc
  $ini = $i
  $k = $i - 1
  while ($k -ge 0 -and $limp[$k].Trim().StartsWith('@')) { $ini = $k; $k-- }
  while ($k -ge 0 -and $limp[$k].Trim() -eq '') { $k-- }
  $sinDoc = $true
  if ($k -ge 0 -and $limp[$k].Trim().EndsWith('/*JD*/')) {
    foreach ($m in $script:RxLexico.Matches($Texto)) {
      if (-not $m.Value.StartsWith('/**') -or $m.Value.Length -le 4) { continue }
      $antes = $Texto.Substring(0, $m.Index)
      $l0 = $antes.Length - $antes.Replace("`n", '').Length
      $l1 = $l0 + $m.Value.Length - $m.Value.Replace("`n", '').Length
      if ($l1 -eq $k) { $ini = $l0; $sinDoc = $false; break }
    }
  }
  return [pscustomobject]@{ Unidad = (Get-SonarNormal ($orig[$ini..$fin] -join "`n")); SinDoc = $sinDoc }
}

# Sigue en el fichero la unidad de una incidencia? $Normal es el fichero normalizado. $Indice: si la misma unidad esta varias veces (una
# linea corriente como 'return null;'), la de orden $Indice sigue ahi mientras haya mas de $Indice. Con SinDoc, una aparicion pegada a un
# Javadoc ('*/' justo antes) no cuenta: el Javadoc se ha anadido encima.
function Test-SonarSigueAhi([string]$Unidad, [bool]$SinDoc, [string]$Normal, [int]$Indice = 0) {
  if (-not $Unidad) { return $false }
  $n = 0
  $pos = 0
  while ($true) {
    $p = $Normal.IndexOf($Unidad, $pos, [System.StringComparison]::Ordinal)
    if ($p -lt 0) { break }
    $pos = $p + $Unidad.Length
    if ($SinDoc -and $p -ge 2 -and $Normal.Substring($p - 2, 2) -eq '*/') { continue }
    $n++
    if ($n -gt $Indice) { return $true }
  }
  return $false
}

# Los avisos de Javadoc (java:S1176) tambien se dan por hechos por lo que pide el mensaje. Con una firma en varias lineas, un constructor o
# un campo de una linea, la unidad es solo la linea marcada y no cambia al anadir o completar el Javadoc de encima: el paso se atascaba.
# Devuelve los regex que tiene que cumplir ese Javadoc, tal cual esta en el fichero, o $null si el mensaje no es de Javadoc.
function Get-SonarDocPide([string]$Mensaje) {
  $m = [regex]::Match($Mensaje, '^Document (this public |this method return value|the parameter\(s\):(.*)|this method thrown exception\(s\):(.*))')
  if (-not $m.Success) { return $null }
  $fin = '(?![\w$])'
  if ($m.Groups[1].Value -eq 'this method return value') { return @('@return' + $fin) }
  $pide = @()
  if ($m.Groups[2].Success) {
    foreach ($n in ($m.Groups[2].Value -split ',')) { $n = $n.Trim().TrimEnd('.'); if ($n) { $pide += '@param\s+' + [regex]::Escape($n) + $fin } }
  }
  elseif ($m.Groups[3].Success) {
    foreach ($n in ($m.Groups[3].Value -split ',')) { $n = $n.Trim().TrimEnd('.').Split('.')[-1]; if ($n) { $pide += '@(throws|exception)\s+([\w$]+\.)*' + [regex]::Escape($n) + $fin } }
  }
  # 'Document this public ...': un Javadoc con algo de texto
  if ($pide.Count -eq 0) { return @('^/\*\*[\s*]*[^\s*/]') }
  return $pide
}

# Esta hecho lo que pide un aviso de Javadoc ($Pide, de Get-SonarDocPide)? Cada aparicion de la unidad en el fichero normalizado se mira con el
# Javadoc pegado encima (saltando las anotaciones), tal cual esta en $Texto, y se cuentan las que no lo cumplen. Como en Test-SonarSigueAhi, la
# de orden $Indice esta hecha si no lo cumplen $Indice o menos. $Normal es Get-SonarNormal $Texto (si no se da, se calcula).
function Test-SonarDocHecho([string[]]$Pide, [string]$Unidad, [string]$Texto, [int]$Indice = 0, [string]$Normal = '') {
  if (-not $Unidad -or -not $Pide) { return $false }
  if (-not $Normal) { $Normal = Get-SonarNormal $Texto }
  # los Javadoc del fichero tal cual, por su forma sin espacios (la del normalizado)
  $jds = New-Object 'System.Collections.Generic.Dictionary[string,string]'
  foreach ($m in $script:RxLexico.Matches($Texto)) {
    if ($m.Value.StartsWith('/**') -and $m.Value.Length -gt 4) { $jds[($m.Value -replace '\s+', '')] = $m.Value }
  }
  $rxAnot = '(@[\w.$]+(\((?>"(?:\\.|[^"\\])*"|[^()"]+|\((?<d>)|\)(?<-d>))*(?(d)(?!))\))?)+$'
  $fallan = 0
  $pos = 0
  while ($true) {
    $p = $Normal.IndexOf($Unidad, $pos, [System.StringComparison]::Ordinal)
    if ($p -lt 0) { break }
    $pos = $p + $Unidad.Length
    $antes = [regex]::Replace($Normal.Substring(0, $p), $rxAnot, '')
    $jd = ''
    if ($antes.EndsWith('*/')) {
      $i = $antes.LastIndexOf('/**')
      if ($i -ge 0 -and $jds.ContainsKey($antes.Substring($i))) { $jd = $jds[$antes.Substring($i)] }
    }
    $ok = [bool]$jd
    foreach ($r in $Pide) { if ($ok -and -not [regex]::IsMatch($jd, $r)) { $ok = $false } }
    if (-not $ok) { $fallan++ }
  }
  return ($fallan -le $Indice)
}

# Las entradas de SonarProhibido que el diff de un intento incumple: sus motivos, en el orden de la lista y sin repetir. $Diff es un
# diff de git (-U0). $Entradas: @{ Rx; Modo; Motivo; Si }, con el Rx sobre el texto de la linea sin su + o -. Modo: 'anadida' (falla si
# alguna linea + casa), 'neto+' (casan mas + que -), 'neto-' (menos) o 'neto0' (distinto). Las cuentas son de todo el diff, no por
# fichero: mover algo de un fichero a otro da 0. Si una entrada lleva Si (un regex), solo cuenta si algun mensaje de $Mensajes lo cumple.
function Get-SonarProhibidas([string]$Diff, $Entradas, [string[]]$Mensajes = @()) {
  $mas = New-Object System.Collections.Generic.List[string]
  $menos = New-Object System.Collections.Generic.List[string]
  foreach ($l in ($Diff -split "`r?`n")) {
    if ($l -match '^\+\+\+ (b/|/dev/null)' -or $l -match '^--- (a/|/dev/null)') { continue }
    if ($l.StartsWith('+')) { $mas.Add($l.Substring(1)) }
    elseif ($l.StartsWith('-')) { $menos.Add($l.Substring(1)) }
  }
  $res = New-Object System.Collections.Generic.List[string]
  foreach ($e in @($Entradas)) {
    if ($null -eq $e -or -not $e.Rx) { continue }
    if ($e.Si) {
      $aplica = $false
      foreach ($m in @($Mensajes)) { if ([regex]::IsMatch("$m", "$($e.Si)", [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)) { $aplica = $true; break } }
      if (-not $aplica) { continue }
    }
    if ($e.Salvo) {   # lo contrario de Si: un mensaje del lote que casa la deja sin efecto
      $exenta = $false
      foreach ($m in @($Mensajes)) { if ([regex]::IsMatch("$m", "$($e.Salvo)", [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)) { $exenta = $true; break } }
      if ($exenta) { continue }
    }
    $a = @($mas | Where-Object { [regex]::IsMatch($_, "$($e.Rx)", [System.Text.RegularExpressions.RegexOptions]::IgnoreCase) }).Count
    $b = @($menos | Where-Object { [regex]::IsMatch($_, "$($e.Rx)", [System.Text.RegularExpressions.RegexOptions]::IgnoreCase) }).Count
    $modo = "$($e.Modo)"
    if (-not $modo) { $modo = 'anadida' }
    $falla = $false
    if ($modo -eq 'anadida') { $falla = ($a -gt 0) }
    elseif ($modo -eq 'neto+') { $falla = ($a -gt $b) }
    elseif ($modo -eq 'neto-') { $falla = ($a -lt $b) }
    elseif ($modo -eq 'neto0') { $falla = ($a -ne $b) }
    if ($falla -and -not $res.Contains("$($e.Motivo)")) { $res.Add("$($e.Motivo)") }
  }
  return $res.ToArray()
}

# ----- lo que cuelga del repo -----
# La base de las incidencias (.rescate/sonar-base.json): el hash del xlsx y, por cada incidencia, su fichero (el de verdad, tras buscar un
# fichero movido), su linea, su unidad normalizada (Get-SonarUnidad) y, si el modelo la dejo con motivo, 'dejada'. Se rehace cuando
# el xlsx es otro (otro hash); con el mismo, se conserva: lo resuelto lo dice el codigo de ahora frente a la unidad de entonces.
# $script:SonarFilas son las incidencias que se arreglan (filtradas); $script:SonarPorFila, por su numero de fila; $script:SonarHash,
# el SHA256 del xlsx; $script:SonarBase (fila -> entrada), la base en memoria ($null = hay que leerla del disco).

# El fichero de una incidencia: su Path si existe; si no (se movio), el unico fichero de src/main/java o src/test/java con el nombre
# de su Resource. '' si no hay o hay varios.
