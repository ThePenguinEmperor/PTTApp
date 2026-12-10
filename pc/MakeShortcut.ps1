# Creates a PTT shortcut on the desktop: to dist\PTT.exe when built, otherwise to the source with pythonw.
$link = Join-Path ([Environment]::GetFolderPath("Desktop")) "PTT.lnk"
$exe = Join-Path $PSScriptRoot "dist\PTT.exe"
$shortcut = (New-Object -ComObject WScript.Shell).CreateShortcut($link)
if (Test-Path $exe) {
    $shortcut.TargetPath = $exe
    $shortcut.Arguments = ""
    $shortcut.WorkingDirectory = Split-Path $exe
} else {
    $shortcut.TargetPath = (Get-Command pythonw.exe -ErrorAction Stop).Source
    $shortcut.Arguments = '"' + (Join-Path $PSScriptRoot "PttPc.py") + '"'
    $shortcut.WorkingDirectory = $PSScriptRoot
}
$shortcut.IconLocation = (Join-Path $PSScriptRoot "Ptt.ico") + ",0"
$shortcut.Description = "Push to talk"
$shortcut.Save()
Write-Output ("Shortcut created: " + $link + " -> " + $shortcut.TargetPath)
