# Package assets only. Runtime checks run on the physical TV.
[CmdletBinding()]
param([string]$OutputPath = (Join-Path $PSScriptRoot 'build'))
$ErrorActionPreference = 'Stop'
$repository = Split-Path $PSScriptRoot
$source = Join-Path $PSScriptRoot 'src'
$bundle = Join-Path $PSScriptRoot ('build\stage-' + [guid]::NewGuid().ToString('N'))
$destination = [IO.Path]::GetFullPath($OutputPath)
$utf8 = [Text.UTF8Encoding]::new($false)
. (Join-Path $PSScriptRoot 'Drawables.ps1')

function Copy-HlsBundle {
    $version = '1.7.5'
    # The TV never fetches executable code. Pin the UMD build for Chromium 53 and
    # verify the exact npm tarball before extracting its two distribution files.
    $archive = Join-Path $PSScriptRoot "build\hls.js-$version.tgz"
    $digest = 'QeE7+eC4fQ5LoeUbfg86tf6M5Nr9LMPMtRCRN42SsKM7AAKGjNULFFlWfKlNZDtBbFBmwQ8VM/pKIcx7TvNE5g=='
    if (!(Test-Path -LiteralPath $archive -PathType Leaf)) {
        Invoke-WebRequest -Uri "https://registry.npmjs.org/hls.js/-/hls.js-$version.tgz" -OutFile $archive -TimeoutSec 60
    }
    $hash = Get-FileHash -LiteralPath $archive -Algorithm SHA512
    if ([Convert]::ToBase64String([Convert]::FromHexString($hash.Hash)) -cne $digest) {
        throw 'Unexpected hls.js archive. Check the build cache.'
    }
    & tar.exe -xzf $archive -C $bundle --strip-components 2 package/dist/hls.min.js
    if ($LASTEXITCODE -ne 0) { throw 'Cannot extract hls.js.' }
    # Keep both the engine and its TV adapter out of the startup script.
    $script = Join-Path $bundle 'hls.min.js'
    foreach ($name in 'fragment', 'hls') {
        $code = [IO.File]::ReadAllText((Join-Path $source "$name.js"))
        [IO.File]::AppendAllText($script, "`n;`n" + $code, $utf8)
    }
    $notice = (& tar.exe -xOf $archive package/LICENSE) -join "`n"
    if ($LASTEXITCODE -ne 0 -or !$notice) { throw 'Cannot extract hls.js notices.' }
    $apache = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'Apache-2.0.txt'))
    $license = "hls.js $version (UMD, bundled with the TV adapter and processed by the LG packager)`nhttps://github.com/video-dev/hls.js`n`n$notice`n`n$apache"
    [IO.File]::WriteAllText((Join-Path $bundle 'HLS-LICENSE.txt'), $license, $utf8)
}

function Export-ReceiverArtwork {
    $drawable = Join-Path $repository 'app\src\main\res\drawable'
    $art = @('home_live','home_movies','home_series','ic_receiver')
    $actions = @('ic_calendar','ic_history','ic_star','ic_folder','ic_play','ic_check_circle','ic_language')
    $icons = @('ic_search','ic_settings','ic_live_tv','ic_movie','ic_series','ic_chevron_right',
               'ic_arrow_back','ic_filter','ic_sort','ic_close','ic_expand_more')
    foreach ($resource in ($art + $actions + $icons)) {
        $tint = if ($resource -in $art) { '' } elseif ($resource -in $actions) { '#55E6C7' } else { '#F4F7FF' }
        Export-ReceiverDrawable $drawable $bundle $resource $tint
    }

    # Raster sizes required by LG's TV launcher, from the existing store icon.
    Add-Type -AssemblyName System.Drawing
    $icon = [Drawing.Image]::FromFile((Join-Path $repository 'store\assets\play-icon-512.png'))
    try {
        foreach ($size in @(80,130)) {
            $name = if ($size -eq 80) { 'icon.png' } else { 'largeIcon.png' }
            $bitmap = [Drawing.Bitmap]::new($size,$size)
            $canvas = [Drawing.Graphics]::FromImage($bitmap)
            try {
                $canvas.InterpolationMode = [Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
                $canvas.PixelOffsetMode = [Drawing.Drawing2D.PixelOffsetMode]::HighQuality
                $canvas.DrawImage($icon,0,0,$size,$size)
                $bitmap.Save((Join-Path $bundle $name), [Drawing.Imaging.ImageFormat]::Png)
            } finally {
                $canvas.Dispose()
                $bitmap.Dispose()
            }
        }
    } finally { $icon.Dispose() }
}

function Get-ReceiverStrings {
    # These strings are owned and maintained by the Android client.
    $keys = @(
        'login_title', 'connection_name_optional', 'username', 'password', 'connect', 'connecting', 'server_address',
        'language', 'language_system', 'retry', 'back', 'cancel', 'sign_out', 'sign_out_confirm_title',
        'live_tv', 'catalog_categories', 'settings_account', 'settings_expiry', 'settings_formats',
        'settings_connection_limit', 'settings_active_connections', 'account_active', 'account_trial',
        'empty_category', 'unnamed_category', 'untitled', 'player_unknown', 'player_buffering',
        'playback_failed', 'playback_decoding_failed', 'err_credentials_required',
        'err_authentication_failed', 'err_login_failed',
        'err_inactive_account', 'err_expired_account', 'err_invalid_stream', 'err_unreachable',
        'err_access_denied', 'err_unsupported_response', 'err_too_large', 'err_redirected',
        'err_unavailable', 'err_unknown', 'parental_block_adult', 'player_yes',
        'movies','series','home_search','settings','tv_guide','watch_history','all_movies','all_series',
        'all_channels','search','search_everything','all_types','clear_search',
        'default_connection_name','no_search_results','catalog_sort_provider','catalog_sort_title',
        'catalog_sort_newest','catalog_sort_rating','catalog_all_genres','catalog_result_count',
        'play','restart_action','details_episodes','details_about','season_number',
        'episode_number','season_episode_count','metadata_minutes','metadata_director','metadata_cast',
        'metadata_country','watch_history_empty','watch_history_error','watch_watched',
        'watch_mark_watched','watch_mark_unwatched','watch_resume_at',
        'guide_empty','guide_now','player_pause','player_reconnecting',
        'player_pip_back','player_pip_forward','err_select_episode','watch_progress_error'
    )
    $locales = [ordered]@{
        en = 'values'; it = 'values-it'; de = 'values-de'; fr = 'values-fr'
        es = 'values-es'; pt = 'values-pt'; ar = 'values-ar'; ru = 'values-ru'
        zh = 'values-b+zh+Hans'; ja = 'values-ja'
    }
    $strings = Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'strings.json') | ConvertFrom-Json -AsHashtable
    foreach ($tag in $locales.Keys) {
        $directory = $locales[$tag]
        $path = Join-Path $repository "app\src\main\res\$directory\strings.xml"
        $xml = [xml][IO.File]::ReadAllText($path)
        $map = $strings[$tag]
        foreach ($entry in $xml.resources.string) {
            $key = $entry.GetAttribute('name')
            if ($key -in $keys) {
                $value = $entry.InnerText.Replace("\'", "'").Replace('\"', '"')
                if ($key -eq 'server_address') { $value = $value.Replace('HTTP/HTTPS','HTTP') }
                $map[$key] = $value
            }
        }
    }
    return ConvertTo-Json -InputObject $strings -Compress -Depth 4
}

$null = New-Item -ItemType Directory -Force -Path $bundle, $destination
try {
    foreach ($file in 'appinfo.json', 'index.html', 'tv.css') {
        Copy-Item -LiteralPath (Join-Path $source $file) -Destination $bundle
    }
    Export-ReceiverArtwork
    Copy-HlsBundle

    $scripts = 'vault', 'provider', 'ui', 'stream', 'player', 'library', 'live', 'details', 'catalog', 'receiver'
    $parts = @('window.receiverStrings = ' + (Get-ReceiverStrings) + ';')
    foreach ($name in $scripts) {
        $parts += [IO.File]::ReadAllText((Join-Path $source "$name.js"))
    }
    [IO.File]::WriteAllText((Join-Path $bundle 'receiver.js'), ($parts -join "`n"), $utf8)

    $manifest = Get-Content -LiteralPath (Join-Path $source 'appinfo.json') -Raw | ConvertFrom-Json
    $pack = Get-Command ares-package.cmd -ErrorAction Stop
    & $pack.Source --outdir $destination $bundle
    if ($LASTEXITCODE -ne 0) { throw 'webOS packaging failed.' }
    $package = Join-Path $destination ($manifest.id + '_' + $manifest.version + '_all.ipk')
    if (!(Test-Path -LiteralPath $package -PathType Leaf)) { throw 'No IPK file produced.' }
    Get-Item -LiteralPath $package | Select-Object Name, Length
} finally {
    # Only files in this invocation's new, flat staging directory.
    foreach ($file in Get-ChildItem -LiteralPath $bundle -File) {
        Remove-Item -LiteralPath $file.FullName
    }
    [IO.Directory]::Delete($bundle, $false)
}
