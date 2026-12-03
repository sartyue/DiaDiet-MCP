# 打印本机所有可用的访问地址（手机/其他电脑用这些，不是 127.0.0.1）
$port = 8080
$listen = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue
if (-not $listen) {
  Write-Host "8080 没有在监听：后端没起来。" -ForegroundColor Yellow
  Write-Host "启动： cd backend; java -jar target\diadiet-backend-1.0.0.jar" -ForegroundColor DarkGray
  return
}

$ips = Get-NetIPAddress -AddressFamily IPv4 |
  Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254*' } |
  Sort-Object InterfaceAlias

Write-Host ""
Write-Host "本机：      http://127.0.0.1:$port/" -ForegroundColor Green
foreach ($ip in $ips) {
  $line = "局域网：    http://{0}:{1}/    （{2}）" -f $ip.IPAddress, $port, $ip.InterfaceAlias
  Write-Host $line -ForegroundColor Green
}
Write-Host ""
Write-Host "手机要连的是『局域网』那一行，并且要和电脑在同一个 Wi-Fi 下。" -ForegroundColor DarkGray
Write-Host "手机开着移动数据时连不上——127.0.0.1 指的是手机自己。" -ForegroundColor DarkGray
Write-Host ""