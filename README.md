# 开桌 TableFlow

TableFlow 提供迎宾工作台、手机号码票和叫号大屏。Vue 前端由 Spring Boot 同源提供，MyBatis 将队列和桌况保存在 MySQL。需求、范围与验收场景见 [需求文档](./需求文档.md)。

## 启动后端

运行打包应用需要 JDK 21 或更高版本与本机 MySQL 8.0。从源码构建前端还需要 Node.js 22.12 或更高版本。用 MySQL 管理账号为项目准备一个独立数据库和应用账号，先将示例中的密码替换为自己设置的值。

```sql
CREATE DATABASE tableflow CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'tableflow'@'127.0.0.1' IDENTIFIED BY 'REPLACE_WITH_YOUR_PASSWORD';
GRANT ALL PRIVILEGES ON tableflow.* TO 'tableflow'@'127.0.0.1';
```

从源码构建时，在项目目录打开 PowerShell 7。前端构建产物由 Maven 一起打进 JAR。

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run build
Set-Location ../backend
./mvnw.cmd clean package
```

在 `backend` 目录启动打包应用。

```powershell
$env:TABLEFLOW_DB_PASSWORD = Read-Host '输入 TableFlow 数据库账号密码' -MaskInput
java -jar target/tableflow-backend-0.1.0-SNAPSHOT.jar
```

第一次启动由 Flyway 创建业务表并写入 20 张默认餐桌。数据库连接地址、用户名和服务端口可分别通过 `TABLEFLOW_DB_URL`、`TABLEFLOW_DB_USER`、`TABLEFLOW_PORT` 覆盖。默认连接 `jdbc:mysql://127.0.0.1:3306/tableflow`，用户名是 `tableflow`。叫号保留期可通过 `TABLEFLOW_HOLD_SECONDS` 设置，默认 180 秒。

| 页面 | 本机地址 |
| --- | --- |
| 迎宾工作台 | [127.0.0.1:8080](http://127.0.0.1:8080/) |
| 顾客取号 | [127.0.0.1:8080/customer](http://127.0.0.1:8080/customer) |
| 手机候位进度 | [127.0.0.1:8080/progress](http://127.0.0.1:8080/progress) |
| 叫号大屏 | [127.0.0.1:8080/screen](http://127.0.0.1:8080/screen) |
| 经营统计 | [127.0.0.1:8080/statistics](http://127.0.0.1:8080/statistics) |
| 演示控制 | [127.0.0.1:8080/demo](http://127.0.0.1:8080/demo) |

### 手机扫码联动

在启动 JAR 前设置 `$env:TABLEFLOW_BIND_ADDRESS = '0.0.0.0'`，手机与电脑连接同一可互访的局域网。大屏会用电脑的局域网地址生成查号二维码。装有多个网卡或 VPN 时，可额外设置 `$env:TABLEFLOW_PUBLIC_ORIGIN = 'http://电脑局域网IP:8080'`，将其中地址和端口换成手机实际能访问的地址。迎宾工作台在服务所在电脑通过 `127.0.0.1` 打开。

- **扫大屏**打开公开候位进度，看 A～D 类各有几组候位、哪些号码正在叫号。点击「取号 / 查看本机号码」进入取号页，同一个手机浏览器可以找回它先前自助取的号。
- **扫小票**直接打开某一组的只读进度。自助取号后展开「手机扫码查号」，或者由前台选中候位或已叫号的号码，点「查号小票」。另一部手机扫描小票也能看到这组前面还有几组、是否被叫到、桌号和剩余保留时间。前台换号后，原二维码会跟到新号。
- 手机取号后，工作台实时出现候位顾客。选桌叫号会同步给手机和大屏。断线重连后，浏览器重新读取当前状态。只能通过持有取号凭证的原浏览器或工作台改需求、取消排队。

### 启动答辩场景

为演示模式准备独立数据库。以下语句沿用前面创建的应用账号。

```sql
CREATE DATABASE tableflow_demo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
GRANT ALL PRIVILEGES ON tableflow_demo.* TO 'tableflow'@'127.0.0.1';
```

在 `backend` 目录打开单独的 PowerShell 窗口，设置以下环境变量后启动。只用电脑上的三个浏览器窗口时，可以省略监听局域网的一行。AI 在点击「识别需求」或「生成分析」时调用，密钥也可留空以演示手动流程。

```powershell
$env:TABLEFLOW_DEMO_MODE = 'true'
$env:TABLEFLOW_DB_URL = 'jdbc:mysql://127.0.0.1:3306/tableflow_demo'
$env:TABLEFLOW_DB_PASSWORD = Read-Host '输入 TableFlow 数据库账号密码' -MaskInput
$env:TABLEFLOW_BIND_ADDRESS = '0.0.0.0'
$env:DEEPSEEK_API_KEY = Read-Host '输入 DeepSeek API Key' -MaskInput
java -jar target/tableflow-backend-0.1.0-SNAPSHOT.jar
```

1. 打开「演示控制」，选择「答辩主线」，点击载入并确认。场景暂停在门店时间 18:20，手机选 5 人取号可拿到 C006。
2. 在工作台选中 C006，展开「AI 迎宾助手」，输入「我们一共五个人，推着婴儿车，最好靠窗。」核对草稿后保存，婴儿车显示为备注。C01 仍可直接安排。
3. 也可以先清台 C02，靠窗的 C02 会成为首选。选择后叫号，大屏、手机和工作台同步。大屏可手动开启语音，播报依赖浏览器可用的中文语音。
4. 确认入座，再登记离店和清台。也可载入「晚餐高峰」，点平面图上方「合桌」，自由选择两张或更多空桌，选择一个候位号码后点「确认合桌」。叫号时整组同时保留，取消或过号后立即拆分。
5. 在工作台点击用餐中的任一成员桌。部分顾客离席时，在右侧点「单独拆桌」，勾选已空出的桌位并确认。剩余桌继续使用同一号码和用餐计时，只剩一桌时自动改为普通用餐桌。整组顾客离席且完成清理后，点「一键拆桌」并确认，释放组内剩余的所有桌位。已登记离店的组也可从任一待清台成员桌进入「一键拆桌」。

重置只允许在演示模式中执行，并且会清除当前演示库的业务数据。默认模型为 `deepseek-flash`，可通过 `DEEPSEEK_MODEL` 更新其 API 调用名。经营统计按实际入座人数、候位时长和分时取号计算。顾客等待区间只有在近 30 天积累至少五条同类桌位周转样本时才显示。

模拟顾客的来源由后端记录。升级旧库时，已有的候位号码保留并由迎宾员继续处理。要继续演示自动入座，可在「演示控制」生成新的模拟顾客。

## 在空库中跑一轮

在另一个 PowerShell 窗口执行下面的操作。请求编号以 `Idempotency-Key` 发送，每次新操作新建一个 UUID，网络重试沿用原来请求的 UUID 与请求内容。

```powershell
$base = 'http://127.0.0.1:8080'

function Invoke-TableFlowPost {
    param([string]$Path, [hashtable]$Body)

    $request = @{
        Uri = "$base$Path"
        Method = 'Post'
        Headers = @{ 'Idempotency-Key' = [guid]::NewGuid().ToString() }
    }
    if ($null -ne $Body) {
        $request.ContentType = 'application/json'
        $request.Body = ConvertTo-Json -InputObject $Body -Depth 5
    }
    Invoke-RestMethod @request
}

$issued = Invoke-TableFlowPost '/api/staff/tickets' @{
    partySize = 5
    note = '需要婴儿车空间'
    preferred = @('WINDOW')
}
$ticket = "/api/staff/tickets/$($issued.ticket.id)"
$options = Invoke-RestMethod -Uri "$base$ticket/table-options"
$code = $options.recommended[0].table.code

Invoke-TableFlowPost "$ticket/call" @{ tableCode = $code }
Invoke-TableFlowPost "$ticket/seat"
Invoke-TableFlowPost "$ticket/depart"
Invoke-TableFlowPost "/api/staff/tables/$code/clean"
```

初始数据下推荐 C02，桌位依次显示 `RESERVED`、`OCCUPIED`、`CLEANING`、`AVAILABLE`。票状态由 `WAITING` 经过 `CALLED`、`DINING` 到 `COMPLETED`。

## HTTP 接口

| 用途 | 方法和路径 | 请求体或行为 |
| --- | --- | --- |
| 迎宾工作台数据 | `GET /api/staff/board` | 布局、桌况、候位、用餐记录和服务器时间 |
| 前台取号 | `POST /api/staff/tickets` | `partySize` 必填，可填写 `preferred` 和 `note` |
| 顾客取号 | `POST /api/tickets` | 同前台取号，记录同一条队列 |
| 查前台号码 | `GET /api/staff/tickets/{id}` | 使用取号返回的内部 ID |
| 查或改个人号码 | `GET /api/tickets/{id}`、`PATCH /api/tickets/{id}` | `Authorization: Bearer <accessToken>` |
| 查新号码 | `GET /api/tickets/{id}/replacement` | 前台代为换号后，用原凭证领取新号码和凭证 |
| 前台改需求 | `PATCH /api/staff/tickets/{id}` | 提交完整的可编辑表单。跨类别时加 `confirmCategoryChange: true` 可取消旧票、生成新票 |
| 查可选餐桌 | `GET /api/staff/tickets/{id}/table-options` | 前三推荐、各桌可用性、原因和偏好命中情况 |
| 叫号与重呼 | `POST /api/staff/tickets/{id}/call`、`POST /api/staff/tickets/{id}/recall` | 叫号传 `{"tableCode":"C02"}`，重呼沿用原保留期 |
| 确认入座 | `POST /api/staff/tickets/{id}/seat` | 已叫号可省略请求体。候位顾客直接坐下时传 `tableCode` |
| 未取号直接入座 | `POST /api/staff/tickets/direct-seat` | `{"ticket":{"partySize":5},"tableCode":"C02"}`，仍按队列顺序校验 |
| 取消与离店 | `POST /api/staff/tickets/{id}/{action}` | 操作为 `cancel` 或 `depart`。顾客也可带本人凭证调用 `POST /api/tickets/{id}/cancel` |
| 过号后重新取号 | `POST /api/staff/tickets/{id}/requeue` | 保留原需求，排在队尾 |
| 清台和启停桌位 | `POST /api/staff/tables/{code}/{action}` | 操作为 `clean`、`enable`、`disable` |
| 叫号大屏数据 | `GET /api/screen` | 公开呼叫信息、各类候位组数和服务器时间 |
| 状态更新 | `GET /api/events` | SSE 发送刷新提示，连接建立、事务提交及重连后按需读取当前状态 |
| 合桌与换桌 | `POST /api/staff/tickets/{id}/merge-call`、`POST /api/staff/tickets/{id}/move` | 合桌传两张或更多空闲桌的 `tableCodes`，换桌传 `tableCode` |
| 单独拆桌 | `POST /api/staff/merge-groups/{id}/split-tables` | 从工作台快照 `mergeGroups` 读取组 ID，传入要释放的 `tableCodes`，返回继续用餐的号码。至少保留一张餐桌 |
| 一键拆桌 | `POST /api/staff/merge-groups/{id}/split-all` | 释放用餐中或待清台组的当前成员，用餐中的组同时登记离店。成功返回 `204` |
| 小票查号 | `GET /api/staff/tickets/{id}/tracking`、`GET /api/progress/{id}` | 前台生成只读凭证，扫码页用它查询本票进度 |
| 等待估算 | `GET /api/tickets/{id}/estimate` | 须有本人凭证。采样不足时只显示候位组数 |
| AI 迎宾 | `POST /api/staff/ai/requirements` | 顾客原话和当前结构化需求，返回供确认的草稿 |
| 经营统计与分析 | `GET /api/staff/statistics`、`POST /api/staff/statistics/analysis` | 可选门店日期，分析仅发送汇总数据和问题 |
| 二维码地址 | `GET /api/public-config` | 返回 `customerUrl`，仅监听本机且未配置可访问地址时返回 `null` |

需求或偏好数组可选值为 `WINDOW`、`QUIET`、`NEAR_ENTRANCE`、`AWAY_FROM_ENTRANCE`、`CHILD_CHAIR`、`STROLLER_SPACE`。取号、修改需求和重新取号返回 `{ticket, accessToken}`。跨类别变更后使用新票的 ID 和访问凭证。所有写操作需要幂等键。冲突使用 HTTP 409 及 `code`、`message`、`details`，工作台可重新获取桌况和队列。

## 测试与打包

在 `backend` 目录运行 `./mvnw.cmd verify`。启用真实 MySQL 测试时，单独创建名为 `tableflow_it` 的测试库，使用对该库有权限的账号。每条集成测试会重置该库中的测试记录，方便独立复现。

```powershell
$env:TABLEFLOW_IT_DB_URL = 'jdbc:mysql://127.0.0.1:3306/tableflow_it'
$env:TABLEFLOW_IT_DB_USER = 'tableflow_it'
$env:TABLEFLOW_IT_DB_PASSWORD = Read-Host '输入测试数据库账号密码' -MaskInput
./mvnw.cmd verify
```

构建成功后，可在同一套数据库环境变量下运行 `java -jar target/tableflow-backend-0.1.0-SNAPSHOT.jar`。

浏览器联动测试需要本机 Chrome、一个初始空白的临时数据库，以及用局域网模式启动的完整应用。测试会写入取号和桌位状态，每次运行前换用空白测试库。以下命令在 `frontend` 目录执行。

```powershell
$env:TABLEFLOW_E2E = '1'
$env:TABLEFLOW_E2E_ORIGIN = 'http://127.0.0.1:8080'
npm.cmd run test:e2e
```

演示流程测试在独立演示应用上运行，改用 `TABLEFLOW_E2E_DEMO=1` 执行 `npm.cmd run test:e2e -- demo-flow.spec.ts`。真实云端的答辩链路测试使用 `TABLEFLOW_E2E_CLOUD=1` 执行 `npm.cmd run test:e2e -- classroom-live.spec.ts`，会实际调用 DeepSeek 并在结束后恢复课堂场景。
