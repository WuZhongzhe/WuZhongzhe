# 学伴 StudyMate · 智能学业助手

面向大学生的智能学业助手。用自然语言说出学习目标和截止日期，智能体自动把它拆成逐日可执行的计划，
并帮你管理课表、任务与 DDL。beta 阶段把数据从本地 JSON 迁到 SQLite 关系表，
加入了账户系统、自动会话名、工具轨迹回看与今日计划项的一键完成和顺延。

- 语言：Java 11，标准库 + `lib/` 下的 SQLite JDBC 驱动
- 存储：SQLite 关系表，9 张表按账户隔离，旧 JSON 首次启动自动迁移并保留备份
- 智能体：DeepSeek（模型 `deepseek-flash`），兼容 OpenAI Chat Completions 协议
- 界面：原生 HTML/CSS/JS 单页应用，左侧对话与会话、右侧今日数据面板
- 协议：内置 MCP（JSON-RPC 2.0）服务端，18 个工具可被外部智能体复用
- 测试：`tests/run-tests.bat` 纯 Java 断言跑器，52 项关键模块测试；运行后窗口保持打开，完整输出同时写入 `test-output.txt`

## 快速开始

### Windows

双击 `build.bat` 编译，再双击 `run.bat` 运行。接入真实模型需在命令行里先设密钥：

```bat
cd /d D:\your-path\study-mate
set "DEEPSEEK_API_KEY=sk-xxxxxx"
run.bat
```

### macOS / Linux

```bash
./build.sh
export DEEPSEEK_API_KEY=sk-xxxxxx
./run.sh
```

浏览器打开 <http://localhost:8080>。首次启动会在工作区创建 `studymate.db`。
不注册账户也能用，此时数据落在 `guest` 账户下；注册后各账户的课表、任务、计划与会话互不相通。

> Windows 注意：需要 JDK 11 或更高版本；`set` 只在当前窗口有效，
> 且要写成 `set "DEEPSEEK_API_KEY=sk-xxxxxx"`（引号在外侧），否则会报 401。
> `lib/` 下三个 jar 必须和源码目录一起保留，build 与 run 脚本已把它们加入 classpath。

## 自动化测试

```bat
tests\run-tests.bat
```

```bash
bash tests/run-tests.sh
```

跑器不引入 JUnit，覆盖关系模式建表、账户注册与隔离、日期解析、计划拆解、
今日项完成与顺延、会话命名、消息与轨迹落盘、12 节时间表换算、路径越权、异常兜底、MCP 清单与重启持久化，
输出每项 `[PASS]` 或 `[FAIL]` 并在有失败时返回非零退出码。

## 目录结构

```
study-mate/
├── src/com/team/studymate/
│   ├── Main.java                启动入口
│   ├── core/                    决策循环、会话记忆、会话命名、配置
│   ├── llm/                     模型客户端（真实模型 + 离线规则引擎）
│   ├── model/                   Course / Task / StudyPlan
│   ├── store/                   Database（SQLite）与 StudyData
│   ├── planner/PlanGenerator    计划自动拆解算法
│   ├── tools/                   18 个业务工具
│   ├── mcp/McpServer            MCP JSON-RPC 服务端
│   ├── web/ApiServer            REST 接口与静态资源
│   └── util/                    JSON 解析、HTTP 封装
├── web/                         前端页面、脚本、样式与 logo.svg
├── tests/TestRunner.java        纯 Java 自动化测试
├── lib/                         SQLite JDBC 与日志门面，共 3 个 jar
├── docs/                        需求文档、博客、演讲稿、界面截图
└── build.bat run.bat build.sh run.sh package.bat
```

## 环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `AGENT_API_KEY` / `DEEPSEEK_API_KEY` | 空 | 模型密钥，为空则进入离线演示模式 |
| `AGENT_BASE_URL` | `https://api.deepseek.com` | 兼容 OpenAI 协议的服务地址 |
| `AGENT_MODEL` | `deepseek-flash` | 模型名称 |
| `AGENT_PORT` | `8080` | HTTP 服务端口 |
| `AGENT_WORKSPACE` | `workspace` | 工作区目录，放数据库与导出报告 |
| `AGENT_DB` | `workspace/studymate.db` | 可指定 SQLite 文件位置 |
| `AGENT_MAX_ROUNDS` | `5` | 单次对话最多工具轮数 |
| `AGENT_MEMORY` | `20` | 送入模型的上下文消息条数上限 |
| `AGENT_NO_BROWSER` | 空 | 设为 `1` 时启动后不自动打开浏览器 |

启动后会自动在系统默认浏览器中打开首页；无图形环境下自动跳过，不影响服务运行。

## 主要接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/auth/register` `/api/auth/login` | 注册与登录，返回凭证 |
| GET | `/api/auth/me` | 当前账户 |
| POST | `/api/chat` | 对话，入参 `{conversationId, message}`，附带自动会话名与工具轨迹 |
| GET | `/api/board` | 一次性返回课表、任务与计划 |
| GET | `/api/conversations` `/api/conversations/search` | 带标题的会话列表与搜索 |
| GET | `/api/history` | 还原消息与工具轨迹 |
| POST | `/api/plans/item` | 今日项完成、取消完成、顺延与改内容 |
| POST | `/api/courses/update` `/api/courses/delete` | 课程修改与删除 |
| GET | `/api/tools` | 工具清单与当前模型 |
| POST | `/mcp` | MCP JSON-RPC 端点 |

## 公网访问

现场演示一律用 `http://localhost:8080`，公网地址只用于课后检查。
`cloudflared tunnel --url` 属于免账号 Quick 模式，可能返回 429，且地址每次重启都会变，
不适合写进博客作为长期链接。需要稳定地址时用命名隧道或国内平台的固定二级域名，
把地址填进博客并注明验证方式。服务只发起出站连接，不需要公网 IP，也不用放行入站端口。
前端请求均为相对路径，切换访问地址不需要改代码。

隧道只解决可达性，不等于访问控制。演示版已支持账户注册，但公开链接仍建议加白名单或只在检查期间开启，演示数据不要放真实个人信息。

## 离线模式

未配置 API Key 时进入离线模式：按关键词识别意图，**工具仍然真实执行**（真的写数据、真的拆解计划），
便于无网络环境演示与自动化测试。说「周三第一二节有数据结构」这类节次时，除非句子里已给出明确 HH:mm 时间段，否则按学校 12 节时间表换算：取首节开始、末节结束，第一二节即 08:30-10:05。
