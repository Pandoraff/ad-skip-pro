# 一键部署 AdSkip Pro 上报网关到 Cloudflare Workers
param(
    [Parameter(Mandatory = $true)][string]$GitHubOwner,
    [Parameter(Mandatory = $true)][string]$GitHubRepo
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

# 自动写入仓库坐标到 wrangler.toml
$toml = @"
name = "adskip-report-gateway"
main = "src/index.ts"
compatibility_date = "2026-01-01"

[vars]
GITHUB_OWNER = "$GitHubOwner"
GITHUB_REPO = "$GitHubRepo"
"@
Set-Content -Path "wrangler.toml" -Value $toml -Encoding UTF8

Write-Host "==> 1. 安装依赖" -ForegroundColor Cyan
npm install

Write-Host "==> 2. 登录 Cloudflare（浏览器授权一次即可）" -ForegroundColor Cyan
npx wrangler login

Write-Host "==> 3. 设置 GitHub Token Secret（仅需该仓库 Issues 读写权限）" -ForegroundColor Cyan
npx wrangler secret put GITHUB_TOKEN

Write-Host "==> 4. 设置可选上报口令 REPORT_SECRET（防陌生人刷屏，可随机输入一串字符）" -ForegroundColor Cyan
npx wrangler secret put REPORT_SECRET

Write-Host "==> 5. 部署 Worker" -ForegroundColor Cyan
npx wrangler deploy
