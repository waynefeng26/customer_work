# 在本地 Maven 仓库已解析的 io.agentscope jar 中按类简名定位类，并用 javap 打印其公开 API。
# 用法：
#   pwsh scripts/find-api.ps1 ToolParam            # 查类所在包 + 公开成员
#   pwsh scripts/find-api.ps1 ReActAgent -Member iter   # 只显示成员名匹配 iter 的行（忽略大小写）
#   pwsh scripts/find-api.ps1 'ReActAgent$Builder' -Member max
# 版本默认取根 pom.xml 的 <agentscope.version>，可用 -Version 覆盖。
param(
    [Parameter(Mandatory = $true)][string]$ClassName,
    [string]$Member,
    [string]$Version
)

$ErrorActionPreference = 'Stop'

function Find-Root {
    $d = (Get-Location).Path
    while ($d) {
        if (Test-Path (Join-Path $d 'pom.xml')) {
            $pom = Get-Content (Join-Path $d 'pom.xml') -Raw
            if ($pom -match '<agentscope\.version>([^<]+)</agentscope\.version>') { return $Matches[1] }
        }
        $p = Split-Path $d -Parent
        if ($p -eq $d) { break }
        $d = $p
    }
    return $null
}

if (-not $Version) { $Version = Find-Root }
if (-not $Version) { throw '未找到 <agentscope.version>，请用 -Version 指定' }

# 候选本地仓库：settings 里的 localRepository、默认 ~/.m2、常见自定义位置
$repos = @()
$settings = Join-Path $env:USERPROFILE '.m2\settings.xml'
if (Test-Path $settings) {
    $s = Get-Content $settings -Raw
    if ($s -match '<localRepository>([^<]+)</localRepository>') { $repos += $Matches[1].Trim() }
}
$repos += (Join-Path $env:USERPROFILE '.m2\repository')
$repos += 'D:\maven_repo'
$repos = $repos | Where-Object { Test-Path (Join-Path $_ 'io\agentscope') } | Select-Object -Unique
if (-not $repos) { throw '本地仓库中没有 io/agentscope，请先执行一次 mvn compile 拉取依赖' }

$jars = foreach ($r in $repos) {
    Get-ChildItem (Join-Path $r 'io\agentscope') -Recurse -Filter "*-$Version.jar" -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notmatch 'sources|javadoc' }
}
$jars = $jars | Sort-Object FullName -Unique

Add-Type -AssemblyName System.IO.Compression.FileSystem
$suffix = '/' + ($ClassName -replace '\.', '/') + '.class'
$hits = @()
foreach ($j in $jars) {
    $z = [IO.Compression.ZipFile]::OpenRead($j.FullName)
    try {
        foreach ($e in $z.Entries) {
            if ($e.FullName.EndsWith($suffix) -or $e.FullName -eq $suffix.TrimStart('/')) {
                $hits += [pscustomobject]@{
                    Jar   = $j.FullName
                    Class = ($e.FullName -replace '\.class$', '' -replace '/', '.')
                }
            }
        }
    } finally { $z.Dispose() }
}

if (-not $hits) {
    Write-Output "版本 $Version 的 io.agentscope jar 中没有类 '$ClassName'（已扫描 $($jars.Count) 个 jar）。"
    Write-Output '可能已改名/移包：查 docs/MIGRATION-2.0.md 与官方 llms.txt，或换个关键字再搜。'
    exit 1
}

# 多个本地仓库可能含同一 jar，按类名去重只留第一份
$hits = $hits | Group-Object Class | ForEach-Object { $_.Group[0] }

foreach ($h in $hits) {
    Write-Output "=== $($h.Class)"
    Write-Output "    jar: $($h.Jar)"
    $out = & javap -public -cp $h.Jar $h.Class
    if ($Member) { $out = $out | Where-Object { $_ -match "(?i)$Member" } }
    $out | ForEach-Object { Write-Output $_ }
}
