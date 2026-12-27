param([switch]$DirectDex)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
Push-Location $PSScriptRoot
try {
    $profile = if ($DirectDex) { 'direct' } else { 'compact' }
    $out = New-Item -ItemType Directory -Force "build/distributions/$profile"
    & .\gradlew.bat '-PsplitAbi=true' "-PdirectDex=$($DirectDex.IsPresent.ToString().ToLowerInvariant())" assembleRelease
    if ($LASTEXITCODE) { throw 'Release build failed' }

    foreach ($abi in 'arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86') {
        $apk = Get-Item "app/build/outputs/apk/release/app-$abi-release.apk"
        if ($apk.Length -ge 5000000) { throw "$abi exceeds the APK budget" }
        $zip = [IO.Compression.ZipFile]::OpenRead($apk.FullName)
        try {
            $libs = $zip.Entries.FullName -like 'lib/*/*.so'
            if (!$libs -or ($libs -notlike "lib/$abi/*")) { throw "Unexpected ABI in $apk" }
            foreach ($file in 'module.prop', 'java_init.list', 'scope.list') {
                if (!$zip.GetEntry("META-INF/xposed/$file").Length) { throw "Missing $file in $apk" }
            }
        } finally { $zip.Dispose() }
        Copy-Item -LiteralPath $apk.FullName -Destination $out.FullName
        "$($apk.Name)  $($apk.Length) bytes  $((Get-FileHash $apk.FullName).Hash)"
    }
} finally { Pop-Location }
