param(
    [string] $FileA = (Join-Path $PSScriptRoot "..\app\src\main\assets\dicts\main_th.combined"),
    [string] $FileB = (Join-Path $PSScriptRoot "..\app\src\main\assets\dicts\words_th.txt"),
    [string] $OutputPath,
    [switch] $InPlace,
    [switch] $Force
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path -LiteralPath $FileA -PathType Leaf)) {
    throw "File A was not found: $FileA"
}
if (-not (Test-Path -LiteralPath $FileB -PathType Leaf)) {
    throw "File B was not found: $FileB"
}
if ($InPlace -and $OutputPath) {
    throw "Use either -InPlace or -OutputPath, not both."
}

$fileAPath = (Resolve-Path -LiteralPath $FileA).Path
$fileBPath = (Resolve-Path -LiteralPath $FileB).Path
$encoding = [System.Text.UTF8Encoding]::new($false)

# Treat whitespace-separated entries in B as individual allowed words.
$allowedWords = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
foreach ($line in [System.IO.File]::ReadAllLines($fileBPath, $encoding)) {
    foreach ($word in ($line -split '\s+')) {
        if (-not [string]::IsNullOrWhiteSpace($word)) {
            [void] $allowedWords.Add($word)
        }
    }
}

if ($InPlace) {
    $destination = $fileAPath
    $backupPath = "$fileAPath.bak"
    if (Test-Path -LiteralPath $backupPath) {
        throw "Backup already exists; refusing to overwrite it: $backupPath"
    }
}
else {
    if (-not $OutputPath) {
        $OutputPath = Join-Path (Split-Path -Parent $fileAPath) "main_th.filtered.combined"
    }
    $destination = [System.IO.Path]::GetFullPath($OutputPath)
    if ([string]::Equals($destination, $fileAPath, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "OutputPath cannot be File A. Use -InPlace to replace File A safely."
    }
    if ((Test-Path -LiteralPath $destination) -and -not $Force) {
        throw "Output already exists; choose another OutputPath or pass -Force: $destination"
    }
}

$kept = [System.Collections.Generic.List[string]]::new()
$keptCount = 0
$removedCount = 0
$wordRecordPattern = '^\s*word=(.*),f=\d+(?:,.*)?$'

foreach ($line in [System.IO.File]::ReadAllLines($fileAPath, $encoding)) {
    if ($line -match $wordRecordPattern) {
        if ($allowedWords.Contains($Matches[1])) {
            $kept.Add($line)
            $keptCount++
        }
        else {
            $removedCount++
        }
    }
    else {
        # Preserve dictionary metadata and any non-word lines unchanged.
        $kept.Add($line)
    }
}

$temporaryPath = "$destination.tmp"
try {
    [System.IO.File]::WriteAllLines($temporaryPath, $kept, $encoding)
    if ($InPlace) {
        [System.IO.File]::Copy($fileAPath, $backupPath, $false)
    }
    Move-Item -LiteralPath $temporaryPath -Destination $destination -Force
}
finally {
    if (Test-Path -LiteralPath $temporaryPath) {
        Remove-Item -LiteralPath $temporaryPath
    }
}

Write-Output "Kept $keptCount word records; removed $removedCount."
Write-Output "Output: $destination"
if ($InPlace) {
    Write-Output "Backup: $backupPath"
}
