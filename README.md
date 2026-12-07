# 暴龙万事屋 · 校园任务大厅平台

> 软件工程课程项目。一个校园内的委托 / 接单平台：发布任务时冻结「屋币」作为报酬，接单方完成后由发布方确认结算，全程记账、可对账，并附带论坛、私信、通知、管理与仲裁后台。
>
> 在线演示：<http://118.31.184.97/>（阿里云 ECS，课程演示期间开放；若打不开请确认实例运行且安全组已放行 80）

## 一、项目简介

暴龙万事屋面向校园里的零散互助需求：取快递、代买、搬东西、租借、辅导、跑腿等。平台用平台内虚拟货币「屋币」结算，核心目标是保证三件事：

- **钱不能错**：冻结、结算、退款、违约金都有流水，可逐笔对账；
- **单不能抢重**：接单使用原子更新和版本号守卫，同一任务不会被重复接取；
- **状态不能倒退**：任务状态机只允许合法迁移，异常数据由定时任务兜底。

项目按迭代推进，当前代码已覆盖账号与安全、任务全流程、钱包账务、论坛私信、通知、推荐、管理后台和实名/信誉治理。

## 二、技术栈与规模

| 层 | 技术 |
| --- | --- |
| 前端 | Vue 3 + TypeScript + Vite + Element Plus + Pinia + Vue Router |
| 后端 | Spring Boot 3.2.5 + MyBatis-Plus 3.5.7 + MySQL 8 + JWT |
| 构建 | Maven 3.9+、Node.js 22/24、npm |
| 部署 | Nginx 反向代理 / 单机 systemd（课程演示环境为阿里云 ECS） |

当前规模：

- **后端**：7 个 Controller、**101 个接口**（扫描控制器映射注解）、16 个 Service、22 张数据表、1 个定时任务；
- **前端**：**25 个页面**（24 个业务页面 + NotFound）；
- **测试**：80 条自动化测试全部通过（算法白盒 + 服务层 + API 契约）；
- **前端类型检查**：`npx vue-tsc --noEmit` 为 0 error。

## 三、主要功能

### 3.1 账号与安全

- 注册、登录、退出、找回密码；密码使用 BCrypt 存储；
- 登录失败限速，登录记录写入 `login_log`；
- JWT 无状态鉴权，Token 携带 `pv` 指纹，改密或账号状态变化后旧 Token 失效；
- 实名认证：提交学号、姓名、证件材料，管理员审核；
- 学号黑名单校验；被拉黑学号不能注册；
- 账号状态：正常、封禁、注销（`DELETED`）；注销账号从用户列表隐藏，不能登录；
- 封禁 / 注销账号时，级联取消其未结束任务并解冻报酬。

### 3.2 任务全流程

- 发布、编辑、下架、接单、放弃、完成、确认、取消；
- 发布任务、接取任务、发帖均要求实名认证通过（`auth_status = APPROVED`）；
- 接单并发控制：`status='WAITING'` + `version` 的原子 UPDATE；
- 任务冲突检测：时间重叠且独占 → `BLOCK`，地点相邻 → `WARN`；
- 任务状态机：8 个内核状态，前端展示 6 个状态，由 `dto/TaskWire` 统一翻译；
- 超时 / 到期由 `TaskMaintenanceJob` 定时兜底；
- 议价、举报、收藏、浏览历史等互动能力。

### 3.3 钱包与账务

- 屋币账户：可用、冻结、欠款三栏；
- 发布任务冻结报酬，完成结算，取消 / 到期解冻；
- 每笔资金变动都有 `wallet_transaction` 流水，记录变动前后余额；
- 守恒式：`可用 − 欠款 = Σ流水.amount`；
- 违约金：放弃任务按成交额 10%（至少 1 屋币）计算，平台与发布人各分一半；不足部分记欠款；
- 欠款超过 7 天未补齐时，任务与帖子只读；
- 管理员发币、冲正、对账、配置管理。

### 3.4 论坛、私信与通知

- 论坛发帖、回复、点赞、收藏、举报；
- 同一用户对同一任务 / 帖子只能举报一次（后端唯一索引 + 前端按钮禁用）；
- 私信会话与消息；系统通知；
- 敏感词先发后审，违规内容进入管理员审核队列。

### 3.5 推荐

- 大厅「为你推荐」：六因子打分 + 多样性重排；
- 默认展示 3 个推荐，可展开查看更多；
- 游客也可访问推荐接口，登录用户结合画像个性化。

### 3.6 管理后台

- 数据看板：用户数、任务数、帖子数、完成率、纠纷率、屋币发行 / 流通 / 冻结 / 回收；
- 用户管理：封禁、解封、注销、实名审核；
- 任务 / 帖子管理：下架、恢复、审核；
- 内容治理：举报处理、争议裁决；
- 虚拟货币：发币、批量发放、冲正、对账；
- 系统配置与操作日志；
- 列表页统一整屏布局 + 底部分页。

## 四、推荐算法

推荐链路位于 `wsw-server/src/main/java/com/baolong/wsw/algorithm/` 与 `service/RecommendService.java`：

1. **候选池**：取 `WAITING`、未过期、未被接取的任务，按发布时间倒序，最多 200 条；
2. **用户画像**：接取 +3 分、收藏 +2 分，并按 `0.5^(天数/30)` 衰减，统计六类任务偏好；
3. **六因子打分**（`TaskScorer`）：
   - 类型偏好、报酬、发布者信用、新鲜度、紧迫度、发布者完成率；
   - 有历史用户权重为 `0.40 / 0.20 / 0.15 / 0.15 / 0.05 / 0.05`；
   - 冷启动用户（历史少于 3 次）退化为：`0.3 × 报酬 + 0.3 × 信用 + 0.3 × 新鲜度 + 0.05 × 紧迫度 + 0.05 × 完成率`；
4. **多样性重排**（`DiversityReranker`）：前 20 条中同发布者最多 2 条、同类型最多 4 条，被挤下的高分任务按原顺序追加；
5. 前端默认取 3 条，展开后取 6 条。

## 五、目录结构

```text
baolong/
├─ vue-wsw/                       前端工程
│  ├─ src/api/                    按模块封装的接口层
│  ├─ src/views/                  页面
│  │  ├─ auth/                    登录、注册、找回密码
│  │  ├─ task/                    任务大厅、发布、详情、我的任务
│  │  ├─ forum/                   论坛列表、发帖、帖子详情
│  │  ├─ message/                 私信、通知
│  │  ├─ user/                    个人中心、设置、收藏、历史、我的帖子、钱包
│  │  └─ admin/                   看板、用户、任务、帖子、内容治理、屋币
│  ├─ src/components/             公共组件
│  ├─ src/stores/                 Pinia 状态
│  └─ docs/                       前端说明文档
│
└─ wsw-server/                    后端工程
   ├─ src/main/java/com/baolong/wsw/
   │  ├─ algorithm/               推荐打分、多样性重排、信誉计算、冲突检测、敏感词
   │  ├─ controller/              7 个控制器 / 101 个接口
   │  ├─ service/                 16 个业务服务
   │  ├─ mapper/                  MyBatis-Plus + 手写原子 SQL
   │  ├─ security/                JWT、登录态、权限、幂等拦截
   │  ├─ schedule/                任务到期 / 超时兜底
   │  ├─ dto/ entity/ enums/      数据传输、实体、枚举
   │  └─ config/                  数据初始化、Schema 迁移、Web 配置
   ├─ sql/                        建表与增量脚本
   ├─ docs/                       迭代文档、接口清单、测试用例、交接说明
   ├─ src/test/                   白盒单测 + 服务/契约测试
   └─ uploads/                    上传文件目录（运行期生成）
```

## 六、本地运行

### 1. 环境要求

| 组件 | 版本 | 说明 |
| --- | --- | --- |
| JDK | 17 | 低于 17 编译不过（使用 record / 文本块） |
| Maven | 3.9+ | 或使用 IDEA 自带 Maven |
| MySQL | 8.0+ | 默认库名 `wsw`，端口 3306 |
| Node.js | 22 或 24 | 前端构建；项目 `engines` 已约束 |
| IDE | IntelliJ IDEA / VS Code | 后端 / 前端 |

### 2. 建库建表

```bash
mysql -uroot -p < wsw-server/sql/01-schema.sql
```

> `01-schema.sql` 会先 `DROP` 再重建 `wsw` 库，**已有数据时务必先备份**。
> 增量脚本 `02-conversation-by-person.sql`、`03-violation-debt.sql`、`04-fix-penalty-debt.sql` 仅在对应旧库升级时需要；新库直接执行 `01-schema.sql` 即可，启动时 `SchemaMigrator` 也会做必要兜底迁移。

### 3. 配置数据库密码（不写进仓库）

`wsw-server/src/main/resources/application.yml` 中数据库密码来自环境变量：

```yaml
username: ${DB_USERNAME:root}
password: ${DB_PASSWORD:}
```

启动前设置：

- **IDEA**：Run → Edit Configurations → Environment variables 填 `DB_PASSWORD=你的密码`
- **Windows CMD**：`set DB_PASSWORD=你的密码`
- **PowerShell**：`$env:DB_PASSWORD="你的密码"`

JWT 签名密钥同理，使用环境变量 `WSW_JWT_SECRET`（32 位以上随机串）：

```powershell
$env:WSW_JWT_SECRET="换成你自己的随机串"
```

不设置也能跑：首次启动会自动生成一份随机密钥存到 `wsw-server/.wsw/jwt-secret`（已加入 `.gitignore`）。
但**部署到服务器时必须显式配置**，否则删掉 `.wsw` 目录会让所有用户掉线重新登录。

### 4. 启动后端

```bash
cd wsw-server
mvn spring-boot:run
```

看到 `Tomcat started on port 8080` 与演示数据播种提示即成功。

### 5. 启动前端

```bash
cd vue-wsw
npm install
npm run dev
```

打开 <http://localhost:5173>。

> 前端开发环境通过 Vite 代理把 `/api` 转发到 `http://localhost:8080`。
> **`VITE_USE_MOCK` 必须为 `false`**，否则页面会使用本地假数据。

### 6. 演示账号

| 账号 | 密码 | 角色 |
| --- | --- | --- |
| `admin` | `abc12345` | 超级管理员（审核 / 裁决 / 发币 / 配置） |
| `linxiaoman` | `abc12345` | 普通用户（已实名） |
| `chenyu` | `abc12345` | 普通用户（已实名） |
| `zhaolei` | `abc12345` | 普通用户（已实名） |

> 当前演示环境四个账号均已实名；如需演示未实名限制，可注册一个新账号，或在本地数据库中重置该账号的 `auth_status`。

## 七、测试

```bash
cd wsw-server

# 后端自动化测试（无需手动准备数据库）
mvn test

# 只跑某个测试类
mvn test -Dtest=TaskScorerTest
```

前端类型检查与构建：

```bash
cd vue-wsw
npx vue-tsc --noEmit
npm run build
```

当前测试覆盖算法白盒（任务打分、信誉计算、冲突检测、状态机、账本数学、多样性重排）、服务层（钱包、信誉刷新）和 API 契约检查，共 80 条。

## 八、生产部署

生产推荐「后端 jar + 前端静态文件 + Nginx 反向代理」：

### 1. 构建

```bash
# 后端
cd wsw-server
mvn -DskipTests package
# 产物：target/wsw-server.jar

# 前端
cd ../vue-wsw
npm ci
npm run build
# 产物：dist/
```

### 2. 配置环境变量

在服务器上创建后端环境文件，例如 `/opt/wsw/backend/.env`：

```bash
DB_USERNAME=wsw
DB_PASSWORD=替换为数据库密码
WSW_JWT_SECRET=替换为32位以上随机串
```

### 3. 启动后端

```bash
cd /opt/wsw/backend
java -Xms256m -Xmx768m -jar wsw-server.jar --server.port=8080
```

也可用 systemd 托管：

```ini
[Unit]
Description=wsw-server
After=network.target mysql.service

[Service]
User=wsw
WorkingDirectory=/opt/wsw/backend
EnvironmentFile=/opt/wsw/backend/.env
ExecStart=/usr/bin/java -Xms256m -Xmx768m -jar /opt/wsw/backend/wsw-server.jar --server.port=8080
Restart=on-failure

[Install]
WantedBy=multi-user.target
```

### 4. Nginx 反向代理

```nginx
server {
    listen 80;
    server_name _;

    root /opt/wsw/frontend;
    index index.html;

    client_max_body_size 12m;

    location /api/ {
        proxy_pass http://127.0.0.1:8080/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    }

    location /files/ {
        proxy_pass http://127.0.0.1:8080/files/;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

### 5. 数据库与上传文件

- 云端 MySQL 与本地是两套独立数据库；迁移需 `mysqldump` 导出后导入，不能只上传代码；
- `01-schema.sql` 包含 `DROP TABLE`，**不要直接对已有生产库执行**；
- `uploads/` 是运行期文件目录，迁移时要单独复制；
- 云安全组只开放 22 / 80 等必要端口，不要暴露 3306 和 8080。

## 九、核心设计

| 主题 | 做法 |
| --- | --- |
| 抢单并发 | `status='WAITING'` + `version` 守卫的原子 UPDATE，200 并发只成功一条 |
| 状态机 | 8 个任务状态 + 静态迁移表，非法迁移在 Java 层拒绝 |
| 钱包记账 | 原子条件更新；恒等式 `可用 − 欠款 = Σ流水.amount`；冻结额由任务状态镜像 |
| 信誉评分 | 90 天窗口 + 先验平滑（<5 单用先验、≥20 单用真实、中间线性混合），满分 120 |
| 推荐 | 六因子加权 + 多样性重排；冷启动单独公式 |
| 冲突检测 | 只读判定：时间重叠且独占 → BLOCK；地点相邻 → WARN |
| 幂等 | 请求头 `Idempotency-Key` + `idem_record` 唯一索引 |
| 定时兜底 | 每分钟扫描：到期任务退回报酬、超时未确认自动结算 |
| 前后端词汇 | 内核 8 态 ↔ 前端 6 态，统一在 `dto/TaskWire` 翻译 |
| 账号治理 | 注销账号独立 `DELETED` 状态；封禁 / 注销级联取消未结束任务并解冻 |

### 接口约定

- 统一响应：`{ "code": 0, "message": "ok", "data": ... }`，`code !== 0` 即业务失败；
- 未登录返回 HTTP 401，前端据此清凭证并跳转登录；
- 其余业务错误统一 HTTP 200 + 非 0 code；
- 写请求可带 `Idempotency-Key`，重复请求返回 40907。

## 十、文档索引

均在 `wsw-server/docs/`：

| 文件 | 内容 |
| --- | --- |
| `01-迭代四-任务与验收标准.md`（附表4） | 迭代三验收总结、迭代四任务到人、完成标准 |
| `02-附表5-测试用例设计与执行结果.md`（附表5） | 白盒 27 条 + 黑盒 12 条 + 联调缺陷 D-01~D-30 |
| `03-关键模块详细设计.md` | 状态机、抢单时序、记账口径、推荐公式 |
| `04-部署图与开发环境.md` | 部署图、环境清单、常见问题 |
| `05-接口清单.md` | 99 条基线接口清单（新增冻结对账接口以源码为准） |
| `06-迭代三回顾会议记录.md` | 增量演示记录、验收结论、遗留问题 |
| `07-迭代四-任务分工与答辩要点.md` | 分工、答辩脚本、预判问答 |
| `08-迭代四-五人分工（前端·后端·数据库）.md` | 按接口 / 页面 / 表统计的五人分工 |
| `09-迭代五-实名接单与违约金.md` | 实名接单、违约金、欠款只读等规则 |
| `10-会话交接说明.md` | 新对话交接背景与关键约定 |
| `需求分析/` | 迭代一~三需求文档、UML 图、任务书 |
| `docx/` | 附表 4 / 附表 5 / 会议记录的可提交 Word 版 |

## 十一、已知限制

1. 屋币是平台内虚拟货币，**不可充值、提现、转让**，也不对接真实支付。
2. 文件访问目前是静态直出（`/files/upload/**`），上线前应改为带鉴权的下载接口。
3. 忘记密码走「登录名 + 手机号」校验，未接短信服务。
4. 评价字段已落库，但「好评率」展示本轮下线，留待下一迭代。
5. 当前为课程演示单机部署（2 核 2G ECS），未做高可用、自动备份、压力测试和跨天时序自动化测试。

## 十二、常见问题

| 现象 | 原因 / 解决 |
| --- | --- |
| 启动报 `Access denied for user 'root'` | 没设 `DB_PASSWORD`，或密码错误 |
| 启动报 `Unknown database 'wsw'` | 没有导入 `sql/01-schema.sql` |
| 启动报 `No compiler is provided in this environment` | 当前是 JRE，设置 `JAVA_HOME` 指向 JDK 17 |
| 登录成功但页面数据是假的 | `VITE_USE_MOCK` 还是 `true`，改成 `false` 并重启 dev server |
| 前端 404「页面不存在」 | 后端没启动，或 `VITE_API_BASE_URL` 指错 |
| 上传图片报「服务器开小差了」 | 文件超过 8MB，或后端没有重启 |
| 端口被占用 | 改后端 `server.port`；Vite 会自动换前端端口 |
| 云端页面打不开 | 检查 ECS 是否运行、安全组是否放行 80、Nginx 与 `wsw` 服务是否 active |
