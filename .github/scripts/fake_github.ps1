# Starts .github/scripts/fake_github.py on 127.0.0.1:47900, serving loader/, for the rest of the job, and waits until it
# answers. Run from the repository root. Its log is fake-github.log.
#
# It has to outlive the step that starts it; the runner ends it with the job. On Windows the runner also ends every
# process a step started (a job object) when the step ends, so there it's started through WMI, outside that job. A WMI
# process gets the machine's environment, not the step's, hence python's full path.
$ErrorActionPreference = 'Stop'
$port = 47900
if ($IsWindows) {
    $python = (Get-Command python).Source
    $cmd = "cmd /c `"`"$python`" -I .github\scripts\fake_github.py loader --port $port --log fake-github.log 2> fake-github.err`""
    $r = Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{ CommandLine = $cmd; CurrentDirectory = $PWD.Path }
    if ($r.ReturnValue -ne 0) { Write-Error "Win32_Process.Create returned $($r.ReturnValue)"; exit 1 }
} else {
    Start-Process -FilePath python3 -ArgumentList '-I', '.github/scripts/fake_github.py', 'loader', '--port', $port, '--log', 'fake-github.log' `
        -RedirectStandardError fake-github.err
}
foreach ($i in 1..60) {
    try {
        [System.Net.Sockets.TcpClient]::new('127.0.0.1', $port).Dispose()
        Get-Content fake-github.log
        exit 0
    } catch { Start-Sleep 1 }
}
Get-Content fake-github.log, fake-github.err -ErrorAction SilentlyContinue
Write-Error 'the fake GitHub did not start'
