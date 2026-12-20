# Compile the source subset against local API dependencies. Never load the plugin JAR or a server.
param([string]$Jdk21 = 'C:\Program Files\Java\jdk-21', [string]$Jdk8 = 'C:\Program Files\Java\azul-1.8.0_492')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$tmpRoot = [IO.Path]::GetTempPath()
$id = 'cpi18n-translation-' + [guid]::NewGuid().ToString('N')
$temp = (New-Item -ItemType Directory -Path (Join-Path $tmpRoot $id)).FullName
try {
    $cp = @('org/spigotmc/spigot-api/1.8.8-R0.1-SNAPSHOT/spigot-api-1.8.8-R0.1-SNAPSHOT.jar',
        'org/yaml/snakeyaml/1.15/snakeyaml-1.15.jar','com/google/guava/guava/17.0/guava-17.0.jar',
        'commons-lang/commons-lang/2.6/commons-lang-2.6.jar','org/avaje/ebean/2.8.1/ebean-2.8.1.jar',
        'com/google/code/gson/gson/2.8.9/gson-2.8.9.jar') | ForEach-Object { (Resolve-Path (Join-Path "$HOME/.m2/repository" $_)).Path }
    $classpath = (@($temp) + $cp) -join [IO.Path]::PathSeparator
    $src = "$root/src/main/java/cn/comicalpixel/cpi18n"
    $sources = @('Translator','DictionaryTranslator','TextComponents','PlayerNames','TextProtection','TranslationCacheFile','TranslationService') | ForEach-Object { "$src/translate/$_.java" }
    $sources += @("$root/src/main/java/net/bai/cpi18n/translate/CustomTerms.java", "$root/src/main/java/net/bai/cpi18n/compat/ScoreboardLayout.java")
    $sources += @("$root/src/main/java/net/bai/cpi18n/translate/GameTemplates.java", "$root/src/main/java/net/bai/cpi18n/translate/RemotePolicy.java")
    $extra = @('TemplateCases','ContextCases','SampleCases','LoreCases','PrisonCases','ProtectionCases','StorageCases','ReloadCases')
    $sources += $extra | ForEach-Object { "$PSScriptRoot/state/$_.java" }
    $sources += @('translate/ChatEcho','translate/ServerProfile','translate/TranslationQueue','translate/UiSamples','translate/ContextTerms','compat/LoreLayout') | ForEach-Object { "$root/src/main/java/net/bai/cpi18n/$_.java" }
    $enc = New-Object Text.UTF8Encoding($false)
    [IO.File]::WriteAllText("$temp/Cpi18n.java", @"
package cn.comicalpixel.cpi18n;
import cn.comicalpixel.cpi18n.translate.*;
public interface Cpi18n extends org.bukkit.plugin.Plugin {
    PlayerNames getPlayerNames(); boolean isDebugEnabled(); TranslationService getTranslationService();
    net.bai.cpi18n.FeatureManager getFeatureManager();
    net.bai.cpi18n.integration.PacketBackend getPacketTranslator();
    cn.comicalpixel.cpi18n.lang.LanguageManager getLanguageManager();
    boolean isPlaceholderRegistered(); boolean reloadDictionary(); void refreshTranslatedViews();
}
"@, $enc)
    $sources += @("$src/lang/DictionaryFile.java", "$root/src/main/java/net/bai/cpi18n/FeatureManager.java", "$temp/Cpi18n.java", "$src/translate/RemoteTranslator.java", "$PSScriptRoot/state/DictionaryCacheCases.java", "$PSScriptRoot/state/RealtimeCases.java")
    $sources += @("$root/src/main/java/net/bai/cpi18n/compat/BoardLabels.java", "$PSScriptRoot/state/BoardCases.java", "$PSScriptRoot/state/RemoteCases.java")
    $sources += @('lang/LanguageManager','lang/LocaleDefinition','storage/LocaleStorageIo','storage/Storage','storage/MemoryStorage') | ForEach-Object { "$src/$_.java" }
    $sources += @('integration/PacketBackend','compat/GuiCompat','packet/DisplayState','packet/WindowState',
        'command/TermDiagnostics','command/TermCommand','command/CommandMessages','command/FeatureCommandRouter',
        'command/MissingCommand','command/ConfigValidator','command/AdminPanel') | ForEach-Object { "$root/src/main/java/net/bai/cpi18n/$_.java" }
    $sources += @("$PSScriptRoot/packet/PacketViewCases.java", "$PSScriptRoot/command/CommandCases.java")
    $sources += @('protocol/PendingPayloads','storage/MySqlStorage') | ForEach-Object { "$src/$_.java" }
    $sources += @('ReloadSettings','translate/PrewarmBatch','storage/FileStorage','storage/DeferredStorage','command/LocalBenchmark',
        'command/TermExport','nms/NmsAccess','nms/MemberReader','nms/ClickWindowHeader') | ForEach-Object { "$root/src/main/java/net/bai/cpi18n/$_.java" }
    $sources += "$PSScriptRoot/state/PayloadAndStorageCases.java"
    $sources += Get-ChildItem -Path "$PSScriptRoot/nms" -Recurse -File -Filter '*.java' | ForEach-Object { $_.FullName }
    & "$Jdk21/bin/javac" --release 8 -Xlint:-options -proc:none -encoding UTF-8 -cp $classpath -d $temp @sources
    if ($LASTEXITCODE) { throw 'Test compilation failed' }
    $failed = @()
    foreach ($jdk in $Jdk8,$Jdk21) {
        foreach ($test in (@('DictionaryCacheCases','RealtimeCases','BoardCases','RemoteCases','PacketViewCases','CommandCases','NmsRegressionTest','PayloadAndStorageCases') + $extra)) {
            $scratch = (New-Item -ItemType Directory -Path (Join-Path $temp ([guid]::NewGuid().ToString('N')))).FullName
            Write-Host "$jdk : $test"
            $class = if ($test -eq 'BoardCases' -or $test -in $extra) { "net.bai.cpi18n.$test" } else { "cn.comicalpixel.cpi18n.translate.$test" }
            if ($test -eq 'PacketViewCases') { $class = 'net.bai.cpi18n.tests.packet.PacketViewCases' }
            if ($test -eq 'CommandCases') { $class = 'net.bai.cpi18n.command.CommandCases' }
            if ($test -eq 'NmsRegressionTest') { $class = 'net.bai.cpi18n.tests.nms.NmsRegressionTest' }
            if ($test -eq 'PayloadAndStorageCases') { $class = 'cn.comicalpixel.cpi18n.protocol.PayloadAndStorageCases' }
            & "$jdk/bin/java" -ea '-Dfile.encoding=UTF-8' -cp $classpath $class $scratch "$root/src/main/resources"
            if ($LASTEXITCODE) { $failed += "$jdk - $test" }
        }
    }
    if ($failed.Count) { throw ("Failed cases: " + ($failed -join ", ")) }
} finally {
    if ((Resolve-Path -LiteralPath $temp).Path -ne [IO.Path]::GetFullPath((Join-Path $tmpRoot $id))) { throw 'Unexpected test folder' }
    Remove-Item -LiteralPath $temp -Recurse -Force
}