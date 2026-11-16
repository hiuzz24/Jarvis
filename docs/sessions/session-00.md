# JARVIS Desktop Assistant · Session 00

Ngày 11/11/2026. Kết quả **PASS**. Dự án đủ điều kiện chuyển sang Session 01.

## Phần đã xây dựng

- Maven reactor gồm Spring Boot Server, Java Desktop Agent và Shared. Cả Server và Agent đều có JAR thực thi.
- Server tổ chức theo feature, dùng Spring Web, Validation, Data JPA, Actuator, PostgreSQL JDBC và Flyway. Health API trả HTTP 200 với đúng ba trường trong contract. Spring MVC trả Problem Details cho các lỗi hỗ trợ.
- Agent nhận diện Windows, ghi `INITIALIZED` rồi thoát. Shared chứa `AgentStatus` đang được Agent sử dụng.
- Dashboard Angular standalone dùng Router, HttpClient, Signals và SCSS. Hai trạng thái trực tiếp được lấy qua Angular dev proxy. Compose khai báo PostgreSQL, healthcheck, volume và bind loopback.

## Phiên bản đã kiểm tra

| Thành phần | Phiên bản |
| --- | --- |
| Java | Microsoft OpenJDK 21.0.9 LTS. Build đầu cũng chạy trên JetBrains Runtime 21.0.4. |
| Spring Boot | 3.5.16 |
| Maven | 3.9.12 qua Maven Wrapper 3.3.4 |
| Angular | Framework 21.2.26, CLI và builder 21.2.29 |
| Node.js / npm | 24.22.2 / 11.19.1 |
| PostgreSQL | 16.14 |
| Docker / Compose | Engine 29.7.2 / Compose 5.3.1 |

Java 21 được chọn trong tiến trình build. Java 17 vẫn là phiên bản mặc định của môi trường ban đầu.

## Cấu trúc và tệp chính

```text
D:\jarvis
├── .mvn/wrapper/
│   ├── maven-wrapper.jar
│   └── maven-wrapper.properties
├── .gitattributes
├── .gitignore
├── mvnw
├── mvnw.cmd
├── pom.xml
├── jarvis-server/
│   ├── pom.xml
│   ├── src/main/java/dev/jarvis/server/
│   │   ├── JarvisServerApplication.java
│   │   └── health/HealthController.java
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   └── db/migration/V1__create_app_metadata.sql
│   └── src/test/java/dev/jarvis/server/health/HealthApiIntegrationTest.java
├── jarvis-agent/
│   ├── pom.xml
│   └── src/main/java/dev/jarvis/agent/
│       ├── JarvisAgentApplication.java
│       ├── connection/
│       ├── protocol/
│       ├── security/
│       ├── system/Platform.java
│       └── tools/
├── jarvis-shared/
│   ├── pom.xml
│   └── src/main/java/dev/jarvis/shared/AgentStatus.java
├── jarvis-web/
│   ├── angular.json
│   ├── package.json
│   ├── package-lock.json
│   ├── proxy.conf.json
│   ├── tsconfig.json
│   ├── tsconfig.app.json
│   └── src/
│       ├── main.ts
│       ├── index.html
│       ├── styles.scss
│       └── app/
│           ├── app.routes.ts
│           ├── core/{models,services}/
│           ├── features/dashboard/
│           ├── layout/
│           └── shared/
├── infra/
│   ├── .env.example
│   └── docker-compose.yml
├── scripts/
│   ├── check-env.ps1
│   ├── common.ps1
│   ├── start-db.ps1
│   ├── start-server.ps1
│   ├── start-agent.ps1
│   └── start-web.ps1
├── docs/
│   ├── architecture.md
│   ├── database.md
│   ├── api-contract.md
│   └── sessions/session-00.md
└── README.md
```

Tệp cục bộ `infra/.env` chứa cấu hình phát triển của volume đã kiểm tra và được Git bỏ qua. JAR nằm trong `target/` của từng module. Bản Angular production nằm trong `jarvis-web/dist/jarvis-web/browser/`.

## Lệnh và kết quả thực tế

| Lệnh hoặc phép kiểm tra | Kết quả | Bằng chứng |
| --- | --- | --- |
| `java -version`, `javac -version`, `node -v`, `npm.cmd -v`, `check-env.ps1` | PASS | Tìm thấy JDK 21 đi kèm IDE và Microsoft OpenJDK 21.0.9. |
| `.\mvnw.cmd -v`, kiểm tra SHA-512 bản phân phối | PASS | Wrapper tải và chạy Maven 3.9.12. |
| `.\mvnw.cmd -B -ntp clean verify` | PASS | Parent, Shared, Server và Agent đều SUCCESS. Hai bài kiểm thử HTTP pass, gồm GET contract và POST trả 405 Problem Details. |
| `java -jar jarvis-agent/target/jarvis-agent-0.0.1.jar` | PASS | In đúng ba dòng, gồm Windows và INITIALIZED. |
| `docker version`, `docker compose version`, `docker compose config --quiet` | PASS | Engine 29.7.2, Compose 5.3.1 và cấu hình hợp lệ. |
| `start-db.ps1`, `docker inspect`, `docker compose port postgres 5432` | PASS | Container healthy, host chỉ bind `127.0.0.1:55432`. |
| `java -jar jarvis-server/target/jarvis-server-0.0.1.jar` | PASS | Server khởi động với PostgreSQL container và phục vụ HTTP. |
| `docker compose exec -T postgres psql …` | PASS | Flyway ghi version 1 thành công. `app_metadata` chứa `schema_baseline=1`. |
| `npm.cmd install`, `npm.cmd run build` | PASS | Lockfile được tạo, bản production được build thành công. |
| `ng serve` và gọi hai API trực tiếp hoặc qua proxy | PASS | Health HTTP 200 và đúng JSON contract. Endpoint Database HTTP 200 với UP. |
| Edge headless qua Playwright | PASS | Dashboard render ở 1366×768, không tràn ngang ở 360 px. Nút Check Connection gọi lại hai API cùng origin. Không có lỗi CORS. |
| `docker compose stop postgres` khi Dashboard đang mở | PASS | Khi kiểm tra lại, endpoint Database trả HTTP 503 và Dashboard hiện DOWN, Backend vẫn UP. |
| `start-db.ps1 -Stop` | PASS | Container và network JARVIS được dừng, volume vẫn có dữ liệu. |

Các bước chẩn đoán còn gồm `Get-Command`, kiểm tra JDK trong IDE, kiểm tra Docker context và WSL, cùng `initdb`, `pg_ctl`, `createdb`, `pg_isready` và `psql` cho một cụm PostgreSQL 16.14 tạm thời trước khi Engine chạy. Bài kiểm thử HTTP Maven dùng cổng ngẫu nhiên và tắt DataSource cho lớp test. Bài kiểm thử end-to-end dùng Server JAR và PostgreSQL container thật.

## Vấn đề đã xử lý

- Lần build đầu vướng cấu hình Shade kế thừa từ Spring Boot. Cấu hình đóng gói Agent đã được sửa và build lại thành công.
- Docker Desktop ban đầu chưa chạy. Sau khi khởi động Desktop, Engine và Compose hoạt động.
- PostgreSQL container từ chối tên múi giờ Windows `Asia/Saigon` do JDBC gửi. Server dùng UTC cho tiến trình JVM của ứng dụng và phiên JDBC. Lần chạy lại trên container thành công.
- Sandbox chặn một số thao tác ghi cache và tạo tiến trình. Các lệnh được chạy lại với quyền phù hợp trong phạm vi JARVIS.

## Chạy bằng PowerShell

Khởi động Docker Desktop nếu cần. Tại thư mục gốc, dùng JDK 21 cho phiên PowerShell hiện tại.

```powershell
Set-Location D:\jarvis
$env:JARVIS_JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\ms-21.0.9'
$env:JAVA_HOME = $env:JARVIS_JAVA_HOME
.\scripts\check-env.ps1
if (-not (Test-Path infra\.env)) { Copy-Item infra\.env.example infra\.env }
.\scripts\start-db.ps1
.\mvnw.cmd clean verify
```

Chạy `start-server.ps1`, `start-agent.ps1` và `start-web.ps1` từ thư mục gốc trong các cửa sổ riêng. Trên máy mới, chạy `npm.cmd ci` trong `jarvis-web` trước khi khởi động Web. Mở Dashboard tại [127.0.0.1:4200](http://127.0.0.1:4200). Dừng Server và Web bằng Ctrl+C. Dừng database bằng `.\scripts\start-db.ps1 -Stop`. Agent tự thoát sau khi ghi trạng thái.

## Phạm vi Session 01

AI, WebSocket, giao thức Agent–Server, tool thực thi lệnh và điều khiển Windows thuộc các session tiếp theo. Nền tảng Session 00 đã được xác minh trên PostgreSQL container, qua Health API và trên Dashboard.
