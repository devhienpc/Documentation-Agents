# ==============================================================================
# dev.ps1 - Script khởi động nhanh toàn bộ hệ thống docs-portal trên Windows
# Chạy: .\dev.ps1
# ==============================================================================
$ErrorActionPreference = "Stop"
$RootDir = $PSScriptRoot

# 1. Nạp biến môi trường từ file .env nếu có
$EnvFile = Join-Path $RootDir ".env"
if (Test-Path $EnvFile) {
    Write-Host "[1/4] Đang nạp biến môi trường từ .env..." -ForegroundColor Cyan
    Get-Content $EnvFile | ForEach-Object {
        $line = $_.Trim()
        if ($line -and -not $line.StartsWith("#") -and $line.Contains("=")) {
            $parts = $line.Split("=", 2)
            $key = $parts[0].Trim()
            $val = $parts[1].Trim()
            [Environment]::SetEnvironmentVariable($key, $val, "Process")
        }
    }
}

# 2. Tự động tìm JAVA_HOME nếu chưa được cấu hình
if (-not $env:JAVA_HOME -or -not (Test-Path $env:JAVA_HOME)) {
    $jdk = Get-ChildItem "C:\Program Files\Java\jdk-*" -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending |
        Select-Object -First 1
    if ($jdk) {
        $env:JAVA_HOME = $jdk.FullName
        Write-Host "      Tự động chọn JAVA_HOME=$($env:JAVA_HOME)" -ForegroundColor DarkGray
    } else {
        Write-Warning "Không tìm thấy JDK trong C:\Program Files\Java. Vui lòng thiết lập JAVA_HOME."
    }
}


# 3. Xác định có cần chạy mock-2.1 không (chỉ chạy khi GROUP21_BASE_URL rỗng hoặc trỏ về localhost/127.0.0.1)
$Group21Url = if ($env:GROUP21_BASE_URL) { $env:GROUP21_BASE_URL.Trim() } else { "http://localhost:3000" }
$UseMock21 = $Group21Url -match '^https?://(localhost|127\.0\.0\.1)(:\d+)?(/|$)'

# 4. Cài đặt node_modules nếu chưa có
$MockDir = Join-Path $RootDir "mock-2.1"
if ($UseMock21 -and -not (Test-Path (Join-Path $MockDir "node_modules"))) {
    Write-Host "[3/4] Đang cài đặt dependencies cho mock-2.1..." -ForegroundColor Cyan
    Push-Location $MockDir
    npm install
    Pop-Location
}

$FrontendDir = Join-Path $RootDir "frontend"
if (-not (Test-Path (Join-Path $FrontendDir "node_modules"))) {
    Write-Host "[3/4] Đang cài đặt dependencies cho frontend..." -ForegroundColor Cyan
    Push-Location $FrontendDir
    npm install
    Pop-Location
}

# 5. Mở cửa sổ PowerShell cho mock-2.1 (nếu dùng local), backend và frontend
$BackendDir = Join-Path $RootDir "backend"

if ($UseMock21) {
    Write-Host "[4/4] Đang mở mock-2.1, backend và frontend..." -ForegroundColor Cyan
    Start-Process powershell -ArgumentList "-NoExit", "-Command", "Set-Location '$MockDir'; Write-Host '=== MOCK 2.1 (port 3000) ===' -ForegroundColor Yellow; node server.js"
} else {
    Write-Host "[4/4] Bỏ qua mock-2.1 (đang dùng API thật: $Group21Url). Đang mở backend và frontend..." -ForegroundColor Cyan
}
Start-Process powershell -ArgumentList "-NoExit", "-Command", "Set-Location '$BackendDir'; `$env:JAVA_HOME='$($env:JAVA_HOME)'; Write-Host '=== BACKEND SPRING BOOT (port 8080) ===' -ForegroundColor Green; .\mvnw.cmd spring-boot:run"
Start-Process powershell -ArgumentList "-NoExit", "-Command", "Set-Location '$FrontendDir'; Write-Host '=== FRONTEND VITE (port 5173) ===' -ForegroundColor Magenta; npm run dev"

Write-Host ""
Write-Host "Hoàn tất! Các dịch vụ đang khởi động tại:" -ForegroundColor Green
Write-Host "  - Frontend : http://localhost:5173"
Write-Host "  - Backend  : http://localhost:8080/api/health"
if ($UseMock21) {
    Write-Host "  - Mock 2.1 : http://localhost:3000"
} else {
    Write-Host "  - Nhóm 2.1 : $Group21Url (API thật)"
}
Write-Host "  - Qdrant   : http://localhost:6333/dashboard"
