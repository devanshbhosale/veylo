$ErrorActionPreference = 'Stop'
$sampleRoot = if ($PSScriptRoot) { Split-Path -Parent $PSScriptRoot } else { (Get-Location).Path }
$samplePath = Join-Path $sampleRoot 'web\assets\sample-commentary.wav'
$speaker = New-Object -ComObject SAPI.SpVoice
$stream = New-Object -ComObject SAPI.SpFileStream
$stream.Open($samplePath, 3, $false)
$speaker.AudioOutputStream = $stream
$speaker.Rate = -1
$speaker.Speak('The bowler comes in. A full delivery outside off stump. The batter drives through the covers. That is four runs. A wonderful shot. The captain moves a fielder to the boundary. Here comes the next ball. A slower delivery this time. The batter takes a single. The crowd is enjoying this contest.') | Out-Null
$stream.Close()
[Runtime.InteropServices.Marshal]::ReleaseComObject($stream) | Out-Null
[Runtime.InteropServices.Marshal]::ReleaseComObject($speaker) | Out-Null
Get-Item -LiteralPath $samplePath | Select-Object Name, Length
$sentences = @('The bowler comes in.', 'A full delivery outside off stump.', 'The batter drives through the covers.', 'That is four runs.', 'A wonderful shot.', 'The captain moves a fielder to the boundary.', 'Here comes the next ball.', 'A slower delivery this time.', 'The batter takes a single.', 'The crowd is enjoying this contest.')
$speaker = New-Object -ComObject SAPI.SpVoice
$speaker.Rate = -1
for ($index = 0; $index -lt $sentences.Count; $index++) {
    $stream = New-Object -ComObject SAPI.SpFileStream
    $stream.Open((Join-Path $sampleRoot ('web\assets\sample-' + ($index + 1) + '.wav')), 3, $false)
    $speaker.AudioOutputStream = $stream
    $speaker.Speak($sentences[$index]) | Out-Null
    $stream.Close()
    [Runtime.InteropServices.Marshal]::ReleaseComObject($stream) | Out-Null
}
[Runtime.InteropServices.Marshal]::ReleaseComObject($speaker) | Out-Null
