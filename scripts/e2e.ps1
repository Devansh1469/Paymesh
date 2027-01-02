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
    [string]$VerifierUrl = "http://localhost:8083",
    [switch]$IncludeLedgerOutage,
    [switch]$IncludeRedisOutage,
    [switch]$IncludeRules,
    [switch]$IncludeKafka,
    [switch]$IncludeVerifier,
    [switch]$IncludeRefunds,
    [switch]$IncludeWebhooks,
    [switch]$IncludeReconciliation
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
    $pspNames = @("alpha", "bravo", "charlie")
    foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
    $clearingBefore = @{}
    foreach ($psp in $pspNames) { $clearingBefore[$psp] = Get-Balance $psp "PSP_CLEARING" }
    $feeBefore = Get-Balance "paymesh" "PLATFORM_FEE"
    Write-Host "  merchant for this run: $merchant"

    Write-Host "`n== 3. A normal payment succeeds ==" -ForegroundColor Cyan
    $p1 = New-Payment "e2e-$run-1" 49900
    Assert-That ($p1.Status -eq 201) "created (HTTP 201)"
    Assert-That ($p1.Json.status -eq "SUCCEEDED") "payment succeeded"
    Write-Host "  routed to $($p1.Json.provider)"

    Write-Host "`n== 4. Two of three providers go down: the payment still succeeds ==" -ForegroundColor Cyan
    Set-Psp "alpha" "DOWN"
    Set-Psp "bravo" "DOWN"
    $p2 = New-Payment "e2e-$run-2" 19900
    Assert-That ($p2.Status -eq 201) "created (HTTP 201)"
    Assert-That ($p2.Json.status -eq "SUCCEEDED") "payment still succeeded"
    Assert-That ($p2.Json.provider -eq "charlie") "ended up on the only healthy provider"
    $attempts = @($p2.Json.attempts)
    Assert-That ($attempts[$attempts.Count - 1].outcome -eq "APPROVED") "the last attempt was the approval"
    $failedFirst = @($attempts | Where-Object { $_.outcome -eq "UNAVAILABLE" }).Count
    Assert-That ($failedFirst -eq ($attempts.Count - 1)) "every earlier attempt failed over"
    Write-Host "  attempts: $(($attempts | ForEach-Object { "$($_.provider):$($_.outcome)" }) -join ', ')"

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
    # Which provider got the first payment is up to the router, so the expectation follows the response.
    $expected = @{ alpha = [long]0; bravo = [long]0; charlie = [long]0 }
    $expected[$p1.Json.provider] += 49900
    $expected[$p2.Json.provider] += 19900
    $clearingTotal = [long]0
    foreach ($psp in $pspNames) {
        $delta = (Get-Balance $psp "PSP_CLEARING") - $clearingBefore[$psp]
        $clearingTotal += $delta
        Assert-That ($delta -eq $expected[$psp]) "$psp clearing grew by $($expected[$psp])"
    }
    $feeDelta = (Get-Balance "paymesh" "PLATFORM_FEE") - $feeBefore
    $merchantNow = Get-Balance $merchant "MERCHANT"
    Assert-That ($feeDelta -eq 1396) "platform fee grew by 1396"
    Assert-That ($clearingTotal -eq ($merchantNow + $feeDelta)) "money is conserved: PSP clearing = merchant + fee"

    if ($IncludeLedgerOutage) {
        Write-Host "`n== 7. The ledger is down: payments still succeed and are booked afterwards ==" -ForegroundColor Cyan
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

    if ($IncludeRedisOutage) {
        Write-Host "`n== 8. Redis is down: routing falls back and payments still succeed ==" -ForegroundColor Cyan
        docker compose -f $composeFile stop redis | Out-Null
        $p4 = New-Payment "e2e-$run-4" 5000
        Assert-That ($p4.Status -eq 201 -and $p4.Json.status -eq "SUCCEEDED") "payment succeeded while Redis was down"
        docker compose -f $composeFile start redis | Out-Null
        Start-Sleep -Seconds 8   # a little longer than the 5s cooldown, so routing probes Redis again
        $p5 = New-Payment "e2e-$run-5" 5000
        Assert-That ($p5.Status -eq 201 -and $p5.Json.status -eq "SUCCEEDED") "payment succeeded after Redis came back"
    }

    if ($IncludeRules) {
        Write-Host "`n== 9. A routing rule steers a payment ==" -ForegroundColor Cyan
        foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
        $rule = Invoke-Api POST "$PaymentUrl/routing-rules" @{
            name = "e2e $run prefer charlie under 500"; effect = "PREFER"; provider = "charlie"; priority = 10
            merchantId = $merchant; method = "UPI"; maxAmountPaise = 49999 }
        Assert-That ($rule.Status -eq 201) "rule created (HTTP 201)"
        $p6 = New-Payment "e2e-$run-6" 10000
        Assert-That ($p6.Json.status -eq "SUCCEEDED" -and $p6.Json.provider -eq "charlie") `
            "a UPI payment under Rs 500 went to charlie"
        $off = Invoke-Api POST "$PaymentUrl/routing-rules/$($rule.Json.id)/disable"
        Assert-That ($off.Status -eq 200 -and $off.Json.enabled -eq $false) "rule disabled"
    }

    if ($IncludeKafka) {
        Write-Host "`n== 10. Kafka is down: the payment succeeds and its capture waits in the outbox ==" -ForegroundColor Cyan
        foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
        # Wait until every earlier scenario has been booked before taking
        # the Kafka-outage baseline. Ledger posting is asynchronous.
        $expectedBeforeKafka = [long]$expectedMerchant
        if ($IncludeLedgerOutage) { $expectedBeforeKafka += 9800 }
        if ($IncludeRedisOutage) { $expectedBeforeKafka += 9800 }
        if ($IncludeRules) { $expectedBeforeKafka += 9800 }
        $baselineSettled = Wait-Until {
            (Get-Balance $merchant "MERCHANT") -eq $expectedBeforeKafka
        } 120
        Assert-That $baselineSettled "all earlier captures are booked before the Kafka outage"
        if (-not $baselineSettled) { throw "ledger did not catch up before the Kafka outage test" }
        $before = Get-Balance $merchant "MERCHANT"
        docker compose -f $composeFile stop kafka | Out-Null
        $p7 = New-Payment "e2e-$run-7" 20000   # fee 400, so the merchant is owed 19600
        Assert-That ($p7.Status -eq 201 -and $p7.Json.status -eq "SUCCEEDED") "payment succeeded while Kafka was down"
        $queued = (docker exec paymesh-postgres psql -U paymesh -d payments -tAc `
            "SELECT status FROM ledger_outbox WHERE payment_id = '$($p7.Json.id)'") | Out-String
        Assert-That ($queued.Trim() -eq "PENDING") "the capture is waiting in the outbox"
        docker compose -f $composeFile start kafka | Out-Null
        $arrived = Wait-Until { (Get-Balance $merchant "MERCHANT") -eq ($before + 19600) } 240
        Assert-That $arrived "the capture reached the ledger after Kafka came back"
        $settled = Get-Balance $merchant "MERCHANT"

        Write-Host "`n== 11. A redelivered event changes nothing (exactly once) ==" -ForegroundColor Cyan
        $duplicate = @{
            eventId = [guid]::NewGuid().ToString(); paymentId = $p7.Json.id; merchantId = $merchant
            provider = $p7.Json.provider; grossPaise = 20000; feePaise = 400
            occurredAt = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ") } | ConvertTo-Json -Compress
        $duplicate | docker exec -i paymesh-kafka /opt/kafka/bin/kafka-console-producer.sh `
            --bootstrap-server localhost:9092 --topic payments.captured.v1
        Start-Sleep -Seconds 8
        Assert-That ((Get-Balance $merchant "MERCHANT") -eq $settled) "the duplicate was absorbed: the balance did not change"
    }

    if ($IncludeVerifier) {
        Write-Host "`n== 12. After every failure scenario above, the verifier says the books are intact ==" -ForegroundColor Cyan
        $report = Invoke-Api POST "$VerifierUrl/verification/run"
        Assert-That ($report.Json.status -eq "PASS") "the ledger passes all six invariant checks"
        foreach ($check in @($report.Json.checks | Where-Object { $_.status -ne "PASS" })) {
            Write-Host "  $($check.check): $($check.status) - $($check.detail)" -ForegroundColor Red
        }
    }

    if ($IncludeRefunds) {
        Write-Host "`n== 11. Refunds: partial, over-refund, a provider outage, and exactly-once booking ==" -ForegroundColor Cyan
        foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
        $refundMerchant = "e2e-refund-$run"
        $headers = @{ "Idempotency-Key" = "e2e-$run-pay-refundable" }
        $paid = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $refundMerchant; amountPaise = 20000; method = "UPI" } $headers
        Assert-That ($paid.Json.status -eq "SUCCEEDED") "a payment of Rs 200 succeeded (provider: $($paid.Json.provider))"
        $paymentId = $paid.Json.id
        $provider = $paid.Json.provider
        $refundUrl = "$PaymentUrl/payments/$paymentId/refunds"

        $first = Invoke-Api POST $refundUrl @{ merchantId = $refundMerchant; amountPaise = 5000 } @{ "Idempotency-Key" = "e2e-$run-r1" }
        Assert-That ($first.Status -eq 201 -and $first.Json.status -eq "SUCCEEDED") "a partial refund of Rs 50 succeeded"
        Assert-That ($first.Json.feeRefundPaise -eq 100) "it returned its share of the platform fee (100 of 400 paise)"

        $replay = Invoke-Api POST $refundUrl @{ merchantId = $refundMerchant; amountPaise = 5000 } @{ "Idempotency-Key" = "e2e-$run-r1" }
        Assert-That ($replay.Status -eq 200 -and $replay.Json.id -eq $first.Json.id) "repeating the request returns the same refund"

        $tooMuch = Invoke-Api POST $refundUrl @{ merchantId = $refundMerchant; amountPaise = 16000 } @{ "Idempotency-Key" = "e2e-$run-r2" }
        Assert-That ($tooMuch.Status -eq 422) "refunding more than is left is refused (HTTP 422)"

        Set-Psp $provider "DOWN"
        $pending = Invoke-Api POST $refundUrl @{ merchantId = $refundMerchant; amountPaise = 5000 } @{ "Idempotency-Key" = "e2e-$run-r3" }
        Assert-That ($pending.Status -eq 202 -and $pending.Json.status -eq "PENDING") "with $provider down the refund is accepted as PENDING (HTTP 202)"
        $reserved = Invoke-Api POST $refundUrl @{ merchantId = $refundMerchant; amountPaise = 10001 } @{ "Idempotency-Key" = "e2e-$run-r4" }
        Assert-That ($reserved.Status -eq 422) "the pending refund still holds its share: 10001 of the 10000 left is refused"

        Set-Psp $provider "UP"
        $settled = Wait-Until { (Invoke-Api GET "$PaymentUrl/refunds/$($pending.Json.id)").Json.status -eq "SUCCEEDED" } 120
        Assert-That $settled "the pending refund succeeded on its own once $provider came back"

        # 20000 gross, fee 400: the merchant was owed 19600. Two refunds of 5000 each return 4900 (and 100 of fee).
        $booked = Wait-Until { (Get-Balance $refundMerchant "MERCHANT") -eq 9800 } 90
        Assert-That $booked "the ledger booked both refunds exactly once: the merchant is owed 9800 paise"
    }

    if ($IncludeWebhooks) {
        Write-Host "`n== 13. Webhooks: the merchant is down, comes back, and receives every event once, in order, signed ==" -ForegroundColor Cyan
        foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
        $hookMerchant = "e2e-hooks-$run"
        $merchantUrl = "http://localhost:8084"
        Invoke-Api DELETE "$merchantUrl/admin/received" | Out-Null
        Invoke-Api PUT "$merchantUrl/admin/config" @{ mode = "DOWN"; failPercent = 0; secrets = @() } | Out-Null

        $ep = Invoke-Api POST "$PaymentUrl/webhooks/endpoints" @{ merchantId = $hookMerchant; url = "http://merchant-simulator:8084/hooks/$hookMerchant" }
        Assert-That ($ep.Status -eq 201 -and $ep.Json.secret -like "whsec_*") "an endpoint was registered and its secret shown once"
        $firstSecret = $ep.Json.secret
        Invoke-Api PUT "$merchantUrl/admin/config" @{ secrets = @($firstSecret) } | Out-Null

        $pay = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $hookMerchant; amountPaise = 20000; method = "UPI" } @{ "Idempotency-Key" = "e2e-$run-hook-pay" }
        $rf = Invoke-Api POST "$PaymentUrl/payments/$($pay.Json.id)/refunds" @{ merchantId = $hookMerchant; amountPaise = 5000 } @{ "Idempotency-Key" = "e2e-$run-hook-refund" }
        Assert-That ($pay.Json.status -eq "SUCCEEDED" -and $rf.Json.status -eq "SUCCEEDED") "a payment and a refund happened while the merchant was down"

        $tried = Wait-Until {
            @((Invoke-Api GET "$PaymentUrl/webhooks/deliveries?merchantId=$hookMerchant").Json |
                Where-Object { $_.attempts -ge 1 -and $_.lastStatusCode -eq 503 }).Count -ge 1 } 60
        Assert-That $tried "the platform tried, was answered 503, and kept the event"
        $waiting = @((Invoke-Api GET "$PaymentUrl/webhooks/deliveries?merchantId=$hookMerchant&status=PENDING").Json).Count
        Assert-That ($waiting -eq 2) "both events are waiting (2 pending)"

        Invoke-Api PUT "$merchantUrl/admin/config" @{ mode = "UP" } | Out-Null
        $arrived = Wait-Until { @((Invoke-Api GET "$merchantUrl/admin/received?merchant=$hookMerchant").Json).Count -ge 2 } 120
        Assert-That $arrived "the merchant came back and received the events"
        $received = @((Invoke-Api GET "$merchantUrl/admin/received?merchant=$hookMerchant").Json)
        Assert-That ($received.Count -eq 2) "exactly two events were accepted, once each"
        Assert-That ($received[0].type -eq "payment.succeeded" -and $received[1].type -eq "refund.succeeded") "in order: payment.succeeded, then refund.succeeded"

        $state = (Invoke-Api GET "$merchantUrl/admin/state").Json
        $rejectedJson = ConvertTo-Json -InputObject $state.rejected -Depth 5 -Compress
        Assert-That ($rejectedJson -eq "{}") "every delivery carried a valid signature (the simulator rejected none)"

        Write-Host "  -- replay --" -ForegroundColor DarkGray
        $delivered = @((Invoke-Api GET "$PaymentUrl/webhooks/deliveries?merchantId=$hookMerchant&status=DELIVERED").Json)
        $first = $delivered | Where-Object { $_.eventType -eq "payment.succeeded" } | Select-Object -Last 1
        $replay = Invoke-Api POST "$PaymentUrl/webhooks/deliveries/$($first.id)/replay" @{ merchantId = $hookMerchant }
        Assert-That ($replay.Status -eq 201) "the merchant asked for the payment event again (HTTP 201)"
        $absorbed = Wait-Until { (Invoke-Api GET "$merchantUrl/admin/state").Json.duplicates -ge 1 } 60
        Assert-That $absorbed "it arrived again and the merchant recognised it by its event id"
        Assert-That (@((Invoke-Api GET "$merchantUrl/admin/received?merchant=$hookMerchant").Json).Count -eq 2) "so it was not processed twice"

        Write-Host "  -- secret rotation --" -ForegroundColor DarkGray
        $rotated = Invoke-Api POST "$PaymentUrl/webhooks/endpoints/$($ep.Json.id)/rotate-secret" @{ merchantId = $hookMerchant; overlapMinutes = 60 }
        Assert-That ($rotated.Status -eq 200 -and $rotated.Json.secret -ne $firstSecret) "a new secret was issued"
        Invoke-Api PUT "$merchantUrl/admin/config" @{ secrets = @($firstSecret) } | Out-Null   # a merchant that has not switched yet
        $p2 = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $hookMerchant; amountPaise = 10000; method = "UPI" } @{ "Idempotency-Key" = "e2e-$run-hook-pay2" }
        $viaOld = Wait-Until { @((Invoke-Api GET "$merchantUrl/admin/received?merchant=$hookMerchant").Json).Count -ge 3 } 60
        Assert-That $viaOld "during the overlap a merchant still on the OLD secret keeps verifying"
        Invoke-Api PUT "$merchantUrl/admin/config" @{ secrets = @($rotated.Json.secret) } | Out-Null   # the merchant has switched
        $p3 = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $hookMerchant; amountPaise = 10000; method = "UPI" } @{ "Idempotency-Key" = "e2e-$run-hook-pay3" }
        $viaNew = Wait-Until { @((Invoke-Api GET "$merchantUrl/admin/received?merchant=$hookMerchant").Json).Count -ge 4 } 60
        Assert-That $viaNew "and one that has switched to the NEW secret verifies too"

        Write-Host "  -- a merchant with the wrong secret --" -ForegroundColor DarkGray
        Invoke-Api PUT "$merchantUrl/admin/config" @{ secrets = @("whsec_not_the_right_one") } | Out-Null
        $p4 = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $hookMerchant; amountPaise = 10000; method = "UPI" } @{ "Idempotency-Key" = "e2e-$run-hook-pay4" }
        $refused = Wait-Until { (Invoke-Api GET "$merchantUrl/admin/state").Json.rejected.BAD_SIGNATURE -ge 1 } 60
        Assert-That $refused "a merchant that cannot verify the signature refuses it (401)"
        Invoke-Api PUT "$merchantUrl/admin/config" @{ secrets = @($rotated.Json.secret) } | Out-Null
        $recovered = Wait-Until { @((Invoke-Api GET "$merchantUrl/admin/received?merchant=$hookMerchant").Json).Count -ge 5 } 120
        Assert-That $recovered "and once it has the right secret the retried event is delivered"
    }
    if ($IncludeReconciliation) {
        Write-Host "`n== 14. Reconciliation: a charge we never heard about is found, reversed, and the books settle ==" -ForegroundColor Cyan
        $sim = "http://localhost:8082"
        $recMerchant = "e2e-rec-$run"
        $winFrom = [DateTime]::UtcNow.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
        $winTo = [DateTime]::UtcNow.AddHours(2).ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
        function Set-Alpha($lost) {
            Invoke-Api PUT "$sim/admin/psps/alpha" @{ errorPercent = 0; declinePercent = 0; minLatencyMillis = 0; maxLatencyMillis = 0; mode = "UP"; lostResponsePercent = $lost } | Out-Null
        }
        function Reconcile($provider) {
            $file = Invoke-Api POST "$PaymentUrl/reconciliation/settlement-files/fetch" @{ provider = $provider; from = $winFrom; to = $winTo }
            return (Invoke-Api POST "$PaymentUrl/reconciliation/runs" @{ settlementFileId = $file.Json.id; marginSeconds = 0 }).Json
        }
        function OpenBreaks($provider) { return @((Invoke-Api GET "$PaymentUrl/reconciliation/breaks?status=OPEN&provider=$provider").Json) }

        # 1. Alpha charges the customer, its answer is lost, and the other providers are down: the payment fails.
        foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
        Set-Alpha 100
        Set-Psp "bravo" "DOWN"; Set-Psp "charlie" "DOWN"
        $lost = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $recMerchant; amountPaise = 12345; method = "UPI" } @{ "Idempotency-Key" = "e2e-$run-rec-lost" }
        Assert-That ($lost.Json.status -eq "FAILED") "the customer's charge happened at the provider, but we recorded a failed payment"
                $chargedAtAlpha = @(@((Invoke-Api GET "$sim/admin/psps/alpha/events").Json) |
            Where-Object { $_.type -eq "CHARGE" -and $_.merchantReference -like "$($lost.Json.id):*" })
        Assert-That ($chargedAtAlpha.Count -eq 1) "alpha charged the customer (it is in alpha's own records) although we saw a failure"

        # 2. Two ordinary payments, both at alpha (the only provider up), with the ledger given time to book them.
        Set-Alpha 0
        $p2 = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $recMerchant; amountPaise = 10000; method = "UPI" } @{ "Idempotency-Key" = "e2e-$run-rec-2" }
        $p3 = Invoke-Api POST "$PaymentUrl/payments" @{ merchantId = $recMerchant; amountPaise = 20000; method = "UPI" } @{ "Idempotency-Key" = "e2e-$run-rec-3" }
        Assert-That ($p2.Json.status -eq "SUCCEEDED" -and $p3.Json.status -eq "SUCCEEDED") "two ordinary payments succeeded"
        foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
        Wait-Until { [int](docker exec paymesh-postgres psql -U paymesh -d payments -tAc "SELECT count(*) FROM ledger_outbox WHERE status = 'PENDING'").Trim() -eq 0 } 60 | Out-Null
        Start-Sleep -Seconds 10

        # 3. Reconcile: exactly the lost charge is reported, and the ledger could be read.
        # $run1 = Reconcile "alpha"
        # Assert-That ($run1.ledgerChecked -eq $true) "the run could read the ledger"
        # $stray = OpenBreaks "alpha" | Where-Object { $_.reference -like "$($lost.Json.id):*" }
        # Assert-That (@($stray).Count -eq 1 -and $stray.type -eq "UNCONFIRMED" -and $stray.subject -eq "CHARGE") "the charge we never heard about is found (UNCONFIRMED)"
        # #Assert-That ((OpenBreaks "alpha").Count -eq 1) "and it is the only open break: everything else agrees, including the ledger"
        # $firstRunBreaks = @(OpenBreaks "alpha")
        # Write-Host "`n  First reconciliation run - open breaks:" -ForegroundColor Yellow
        # $firstRunBreaks | ConvertTo-Json -Depth 10 | Write-Host
        # Assert-That ($firstRunBreaks.Count -eq 1) "and it is the only open break: everything else agrees, including the ledger"
        $run1 = Reconcile "alpha"
        Write-Host "`nFIRST RUN SUMMARY:" -ForegroundColor Yellow
        $run1 | ConvertTo-Json -Depth 10 | Write-Host

        Assert-That ($run1.ledgerChecked -eq $true) "the run could read the ledger"

        $stray = OpenBreaks "alpha" | Where-Object { $_.reference -like "$($lost.Json.id):*" }
        Assert-That (@($stray).Count -eq 1 -and $stray.type -eq "UNCONFIRMED" -and $stray.subject -eq "CHARGE") "the charge we never heard about is found (UNCONFIRMED)"

        $firstRunBreaks = @(OpenBreaks "alpha")
        Write-Host "`nALL FIRST-RUN OPEN BREAKS:" -ForegroundColor Yellow
        $firstRunBreaks | ConvertTo-Json -Depth 10 | Write-Host

        Assert-That ($firstRunBreaks.Count -eq 1) "and it is the only open break: everything else agrees, including the ledger"

        # 4. Reverse it: the customer is made whole and the provider's net for that charge is zero.
        $rev = Invoke-Api POST "$PaymentUrl/reconciliation/breaks/$($stray.id)/resolve" @{ action = "REVERSE_CHARGE"; resolvedBy = "e2e"; note = "customer charged but the payment failed" }
        Assert-That ($rev.Status -eq 200 -and $rev.Json.status -eq "RESOLVED") "an operator reversed it (RESOLVED)"
        $events = @((Invoke-Api GET "$sim/admin/psps/alpha/events").Json)
        $charged = ($events | Where-Object { $_.type -eq "CHARGE" -and $_.merchantReference -eq $stray.reference } | Measure-Object -Property amountPaise -Sum).Sum
        $refunded = ($events | Where-Object { $_.type -eq "REFUND" -and $_.merchantReference -eq "reversal:$($stray.id)" } | Measure-Object -Property amountPaise -Sum).Sum
        Assert-That (($charged - $refunded) -eq 0 -and $charged -eq 12345) "the provider's net for that customer is zero (charged 12345, refunded 12345)"
        $again = Invoke-Api POST "$PaymentUrl/reconciliation/breaks/$($stray.id)/resolve" @{ action = "REVERSE_CHARGE"; resolvedBy = "e2e"; note = "again" }
        Assert-That ($again.Status -eq 409) "reversing it a second time is refused (HTTP 409)"

        # 5. Reconcile again: the provider's file now also lists our reversal, and nothing is open.
        $run2 = Reconcile "alpha"
        Assert-That ((OpenBreaks "alpha").Count -eq 0) "a clean run: the reversal is recognised and the resolved break stays resolved"

        # 6. The provider's file lies in three different ways, one at a time. Each lie must produce exactly its own
        #    break, and withdrawing the lie must make the break clear by itself.
        function Charge-Reference($paymentId) {
            # The reference alpha echoes for a payment's charge (<paymentId>:<attempt>), read from alpha's own records.
            return (@((Invoke-Api GET "$sim/admin/psps/alpha/events").Json) |
                Where-Object { $_.type -eq "CHARGE" -and $_.merchantReference -like "${paymentId}:*" } |
                Select-Object -First 1).merchantReference
        }
        function Clear-Faults { Invoke-RestMethod -Method Delete -Uri "$sim/admin/psps/alpha/settlement-faults" | Out-Null }
        function Set-Fault($faults) {
            $payload = @{
                drop = @()
                amountOverrides = @{}
                phantoms = @()
                truncate = $false
            }

            foreach ($key in $faults.Keys) {
                $payload[$key] = $faults[$key]
            }

            $result = Invoke-Api PUT "$sim/admin/psps/alpha/settlement-faults" $payload

            if ($result.Status -ne 200) {
                throw "Simulator rejected settlement fault configuration: HTTP $($result.Status)"
            }
        }
        $ref2 = Charge-Reference $p2.Json.id
        $ref3 = Charge-Reference $p3.Json.id
        Assert-That ($ref2 -and $ref3) "alpha's own records give the references of both ordinary payments"

        # 6a. The file leaves out a charge that really happened.
        Set-Fault @{ drop = @($ref2) }
        Reconcile "alpha" | Out-Null
        $open = @(OpenBreaks "alpha")
        Write-Host "`n  After dropping a provider charge - open breaks:" -ForegroundColor Yellow
        $open | ConvertTo-Json -Depth 10 | Write-Host

        Assert-That ($open.Count -eq 1 -and $open[0].type -eq "MISSING_AT_PROVIDER" -and $open[0].reference -eq $ref2) "a charge the provider leaves out of its file is reported (MISSING_AT_PROVIDER)"
        Clear-Faults
        $healed = Reconcile "alpha"
        Assert-That ($healed.cleared -eq 1 -and @(OpenBreaks "alpha").Count -eq 0) "the corrected file clears it by itself"

        # 6b. The file reports a different amount.
        Set-Fault @{ amountOverrides = @{ $ref3 = 19000 } }
        Reconcile "alpha" | Out-Null
        $open = @(OpenBreaks "alpha")
        Assert-That ($open.Count -eq 1 -and $open[0].type -eq "AMOUNT_MISMATCH" -and $open[0].reference -eq $ref3) "a different amount is reported (AMOUNT_MISMATCH)"
        Assert-That ($open[0].expectedPaise -eq 20000 -and $open[0].actualPaise -eq 19000) "with both figures: we say 20000 paise, the provider says 19000"
        Clear-Faults
        Assert-That ((Reconcile "alpha").cleared -eq 1 -and @(OpenBreaks "alpha").Count -eq 0) "and it clears once the file is right"

        # 6c. The file lists money we never asked for.
        $ghost = "ghost-$run"
        Set-Fault @{ phantoms = @(@{ merchantReference = $ghost; amountPaise = 777 }) }
        Reconcile "alpha" | Out-Null
        $open = @(OpenBreaks "alpha")
        Assert-That ($open.Count -eq 1 -and $open[0].type -eq "UNKNOWN" -and $open[0].reference -eq $ghost) "money the provider claims to have moved that we never asked for is reported (UNKNOWN)"
        $unknownId = $open[0].id
        $tryReverse = Invoke-Api POST "$PaymentUrl/reconciliation/breaks/$unknownId/resolve" @{ action = "REVERSE_CHARGE"; resolvedBy = "e2e"; note = "try" }
        Assert-That ($tryReverse.Status -eq 422) "an UNKNOWN charge cannot be reversed (HTTP 422): it might be another system's money"
        $noNote = Invoke-Api POST "$PaymentUrl/reconciliation/breaks/$unknownId/resolve" @{ action = "ACKNOWLEDGE"; resolvedBy = "e2e" }
        Assert-That ($noNote.Status -eq 422) "acknowledging without a note is refused (HTTP 422)"
        $ack = Invoke-Api POST "$PaymentUrl/reconciliation/breaks/$unknownId/resolve" @{ action = "ACKNOWLEDGE"; resolvedBy = "e2e"; note = "confirmed with the provider: another merchant account" }
        Assert-That ($ack.Status -eq 200 -and $ack.Json.status -eq "RESOLVED") "a person can acknowledge it, with a note (RESOLVED)"
        Reconcile "alpha" | Out-Null
        Assert-That ((Invoke-Api GET "$PaymentUrl/reconciliation/breaks/$unknownId").Json.status -eq "RESOLVED") "a later run that still finds it does not reopen what a person decided"
        Clear-Faults

        # 6d. The file is cut short. It must be refused outright, and no run happens on it.
        Set-Fault @{ truncate = $true }
        $runsBefore = @((Invoke-Api GET "$PaymentUrl/reconciliation/runs?provider=alpha").Json).Count
        $cut = Invoke-Api POST "$PaymentUrl/reconciliation/settlement-files/fetch" @{ provider = "alpha"; from = $winFrom; to = $winTo }
        Assert-That ($cut.Status -eq 422) "a truncated file is refused (HTTP 422)"
        Assert-That (@((Invoke-Api GET "$PaymentUrl/reconciliation/runs?provider=alpha").Json).Count -eq $runsBefore) "and nothing was reconciled against it"
        Clear-Faults

        # 7. Everything is put back, and the books end clean.
        Reconcile "alpha" | Out-Null
        Assert-That (@(OpenBreaks "alpha").Count -eq 0) "with the provider telling the truth again, no break is left open"
        Set-Alpha 0
        foreach ($psp in $pspNames) { Set-Psp $psp "UP" }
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