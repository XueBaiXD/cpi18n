# Verify one explicitly named, already packaged release. No Maven invocation, network or server.
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true, Position = 0)][string]$Jar,
    [switch]$ArchiveOnly,
    [string]$Java8Home = $env:JAVA8_HOME,
    [string]$Java21Home = $env:JAVA21_HOME,
    [string]$PacketEventsJar,
    [string]$PlaceholderApiJar,
    [string]$Repository = (Join-Path $HOME '.m2/repository')
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Require-File([string]$Path) {
    $f = Get-Item -LiteralPath $Path -ErrorAction Stop
    if ($f.PSIsContainer) { throw "Expected a file: $Path" }
    $f.FullName
}
function Java-Tool([string]$HomeDir, [string]$Tool) {
    if ($env:OS -eq 'Windows_NT') { $Tool += '.exe' }
    Require-File (Join-Path $HomeDir "bin/$Tool")
}
function Artifact([string]$Group, [string]$Name, [string]$Version) {
    # Deliberately pinned API/test jars. Never glob the repository / compile classpath.
    Require-File (Join-Path $Repository "$($Group.Replace('.','/'))/$Name/$Version/$Name-$Version.jar")
}
function Run-Java([string]$Tool, [string[]]$Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Tool exited $LASTEXITCODE ($($Arguments[-1]))" }
}

$artifact = Require-File $Jar
if ([IO.Path]::GetFileName($artifact) -cnotmatch '^cpi18n-1\.5\.4\.jar$') {
    throw 'Select exactly cpi18n-1.5.4.jar; no implicit latest/intermediate artifact.'
}
if (!$Java8Home) { $Java8Home = 'C:\Program Files\Java\azul-1.8.0_492' }
if (!$Java21Home) { $Java21Home = 'C:\Program Files\Java\jdk-21' }
$java8 = Java-Tool $Java8Home 'java'
$java21 = Java-Tool $Java21Home 'java'
$javac = Java-Tool $Java21Home 'javac'

$core = @(
    Artifact org.spigotmc spigot-api '1.8.8-R0.1-SNAPSHOT'
    Artifact org.yaml snakeyaml '1.15'
    Artifact com.google.guava guava '17.0'
    Artifact commons-lang commons-lang '2.6'
    Artifact org.avaje ebean '2.8.1'
    Artifact org.ow2.asm asm '9.7.1'
    Artifact org.ow2.asm asm-tree '9.7.1'
)
$optional = if (!$ArchiveOnly) { @(
    if ($PlaceholderApiJar) { Require-File $PlaceholderApiJar } else { Artifact maven.modrinth placeholderapi '2.11.6' }
    if ($PacketEventsJar) { Require-File $PacketEventsJar } else { Artifact com.github.retrooper packetevents-api '2.14.0' }
    Artifact net.kyori adventure-api '4.17.0'
    Artifact net.kyori adventure-key '4.17.0'
    Artifact net.kyori examination-api '1.3.0'
    Artifact net.kyori examination-string '1.3.0'
) }

$source = Join-Path $PSScriptRoot 'verify'
$tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
$id = 'cpi18n-release-verify-' + [guid]::NewGuid().ToString('N')
$temp = [IO.Path]::Combine($tempRoot, $id)
$envKeys = @('CLASSPATH','JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS','JDK_JAVAC_OPTIONS')
$saved = @{}
$sep = [IO.Path]::PathSeparator
try {
    # These can inject agents, a different classpath, -noverify, etc. Only change the current process.
    foreach ($key in $envKeys) {
        $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, $null, 'Process')
    }
    [void](New-Item -ItemType Directory -Path $temp)
    $classes = (New-Item -ItemType Directory -Path (Join-Path $temp 'classes')).FullName
    # Ant recursively compiles build-tools/*.java in older project versions. Templates keep the
    # harness and (especially) fake APIs out of Maven/the release, regardless of the build layout.
    $sources = foreach ($name in @('ArchiveCheck','LinkCheck','ReleaseProbe','BindingProbe')) {
        $file = Join-Path $temp "$name.java"
        Copy-Item -LiteralPath (Join-Path $source "$name.java.src") -Destination $file
        $file
    }
    $baseArgs = @('--release','8','-encoding','UTF-8','-Xlint:-options','-proc:none','-classpath',($core -join $sep))
    Run-Java $javac ($baseArgs + @('-d',$classes) + $sources)


    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $artifact).Hash
    Write-Host "Verify $artifact`nSHA-256 $hash"
    foreach ($vm in @(@($java8,'1.8'), @($java21,'21'))) {
        $opts = @('-Xverify:all','-ea','-Dfile.encoding=UTF-8')
        if ($vm[1] -eq '21') { $opts += '-Djava.security.manager=allow' }
        $modes = if ($ArchiveOnly) { @('archive') } else { @('archive','core','full','bind-core') }
        foreach ($mode in $modes) {
            $cp = @($classes) + $core
            if ($mode -eq 'full') { $cp += $optional }
            # The fixture uses the real Bukkit API PluginClassLoader and a server-interface
            # proxy. Its parent must NOT be able to load the plugin from the app classpath.
            if ($mode -eq 'core' -or $mode -eq 'full') { $cp += $artifact }
            $scratch = (New-Item -ItemType Directory -Path (Join-Path $temp "$($vm[1])-$mode")).FullName
            Write-Host "== Java $($vm[1]) / $mode (-Xverify:all) =="
            Run-Java $vm[0] ($opts + @('-cp',($cp -join $sep),'releaseverify.ReleaseProbe',$mode,$artifact,$vm[1],$scratch))
        }
    }
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $artifact).Hash -ne $hash) { throw 'Input jar changed during verification.' }
    if ($ArchiveOnly) { Write-Host "PASS archive only: cpi18n 1.5.4 ($hash)" }
    else { Write-Host "PASS cpi18n 1.5.4 ($hash)" }
} finally {
    foreach ($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key, $saved[$key], 'Process') }
    # Never enumerate/delete target or its jars. Only delete the exact private directory we created.
    if (Test-Path -LiteralPath $temp) {
        $actual = (Get-Item -LiteralPath $temp).FullName
        if ($actual -cne [IO.Path]::GetFullPath([IO.Path]::Combine($tempRoot,$id)) -or
                [IO.Path]::GetFileName($actual) -cne $id) { throw "Refusing to remove unexpected path: $actual" }
        Remove-Item -LiteralPath $actual -Recurse -Force
    }
}
