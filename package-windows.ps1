param(
    [string]$WixDirectory,
    [switch]$PortableOnly
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
$originalPath = $env:PATH
try {
    if (!$PortableOnly) {
        if ($WixDirectory) {
            $wixPath = (Resolve-Path -LiteralPath $WixDirectory).Path
            $env:PATH = "$wixPath;$env:PATH"
        }
        Get-Command candle.exe, light.exe -ErrorAction Stop | Out-Null
    }

    & mvn -B -ntp package
    if ($LASTEXITCODE -ne 0) { throw "Maven build failed ($LASTEXITCODE)." }

    $version = '1.0.2'
    $name = 'JavaGlassReader'
    $inputFolder = "target/package-input/$version"
    $outputFolder = Join-Path 'target' ('windows-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
    New-Item -ItemType Directory -Path $outputFolder | Out-Null
    $jar = "java-glass-reader-$version.jar"
    Copy-Item -LiteralPath "target/$jar" -Destination $inputFolder
    $image = Join-Path $outputFolder $name

    $imageArguments = @(
        '--type', 'app-image', '--name', $name, '--app-version', $version, '--dest', $outputFolder,
        '--input', $inputFolder, '--main-jar', $jar, '--main-class', 'io.glassreader.Launcher',
        '--vendor', 'Java Glass Reader', '--add-modules',
        'java.desktop,java.sql,java.naming,java.management,jdk.charsets,jdk.unsupported,jdk.zipfs', '--java-options', '-Xmx256m'
    )
    & jpackage @imageArguments
    if ($LASTEXITCODE -ne 0) { throw "Application image build failed ($LASTEXITCODE)." }

    if (!$PortableOnly) {
        $installerArguments = @(
            '--type', 'msi', '--name', $name, '--app-version', $version, '--dest', $outputFolder,
            '--app-image', $image, '--vendor', 'Java Glass Reader', '--install-dir', 'JavaGlassReaderApp',
            '--win-per-user-install', '--win-menu', '--win-shortcut', '--win-dir-chooser',
            '--win-upgrade-uuid', 'd7894ec3-01bf-4c97-803a-22811718c1ad'
        )
        & jpackage @installerArguments
        if ($LASTEXITCODE -ne 0) { throw "MSI build failed ($LASTEXITCODE)." }
    }

    Get-ChildItem -LiteralPath $outputFolder | Select-Object FullName
} finally {
    $env:PATH = $originalPath
    Pop-Location
}
