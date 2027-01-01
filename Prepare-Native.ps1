#requires -Version 7.0
# Compile-only libxposed API. No device access.
$ErrorActionPreference = 'Stop'
$cache = Join-Path $PSScriptRoot '.buildenv/native016'
$jar = Join-Path $cache 'api-102.jar'
$digest = 'A515DD7A53CD7A47C05E101DFF77D61ACB3091A97B20A885B9EA3494412DB985'
[void][IO.Directory]::CreateDirectory($cache)
if (!(Test-Path -LiteralPath $jar)) {
    $aar = Join-Path $cache 'api-102.0.0.aar'
    if (!(Test-Path -LiteralPath $aar)) {
        Invoke-WebRequest 'https://repo.maven.apache.org/maven2/io/github/libxposed/api/102.0.0/api-102.0.0.aar' -OutFile $aar
    }
    if ((Get-FileHash $aar).Hash -ne '423484A6E1807E7A423C4B88FCD8176D104318259D91791877FED88FE91479D0') {
        throw 'Unexpected API 102 archive'
    }
    $zip = [IO.Compression.ZipFile]::OpenRead($aar)
    try { [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('classes.jar'), $jar) }
    finally { $zip.Dispose() }
}
if ((Get-FileHash $jar).Hash -ne $digest) {throw 'Unexpected API 102 classes'}
Get-FileHash $jar
