#requires -Version 7.0
<#
Read-only, offline verification of the quick launch A/Q APKs. Run from
the project root with JAVA_HOME and ANDROID_HOME set. Does not start ADB.
Use -StandaloneApk and -ProbeApk to verify the files copied for delivery.
Pass -Lsposed to check the narrowly scoped API102 integration instead.
Pass -RequirePublishedSigner to check the project's published signer.
#>
[CmdletBinding()]
param(
    [string]$StandaloneApk = 'quicklaunch/build/outputs/apk/standalone/beta/quicklaunch-standalone-beta.apk',
    [string]$ProbeApk = 'quicklaunch/build/outputs/apk/probe/beta/quicklaunch-probe-beta.apk',
    [switch]$Lsposed,
    [switch]$RequirePublishedSigner
)
if ($Lsposed) {
    if (!$PSBoundParameters.ContainsKey('StandaloneApk')) { $StandaloneApk = 'quicklaunch/build/outputs/apk/standalone/lsposed/quicklaunch-standalone-lsposed.apk' }
    if (!$PSBoundParameters.ContainsKey('ProbeApk')) { $ProbeApk = 'quicklaunch/build/outputs/apk/probe/lsposed/quicklaunch-probe-lsposed.apk' }
}
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$package = 'com.ghzzz.bmw.ql'
$config = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $PSScriptRoot 'quicklaunch/build.gradle.kts')
$version = [regex]::Match($config, '(?m)^\s*versionName = "([0-9.]+)"').Groups[1].Value
$code = [int]([regex]::Match($config, '(?m)^\s*versionCode = (\d+)').Groups[1].Value)
if (!$version -or !$code) { throw "Invalid app version" }
$exe = if ($IsWindows) { '.exe' } else { '' }
$java = Join-Path $env:JAVA_HOME "bin/java$exe"
$tools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
$aapt = Join-Path $tools "aapt$exe"
$signer = Join-Path $tools 'lib/apksigner.jar'
$align = Join-Path $tools "zipalign$exe"
foreach ($file in @($java, $aapt, $signer, $align, $StandaloneApk, $ProbeApk)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing file $file" }
}

function Invoke-CheckTool([string]$Exe, [string[]]$Arguments) {
    $lines = & $Exe @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "$Exe failed ($LASTEXITCODE) $lines" }
    $lines -join [char]10
}

function Assert-Artifact([bool]$Pass, [string]$Detail) {
    if (!$Pass) { throw "Beta verification failed - $Detail" }
}

# Inspect DEX definitions, not references. Calls to the provided API are allowed;
# APKs must not define classes in any of these framework namespaces.
function Contains-FrameworkDefinitions([byte[]]$Dex) {
    if ($Dex.Length -lt 112 -or [Text.Encoding]::ASCII.GetString($Dex, 0, 4) -cne "dex$([char]10)") { throw 'Unexpected DEX header' }
    $strings = [BitConverter]::ToUInt32($Dex, 60)
    $types = [BitConverter]::ToUInt32($Dex, 68)
    $count = [BitConverter]::ToUInt32($Dex, 96)
    $defs = [BitConverter]::ToUInt32($Dex, 100)
    if (($defs + 32L*$count) -gt $Dex.Length) { throw 'Unexpected DEX class definitions' }
    for ($i = 0; $i -lt $count; $i++) {
        $typeId = [BitConverter]::ToUInt32($Dex, [int]($defs + 32L*$i))
        $strId = [BitConverter]::ToUInt32($Dex, [int]($types + 4L*$typeId))
        $p = [BitConverter]::ToUInt32($Dex, [int]($strings + 4L*$strId))
        for ($n=0; $n -lt 5; $n++) { if (($Dex[$p++] -band 128) -eq 0) { break } }
        $end = [Array]::IndexOf($Dex, [byte]0, [int]$p)
        if ($end -lt 0) { throw 'Malformed DEX string' }
        $descriptor = [Text.Encoding]::ASCII.GetString($Dex, [int]$p, [int]($end-$p))
        if ($descriptor -cmatch '^L(io/github/libxposed|de/robv/android/xposed|org/lsposed)/') { return $true }
    }
    return $false
}

function Test-BetaApk([string]$File, [string]$Flavor) {
    $path = (Get-Item -LiteralPath $File).FullName
    $hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    $expectedVersion = "$version-$Flavor"
    if ($Lsposed) { $expectedVersion += '-lsposed' }
    $signature = Invoke-CheckTool $java @('-jar', $signer, 'verify', '--verbose', '--print-certs', $path)
    Assert-Artifact ($signature -cmatch '(?m)^Number of signers: 1$' -and
        $signature -cmatch '(?m)^Verified using v2 scheme .*: true$') "$File signer count or v2 signature"
    $cert = [regex]::Match($signature, '(?m)^Signer #1 certificate SHA-256 digest: ([a-fA-F0-9]{64})$')
    Assert-Artifact $cert.Success "$File signer fingerprint"
    $null = Invoke-CheckTool $align @('-c', '-P', '16', '4', $path)
    $badging = Invoke-CheckTool $aapt @('dump', 'badging', $path)
    $xml = Invoke-CheckTool $aapt @('dump', 'xmltree', $path, 'AndroidManifest.xml')
    $xml = $xml -replace '\(0x[0-9a-fA-F]+\)=', '='
    foreach ($expected in @(
        "package: name='$package' versionCode='$code' versionName='$expectedVersion' ",
        "compileSdkVersion='35'", "sdkVersion:'30'", "targetSdkVersion:'35'",
        "uses-feature: name='android.hardware.type.watch'",
        "launchable-activity: name='$package.QuickEntryActivity'"
    )) { Assert-Artifact ($badging.Contains($expected)) "$File missing $expected" }
    Assert-Artifact ($badging -notmatch '(?m)^application-debuggable|^uses-permission' -and
        $xml -notmatch 'E: (uses-permission|activity-alias|service|receiver|provider|instrumentation)|sharedUserId|testOnly|hostfixture|REVIEW_TEST') "$File unexpected permissions, component or test feature"
    if ($RequirePublishedSigner) {
        Assert-Artifact ($cert.Groups[1].Value -eq '4C04A837258EAF5C8793914BDFE6C042D2BF2CD200035EB29CCEDB659CC6BF33') "$File published signer"
    }
    if ($Lsposed) {
        Assert-Artifact ($xml -notmatch 'xposedmodule|xposedminversion|xposedscope' -and
            $xml -match 'E: package [^\n]+\n\s*A: android:name="com\.xiaomi\.miwear\.settings"') "$File unexpected legacy metadata or missing Settings query"
    } else {
        Assert-Artifact ($xml -notmatch 'xposed|QuickReviewActivity|com\.xiaomi\.miwear\.settings|WRITE_SECURE_SETTINGS') "$File optional feature leaked into independent build"
    }
    Assert-Artifact ($badging.Contains("application-label:'快捷启动'") -and
        $badging.Contains("name='$package.QuickEntryActivity'  label='快捷启动'")) "$File ambiguous application label"
    Assert-Artifact ($xml.Contains("android:name=""$package.QuickLaunchApp""") -and
        $xml.Contains('android:allowBackup=(type 0x12)0x0') -and
        $xml.Contains('android:name="quicklaunch.settingsContract"') -and
        $xml.Contains('android:name="com.google.android.wearable.standalone"')) "$File application metadata"
    $permission = "$package.permission.OPEN_SETTINGS"
    $gate = 'com.xiaomi.miwear.home.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
    $hasHome = $xml.Contains('android:name="com.xiaomi.miwear.home"')
    Assert-Artifact ($hasHome -eq ($Flavor -ceq 'a')) "$File incorrect OEM visibility"
    $permNodes = [regex]::Matches($xml, '(?ms)^    E: permission .*?(?=^    E: |\z)')
    Assert-Artifact ($permNodes.Count -eq 1 -and $permNodes[0].Value.Contains("android:name=""$permission""") -and
        $permNodes[0].Value.Contains('android:protectionLevel=(type 0x11)0x2')) "$File signature permission"
    $tasks = [ordered]@{QuickEntryActivity='entry'; ArcPanelActivity='panel'; QuickLaunchSettingsActivity='settings'}
    $activities = [regex]::Matches($xml, '(?ms)^      E: activity .*?(?=^      E: |\z)')
    Assert-Artifact ($activities.Count -eq (3 + [int]$Lsposed.IsPresent)) "$File activity count"
    if ($Lsposed) {
        $review = @($activities | Where-Object { $_.Value.Contains("android:name=""$package.QuickReviewActivity""") })
        Assert-Artifact ($review.Count -eq 1 -and $review[0].Value.Contains('android:permission="android.permission.WRITE_SECURE_SETTINGS"') -and
            $review[0].Value.Contains('android:exported=(type 0x12)0xffffffff') -and
            $review[0].Value.Contains('android:noHistory=(type 0x12)0xffffffff') -and
            $review[0].Value.Contains('android:excludeFromRecents=(type 0x12)0xffffffff') -and
            $review[0].Value -notmatch 'E: intent-filter') "$File review activity exposure"
    }
    foreach ($class in $tasks.Keys) {
        $nodes = @($activities | Where-Object { $_.Value.Contains("android:name=""$package.$class""") })
        Assert-Artifact ($nodes.Count -eq 1) "$File missing or duplicate $class"
        $node = $nodes[0].Value
        $task = $tasks[$class]
        $export = if ($task -ceq 'panel') { '0x0' } else { '0xffffffff' }
        Assert-Artifact ($node.Contains("android:taskAffinity=""$package.$task""") -and
            $node.Contains("android:exported=(type 0x12)$export")) "$File $class export or task affinity"
        if ($task -ceq 'settings') {
            Assert-Artifact ($node.Contains("android:permission=""$permission""")) "$File unprotected settings"
        } else {
            Assert-Artifact ($node.Contains('android:launchMode=(type 0x10)0x1') -and
                $node.Contains('android:excludeFromRecents=(type 0x12)0xffffffff')) "$File $class task options"
        }
        if ($task -ceq 'entry') {
            Assert-Artifact ($node.Contains('android.intent.action.MAIN') -and
                $node.Contains('android.intent.category.LAUNCHER')) "$File launchable entry"
            if ($Flavor -ceq 'a') {
                Assert-Artifact ($node.Contains("android:permission=""$gate""")) "$File missing OEM gate"
            } else {
                Assert-Artifact (!$node.Contains('android:permission=')) "$File Q entry must remain open"
            }
        } else { Assert-Artifact (!$node.Contains('E: intent-filter')) "$File $class implicit entry" }
    }

    $zip = [IO.Compression.ZipFile]::OpenRead($path)
    try {
        $names = @($zip.Entries.FullName)
        # R8 can shorten resource filenames. Bind all twelve PNGs back to their resource IDs.
        $table = Invoke-CheckTool $aapt @('dump','--values','resources',$path)
        $expectedPng = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach ($material in 'normal','soft','high','classic') {
            foreach ($count in 1..3) {
                $res = 'glass_' + $material + '_' + $count
                $rx = '(?m)^ +resource 0x[0-9a-f]+ ' + [regex]::Escape($package) +
                    ':drawable/' + $res + ':[^\n]*\n +\(string(?:8|16)\) "(res/[a-zA-Z0-9_./-]+\.png)"'
                $m = [regex]::Matches($table, $rx)
                Assert-Artifact ($m.Count -eq 1) "$File missing or duplicate texture $res"
                $png = $m[0].Groups[1].Value
                Assert-Artifact ($expectedPng.Add($png) -and $names -ccontains $png) "$File missing or reused $png"
            }
        }
        Assert-Artifact (@($names -match '\.png$').Count -eq 12) "$File unexpected texture count"
        $blocked = @($names -match '(?i)xposed|^assets/|(^|/)ref-0[1-8]\.|(\.keystore|\.jks|\.pem|\.p12|\.pfx|\.pk8|\.key|\.webp|\.jpe?g)$')
        if ($Lsposed) {
            $expectedModule = [ordered]@{
                'META-INF/xposed/java_init.list' = 'com.ghzzz.bmw.ql.nativeprefs.QuickSettingsHook'
                'META-INF/xposed/module.prop' = (@('minApiVersion=102','targetApiVersion=102','staticScope=true','autoHotReload=false') -join [char]10)
                'META-INF/xposed/scope.list' = 'com.xiaomi.miwear.settings'
            }
            Assert-Artifact ($blocked.Count -eq $expectedModule.Count) "$File unexpected module assets"
            foreach ($key in $expectedModule.Keys) {
                Assert-Artifact (@($blocked -ceq $key).Count -eq 1) "$File missing or duplicate $key"
                $reader = [IO.StreamReader]::new($zip.GetEntry($key).Open())
                try { Assert-Artifact ($reader.ReadToEnd().Replace([string][char]13,'').Trim() -ceq $expectedModule[$key]) "$File wrong $key" }
                finally { $reader.Dispose() }
            }
        } else { Assert-Artifact ($blocked.Count -eq 0) "$File unexpected asset, secret or module metadata $blocked" }
        foreach ($abi in @('armeabi-v7a','arm64-v8a','x86','x86_64')) {
            Assert-Artifact ($names -ccontains "lib/$abi/libdatastore_shared_counter.so") "$File missing $abi"
        }
        Assert-Artifact (@($names -match '^lib/').Count -eq 4) "$File unexpected native library"
        $hasProbe = $false
        $hook = $false
        $found = @{}
        $windowMethods = @{}
        $prefix = $package.Replace('.','/')
        foreach ($entry in $zip.Entries) {
            if ($entry.FullName -cnotmatch '^classes[0-9]*\.dex$') { continue }
            $stream = $entry.Open()
            $buffer = [IO.MemoryStream]::new()
            try { $stream.CopyTo($buffer); $dexBytes = $buffer.ToArray() }
            finally { $stream.Dispose(); $buffer.Dispose() }
            $dex = [Text.Encoding]::ASCII.GetString($dexBytes)
            Assert-Artifact ($dex -notmatch 'hostfixture|ql-host-1|REVIEW_TEST|QuickReviewLab|com\.ghzzz\.bmw\.m\.entry\.v1') "$File test fixture or manager implementation"
            Assert-Artifact (!(Contains-FrameworkDefinitions $dexBytes)) "$File contains a bundled hook framework implementation"
            Assert-Artifact (!$dex.Contains('INCREMENTAL') -and !$dex.Contains('VOFAECNXM')) "$File has a firmware increment dependency"
            if ($Lsposed) {
                if ($dex.Contains('Lcom/ghzzz/bmw/ql/nativeprefs/QuickSettingsHook;') -and
                    $dex.Contains('setShareIdentityEnabled') -and $dex.Contains('getLaunchedFromUid') -and
                    $dex.Contains('getLaunchedFromPackage') -and $dex.Contains('getCallingActivity') -and
                    $dex.Contains('Lio/github/libxposed/api/XposedModule;') -and $dex.Contains('onPackageReady') -and
                    $dex.Contains('MainSettingsActivity$MainSettingsFragment') -and $dex.Contains('onCreatePreferences') -and
                    $dex.Contains('RestrictedWearSwitchPreference') -and $dex.Contains('RestrictedWearPreference') -and
                    $dex.Contains('com.ghzzz.bmw.ql.entry.v1') -and $dex.Contains('REVIEW_SWITCHES_V1') -and
                    $dex.Contains('Lcom/ghzzz/bmw/ql/QuickReviewActivity;')) { $hook = $true }
            } else {
                Assert-Artifact ($dex -notmatch 'Lde/robv/android/xposed/|Lio/github/libxposed/|xposed_init|QuickReviewActivity|REVIEW_SWITCHES_V1|QuickSettingsHook|nativeprefs/') "$File optional DEX reference"
            }
            # Check exact DEX method names after R8, including the old crashing getter.
            foreach ($method in @('getInsetsController','getWindowInsetsController','peekDecorView','isAttachedToWindow','onAttachedToWindow')) {
                if ($dex.Contains("$([char]$method.Length)$method$([char]0)")) { $windowMethods[$method] = $true }
            }
            # DEX string_data_item: one-byte UTF-16 length (12), ASCII log tag and NUL.
            $hasProbe = $hasProbe -or $dex.Contains("$([char]12)QuickLaunchA$([char]0)")
            foreach ($class in $tasks.Keys) {
                if ($dex.Contains("L$prefix/$class;$([char]0)")) { $found[$class] = $true }
            }
        }
        Assert-Artifact ($hook -eq $Lsposed.IsPresent) "$File missing or unexpected native entry"
        Assert-Artifact ($found.Count -eq 3) "$File missing activity descriptors"
        Assert-Artifact (!$windowMethods.ContainsKey('getInsetsController') -and $windowMethods.Count -eq 4) "$File unsafe or missing window initialization"
        Assert-Artifact ($hasProbe -eq ($Flavor -ceq 'a')) "$File incorrect QuickLaunchA marker"
    } finally { $zip.Dispose() }
    Assert-Artifact ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ceq $hash) "$File changed during verification"
    [pscustomobject]@{
        Package = $package; VersionName = $expectedVersion; VersionCode = $code
        SignerSHA256 = $cert.Groups[1].Value.ToUpperInvariant(); ProbeTag = $hasProbe
        NativeSettings = $Lsposed.IsPresent; Bytes = (Get-Item -LiteralPath $path).Length; SHA256 = $hash; File = $path
    }
}

$q = Test-BetaApk $StandaloneApk 'q'
$a = Test-BetaApk $ProbeApk 'a'
Assert-Artifact ($q.SignerSHA256 -ceq $a.SignerSHA256) 'signer certificates differ'
Assert-Artifact ($q.SHA256 -cne $a.SHA256) 'both APKs are identical'
$q
$a
