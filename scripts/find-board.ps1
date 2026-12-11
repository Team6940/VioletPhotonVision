<#
.SYNOPSIS
    Sweep the local network for PhotonVision boards and report the address + port they answer on.

.DESCRIPTION
    Boards get a new DHCP lease whenever the sharing host feels like it, so the address memorised
    from last session is usually stale. This script sweeps whole /24s instead of guessing.

    For every address it opens a TCP connection to the PhotonVision web port (5800), then asks
    GET /api/status and expects the "not dead yet" body that only a running PhotonVision answers.
    HTTP requests are sent with the system proxy bypassed, which is required on a machine that has
    one configured for internet access.

.EXAMPLE
    .\scripts\find-board.ps1

.EXAMPLE
    .\scripts\find-board.ps1 -Subnet 192.168.137 -IncludeSsh

.EXAMPLE
    .\scripts\find-board.ps1 -Subnet 10.0.0.0/24 -Port 5800,1181,1182
#>
[CmdletBinding()]
param(
    # "192.168.137", "192.168.137.0/24" or "192.168.137.1-192.168.137.254".
    # Omitted: every /24 that belongs to a local IPv4 address.
    [string[]] $Subnet,

    # Ports to probe. 5800 is the PhotonVision web UI; 1181/1182 are the camera streams.
    [int[]] $Port = @(5800),

    # Also probe 22 so a board whose service died still shows up.
    [switch] $IncludeSsh,

    # Per-address wait. The whole sweep runs in parallel, so this is the total wall clock.
    [int] $TimeoutMs = 800,

    [switch] $NoHttpCheck
)

$ErrorActionPreference = 'Stop'

function Expand-Subnet([string] $spec) {
    $spec = $spec.Trim()
    if ($spec -match '^(\d+\.\d+\.\d+)\.\d+\s*-\s*\d+$') {
        $base = $Matches[1]
        return 1..254 | ForEach-Object { "$base.$_" }
    }
    if ($spec -match '^(\d+\.\d+\.\d+)\.\d+/(\d+)$') {
        $base = $Matches[1]
        if ([int]$Matches[2] -ne 24) {
            throw "Only /24 sweeps are supported: $spec"
        }
        return 1..254 | ForEach-Object { "$base.$_" }
    }
    if ($spec -match '^(\d+\.\d+\.\d+)$') {
        return 1..254 | ForEach-Object { "$($Matches[1]).$_" }
    }
    if ($spec -match '^\d+\.\d+\.\d+\.\d+$') {
        return @($spec)
    }
    throw "Do not understand the subnet '$spec' (use a.b.c, a.b.c.0/24 or a.b.c.1-a.b.c.254)"
}

function Get-LocalSubnets {
    $subnets = @()
    $addresses = [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
        Where-Object { $_.OperationalStatus -eq 'Up' -and $_.NetworkInterfaceType -ne 'Loopback' } |
        ForEach-Object { $_.GetIPProperties().UnicastAddresses } |
        Where-Object { $_.Address.AddressFamily -eq 'InterNetwork' }
    foreach ($a in $addresses) {
        $bytes = $a.Address.GetAddressBytes()
        $subnets += "$($bytes[0]).$($bytes[1]).$($bytes[2])"
    }
    return ($subnets | Select-Object -Unique)
}

function Get-StatusBody([string] $address, [int] $port) {
    # WebRequest rather than HttpClient: the latter is not loaded by default in Windows PowerShell
    # 5.1. The proxy is nulled out or a configured system proxy would send a LAN request outward.
    $request = [System.Net.WebRequest]::Create("http://${address}:$port/api/status")
    $request.Proxy = $null
    $request.Timeout = 4000
    $request.ReadWriteTimeout = 4000
    try {
        $response = $request.GetResponse()
        # StatusCode has to be read before Dispose; afterwards it throws ObjectDisposedException.
        $code = [int]$response.StatusCode
        $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
        $body = $reader.ReadToEnd()
        $reader.Dispose()
        $response.Dispose()
        return [pscustomobject]@{
            Code = $code
            Body = ($body -replace '\s+', ' ').Trim()
        }
    }
    catch [System.Net.WebException] {
        $failed = $_.Exception.Response
        if ($failed) {
            return [pscustomobject]@{ Code = [int]$failed.StatusCode; Body = '' }
        }
        return [pscustomobject]@{ Code = 0; Body = '' }
    }
    catch {
        return [pscustomobject]@{ Code = 0; Body = '' }
    }
}

function Get-MacAddress([string] $address) {
    try {
        $neighbour = Get-NetNeighbor -IPAddress $address -ErrorAction Stop |
            Where-Object { $_.LinkLayerAddress -and $_.LinkLayerAddress -ne '00-00-00-00-00-00' } |
            Select-Object -First 1
        if ($neighbour) { return $neighbour.LinkLayerAddress }
    }
    catch { }
    return ''
}

# --- main ----------------------------------------------------------------

$ports = @($Port)
if ($IncludeSsh) { $ports = @($ports + 22 | Select-Object -Unique) }

if (-not $Subnet) {
    $Subnet = Get-LocalSubnets
    if (-not $Subnet) { throw 'No active local network found; pass -Subnet explicitly.' }
}

$targets = @()
foreach ($spec in $Subnet) { $targets += Expand-Subnet $spec }
$targets = @($targets | Select-Object -Unique)

Write-Host "sweeping $($targets.Count) address(es) x $($ports.Count) port(s): $($ports -join ', ')"
Write-Host "local subnets: $($Subnet -join ', ')"
Write-Host ''

$pending = New-Object System.Collections.ArrayList
foreach ($address in $targets) {
    foreach ($p in $ports) {
        $tcp = New-Object System.Net.Sockets.TcpClient
        try {
            $task = $tcp.ConnectAsync($address, $p)
            [void]$pending.Add([pscustomobject]@{ Address = $address; Port = $p; Client = $tcp; Task = $task })
        }
        catch {
            $tcp.Dispose()
        }
    }
}

$taskArray = [System.Threading.Tasks.Task[]]@($pending | ForEach-Object { $_.Task })
[void][System.Threading.Tasks.Task]::WaitAll($taskArray, $TimeoutMs)

$open = @()
foreach ($entry in $pending) {
    $isOpen = $false
    try {
        $isOpen = $entry.Task.Status -eq 'RanToCompletion' -and $entry.Client.Connected
    }
    catch { }
    if ($isOpen) {
        $open += [pscustomobject]@{ Address = $entry.Address; Port = $entry.Port }
    }
    $entry.Client.Dispose()
}

if ($open.Count -eq 0) {
    Write-Host 'nothing answered.' -ForegroundColor Yellow
    Write-Host 'if the board is on, it may still be booting, or on a different subnet than this machine.'
    exit 1
}

$rows = @()
foreach ($hit in $open) {
    $body = ''
    $verdict = ''
    if (-not $NoHttpCheck -and $hit.Port -eq 5800) {
        $status = Get-StatusBody $hit.Address $hit.Port
        if ($status.Code -eq 200) {
            $body = $status.Body
            $verdict = if ($status.Body -match 'not dead yet') { 'PhotonVision' } else { 'HTTP 200' }
        }
        elseif ($status.Code -eq 0) {
            $verdict = 'raw TCP only'
        }
        else {
            $verdict = "HTTP $($status.Code)"
        }
    }
    elseif ($hit.Port -eq 22) {
        $verdict = 'ssh'
    }

    $rows += [pscustomobject]@{
        Address = $hit.Address
        Port    = $hit.Port
        What    = $verdict
        Mac     = (Get-MacAddress $hit.Address)
        Note    = $body
    }
}

$rows | Sort-Object Address, Port | Format-Table Address, Port, What, Mac, Note -AutoSize

$boards = @($rows | Where-Object { $_.What -eq 'PhotonVision' })
if ($boards.Count -gt 0) {
    # Not $boards.Address: on Windows PowerShell 5.1 member enumeration resolves that to an ETS
    # method instead of the property, printing a method signature.
    $addresses = @($boards | ForEach-Object { $_.Address })
    Write-Host "board(s) found: $($addresses -join ', ')" -ForegroundColor Green
    Write-Host "open http://$($addresses[0]):5800"
}
else {
    Write-Host 'no PhotonVision web port answered (hosts above are reachable on some port).' -ForegroundColor Yellow
}

$mdns = $null
try { $mdns = [System.Net.Dns]::GetHostAddresses('photonvision.local') } catch { }
if ($mdns) {
    $mdnsAddresses = @($mdns | ForEach-Object { $_.IPAddressToString } | Select-Object -Unique)
    Write-Host "photonvision.local -> $($mdnsAddresses -join ', ')"
}
