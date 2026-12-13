param([switch]$QA, [string]$Sdk = $env:ANDROID_HOME, [string]$Jdk = $env:JAVA_HOME, [string]$Dest = (Join-Path $PSScriptRoot "../../apk"))
$ErrorActionPreference = 'Stop'
if (!$Sdk -or !$Jdk) { throw 'Set -Sdk and -Jdk to Android SDK and Java 17 paths.' }
$env:JAVA_HOME=$Jdk
$tools = Join-Path $Sdk 'build-tools/36.0.0'
$android = Join-Path $Sdk 'platforms/android-35/android.jar'
function Invoke-BuildTool([string]$Exe) {
    & $Exe @args
    if ($LASTEXITCODE -ne 0) { throw "Build failed in $Exe" }
}
function Get-VerifiedArtifact([string]$GradlePath, [uri]$Uri, [string]$Sha256) {
    if ($Uri.Scheme -ne 'https' -or $Uri.Host -notin @('dl.google.com','repo.maven.apache.org')) {
        throw 'Unexpected artifact repository.'
    }
    $name = [IO.Path]::GetFileName($Uri.AbsolutePath)
    $gradleDir = Join-Path $cache $GradlePath
    $file = $null
    if (Test-Path -LiteralPath $gradleDir -PathType Container) {
        $file = Get-ChildItem -LiteralPath $gradleDir -File -Recurse -Filter $name | Select-Object -First 1
    }
    $local = Join-Path $dependencies $name
    $downloaded = $false
    if (!$file -and (Test-Path -LiteralPath $local -PathType Leaf)) {
        $file = Get-Item -LiteralPath $local
    }
    if (!$file) {
        $temporary = Join-Path $out $name
        Invoke-WebRequest -UseBasicParsing -Uri $Uri -MaximumRedirection 0 -TimeoutSec 90 -OutFile $temporary
        $file = Get-Item -LiteralPath $temporary
        $downloaded = $true
    }
    if ((Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash -ne $Sha256) {
        throw "SHA-256 mismatch for $($file.FullName). Refusing to use this artifact."
    }
    if ($downloaded) {
        [void](New-Item -ItemType Directory -Force -Path $dependencies)
        [IO.File]::Copy($file.FullName, $local, $false)
    }
    return $file
}
$mode = if($QA){'qa'}else{'release'}
[void](New-Item -ItemType Directory -Force -Path $Dest)
$Dest=(Resolve-Path $Dest).Path
$out = Join-Path $Dest ($mode+'-'+[guid]::NewGuid().ToString('N').Substring(0,8))
[void](New-Item -ItemType Directory -Force -Path "$out/classes","$out/gen","$out/dex")
$manifest = Get-Content -Raw -Encoding UTF8 "$PSScriptRoot/AndroidManifest.xml"
if($QA){ $manifest = $manifest.Replace('</manifest>', '<instrumentation android:name=".PhoneCheck" android:targetPackage="net.ftshuffle.app" /></manifest>') }
[IO.File]::WriteAllText("$out/AndroidManifest.xml",$manifest)
Invoke-BuildTool "$tools/aapt2.exe" compile --dir "$PSScriptRoot/res" -o "$out/resources.zip"
Invoke-BuildTool "$tools/aapt2.exe" link -I $android --manifest "$out/AndroidManifest.xml" --java "$out/gen" -o "$out/base.apk" "$out/resources.zip"
$roots=@("$out/gen","$PSScriptRoot/src")
if ($QA) { $roots+="$PSScriptRoot/qa"; $roots+="$PSScriptRoot/tests" }
$src=Get-ChildItem -Path $roots -Recurse -Filter '*.java' | Select-Object -ExpandProperty FullName
Add-Type -AssemblyName System.IO.Compression.FileSystem
$gradleHome = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$env:USERPROFILE/.gradle" }
$cache = Join-Path $gradleHome 'caches/modules-2/files-2.1'
$dependencies = Join-Path $Dest 'dependencies'
$webkit = Get-VerifiedArtifact 'androidx.webkit/webkit/1.12.1' 'https://dl.google.com/dl/android/maven2/androidx/webkit/webkit/1.12.1/webkit-1.12.1.aar' '18A0A51AD129E0C8563F031D46C8A7E61169F56AE84E562A0D75686941262111'
$annotations = Get-VerifiedArtifact 'androidx.annotation/annotation-jvm/1.8.1' 'https://dl.google.com/dl/android/maven2/androidx/annotation/annotation-jvm/1.8.1/annotation-jvm-1.8.1.jar' '9AAB326D9492800991854360AC248F493CE7F7C3183519309B78ACE9E240F6F6'
$kotlin = Get-VerifiedArtifact 'org.jetbrains.kotlin/kotlin-stdlib/1.9.0' 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.0/kotlin-stdlib-1.9.0.jar' '35AEFFBE2DB5AA446072CEE50FCEE48B7FA9E2FC51CA37C0CC7D7D0BC39D952E'
$licenseEntry = 'META-INF/androidx/webkit/webkit/LICENSE.txt'
$aar=[IO.Compression.ZipFile]::OpenRead($webkit.FullName)
try {
    [IO.Compression.ZipFileExtensions]::ExtractToFile($aar.GetEntry('classes.jar'),"$out/webkit.jar")
    [IO.Compression.ZipFileExtensions]::ExtractToFile($aar.GetEntry($licenseEntry),"$out/webkit-LICENSE.txt")
} finally { $aar.Dispose() }
Invoke-BuildTool "$Jdk/bin/javac.exe" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$tools/core-lambda-stubs.jar;$android" -classpath "$out/webkit.jar;$($annotations.FullName);$($kotlin.FullName)" -d "$out/classes" @src
Invoke-BuildTool "$Jdk/bin/jar.exe" cf "$out/app.jar" -C "$out/classes" .
Invoke-BuildTool "$Jdk/bin/java.exe" -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --min-api 26 --release --lib $android --output "$out/dex" "$out/app.jar" "$out/webkit.jar"
$zip=[IO.Compression.ZipFile]::Open("$out/base.apk",[IO.Compression.ZipArchiveMode]::Update)
try {
    [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$out/dex/classes.dex","classes.dex")
    [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$out/webkit-LICENSE.txt",$licenseEntry)
} finally { $zip.Dispose() }
Invoke-BuildTool "$tools/zipalign.exe" -p 4 "$out/base.apk" "$out/aligned.apk"
$store="$Dest/shuffle.p12"
$secret="$Dest/key.dpapi"
if (!(Test-Path $store) -and !(Test-Path $secret)){
    $bytes=New-Object byte[] 32
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $pw=ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
    ConvertFrom-SecureString $pw | Set-Content -Encoding ascii -LiteralPath $secret
}
$pass=Get-Content $secret | ConvertTo-SecureString
$env:SHUFFLE_KEY=([System.Net.NetworkCredential]::new('local',$pass)).Password
try {
    if (!(Test-Path $store)){
        Invoke-BuildTool "$Jdk/bin/keytool.exe" -genkeypair -keystore $store -storetype PKCS12 "-storepass:env" SHUFFLE_KEY -alias shuffle -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Shuffle"
    }
    Invoke-BuildTool "$Jdk/bin/java.exe" -jar "$tools/lib/apksigner.jar" sign --ks $store --ks-pass env:SHUFFLE_KEY --ks-key-alias shuffle --out "$Dest/Shuffle-$mode.apk" "$out/aligned.apk"
} finally { $env:SHUFFLE_KEY=$null }
Invoke-BuildTool "$Jdk/bin/java.exe" -jar "$tools/lib/apksigner.jar" verify --verbose "$Dest/Shuffle-$mode.apk"
Write-Output "$Dest/Shuffle-$mode.apk"
