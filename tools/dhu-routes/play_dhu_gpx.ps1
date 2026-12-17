param(
    [string]$GpxPath = (Join-Path $PSScriptRoot "tokyo_station_test_route.gpx"),
    [string]$DhuPath = "C:\Android\extras\google\auto\desktop-head-unit.exe",
    [string]$AdbPath = "C:\Android\platform-tools\adb.exe",
    [string]$ConfigPath = (Join-Path $PSScriptRoot "dhu_cluster_gps.ini"),
    [string]$Serial = "",
    [double]$SpeedKmh = 40.0,
    [int]$IntervalMs = 1000,
    [double]$StartKm = 0.0,
    [int]$StartDelaySec = 3,
    [int]$DurationSec = 0,
    [switch]$Loop
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$Inv = [System.Globalization.CultureInfo]::InvariantCulture

function Get-HaversineMeters {
    param([double]$Lat1, [double]$Lon1, [double]$Lat2, [double]$Lon2)
    $r = 6371000.0
    $toRad = [Math]::PI / 180.0
    $dLat = ($Lat2 - $Lat1) * $toRad
    $dLon = ($Lon2 - $Lon1) * $toRad
    $a = [Math]::Pow([Math]::Sin($dLat / 2.0), 2) +
         [Math]::Cos($Lat1 * $toRad) * [Math]::Cos($Lat2 * $toRad) *
         [Math]::Pow([Math]::Sin($dLon / 2.0), 2)
    $c = 2.0 * [Math]::Atan2([Math]::Sqrt($a), [Math]::Sqrt([Math]::Max(0.0, 1.0 - $a)))
    return $r * $c
}

function Get-BearingDeg {
    param([double]$Lat1, [double]$Lon1, [double]$Lat2, [double]$Lon2)
    $toRad = [Math]::PI / 180.0
    $toDeg = 180.0 / [Math]::PI
    $phi1 = $Lat1 * $toRad
    $phi2 = $Lat2 * $toRad
    $dLon = ($Lon2 - $Lon1) * $toRad
    $y = [Math]::Sin($dLon) * [Math]::Cos($phi2)
    $x = [Math]::Cos($phi1) * [Math]::Sin($phi2) - [Math]::Sin($phi1) * [Math]::Cos($phi2) * [Math]::Cos($dLon)
    $deg = ([Math]::Atan2($y, $x) * $toDeg + 360.0) % 360.0
    return $deg
}

function Resolve-TargetSerial {
    param([string]$AdbExe, [string]$RequestedSerial)
    if (-not [string]::IsNullOrWhiteSpace($RequestedSerial)) {
        return $RequestedSerial.Trim()
    }
    $lines = & $AdbExe devices
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to run '$AdbExe devices' (exit $LASTEXITCODE)."
    }
    $online = @()
    foreach ($line in $lines) {
        if ($line -match '^([^\s]+)\s+device(?:\s|$)') {
            $online += $Matches[1]
        }
    }
    if ($online.Count -eq 0) {
        throw "No online ADB devices found. Connect a device and pass -Serial if needed."
    }
    if ($online.Count -gt 1) {
        throw "Multiple ADB devices found ($($online -join ', ')). Please specify -Serial."
    }
    return $online[0]
}

if (-not (Test-Path -LiteralPath $GpxPath)) { throw "GPX file not found: $GpxPath" }
if (-not (Test-Path -LiteralPath $DhuPath)) { throw "DHU executable not found: $DhuPath" }
if (-not (Test-Path -LiteralPath $AdbPath)) { throw "ADB executable not found: $AdbPath" }
if (-not (Test-Path -LiteralPath $ConfigPath)) { throw "DHU config file not found: $ConfigPath" }
if ($IntervalMs -lt 100) { $IntervalMs = 100 }
if ($SpeedKmh -lt 0.0) { $SpeedKmh = 0.0 }

$targetSerial = Resolve-TargetSerial -AdbExe $AdbPath -RequestedSerial $Serial
Write-Host "Target device: $targetSerial"

# Parse GPX track points
[xml]$gpxDoc = Get-Content -LiteralPath $GpxPath -Raw -Encoding UTF8
$rawPts = @($gpxDoc.gpx.trk.trkseg.trkpt)
if ($rawPts.Count -lt 2) {
    throw "GPX must contain at least 2 <trkpt> elements: $GpxPath"
}

$points = New-Object System.Collections.Generic.List[object]
$cumDist = 0.0
$prevLat = [double]::Parse($rawPts[0].lat, $Inv)
$prevLon = [double]::Parse($rawPts[0].lon, $Inv)
$points.Add([PSCustomObject]@{ Lat = $prevLat; Lon = $prevLon; CumM = 0.0 })

for ($i = 1; $i -lt $rawPts.Count; $i++) {
    $lat = [double]::Parse($rawPts[$i].lat, $Inv)
    $lon = [double]::Parse($rawPts[$i].lon, $Inv)
    $seg = Get-HaversineMeters -Lat1 $prevLat -Lon1 $prevLon -Lat2 $lat -Lon2 $lon
    if ($seg -gt 0.01) {
        $cumDist += $seg
        $points.Add([PSCustomObject]@{ Lat = $lat; Lon = $lon; CumM = $cumDist })
        $prevLat = $lat
        $prevLon = $lon
    }
}

$totalDistM = $points[$points.Count - 1].CumM
$totalDistKm = $totalDistM / 1000.0
Write-Host ("Loaded GPX: {0} points, {1:F2} km" -f $points.Count, $totalDistKm)

function Get-InterpolatedSample {
    param([double]$DistanceM)
    if ($DistanceM -le 0.0) {
        $p0 = $points[0]
        $p1 = $points[1]
        $b = Get-BearingDeg -Lat1 $p0.Lat -Lon1 $p0.Lon -Lat2 $p1.Lat -Lon2 $p1.Lon
        return [PSCustomObject]@{ Lat = $p0.Lat; Lon = $p0.Lon; Bearing = $b }
    }
    if ($DistanceM -ge $totalDistM) {
        $pPrev = $points[$points.Count - 2]
        $pLast = $points[$points.Count - 1]
        $b = Get-BearingDeg -Lat1 $pPrev.Lat -Lon1 $pPrev.Lon -Lat2 $pLast.Lat -Lon2 $pLast.Lon
        return [PSCustomObject]@{ Lat = $pLast.Lat; Lon = $pLast.Lon; Bearing = $b }
    }

    $lo = 0
    $hi = $points.Count - 2
    while ($lo -le $hi) {
        $mid = [int](($lo + $hi) / 2)
        if ($points[$mid].CumM -le $DistanceM -and $DistanceM -le $points[$mid + 1].CumM) {
            $a = $points[$mid]
            $b = $points[$mid + 1]
            $span = $b.CumM - $a.CumM
            $t = if ($span -gt 0.0) { ($DistanceM - $a.CumM) / $span } else { 0.0 }
            $lat = $a.Lat + ($b.Lat - $a.Lat) * $t
            $lon = $a.Lon + ($b.Lon - $a.Lon) * $t
            $bearing = Get-BearingDeg -Lat1 $a.Lat -Lon1 $a.Lon -Lat2 $b.Lat -Lon2 $b.Lon
            return [PSCustomObject]@{ Lat = $lat; Lon = $lon; Bearing = $bearing }
        }
        if ($points[$mid].CumM -lt $DistanceM) {
            $lo = $mid + 1
        } else {
            $hi = $mid - 1
        }
    }
    $fallback = $points[$points.Count - 1]
    return [PSCustomObject]@{ Lat = $fallback.Lat; Lon = $fallback.Lon; Bearing = 0.0 }
}

# Set up ADB forwarding on port 5277
try {
    & $AdbPath -s $targetSerial forward --remove tcp:5277 2>$null | Out-Null
} catch {}
& $AdbPath -s $targetSerial forward tcp:5277 tcp:5277 | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "adb forward tcp:5277 tcp:5277 failed (exit $LASTEXITCODE)."
}

# Copy config INI to a local temp path so UNC paths never trouble DHU
$tempIni = Join-Path $env:TEMP ("aadisplay_dhu_" + [Guid]::NewGuid().ToString("N") + ".ini")
Copy-Item -LiteralPath $ConfigPath -Destination $tempIni -Force

$psi = New-Object System.Diagnostics.ProcessStartInfo
$psi.FileName = $DhuPath
$psi.Arguments = "-c `"$tempIni`""
$psi.WorkingDirectory = Split-Path -Parent $DhuPath
$psi.UseShellExecute = $false
$psi.RedirectStandardInput = $true

$proc = $null
try {
    Write-Host "Starting DHU with config: $ConfigPath"
    $proc = [System.Diagnostics.Process]::Start($psi)
    if ($null -eq $proc) {
        throw "Failed to start DHU process."
    }

    Write-Host "Waiting ${StartDelaySec}s for DHU handshake..."
    for ($s = 0; $s -lt $StartDelaySec; $s++) {
        if ($proc.HasExited) {
            throw "DHU exited early during startup (exit code $($proc.ExitCode)). Ensure Android Auto Head Unit Server is running on the phone."
        }
        Start-Sleep -Seconds 1
    }

    $currentM = [Math]::Max(0.0, [Math]::Min($totalDistM, $StartKm * 1000.0))
    $currentSpeedKmh = $SpeedKmh
    $paused = $false
    $tick = 0
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $dtSec = $IntervalMs / 1000.0

    Write-Host ("Playback started at {0:F2} km, speed={1:F0} km/h, interval={2} ms (interactive keys: Space/p=pause, +/-=speed, q=quit)" -f ($currentM / 1000.0), $currentSpeedKmh, $IntervalMs)

    while (-not $proc.HasExited) {
        if ($DurationSec -gt 0 -and $sw.Elapsed.TotalSeconds -ge $DurationSec) {
            Write-Host "Reached requested DurationSec ($DurationSec s). Stopping playback."
            break
        }

        try {
            if (-not [Console]::IsInputRedirected -and [Console]::KeyAvailable) {
                $key = [Console]::ReadKey($true)
                switch ($key.KeyChar) {
                    ' ' { $paused = -not $paused; Write-Host ("Paused = $paused") }
                    'p' { $paused = -not $paused; Write-Host ("Paused = $paused") }
                    '+' { $currentSpeedKmh = [Math]::Min(200.0, $currentSpeedKmh + 10.0); Write-Host ("Speed = $currentSpeedKmh km/h") }
                    '=' { $currentSpeedKmh = [Math]::Min(200.0, $currentSpeedKmh + 10.0); Write-Host ("Speed = $currentSpeedKmh km/h") }
                    '-' { $currentSpeedKmh = [Math]::Max(0.0, $currentSpeedKmh - 10.0); Write-Host ("Speed = $currentSpeedKmh km/h") }
                    'q' { Write-Host "Quit requested."; break }
                }
                if ($key.KeyChar -eq 'q') { break }
            }
        } catch {}

        $sample = Get-InterpolatedSample -DistanceM $currentM
        $speedMps = if ($paused) { 0.0 } else { $currentSpeedKmh / 3.6 }

        $latStr = $sample.Lat.ToString("F6", $Inv)
        $lonStr = $sample.Lon.ToString("F6", $Inv)
        $spdStr = $speedMps.ToString("F2", $Inv)
        $brgStr = $sample.Bearing.ToString("F1", $Inv)

        $proc.StandardInput.WriteLine("location $latStr $lonStr 5.0 10.0 $spdStr $brgStr")
        $proc.StandardInput.WriteLine("compass $brgStr")
        $proc.StandardInput.Flush()

        if ($tick % 5 -eq 0) {
            Write-Host ("[{0,5:F1}s] {1,5:F2}/{2:F2} km | {3},{4} | brg={5} | spd={6:F0} km/h" -f $sw.Elapsed.TotalSeconds, ($currentM / 1000.0), $totalDistKm, $latStr, $lonStr, $brgStr, $(if ($paused) { 0.0 } else { $currentSpeedKmh }))
        }

        if (-not $paused) {
            $currentM += ($speedMps * $dtSec)
            if ($currentM -ge $totalDistM) {
                if ($Loop) {
                    $currentM = 0.0
                    Write-Host "Route completed; looping back to 0.00 km."
                } else {
                    Write-Host "Reached end of route ($($totalDistKm.ToString('F2', $Inv)) km)."
                    break
                }
            }
        }

        $tick++
        Start-Sleep -Milliseconds $IntervalMs
    }
}
finally {
    if ($null -ne $proc -and -not $proc.HasExited) {
        try {
            $proc.StandardInput.WriteLine("exit")
            $proc.StandardInput.Flush()
        } catch {}
        if (-not $proc.WaitForExit(3000)) {
            try { $proc.Kill() } catch {}
        }
    }
    if (Test-Path -LiteralPath $tempIni) {
        Remove-Item -LiteralPath $tempIni -Force -ErrorAction SilentlyContinue
    }
}
