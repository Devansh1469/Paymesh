<#
.SYNOPSIS
  Compares fixed and adaptive routing under the same load while one provider degrades.

.DESCRIPTION
  Needs the stack running:
    docker compose -f infra/docker-compose.yml --profile app up -d --build --wait
  For each strategy: recreates the payment service with that strategy (which also resets the circuit
  breakers), clears the routing statistics in Redis, runs k6 (30 s normal, 60 s with alpha degraded,
  30 s recovered), waits for every capture to reach the ledger, then asks the verifier whether the
  books are intact. Prints a table to paste into the README.
#>
[CmdletBinding()]
param(
    [string[]]$Strategies = @("fixed", "adaptive"),
    [int]$Rate = 20,
    [ValidateSet("timeout", "errors")][string]$Degradation = "timeout",
    [string]$K6Image = "grafana/k6:1.0.0",
    [string]$VerifierUrl = "http://localhost:8083"
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$composeFile = Join-Path $repoRoot "infra/docker-compose.yml"
$loadtestDir = Join-Path $repoRoot "loadtest"
$resultsDir = Join-Path $loadtestDir "results"
New-Item -ItemType Directory -Force -Path $resultsDir | Out-Null

function Wait-Until {
    param([scriptblock]$Condition, [int]$TimeoutSeconds = 60)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try { if (& $Condition) { return $true } } catch { }
        Start-Sleep -Milliseconds 1000
    }
    return $false
}

$books = @{}
$lastApplied = $null
try {
    foreach ($strategy in $Strategies) {
        Write-Host "`n=== $strategy ===" -ForegroundColor Cyan

        $env:ROUTING_STRATEGY = $strategy
        docker compose -f $composeFile --profile app up -d --force-recreate --wait payment-service | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "could not restart payment-service" }
        $lastApplied = $strategy

        # Never benchmark the wrong thing: confirm what the service actually started with.
        $applied = (docker logs paymesh-payment-service 2>&1 | Select-String "provider routing strategy" | Select-Object -Last 1).Line
        if ($applied -notmatch $strategy.ToUpper()) { throw "payment-service did not start with the $strategy strategy: $applied" }

        docker exec paymesh-redis redis-cli FLUSHDB | Out-Null   # no statistics carried over from the previous run

        docker run --rm --add-host host.docker.internal:host-gateway -v "${loadtestDir}:/loadtest" `
            -e STRATEGY=$strategy -e RATE=$Rate -e DEGRADE=$Degradation `
            -e PAYMENT_URL=http://host.docker.internal:8080 -e PSP_URL=http://host.docker.internal:8082 `
            $K6Image run /loadtest/routing-benchmark.js
        if ($LASTEXITCODE -ne 0) { throw "k6 failed for $strategy" }

        Write-Host "Waiting for every capture to reach the ledger..." -ForegroundColor DarkGray
        $drained = Wait-Until {
            [int](docker exec paymesh-postgres psql -U paymesh -d payments -tAc "SELECT count(*) FROM ledger_outbox WHERE status = 'PENDING'").Trim() -eq 0
        } 180
        Start-Sleep -Seconds 5   # the consumer books what the relay has just published
        $report = Invoke-RestMethod -Method Post -Uri "$VerifierUrl/verification/run"
        $books[$strategy] = if ($drained) { $report.status } else { "$($report.status) (outbox did not drain)" }
        Write-Host "ledger verification after $strategy`: $($books[$strategy])"
    }
}
finally {
    Remove-Item Env:ROUTING_STRATEGY -ErrorAction SilentlyContinue
    if ($lastApplied -and $lastApplied -ne "adaptive") {
        docker compose -f $composeFile --profile app up -d --force-recreate payment-service | Out-Null   # back to the default
    }
}

# ---- the table --------------------------------------------------------------------------------

$results = @{}
foreach ($strategy in $Strategies) {
    $results[$strategy] = Get-Content (Join-Path $resultsDir "$strategy.json") -Raw | ConvertFrom-Json
}

function Format-Value($value, $kind) {
    if ($null -eq $value) { return "-" }
    switch ($kind) {
        "ms"  { return ("{0:N0} ms" -f $value) }
        "pct" { return ("{0:P1}" -f $value) }
        "num" { return ("{0:N2}" -f $value) }
        default { return "$value" }
    }
}

$metrics = @(
    @{ Label = "payments";                  Key = "payments";                 Kind = "int" },
    @{ Label = "success rate";              Key = "successRate";              Kind = "pct" },
    @{ Label = "p95 latency";               Key = "p95Ms";                    Kind = "ms" },
    @{ Label = "p99 latency";               Key = "p99Ms";                    Kind = "ms" },
    @{ Label = "average latency";           Key = "avgMs";                    Kind = "ms" },
    @{ Label = "wasted attempts / payment"; Key = "wastedAttemptsPerPayment"; Kind = "num" },
    @{ Label = "alpha tried first";         Key = "alphaFirstShare";          Kind = "pct" }
)

$first = $results[$Strategies[0]]
$lines = @()
$lines += "Load: $($first.rate) payments/s for 120 s. Alpha degradation: $($first.degradation) (from 30 s to 90 s)."
$lines += ""
$lines += "| Phase | Metric | " + (($Strategies | ForEach-Object { $_ }) -join " | ") + " |"
$lines += "|---|---|" + (($Strategies | ForEach-Object { "---" }) -join "|") + "|"
foreach ($phase in "normal", "degraded", "recovered") {
    foreach ($metric in $metrics) {
        $cells = $Strategies | ForEach-Object { Format-Value $results[$_].phases.$phase.($metric.Key) $metric.Kind }
        $lines += "| $phase | $($metric.Label) | " + ($cells -join " | ") + " |"
    }
}
$lines += ""
$lines += "Ledger verification after the run: " + (($Strategies | ForEach-Object { "$_ = $($books[$_])" }) -join ", ")

Write-Host ""
$lines | ForEach-Object { Write-Host $_ }
$lines | Set-Content (Join-Path $resultsDir "summary.md")
Write-Host "`nSaved to loadtest/results/summary.md" -ForegroundColor Green