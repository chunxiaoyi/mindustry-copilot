# One picture of the game's window for every file name that comes in. Nothing is taken while another window is in front.
Add-Type -AssemblyName System.Drawing
Add-Type @"
using System;
using System.Text;
using System.Runtime.InteropServices;
public class Win{
  public struct Rect{ public int L, T, R, B; }
  public struct Pt{ public int X, Y; }
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint process);
  [DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr h, out Rect r);
  [DllImport("user32.dll")] public static extern bool ClientToScreen(IntPtr h, ref Pt p);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
}
"@
[void][Win]::SetProcessDPIAware()
$dir = (Get-Location).Path
while($true){
  $name = [Console]::In.ReadLine()
  if($null -eq $name){ break }
  try{
    $h = [Win]::GetForegroundWindow()
    $s = New-Object System.Text.StringBuilder 256
    [void][Win]::GetWindowText($h, $s, 256)
    if($name -notmatch '^(?:[0-9]+|[a-f0-9-]{36})\.png$'){ continue }
    if($s.ToString() -notmatch '^Mindustry(?:$|[ |:-])'){ Write-Output "$name skipped: the window in front is not the game"; continue }
    [uint32]$gameProcess = 0
    [void][Win]::GetWindowThreadProcessId($h,[ref]$gameProcess)
    if((Get-Process -Id $gameProcess -ErrorAction Stop).ProcessName -notin @('Mindustry','javaw','java')){ continue }
    $r = New-Object Win+Rect
    $p = New-Object Win+Pt
    [void][Win]::GetClientRect($h, [ref]$r)
    [void][Win]::ClientToScreen($h, [ref]$p)
    $w = $r.R - $r.L; $t = $r.B - $r.T
    if($w -lt 50 -or $t -lt 50){ Write-Output "$name skipped: no window to take"; continue }
    $b = New-Object System.Drawing.Bitmap $w, $t
    $g = [System.Drawing.Graphics]::FromImage($b)
    try{
      if([Win]::GetForegroundWindow() -ne $h){ continue }
      $g.CopyFromScreen($p.X, $p.Y, 0, 0, $b.Size)
      if([Win]::GetForegroundWindow() -ne $h){ continue }
      $target = Join-Path $dir $name
      $b.Save("$target.part", [System.Drawing.Imaging.ImageFormat]::Png)
      [System.IO.File]::Move("$target.part", $target)
    }finally{ $g.Dispose(); $b.Dispose() }
    Write-Output "$name taken, $w x $t"
  }catch{ Write-Output "$name failed: $_" }
}
