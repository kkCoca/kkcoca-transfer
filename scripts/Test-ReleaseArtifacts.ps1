[CmdletBinding()]
param(
    [string]$Root = "."
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$resolvedRoot = [System.IO.Path]::GetFullPath($Root)
[xml]$pom = Get-Content -LiteralPath (Join-Path $resolvedRoot 'pom.xml') -Raw -Encoding UTF8
$version = $pom.project.version
if ([string]::IsNullOrWhiteSpace($version)) {
    throw 'Unable to resolve project version from pom.xml.'
}

$target = Join-Path $resolvedRoot 'target'
$artifacts = @(
    "kkcoca-transfer-$version.jar",
    "kkcoca-transfer-$version-sources.jar",
    "kkcoca-transfer-$version-javadoc.jar"
)
$missing = @($artifacts | Where-Object {
    -not (Test-Path -LiteralPath (Join-Path $target $_) -PathType Leaf)
})
if ($missing.Count -gt 0) {
    throw "Release artifacts are missing: $($missing -join ', ')"
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
function Read-ArchiveEntries {
    param([string]$Path)

    $archive = [System.IO.Compression.ZipFile]::OpenRead($Path)
    try {
        return @($archive.Entries | ForEach-Object { $_.FullName })
    } finally {
        $archive.Dispose()
    }
}

$entries = @(Read-ArchiveEntries -Path (Join-Path $target $artifacts[0]))
$requiredEntries = @(
    'META-INF/spring.factories',
    'META-INF/services/liquibase.database.Database',
    'META-INF/LICENSE'
)
$missingEntries = @($requiredEntries | Where-Object { $entries -notcontains $_ })
if ($missingEntries.Count -gt 0) {
    throw "Main JAR is missing required entries: $($missingEntries -join ', ')"
}
$controlScripts = @($entries | Where-Object { $_ -match '^sql/control/[^/]+\.sql$' })
if ($controlScripts.Count -ne 9) {
    throw "Main JAR must contain 9 control SQL scripts; actual=$($controlScripts.Count)."
}
$forbiddenEntries = @($entries | Where-Object {
    $_ -match '^com/' -or $_ -match '^sql/(init|upgrade)/' -or $_ -match '\.jar$'
})
if ($forbiddenEntries.Count -gt 0) {
    throw "Main JAR contains forbidden entries: $($forbiddenEntries -join ', ')"
}

$sourceEntries = @(Read-ArchiveEntries -Path (Join-Path $target $artifacts[1]))
if (@($sourceEntries | Where-Object { $_ -match '\.java$' }).Count -eq 0) {
    throw 'Sources JAR contains no Java sources.'
}
$javadocEntries = @(Read-ArchiveEntries -Path (Join-Path $target $artifacts[2]))
if ($javadocEntries -notcontains 'index.html') {
    throw 'Javadoc JAR is missing index.html.'
}

[pscustomobject]@{
    Root = $resolvedRoot
    Version = $version
    Artifacts = $artifacts.Count
    SourceFiles = @($sourceEntries | Where-Object { $_ -match '\.java$' }).Count
    JavadocIndex = 'PASS'
    ControlScripts = $controlScripts.Count
    ForbiddenEntries = 0
}
