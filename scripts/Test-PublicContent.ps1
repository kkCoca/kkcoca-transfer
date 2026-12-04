[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Root
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$resolvedRoot = [System.IO.Path]::GetFullPath($Root)
if (-not (Test-Path -LiteralPath $resolvedRoot -PathType Container)) {
    throw "Public content root not found: $resolvedRoot"
}

$binaryExtensions = @(
    '.class', '.gif', '.ico', '.jar', '.jpeg', '.jpg', '.jks', '.p12', '.pdf', '.png', '.zip'
)
$credentialExtensions = @(
    '.conf', '.config', '.env', '.ini', '.json', '.md', '.properties',
    '.xml', '.yaml', '.yml'
)

$contentRules = @(
    [pscustomobject]@{
        Name = 'product-identity'
        Pattern = '(?i)(com\.seeyon|maven\.seeyon|\bseeyon[a-z0-9_-]*\b)'
        Message = 'contains an internal product or organization identifier'
    },
    [pscustomobject]@{
        Name = 'internal-module'
        Pattern = '(?i)(microservice-datatransfer|datatransfer-application|\.doc[/\\])'
        Message = 'references an internal repository path or application module'
    },
    [pscustomobject]@{
        Name = 'internal-work-item'
        Pattern = '(?i)\b(?:M\d{2}|S\d|R\d{2})-\d{2}\b'
        Message = 'contains an internal work-item identifier'
    },
    [pscustomobject]@{
        Name = 'private-ipv4'
        Pattern = '(?<!\d)(?:10\.(?:\d{1,3}\.){2}\d{1,3}|192\.168\.(?:\d{1,3}\.)\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.(?:\d{1,3}\.)\d{1,3})(?!\d)'
        Message = 'contains a private IPv4 address'
    },
    [pscustomobject]@{
        Name = 'internal-url'
        Pattern = '(?i)https?://(?!(?:localhost|127\.0\.0\.1|\[::1\])(?::\d+)?(?:/|$))(?:[^/\s"''<>@]+@)?(?:[a-z0-9-]+\.)*(?:internal|corp|local|lan)(?::\d+)?(?:/|$)'
        Message = 'contains an internal repository or service URL'
    },
    [pscustomobject]@{
        Name = 'windows-absolute-path'
        Pattern = '(?i)(?<![A-Z0-9_.-])[A-Z]:[/\\]'
        Message = 'contains a developer-machine absolute path'
    },
    [pscustomobject]@{
        Name = 'unix-home-path'
        Pattern = '(?i)(?<![A-Z0-9_.-])/(?:home|Users|workspace|workspaces|tmp|var/tmp)/'
        Message = 'contains a developer-machine home path'
    },
    [pscustomobject]@{
        Name = 'private-key'
        Pattern = '-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----'
        Message = 'contains private-key material'
    },
    [pscustomobject]@{
        Name = 'xml-literal-credential'
        Pattern = '(?i)<(password|passwd|pwd|token|secret|access[_-]?key|private[_-]?key)>\s*(?!\$\{|<|%|\{\{|REDACTED\b|MASKED\b|CHANGE[_-]?ME\b|YOUR[_-]|EXAMPLE\b|DUMMY\b|TEST\b|NULL\b)[^<\s]+\s*</\1>'
        Message = 'contains a non-placeholder XML credential value'
    },
    [pscustomobject]@{
        Name = 'xml-attribute-literal-credential'
        Pattern = '(?i)<[^>]*(?:\b(?:name|key)\s*=\s*["''](?:password|passwd|pwd|token|secret|access[_-]?key|private[_-]?key)["''][^>]*\bvalue\s*=\s*["''](?!\$\{|<|%|\{\{|REDACTED\b|MASKED\b|CHANGE[_-]?ME\b|YOUR[_-]|EXAMPLE\b|DUMMY\b|TEST\b|NULL\b)[^"'']+["'']|\bvalue\s*=\s*["''](?!\$\{|<|%|\{\{|REDACTED\b|MASKED\b|CHANGE[_-]?ME\b|YOUR[_-]|EXAMPLE\b|DUMMY\b|TEST\b|NULL\b)[^"'']+["''][^>]*\b(?:name|key)\s*=\s*["''](?:password|passwd|pwd|token|secret|access[_-]?key|private[_-]?key)["''])[^>]*>'
        Message = 'contains a non-placeholder XML credential attribute'
    }
)

$credentialPattern = @'
(?ix)
["']?\b(password|passwd|pwd|token|secret|access[_-]?key|private[_-]?key)\b["']?
\s*[:=]\s*
["']?
(?!
    \$\{ |
    < |
    % |
    \{\{ |
    REDACTED\b |
    MASKED\b |
    CHANGE[_-]?ME\b |
    YOUR[_-] |
    EXAMPLE\b |
    DUMMY\b |
    TEST\b |
    NULL\b |
    password\b |
    passwd\b |
    pwd\b |
    token\b |
    secret\b |
    ["']{2}
)
[^\s"']+
'@

$findings = New-Object System.Collections.Generic.List[object]
# The scanner contains the forbidden signatures by definition. The internal-only publication
# metadata is not exported. No source, public test, public document, or configuration is exempt.
$files = @(
    Get-ChildItem -LiteralPath $resolvedRoot -Recurse -File -Force |
        Where-Object {
            $relativePath = $_.FullName.Substring($resolvedRoot.Length).TrimStart('\', '/').Replace('\', '/')
            $extension = [System.IO.Path]::GetExtension($_.Name)
            $binaryExtensions -notcontains $extension -and
                $relativePath -notmatch '^(?:target|\.git|publication)[/\\]' -and
                $relativePath -ne 'scripts/Test-PublicContent.ps1'
        }
)

foreach ($file in $files) {
    $relativePath = $file.FullName.Substring($resolvedRoot.Length).TrimStart('\', '/').Replace('\', '/')
    $lineNumber = 0
    foreach ($line in Get-Content -LiteralPath $file.FullName -Encoding UTF8) {
        $lineNumber++
        foreach ($rule in $contentRules) {
            if ($line -match $rule.Pattern) {
                $findings.Add([pscustomobject]@{
                    Rule = $rule.Name
                    Path = $relativePath
                    Line = $lineNumber
                    Message = $rule.Message
                })
            }
        }
        if ($credentialExtensions -contains [System.IO.Path]::GetExtension($file.Name) -and
                $line -match $credentialPattern) {
            $findings.Add([pscustomobject]@{
                Rule = 'literal-credential'
                Path = $relativePath
                Line = $lineNumber
                Message = 'contains a non-placeholder credential value'
            })
        }
    }
}

if ($findings.Count -gt 0) {
    $details = @($findings | Select-Object -First 20 | ForEach-Object {
        "[$($_.Rule)] $($_.Path):$($_.Line) - $($_.Message)"
    })
    if ($findings.Count -gt $details.Count) {
        $details += "... and $($findings.Count - $details.Count) more finding(s)"
    }
    throw "Public content audit failed:`n$($details -join [Environment]::NewLine)"
}

[pscustomobject]@{
    Root = $resolvedRoot
    ScannedFiles = $files.Count
    Findings = 0
    ContentAudit = 'PASS'
}
