# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Repo này là gì

GoldCast là **đồ án về quy trình DevOps**. Ứng dụng giá vàng (backend Spring Boot + frontend Next.js + Postgres) là *đối tượng* mà pipeline CI/CD xây dựng, kiểm thử và triển khai. Pipeline, các cổng chất lượng, script release/rollback và monitoring quan trọng ngang với code ứng dụng. Toàn bộ hướng dẫn vận hành nằm trong một file duy nhất `docs/huong-dan.md`; khi đổi pipeline, script release, backup hay monitoring thì cập nhật file đó trong cùng thay đổi. Link runbook trong `monitoring/prometheus/alerts.yml` trỏ tới tiêu đề `Runbook` của file này, nên đừng đổi tên tiêu đề đó.

Stack: Java 21 / Spring Boot 3.3 / JPA + Flyway / PostgreSQL 16; Next.js 15 App Router, React 19, TypeScript, Tailwind, Recharts; Node 22; Python 3.13 (script vận hành, chỉ dùng thư viện chuẩn).

## Lệnh

```bash
make up                 # tạo .env từ .env.example nếu chưa có, rồi docker compose up -d --build
make down | logs | clean   # clean xoá luôn volume database
docker compose up -d db # chỉ chạy database để phát triển cục bộ
make backend-run        # cd backend && mvn spring-boot:run -Dspring-boot.run.profiles=dev
make frontend-dev       # cd frontend && npm install && npm run dev
make seed               # gọi ingest trong container backend (cần APP_ADMIN_TOKEN trong .env)
```

Toàn bộ cổng G1, đúng như required check `backend-test` trên GitHub chạy (từ thư mục gốc). Maven cần **JDK 21**: JDK mặc định mới hơn làm Mockito hỏng, nên trên macOS đặt `JAVA_HOME=$(/usr/libexec/java_home -v 21)`.

```bash
mvn -f backend/pom.xml test
python3 -m unittest discover -s scripts/tests -v
sh monitoring/check.sh                      # promtool/amtool qua Docker
sh ansible/check.sh                         # playbook chạy trên container có sshd thật; lần hai phải changed=0
(cd frontend && npm ci && npm run typecheck)
node --test scripts/tests/test_*.mjs
```

Jenkins chạy test Python khác GitHub: chỉ những gì lệnh `tar` trong `Jenkinsfile` liệt kê mới vào container (`scripts monitoring deploy Jenkinsfile docker-compose.prod.yml docker-compose.ci.yml`). Một test đọc file nằm ngoài danh sách sẽ xanh trên GitHub nhưng đỏ trên Jenkins, và `main` không được deploy (#67 từng bị như vậy). `test_jenkins.py` bắt lỗi này. Muốn chạy y như Jenkins:

```bash
COPYFILE_DISABLE=1 tar -cf - scripts monitoring deploy Jenkinsfile docker-compose.prod.yml docker-compose.ci.yml |
  docker run --rm -i python:3.13-alpine sh -ec 'mkdir /src; cd /src; tar -xf -; python3 -m unittest discover -s scripts/tests'
```

Chạy một test riêng lẻ:

```bash
cd backend && mvn -B test -Dtest=ForecasterTest            # hoặc -Dtest='ForecasterTest#tenPhuongThuc'
python3 -m unittest discover -s scripts/tests -p test_release.py -v
node --test scripts/tests/test_check_pages.mjs
```

URL cục bộ: frontend :3000, API :8080/api/v1, Swagger :8080/swagger-ui.html, health :8080/actuator/health.

Nếu Flyway từ chối DB dev (lịch sử migration lạ do từng chạy nhánh cũ), chạy `make clean && make up`. Muốn thử migration hoặc backend mà không đụng DB dev, dùng một container `postgres:16-alpine` tạm ở cổng khác.

## Kiến trúc

### Backend (`backend/src/main/java/vn/goldcast/`)
- `forecast/` và `analytics/` là phần toán thuần, **không được import Spring**, để test được bằng JUnit thuần. `Forecasters` đăng ký các mô hình (NAIVE, DRIFT, SMA, HOLT_DAMPED, AR_DIFF). `ARX_MACRO` (`ArxMacroForecaster`) cần thêm chuỗi vĩ mô đã căn theo ngày nên chỉ tạo được qua `ForecastService`. `AUTO` backtest tất cả rồi chọn MASE thấp nhất; hoà thì mô hình đơn giản hơn thắng. `Backtester` theo kiểu rolling-origin. `IntervalEstimator` dựng khoảng tin cậy từ RMSE **out-of-sample** theo từng bước, khi thiếu mẫu thì lùi về sai số một bước × √h.
- `ForecastService` là lớp bọc phía Spring và **không có `@Transactional`**:
  - Đọc dữ liệu trong một `TransactionTemplate` chỉ đọc, đóng nó lại, rồi mới backtest.
  - Ghi `forecast_run` trong transaction riêng (`REQUIRES_NEW`). Ghi hỏng thì chỉ log, câu trả lời vẫn là 200.
  - Kết quả backtest lưu trong `BacktestCache` (LRU, khoá là bản sao của cả chuỗi giá cùng driver vĩ mô và các tham số). Đổi một giá trị là ra khoá mới, nên không bao giờ phải xoá cache bằng tay.
  - `HoltDampedForecaster` dừng sớm khi SSE vượt mức tốt nhất. `HoltDampedSearchTest` đối chiếu kết quả với lưới tìm kiếm đầy đủ.
- `macro/` lấy từ FRED hai chuỗi `DFII10` (lợi suất thực 10 năm) và `DTWEXBGS` (chỉ số USD) vào bảng `macro_observation` (V4), cấu hình dưới `app.macro`. `ARX_MACRO` không được đưa ra khi giá trị vĩ mô mới nhất trễ hơn phiên vàng cuối quá `max-lag-days`.
- `ingest/` chứa các `PriceProvider`, được chọn theo `instrument.source` (V6). Ba nguồn đều hỏi **từng ngày một** và cho phép máy chủ gọi (Stooq, SJC chặn bot nên đã bỏ):
  - `currency-api` (jsDelivr, dự phòng Cloudflare Pages): XAU/USD = 1/`usd.xau`, có từ 2024-03-02; 404 nghĩa là ngày đó chưa phát hành, không phải lỗi.
  - `vietcombank`: USD/VND, close là giá bán.
  - `pnj`: SJC TP.HCM, SJC Hà Nội và nhẫn PNJ 999,9 (mã vẫn là `SJC_RING`), đơn vị nghìn đồng/lượng, giá ngày là lần cập nhật cuối trong ngày.
  - Chung qua `DailyFeedProvider` + `DailyBackfill`: ngày mới nhất trước, chỉ ngày làm việc, `refresh-days` ngày gần nhất luôn hỏi lại, tối đa `backfill-requests-per-run` request mỗi lượt (lịch sử đầy đủ cần khoảng 6–8 lượt theo giờ), dừng sau 3 lỗi liên tiếp. Parser đối chiếu ngày trong phản hồi với ngày đã hỏi và kiểm khoảng giá trị.
  - Muốn thêm nguồn: thêm một provider và một migration đổi `source`, không sửa `IngestService`.
  - `IngestService` đọc sẵn các ngày đã lưu (`findDatesSince`, bỏ qua dòng synthetic), gọi provider **ngoài** transaction, rồi ghi trong một transaction; khi chuỗi có giá thật thì xoá dữ liệu `synthetic` của chuỗi đó. Ingest thủ công và scheduler dùng chung một khoá; yêu cầu chạy chồng trả 409.
  - Khi bật seed (dev, G2), chuỗi rỗng được nạp dữ liệu xác định gắn `source = "synthetic"` và ingest lúc khởi động chạy đồng bộ. Production tắt seed nên ingest lúc khởi động chạy trên luồng nền `ingest-startup`: lượt đầu mất khoảng 70 giây, chạy đồng bộ thì readiness trễ đủ để deploy rollback oan.
  - Mọi loại instrument chỉ có dữ liệu ngày làm việc (`businessDaysOnly()`), nên cảnh báo dữ liệu cũ không báo sai vào sáng thứ Hai.
- `market/` lo quy đổi đơn vị (`GoldUnits`: troy oz 31,1034768 g, lượng 37,5 g), `TradingCalendar` chỉ bỏ thứ Bảy/Chủ nhật, và tổng hợp thị trường. Chênh lệch trong nước dùng giá thế giới và tỷ giá **có hiệu lực đúng ngày của giá trong nước**, không phải giá mới nhất.
- `market/live/` lấy XAU/USD từ Gold API mỗi 60 giây vào bảng riêng `live_gold_quote` (JdbcTemplate, có retention). Nó không bao giờ được sửa chuỗi ngày `price_point` mà dự báo dùng; G2 kiểm điều này.
- `monitoring/GoldcastMetrics` xuất các gauge mà luật cảnh báo dựa vào: độ mới dữ liệu, trạng thái provider, độ trễ vĩ mô (`goldcast_macro_*`). Đổi tên metric thì sửa luôn `monitoring/prometheus/alerts.yml`, `rule-tests.json` và `monitoring/check-metrics.mjs`.
- `api/` gồm controller, DTO record, `AdminTokenFilter` (`X-Admin-Token` cho `/api/v1/admin/**`; token rỗng thì khoá endpoint) và lỗi RFC 7807. Lịch sử quá ngắn trả 422 `insufficient-history` thay vì một dự báo yếu.
- Schema chỉ do Flyway quản lý (`resources/db/migration/V*__*.sql`), không dùng `ddl-auto`. Rollback **không** phục hồi DB, nên migration phải tương thích với phiên bản ứng dụng trước. Hiện có V1–V6; V5 chỉ xoá hai index trùng với ràng buộc UNIQUE, V6 chuyển nguồn sang `currency-api`/`vietcombank`/`pnj`. G2 kiểm cả hai. Tham số dự báo nằm trong `application.yml` dưới `app.forecast`.

### Frontend (`frontend/src/`)
- Mọi lời gọi API diễn ra phía máy chủ (`lib/api.ts`, qua `API_BASE_URL_INTERNAL`). Trình duyệt không bao giờ gọi thẳng backend, và cổng 8080 đóng trên production. Dữ liệu cho trình duyệt đi qua route handler của Next như `app/api/v1/market/world/live/route.ts` (proxy chỉ đọc) và `app/api/release/route.ts`.
- `lib/types.ts` phản chiếu các DTO Java.
- `lib/api.ts` đặt timeout cho mọi lời gọi (`API_TIMEOUT_MS`, mặc định 5000). Lỗi trả ra chỉ có thông báo công khai; URL nội bộ chỉ ghi vào log server. Trang nào cần nhiều lời gọi thì khởi chạy tất cả cùng lúc, lời gọi phụ có `.catch` trả giá trị mặc định, rồi mới `await`.
- Trang trả **mã HTTP thật**:
  - Mã chuỗi không tồn tại gọi `notFound()` (404). Lỗi backend thì ném ra để `error.tsx` trả 500. "Chưa đủ lịch sử" vẫn là 200.
  - **Đừng thêm lại `app/loading.tsx`**: có Suspense ở gốc thì Next gửi 200 trước khi trang kịp lỗi.
  - G2/G3 (`scripts/check-pages.mjs`) đòi một mã không tồn tại phải trả 404.
- Server component không gọi được hàm export từ module `"use client"`, nên logic dùng chung đặt trong `lib/` (ví dụ `lib/live.ts` quy đổi giá phút sang VND/lượng).
- Các export `revalidate` cấp trang không có tác dụng, vì trang chủ là `force-dynamic` và hai trang `[code]` đọc `searchParams`. Thời gian cache nằm ở tham số `revalidate` của từng lời gọi trong `lib/api.ts`.

### Cổng hợp đồng API
`backend/src/test/.../api/dto/ApiContractTest.java` đọc `frontend/src/lib/types.ts` bằng regex và so tên kiểu cùng **tên từng trường** với các DTO record trong `vn.goldcast.api.dto`. Đổi tên hoặc thêm trường DTO thì sửa `types.ts` trong cùng thay đổi. Khác biệt tên có chủ đích thêm vào map `NGOAI_LE`; enum cần khai trong `ENUM_QUA_BIEN`.

### Pipeline (G1 → build → G2 → Deploy → G3)
- **GitHub Actions** (`.github/workflows/ci.yml`) chỉ chạy G1, dưới tên required check `backend-test`.
- **Jenkins** (`Jenkinsfile`, Poll SCM) chạy G1 trong container Python/Node dùng một lần, rồi build hai image đúng một lần bằng `buildx --platform linux/amd64` và đẩy lên GHCR. Nó ghi `release.env` (`RELEASE_ID`, `BACKEND_IMAGE`/`FRONTEND_IMAGE` ghim **theo digest**).
  - Mọi lệnh SSH dùng `SSH_OPTS`, gồm `StrictHostKeyChecking=yes` và host key ghim trong `deploy/known_hosts`. Không bao giờ dùng `accept-new`.
  - Khoá Jenkins trên VPS chỉ chạy được cổng `deploy/goldcast-gate.py` (`restrict,command=`, cài bằng `deploy/cai-cong-ssh.sh` hoặc role Ansible `cong_ssh`). Jenkins gọi `$GATE receive|deploy|verify|rollback` và `backup snapshot|fetch|confirm`; cổng chỉ nhận file khớp byte với GitHub `main` tại commit trong `RELEASE_ID`. Thêm file mà VPS cần thì phải thêm vào `CODE_FILES` của cổng và `test_gate.py`.
  - Sau mỗi build, `scripts/ci-cleanup.sh` giữ 3 image goldcast mới nhất (xoá theo tên, không `-f`) và giới hạn BuildKit cache của mọi builder.
- **G2** (`scripts/g2.sh` + `docker-compose.ci.yml`, mọi provider bên ngoài tắt): một Compose project riêng cho mỗi build. Phép kiểm schema nằm trong hàm `assert_schema`.
  - Cài mới: chạy `scripts/smoke.mjs` (bất biến API, ví dụ công thức quy đổi khớp giữa các khối của phản hồi), kiểm trang SSR, đối chiếu `RELEASE_ID` qua `/api/release`, và kiểm bằng trình duyệt thật (`scripts/check-browser.mjs`, Playwright) những gì chỉ hiện khi JavaScript chạy.
  - Tương thích rollback: chạy bản production hiện tại trên schema mới (bỏ qua có `WARNING` khi site không trả lời).
  - Nâng cấp từ schema V1 có dữ liệu mẫu (`scripts/fixtures/upgrade-v1.sql`, `assert-upgrade.sql`) và từ bản backup production đã kiểm chứng mới nhất (bỏ qua trên máy chưa có backup).
- **Production** chỉ chạy khi `SOURCE_BRANCH == main` và không phải PR. Qua cổng SSH, `scripts/remote-release.sh deploy|verify|rollback` chạy trên VPS với `docker-compose.prod.yml` sau Caddy (`deploy/Caddyfile`). G3 kiểm readiness, image ID, trang HTTPS và release ID. Đạt thì ghi `.last-good-release`; lỗi thì quay về bản đó và kiểm lại.
  - Mỗi thao tác có ngân sách thời gian riêng trong `remote-release.sh`. `test_release_budgets.py` đỏ nếu các con số này lệch với `release.sh` hoặc `Jenkinsfile`.
  - Container production có `mem_limit`, vì JVM dùng `MaxRAMPercentage`. `test_compose_limits.py` kiểm tổng vừa VPS 2 GB và G2 dùng cùng giới hạn.
  - Caddy mount Caddyfile từ `/opt/goldcast/caddy/<sha256>/` (biến `GOLDCAST_CADDYFILE` do `release.sh` đặt). Như vậy Compose chỉ tạo lại Caddy khi nội dung đổi, không phải ở mỗi lần deploy.
  - `retention.py release` dọn thư mục release cũ và image VPS không còn release nào tham chiếu. Logic release, rollback và backup nằm trong `scripts/`, được `scripts/tests` kiểm với Docker giả lập, không chạm VPS.
- `monitoring/` là stack riêng Prometheus/Alertmanager/Grafana gửi cảnh báo Telegram (luật ngưỡng trong `alerts.yml`, SLO với cảnh báo burn rate đa cửa sổ trong `slo.yml`, cửa sổ 7 ngày theo retention; có `rule-tests.json`), được kiểm bằng `monitoring/check.sh`. Script này chạy promtool/amtool, rồi dựng một Alertmanager thật để kiểm các luật inhibit (backend không sẵn sàng thì nén các cảnh báo hệ quả). Xem mục 7 của `docs/huong-dan.md`.
- `ansible/` (`site.yml`) dựng phần bên trong VPS: gói, Docker, user triển khai, swap, tường lửa, siết SSH và cổng SSH. Thuê máy, DNS và host key vẫn làm tay (checklist mục 9.8 của `docs/huong-dan.md`).
- IP VPS chỉ khai ở `deploy/vps.env`. Đổi máy thì chạy `python3 deploy/doi-vps.py <ip>` để sửa mọi bản sao (Jenkinsfile, script backup/monitoring, inventory Ansible, tài liệu), trừ `known_hosts` phải ghim tay. `test_vps_address.py` đỏ nếu còn chỗ lệch.
- `scripts/external-probe.mjs` chạy từ GitHub Actions mỗi 10 phút. Nó đo site còn sống chứ không kiểm một release, nên bỏ qua các kiểm tra riêng của bản mới (như 404). Production đang chạy bản nào thì xem ở `https://goldcast.click/api/release`.

## Quy ước
- Comment trong code và tên test thường là tiếng Việt không dấu (`NGOAI_LE`, `GOI_DTO`). Chuỗi hiển thị cho người dùng là tiếng Việt có dấu.
- Cổng kiểm tra được chứng minh bằng cách cố tình làm hỏng. Khi thêm một kiểm tra, xác nhận nó đỏ với đầu vào sai.
- Biến môi trường quan trọng có trong `.env.example` và bảng "Cấu hình" của README. Compose dev mặc định seed dữ liệu mô phỏng; production thì không.
- Người dùng tự merge PR. Mỗi PR nên nhắm thẳng `main`; PR xếp chồng mà merge nhanh liên tiếp có thể vào nhầm base (#68 từng vào nhánh của #67).
