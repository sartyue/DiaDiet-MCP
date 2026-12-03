# 上传并部署到阿里云（在你自己的终端里运行，会提示输入 SSH 密码）
param(
  [string]$Host_ = "47.111.128.22",
  [string]$User  = "root",
  [string]$Port  = "8090",
  [string]$Dir   = "/opt/diadiet"
)

$bundle = Join-Path $PSScriptRoot "..\DiaDiet-服务器部署包.zip"
if (-not (Test-Path $bundle)) { Write-Host "找不到 $bundle" -ForegroundColor Red; exit 1 }

Write-Host "1/3 上传部署包（约 42 MB，会提示输 SSH 密码）…" -ForegroundColor Cyan
scp $bundle "${User}@${Host_}:/tmp/diadiet.zip"

Write-Host "2/3 远端解包 + 安装 systemd 服务…" -ForegroundColor Cyan
ssh "${User}@${Host_}" @"
set -e
sudo mkdir -p $Dir
sudo rm -rf $Dir/app
sudo apt-get install -y unzip >/dev/null 2>&1 || true
sudo unzip -o /tmp/diadiet.zip -d $Dir >/dev/null
sudo chmod +x $Dir/start.sh
cd $Dir && sudo PORT=$Port ./start.sh deploy
"@

Write-Host "3/3 完成" -ForegroundColor Green
Write-Host ""
Write-Host "  访问： http://${Host_}:${Port}/" -ForegroundColor Green
Write-Host "  别忘了在阿里云控制台 → 安全组 放行 TCP ${Port}（源 0.0.0.0/0）" -ForegroundColor Yellow
Write-Host ""
Write-Host "  看日志： ssh ${User}@${Host_} 'sudo journalctl -u diadiet -f'" -ForegroundColor DarkGray
Write-Host "  重启：   ssh ${User}@${Host_} 'sudo systemctl restart diadiet'" -ForegroundColor DarkGray