#Requires -Version 7.0
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^(?:0|[1-9][0-9]{0,2})(?:\.(?:0|[1-9][0-9]{0,2})){2}$')]
    [string]$Version,
    [string]$Notes = "Pricepi $Version",
    [switch]$BuildOnly
)
$ErrorActionPreference = 'Stop'
if ($Version -eq '0.0.0') { throw 'Choose a version greater than 0.0.0.' }
$repo = 'Azcera/pricepi'
$tag = "v$Version"
$api = "https://api.github.com/repos/$repo"
$root = Split-Path $PSScriptRoot
$fingerprint = '3a4660a69dac1af7dc4084984ab72d03ea5da99cbc6810bf3f95f64860acda56'

if (!$BuildOnly) {
    $branch = git -C $root branch --show-current
    $origin = git -C $root remote get-url origin
    if ($LASTEXITCODE -ne 0 -or $branch -ne 'main' -or $origin -notmatch '^(https://github\.com/|git@github\.com:)Azcera/pricepi(?:\.git)?$') {
        throw 'Use the main branch of the Azcera/pricepi checkout.'
    }
    if (git -C $root status --porcelain -- README.md AGENTS.md .gitignore android) { throw 'Commit the Android source and documentation first.' }
    $commit = git -C $root rev-parse HEAD
    $token = $env:GH_TOKEN
    if (!$token) {
        $credential = "protocol=https`nhost=github.com`nusername=Azcera`n`n" | git credential fill
        $passwordLine = $credential | Where-Object { $_ -like 'password=*' } | Select-Object -First 1
        if ($passwordLine) { $token = $passwordLine.Substring(9) }
    }
    if (!$token) { throw 'Sign in to GitHub through Git Credential Manager or set GH_TOKEN.' }
    $headers = @{ Authorization = "Bearer $token"; Accept = 'application/vnd.github+json'; 'User-Agent' = 'Pricepi-release' }
    $latestReply = Invoke-WebRequest -Headers $headers -Uri "$api/releases/latest" -SkipHttpErrorCheck
    if ($latestReply.StatusCode -eq 200) {
        $latest = ($latestReply.Content | ConvertFrom-Json).tag_name
        if ([version]$Version -le [version]$latest.TrimStart('v')) { throw "Choose a version greater than $latest." }
    } elseif ($latestReply.StatusCode -ne 404) { throw "GitHub returned $($latestReply.StatusCode)." }
}

$oldStore = $env:PRICEPI_KEYSTORE
$oldPassword = $env:PRICEPI_KEY_PASSWORD
try {
    if (!$oldStore -and !$oldPassword -and $IsWindows) {
        $signing = Join-Path $env:LOCALAPPDATA 'Pricepi/signing'
        $env:PRICEPI_KEYSTORE = Join-Path $signing 'pricepi.keystore'
        $protected = Get-Content -LiteralPath (Join-Path $signing 'password.dpapi')
        $env:PRICEPI_KEY_PASSWORD = ConvertFrom-SecureString (ConvertTo-SecureString $protected) -AsPlainText
    }
    if (!$env:PRICEPI_KEYSTORE -or !$env:PRICEPI_KEY_PASSWORD) { throw 'Configure the Pricepi release key.' }
    if (!$env:ANDROID_HOME) { throw 'Set ANDROID_HOME to the Android SDK directory.' }
    $gradlew = if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' }
    & (Join-Path $PSScriptRoot $gradlew) -p $PSScriptRoot :app:releaseVersionTest :app:lintRelease :app:assembleRelease "-PpricepiVersion=$Version"
    if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }
} finally {
    $env:PRICEPI_KEYSTORE = $oldStore
    $env:PRICEPI_KEY_PASSWORD = $oldPassword
}

$signerName = if ($IsWindows) { 'apksigner.bat' } else { 'apksigner' }
$signer = Get-ChildItem (Join-Path $env:ANDROID_HOME 'build-tools') -Directory | Sort-Object Name -Descending |
    ForEach-Object { Join-Path $_.FullName $signerName } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (!$signer) { throw 'Android build-tools with apksigner are required.' }
$built = Join-Path $PSScriptRoot 'app/build/outputs/apk/release/app-release.apk'
$cert = & $signer verify --print-certs $built
if ($LASTEXITCODE -ne 0 -or !($cert -match "certificate SHA-256 digest: $fingerprint$")) { throw 'APK is not signed with the Pricepi release key.' }
$output = Join-Path $PSScriptRoot "build/pricepi-$Version"
New-Item -ItemType Directory -Force -Path $output | Out-Null
$apk = Join-Path $output 'pricepi.apk'
Copy-Item -LiteralPath $built -Destination $apk
$sha = 'sha256:' + (Get-FileHash -Algorithm SHA256 -LiteralPath $apk).Hash.ToLowerInvariant()
Write-Output "$apk ($sha)"
if ($BuildOnly) { return }

git -C $root push origin HEAD:main
if ($LASTEXITCODE -ne 0) { throw 'GitHub push failed.' }
$reply = Invoke-WebRequest -Headers $headers -Uri "$api/releases/tags/$tag" -SkipHttpErrorCheck
if ($reply.StatusCode -eq 404) {
    $release = Invoke-RestMethod -Headers $headers -Method Post -Uri "$api/releases" -ContentType 'application/json' -Body (@{
        tag_name = $tag; target_commitish = $commit; name = "Pricepi $Version"; body = $Notes; draft = $true
    } | ConvertTo-Json -Compress)
} elseif ($reply.StatusCode -eq 200) {
    $release = $reply.Content | ConvertFrom-Json
    if (!$release.draft -or $release.target_commitish -ne $commit) { throw "Release $tag belongs to a different publication." }
} else { throw "GitHub returned $($reply.StatusCode) for $tag." }
$asset = $release.assets | Where-Object { $_.name -eq 'pricepi.apk' }
if (!$asset) {
    $upload = ($release.upload_url -split '\{')[0] + '?name=pricepi.apk'
    $asset = Invoke-RestMethod -Headers $headers -Method Post -Uri $upload -ContentType 'application/vnd.android.package-archive' -InFile $apk
}
if ($asset.state -ne 'uploaded' -or $asset.digest -ne $sha) { throw 'The draft APK differs from the verified build.' }
$published = Invoke-RestMethod -Headers $headers -Method Patch -Uri "$api/releases/$($release.id)" -ContentType 'application/json' -Body '{"draft":false,"make_latest":"true"}'
Write-Output $published.html_url
