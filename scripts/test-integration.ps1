param(
    [string]$BaseUrl = 'http://localhost:5000',
    [string]$OutputPath = (Join-Path $PSScriptRoot '..\reports\technical\integration-results.csv')
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$base = $BaseUrl.TrimEnd('/')
$testEmail = "codex.integration.$([guid]::NewGuid().ToString('N'))@example.test"
$createdId = $null
$results = [System.Collections.Generic.List[object]]::new()

function Invoke-Api {
    param([string]$Method, [string]$Path, [hashtable]$Form)
    $client = [System.Net.Http.HttpClient]::new()
    try {
        $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($Method), "$base$Path")
        if ($null -ne $Form) {
            $pairs = [System.Collections.Generic.List[System.Collections.Generic.KeyValuePair[string,string]]]::new()
            foreach ($key in $Form.Keys) { $pairs.Add([System.Collections.Generic.KeyValuePair[string,string]]::new([string]$key,[string]$Form[$key])) }
            $request.Content = [System.Net.Http.FormUrlEncodedContent]::new($pairs)
        }
        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        $body = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        return @{ Status = [int]$response.StatusCode; Body = $body }
    } catch {
        if ($_.Exception.Response) {
            $status = [int]$_.Exception.Response.StatusCode
            $body = ''
            try { $body = $_.ErrorDetails.Message } catch { }
            return @{ Status = $status; Body = $body }
        }
        throw
    } finally { $client.Dispose() }
}

function Add-Check {
    param([string]$Name, [int]$Expected, [scriptblock]$Action)
    $actual = 0; $detail = ''; $outcome = 'FAIL'
    try {
        $value = & $Action
        if ($value -is [hashtable] -and $value.ContainsKey('Status')) {
            $actual = [int]$value.Status; $detail = "HTTP $actual"
            if ($actual -eq $Expected) { $outcome = 'PASS' }
        } else {
            $actual = 200; $detail = [string]$value
            if ($Expected -eq 200) { $outcome = 'PASS' }
        }
    } catch { $detail = $_.Exception.Message }
    $results.Add([pscustomobject]@{ Scenario = $Name; Expected = $Expected; Actual = $actual; Result = $outcome; Detail = $detail })
}

try {
    Add-Check 'GET dashboard summary' 200 { Invoke-Api GET '/api/dashboard' $null }
    Add-Check 'GET member list' 200 { Invoke-Api GET '/api/members' $null }
    Add-Check 'GET members filtered by ACTIVE' 200 { Invoke-Api GET '/api/members?status=ACTIVE' $null }
    Add-Check 'GET members searched by name' 200 { Invoke-Api GET '/api/members?q=Арман' $null }
    Add-Check 'GET trainer catalog' 200 { Invoke-Api GET '/api/trainers' $null }
    Add-Check 'GET upcoming bookings' 200 { Invoke-Api GET '/api/bookings' $null }

    $create = Invoke-Api POST '/api/members' @{ name='Integration Test'; email=$testEmail; phone='+70000009999'; plan='START' }
    $createdId = ([regex]::Match($create.Body, '"id"\s*:\s*(\d+)')).Groups[1].Value
    $results.Add([pscustomobject]@{ Scenario='POST create valid member'; Expected=201; Actual=$create.Status; Result=$(if($create.Status -eq 201 -and $createdId){'PASS'}else{'FAIL'}); Detail='Temporary synthetic member created; values omitted.' })

    Add-Check 'GET created member is persisted' 200 {
        $list = Invoke-Api GET "/api/members?q=$testEmail" $null
        if ($list.Status -ne 200 -or $list.Body -notmatch [regex]::Escape($testEmail)) { throw 'Created test member was not found in PostgreSQL-backed API response' }
        $list
    }
    Add-Check 'POST booking for eligible client succeeds' 201 {
        Invoke-Api POST '/api/bookings' @{memberId=$createdId;trainerId='1';sessionAt=(Get-Date).AddDays(2).ToString('yyyy-MM-ddTHH:mm');note='integration test'}
    }
    Add-Check 'POST status change for existing member succeeds' 200 { Invoke-Api POST "/api/members/$createdId/status" $null }
    Add-Check 'POST duplicate email rejected' 409 { Invoke-Api POST '/api/members' @{name='Duplicate';email=$testEmail;phone='+70000009998';plan='START'} }
    Add-Check 'POST unsupported plan rejected' 400 { Invoke-Api POST '/api/members' @{name='Bad Plan';email="bad.plan.$([guid]::NewGuid().ToString('N'))@example.test";phone='+70000009997';plan='GOLD'} }
    Add-Check 'POST malformed email rejected' 400 { Invoke-Api POST '/api/members' @{name='Bad Email';email='not-an-email';phone='+70000009996';plan='START'} }
    Add-Check 'POST booking in the past rejected' 400 { Invoke-Api POST '/api/bookings' @{memberId='1';trainerId='1';sessionAt='2020-01-01T10:00';note='test'} }
    Add-Check 'POST booking requires active eligible member/trainer' 400 { Invoke-Api POST '/api/bookings' @{memberId='99999999';trainerId='99999999';sessionAt=(Get-Date).AddDays(2).ToString('yyyy-MM-ddTHH:mm');note='test'} }
    Add-Check 'POST status change for missing member returns 404' 404 { Invoke-Api POST '/api/members/99999999/status' $null }
    Add-Check 'DELETE missing member returns 404' 404 { Invoke-Api DELETE '/api/members/99999999' $null }
} finally {
    if ($createdId) {
        $cleanup = Invoke-Api DELETE "/api/members/$createdId" $null
        $results.Add([pscustomobject]@{ Scenario='Cleanup temporary integration member'; Expected=200; Actual=$cleanup.Status; Result=$(if($cleanup.Status -eq 200){'PASS'}else{'FAIL'}); Detail="HTTP $($cleanup.Status); synthetic member and any test booking removed." })
    }
}

$folder = Split-Path -Parent $OutputPath
New-Item -ItemType Directory -Force -Path $folder | Out-Null
$results | Export-Csv -NoTypeInformation -Encoding utf8 -Path $OutputPath
$results | Format-Table Scenario,Expected,Actual,Result -AutoSize
"Saved results: $OutputPath"
if (($results | Where-Object Result -ne 'PASS').Count -gt 0) { exit 1 }
