<#
.SYNOPSIS
  Shows the verifier catching someone who rewrites the ledger behind its back.

.DESCRIPTION
  Needs the whole stack running:
    docker compose -f infra/docker-compose.yml --profile app up -d --build --wait
  Books a few captures, lets them settle, then tampers directly in the ledger database with the
  ledger's own guards switched off, and shows what the verifier says each time. Every tampering
  step is undone, so the ledger ends clean.
#>
[CmdletBinding()]
param(
    [string]$LedgerUrl = "http://localhost:8081",
    [string]$VerifierUrl = "http://localhost:8083",
    [int]$SettleWaitSeconds = 20   # a little longer than the stack's 15 s settle margin
)

$ErrorActionPreference = "Stop"

function Show-Report {
    param([string]$Title)
    $report = Invoke-RestMethod -Method Post -Uri "$VerifierUrl/verification/run"
    Write-Host ""
    Write-Host "== $Title ==" -ForegroundColor Cyan
    $color = if ($report.status -eq "PASS") { "Green" } else { "Red" }
    Write-Host ("overall: {0}" -f $report.status) -ForegroundColor $color
    $report.checks | ForEach-Object { "  {0,-16} {1,-5} {2}" -f $_.check, $_.status, $_.detail }
}

function Invoke-Sql {
    param([string]$Sql)
    $Sql | docker exec -i paymesh-postgres psql -U paymesh -d ledger -v ON_ERROR_STOP=1 -q | Out-Null
}

# Switches the ledger's own guards off, edits the first $Rows postings of an entry by $Delta paise, switches them on.
function Edit-Entry {
    param([string]$Reference, [int]$Rows, [int]$Delta)
    Invoke-Sql @"
ALTER TABLE postings DISABLE TRIGGER USER;
UPDATE postings SET amount_paise = amount_paise + $Delta
 WHERE id IN (SELECT p.id FROM postings p JOIN journal_entries e ON e.id = p.journal_entry_id
               WHERE e.reference = '$Reference' ORDER BY p.id LIMIT $Rows);
ALTER TABLE postings ENABLE TRIGGER USER;
"@
}

$run = [guid]::NewGuid().ToString("N").Substring(0, 8)
$references = @()
1..3 | ForEach-Object {
    $paymentId = [guid]::NewGuid().ToString()
    $references += "payment:${paymentId}:capture"
    $event = @{
        eventId = [guid]::NewGuid().ToString(); paymentId = $paymentId; merchantId = "verifier-demo-$run"
        provider = "alpha"; grossPaise = 10000; feePaise = 200
        occurredAt = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ") } | ConvertTo-Json -Compress
    Invoke-RestMethod -Method Post -Uri "$LedgerUrl/captures" -ContentType "application/json" -Body $event | Out-Null
}
Write-Host "Booked 3 captures. Waiting $SettleWaitSeconds s for them to settle into a checkpoint..."
Start-Sleep -Seconds $SettleWaitSeconds

Show-Report "1. A healthy ledger (the first run also takes a checkpoint)"

Edit-Entry $references[0] 2 100
Show-Report "2. History rewritten, every entry still balanced: only the history check can see it"
Edit-Entry $references[0] 2 -100
Show-Report "3. The edit is undone: the books are clean again"

Edit-Entry $references[1] 1 500
Show-Report "4. One leg corrupted: the arithmetic checks and the history check all fire"
Edit-Entry $references[1] 1 -500
Show-Report "5. Undone again"