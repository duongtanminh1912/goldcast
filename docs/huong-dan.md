# Hướng dẫn GoldCast

Một tài liệu duy nhất cho mọi việc: chạy ứng dụng trên máy, dựng CI/CD, đưa
lên VPS, vận hành, giám sát và khôi phục khi mất máy chủ.

Mỗi bước kết thúc bằng một **Kiểm**. Đừng đi tiếp khi phép kiểm chưa đạt.
Phần lớn lỗi khó tìm nhất trong hệ thống này có cùng một dạng: lệnh chạy xong,
không báo lỗi, nhưng không làm gì cả. Vì vậy phép kiểm luôn nhìn vào *kết quả*,
không nhìn vào mã thoát của lệnh.

**Mục lục**

1. [Chạy trên máy cá nhân](#1-chạy-trên-máy-cá-nhân)
2. [Dựng Jenkins và pipeline kiểm thử](#2-dựng-jenkins-và-pipeline-kiểm-thử)
3. [Dựng VPS và triển khai lần đầu](#3-dựng-vps-và-triển-khai-lần-đầu)
4. [Cho Jenkins tự deploy](#4-cho-jenkins-tự-deploy)
5. [Pipeline G1 → build → G2 → Deploy → G3](#5-pipeline-g1--build--g2--deploy--g3)
6. [Vận hành production](#6-vận-hành-production)
7. [Monitoring và cảnh báo Telegram](#7-monitoring-và-cảnh-báo-telegram)
8. [Giá vàng thế giới theo phút](#8-giá-vàng-thế-giới-theo-phút)
9. [Khôi phục khi mất VPS](#9-khôi-phục-khi-mất-vps)
10. [Sự cố thường gặp](#10-sự-cố-thường-gặp)
11. [Giới hạn đã biết](#11-giới-hạn-đã-biết)

## Giá trị dùng trong tài liệu

Các phần 3, 4 và 9 dùng năm biến shell. **Gán lại ở đầu mỗi phiên terminal
mới**, kể cả sau khi `ssh` sang máy chủ, vì biến shell không đi theo kết nối:

```bash
IP=201.18.215.85
TEN_MIEN=goldcast.click
TEN_GITHUB=duongtanminh1912
REPO=duongtanminh1912/goldcast
REGISTRY=ghcr.io/duongtanminh1912
```

Thay bằng giá trị của bạn. Khi đổi, sửa cả các chỗ cố định trong repo:

| Đổi gì | Sửa ở đâu |
|---|---|
| IP máy chủ | Chạy `python3 deploy/doi-vps.py <ip-mới>`: đổi `deploy/vps.env` (nguồn duy nhất) cùng mọi bản sao (`VPS` trong `Jenkinsfile`, mặc định `--host`/`--ssh-host` của `scripts/backup.py`, `monitoring/configure.py`, `monitoring/create-forward-key.py`, `ansible_host` trong `ansible/inventory.example.yml`, biến `IP` trong tài liệu này). Sau đó ghim host key mới vào `deploy/known_hosts` (mục 9.3). `scripts/tests/test_vps_address.py` đỏ nếu còn chỗ nào lệch |
| Registry / tài khoản GitHub | `REG` trong `Jenkinsfile`; hai repository cho phép trong `validate_manifest` của `scripts/release.sh` |
| Tên miền | `deploy/Caddyfile`; `public_base` trong `scripts/release.sh`; URL trong `scripts/backup-remote.sh`, `monitoring/prometheus/prometheus.yml`, `monitoring/vps/collect.py` |

---

## 1. Chạy trên máy cá nhân

### 1.1 Chuẩn bị

Cần Docker Desktop (hoặc Docker Engine) và Git. Không cần cài Java, Node hay
PostgreSQL vì mọi thứ chạy trong container.

```bash
git clone https://github.com/duongtanminh1912/goldcast.git
cd goldcast
cp .env.example .env
```

**Kiểm:** `docker version` phải có cả **Client và Server**. Chỉ có Client thì
Docker daemon chưa chạy.

### 1.2 Chạy toàn bộ ứng dụng

```bash
make up            # hoặc: docker compose up -d --build
docker compose ps
```

Lần đầu mất vài phút vì phải build cả backend lẫn frontend.

**Kiểm:** có ba service db, backend, frontend; backend và db ở trạng thái
`healthy`. Mở `http://localhost:3000` thấy giao diện có dữ liệu.

Cấu hình dev bật seed: chuỗi nào vẫn rỗng sau ingest sẽ được nạp dữ liệu mô
phỏng gắn nhãn `synthetic`. Tắt seed không xoá dữ liệu mô phỏng đã có.

### 1.3 Chạy test, và xem cổng G1 chặn

Có JDK 21 + Maven thì chạy `mvn -f backend/pom.xml test`. Không có thì chạy
trong container, từ thư mục gốc repo:

```bash
backend_test() {
  COPYFILE_DISABLE=1 tar --exclude=backend/target --exclude=frontend/node_modules --exclude=frontend/.next -cf - backend frontend |
    docker run --rm -i maven:3.9-eclipse-temurin-21 sh -ec '
      mkdir /src; cd /src; tar -xf -
      mvn -B -f backend/pom.xml "$@"
    ' sh "$@"
}
backend_test test
```

**Kiểm:** `BUILD SUCCESS`, không có failure.

Toàn bộ G1 (giống check `backend-test` trên GitHub Actions) còn gồm:

```bash
python3 -m unittest discover -s scripts/tests -v
sh monitoring/check.sh
sh ansible/check.sh          # playbook dựng máy, áp dụng hai lần lên container (mục 3.10)
(cd frontend && npm ci && npm run typecheck)
node --test scripts/tests/test_*.mjs
```

Trong test Java có `ApiContractTest`, cổng đối chiếu DTO Java với kiểu
TypeScript ở frontend. Thử phá nó để thấy nó thật sự chặn:

```bash
sed -i '' 's/  series:/  seriesX:/' frontend/src/lib/types.ts   # Linux: sed -i
backend_test test -Dtest=ApiContractTest
```

**Kiểm:** test đỏ, thông báo chỉ đúng tên trường bị lệch. Hoàn nguyên:

```bash
git restore frontend/src/lib/types.ts
```

Một cổng chưa từng được chứng minh là biết chặn thì chưa phải là cổng.

---

## 2. Dựng Jenkins và pipeline kiểm thử

### 2.1 Dựng Jenkins

```bash
# Lấy GID của socket bên trong Docker, dùng được cả Docker Desktop và Linux.
export DOCKER_GID=$(docker run --rm -v /var/run/docker.sock:/var/run/docker.sock docker:27-cli stat -c %g /var/run/docker.sock)
docker compose -f jenkins/compose.yml up -d --build
docker exec jenkins cat /var/jenkins_home/secrets/initialAdminPassword
```

Mở `http://localhost:8081`, nhập mật khẩu khởi tạo, chọn "Install suggested
plugins" và tạo tài khoản quản trị.

`jenkins/compose.yml` lưu Jenkins home trong volume và chỉ mở UI tại
`127.0.0.1:8081`. Nếu đã có Jenkins, dùng tiếp instance đó; đừng chạy thêm
container trùng tên/port hay thay volume đang chứa credentials. Ở terminal mới,
gán lại `DOCKER_GID` trước khi dùng file Compose này.

**Kiểm:** đăng nhập được vào trang chủ Jenkins.

### 2.2 Job `goldcast-ci` trên nhánh kiểm thử

Chuẩn bị:

- Nếu fork repo, sửa `REG` trong `Jenkinsfile` thành namespace GHCR của bạn và
  commit trước khi build.
- Manage Jenkins → Credentials → System → Global, thêm **Username with
  password**, ID `ghcr`: tên GitHub và token có quyền `write:packages`.
- Tạo một nhánh khác `main` trên remote (ví dụ `ci/pre-deploy-gate`) để chạy
  thử mà không deploy.

New Item → `goldcast-ci` → **Pipeline**. Chọn **Pipeline script from SCM**,
SCM **Git**, URL repo của bạn, **Branches to build** là nhánh kiểm thử, Script
Path `Jenkinsfile`. Trong Build Triggers, tick **Poll SCM** và điền
`H/5 * * * *`. Bấm **Build Now**.

**Kiểm:** G1, Registry login, Build images once và G2 đều đạt; **Production
`SKIPPED`**. Có artifact `release.env` chứa `RELEASE_ID` và hai digest.

---

## 3. Dựng VPS và triển khai lần đầu

### 3.1 Thuê máy chủ

Yêu cầu bắt buộc:

- **Ảo hoá KVM**, không phải OpenVZ (Docker cần KVM)
- **IPv4 public riêng**, không phải NAT dùng chung
- **Ubuntu 24.04 LTS**, chọn đúng image `ubuntu-24.04-x86_64`. Không lấy bản
  `desktop` (tốn RAM) hay bản cài sẵn phần mềm (`-n8n`, `-ezyplatform`...) vì
  chúng thường đã chiếm cổng 80/443.

Cấu hình đã chạy được: 1 vCPU, 2 GB RAM, 20 GB đĩa. Đặt mật khẩu root và lưu ra
ngoài trình duyệt ngay; mất nó là mất đường vào khi chưa có khoá SSH.

### 3.2 Trỏ tên miền

Làm ngay khi có IP, vì DNS cần thời gian lan truyền. Sửa (không thêm) hai bản
ghi A:

| Loại | Tên | Giá trị | TTL |
|---|---|---|---|
| A | `@` | IP máy chủ | 300 |
| A | `www` | IP máy chủ | 300 |

Sót bản ghi A cũ thì tên miền lúc vào được lúc không, và Caddy có thể xin
chứng chỉ thất bại.

### 3.3 Đẩy khoá SSH

Nếu IP từng dùng trước đây, xoá dấu vân tay cũ; tạo khoá chỉ khi chưa có:

```bash
ssh-keygen -R $IP
ls -l ~/.ssh/id_ed25519 || ssh-keygen -t ed25519 -C "goldcast" -f ~/.ssh/id_ed25519
ssh-copy-id -i ~/.ssh/id_ed25519.pub root@$IP
```

`-i` là bắt buộc. Thiếu nó, `ssh-copy-id` đẩy **mọi** khoá công khai trong
`~/.ssh` lên root, gồm cả khoá dành riêng cho Jenkins.

**Kiểm:**

```bash
ssh -o PasswordAuthentication=no root@$IP 'hostname; grep PRETTY_NAME /etc/os-release'
```

Vào được mà không hỏi mật khẩu, và thấy `Ubuntu 24.04`. Chưa đạt thì đừng đi
tiếp: bước 3.6 sẽ tắt đăng nhập bằng mật khẩu.

### 3.4 Chạy kịch bản dựng máy

```bash
ssh root@$IP "apt-get update -qq && apt-get install -y -qq git && \
  git clone https://github.com/$REPO.git /root/goldcast && ls /root/goldcast/deploy"
ssh root@$IP 'bash /root/goldcast/deploy/dung-may-chu.sh 2>&1 | tee /root/dung-may-chu.log'
```

Muốn trạng thái khai báo và xem trước được bằng `--check --diff`, dùng playbook
Ansible ở mục 3.10 thay cho bước này, 3.5 và 3.6; script vẫn là đường dự phòng.

Đọc `deploy/dung-may-chu.sh` trước khi chạy. Script làm sáu việc: đặt múi giờ,
tạo swap 2 GB, cài Docker, tạo user `deploy`, mở ufw cho 22/80/443, rồi in lại
kết quả. Nó idempotent: rớt mạng giữa chừng thì chạy lại y nguyên.

Muốn chạy ngay trên máy chủ thì dùng `tmux`. Đừng cuộn chuột trong tmux khi
script đang chạy: tmux nhảy vào chế độ xem lịch sử, màn hình đứng yên và rất
dễ tưởng máy treo. Bấm `q` để thoát.

**Kiểm:** sáu dòng cuối cho thấy Docker và Compose có phiên bản, swap `2.0Gi`,
user `deploy` thuộc nhóm `docker`, ufw active và chỉ mở 22/80/443.

### 3.5 Cấp sudo cho `deploy`

```bash
ssh root@$IP "usermod -aG sudo deploy && \
  echo 'deploy ALL=(ALL) NOPASSWD:ALL' > /etc/sudoers.d/deploy && \
  chmod 440 /etc/sudoers.d/deploy && visudo -c"
ssh deploy@$IP 'sudo -n id && echo SUDO_OK'
```

**Kiểm:** ra `uid=0(root)` kèm `SUDO_OK`. **Chưa ra thì tuyệt đối không đi
tiếp**: bước sau tắt đăng nhập root, và nếu `deploy` chưa vào được thì không còn
đường nào vào máy.

### 3.6 Siết SSH — bước nguy hiểm nhất

Cần **hai cửa sổ**. Cửa sổ A giữ một phiên root đang mở làm đường lui:

```bash
ssh root@$IP
TOI_DA_KIEM_KHOA=yes bash /root/goldcast/deploy/siet-ssh.sh
```

Script tắt đăng nhập root và mật khẩu, rồi hỏi lại tiến trình `sshd` đang chạy.
Phải thấy **bốn dòng `ok`**.

Cửa sổ B, trên máy cá nhân:

```bash
ssh deploy@$IP 'echo VAO_DUOC'
```

Ra `VAO_DUOC` thì mới đóng cửa sổ A. Không ra thì hoàn tác trong cửa sổ A:

```bash
rm /etc/ssh/sshd_config.d/01-goldcast.conf && systemctl reload ssh
```

Mất cả hai cửa sổ vẫn còn đường: bảng điều khiển nhà cung cấp luôn có console
VNC vào thẳng máy.

### 3.7 Chỗ cho ứng dụng và `.env` production

Từ đây root không SSH vào được nữa; mọi thứ đi qua `deploy` và `sudo`. Clone
bằng `deploy` để không sinh file thuộc root trong thư mục `deploy` phải ghi:

```bash
ssh deploy@$IP "sudo mkdir -p /opt/goldcast && sudo chown deploy:deploy /opt/goldcast && \
  git clone https://github.com/$REPO.git /opt/goldcast"
```

Sinh bí mật thẳng trên máy chủ, không qua màn hình hay lịch sử shell:

```bash
ssh deploy@$IP "umask 077; cd /opt/goldcast && \
  printf 'POSTGRES_DB=goldcast\nPOSTGRES_USER=goldcast\nPOSTGRES_PASSWORD=%s\nAPP_ADMIN_TOKEN=%s\nAPP_CORS_ALLOWED_ORIGINS=https://$TEN_MIEN\nAPP_INGEST_ENABLED=true\nAPP_INGEST_SEED_ON_EMPTY=false\n' \
  \"\$(openssl rand -hex 24)\" \"\$(openssl rand -hex 32)\" > .env && \
  chmod 600 .env && ls -l .env && grep -c . .env"
```

**Kiểm:** ra `-rw-------` và số `7`. Đừng `cat` file đó.

Muốn dựng bản demo có dữ liệu ngay khi nguồn ngoài không truy cập được, đổi
`APP_INGEST_SEED_ON_EMPTY=true` trước khi chạy stack; giao diện sẽ gắn nhãn mô
phỏng. Không ghi đè `.env` khi đang dùng một DB volume đã có dữ liệu.

### 3.8 Chuyển release đã qua G2 lên VPS

Không build lại bằng tay cho production. Chọn một build Jenkins có G1/G2 thành
công, tải artifact `release.env` về thư mục gốc repo local (Git bỏ qua file
này) và ghi lại **commit đầy đủ của đúng build đó**:

```bash
RELEASE_COMMIT='SHA_CUA_BUILD_DA_QUA_G2'
RELEASE_DIR="/opt/goldcast/releases/initial-$RELEASE_COMMIT"
grep -Ec '^(BACKEND|FRONTEND)_IMAGE=[^[:space:]]+@sha256:[a-f0-9]{64}$' release.env
grep '^RELEASE_ID=' release.env
ssh deploy@$IP "mkdir -p '$RELEASE_DIR'"
git archive "$RELEASE_COMMIT" docker-compose.prod.yml deploy/Caddyfile scripts/release.sh scripts/check-pages.mjs |
  ssh deploy@$IP "tar -xf - -C '$RELEASE_DIR'"
scp release.env "deploy@$IP:$RELEASE_DIR/release.env"
```

**Kiểm:** phép đếm ra `2` (hai image dùng `@sha256:`, không phải tag) và có
`RELEASE_ID`. VPS phải kéo được package GHCR: đặt package Public, hoặc đăng
nhập registry trên VPS bằng token chỉ đọc. Không thay digest bằng `latest` khi
kéo lỗi.

### 3.9 Chạy đúng digest và ghi baseline

Chờ DNS trước để tránh lỗi cấp chứng chỉ:

```bash
dig +short $TEN_MIEN
dig +short www.$TEN_MIEN
```

Cả hai phải ra đúng IP máy chủ. Rồi chạy stack, vẫn giữ `RELEASE_DIR`:

```bash
ssh deploy@$IP "docker compose --env-file /opt/goldcast/.env --env-file '$RELEASE_DIR/release.env' -p goldcast -f '$RELEASE_DIR/docker-compose.prod.yml' up -d --wait --wait-timeout 300"
ssh deploy@$IP "docker compose --env-file /opt/goldcast/.env --env-file '$RELEASE_DIR/release.env' -p goldcast -f '$RELEASE_DIR/docker-compose.prod.yml' ps"
```

Project phải là `goldcast` để tạo đúng volume `goldcast_goldcast-pgdata`.

**Kiểm:** bốn container db, backend, frontend, caddy; db và backend healthy. Chỉ
`caddy` có `0.0.0.0:80` và `0.0.0.0:443`. Từ máy cá nhân:

```bash
curl -I https://$TEN_MIEN     # HTTP/2 200
curl -I http://$TEN_MIEN      # 308 sang https
for p in 22 80 443 3000 5432 8080; do
  nc -z -w 2 $IP "$p" >/dev/null 2>&1 && echo "$p MO" || echo "$p dong"
done
```

Chỉ 22, 80, 443 mở. Cổng Docker publish có thể đi vòng qua luật ufw, nên phải
quét từ bên ngoài, không tin `ufw status`.

Ghi baseline bằng chính script và manifest của release:

```bash
ssh deploy@$IP "sh '$RELEASE_DIR/scripts/release.sh' bootstrap '$RELEASE_DIR'"
ssh deploy@$IP 'cat /opt/goldcast/.last-good-release'
```

Bootstrap xác minh readiness, image ID, `RELEASE_ID` công khai qua
`/api/release` và các trang HTTPS rồi mới ghi con trỏ. Lỗi thì sửa nguyên nhân
và chạy lại; không tự tạo `.last-good-release`.

### 3.10 Dựng máy bằng Ansible thay cho script

`ansible/` mô tả đúng trạng thái máy chủ mà hai script ở `deploy/` tạo ra, cộng
sudo cho `deploy` (mục 3.5) và thư mục rỗng `/opt/goldcast` (mục 3.7), dưới dạng
khai báo. Mỗi task đọc trạng thái trước và chỉ đổi khi máy khác mô tả, nên chạy
lại báo `changed=0`, còn `--check --diff` cho xem trước mọi thay đổi mà không ghi
gì. Playbook chỉ dùng module `ansible.builtin`, không cần collection nào.

Hai script **vẫn giữ nguyên làm đường dự phòng**, ví dụ khi máy cá nhân không
cài được Ansible: chạy script hay playbook đều đưa máy về cùng một trạng thái.

| Script | Playbook | Role |
|---|---|---|
| `deploy/dung-may-chu.sh` (+ 3.5, thư mục ở 3.7) | `ansible/dung-may-chu.yml` | `co_ban`, `swap`, `docker`, `nguoi_trien_khai`, `tuong_lua`, `kiem_lai` |
| `deploy/siet-ssh.sh` | `ansible/siet-ssh.yml` | `siet_ssh` |
| `deploy/cai-cong-ssh.sh` (mục 4.3) | `ansible/cong-ssh.yml` | `cong_ssh` |
| Cả ba, để chạy lại về sau | `ansible/site.yml` | |

Tham số (user, kích thước swap, múi giờ...) nằm ở `ansible/group_vars/all.yml`,
tương ứng các biến môi trường của script.

Cài ansible-core trên máy cá nhân, đúng phiên bản `ansible/check.sh` kiểm:

```bash
python3 -m venv ~/.venvs/ansible
~/.venvs/ansible/bin/pip install 'ansible-core==2.20.11'
export PATH="$HOME/.venvs/ansible/bin:$PATH"
cd ansible && cp inventory.example.yml inventory.yml   # sửa ansible_host nếu đổi IP
```

`inventory.yml` không được commit, và trong đó không có bí mật: xác thực chỉ
bằng khoá SSH. Host key lấy từ `deploy/known_hosts` (mục 4.2), nên máy lạ trả lời
ở cùng IP làm kết nối đỏ. Với máy mới, cập nhật file đó trước.

**Máy mới**, thay cho 3.4 và 3.5 (sau 3.3, khi root còn vào được bằng khoá).
Luôn xem trước rồi mới áp dụng:

```bash
ansible-playbook dung-may-chu.yml -u root --check --diff
ansible-playbook dung-may-chu.yml -u root
ssh deploy@$IP 'sudo -n id && echo SUDO_OK'
```

**Kiểm:** dòng `PLAY RECAP` có `failed=0`. Role `kiem_lai` tự kiểm và đỏ nếu sai:
Docker và Compose chạy được, `deploy` thuộc nhóm `docker`, múi giờ, swap đúng kích
thước, NTP bật, ufw active và mở 22/80/443. Chạy lại lệnh thứ hai phải ra
`changed=0`. Lệnh cuối ra `uid=0(root)` kèm `SUDO_OK`.

**Siết SSH**, thay cho 3.6. Vẫn cần hai cửa sổ: cửa sổ A giữ `ssh root@$IP` làm
đường lui. Cửa sổ B chạy bằng `deploy` + sudo như trong inventory, nên chính việc
playbook kết nối được đã chứng minh khoá của `deploy` dùng được:

```bash
ansible-playbook siet-ssh.yml -e goldcast_toi_da_kiem_khoa=yes --check --diff
ansible-playbook siet-ssh.yml -e goldcast_toi_da_kiem_khoa=yes
ssh deploy@$IP 'echo VAO_DUOC'
```

Ra `VAO_DUOC` thì mới đóng cửa sổ A; không ra thì hoàn tác như ở 3.6. Các lớp an
toàn của script được giữ nguyên:

- Thiếu `-e goldcast_toi_da_kiem_khoa=yes` thì dừng với `DUNG LAI`; user triển
  khai không tồn tại hoặc `authorized_keys` không có khoá nào thì dừng với
  `KHONG CO KHOA`. Cả hai chạy trước mọi thay đổi.
- `Include` được đưa lên dòng 1 của `sshd_config` (bản gốc giữ ở
  `sshd_config.truoc-goldcast`), và drop-in vẫn là `01-goldcast.conf` để đọc
  trước `50-cloud-init.conf`.
- Cả hai file được ghi qua `validate: sshd -t -f %s`: cấu hình sai thì file không
  bị thay. Handler chạy `sshd -t` trên toàn bộ cấu hình rồi mới
  `systemctl reload ssh` (reload, không restart). Sau đó playbook hỏi `sshd -T` và
  đỏ nếu một trong bốn giá trị sai.

**Chạy lại về sau**, ví dụ sau khi sửa playbook hoặc nghi máy bị sửa tay:

```bash
ansible-playbook site.yml -e goldcast_toi_da_kiem_khoa=yes --check --diff
ansible-playbook site.yml -e goldcast_toi_da_kiem_khoa=yes
```

**Kiểm:** máy đúng mô tả thì cả hai ra `changed=0`; khác 0 thì `--diff` chỉ đúng
chỗ lệch. Ba chỗ playbook cố ý khác script để chạy lại an toàn: khoá của root chỉ
được sao sang `deploy` khi `authorized_keys` của `deploy` còn rỗng (script ghi đè,
sẽ xoá khoá Jenkins của mục 4.1); `mkswap` chỉ chạy khi file chưa có chữ ký swap;
kho và gói Docker luôn được đảm bảo, thay vì bỏ qua khi đã có lệnh `docker`.

**Cổng G1.** `sh ansible/check.sh` chỉ cần Docker và không bao giờ kết nối máy chủ
thật. Nó chạy `ansible-lint` (profile `production`) và `--syntax-check`, rồi dựng
một container `ubuntu:24.04` dùng một lần (ghim digest trong `ansible/images.env`,
có `openssh-server` và `50-cloud-init.conf` bật mật khẩu như VPS) và kiểm theo thứ tự:

1. `siet-ssh.yml` dừng khi thiếu biến, và khi `deploy` chưa có khoá.
2. `--check --diff` trên máy mới chạy được và không ghi gì lên máy.
3. Áp dụng `site.yml` bằng root, như lần đầu trên VPS.
4. Gửi SIGHUP cho `sshd`: root bị từ chối, `deploy` vào được bằng khoá và `sudo -n` được.
5. `cong-ssh.yml` dừng khi giới hạn sẽ khoá mất đường vào quản trị (khoá duy nhất) và khi
   khoá Jenkins chưa có trong `authorized_keys`. Thêm một khoá Jenkins giả, giới hạn nó:
   SSH bằng khoá đó chạy `id` phải bị `goldcast-gate: refused`, khoá quản trị vẫn vào shell
   và `sudo -n` được.
6. Chạy lại bằng `deploy` + sudo, rồi `--check`: cả hai phải `changed=0`.

Container không có systemd và không có quyền kernel, nên biến
`goldcast_trong_container` bỏ qua đúng những bước sau, và chúng chỉ được kiểm trên
VPS thật (role `kiem_lai`): `timedatectl set-ntp`, bật dịch vụ `unattended-upgrades`
và `docker`, `swapon`, `sysctl -w`, `ufw --force enable` và `systemctl reload ssh`.
Mọi bước khác vẫn chạy thật trong container: cài gói và Docker từ kho chính thức,
múi giờ, cấp phát và `mkswap` swapfile (64M cho nhanh), `fstab`, `sysctl.conf`,
user, khoá, sudoers qua `visudo`, rule ufw, `Include` và drop-in sshd qua `sshd -t`.

Thử phá để thấy cổng chặn: xoá dòng `when: swap_chu_ky.stdout != 'swap'` trong
`ansible/roles/swap/tasks/main.yml` (mkswap chạy mỗi lần, đổi UUID swap):

```bash
sh ansible/check.sh
```

**Kiểm:** lần chạy bằng `deploy` liệt kê `doi: swap : Dinh dang /swapfile` và
dừng với `playbook khong idempotent`. Hoàn nguyên bằng `git restore ansible/`.

---

## 4. Cho Jenkins tự deploy

### 4.1 Khoá SSH riêng cho Jenkins

Không dùng khoá cá nhân. Jenkins chạy tự động nên khoá không có passphrase:

```bash
ssh-keygen -t ed25519 -f ~/.ssh/jenkins_deploy -N "" -C "jenkins"
ssh-copy-id -i ~/.ssh/jenkins_deploy.pub deploy@$IP
ssh -i ~/.ssh/jenkins_deploy -o IdentitiesOnly=yes deploy@$IP 'docker ps && echo OK'
```

**Kiểm:** ra `OK`. `IdentitiesOnly=yes` là mấu chốt; thiếu nó, SSH thử mọi
khoá trong `~/.ssh` và có thể vào bằng khoá cá nhân, nên phép kiểm báo đạt mà
không chứng minh gì.

Phép kiểm `docker ps` này chỉ chạy được **trước** khi giới hạn khoá ở mục 4.3.
Sau đó khoá Jenkins không còn mở được shell.

### 4.2 Credentials và nhánh

Manage Jenkins → Credentials → System → Global:

| Kind | ID | Nội dung |
|---|---|---|
| SSH Username with private key | `vps-deploy` | username `deploy`, khoá `~/.ssh/jenkins_deploy` |
| Username with password | `ghcr` | tên GitHub, token `write:packages` |

Lấy khoá vào clipboard mà không in ra màn hình: `pbcopy < ~/.ssh/jenkins_deploy`
(macOS) hoặc `xclip -sel clip < ~/.ssh/jenkins_deploy` (Linux).

Khi đã có baseline và credential VPS, đổi **Branches to build** của
`goldcast-ci` sang `*/main`.

Host key của VPS được ghim trong repo, ở `deploy/known_hosts`. Mọi lệnh SSH
trong `Jenkinsfile` dùng `SSH_OPTS` với `StrictHostKeyChecking=yes` và
`UserKnownHostsFile=deploy/known_hosts`. Jenkins không đọc và không ghi
`~/.ssh/known_hosts` của mình, nên mất file đó không làm Deploy tin một máy lạ
trả lời ở cùng IP. `scripts/tests/test_jenkins.py` đỏ nếu có lệnh SSH bỏ qua
`SSH_OPTS` hoặc dùng lại `accept-new`/`no`.

Khi cài lại VPS hoặc đổi IP, Deploy đỏ với `Host key verification failed`. Đó là
hành vi đúng. Lấy fingerprint từ console của nhà cung cấp (không lấy qua mạng),
so với key quét được, rồi cập nhật file bằng PR:

```bash
ssh-keyscan -t rsa "$IP" > /tmp/vps.key && ssh-keygen -lf /tmp/vps.key   # so với console
# Giữ các dòng chú thích ở đầu deploy/known_hosts, thay dòng key bằng /tmp/vps.key.
ssh-keygen -lf deploy/known_hosts
```

**Kiểm:** đưa một thay đổi vào `main` qua PR, **không bấm gì trong Jenkins**.
Trong 5 phút phải có build mới ghi "Started by an SCM change". G1, Build, G2,
Deploy và G3 đều đạt; Production không `SKIPPED`. Rồi:

```bash
ssh deploy@$IP 'cat /opt/goldcast/.last-good-release'
```

Đường dẫn chứa commit và số build vừa chạy; `release.env` trong đó khớp
artifact Jenkins.

---

### 4.3 Giới hạn khoá Jenkins bằng cổng SSH

Khoá `vps-deploy` không có passphrase và nằm trên máy Jenkins. User `deploy`
thuộc nhóm `docker`, tức là có quyền tương đương root. Nếu khoá được mở shell, ai
chiếm được máy Jenkins sẽ chiếm luôn production. Vì vậy VPS giới hạn khoá này
bằng `restrict,command="/usr/local/bin/goldcast-gate"` trong `authorized_keys`.
Cổng (`deploy/goldcast-gate.py`) chỉ nhận các lệnh có tên:

| Lệnh | Việc làm |
|---|---|
| `receive <RELEASE_ID>` | Nhận tar qua stdin. Chỉ chấp nhận đúng các file của một release. Mọi file trừ `release.env` phải **giống từng byte** file cùng tên tại commit trong `RELEASE_ID`, và commit đó phải nằm trên `main` của GitHub (hỏi API `compare`). Không hỏi được GitHub thì từ chối |
| `deploy` / `verify` / `rollback <RELEASE_ID>` | Chạy `remote-release.sh` của release đã nhận, sau khi kiểm script không bị sửa từ lúc nhận. Rollback một release chưa từng nhận thì bỏ qua |
| `backup snapshot` / `fetch <thư mục>` / `confirm <thư mục>` | Chạy script backup của last-good release, hoặc trả về đúng một thư mục `offsite-*` |

Không có shell, `sh -s`, port forward hay lệnh nào khác. Máy Jenkins bị chiếm thì
cũng chỉ deploy được cấu hình đã có trên `main`. **Rủi ro còn lại:** `release.env`
là dữ liệu, không có trên GitHub. `release.sh` giới hạn image trong hai repo GHCR
của dự án, nhưng token GHCR cũng nằm trên máy Jenkins, nên kẻ chiếm máy vẫn có thể
đẩy một image xấu vào hai repo đó. Việc quản trị (`status`, `recover`, `bootstrap`,
retention, `create-forward-key.py`) dùng **khoá quản trị riêng** của bạn.

Cài theo thứ tự này để deploy không bị gián đoạn:

```bash
# 0. Có khoá quản trị riêng và đã vào được bằng nó (không phải khoá Jenkins)
ssh-keygen -t ed25519 -f ~/.ssh/goldcast_admin -C "admin"
ssh-copy-id -i ~/.ssh/goldcast_admin.pub deploy@$IP
ssh -i ~/.ssh/goldcast_admin -o IdentitiesOnly=yes deploy@$IP 'sudo -n true && echo ADMIN_OK'

# 1. Cài cổng (khoá Jenkins chưa bị giới hạn; Jenkinsfile mới đã gọi được cổng)
scp -i ~/.ssh/goldcast_admin deploy/goldcast-gate.py deploy/cai-cong-ssh.sh ~/.ssh/jenkins_deploy.pub deploy@$IP:/tmp/
ssh -i ~/.ssh/goldcast_admin deploy@$IP 'sudo bash /tmp/cai-cong-ssh.sh cai'

# 2. Merge thay đổi Jenkinsfile, chờ một lần deploy xanh (G3 đạt) qua cổng.

# 3. Giới hạn khoá Jenkins
ssh -i ~/.ssh/goldcast_admin deploy@$IP 'sudo bash /tmp/cai-cong-ssh.sh khoa /tmp/jenkins_deploy.pub'
```

**Kiểm:** `ssh -i ~/.ssh/jenkins_deploy -o IdentitiesOnly=yes deploy@$IP id` phải
in `goldcast-gate: refused: command not allowed: id`. Lệnh với khoá quản trị vẫn
chạy bình thường. Muốn gỡ giới hạn thì chạy `cai-cong-ssh.sh mo
/tmp/jenkins_deploy.pub`; script cũng giữ bản sao `authorized_keys.bak-*`.

`khoa` từ chối chạy nếu trong `authorized_keys` không còn khoá nào **khác** chưa bị
giới hạn, để bạn không tự khoá mình ra ngoài. Cập nhật cổng thì chạy lại `cai`.

**Bằng Ansible** (mục 3.10), cùng thứ tự và cùng chốt an toàn:

```bash
cd ansible
ansible-playbook cong-ssh.yml                     # bước 1: chỉ cài cổng
# ... bước 2: một lần deploy xanh qua cổng ...
ansible-playbook cong-ssh.yml -e goldcast_gioi_han_khoa_jenkins=true \
  -e "goldcast_khoa_jenkins='$(cat ~/.ssh/jenkins_deploy.pub)'" --check --diff
ansible-playbook cong-ssh.yml -e goldcast_gioi_han_khoa_jenkins=true \
  -e "goldcast_khoa_jenkins='$(cat ~/.ssh/jenkins_deploy.pub)'"   # bước 3
```

`site.yml` cũng cài cổng; khi chạy lại nó sau bước 3 thì truyền cùng hai biến trên, nếu
không playbook vẫn giữ nguyên giới hạn (nó không bao giờ gỡ) nhưng bỏ qua phần kiểm.
Test: `scripts/tests/test_gate.py` (GitHub giả lập). `test_jenkins.py` đỏ nếu
Jenkinsfile gửi lệnh SSH không qua cổng, hoặc tải lên tập file khác tập cổng chấp nhận.

## 5. Pipeline G1 → build → G2 → Deploy → G3

GitHub Actions chạy G1 trong required check `backend-test`. Jenkins chạy toàn
bộ luồng; nhánh khác `main` (hoặc PR) dừng sau G2.

- **G1:** test Java (gồm hợp đồng API và công thức quy đổi), TypeScript
  typecheck, bộ test release/rollback/backup bằng `python:3.13-alpine`, test
  probe/snapshot bằng Node 22, `monitoring/check.sh` (promtool/amtool), và
  `ansible/check.sh` (lint playbook dựng máy, áp dụng hai lần lên container
  Ubuntu dùng một lần, lần hai phải `changed=0`; mục 3.10).
  Container test không được gắn Docker socket. Khác với GitHub Actions (chạy trên
  cả repo), Jenkins chỉ đưa vào container Python những gì lệnh `tar` liệt kê
  (`scripts monitoring deploy Jenkinsfile docker-compose.prod.yml docker-compose.ci.yml`).
  `test_jenkins.py` quét các file mà test Python đọc và đỏ khi danh sách thiếu.
  Thiếu là G1 đỏ trên Jenkins dù `backend-test` xanh, và `main` không được deploy.
- **Build:** build/push một lần cho `linux/amd64`, tag `<commit>-<job>-<build>`,
  chốt `RELEASE_ID` và hai digest vào artifact `release.env`.
- **G2:** `scripts/g2.sh` dựng `docker-compose.ci.yml` trên Docker của Jenkins,
  project riêng cho mỗi build, DB riêng, không publish cổng, provider ngoài tắt
  và seed mô phỏng bật để kết quả lặp lại được. Ba ca:
  - *Cài mới:* Flyway khởi tạo, kiểm lịch sử migration, 39 bất biến API trong
    `scripts/smoke.mjs` (ví dụ `worldVndPerGram × troyOunceInGrams` phải bằng
    `usdPerOunce × vndPerUsd`), dự báo NAIVE và ba trang SSR qua Caddy. Migration
    V5 phải đã xoá hai index trùng (`to_regclass` của chúng là NULL). Sau đó:
    - **Trình duyệt thật** (`scripts/check-browser.mjs`, Chromium qua Playwright,
      service `browser`) kiểm những gì chỉ hiện khi JavaScript chạy:
      - thẻ giá phút có USD/oz và ≈ VND/lượng, khớp công thức với tỷ giá trên trang;
      - biểu đồ lịch sử vẽ được đường;
      - chuyển tab sang chuỗi khác phía trình duyệt;
      - bảng dự báo có đủ 7 bước;
      - trang 404;
      - không có lỗi JavaScript.

      Tiếp theo G2 dừng backend: trang phải trả 500, và sau khi JS chạy, `error.tsx`
      phải hiện "Không tải được dữ liệu" kèm mã lỗi.
    - **Tương thích rollback:** rollback chỉ đổi image, không đổi DB. Vì vậy
      **bản production đang chạy** (lấy qua `/api/release`; đó chính là đích
      rollback) được chạy lại trên DB mà bản mới vừa migrate, kiểm bằng
      `smoke.mjs` và `check-pages.mjs` **của commit cũ** (`git show`). Nhờ vậy
      quy tắc "migration phải tương thích với bản trước" trở thành một cổng kiểm
      tra. Site không trả lời thì G2 in `WARNING` và bỏ qua bước này, để vẫn deploy
      được bản sửa trong lúc có sự cố.
  - *Nâng cấp từ V1:* tạo DB ở Flyway target V1, nạp `scripts/fixtures/upgrade-v1.sql`,
    rồi chạy cùng image ở target mới nhất; `assert-upgrade.sql` kiểm dữ liệu cũ
    còn nguyên, smoke và các trang phải đạt lại.
  - *Nâng cấp từ backup production:* lấy bản `goldcast-backup-*` mới nhất trong
    volume `goldcast-private-backups` mà `backup.py` đã kiểm (`verification.json`
    khôi phục đạt, SHA-256 của `database.dump` khớp). G2 chỉ đọc volume này và
    chỉ đọc `database.dump`, không đọc `runtime.env` hay `production.env`.
    `pg_restore` bản dump vào DB tạm, rồi bản mới migrate lên; smoke và các trang
    phải đạt. Ingest vẫn bật với mọi nguồn ngoài tắt, nên chỉ chuỗi còn rỗng được
    nạp dữ liệu mô phỏng (ví dụ dữ liệu vĩ mô mà bản backup trước V4 chưa có). Máy
    chưa có backup nào thì G2 in `WARNING` và bỏ qua ca này.

  Mọi ca đều kiểm mô hình `ARX_MACRO` trên dữ liệu vĩ mô mô phỏng (FRED tắt trong
  G2, mục 6.6), kiểm feed giá phút bằng nguồn HTTP giả lập (mục 8) và đối chiếu
  `RELEASE_ID` frontend/backend qua `/api/release`. PostgreSQL/Caddy ghim digest
  như production. Container, mạng và dữ liệu tạm được dọn khi kết thúc.
- **Deploy** (chỉ `main`, không phải PR): Jenkins gửi `release.env`, Compose,
  Caddyfile và các script release/backup qua `goldcast-gate receive`. Cổng đối
  chiếu chúng với GitHub `main` rồi mới ghi vào `/opt/goldcast/releases/<RELEASE_ID>/`;
  sau đó `goldcast-gate deploy` chạy `scripts/remote-release.sh deploy` (mục 4.3).
  Không `git pull` mã trên VPS.
- **G3:** so image ID container với digest, kiểm readiness backend, HTTPS qua
  Caddy tới các trang có nội dung thật, và `/api/release` phải trả
  `releaseId`/`backendReleaseId` bằng `RELEASE_ID`. Đạt thì ghi nguyên tử
  `.last-good-release`.

Trang trả mã HTTP thật: mã chuỗi không tồn tại là 404 (`not-found.tsx`), backend
lỗi hoặc không phản hồi là 500 (`error.tsx`, hiện mã `digest` khớp với dòng log
của frontend). Chưa đủ lịch sử để dự báo vẫn là 200, vì đó là trạng thái bình
thường của trang. Vì thế không có `app/loading.tsx`: khi có Suspense ở gốc, Next
gửi status 200 trước khi trang kịp lỗi. `check-pages.mjs` (G2/G3) đòi
`/instruments/G3-KHONG-TON-TAI` trả 404. Probe ngoài (`external-probe.mjs`) bỏ
qua bước này, vì nó đo site còn sống chứ không kiểm một bản release.

### 5.1 Manifest được kiểm thế nào

Trước khi lấy khoá hoặc chạy Docker, `release.sh` kiểm `release.env` như dữ liệu,
không `source` như shell:

- `RELEASE_ID`, `BACKEND_IMAGE`, `FRONTEND_IMAGE` mỗi khoá xuất hiện đúng một
  lần; không nhận khoá khác. Mọi manifest đều phải có `RELEASE_ID`.
- Image phải thuộc đúng repository của từng service và có digest `sha256` gồm
  64 ký tự hex thường; không nhận tag, nội suy hay dấu nháy.

Baseline và mục tiêu rollback cũng được kiểm như vậy. Manifest lỗi bị từ chối
trước `pull`/`up` và không bao giờ được ghi thành bản tốt.

### 5.2 Rollback

Khi bắt đầu deploy, script lưu cố định bản tốt trước đó vào
`<release>/previous-good-release` và giữ `.env` thành `<release>/runtime.env`.
Nếu Deploy hoặc G3 lỗi, nhánh `post.unsuccessful` của Jenkins gọi rollback về
đúng bản đã lưu (không đọc lại `.last-good-release`), đợi sẵn sàng và xác minh
lại. Build vẫn đỏ sau rollback. Nếu rollback cũng lỗi, khoá được giữ để người
vận hành xử lý.

Rollback chỉ quay lui image và cấu hình, **không phục hồi DB**. Migration phải
tương thích với cả bản ứng dụng trước và sau.

Sau khi G3 đã ghi `.last-good-release`, lỗi dọn khoá chỉ phát cảnh báo. Nếu
Jenkins gọi rollback do mất phản hồi SSH sau thời điểm này, script nhận ra bản
đã được ghi nhận và bỏ qua.

### 5.3 Build bị ngắt: `status` và `recover`

Khoá `/opt/goldcast/.release-lock` ngăn deploy chồng nhau và tồn tại suốt
Deploy → G3. Mỗi release lưu `deploy-started-at`, `deploy-build-url`,
`deploy-phase` và `previous-good-release`. Trên VPS:

```bash
RELEASE_DIR='/opt/goldcast/releases/<commit>-<job>-<build>'
sh "$RELEASE_DIR/scripts/release.sh" status "$RELEASE_DIR"
```

Mở URL build, xác nhận build và lệnh SSH/deploy trên VPS đã dừng, rồi:

```bash
sh "$RELEASE_DIR/scripts/release.sh" recover "$RELEASE_DIR" --confirm-stopped
```

Bản đã được G3 ghi nhận thì recovery xác minh lại rồi dọn khoá dư; chưa ghi
nhận thì rollback về bản trước đã lưu. Khoá thuộc release khác, thiếu mục tiêu
rollback hoặc xác minh lỗi đều không được tự xoá. Không bao giờ phục hồi chỉ dựa
vào tuổi của khoá.

### 5.4 Chụp lại baseline

`scripts/bootstrap-release.sh` chụp digest, môi trường, lệnh, healthcheck,
volume và Caddyfile của container đang chạy, rồi xác minh như G3 trước khi ghi
con trỏ. Nó không restart production và chỉ nhận container có `RELEASE_ID`.

- Máy chủ chưa có `.last-good-release`: `sh scripts/bootstrap-release.sh`
- Thay baseline bằng snapshot của production đang khoẻ, không có deploy đang
  chạy: `sh scripts/bootstrap-release.sh --refresh`. Thất bại thì giữ bản tốt cũ.

Chạy tại `/opt/goldcast` sau khi cập nhật checkout. Snapshot và `runtime.env`
có thể chứa mật khẩu nên được ghi quyền 600. Pipeline từ chối deploy khi
baseline thiếu `runtime.env`.

Thao tác Compose thủ công trên production luôn dùng cấu hình của release:

```bash
docker compose --env-file <release>/runtime.env --env-file <release>/release.env \
  -p goldcast -f <release>/docker-compose.prod.yml ...
```

---

## 6. Vận hành production

Mọi thay đổi cấu hình chỉ có hiệu lực trên VPS sau khi đi qua pipeline `main`;
sửa file trong checkout không đổi release đang chạy.

### 6.1 Image hạ tầng và readiness

PostgreSQL và Caddy được ghim bằng digest trong cả Compose CI lẫn production.
Đổi chúng bằng PR, chạy lại G2 và kiểm tương thích DB trước khi deploy.

Frontend có healthcheck gọi `/api/release`, chỉ healthy khi định danh frontend
và backend khớp; Caddy đợi frontend healthy. Probe thử lại tối đa năm lần với
lỗi kết nối/502/503/504, mỗi request tối đa 15 giây. Trang không 2xx, HTTP 200
nhưng sai định danh, hoặc trang hiển thị lỗi đều bị từ chối.

**Caddyfile theo nội dung.** Compose tạo lại container khi đường dẫn nguồn của
bind mount đổi, kể cả khi file giống hệt. Nếu mount `./deploy/Caddyfile` của
từng release thì mỗi lần deploy Caddy khởi động lại và HTTPS ngắt một lúc.
`release.sh` chép Caddyfile vào `/opt/goldcast/caddy/<sha256>/Caddyfile` rồi đặt
`GOLDCAST_CADDYFILE`, nên Caddy chỉ bị tạo lại khi nội dung thật sự đổi, kể cả
khi rollback. Biến này đặt từ môi trường bên ngoài sẽ bị bỏ. Thư mục `caddy/`
rất nhỏ và không bị retention xoá.

**Giới hạn RAM.** Mỗi container production có `mem_limit`: db 384 MB, backend 768 MB,
frontend 320 MB, Caddy 128 MB, tổng 1600 MB trên VPS 2 GB. Giới hạn này bắt buộc chứ
không chỉ để phòng xa: backend chạy `-XX:MaxRAMPercentage=75`, nên heap JVM tính theo
giới hạn của container; thiếu giới hạn thì JVM tính theo RAM cả máy và giành chỗ với
Postgres. G2 chạy db, backend và frontend dưới cùng giới hạn để lỗi thiếu RAM lộ ra
trước khi deploy. `scripts/tests/test_compose_limits.py` đỏ nếu một service production
thiếu giới hạn, tổng vượt 2048 − 400 MB, hoặc G2 lệch production. Đổi gói VPS thì đổi
`VPS_RAM_MB` trong test đó cùng lúc.

Frontend gọi backend với timeout mặc định 5 giây (`API_TIMEOUT_MS`), tính cả phần thân
phản hồi. Backend treo thì trang hiện thông báo lỗi chung chung thay vì chờ khoảng năm phút; URL nội bộ
chỉ ghi vào log của container frontend, không hiện cho người xem.

### 6.2 Độ mới dữ liệu và ingest

`MarketSummary.warnings` cảnh báo từng mã khi thiếu dữ liệu, ngày quan sát ở
tương lai, hoặc chậm hơn **hai ngày công bố** theo múi giờ `Asia/Ho_Chi_Minh`.
Mọi chuỗi chỉ lưu ngày làm việc (lịch sử PNJ không có Chủ nhật), nên độ mới bỏ
thứ Bảy/Chủ nhật cho cả vàng trong nước. Chưa có lịch ngày lễ. Chuỗi trong nước có dữ liệu synthetic cũng bị cảnh báo.
`generatedAt` là thời điểm tạo response, không phải thời điểm cập nhật giá.
Độ mới không dùng làm readiness: nguồn ngoài ngừng cập nhật không làm ứng dụng
bị rollback.

`GET /api/v1/admin/ingest/status` (cần `X-Admin-Token`) trả lượt thử gần nhất,
trạng thái đang chạy/lỗi transaction, report đã commit gần nhất và lần thành
công của từng provider. Telemetry này reset khi backend restart. Gọi từ bên
trong backend qua Docker/SSH như `scripts/ingest.sh`; không mở endpoint admin
ra Internet.

Ingest thủ công: `make seed` (local) hoặc `scripts/ingest.sh`. Ingest thủ công
và scheduler dùng chung khoá; yêu cầu chạy chồng trả HTTP 409.

Nguồn giá theo ngày: XAU/USD từ currency-api (jsDelivr), USD/VND từ Vietcombank,
vàng miếng SJC và vàng nhẫn PNJ từ lịch sử bảng giá PNJ (chi tiết ở README, mục
"Nguồn dữ liệu"). Mỗi nguồn trả một ngày mỗi request; lần ingest đầu trên DB trống nạp
lùi dần, mỗi lượt tối đa `APP_PROVIDERS_BACKFILL_REQUESTS_PER_RUN` ngày (120), nên sau
khi dựng máy mới cần vài giờ để đủ lịch sử. Trên production (seed tắt), ingest lúc khởi
động chạy ở luồng nền: readiness không chờ mạng ngoài. Khi một chuỗi có dữ liệu thật,
điểm mô phỏng của chuỗi đó bị xoá trong cùng transaction.

Mỗi lượt ingest gọi mọi provider trước, không giữ transaction hay connection nào,
rồi mới ghi trong một transaction ngắn. Các dòng đã lưu của mỗi chuỗi được đọc một
lần; quote trùng thì bỏ qua, quote bị sửa giá thì cập nhật đúng dòng đó. Đo trên
Postgres thật với 618 quote đã có: số lần quét bảng `price_point` giảm từ 620 còn 2.

### 6.3 Giới hạn thời gian và dọn release

- Pipeline giới hạn 45 phút, giữ 30 build và artifact của 20 build gần nhất.
- SSH kết nối tối đa 10 giây, ngắt sau ba lần không phản hồi (mỗi 15 giây).
- `remote-release.sh` dùng `flock` để lệnh trên VPS không đua với rollback khi
  mất SSH: chờ khoá tối đa 390 giây. Mỗi thao tác có ngân sách riêng, đủ chứa các
  bước bên trong nó: `deploy` 600 giây (pull + `up --wait-timeout 300`), `verify`
  240 giây, `rollback` 480 giây (`up --wait-timeout 300` + verify). Rollback bị
  `timeout` giết giữa chừng sẽ không ghi được `.last-good-release` và để lại khoá,
  nên ngân sách phải dư. Jenkins chờ rollback 16 phút, lâu hơn trường hợp chậm nhất
  (chờ khoá + ngân sách + thời gian kill). `scripts/tests/test_release_budgets.py`
  đọc các con số này từ `remote-release.sh`, `release.sh` và `Jenkinsfile`, rồi đỏ khi chúng không còn khớp.
- Log mỗi service production xoay vòng `3 × 10 MB`. Không chạy Docker prune
  toàn máy và không tự xoá image trên GHCR khi release/backup còn cần nó.
- Máy Jenkins: sau mỗi build, `scripts/ci-cleanup.sh` chỉ giữ 3 image mới nhất
  của mỗi repo `goldcast-backend`/`goldcast-frontend`. Các image cũ bị xoá theo
  tên, không dùng `-f`: image còn container dùng (G2 của job khác) bị từ chối và
  được giữ lại. Image do một job đang chạy **giữ chỗ** bằng `scripts/image-hold.sh`
  (file trong `$JENKINS_HOME/goldcast-image-holds/`, hết hiệu lực sau 180 phút) cũng
  không bị xoá: job diễn tập rollback giữ chỗ image của bản baseline và bản ứng viên
  trước khi tải, vì baseline là bản cũ, nằm ngoài 3 bản mới nhất. Thiếu bước này,
  drill #8 đỏ với `No such image` khi `goldcast-ci` chạy xong đúng lúc drill vừa tải
  image. Script cũng giới hạn BuildKit cache ở 10 GB cho **từng** builder
  (cả builder `docker-container` như `multiarch`, có cache trong volume riêng) và
  không bao giờ làm build đỏ. Trước khi có bước này, máy Jenkins tích 74 image (~12,6 GB) cùng
  12,6 GB cache.

Dọn thư mục release cũ (cần Python ≥ 3.9 trên VPS):

```bash
RELEASE_DIR=$(cat /opt/goldcast/.last-good-release)
python3 "$RELEASE_DIR/scripts/retention.py" release /opt/goldcast --keep 14
```

Lệnh trên chỉ in kế hoạch; thêm `--apply` để thực hiện. Script chỉ xét release
`promoted`/`rolled-back` cũ ít nhất bảy ngày; luôn giữ last-good, mục tiêu
rollback của nó, release đang chạy, release chưa hoàn tất và 14 release gần
nhất. Có khoá deploy/backup thì từ chối. Không xoá volume.

Cùng lệnh đó còn liệt kê (`WOULD DELETE IMAGE`) image cục bộ của hai repo goldcast,
theo digest, mà không release nào còn giữ lại tham chiếu tới, kể cả image mồ côi
từ trước khi có bước này. Image của project khác, image theo tag và image chưa có
digest không bao giờ bị đụng tới. Với `--apply`, mỗi image được xoá bằng
`docker image rm` không `-f`; image còn container dùng in `KEEP IMAGE (in use)`.
Image vẫn còn trên GHCR, nên rollback hay khôi phục backup chỉ cần pull lại.

### 6.4 Backup ngoài VPS

`scripts/backup.py` chụp release, `runtime.env` và DB dưới khoá deploy, truyền
về máy khác, kiểm SHA-256 rồi **phục hồi thử** vào PostgreSQL tạm không mạng.
Không dừng ứng dụng hay ghi vào DB production. Nó đi qua cổng SSH (mục 4.3):
`backup snapshot` chạy `backup-remote.sh` **của last-good release** (đã đối chiếu
GitHub khi nhận), chứ không gửi script từ máy Jenkins sang. Vì vậy backup chỉ chạy
được sau ít nhất một lần deploy qua cổng.

```bash
python3 scripts/backup.py \
  --key "$HOME/.ssh/jenkins_deploy" \
  --destination "$HOME/goldcast-private-backups"
```

Thư mục đích nằm ngoài checkout, quyền 700 (chưa có thì script tự tạo). Backup
chứa bí mật: không đưa vào Git hay artifact công khai. Script cần release đã
promoted, `runtime.env`, Python ≥ 3.9, Docker và SSH.

Job định kỳ `goldcast-backup` dùng `jenkins/Jenkinsfile.backup`, credential
`vps-deploy`, SCM `main`. Lịch `H 2 * * *` chạy khoảng 02:00 theo múi giờ của
Jenkins. Chạy một lần thành công để đăng ký lịch, rồi kiểm `Build periodically`.
Dữ liệu nằm ở named volume `goldcast-private-backups` trên máy Jenkins; volume
này không bảo vệ khỏi mất máy Jenkins, nên chép định kỳ sang nơi lưu trữ riêng
tư khác.

Giữ 14 backup đã kiểm chứng. Trên VPS chỉ xoá bản remote đã có dấu xác nhận
truyền + restore, ngoài 14 bản mới nhất và cũ hơn bảy ngày. Backup dở dang được
giữ để điều tra, không tính thay bản tốt.

Nếu backup bị ngắt và để lại `.release-lock`, `status` cho thấy owner là thư mục
backup. Xác nhận job, SSH và `pg_dump` đều đã dừng trước khi dọn khoá; `recover`
không xử lý owner backup.

### 6.5 Diễn tập rollback

Job thủ công `goldcast-rollback-drill` (`jenkins/Jenkinsfile.rollback-drill`)
diễn tập trong mạng/DB riêng, không SSH vào VPS. Nhập `RELEASE_ID`,
`BACKEND_IMAGE`, `FRONTEND_IMAGE` từ **cùng một artifact đã qua G2**.

- `FAIL_AT=G3`: dựng baseline, deploy candidate có bộ digest khác, cố ý làm sai
  định danh frontend để G3 lỗi. Nhánh `post.unsuccessful` phải rollback và kiểm
  lại image, định danh, ba trang, 39 phép kiểm API, con trỏ và khoá.
- `FAIL_AT=G2`: định danh không hợp lệ, Jenkins phải dừng trước deploy.

Job cố ý kết thúc **FAILURE**. Chỉ kết luận diễn tập đạt khi artifact
`rollback-evidence.txt` của chính build đó có `PASS`. G2 lỗi thì không có PASS.

### 6.6 Dữ liệu vĩ mô cho mô hình ARX (FRED)

Mỗi lượt ingest, sau khi dữ liệu giá đã commit, backend tải hai chuỗi từ FRED vào bảng
`macro_observation`: lợi suất thực 10 năm Mỹ (`DFII10`, có thể âm) và chỉ số USD rộng của
Fed (`DTWEXBGS`). FRED được gọi trong transaction riêng, nên lỗi FRED không làm mất dữ liệu
giá. Kết quả hiện trong `GET /api/v1/admin/ingest/status` dưới provider `fred`.

- Tắt bằng `APP_MACRO_ENABLED=false`. G2 tắt FRED; khi seed bật và bảng rỗng, backend sinh
  dữ liệu vĩ mô mô phỏng gắn nguồn `synthetic`, và dự báo dùng nó sẽ cảnh báo rõ.
- `ARX_MACRO` chỉ được đề xuất cho XAU/USD khi giá trị vĩ mô mới nhất không cũ hơn
  `app.macro.max-lag-days` (mặc định 7 ngày) so với giá vàng gần nhất. Không đạt thì yêu cầu
  `model=ARX_MACRO` trả 422 `macro-unavailable` và AUTO bỏ qua mô hình này.
- Kiểm nhanh dữ liệu trên VPS:

```bash
docker exec goldcast-db psql -U goldcast -d goldcast -c \
  "SELECT series_code, max(observed_on), count(*), string_agg(DISTINCT source, ',') FROM macro_observation GROUP BY 1"
```

Migration V4 chỉ thêm bảng, nên rollback về bản trước vẫn chạy được (không có `ARX_MACRO`).
V5 chỉ xoá hai index trùng với btree của ràng buộc UNIQUE (`idx_price_point_instrument_date`,
`idx_forecast_point_run`). Truy vấn vẫn dùng `price_point_unique` (quét ngược cho
`ORDER BY observed_on DESC`), và bản trước chạy được trên schema này.

**Giám sát:** backend xuất `goldcast_macro_observation_lag_days{series}`, tính bằng số ngày
từ giá trị vĩ mô mới nhất tới phiên giá vàng gần nhất, đúng cách `ForecastService` quyết
định có xét `ARX_MACRO` hay không. Vượt `app.macro.max-lag-days` liên tục 1 giờ thì luật
`GoldcastMacroDataStale` báo Telegram. FRED mất hẳn trên 3 giờ thì `GoldcastProviderUnavailable`
báo với `provider="fred"`. Tắt `APP_MACRO_ENABLED` thì cả hai im.

---

## 7. Monitoring và cảnh báo Telegram

Monitoring chạy độc lập với pipeline. Máy Mac chạy Jenkins đặt Prometheus,
Grafana, Alertmanager và Blackbox; VPS chỉ chạy node_exporter và bộ thu trạng
thái mỗi phút.

```mermaid
flowchart LR
  B[Blackbox trên Mac] -->|HTTPS thực tế| W[goldcast.click/api/release]
  P[Prometheus trên Mac] --> B
  P -->|SSH tunnel| V[node_exporter + trạng thái VPS]
  P -->|SSH tunnel| A[Backend Actuator 9091]
  P --> J[Exporter chỉ đọc Jenkins]
  G[Grafana trên Mac] --> P
  P --> M[Alertmanager] --> T[Telegram]
  M -->|Watchdog mỗi phút| H[healthchecks.io]
  H -->|ngừng nhận ping| T
  GH[GitHub Actions mỗi 10 phút] -->|HTTPS thực tế| W
  GH -->|khi đổi trạng thái| T
```

Có hai đường giám sát độc lập với nhau, để một máy chết không làm mù cả hệ thống:

- **Trên Mac:** Prometheus và Alertmanager, đầy đủ 41 luật cảnh báo: 37 luật ngưỡng (mục 7.1)
  và 4 luật burn rate theo SLO (mục 7.5).
- **Ngoài Mac:** healthchecks.io canh *bản thân* bộ giám sát (Watchdog), còn GitHub
  Actions kiểm site từ bên ngoài khi Mac tắt (mục 7.4).

### 7.1 Phạm vi

| Lớp | Tín hiệu và điều kiện chính |
|---|---|
| Người dùng | HTTPS trả định danh hợp lệ; lỗi liên tục 2 phút; chứng chỉ còn dưới 14 ngày |
| VPS | CPU trên 90% trong 10 phút, RAM khả dụng dưới 10%, đĩa còn dưới 15% |
| Container | Running/health, restart, OOM |
| Backend | Readiness (DB, JVM, pool), API 5xx trên 5%, p95 trên 2 giây khi đủ mẫu |
| Dữ liệu | Thiếu quan sát, chậm trên 2 ngày công bố, ngày tương lai, synthetic, ingest/provider ngừng (gồm `fred`), dữ liệu vĩ mô trễ quá `max-lag-days` nên `ARX_MACRO` bị loại |
| Giá theo phút | Lịch poll treo, fetch lỗi kéo dài, timestamp nguồn cũ |
| Release | Image ID khác digest trong last-good, định danh HTTPS lệch, khoá tồn tại quá 20 phút |
| CI/backup | Kết quả `goldcast-ci`, `goldcast-backup`; backup thành công quá 30 giờ; job treo |
| Bộ giám sát | SSH tunnel mất, exporter lỗi, collector hoặc poll Jenkins ngừng cập nhật; Watchdog ngừng ping healthchecks.io |
| SLO | HTTPS công khai 99,5% và API backend 99% trong 7 ngày cuốn; cảnh báo khi ngân sách lỗi bị đốt nhanh (mục 7.5) |

37 luật nằm trong `monitoring/prometheus/alerts.yml`, gồm `GoldcastWatchdog` luôn firing
(mục 7.4); `monitoring/check.sh` khẳng định nó chỉ đi tới dead-man, không tới Telegram. Luật `info` chỉ hiện trên
dashboard; `warning`/`critical` gửi Telegram kèm tin phục hồi, gom theo
site/alertname, lặp sau 6 giờ. Mất tunnel/collector thì Alertmanager chặn các
cảnh báo phụ liên quan. Backend chết thì chỉ còn `GoldcastBackendNotReady` (cùng
`GoldcastWebsiteUnavailable` nếu site công khai cũng hỏng): metrics không thu được và các
luật độ mới dữ liệu bị chặn, vì chúng chỉ im theo metrics chứ dữ liệu chưa chắc đã cũ.
Cảnh báo burn rate SLO cũng bị chặn khi cảnh báo triệu chứng tương ứng đang firing (mục 7.5).

**Khi bộ giám sát vừa chạy lại.** Mac chạy pin thì ngủ (mục 7.4 chỉ giữ thức khi cắm
sạc) và thức ngầm khoảng 1–2 phút mỗi 18 phút. Mỗi lần thức, mọi chuỗi số đo đã cũ nên
các luật `absent(...)`/`up == 0` bắn dù VPS vẫn ổn. Đêm 13 và 14/12, `GoldcastBackendNotReady`
và `GoldcastWebsiteUnavailable` gửi Telegram lúc 01:00–03:30 trong khi probe HTTPS công khai
không lỗi phút nào. Luật `GoldcastMonitorResumed` (`info`) bắn ngay ở lần đánh giá đầu tiên
sau mọi khoảng ngừng (máy ngủ, khởi động lại stack): bình thường Prometheus tự scrape 20 lần
mỗi 10 phút, dưới 16 lần là có khoảng ngừng. Trong lúc nó firing, Alertmanager chặn mọi
cảnh báo `critical`/`warning` trừ tin thử `GoldcastMonitoringTest`. Sự cố thật vẫn còn sau
10 phút có dữ liệu mới thì được báo bình thường. Watchdog (`heartbeat`) không bị chặn, nên
healthchecks.io vẫn báo khi Mac ngủ lâu.
`monitoring/check.sh` chạy một Alertmanager thật với cấu hình này, đẩy chùm cảnh báo
"backend chết" (kể cả bốn cảnh báo SLO) vào và khẳng định chỉ hai cảnh báo trên được gửi. Sai phiên bản/image được bỏ qua trong lúc giữ khoá
Deploy/G3/backup; khoá treo có luật riêng.

### 7.2 Cổng, bí mật và lưu trữ

- Backend phục vụ API ở 8080 trong mạng Docker; management 9091 chỉ publish
  `127.0.0.1:9091`. node_exporter chỉ nghe `127.0.0.1:9100`. Prometheus vào qua
  SSH tunnel với host key đã xác minh; không mở thêm cổng Internet.
- Trên Mac: Grafana `http://127.0.0.1:3001`, Prometheus `:9090`, Alertmanager
  `:9093`, đều bind loopback. Grafana bắt đăng nhập (user `admin`, mật khẩu ở
  file `grafana_admin_password`).
- Token Telegram, chat_id, token Jenkins và mật khẩu Grafana ở
  `~/.config/goldcast-monitoring/` (thư mục 700, file 600), ngoài Git.
- Exporter Jenkins chỉ gọi GET của hai job; nên dùng tài khoản riêng có
  Overall/Read và Job/Read. SSH key của monitoring bị chặn shell/exec/SFTP/PTY
  và chỉ được forward tới `127.0.0.1:9091/9100` bằng `permitopen`. Không dùng
  key deploy toàn quyền cho monitoring.
- Prometheus giữ tối đa 7 ngày, TSDB tối đa 512 MB. Cửa sổ SLO cũng là 7 ngày vì lý do
  này (mục 7.5); tăng cửa sổ thì phải tăng retention trước. Cấu hình đang chạy được
  chụp vào `~/.local/share/goldcast-monitoring/releases/`, symlink `current` trỏ
  bản khởi động thành công, nên đổi nhánh Git không ảnh hưởng. Không chạy
  `down -v` khi bảo trì.

### 7.3 Cài đặt và kiểm tra

Trên Mac (bí mật được nhập qua prompt ẩn, không đặt trong dòng lệnh):

```sh
python3 monitoring/create-forward-key.py --deploy-key "$HOME/.ssh/goldcast_admin"  # khoá quản trị, mục 4.3
python3 monitoring/configure.py --ssh-key "$HOME/.config/goldcast-monitoring/id_ed25519"
sh monitoring/check.sh
```

Đưa thư mục `monitoring/` của đúng commit đã kiểm lên `/opt/goldcast/monitoring/`
trên VPS, rồi chạy bằng user `deploy` (chỉ cài node_exporter và timer, không
đụng ứng dụng):

```sh
sh /opt/goldcast/monitoring/vps/install.sh
```

Khởi động trên Mac:

```sh
python3 monitoring/start.py
python3 monitoring/install-macos-keep-awake.py
curl -fsS http://127.0.0.1:9090/-/ready
curl -fsS http://127.0.0.1:9090/api/v1/targets
curl -fsS http://127.0.0.1:3001/api/health
```

**Kiểm:** dashboard **GoldCast — Operations** (UID `goldcast-operations`) có mọi
target UP, probe HTTPS/readiness đạt, tuổi collector dưới 180 giây,
last-good/image/HTTPS khớp. Dashboard **GoldCast — SLO** (UID `goldcast-slo`) có SLI,
mục tiêu và ngân sách lỗi cho cả `availability` lẫn `api` (mục 7.5).

Thử đường cảnh báo mà không đụng production:

```sh
python3 monitoring/test-notification.py fire      # chờ FIRING trên Telegram
python3 monitoring/test-notification.py resolve   # chờ RESOLVED
```

`/metrics` của Alertmanager phải ghi nhận hai lần gửi, bộ đếm lỗi gửi bằng 0.

`keep-awake` giữ Mac thức khi cắm sạc (vẫn cho màn hình tắt, nắp phải mở) và tự
chạy lại sau đăng nhập; Docker Desktop vẫn phải được bật. Tắt bằng
`launchctl bootout gui/$(id -u)/vn.goldcast.monitoring-awake`.

### 7.4 Giám sát bộ giám sát: Watchdog và probe ngoài

**Watchdog (dead-man switch).** Luật `GoldcastWatchdog` luôn firing. Alertmanager gửi
nó qua webhook tới một check trên healthchecks.io khoảng mỗi phút. Khi Mac tắt, Docker
dừng, Prometheus/Alertmanager chết hoặc Mac mất mạng, ping ngừng và healthchecks.io tự
báo Telegram. Cách này kiểm cả đường đi Prometheus → luật → Alertmanager → mạng ra
ngoài, chứ không chỉ "process còn chạy".

1. Tạo tài khoản healthchecks.io (gói miễn phí đủ dùng), tạo check:
   **Period 1 phút, Grace 5 phút**. Vào Integrations, thêm Telegram và gắn vào check.
2. Chạy lại `python3 monitoring/configure.py --ssh-key ...` và dán **Ping URL**
   (`https://hc-ping.com/<uuid>`) vào prompt ẩn. URL được lưu ở
   `~/.config/goldcast-monitoring/deadman_ping_url` (quyền 600): ai có URL này có thể
   giữ check xanh giả, nên coi nó như một bí mật.
3. `python3 monitoring/start.py` để nạp cấu hình mới.

**Kiểm:** trên healthchecks.io, check chuyển sang **Up** và "Last ping" cập nhật mỗi phút.
Thử thật: `docker compose -p goldcast-monitoring stop alertmanager`, chờ khoảng 6 phút
phải nhận tin Telegram từ healthchecks.io, rồi `start alertmanager` và check phải
về **Up**.

**Probe ngoài (GitHub Actions).** Workflow `.github/workflows/external-probe.yml` chạy
mỗi 10 phút trên hạ tầng GitHub, dùng `scripts/external-probe.mjs`: `/api/release` phải
trả cùng một định danh cho frontend và backend, ba trang chính phải có nội dung thật
(cùng định nghĩa "khoẻ" như G3). Chỉ nhắn Telegram khi **đổi trạng thái** (UP → DOWN,
DOWN → UP), nên sự cố kéo dài chỉ tạo một tin.

1. GitHub → Settings → Secrets and variables → Actions, thêm `TELEGRAM_BOT_TOKEN` và
   `TELEGRAM_CHAT_ID` (có thể dùng lại bot của Alertmanager).
2. Actions → **External probe** → **Run workflow** để chạy thử ngay.

**Kiểm:** lần chạy thử xanh, log có dòng `UP https://goldcast.click release ...`.

Giới hạn của GitHub: lịch có thể trễ vài phút lúc GitHub bận, và lịch tự tắt sau 60 ngày
repo không có hoạt động (GitHub gửi email báo trước). Watchdog không phụ thuộc điều này.

### 7.5 SLO, error budget và cảnh báo burn rate

Các luật ngưỡng ở mục 7.1 trả lời "lúc này có hỏng không". SLO trả lời câu khác: "trong
7 ngày qua người dùng được phục vụ tốt tới đâu, và với nhịp lỗi hiện tại thì bao lâu nữa
vượt mục tiêu". Hai SLO chỉ dựa trên series Prometheus đã thu sẵn, không thêm exporter hay
dịch vụ nào trên VPS. Luật nằm trong `monitoring/prometheus/slo.yml`, test trong
`rule-tests.json` (các test có tên bắt đầu bằng `slo:`).

| SLO | SLI (sự kiện tốt / tổng) | Mục tiêu, cửa sổ | Ngân sách lỗi |
|---|---|---|---|
| `availability` | Probe Blackbox `probe_success{job="public"}` tới `https://goldcast.click/api/release` thành công; mỗi 30 giây một probe, phải trả định danh frontend và backend | 99,5% trong 7 ngày cuốn | ~50 phút probe lỗi mỗi 7 ngày |
| `api` | Request backend `http_server_requests_seconds_count{job="goldcast-backend"}` không có `status` 5xx; bỏ `uri` `/actuator…` (scrape, probe) và `/api/v1/admin…` (ingest thủ công) | 99% trong 7 ngày cuốn | 1 request lỗi trên 100 |

**Vì sao chọn các con số này:**

- **99,5% cho HTTPS:** một VPS, không dự phòng; mỗi lần deploy gián đoạn vài giây, khởi động
  lại máy hay bảo trì mất vài phút. 99,9% (10 phút/tuần) sẽ bị tiêu hết chỉ sau một lần
  bảo trì, nên đặt vậy chỉ tạo cảnh báo vô ích. 99,5% vẫn đủ chặt để phát hiện lỗi chập chờn.
- **99% cho API:** lưu lượng nhỏ (phần lớn là probe `/api/v1/release` và các trang SSR), nên
  mỗi 5xx chiếm tỷ trọng lớn; endpoint dự báo và DB là phần nặng nhất. Lỗi 4xx (ví dụ 422
  `insufficient-history`, 404) là câu trả lời đúng, không tính là lỗi.
- **7 ngày thay vì 30 ngày:** Prometheus trên Mac chỉ giữ 7 ngày (mục 7.2). Cửa sổ dài hơn
  retention sẽ âm thầm tính trên ít dữ liệu hơn mức đã hứa.

**Cách tính.** `goldcast:slo_objective{slo}` là nguồn duy nhất của mục tiêu; luật cảnh báo
và dashboard đều đọc từ đó. `goldcast:slo_errors:ratio_rate<cửa sổ>{slo}` là tỷ lệ lỗi cho
5m, 30m, 1h, 2h, 6h (đánh giá mỗi 30 giây) và 1d, 3d, 7d (mỗi 2 phút cho nhẹ). Burn rate là
tỷ lệ lỗi chia ngân sách (`1 - mục tiêu`): 1x nghĩa là hết đúng ngân sách vào cuối cửa sổ
7 ngày; 14,4x hết trong khoảng 12 giờ. Khi API chưa từng có 5xx, tỷ lệ là 0 chứ không rỗng;
khi không có request nào, tỷ lệ để trống (0/0 không phải SLI).

**Cảnh báo multi-window, multi-burn-rate** (theo Google SRE Workbook). Mỗi mức cần cả cửa
sổ dài (lỗi đủ nhiều để đáng báo) lẫn cửa sổ ngắn bằng 1/12 (lỗi vẫn đang xảy ra), nên một
lần chập ngắn không báo và cảnh báo tự tắt vài phút sau khi hết lỗi:

| Cảnh báo | Mức | Điều kiện (cả hai cửa sổ vượt) | Tiêu bao nhiêu ngân sách 7 ngày |
|---|---|---|---|
| `GoldcastSLOAvailabilityFastBurn`, `GoldcastSLOAPIFastBurn` | critical, `for: 2m` | 14,4x trên 1h và 5m, **hoặc** 6x trên 6h và 30m | ~9% trong 1 giờ, hoặc ~21% trong 6 giờ |
| `GoldcastSLOAvailabilitySlowBurn`, `GoldcastSLOAPISlowBurn` | warning, `for: 15m` | 3x trên 1d và 2h, **hoặc** 1x trên 3d và 6h | ~43% trong 1 hoặc 3 ngày |

Cả hai mức đều gửi Telegram (route mặc định); nhãn `slo` cho biết SLO nào. Với HTTPS, 14,4x
tương ứng hơn 4 phút probe lỗi trong một giờ; 3x tương ứng khoảng 1 phút lỗi mỗi giờ kéo
dài cả ngày, kiểu lỗi chập chờn mà `GoldcastWebsiteUnavailable` (cần lỗi liên tục 2 phút)
không bắt được. `GoldcastSLOAPIFastBurn` còn cần ít nhất 20 request trong 1 giờ, để vài
request lẻ lỗi lúc ít khách không gọi người dậy.

**Chặn cảnh báo trùng.** Khi `GoldcastWebsiteUnavailable` firing thì hai cảnh báo SLO
`availability` bị chặn; khi `GoldcastBackendNotReady` hoặc `GoldcastAPIErrors` firing thì hai
cảnh báo SLO `api` bị chặn. Cùng một sự cố không nhắn hai lần. Khi cảnh báo triệu chứng đã
phục hồi mà cảnh báo SLO vẫn firing, nó mới được gửi: ngân sách đã thật sự bị tiêu. Mức
nhanh tự tắt trong khoảng 5–30 phút sau khi hết lỗi; mức chậm có thể còn tới 2–6 giờ (cửa
sổ ngắn của nó), đó là dấu vết sự cố đã qua, không phải sự cố mới.

**Dashboard GoldCast — SLO** (UID `goldcast-slo`, cùng thư mục GoldCast): SLI 7 ngày, mục
tiêu, ngân sách lỗi còn lại (1 là chưa tiêu, âm là đã vi phạm), burn rate theo 5m/1h/6h/1d/3d
có vạch ngưỡng 1x, 3x, 6x, 14,4x, tỷ lệ lỗi 1 giờ và số cảnh báo SLO đang firing.

**Kiểm:** `sh monitoring/check.sh` chạy các test `slo:`: mất site 10 phút sau 6 giờ khoẻ thì
báo critical và tự tắt; chập 2 phút sau một ngày khoẻ thì im dù cửa sổ 5 phút vượt ngưỡng;
1 phút lỗi mỗi giờ thì chỉ warning; API 40% 5xx báo qua mức 1h dù actuator rất nhiều request;
API 8% kéo dài báo qua mức 6h; API 4% cả ngày chỉ warning; lưu lượng khoẻ (chỉ có 5xx của
admin và 4xx) giữ ngân sách 100% và không báo; dưới 20 request/giờ thì không báo critical.
Mỗi test đã được chứng minh bằng cách cố ý làm hỏng luật (đổi hệ số, bỏ cửa sổ dài, bỏ loại
trừ admin/actuator, bỏ `or vector(0)`, bỏ ngưỡng 20 request, bỏ luật chặn) và thấy check đỏ.

**Giới hạn:** SLI chỉ được đo khi bộ giám sát trên Mac chạy. Lúc Mac tắt, probe HTTPS không
có mẫu nên thời gian đó không tính vào `availability` (lỗi khi đó chỉ thấy qua External
probe của GitHub); bộ đếm request của backend vẫn tăng nên `api` vẫn tính đủ khi Mac bật lại.
Backend chết hẳn thì không có request nào được ghi, nên `api` im và `availability` báo thay.

### Runbook

1. **Website/readiness đỏ:** thử HTTPS từ máy ngoài VPS, xem Jenkins Deploy/G3
   và `release.sh status`; đọc log/health của backend, frontend, Caddy, DB.
   Dùng rollback/recover ở mục 5; không sửa con trỏ để che lỗi.
2. **Mất tunnel/metrics:** kiểm SSH, host key, key forwarding; trên VPS xem
   `systemctl status goldcast-monitoring.timer goldcast-monitoring.service` và
   `journalctl -u goldcast-monitoring.service`. Không mở 9091/9100 công khai.
3. **CPU/RAM/đĩa:** đối chiếu dashboard với `docker stats --no-stream`, `df -h`;
   kiểm log rotation và retention. Không prune toàn bộ Docker hay xoá volume
   dữ liệu/backup.
4. **Giá cũ/nguồn lỗi:** đối chiếu `observedOn`, lịch giao dịch và trạng thái
   ingest (mục 6.2). Không bật seed synthetic để che feed hỏng. Với feed phút,
   xem `/api/v1/market/world/live`: `latest.observedAt`, `lastAttemptAt`,
   `lastFetchAt`, `lastFetchSucceeded` (mục 8). Với `ARX_MACRO` bị 422, kiểm provider
   `fred` trong trạng thái ingest và ngày mới nhất trong `macro_observation` (mục 6.6);
   cùng cách xử lý khi `GoldcastMacroDataStale` báo. `DTWEXBGS` phát hành theo tuần, nên
   trễ vài ngày quanh cuối tuần hoặc ngày lễ Mỹ là bình thường.
5. **Sai release/image:** so last-good với `/api/release` và Docker image ID.
   Khoá deploy còn tồn tại thì kiểm owner/build trước; không xoá theo tuổi.
6. **Backup đỏ/quá hạn:** đọc đúng build `goldcast-backup`, xác minh
   checksum/restore. File dump tồn tại chưa có nghĩa là restore được.
7. **Không thấy Telegram:** kiểm `/metrics` của Alertmanager (integration
   `telegram`, bộ đếm notification failed), bot/chat_id, route, silence và
   inhibition. Không công khai log chứa URL/token Telegram.
8. **healthchecks.io báo Watchdog ngừng:** bộ giám sát trên Mac đã chết hoặc mất mạng,
   nên mọi cảnh báo khác cũng đang im. Kiểm Mac còn bật, Docker Desktop,
   `docker compose -p goldcast-monitoring ps`, log Alertmanager (lỗi webhook) và mạng.
   Trong lúc đó xem trạng thái site ở workflow **External probe** trên GitHub.
9. **External probe báo DOWN:** xử lý như mục 1. Nếu Prometheus trên Mac không báo
   cùng lúc, kiểm thêm Watchdog: có thể cả bộ giám sát trên Mac cũng đang chết.
10. **SLO burn rate:** mở dashboard **GoldCast — SLO**, xem burn rate theo cửa sổ nào đang
    cao và ngân sách còn bao nhiêu. `FastBurn` (critical) xử lý ngay như mục 1 (với
    `availability`) hoặc đọc log backend, DB và release vừa deploy (với `api`; panel
    "API 5xx/giây" của dashboard Operations, lọc theo `uri`). Lỗi bắt đầu ngay sau một
    deploy thì rollback theo mục 5.2. `SlowBurn` (warning) không cần xử lý trong đêm: tìm
    lỗi lặp lại (timeout, restart container, Caddy, endpoint dự báo) và sửa trong giờ làm
    việc. Ngân sách đã âm thì tạm dừng thay đổi rủi ro cho tới khi nó hồi lại. Không nới
    mục tiêu trong `slo.yml` chỉ để tắt cảnh báo.

---

## 8. Giá vàng thế giới theo phút

Backend lấy spot XAU (USD/troy ounce) từ [Gold API](https://gold-api.com/docs)
mỗi 60 giây, chỉ dùng endpoint giá hiện tại (miễn phí). Nhà cung cấp không cam
kết tính liên tục hay độ chính xác.

### 8.1 Luồng dữ liệu

`Gold API → scheduler backend trên VPS → bảng live_gold_quote → API → giao diện`

- Một lịch poll dùng chung; request của người xem chỉ đọc DB. Trình duyệt gọi
  proxy chỉ đọc ở Next (`/api/v1/market/world/live`), không gọi nguồn ngoài.
  Trang chủ và trang XAU/USD làm mới mỗi phút.
- Parser kiểm `symbol=XAU`, `currency=USD`, giá dương, `updatedAt` hợp lệ;
  timestamp vượt giờ nhận quá 30 giây bị từ chối. Request có deadline, không
  theo redirect, body tối đa 16 KiB.
- `observedAt` là giờ nguồn, `receivedAt` là giờ backend nhận. Tuổi giá luôn
  tính từ `observedAt`.
- Giữ một quan sát mới nhất mỗi phút UTC, tối đa 30 ngày; dọn trong cùng
  transaction ghi giá. Lỗi nguồn giữ giá đã lưu, không sinh giá mô phỏng.
- Feed phút **không bao giờ** sửa chuỗi ngày `price_point` dùng cho dự báo; G2
  so checksum bảng đó trước và sau để đảm bảo điều này.

### 8.2 API và cấu hình

`GET /api/v1/market/world/live?limit=120` (1–1440, `Cache-Control: no-store`):

| Trạng thái | Ý nghĩa |
|---|---|
| `FRESH` | Giá trong ngưỡng mới, mặc định 180 giây |
| `STALE` | Giá đã cũ trong khung phiên tham chiếu |
| `SESSION_PAUSE` | Giá cũ, đang ngoài khung phiên tham chiếu |
| `UNAVAILABLE` | Chưa có quan sát được lưu |
| `DISABLED` | Lịch lấy giá đang tắt |

HTTP 200 không tự chứng minh giá mới; phải đọc trạng thái và timestamp.

Biến môi trường: `APP_LIVE_GOLD_ENABLED`, `APP_LIVE_GOLD_URL`,
`APP_LIVE_GOLD_POLL_SECONDS` (60), `APP_LIVE_GOLD_TIMEOUT_SECONDS` (10),
`APP_LIVE_GOLD_STALE_SECONDS` (180), `APP_LIVE_GOLD_RETENTION_DAYS` (30).

Image backend dùng `java.net.preferIPv4Stack=true` vì nguồn không có bản ghi
AAAA, làm lookup mặc định trên Alpine thất bại. Runtime cần kết nối IPv4.

Khung cảnh báo giá cũ theo lịch tham chiếu New York: nghỉ 17–18h các ngày trong
tuần và từ thứ Sáu 17h đến Chủ nhật 18h (có xử lý DST). Chưa mô hình hoá ngày lễ.

Migration V3 chỉ thêm bảng, nên backend cũ vẫn chạy được trên schema mới khi
rollback (không có tính năng giá phút). Không tự drop bảng khi rollback.

---

## 9. Khôi phục khi mất VPS

Mục 9.2–9.7 phục hồi **release và database cũ**. Nếu không cần dữ liệu cũ (ví dụ VPS hết
hạn và mọi giá đều nạp lại được từ nguồn công khai), đi thẳng mục 9.8.

### 9.1 Những gì không mất

| Thứ | Nằm ở đâu | Trạng thái |
|---|---|---|
| Mã nguồn, Jenkinsfile, Compose | GitHub | nguyên |
| Image backend/frontend | GHCR | dùng được nếu digest còn và VPS kéo được |
| Jenkins: job, credentials, lịch sử build | volume Docker trên máy Jenkins | nguyên |
| Tên miền | nhà đăng ký | nguyên, chỉ sửa bản ghi A |
| Dữ liệu giá và dự báo | DB trên VPS | **mất nếu không có backup** |
| Manifest + cấu hình release đang chạy | `/opt/goldcast/releases/` | mất nếu chưa sao lưu; artifact Jenkins chỉ có `release.env` |
| `.env` production | VPS | phải dựng lại; không có trong Git |

Seed mô phỏng chỉ dành cho demo, không thay được dữ liệu cũ.

### 9.2 Trước khi VPS hết hạn: giữ release và dữ liệu

Cách tốt nhất là `scripts/backup.py` (mục 6.4). Làm tay thì từ máy cá nhân:

```bash
IP_CU=201.18.215.85
BACKUP_DIR="$HOME/goldcast-backup-$(date -u +%Y%m%dT%H%M%SZ)"
umask 077
mkdir -p "$BACKUP_DIR"
ssh deploy@$IP_CU 'set -eu
  cd /opt/goldcast
  release=$(cat .last-good-release)
  case "$release" in /opt/goldcast/releases/*) ;; *) exit 1;; esac
  set -- release.env docker-compose.prod.yml deploy/Caddyfile scripts/release.sh scripts/check-pages.mjs
  if [ -f "$release/runtime.env" ]; then set -- "$@" runtime.env; fi
  tar -cf - -C "$release" "$@"
' > "$BACKUP_DIR/release.tar"
ssh deploy@$IP_CU 'docker exec goldcast-db pg_dump -U goldcast -d goldcast -Fc' > "$BACKUP_DIR/database.dump"
tar -tf "$BACKUP_DIR/release.tar"
test -s "$BACKUP_DIR/database.dump"
```

Chạy khi không có deploy/migration đang chạy. Archive có thể chứa bí mật; giữ
riêng tư như DB dump.

**Nếu VPS đã mất và chưa có archive:** lấy `release.env` từ một build Jenkins đã
qua G3 trên `main`, cùng commit của build đó:

```bash
RESTORE_COMMIT='SHA_CUA_BUILD_DA_CHON'
BACKUP_DIR="$HOME/goldcast-recovery"
umask 077
mkdir -p "$BACKUP_DIR/candidate"
git archive "$RESTORE_COMMIT" docker-compose.prod.yml deploy/Caddyfile scripts/release.sh scripts/check-pages.mjs |
  tar -xf - -C "$BACKUP_DIR/candidate"
cp "$HOME/Downloads/release.env" "$BACKUP_DIR/candidate/release.env"
tar -cf "$BACKUP_DIR/release.tar" -C "$BACKUP_DIR/candidate" release.env docker-compose.prod.yml deploy/Caddyfile scripts/release.sh scripts/check-pages.mjs
```

Khi đó không có `runtime.env`; cấu hình bí mật lấy từ nơi bạn lưu bí mật.

### 9.3 Dựng máy mới

Làm theo mục 3.1 → 3.7 với IP mới: thuê máy, **sửa DNS trước** (mục 3.2), đẩy
khoá, chạy kịch bản dựng máy, cấp sudo, siết SSH, tạo `/opt/goldcast` và `.env`.
Dựng máy, cấp sudo, siết SSH và tạo `/opt/goldcast` cũng làm được bằng playbook
Ansible (mục 3.10): sửa `ansible_host` trong `ansible/inventory.yml` và cập nhật
`deploy/known_hosts` trước.

**Đổi địa chỉ và ghim host key.** Chạy `python3 deploy/doi-vps.py <ip-mới>` để đổi mọi
bản sao của IP. Host key thì **không** tin khoá đầu tiên nhìn thấy: lấy fingerprint trong
console của nhà cung cấp (hoặc đăng nhập console và chạy `ssh-keygen -lf
/etc/ssh/ssh_host_ed25519_key.pub`), rồi so với khoá quét được:

```bash
ssh-keyscan -t ed25519,rsa $IP > /tmp/vps-moi.keys
ssh-keygen -lf /tmp/vps-moi.keys          # phai trung fingerprint tren console
```

Trùng thì thay các dòng khoá trong `deploy/known_hosts` bằng nội dung file đó (giữ dòng
chú thích, ghi ngày và fingerprint), chạy
`python3 -m unittest discover -s scripts/tests -p test_vps_address.py`, và merge qua PR
**trước** lần deploy đầu (cách làm giống mục 4.2). Deploy chỉ đọc `deploy/known_hosts`,
nhưng `scripts/backup.py` và `monitoring/configure.py` đọc `~/.ssh/known_hosts`: thêm cùng
khoá đã xác minh vào đó trên máy cá nhân, và trong container Jenkins cho job backup:

```bash
cat /tmp/vps-moi.keys >> ~/.ssh/known_hosts
docker exec -i jenkins sh -c 'mkdir -p ~/.ssh && cat >> ~/.ssh/known_hosts' < /tmp/vps-moi.keys
```

### 9.4 Phục hồi manifest và database

Từ máy cá nhân:

```bash
scp "$BACKUP_DIR/release.tar" deploy@$IP:/opt/goldcast/release-restore.tar
scp "$BACKUP_DIR/database.dump" deploy@$IP:/opt/goldcast/database.dump   # nếu có dump
ssh deploy@$IP
```

Trên VPS mới:

```bash
cd /opt/goldcast
RELEASE_DIR="/opt/goldcast/releases/restore-$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$RELEASE_DIR"
tar -xf release-restore.tar -C "$RELEASE_DIR"
if [ -f "$RELEASE_DIR/runtime.env" ]; then
  cp "$RELEASE_DIR/runtime.env" /opt/goldcast/.env
  chmod 600 /opt/goldcast/.env
fi
grep -Ec '^(BACKEND|FRONTEND)_IMAGE=[^[:space:]]+@sha256:[a-f0-9]{64}$' "$RELEASE_DIR/release.env"
release_compose() {
  docker compose --env-file /opt/goldcast/.env --env-file "$RELEASE_DIR/release.env" \
    -p goldcast -f "$RELEASE_DIR/docker-compose.prod.yml" "$@"
}
release_compose pull
release_compose up -d --wait --wait-timeout 300 db
```

Có `runtime.env` thì `.env` vừa sinh ở 3.7 được thay bằng cấu hình đã lưu để
mật khẩu DB khớp. Chỉ làm vậy trên DB mới, chưa có dữ liệu.

Có dump thì phục hồi vào DB mới, **trước khi chạy backend**:

```bash
docker exec -i goldcast-db pg_restore -U goldcast -d goldcast \
  --no-owner --no-privileges --exit-on-error < /opt/goldcast/database.dump
```

Rồi chạy toàn bộ stack:

```bash
release_compose up -d --wait --wait-timeout 300
release_compose ps
```

**Kiểm:** như mục 3.9 (bốn container, chỉ caddy publish 80/443, `curl` HTTPS
200/308, quét cổng chỉ 22/80/443).

### 9.5 Ghi baseline mới

Vẫn trong phiên VPS, còn biến `RELEASE_DIR`:

```bash
sh "$RELEASE_DIR/scripts/release.sh" bootstrap "$RELEASE_DIR"
test "$(cat /opt/goldcast/.last-good-release)" = "$RELEASE_DIR"
sh "$RELEASE_DIR/scripts/release.sh" status "$RELEASE_DIR"
```

Archive thiếu `RELEASE_ID` bị từ chối. Archive thiếu `runtime.env` thì sau khi
stack khoẻ, chạy `sh /opt/goldcast/scripts/bootstrap-release.sh --refresh` trước
khi nối lại Jenkins.

### 9.6 Nối lại Jenkins

1. Đẩy khoá Jenkins lên `deploy` và kiểm bằng `IdentitiesOnly=yes` (mục 4.1).
   Mất `~/.ssh/jenkins_deploy` thì tạo cặp mới và cập nhật credential
   `vps-deploy` trong Jenkins.
2. Sửa `VPS = 'deploy@<ip>'` trong `Jenkinsfile`, commit qua PR.
3. Xoá host key cũ trong container Jenkins (mục 4.2, dùng `$IP_CU`).
4. Chạy job trên `main`: G1, Build, G2, Deploy, G3 đều đạt; `.last-good-release`
   trỏ release vừa chạy và manifest khớp artifact.

### 9.7 Danh sách kiểm cuối

- [ ] `ssh -o PasswordAuthentication=no deploy@$IP` vào được, không hỏi mật khẩu
- [ ] `sshd -T` cho thấy `permitrootlogin no` và `passwordauthentication no`
- [ ] Bốn container chạy, `db` và `backend` healthy
- [ ] Quét cổng từ máy khác: chỉ 22, 80, 443 mở
- [ ] `curl -I https://$TEN_MIEN` ra `200`, `curl -I http://$TEN_MIEN` ra `308`
- [ ] Build `main` đạt G1/G2/Deploy/G3, Production không bị bỏ qua
- [ ] `.last-good-release` trỏ release vừa đạt G3, manifest khớp artifact Jenkins
- [ ] DB đã phục hồi từ backup, hoặc đã xác định rõ đây là DB mới
- [ ] Monitoring trỏ đúng IP mới (chạy lại `monitoring/create-forward-key.py` và
      `monitoring/configure.py` với `--host`/`--ssh-host` mới, cài lại `monitoring/vps/install.sh`) và target UP

### 9.8 Thuê VPS mới, dựng lại từ đầu (không giữ dữ liệu)

Dùng khi VPS cũ hết hạn và không cần giữ DB. Giá vàng, tỷ giá và dữ liệu vĩ mô đều nạp
lại từ nguồn công khai (mục 6.2). Lần ingest đầu chỉ nạp 120 ngày mỗi nguồn, nên cần
khoảng 6–8 giờ để có lại lịch sử từ 2024. Mất lịch sử `forecast_run` và giá theo phút,
không ảnh hưởng gì khác. Image trên GHCR, job Jenkins và tên miền vẫn còn (mục 9.1).

Cần đã merge: nguồn giá mới (V6), `deploy/vps.env` + `deploy/doi-vps.py`, và `ansible/`
nếu dựng bằng Ansible.

**A. Trước khi VPS cũ tắt** (không bắt buộc)

- [ ] Ghi lại các giá trị trong `/opt/goldcast/.env` mà bạn muốn giữ (ví dụ
      `APP_ADMIN_TOKEN`). Mọi giá trị khác có thể sinh mới ở bước D.
- [ ] Không cần sao lưu DB. Nếu vẫn muốn giữ, làm theo mục 9.2.

**B. Thuê máy và địa chỉ**

- [ ] Thuê Ubuntu 24.04 hoặc 26.04 (đã dựng thật trên 26.04), tối thiểu 2 GB RAM (giới hạn bộ nhớ trong Compose tính cho 2 GB),
      Python ≥ 3.9 (Ubuntu 24.04 có 3.12).
- [ ] Ghi lại IP mới và fingerprint host key trên console của nhà cung cấp.
- [ ] Trỏ bản ghi A của `$TEN_MIEN` và `www.$TEN_MIEN` sang IP mới **ngay** (mục 3.2), để
      DNS lan truyền trong lúc dựng máy.
- [ ] Trong repo: `python3 deploy/doi-vps.py <ip-mới>`, ghim host key mới (mục 9.3),
      mở PR và merge. Gán `IP=<ip-mới>` cho các lệnh bên dưới.

**C. Khoá SSH và dựng máy**

- [ ] Có khoá quản trị riêng `~/.ssh/goldcast_admin` (mục 4.3), **không** dùng khoá
      Jenkins để quản trị. Đưa cả `goldcast_admin.pub` và `jenkins_deploy.pub` vào
      `/root/.ssh/authorized_keys` của máy mới: qua panel nhà cung cấp, hoặc
      `ssh-copy-id` bằng mật khẩu root lúc mới thuê (mục 3.3). Bước dựng máy sẽ sao cả
      hai khoá sang user `deploy`.
- [ ] Cho tiện, thêm vào `~/.ssh/config`:
      ```
      Host goldcast-vps
        HostName <ip-mới>
        User deploy
        IdentityFile ~/.ssh/goldcast_admin
        IdentitiesOnly yes
      ```
- [ ] Dựng máy, một trong hai cách:
  - Ansible (mục 3.10): sửa `ansible_host` trong `ansible/inventory.yml`, chạy
    `dung-may-chu.yml -u root`, kiểm `ssh goldcast-vps 'sudo -n id'`, rồi
    `siet-ssh.yml -e goldcast_toi_da_kiem_khoa=yes` và `cong-ssh.yml` (chỉ cài cổng).
    Lần đầu thêm `--check --diff` để xem trước.
  - Script: mục 3.4 → 3.6, rồi bước 0–1 của mục 4.3 (cài cổng).
- [ ] **Kiểm:** `ssh goldcast-vps 'sudo -n true && echo ADMIN_OK'` ra `ADMIN_OK`;
      `ssh root@$IP` bị từ chối; `ls -l /usr/local/bin/goldcast-gate` ra `root root`.

**D. Ứng dụng và release đầu tiên**

- [ ] Tạo `/opt/goldcast` và `.env` theo mục 3.7, với `APP_INGEST_SEED_ON_EMPTY=false`.
- [ ] Chọn build Jenkins mới nhất trên `main` đã qua G2, đưa release lên theo mục 3.8
      (dùng `ssh goldcast-vps`/`scp ... goldcast-vps:` thay cho `deploy@$IP`).
- [ ] Chờ DNS đúng IP (`dig +short $TEN_MIEN`), chạy stack và ghi baseline theo
      mục 3.9. Bootstrap phải đạt; Caddy tự xin chứng chỉ HTTPS.
- [ ] **Kiểm:** `curl -s https://$TEN_MIEN/api/release` ra đúng `RELEASE_ID`;
      quét cổng từ ngoài chỉ thấy 22/80/443.

**E. Jenkins deploy qua cổng, rồi khoá lại**

- [ ] Thêm host key đã xác minh vào `~/.ssh/known_hosts` của container Jenkins (lệnh ở
      mục 9.3). Deploy không cần, nhưng job backup đọc file này.
- [ ] Chạy `goldcast-ci` trên `main` (Build Now): G1, Build, G2, Deploy, G3 đều đạt.
      Từ lần này release được nhận qua cổng, nên backup cũng chạy được.
- [ ] Giới hạn khoá Jenkins (bước 3 của mục 4.3, hoặc `cong-ssh.yml` với
      `goldcast_gioi_han_khoa_jenkins=true`).
- [ ] **Kiểm:** `ssh -i ~/.ssh/jenkins_deploy -o IdentitiesOnly=yes deploy@$IP id` in
      `goldcast-gate: refused`; `ssh goldcast-vps id` vẫn vào shell.
- [ ] Job `goldcast-backup`: Branch Specifier là `*/main`, bấm Build Now, phải ra một
      thư mục backup đã kiểm restore (mục 6.4).

**F. Dữ liệu và giám sát**

- [ ] Sau vài giờ: trang chủ không còn nhãn "mô phỏng", các trang chuỗi hiện "Nguồn
      currency-api / vietcombank / pnj", `GET /api/v1/admin/ingest/status` có lần thành
      công cho cả `currency-api`, `vietcombank`, `pnj`, `fred`.
- [ ] Giám sát: `python3 monitoring/create-forward-key.py --deploy-key ~/.ssh/goldcast_admin`
      (khoá quản trị, không phải khoá Jenkins), cài lại `monitoring/vps/install.sh` trên máy
      mới, rồi `python3 monitoring/configure.py --ssh-key ...` và `python3 monitoring/start.py`
      (mục 7). Chưa có Ping URL healthchecks.io thì tạo trước (mục 7, Watchdog).
- [ ] **Kiểm:** mọi target trong Prometheus `UP`; không còn cảnh báo
      `GoldcastMarketDataSynthetic` hay `ProviderUnavailable`; Telegram nhận tin
      test (mục 7).
- [ ] Huỷ VPS cũ sau khi mọi mục trên đạt.

---

## 10. Sự cố thường gặp

| Hiện tượng | Nguyên nhân | Cách xử lý |
|---|---|---|
| `REMOTE HOST IDENTIFICATION HAS CHANGED` | Máy chủ cài lại, host key đổi | `ssh-keygen -R $IP` trên máy cá nhân |
| Deploy đỏ, `Host key verification failed` | Container Jenkins còn nhớ host key cũ | Mục 4.2 |
| `unauthorized`/`denied` khi kéo image | Package GHCR đang private | Đặt Public, hoặc đăng nhập registry trên VPS |
| `curl https://...` lỗi TLS | DNS chưa trỏ đúng khi Caddy xin chứng chỉ | `dig +short $TEN_MIEN` trước; đừng thử lại liên tục vì Let's Encrypt giới hạn số lần |
| Sửa Caddyfile mà production không đổi | Production dùng Caddyfile trong release đã chốt | Tạo release mới qua pipeline |
| `mkswap: swap area needs to be at least 40 KiB` | Image gốc có sẵn `/swapfile` rỗng | `rm /swapfile` rồi chạy lại kịch bản |
| Cấu hình sshd không có tác dụng | File trong `sshd_config.d` đọc theo tên, `50-cloud-init.conf` thắng | `sshd -T \| grep passwordauth`; script dùng tiền tố `01-` |
| `System clock synchronized: no` | NTP phân giải ra IPv6 mà máy không có IPv6 | `timedatectl timesync-status`; đồng hồ trôi thì Let's Encrypt từ chối |
| `nc` báo mọi cổng đóng, kể cả 22 | Dùng cờ `-G` không được hỗ trợ | Dùng `-w 2`, bỏ `2>/dev/null` để thấy lỗi thật |
| `No such DSL method 'sshagent'` | Plugin chưa cài | Thông báo lỗi liệt kê mọi bước đang có |
| Token GHCR hiện trong log Jenkins | Dùng nháy kép trong `sh "..."` nên Groovy nội suy | Dùng nháy đơn như `Jenkinsfile` hiện tại |

---

## 11. Giới hạn đã biết

- **Monitoring đầy đủ vẫn chạy trên máy Mac:** khi Mac tắt, Watchdog báo qua
  healthchecks.io và probe GitHub vẫn kiểm site, nhưng các luật chi tiết (tài nguyên
  VPS, dữ liệu, backup...) tạm ngừng; SLI của SLO cũng chỉ được đo khi Mac chạy (mục 7.5).
  Chưa có log tập trung hay tracing.
- **Một máy chủ, không dự phòng:** máy chết là dịch vụ chết; mỗi lần deploy gián
  đoạn vài giây.
- **Rollback không phục hồi DB:** migration phải tương thích với bản trước. G2
  kiểm điều này bằng cách chạy bản production hiện tại trên schema mới. Khi site
  không trả lời được, bước này bị bỏ qua (có `WARNING`).
- **IaC chỉ phủ bên trong máy chủ:** playbook Ansible (mục 3.10) mô tả gói, user,
  swap, tường lửa và SSH; thuê VPS, DNS và host key vẫn làm tay, chưa có Terraform.
  `ufw enable`, `swapon`, `sysctl -w` và reload `sshd` chỉ chạy trên VPS thật.
- **G2 nâng cấp từ V1, dữ liệu mẫu và bản backup production mới nhất:** dữ liệu
  backup chỉ mới như lần backup cuối, và ca này bị bỏ qua trên máy chưa có backup.
- **Rollback tự động sang digest khác** mới được diễn tập trong môi trường riêng
  (mục 6.5), chưa xảy ra trên VPS production.
- **Kiểm trình duyệt chỉ có ở G2:** G3 trên production vẫn chỉ đọc HTML từ server.
  G2 cần mạng để cài `playwright-core`, và image Playwright chiếm khoảng 2 GB
  trên máy Jenkins.
- **Lịch giao dịch** chỉ bỏ thứ Bảy/Chủ nhật, chưa có ngày lễ Việt Nam.
- **Khoá deploy của Jenkins không passphrase** và Jenkins gắn
  `/var/run/docker.sock` (quyền tương đương quản trị trên máy Jenkins). Trên VPS,
  khoá này chỉ chạy được cổng SSH (mục 4.3): không có shell, cấu hình phải khớp
  GitHub `main`. Còn lại một rủi ro: image do Jenkins đẩy lên GHCR không được ký
  ngoài máy Jenkins.
