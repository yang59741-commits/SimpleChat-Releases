#requires -Version 7.2
[CmdletBinding()]
param(
    [string]$NotesFile,
    [ValidatePattern('^[0-9a-fA-F]{64}$')][string]$ExpectedApkSha256
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = 'yang59741-commits/SimpleChat-Releases'
$remote = "https://github.com/$repo.git"
$branch = 'codex/source'
$workflow = '.github/workflows/sync-public-release.yml'
$certificate = '3be8a7df0b949cb258de2c2fe4021ee093e5bf5ebfef13f5a54aff2ac3e2df11'
$tagPattern = '^v((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))-public$'
$root = Split-Path -Parent $PSScriptRoot

function Invoke-Tool([string]$Program) {
    & $Program @args
    if ($LASTEXITCODE -ne 0) { throw "$Program exited with code $LASTEXITCODE" }
}

function Assert-CleanTree {
    $changes = Invoke-Tool git status --porcelain=v1 --untracked-files=all -- . ':(exclude)work/reference' |
        Where-Object { $_ -cne '?? AGENTS.md' }
    if ($changes) { throw "Commit the public changes before releasing: $changes" }
    $privateFiles = Invoke-Tool git ls-files -- . ':(exclude)work/reference' |
        Where-Object { $_ -match '(^|/)(keystore\.properties|local\.properties|keystore/|\.env$)|\.(jks|keystore|p12|pepk|key)$' }
    if ($privateFiles) { throw 'Private configuration or signing files are tracked' }
}

function Get-VersionInfo([string]$revision) {
    $build = (Invoke-Tool git show "${revision}:app/build.gradle.kts") -join "`n"
    if ($build -cnotmatch '(?m)^\s*applicationId = "com\.simplechat\.app\.publicedition"\s*$') { throw 'Wrong app ID' }
    if ($build -cnotmatch '(?m)^\s*versionCode = ([1-9][0-9]*)\s*$') { throw 'Missing versionCode' }
    $code = [int]$Matches[1]
    if ($build -cnotmatch '(?m)^\s*versionName = "([^"]+)"\s*$') { throw 'Missing versionName' }
    $name = $Matches[1]
    if ("v$name" -cnotmatch $tagPattern) { throw 'Expected X.Y.Z-public' }
    return @{ Name = $name; Code = $code; Number = [version]$Matches[1] }
}

function Invoke-ReleaseApi([string]$Path, [string]$Method = 'GET', $Data = $null) {
    $params = @{ Uri = "https://api.github.com/repos/$repo$Path"; Headers = $headers; Method = $Method }
    if ($null -ne $Data) {
        $params.Body = [Text.Encoding]::UTF8.GetBytes(($Data | ConvertTo-Json -Compress))
        $params.ContentType = 'application/json; charset=utf-8'
    }
    Invoke-RestMethod @params
}

function Get-ReleaseList {
    for ($page = 1; ; $page++) {
        $batch = Invoke-ReleaseApi "/releases?per_page=100&page=$page"
        foreach ($item in $batch) { $item }
        if ($batch.Count -lt 100) { break }
    }
}

function Assert-DefaultWorkflow {
    $defaultBranch = (Invoke-ReleaseApi '').default_branch
    if ($defaultBranch -cnotin @('main', $branch)) { throw "Check default branch $defaultBranch" }
    if ($defaultBranch -ceq 'main') {
        $installed = Invoke-ReleaseApi "/contents/${workflow}?ref=main"
        if ($installed.sha -cne (Invoke-Tool git rev-parse "HEAD:$workflow")) {
            throw 'Install the reviewed sync-public-release.yml on main first (see scripts/RELEASE.md)'
        }
    }
}

function Assert-Latest {
    $latest = Invoke-ReleaseApi '/releases/latest'
    if ($latest.id -ne $previousLatest.id -or $latest.tag_name -like '*-public') {
        throw 'GitHub Latest changed. Stop and inspect the repository without editing the personal release.'
    }
}

function Assert-Apk([string]$Path) {
    $signers = Invoke-Tool "$tools/apksigner.bat" verify --print-certs $Path
    $digests = @($signers | ForEach-Object {
        if ($_ -match 'certificate SHA-256 digest:\s*([0-9a-f]{64})\s*$') { $Matches[1].ToLowerInvariant() }
    } | Sort-Object -Unique)
    if ($digests.Count -ne 1 -or $digests[0] -cne $certificate) { throw 'APK signing identity mismatch' }
    # Quote -P so PowerShell passes it to zipalign instead of binding Invoke-Tool's -Program.
    Invoke-Tool "$tools/zipalign.exe" -c '-P' 16 4 $Path
    $badging = Invoke-Tool "$tools/aapt2.exe" dump badging $Path
    $expected = "package: name='com.simplechat.app.publicedition' versionCode='$($version.Code)' versionName='$versionName'"
    if (!$badging[0].StartsWith($expected)) { throw 'APK package name or version mismatch' }
    $zip = [IO.Compression.ZipFile]::OpenRead($Path)
    try {
        $libs = @($zip.Entries | Where-Object { $_.FullName -match '^lib/[^/]+/[^/]+\.so$' })
        $abis = ($libs | ForEach-Object { $_.FullName.Split('/')[1] } | Sort-Object -Unique) -join ','
        if ($abis -cne 'arm64-v8a,armeabi-v7a') { throw "Unexpected ABIs: $abis" }
    } finally { $zip.Dispose() }
}

function Assert-Assets($release, [switch]$AllowMissing) {
    if ($release.tag_name -cne $tag -or $release.prerelease) { throw 'Wrong release' }
    $apks = @($release.assets | Where-Object { $_.name -match '\.apk$' })
    if ($apks.Count -gt 1 -or ($apks.Count -eq 1 -and $apks[0].name -cne $apkName)) {
        throw 'Refusing to change a release with unexpected APKs'
    }
    foreach ($name in $files.Keys) {
        $assets = @($release.assets | Where-Object { $_.name -eq $name })
        if ($AllowMissing -and $assets.Count -eq 0) { continue }
        if ($assets.Count -ne 1 -or $assets[0].name -cne $name -or $assets[0].state -cne 'uploaded' -or
            $assets[0].digest -cne "sha256:$($hashes[$name])" -or $assets[0].size -ne (Get-Item -LiteralPath $files[$name]).Length) {
            throw "Missing or conflicting GitHub asset $name. No published file will be overwritten."
        }
    }
}

Push-Location -LiteralPath $root
try {
    if ((Invoke-Tool git branch --show-current) -cne $branch) { throw "Merge the reviewed public changes into $branch first" }
    Assert-CleanTree
    Invoke-Tool git ls-files --error-unmatch -- $workflow site/public/index.html site/public/js/public-manifest.js scripts/verify-public.mjs scripts/sync-cnb.mjs | Out-Null
    $head = Invoke-Tool git rev-parse HEAD
    $version = Get-VersionInfo HEAD
    $versionName = $version.Name
    $tag = "v$versionName"
    $apkName = "Fu-chat-$versionName.apk"
    $archive = Join-Path $root "releases/$versionName/local"
    $apk = Join-Path $archive "Fu-chat-$versionName-非本人专属.apk"
    $manifest = Join-Path $archive 'latest-public.json'
    $receipt = Join-Path $archive 'source.commit'
    $files = [ordered]@{ $apkName = $apk; 'latest-public.json' = $manifest }
    if (!$NotesFile) { $NotesFile = "release-notes/$versionName.md" }
    $notes = (Get-Content -LiteralPath $NotesFile -Raw -Encoding utf8).Trim()
    if (!$notes -or $notes.Length -gt 60000) { throw 'Provide 1 to 60000 characters of release notes' }
    if (!$env:GH_TOKEN) { throw 'Provide GH_TOKEN for the local GitHub REST calls in this process' }
    $headers = @{ Authorization = "Bearer $env:GH_TOKEN"; Accept = 'application/vnd.github+json'; 'X-GitHub-Api-Version' = '2022-11-28' }
    $sdk = $env:ANDROID_HOME ?? $env:ANDROID_SDK_ROOT ?? "$env:LOCALAPPDATA/Android/Sdk"
    $tools = Join-Path $sdk 'build-tools/37.0.0'
    if (!$env:JAVA_HOME) { throw 'Set JAVA_HOME to the local JDK 21' }
    $env:Path = "$env:JAVA_HOME/bin;$env:Path"
    Get-Command git,node,java,"$tools/apksigner.bat","$tools/zipalign.exe","$tools/aapt2.exe" | Out-Null
    Assert-DefaultWorkflow
    $previousLatest = Invoke-ReleaseApi '/releases/latest'
    if ($previousLatest.tag_name -notlike '*-personal') { throw 'Verify the existing personal Latest before release' }
    $releases = @(Get-ReleaseList)
    $same = @($releases | Where-Object { $_.tag_name -ceq $tag })
    if ($same.Count -gt 1) { throw "Conflicting releases for $tag" }
    $previous = $releases | Where-Object {
        !$_.draft -and !$_.prerelease -and $_.tag_name -cmatch $tagPattern -and $_.tag_name -cne $tag
    } | Sort-Object { [version]($_.tag_name -replace '^v|-public$', '') } -Descending | Select-Object -First 1
    if (!$previous) { throw 'Missing previous public release' }
    Invoke-Tool git fetch --no-tags $remote "refs/tags/$($previous.tag_name)"
    $baseline = Get-VersionInfo FETCH_HEAD
    if ("v$($baseline.Name)" -cne $previous.tag_name -or $version.Number -le $baseline.Number -or $version.Code -le $baseline.Code) {
        throw 'Both versionName and versionCode must increase over the last stable public tag'
    }
    Invoke-Tool git merge-base --is-ancestor FETCH_HEAD HEAD
    Invoke-Tool git fetch --no-tags $remote "refs/heads/$branch"
    Invoke-Tool git merge-base --is-ancestor FETCH_HEAD HEAD
    $tagExists = Invoke-Tool git ls-remote --refs --tags $remote "refs/tags/$tag"
    if ($tagExists) {
        Invoke-Tool git fetch --no-tags $remote "refs/tags/$tag"
        if ((Invoke-Tool git rev-parse 'FETCH_HEAD^{commit}') -cne $head) { throw 'Remote tag points at a different commit' }
    } elseif ($same.Count) { throw 'A matching release exists without the expected remote tag' }

    if (Test-Path -LiteralPath $receipt) {
        if ((Get-Content -LiteralPath $receipt -Raw).Trim() -cne $head) { throw 'Archived version belongs to another commit' }
        Assert-Apk $apk
    } else {
        if ($same.Count -or (Test-Path -LiteralPath $manifest) -or (Test-Path -LiteralPath $apk)) {
            throw 'An existing draft or partial archive needs its original verified files. Refusing to rebuild over them.'
        }
        if (!(Test-Path -LiteralPath 'keystore.properties' -PathType Leaf)) { throw 'Local release signing configuration is missing' }
        Invoke-Tool node site/check.mjs
        Invoke-Tool node --test scripts/sync-cnb.test.mjs
        Invoke-Tool ./gradlew.bat --no-configuration-cache --offline -PskipReleaseSigning=true :app:testDebugUnitTest :app:lintRelease
        Invoke-Tool ./gradlew.bat --no-daemon --no-configuration-cache --offline :app:assembleRelease
        $built = Join-Path $root 'app/build/outputs/apk/release/app-release.apk'
        Assert-Apk $built
        Assert-CleanTree
        $path = "$tag/$apkName"
        $payload = [ordered]@{
            packageName = 'com.simplechat.app.publicedition'
            versionName = $versionName
            versionCode = $version.Code
            publishedAt = (Get-Date -Format 'yyyy-MM-dd')
            notes = $notes
            fileName = $apkName
            size = (Get-Item -LiteralPath $built).Length
            sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $built).Hash.ToLowerInvariant()
            urls = @("https://cnb.cool/fuchat-app/releases/-/releases/download/$path",
                     "https://dl.287471.xyz/$path", "https://github.com/$repo/releases/download/$path")
        }
        $stage = Join-Path $root 'build/public-release'
        New-Item -ItemType Directory -Force -Path $stage | Out-Null
        $raw = Join-Path $stage 'payload.json'
        $signed = Join-Path $stage 'latest-public.json'
        [IO.File]::WriteAllText($raw, ($payload | ConvertTo-Json -Compress), [Text.UTF8Encoding]::new($false))
        Invoke-Tool java scripts/SignPublicManifest.java $raw $signed
        Invoke-Tool node scripts/verify-public.mjs $tag $stage $built
        New-Item -ItemType Directory -Force -Path $archive | Out-Null
        Copy-Item -LiteralPath $built -Destination $apk
        Copy-Item -LiteralPath $signed -Destination $manifest
        Set-Content -LiteralPath $receipt -Value $head -Encoding ascii
    }

    Invoke-Tool node scripts/verify-public.mjs $tag $archive $apk
    $envelope = Get-Content -Raw -LiteralPath $manifest | ConvertFrom-Json
    $info = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($envelope.payload)) | ConvertFrom-Json
    if ($info.notes -cne $notes -or $info.versionCode -ne $version.Code) { throw 'Archived manifest and release input disagree' }
    $hashes = @{}
    foreach ($name in $files.Keys) {
        $hashes[$name] = (Get-FileHash -Algorithm SHA256 -LiteralPath $files[$name]).Hash.ToLowerInvariant()
    }
    if ($ExpectedApkSha256 -and $hashes[$apkName] -ne $ExpectedApkSha256) {
        throw 'The release APK differs from the APK used for upgrade acceptance. Stop before pushing.'
    }
    if ($same.Count) {
        $release = $same[0]
        if (!$release.draft) {
            Assert-Assets $release
            Assert-Latest
            Write-Host "$tag is already published with the same assets"
            return
        }
        Assert-Assets $release -AllowMissing
    }

    Assert-CleanTree
    if ((Invoke-Tool git rev-parse HEAD) -cne $head) { throw 'HEAD changed during build' }
    if (!(Invoke-Tool git tag --list $tag)) { Invoke-Tool git tag $tag $head }
    if ((Invoke-Tool git rev-parse "refs/tags/$tag^{commit}") -cne $head) { throw 'Conflicting local tag' }
    Assert-Latest
    Invoke-Tool git push --atomic $remote "${head}:refs/heads/$branch" "refs/tags/${tag}:refs/tags/$tag"
    if (!$same.Count) {
        $release = Invoke-ReleaseApi '/releases' POST @{
            tag_name = $tag; target_commitish = $branch; name = "Fu chat $versionName"; body = $notes
            draft = $true; prerelease = $false; make_latest = 'false'
        }
    }
    $releasePath = "/releases/$($release.id)"
    $release = Invoke-ReleaseApi $releasePath
    if (!$release.draft) { throw 'Expected a draft before uploading' }
    Assert-Assets $release -AllowMissing
    foreach ($name in $files.Keys) {
        if ($release.assets | Where-Object { $_.name -ceq $name }) { continue }
        $url = "https://uploads.github.com/repos/$repo$releasePath/assets?name=$([Uri]::EscapeDataString($name))"
        $type = if ($name -ceq $apkName) { 'application/vnd.android.package-archive' } else { 'application/json' }
        $asset = Invoke-RestMethod -Method Post -Headers $headers -Uri $url -InFile $files[$name] -ContentType $type
        if ($asset.digest -cne "sha256:$($hashes[$name])") { throw "Uploaded SHA-256 mismatch for $name" }
    }
    $release = Invoke-ReleaseApi $releasePath
    if (!$release.draft) { throw 'Release was changed while uploading' }
    Assert-Assets $release
    Assert-DefaultWorkflow
    Assert-Latest
    # GitHub defaults newly published releases to Latest. Publish both verified assets in one PATCH.
    $published = Invoke-ReleaseApi $releasePath PATCH @{
        name = "Fu chat $versionName"; body = $notes
        draft = $false; prerelease = $false; make_latest = 'false'
    }
    Assert-Latest
    if ($published.draft) { throw 'GitHub still reports a draft' }
    Assert-Assets $published
    Write-Host "Published $tag with Latest unchanged. Archive: $archive"
} finally {
    Pop-Location
}
