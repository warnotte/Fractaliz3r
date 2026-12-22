# Puts NVIDIA's DLSS library and its licence in dlss\, from NVIDIA's own repository, in the
# version fzdlss.dll was built and tested with. Not in git: the licence allows it to travel
# with the application, not on its own.
#   powershell -ExecutionPolicy Bypass -File native\dlss\fetch.ps1
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$commit = '374959484e79a640feaba44c93ac8cfb0a03f5b5'   # v310.9.1
$sha256 = '4bc7ea5fcb2f32cf86bc2cb072e8d2860914a0be511cbdcb2fc206c1d9d83b80'
$from = "https://raw.githubusercontent.com/NVIDIA/DLSS/$commit"
$dir = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\dlss'))
New-Item -ItemType Directory -Force $dir | Out-Null
$dll = Join-Path $dir 'nvngx_dlssd.dll'

Invoke-WebRequest -UseBasicParsing "$from/LICENSE.txt" -OutFile (Join-Path $dir 'NVIDIA_DLSS_LICENSE.txt')
if ((Test-Path $dll) -and (Get-FileHash $dll -Algorithm SHA256).Hash -eq $sha256) {
    Write-Host "DLSS already there: $dll"
    exit 0
}
$part = "$dll.part"
Invoke-WebRequest -UseBasicParsing "$from/lib/Windows_x86_64/rel/nvngx_dlssd.dll" -OutFile $part
if ((Get-FileHash $part -Algorithm SHA256).Hash -ne $sha256) {
    Remove-Item $part
    throw 'nvngx_dlssd.dll is not the file expected: nothing installed'
}
Move-Item -Force $part $dll
Write-Host "DLSS installed: $dll"
