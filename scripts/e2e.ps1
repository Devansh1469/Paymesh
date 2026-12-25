<#
.SYNOPSIS
  End-to-end check of the Phase 1 behaviour against a running stack.

.DESCRIPTION
  Start the stack first:
    docker compose -f infra/docker-compose.yml --profile app up -d --build --wait

  Proves: payment, PSP failover, idempotent replay, key-reuse rejection, and that the ledger
  ends up balanced. With -IncludeLedgerOutage it also stops the ledger, pays, restarts it, and
  proves the queued posting still arrives. Every run uses fresh ids, so it can be repeated.
  Exits with code 1 if any check fails.
#>
[CmdletBinding()]
param(
    [string]$PaymentUrl = "http://localhost:8080",
    [string]$LedgerUrl = "http://localhost:8081",
    [string]$PspUrl = "http://localhost:8082",
    [switch]$IncludeLedgerOutage
)

$ErrorActionPreference = "Stop"
$script:failures = 0
$run = [guid]::NewGuid().ToString("N").Substring(0, 8)
$merchant = "e2e-$run"
$repoRoot = Split-Path -Parent $PSScriptRoot
$composeFile = Join-Path $repoRoot "infra/docker-compose.yml"

function Invoke-Api {
    param([string]$Method, [string]$Uri, $Body = $null, [hashtable]$Headers = @{})
    $params = @{ Method = $Method; Uri = $Uri; Headers = $Headers; UseBasicParsing = $true }
    if ($null -ne $Body) {
        $params.Body = ($Body | ConvertTo-Json -Depth 5 -Compress)
        $params.ContentType = "application/json"
    }
    $content = $null
    try {
        $response = Invoke-WebRequest @params
        $status = [int]$response.StatusCode
        $content = $response.Content
    }
    catch {
        # An HTTP error status is a normal answer here; a connection failure has no response and is rethrown.
        if ($null -eq $_.Exception.Response) { throw }
        $status = [int]$_.Exception.Response.StatusCode
        if ($_.ErrorDetails) { $content = $_.ErrorDetails.Message }
    }
    $json = $null
    if ($content) { try { $json = $content | ConvertFrom-Json } catch { $json = $null } }
    return [pscustomobject]@{ Status = $status; Json = $json }
}

function Assert-That {
    param([bool]$Condition, [string]$Message)
    if ($Condition) { Write-Host "  [PASS] $Message" -ForegroundColor Green }
    else { Write-Host "  [FAIL] $Message" -ForegroundColor Red; $script:failures++ }
}

function Wait-Until {
    param([scriptblock]$Condition, [int]$TimeoutSeconds = 30)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        if (& $Condition) { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

function Get-Balance {
    param([string]$Owner, [string]$Type)
    $account = Invoke-Api GET "$LedgerUrl/accounts?ownerRef=$Owner&type=$Type"
    if ($account.Status -eq 404) { return [long]0 }
    $balance = Invoke-Api GET "$LedgerUrl/accounts/$($account.Json.id)/balance"
    return [long]$balance.Json.balancePaise
}

function Set-Psp {
    param([string]$Name, [string]$Mode, [int]$Decline = 0, [int]$MinLatency = 0, [int]$MaxLatency = 0)
    $config = @{ errorPercent = 0; declinePercent = $Decline; minLatencyMillis = $MinLatency
                 maxLatencyMillis = $MaxLatency; mode = $Mode }
    Invoke-Api PUT "$PspUrl/admin/psps/$Name" $config | Out-Null
}

function New-Payment {
    param([string]$Key, [long]$AmountPaise)
    $body = @{ merchantId = $merchant; amountPaise = $AmountPaise; method = "UPI" }
    return Invoke-Api POST "$PaymentUrl/payments" $body @{ "Idempotency-Key" = $Key }
}

try {
    Write-Host "`n== 1. Stack is healthy ==" -ForegroundColor Cyan
    foreach ($svc in @(@{ Name = "payment-service"; Url = $PaymentUrl },
                       @{ Name = "ledger-service"; Url = $LedgerUrl },
                       @{ Name = "psp-simulator"; Url = $PspUrl })) {
        $up = Wait-Until { try { (Invoke-Api GET "$($svc.Url)/actuator/health").Status -eq 200 } catch { $false } } 60
        Assert-That $up "$($svc.Name) is up"
    }
    if ($script:failures -gt 0) { throw "stack is not up; start it before running this script" }

    Write-Host "`n== 2. Make the simulator deterministic and take baselines ==" -ForegroundColor Cyan
    foreach ($psp in "alpha", "bravo", "charlie") { Set-Psp $psp "UP" }
    $alphaBefore = Get-Balance "alpha" "PSP_CLEARING"
    $bravoBefore = Get-Balance "bravo" "PSP_CLEARING"
    $feeBefore = Get-Balance "paymesh" "PLATFORM_FEE"
    Write-Host "  merchant for this run: $merchant"

    Write-Host "`n== 3. A normal payment goes to the first provider ==" -ForegroundColor Cyan
    $p1 = New-Payment "e2e-$run-1" 49900
    Assert-That ($p1.Status -eq 201) "created (HTTP 201)"
    Assert-That ($p1.Json.status -eq "SUCCEEDED") "payment succeeded"
    Assert-That ($p1.Json.provider -eq "alpha") "routed to alpha"

    Write-Host "`n== 4. alpha goes down: the payment fails over ==" -ForegroundColor Cyan
    Set-Psp "alpha" "DOWN"
    $p2 = New-Payment "e2e-$run-2" 19900
    Assert-That ($p2.Status -eq 201) "created (HTTP 201)"
    Assert-That ($p2.Json.status -eq "SUCCEEDED") "payment still succeeded"
    Assert-That ($p2.Json.provider -eq "bravo") "routed to bravo"
    Assert-That (@($p2.Json.attempts).Count -eq 2) "two attempts recorded"
    Assert-That ($p2.Json.attempts[0].provider -eq "alpha" -and $p2.Json.attempts[0].outcome -eq "UNAVAILABLE") `
        "first attempt was alpha, unavailable"

    Write-Host "`n== 5. Retries are safe ==" -ForegroundColor Cyan
    $replay = New-Payment "e2e-$run-2" 19900
    Assert-That ($replay.Status -eq 200) "same key and body returns HTTP 200"
    Assert-That ($replay.Json.id -eq $p2.Json.id) "the original payment is returned"
    $reuse = New-Payment "e2e-$run-2" 100
    Assert-That ($reuse.Status -eq 422) "same key with a different body is rejected (HTTP 422)"

    Write-Host "`n== 6. The ledger catches up and balances ==" -ForegroundColor Cyan
    # 49900 -> fee 998, net 48902.  19900 -> fee 398, net 19502.
    $expectedMerchant = [long]68404
    $converged = Wait-Until { (Get-Balance $merchant "MERCHANT") -eq $expectedMerchant } 30
    Assert-That $converged "merchant balance reaches $expectedMerchant paise"
    $alphaDelta = (Get-Balance "alpha" "PSP_CLEARING") - $alphaBefore
    $bravoDelta = (Get-Balance "bravo" "PSP_CLEARING") - $bravoBefore
    $feeDelta = (Get-Balance "paymesh" "PLATFORM_FEE") - $feeBefore
    $merchantNow = Get-Balance $merchant "MERCHANT"
    Assert-That ($alphaDelta -eq 49900) "alpha clearing grew by 49900"
    Assert-That ($bravoDelta -eq 19900) "bravo clearing grew by 19900"
    Assert-That ($feeDelta -eq 1396) "platform fee grew by 1396"
    Assert-That (($alphaDelta + $bravoDelta) -eq ($merchantNow + $feeDelta)) `
        "money is conserved: PSP clearing = merchant + fee"

    if ($IncludeLedgerOutage) {
        Write-Host "`n== 7. The ledger is down: payments still succeed and are queued ==" -ForegroundColor Cyan
        docker compose -f $composeFile --profile app stop ledger-service | Out-Null
        $p3 = New-Payment "e2e-$run-3" 10000
        Assert-That ($p3.Json.status -eq "SUCCEEDED") "payment succeeded while the ledger was down"
        docker compose -f $composeFile --profile app start ledger-service | Out-Null
        $up = Wait-Until { try { (Invoke-Api GET "$LedgerUrl/actuator/health").Status -eq 200 } catch { $false } } 90
        Assert-That $up "ledger-service is back"
        # 10000 -> fee 200, net 9800. The relay retries with backoff, so allow time.
        $caughtUp = Wait-Until { (Get-Balance $merchant "MERCHANT") -eq ($expectedMerchant + 9800) } 120
        Assert-That $caughtUp "the queued posting reached the ledger after it recovered"
    }
}
finally {
    # Put the simulator back to its normal behaviour whatever happened above.
    try {
        Set-Psp "alpha" "UP" 2 50 150
        Set-Psp "bravo" "UP" 2 100 300
        Set-Psp "charlie" "UP" 2 200 500
    }
    catch { Write-Host "  (could not restore the simulator: $($_.Exception.Message))" -ForegroundColor Yellow }
}

Write-Host ""
if ($script:failures -gt 0) {
    Write-Host "$($script:failures) check(s) FAILED" -ForegroundColor Red
    exit 1
}
Write-Host "All checks passed" -ForegroundColor Green