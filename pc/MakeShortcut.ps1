# Creates a PTT shortcut on the desktop that starts the PC app without a console window.
$pythonw = (Get-Command pythonw.exe -ErrorAction Stop).Source
$link = Join-Path ([Environment]::GetFolderPath("Desktop")) "PTT.lnk"
$shell = New-Object -ComObject WScript.Shell
$shortcut = $shell.CreateShortcut($link)
$shortcut.TargetPath = $pythonw
$shortcut.Arguments = '"' + (Join-Path $PSScriptRoot "PttPc.py") + '"'
$shortcut.WorkingDirectory = $PSScriptRoot
$shortcut.IconLocation = "$env:SystemRoot\System32\SndVol.exe,0"
$shortcut.Description = "Push to talk"
$shortcut.Save()
Write-Output ("Shortcut created: " + $link)
