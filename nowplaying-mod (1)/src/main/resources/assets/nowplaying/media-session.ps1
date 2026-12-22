# Reads Spotify's entry in the Windows media session and prints one JSON line per second.
# Needs Windows PowerShell 5.1 (built into Windows 10 and 11). Reads only; changes nothing.
param([int]$ParentPid = 0)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false

Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
$null = [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType = WindowsRuntime]

$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
$asStream = [System.IO.WindowsRuntimeStreamExtensions].GetMethod('AsStreamForRead', [type[]]@([Windows.Storage.Streams.IInputStream]))

function Await($operation, [type]$resultType) {
    $task = $asTask.MakeGenericMethod($resultType).Invoke($null, @($operation))
    if (-not $task.Wait(5000)) { throw 'timeout' }
    $task.Result
}

function Read-Art($thumbnail) {
    if ($null -eq $thumbnail) { return $null }
    $source = Await ($thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
    # Invoked through reflection because PowerShell sees the WinRT stream as a bare COM object.
    $stream = $asStream.Invoke($null, @($source))
    try {
        $memory = New-Object System.IO.MemoryStream
        $stream.CopyTo($memory)
        [Convert]::ToBase64String($memory.ToArray())
    } finally { $stream.Dispose() }
}

function Send($value) {
    [Console]::Out.WriteLine((ConvertTo-Json $value -Compress))
    [Console]::Out.Flush()
}

$managerType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]
$manager = Await ($managerType::RequestAsync()) $managerType
$lastTrack = ''
$lastArt = ''
$artChecks = 0

while ($true) {
    if ($ParentPid -gt 0 -and -not (Get-Process -Id $ParentPid -ErrorAction SilentlyContinue)) { exit }
    try {
        $session = $manager.GetSessions() | Where-Object { $_.SourceAppUserModelId -like '*Spotify*' } | Select-Object -First 1
        if ($null -eq $session) {
            $lastTrack = ''
            Send @{ status = 'nothing' }
        } else {
            $media = Await ($session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
            $playback = [string]$session.GetPlaybackInfo().PlaybackStatus
            $timeline = $session.GetTimelineProperties()
            $position = $timeline.Position.TotalMilliseconds
            $duration = $timeline.EndTime.TotalMilliseconds
            # Windows updates the position only now and then, so add the time since that update.
            if ($playback -eq 'Playing' -and $timeline.LastUpdatedTime.Year -gt 2000) {
                $position += ([DateTimeOffset]::Now - $timeline.LastUpdatedTime).TotalMilliseconds
            }
            if ($duration -gt 0) { $position = [Math]::Min($position, $duration) }

            $track = "$($media.Title)|$($media.Artist)|$($media.AlbumTitle)"
            $message = @{
                status = $(if ($playback -eq 'Playing') { 'playing' } else { 'paused' })
                title = [string]$media.Title; artist = [string]$media.Artist; album = [string]$media.AlbumTitle
                position = [long]$position; duration = [long]$duration
            }
            if ($track -ne $lastTrack) {
                $lastTrack = $track
                $artChecks = 5
                $message.newTrack = $true
            }
            # The thumbnail can lag behind the title, so look a few times after a change.
            if ($artChecks -gt 0) {
                $artChecks--
                try {
                    $art = Read-Art $media.Thumbnail
                    if ($art -and ($art -ne $lastArt -or $message.newTrack)) { $lastArt = $art; $message.art = $art }
                } catch { [Console]::Error.WriteLine("art: $($_.Exception.Message)") }
            }
            if ([string]::IsNullOrEmpty($message.title)) { Send @{ status = 'nothing' } } else { Send $message }
        }
    } catch {
        Send @{ status = 'error'; message = $_.Exception.Message }
    }
    Start-Sleep -Milliseconds 1000
}
