# 측정 직전 「지금 CPU를 많이 쓰는 프로세스」 상위 6개 + 전체 CPU %를 results/cpu_log.txt 에 덧붙임
# 실행: powershell -File scripts/cpu_top.ps1 -Tag "mvc 1회차"
param([string]$Tag = "")
$cores = [Environment]::ProcessorCount
$s = Get-Counter '\Process(*)\% Processor Time' -SampleInterval 2 -MaxSamples 1
$top = $s.CounterSamples | Where-Object { $_.InstanceName -notin @('_total', 'idle') } |
    Sort-Object CookedValue -Descending | Select-Object -First 6 |
    ForEach-Object { '{0}={1:N0}%' -f $_.InstanceName, ($_.CookedValue / $cores) }
$total = (Get-Counter '\Processor(_Total)\% Processor Time' -SampleInterval 1 -MaxSamples 1).CounterSamples[0].CookedValue
$line = '{0} [{1}] totalCPU={2:N0}% top: {3}' -f (Get-Date -Format 'MM-dd HH:mm:ss'), $Tag, $total, ($top -join ', ')
$line | Out-File -Append -Encoding utf8 (Join-Path $PSScriptRoot '..\results\cpu_log.txt')
$line
