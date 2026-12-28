<#
.SYNOPSIS
  Checks that every metric the dashboard and the alert rules use actually exists in Prometheus.
.DESCRIPTION
  Start the stack and monitoring, send some traffic, then run this. A name reported MISSING is
  either not recorded yet (some metrics only appear after their first event) or spelled differently
  than the dashboard assumes.
#>
[CmdletBinding()]
param([string]$PrometheusUrl = "http://localhost:9090")

$root = Split-Path -Parent $PSScriptRoot
$text = (Get-Content (Join-Path $root "infra/grafana/dashboards/paymesh.json") -Raw) +
        (Get-Content (Join-Path $root "infra/prometheus/alerts.yml") -Raw)
$names = [regex]::Matches($text, '\b(paymesh_[a-z_]+|kafka_consumer_[a-z_]+|http_server_requests_seconds_bucket)') |
    ForEach-Object { $_.Value } | Sort-Object -Unique

$missing = 0
foreach ($name in $names) {
    $result = Invoke-RestMethod "$PrometheusUrl/api/v1/query" -Method Get -Body @{ query = $name }
    $series = @($result.data.result).Count
    if ($series -gt 0) { Write-Host ("  [ok]      {0}  ({1} series)" -f $name, $series) -ForegroundColor Green }
    else { Write-Host ("  [MISSING] {0}" -f $name) -ForegroundColor Yellow; $missing++ }
}
Write-Host "`n$($names.Count) metric names checked, $missing without data."