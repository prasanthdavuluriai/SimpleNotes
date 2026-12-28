param(
    [Parameter(Mandatory = $true)]
    [string]$Source,

    [string]$Destination = (Join-Path $PSScriptRoot "app\src\main\res\drawable\app_logo.png")
)

if (-not (Test-Path -LiteralPath $Source)) {
    Write-Error "Source image not found: $Source"
    exit 1
}

Add-Type -AssemblyName System.Drawing
$destDir = Split-Path -Parent $Destination
if ($destDir -and -not (Test-Path -LiteralPath $destDir)) {
    New-Item -ItemType Directory -Path $destDir -Force | Out-Null
}

Write-Host "Reading from $Source"
$img = [System.Drawing.Image]::FromFile((Resolve-Path -LiteralPath $Source))
try {
    Write-Host "Saving to $Destination"
    $img.Save($Destination, [System.Drawing.Imaging.ImageFormat]::Png)
} finally {
    $img.Dispose()
}
Write-Host "Done"
