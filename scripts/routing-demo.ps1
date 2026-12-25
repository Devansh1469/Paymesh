<#
.SYNOPSIS
  Shows routing reacting to a provider that starts failing.

.DESCRIPTION
  Sends steady payments in blocks. Partway through, alpha starts failing most of its calls.
  Each row shows how the first attempts were spread and how many attempts were wasted on a
  provider that was unavailable. Run it against both strategies to see the difference:

    docker compose -f infra/docker-compose.yml --profile app up -d --build --wait          # adaptive
    $env:ROUTING_STRATEGY = "fixed"
    docker compose -f infra/docker-compose.yml --profile app up -d payment-service         # fixed
    Remove-Item Env:ROUTING_STRATEGY
#>
[CmdletBinding()]
param(
    [string]$PaymentUrl = "http://localhost:8080",
    [string]$PspUrl = "http://localhost:8082",
    [int]$Blocks = 6,
    [int]$BlockSize = 25,
    [int]$DegradeAtBlock = 3,
    [int]$AlphaErrorPercent = 60,
    [switch]$KeepStats
)

$ErrorActionPreference = "Stop"
$run = [guid]::NewGuid().ToString("N").Substring(0, 8)

function Set-Psp {
    param([string]$Name, [int]$ErrorPercent, [int]$DeclinePercent, [int]$MinLatency, [int]$MaxLatency)
    $config = @{ errorPercent = $ErrorPercent; declinePercent = $DeclinePercent
                 minLatencyMillis = $MinLatency; maxLatencyMillis = $MaxLatency; mode = "UP" } | ConvertTo-Json -Compress
    Invoke-RestMethod -Method Put -Uri "$PspUrl/admin/psps/$Name" -ContentType "application/json" -Body $config | Out-Null
}

try {
    # Same speed and no declines everywhere, so the starting split is a clean even three-way share.
    foreach ($psp in "alpha", "bravo", "charlie") { Set-Psp $psp 0 0 50 100 }
    if (-not $KeepStats) {
        # Only the routing statistics live in this development Redis.
        docker exec paymesh-redis redis-cli FLUSHDB | Out-Null
    }

    Write-Host ""
    Write-Host ("{0,5} {1,8} {2,8} {3,9} {4,16} {5,8}" -f "block", "alpha", "bravo", "charlie", "wasted attempts", "success")
    Write-Host ("{0,5} {1,8} {2,8} {3,9} {4,16} {5,8}" -f "", "first", "first", "first", "per payment", "")

    for ($block = 1; $block -le $Blocks; $block++) {
        if ($block -eq $DegradeAtBlock) {
            Set-Psp "alpha" $AlphaErrorPercent 0 50 100
            Write-Host "  --- alpha now fails $AlphaErrorPercent% of its calls ---" -ForegroundColor Yellow
        }
        $first = @{ alpha = 0; bravo = 0; charlie = 0 }
        $wasted = 0
        $succeeded = 0
        for ($i = 1; $i -le $BlockSize; $i++) {
            $body = @{ merchantId = "demo-$run"; amountPaise = 10000; method = "UPI" } | ConvertTo-Json -Compress
            $payment = Invoke-RestMethod -Method Post -Uri "$PaymentUrl/payments" -ContentType "application/json" `
                -Headers @{ "Idempotency-Key" = "demo-$run-$block-$i" } -Body $body
            $attempts = @($payment.attempts)
            $first[$attempts[0].provider]++
            $wasted += @($attempts | Where-Object { $_.outcome -eq "UNAVAILABLE" }).Count
            if ($payment.status -eq "SUCCEEDED") { $succeeded++ }
        }
        Write-Host ("{0,5} {1,7:N0}% {2,7:N0}% {3,8:N0}% {4,16:N2} {5,7:N0}%" -f $block,
            (100 * $first.alpha / $BlockSize), (100 * $first.bravo / $BlockSize), (100 * $first.charlie / $BlockSize),
            ($wasted / $BlockSize), (100 * $succeeded / $BlockSize))
    }
}
finally {
    # Back to the simulator's normal behaviour, whatever happened above.
    try {
        Set-Psp "alpha" 0 2 50 150
        Set-Psp "bravo" 0 2 100 300
        Set-Psp "charlie" 0 2 200 500
    }
    catch { Write-Host "(could not restore the simulator: $($_.Exception.Message))" -ForegroundColor Yellow }
}