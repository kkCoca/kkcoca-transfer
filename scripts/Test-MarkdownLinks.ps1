[CmdletBinding()]
param(
    [string]$Root = "."
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$resolvedRoot = [System.IO.Path]::GetFullPath($Root)
$brokenLinks = New-Object System.Collections.Generic.List[object]
$markdownFiles = @(
    Get-ChildItem -LiteralPath $resolvedRoot -Recurse -File -Filter '*.md' |
        Where-Object { $_.FullName -notmatch '[\\/]target[\\/]' }
)

foreach ($file in $markdownFiles) {
    $lineNumber = 0
    foreach ($line in Get-Content -LiteralPath $file.FullName -Encoding UTF8) {
        $lineNumber++
        foreach ($match in [Regex]::Matches($line,
                '\[[^\]]+\]\((?!https?://|mailto:|#)(?<target>[^)]+)\)')) {
            $target = $match.Groups['target'].Value.Trim()
            if ($target.StartsWith('<') -and $target.EndsWith('>')) {
                $target = $target.Substring(1, $target.Length - 2)
            }
            $target = ($target -split '#', 2)[0]
            $target = ($target -split '\?', 2)[0]
            if ([string]::IsNullOrWhiteSpace($target)) {
                continue
            }
            $decodedTarget = [Uri]::UnescapeDataString($target)
            $resolvedTarget = [System.IO.Path]::GetFullPath(
                (Join-Path $file.DirectoryName $decodedTarget))
            if (-not (Test-Path -LiteralPath $resolvedTarget)) {
                $brokenLinks.Add([pscustomobject]@{
                    File = $file.FullName.Substring($resolvedRoot.Length + 1)
                    Line = $lineNumber
                    Target = $target
                })
            }
        }
    }
}

if ($brokenLinks.Count -gt 0) {
    $brokenLinks | Format-Table -AutoSize | Out-Host
    throw "Markdown local link audit failed: $($brokenLinks.Count) broken link(s)."
}

[pscustomobject]@{
    Root = $resolvedRoot
    Documents = $markdownFiles.Count
    BrokenLinks = 0
}
