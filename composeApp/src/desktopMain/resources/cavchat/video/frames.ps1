# Stills of a video with Windows' own decoder (Media Foundation, through WinRT's MediaComposition).
# Prints one JSON object: {"duration_ms": N, "frames": [{"at_ms": T, "file": "..."}]}
param([string]$Video, [string]$OutDir, [int]$MaxSide, [int]$EveryMs, [int]$MaxFrames)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
})[0]
function Await($op, [Type]$type) {
    $task = $asTask.MakeGenericMethod($type).Invoke($null, @($op))
    $null = $task.Wait(-1)
    $task.Result
}
$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
$null = [Windows.Media.Editing.MediaClip, Windows.Media.Editing, ContentType = WindowsRuntime]
$null = [Windows.Media.Editing.MediaComposition, Windows.Media.Editing, ContentType = WindowsRuntime]
$null = [Windows.Graphics.Imaging.ImageStream, Windows.Graphics, ContentType = WindowsRuntime]
$file = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync($Video)) ([Windows.Storage.StorageFile])
$clip = Await ([Windows.Media.Editing.MediaClip]::CreateFromFileAsync($file)) ([Windows.Media.Editing.MediaClip])
$comp = New-Object Windows.Media.Editing.MediaComposition
# Clips is a WinRT vector PowerShell cannot call into: add through the interface
[System.Collections.Generic.ICollection[Windows.Media.Editing.MediaClip]].GetMethod('Add').Invoke($comp.Clips, @($clip))
$durMs = [int64]$clip.OriginalDuration.TotalMilliseconds
$props = $clip.GetVideoEncodingProperties()
$scale = [Math]::Min(1.0, $MaxSide / [Math]::Max(1, [Math]::Max($props.Width, $props.Height)))
$tw = [int][Math]::Max(1, [Math]::Round($props.Width * $scale)); $th = [int][Math]::Max(1, [Math]::Round($props.Height * $scale))
$step = [Math]::Max($EveryMs, [Math]::Ceiling($durMs / $MaxFrames))
$times = @(); for ($t = [Math]::Floor($step / 2); $t -lt $durMs -and $times.Count -lt $MaxFrames; $t += $step) { $times += $t }
if ($times.Count -eq 0) { $times = @([Math]::Floor($durMs / 2)) }
$frames = @()
for ($i = 0; $i -lt $times.Count; $i++) {
    try {
        $img = Await ($comp.GetThumbnailAsync([TimeSpan]::FromMilliseconds($times[$i]), $tw, $th, [Windows.Media.Editing.VideoFramePrecision]::NearestFrame)) ([Windows.Graphics.Imaging.ImageStream])
        $out = Join-Path $OutDir ("f$i.jpg")
        $src = [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead($img)
        $dst = [System.IO.File]::Create($out)
        $src.CopyTo($dst); $dst.Close(); $src.Close()
        $frames += @{ at_ms = [int64]$times[$i]; file = $out }
    } catch { }
}
@{ duration_ms = $durMs; frames = $frames } | ConvertTo-Json -Compress -Depth 4
