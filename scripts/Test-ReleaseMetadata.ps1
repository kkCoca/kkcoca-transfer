[CmdletBinding()]
param(
    [string]$Root = ".",

    [Parameter(Mandatory = $true)]
    [string]$Tag
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$resolvedRoot = [System.IO.Path]::GetFullPath($Root)
[xml]$pom = Get-Content -LiteralPath (Join-Path $resolvedRoot 'pom.xml') -Raw -Encoding UTF8
$version = $pom.project.version
$normalizedTag = $Tag -replace '^refs/tags/', '' -replace '^v', ''

if ([string]::IsNullOrWhiteSpace($version) -or $version.EndsWith('-SNAPSHOT')) {
    throw "Tagged release requires a non-SNAPSHOT POM version; actual=$version."
}
if ($normalizedTag -ne $version) {
    throw "Release tag and POM version differ: tag=$normalizedTag, pom=$version."
}

$changelog = Get-Content -LiteralPath (Join-Path $resolvedRoot 'CHANGELOG.md') -Raw -Encoding UTF8
if ($changelog -notmatch "(?m)^## \[$([Regex]::Escape($version))\]") {
    throw "CHANGELOG.md is missing release section [$version]."
}

[pscustomobject]@{
    Root = $resolvedRoot
    Tag = $normalizedTag
    Version = $version
    Changelog = 'PASS'
}
