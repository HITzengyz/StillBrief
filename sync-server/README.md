# 自己搭一份息间同步服务

想在电脑排好计划，再到手机上改时间，只需要一台常开的服务器。每个实例对应一份个人日程。第一次启动时，服务会生成访问令牌和 `StillBrief-pair.json`。电脑导入一次，手机扫码就能连上。

| 手头的环境 | 选择 | 能用的客户端 |
| --- | --- | --- |
| 有域名，80 和 443 空闲 | [域名与 Docker Compose](#有域名) | 手机、电脑、网页 |
| 只有公网 IPv4，或已有网站在运行 | [IP 与 Docker Compose](#只有公网-ipv4) | 手机、电脑 |
| 已有 HTTPS 反向代理 | [接入已有站点](#已有反向代理) | 手机、电脑、网页 |
| 没有 Docker，想单独运行 | [Linux 与 systemd](#不用-docker) | 手机、电脑 |

### 准备文件

在服务器上下载[同步服务压缩包](https://github.com/HITzengyz/StillBrief/releases/download/desktop-v1.1.0/StillBrief-Sync-2.18.0.zip)，解压后进入 `StillBrief-Sync`。也可以直接用仓库里的文件。

```sh
git clone https://github.com/HITzengyz/StillBrief.git
cd StillBrief/sync-server
```

下文的命令都从这个目录开始。两种 Docker 方案需要 Docker 和 Compose v2。第一次配置时运行 `cp .env.example .env`，然后编辑 `.env`。已有配置的用户直接编辑原文件。只选下面一种方式。

## 有域名

先把自己的域名解析到这台服务器，允许 TCP 80 和 443 访问。把 `.env` 里的 `PLAN_DOMAIN` 改成自己的域名，例如 `PLAN_DOMAIN=plans.example.com`。只填域名，省略协议和路径。

```sh
docker compose config --quiet
docker compose up -d
docker compose ps
docker compose exec -T plans cat /data/token
```

最后一条命令会显示私人令牌。用浏览器打开自己的 HTTPS 域名，输入令牌，点右上角 **手机配对** 下载配对文件。也可以直接取下方的文件。网页关闭标签后需要重新登录。

Caddy 负责 HTTPS。若首次打开网页还连不上，检查域名解析和端口，再看 `docker compose logs --tail=40 caddy`。已有网站占用端口时，直接选下面的独立端口或反向代理方案。

## 只有公网 IPv4

把 `.env` 的 `STILLBRIEF_IP` 填成设备可以访问的公网 IPv4，示例 `192.0.2.1` 仅用于说明。`STILLBRIEF_PORT` 默认是 `8443`，也可以改成其他空闲的高位端口。在服务器防火墙和云平台安全组放行选定的 TCP 端口。若使用端口映射，内外端口保持一致。

```sh
docker compose -f compose.ip.yaml config --quiet
docker compose -f compose.ip.yaml up -d
docker compose -f compose.ip.yaml ps
```

这个模式只提供手机和桌面端使用的 HTTPS 接口。配对文件里有该地址的证书，客户端会自动校验，无需安装系统证书。浏览器访问根路径会得到 404。证书有效期为一年，换证方法见下文。

### 取回配对文件

两种 Docker 部署都把计划、令牌和配对文件保存在 `./data/`。建议通过 SSH 把文件直接保存到自己的电脑。以下示例在电脑上运行，将 `my-server` 换成自己的 SSH 主机名或别名，路径也换成实际目录。

```sh
umask 077
ssh my-server 'cat /path/to/StillBrief/sync-server/data/StillBrief-pair.json' > StillBrief-pair.json
```

若 SSH 账号没有权限，可在服务器上用有权限的账号将这个文件单独复制到自己的私有目录，再通过 SFTP 取回。**拿到配对文件的人可以读写计划和控制联动。** 请直接传给自己的设备，别放进公开网盘、静态站点目录或 Issue。

## 两端怎么配对

1. Windows 或 Mac 打开息间，点左下角 **设置 → 导入配对文件**，确认服务器地址。
2. 电脑在「设置」中点 **手机扫码配对**。手机进入 **设置 → 日历与多端同步 → 扫一扫配对**，扫码后核对地址并点 **开始同步**。如果两端同一天已有不同安排，先核对再选择保留哪一整天。
3. 在电脑上排一段明天 14:00 的组会，打开手机，把它改到 14:30。电脑收到新时间，就说明两个方向都通了。
4. 要联动计时，在手机上允许通知读取并确认监听已连接。在电脑点 **开始这件事**，底栏出现「手机已响应」后，再试暂停和继续。只想同步日程，在桌面设置里关闭 **专注联动**。

<p>
  <img src="https://raw.githubusercontent.com/HITzengyz/StillBrief/desktop-v1.1.0/docs/images/shixu-desktop.png" width="600" alt="网页上将组会改到 14:30">
  <img src="https://raw.githubusercontent.com/HITzengyz/StillBrief/desktop-v1.1.0/docs/images/shixu-synced.png" width="192" alt="手机上同步后的 14:30 组会">
</p>

### 扫码配对

[桌面 1.1.0](https://github.com/HITzengyz/StillBrief/releases/tag/desktop-v1.1.0) 和 [安卓 2.18.0](https://github.com/HITzengyz/StillBrief/releases/tag/v2.18.0) 起支持扫码。旧服务器先按下文更新程序，再重启息间同步服务。原有配对和日程保留。不方便扫码时，在手机上选「导入服务器配对文件」即可。

二维码包含服务器地址、一次性随机码，以及 IP 模式下的证书指纹。只在自己的设备上展示，任何先兑换成功的人都能访问日程。一次只能有一个有效码，刷新、兑换或重启服务会让旧码失效。关闭窗口时电脑会请求撤销，断网时服务端仍会在签发两分钟后自动拒绝。已配对的手机不受倒计时影响。

### 同步范围

桌面每分钟检查一次，手机回到前台会检查，停在前台时约每两分钟检查一次。保存后会主动同步。手机后台的周期任务约每 15 分钟由系统安排。离线时，桌面和手机保留本地改动，重新联网后再提交。网页保存失败时请保持该页面打开，恢复网络后再保存。

计划按北京时间显示。每次同步以一天为单位，删除也会同步。实际用时、待办、回顾和手机通知留在各自设备上。专注联动只从电脑发往手机，同时由一台电脑控制。已有独立专注时，手机优先保留自己的计时。电脑超过五分钟未续期，服务器会在下次读取时结束这次联动。

## 已有反向代理

使用 Python 3.9 或更高版本，在服务目录以普通账号运行。把地址替换为分给息间的独立 HTTPS 域名。

```sh
python3 -B server.py --data ./data --origin https://plans.example.com
```

把该域名的根路径转发到 `http://127.0.0.1:8765`。保留 `Authorization` 和 `If-None-Match` 请求头。专注接口会等待最多 24 秒，代理读取超时可以设为 60 秒。用进程管理器保持上述命令运行，工作目录设为服务目录，数据目录推荐使用绝对路径。浏览器访问域名后，用 `data/token` 登录，或直接取 `data/StillBrief-pair.json`。

## 不用 Docker

Linux 上可用自带的 [systemd 模板](stillbrief.service) 单独运行 IP 模式。需要 `/usr/bin/python3` 为 Python 3.9 或更高版本，包含 SQLite 和 SSL 模块，系统已安装 `openssl`。和上面 IP 方案一样，在 `.env` 填好公网 IPv4 和空闲的高位端口。

下面用于新安装。如果已运行其他版本，先备份并核对原来的程序路径、数据路径和服务名。

```sh
sudo install -d -m 755 /opt/stillbrief
sudo install -m 644 server.py serve.py /opt/stillbrief/
sudo install -m 600 .env /etc/stillbrief.env
sudo install -m 644 stillbrief.service /etc/systemd/system/stillbrief.service
sudo systemctl daemon-reload
sudo systemctl enable --now stillbrief
sudo systemctl status stillbrief --no-pager
```

模板使用独立的动态用户。通过 SSH 私下取回 `/var/lib/stillbrief/StillBrief-pair.json`。修改 `/etc/stillbrief.env` 后运行 `sudo systemctl restart stillbrief`。

## 更新、备份和换服务器

**更新程序**。保留原来的 `.env` 和数据目录。更新源码后在同一目录运行 `docker compose up -d --force-recreate`。IP 模式每次都要带上 `-f compose.ip.yaml`。systemd 方式只替换程序文件，再重启服务。

**迁移**。先让两端完成同步并暂停编辑。下面以域名版为例，IP 版把 `docker compose` 换成 `docker compose -f compose.ip.yaml`。

```sh
umask 077
docker compose stop
sudo tar -czf - data .env > "$HOME/stillbrief-$(date +%Y%m%d-%H%M%S).tar.gz"
```

日常备份完成后运行 `docker compose start`。迁移时保持旧服务停止，把备份通过 SSH 传到新机。将新机上的服务文件放好，进入服务目录，确认目标目录没有其他计划，再运行 `sudo tar -xzf /path/to/backup.tar.gz`。核对 `.env` 和目录权限，按原方式启动新服务。域名版要将 DNS 改到新机并等 HTTPS 可用。systemd 版对应的备份内容是 `/etc/stillbrief.env` 和整个 `/var/lib/stillbrief/` 目录中的文件。

保留相同地址、有效的证书信任关系和令牌时，可继续使用原配对。IP 变化时更新 `STILLBRIEF_IP`，服务会生成新证书，两端需要重新导入新配对文件。域名或端口变化也要重新配对。验证新机能读回旧计划、能双向保存后，再处理旧服务。**配对文件本身不含日程，无法代替数据库备份。**

**换令牌或证书**。配对文件外泄时，先停服务并备份，在数据目录替换 `token`。例如 Docker 部署可运行下面的命令。

```sh
docker compose stop plans
docker compose run --rm --no-deps plans python -c "import os, secrets, pathlib; os.umask(0o077); pathlib.Path('/data/token').write_text(secrets.token_urlsafe(32))"
docker compose up -d plans
```

IP 模式的证书到期前，先停服务，把数据目录中的 `local.pem`、`key.pem`、`ip` 一起移到私有备份目录，保留数据库和令牌。重启会生成新证书。换令牌或证书后，用新生成的配对文件重新连接各台设备。网页用新的令牌重新登录。

## 可选的 OSS 导出

如果只想按日期浏览计划快照，在有权读取数据库的主机上运行 `python3 -B server.py --data ./data --export ./plans-export`。每天一个 JSON，删除过的日期也会保留版本信息。要上传到自己的私有 Bucket，先在服务器配置好 `ossutil`，再运行 `sh backup-oss.sh oss://your-private-bucket/stillbrief`。使用其他数据路径时可设置 `PLAN_DATA`。导出只包含计划，完整迁移仍要保留原数据目录。

## 从源码测试

在本目录执行 `python3 -B -m unittest -v`。从仓库根目录还可以运行 `node --test desktop/tests/sync.test.cjs`，用桌面客户端实际连接临时 HTTPS 服务，测试鉴权、同步和重启后读取。需要 Node.js 22、Python 和 OpenSSL。

接口使用 `Authorization: Bearer <token>`。`GET /api/plans` 支持 ETag，`POST /api/plans` 按日期和版本更新，冲突返回 409。`GET /api/pair` 读取配对资料，受令牌保护的 `POST /api/pair` 签发、查询和撤销二维码，手机通过 `POST /api/pair/claim` 提交一次性随机码，`/api/focus` 用于计时联动。
