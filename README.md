<div align="center">

**智能 AI 面试官平台** - 基于大语言模型的简历分析、模拟面试和 RAG 知识库系统

[![Java](https://img.shields.io/badge/Java-25-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1-green?logo=springboot)](https://spring.io/projects/spring-boot)
[![React](https://img.shields.io/badge/React-18.3-blue?logo=react)](https://react.dev/)
[![TypeScript](https://img.shields.io/badge/TypeScript-5.6-blue?logo=typescript)](https://www.typescriptlang.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-pgvector-336791?logo=postgresql)](https://www.postgresql.org/)


</div>


---

## 项目介绍

InterviewGuide 是一个面向企业智能招聘闭环的 AI 招聘与面试评估平台，打通「HR 发布岗位 → 候选人邮箱验证上传简历 → AI 自动初筛 → 在线文字/语音 AI 面试 → AI 自动综合审核 → HR 后台人工复审 → 邮件与 `.ics` 日历邀约线下面试」全链路，同时集成知识库 RAG、题库生成与多模型管理能力。

## 系统架构

![系统架构图](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/interview-guide-architecture-diagram.png)

## 配套教程

本项目承诺**完整功能免费开源**，也不会做所谓的 Pro 版或“付费解锁核心功能”之类的设计。

如果你想学习这个项目，或者希望把它作为个人项目经历 / 毕设选题，我也整理了一套相对细致的教程：从基础设施搭建、核心业务实现，到最后如何在面试中讲清楚思路与亮点，尽量把容易卡住的地方讲透。

如果你确实需要更系统的辅导，可以点这里了解详情（**教程为付费内容**，主要是想覆盖一些时间成本，望理解，感谢支持）：[《SpringAI 智能面试平台+RAG 知识库》](https://javaguide.cn/zhuanlan/interview-guide.html)。

## 技术栈

### 后端技术

| 技术                  | 版本  | 说明                          |
| --------------------- | ----- | ----------------------------- |
| Spring Boot           | 4.1.0 | 应用框架                      |
| Java                  | 25    | 开发语言（虚拟线程）          |
| Spring AI             | 2.0.0 | AI 集成框架、OpenAI 兼容模型接入 |
| Spring AI Agent Utils | 0.10.0 | Skill 资源加载、Advisor 能力扩展 |
| PostgreSQL + pgvector | 14+   | 关系数据库 + 向量存储（Compose 默认 PG16） |
| Redis + Redisson      | 6+ / 4.0.0 | 缓存 + 消息队列（Stream） |
| Apache Tika           | 2.9.2 | 文档解析                      |
| iText 8               | 8.0.5 | PDF 导出                      |
| MapStruct             | 1.6.3 | 对象映射                      |
| SpringDoc OpenAPI     | 3.0.2 | API 接口文档                  |
| DashScope SDK         | 2.22.7 | 语音识别/合成（Qwen3 ASR/TTS）|
| AWS S3 SDK            | 2.29.51 | S3 兼容对象存储（MinIO/RustFS）|
| WebSocket             | -     | 语音面试实时双向通信          |
| Gradle                | 9.6.1 | 构建工具                      |

技术选型常见问题解答：

1. 数据存储为什么选择 PostgreSQL + pgvector？PG 的向量数据存储功能够用了，精简架构，不想引入太多组件。
2. 为什么引入 Redis？
   - Redis 替代 `ConcurrentHashMap` 实现面试会话的缓存。
   - 基于 Redis Stream 实现简历分析、知识库向量化等场景的异步（还能解耦，分析和向量化可以使用其他编程语言来做）。不使用 [Kafka](https://javaguide.cn/high-performance/message-queue/kafka-questions-01.html) 这类成熟的消息队列，也是不想引入太多组件。
3. 构建工具为什么选择 Gradle？个人更喜欢用 Gradle，也写过相关的文章：[Gradle核心概念总结](https://javaguide.cn/tools/gradle/gradle-core-concepts.html)。

### 前端技术

| 技术              | 版本  | 说明           |
| ----------------- | ----- | -------------- |
| React             | 18.3  | UI 框架        |
| TypeScript        | 5.6   | 开发语言       |
| Vite              | 5.4   | 构建工具       |
| Tailwind CSS      | 4.1   | 样式框架       |
| React Router      | 7.11  | 路由管理       |
| Framer Motion     | 12.23 | 动画库         |
| Recharts          | 3.6   | 图表库         |
| Lucide React      | 0.468 | 图标库         |
| React Big Calendar| 1.19  | 面试日历组件   |
| React Virtuoso    | 4.18  | RAG 聊天虚拟列表 |
| pnpm              | 10.26 | 前端包管理器   |

## 功能特性

### 企业智能招聘闭环模块

- **定向邮箱邀请、批量上传简历图片识别邀请与投递设置（`/admin/invitations`）**：后台支持 HR 直接填写单个/批量候选人邮箱，或**批量上传多张简历截图/照片（拖拽、多选或 `Ctrl+V` 粘贴截图，支持 PNG/JPG/WEBP/GIF/BMP）由多模态 AI 自动识别图片中的候选人姓名、电子邮箱地址与所在城市/联系地址**，在线预览原图、核对修改或补填邮箱后，一键将携带每位候选人独立称呼的面试邀请邮件直接投递至候选人邮箱（支持「免 AI 初筛直通面试」、重发续期与撤销邀请）；后台实时统计并展示每位受邀候选人**是否参加面试**（`已参加 · 已完成面试` / `已参加 · 答题进行中` / `未参加 · 待开考` / `未参加 · 尚未投递简历` 等）及各环节得分。
- **开放简历投递**：管理员或 HR 可在「面试邀请管理」切换所有在招岗位的投递方式。开启后验证邮箱即可投递；关闭后仅限收到对应岗位邀请的邮箱新投递，不影响已有投递的后续流程。首次保存前沿用 `APP_RECRUITMENT_INVITE_ONLY`（默认 `true`，仅限受邀），保存后以数据库为准。
- **候选人门户（`/careers`）与前置诚信双确认**：候选人无需注册密码，通过邮箱验证码（OTP）即可登录投递简历、实时跟踪进度与参加面试；在**提交/重提简历前**提供醒目警示框与二次确认弹窗（提前告知**请勿乱提交简历、提交简历仅有两次机会、简历不允许造假否则直接不通过**，AI 综合决策发现简历虚构造假直接判 `REJECT`），在**在线笔试与面试答题前**同样提供醒目警示与二次确认（明确告知**答题时禁止搜题、后台会有提交审查**）。
- **默认入口即面试者门户 + 手机端适配 + AI 等待提示与小游戏**：访问根路径 `/`（及未知路径）默认进入面试者门户 `/careers`，HR 后台改由 `/admin`（或 `/admin/login`）访问；面试者端全部页面适配手机（紧凑顶栏、安全区、整行按钮、≥44px 触控选项、16px 输入防 iOS 缩放、作答框吸底）；上传解析简历、AI 初筛、生成笔试/面试题、判分与综合评估等 AI 等待环节展示已等待时长、预计耗时、轮播面试小贴士与可选「记忆翻牌」小游戏，「我的投递」在 AI 处理中自动静默刷新进度，且 AI 出题等待时间不计入作答时长。
- **投递时选择前后端技术方向（偏向前端 / 偏向后端）与自选定位、考前特长补充**：候选人在投递简历（及初筛未通过修改重提简历）时可直接选择**偏向前端（`FRONTEND`）**或**偏向后端（`BACKEND`）**，后续 AI 简历初筛、在线笔试出题、文字/语音面试出题（含预设前后端 Skill 自动对齐与考察分类过滤）及综合评估全链路均按该方向执行，**进入答题环节时只读展示投递时已选方向，无需重复选择**；同时候选人可自主选择应聘定位（初级 `junior` / 中级 `mid` / 高级 `senior`，默认继承岗位建议难度），并在答题前选填**有无 AI 相关经验**及**其他个人特长与技术亮点**（面试前自动回显笔试前已填内容并允许补充修改），HR 可在投递列表与详情页直观查看。
- **双模自选在线面试**：招聘岗位支持配置 `TEXT`（文字）、`VOICE`（语音）或 `BOTH`（默认，由候选人在开考时自主选择文字或实时语音模式），候选人答题过程中严格脱敏参考答案与评分标准，并内置低打扰防作弊能力（见下条）。
- **AI 在线笔试（选择题 / 填空题，手动点击确认防误交）**：岗位可按需启用独立笔试环节（置于 AI 面试之前，文字 / 语音两种面试模式均适用，无需维护题库）；AI 根据岗位 JD、候选人所选前后端方向与定位实时生成单选题、多选题与单空填空题，并随机打乱选项顺序防止串题；笔试**仅支持候选人手动点击「提交笔试」按钮并在确认弹窗二次确认后提交**（系统不会自动交卷或因回车误触交卷，避免误提交）；客观题精确判分（多选全对得分），填空题采用「规范化规则匹配 + AI 语义等价判分（异常自动回退）」双阶段判分，最终综合分按岗位配置的权重（默认笔试 30% + 面试 70%）自动合成并参与通过线决策。
- **提交后未通过原因与错题 / 未达标题目解析透明反馈**：候选人交卷后若最终评估未通过（`AI_REJECTED` / `HR_REJECTED`），可在交卷完成页及 `/careers/me`「我的投递」查看安全脱敏的**未通过原因**（综合分/笔试分/面试分概览、AI 评估总结与主要差距点，绝不外泄 HR 内部审核评语 `hrComment`）以及**没通过的题目解析**（笔试错题/未答题的标准答案与解析 + 文字/语音面试未达标题目的失分原因点评、核心要点与参考解析）。
- **低打扰防作弊与实际粘贴文本后台审查（无摄像头、无强制全屏）**：以“前置告知 + 无感采集 + 事后提交审查”为原则——记录离开页面**时长**（< 5 秒不计分）、复制题目、窗口明显缩小 / 扩展显示器、简答题逐题作答遥测，以及**候选人在笔试填空、文字面试、语音作答框中每次粘贴的实际文本内容（`pastedText`）**；语音作答必须真实识别到语音才能提交，提交文本相对识别结果被大幅改写会记录 `VOICE_TEXT_EDITED`；题干禁止选中复制、页面叠加极淡“姓名 · 投递编号”水印、离开超 30 秒返回时轻提示（每场最多 2 次，岗位可关闭）。HR 在后台投递详情页不再只看抽象的粘贴次数，而是直接查看**每次粘贴的完整原始文本内容、对应题号、发生环节与时间**，结合 `ProctorRiskCalculator` 0-100 风险分与逐题作答行为表进行精准审查。
- **AI 自动初筛（默认 60 分 + 1 次简历修改机会）与语音面试简历真实性核验**：默认开启 AI 简历初筛（默认分数线 **60 分**，结合候选人自选初级/中级/高级定位差异化评估）；首次初筛未通过时，求职者可在 `/careers/me`「我的投递」及结果通知邮件中查看脱敏的具体未通过原因与主要差距，并享有 **1 次修改完善并重新上传简历** 的重筛机会（由 `APP_RECRUITMENT_MAX_RESUME_REVISIONS` 控制，默认 `1`，总计最多 2 次提交简历机会）；进入后续实时语音面试后，AI 面试官从开场起即直接点名候选人简历中的具体项目、模块与量化成果进行深度追问（至少一半问题紧扣简历原文细节），并在统一面试评估与 AI 综合复审中将口述作答与简历原文交叉核验，若发现简历造假或核心经历完全虚构则直接淘汰不通过。
- **HR 审核工作台与角色权限（`/admin/login`）**：内置 `ADMIN`（管理员）、`HR`（招聘专员）、`INTERVIEWER`（面试官只读）三角色权限隔离；审核工作台集中展示 AI 初筛结论、候选人考前特长与 AI 经验、面试评分报告、语音对话记录、简历原文下载、实际粘贴内容文本与提交审查监控、人工通过/淘汰与批量审批，并提供 6 阶段招聘漏斗看板。
- **后台可视化双通道邮件与 `.ics` 日历邀约（`/admin/mail`）**：支持标准 **SMTP 发件服务器** 与 **企业微信邮件 API**（`/cgi-bin/exmail/app/compose_send`）双通道切换（SMTP 密码与企业微信 Secret 均采用 AES-GCM 加密存储，支持查询应用分配的主发信邮箱）、在线编辑邮件模板（含定向面试邀请模板 `CANDIDATE_INVITATION`）、查看发件箱投递日志与失败重发；HR 安排线下面试后自动发送携带 RFC 5545 `.ics` 日历邀请附件的邮件，同步写入后台面试日程。

- **线下面试预填**：管理员在「系统设置 → 线下面试」保存全公司共用的每周时段、地点、面试官、时长、轮次和备注。HR 审核通过后首次安排时，默认选中最近的未来时段，可临时修改后再发送。已邀约人员改期时保留原安排。
- **企业微信群招聘通知（默认关闭）**：管理员在「邮件设置 → 企微通知」保存群机器人 Webhook 后即可发送测试通知。可分别订阅简历投递与重提、在线面试交卷与线下面试确认或改期申请、候选人回复招聘邮件。群内只推送招聘摘要，不发送简历或邮件正文。回复提醒优先复用已保存的企业微信邮件 API，无需另填授权码；其他收件箱仍可使用 IMAPS，详见[部署指南](./DEPLOY.md#企微通知可选)。

### 简历管理模块

- **多格式解析**：支持 PDF、DOCX、DOC、TXT 等多种简历格式。
- **异步处理流**：基于 Redis Stream 实现异步简历分析，支持实时查看处理进度（待分析/分析中/已完成/失败）。
- **稳定性保障**：内置分析失败自动重试机制（最多 3 次）与基于内容哈希的重复检测。
- **分析报告导出**：支持将 AI 分析结果一键导出为结构化的 PDF 简历分析报告。

### 模拟面试模块

- **Skill 驱动出题**：内置 10+ 面试方向（Java 后端、阿里/字节/腾讯专项、前端、Python、算法、系统设计、测开、AI Agent 等），每个方向由 `SKILL.md` 定义考察范围、难度分布和参考知识库。
- **历史题目去重**：出题时自动排除已有会话中问过的题目，避免重复考察。
- **面试阶段时长联动**：总时长滑块拖动后，各阶段（自我介绍、技术考察、项目深挖、反问环节）按时比自动分配。
- **智能追问流**：支持配置多轮智能追问（默认 1 条），模拟多轮问答场景。
- **统一评估架构**：文字面试和语音面试共用同一套评估引擎（分批评估 + 结构化输出 + 二次汇总 + 降级兜底），评估结果可对比。
- **报告一键导出**：支持异步生成并导出详细的 PDF 模拟面试评估报告。
- **面试中心入口**：面试中心页整合文字面试和语音面试入口，支持继续面试和重新面试。

### 面试安排模块

- **邀请解析**：规则 + AI 双引擎，支持飞书/腾讯会议/Zoom 格式，自动提取公司、岗位、时间、会议链接
- **日历管理**：日/周/月视图 + 拖拽调整 + 列表视图
- **状态流转**：定时任务自动过期，手动标记待面试/已完成/已取消
- **面试提醒**：可配置提醒，避免错过面试

### 语音面试模块

实时语音对话面试，WebSocket + 千问3 语音模型（ASR/TTS/LLM 统一 API Key）：

- **实时流式对话**：句子级并发 TTS，边生成边合成边播放，首包延迟 200ms
- **服务端 VAD**：自动断句，实时字幕（含中间结果）
- **回声防护 + 手动提交**：避免 AI 语音被误录入
- **多轮上下文记忆 + 暂停/恢复**：超时自动暂停
- **Micrometer 埋点**：TTS/ASR 延迟、会话时长等指标

> **已知问题**：端到端延迟偏高（服务端音频中转）、无耳机时回声泄漏、TTS 音色单一、弱网音频断续。后续计划探索 WebRTC、客户端 VAD 降噪、端到端语音模型等方案。

### 知识库管理模块

- **文档智能处理**：支持 PDF、DOCX、Markdown 等多种格式文档的自动上传、分块与异步向量化。
- **RAG 检索增强**：集成 pgvector，通过查询改写、相似度阈值和 TopK 策略提升 AI 问答的准确性与专业度。
- **流式响应交互**：基于 SSE（Server-Sent Events）技术实现打字机式流式响应。
- **智能问答对话**：支持会话管理、置顶、多知识库关联、Markdown 展示和虚拟列表渲染。
- **知识库运维**：支持分类管理、下载、重新向量化、搜索和统计信息展示。

### 知识库题库与面试模块

- **基于知识库生成题目**：从已向量化文档生成主问题、参考答案、关键点、评分标准和追问，并按方向与难度组织题库。
- **异步生成与质量提示**：题目生成任务通过 Redis Stream 异步执行；生成不足时保留草稿，并展示实际追问数与目标追问数，避免静默丢失题目。
- **完整题库维护**：支持题目搜索、筛选、分页、手动新增、编辑、删除，以及草稿、已启用、已归档状态的单题或批量管理。
- **严格面试容量校验**：开始面试前按方向、难度、主问题数和每题追问数实时计算可用容量；追问数量是硬约束，容量不足的选项会直接禁用，后端同时进行兜底校验。
- **知识库专项面试**：从已启用题目中抽取主问题和追问，完整记录作答过程，并复用统一评估引擎异步生成总分、逐题评价、优势和改进建议。
- **评估与记录闭环**：交卷后展示评估进度，完成后自动进入本次面试详情；支持方向、时间、完成状态筛选、表现趋势统计和 PDF 报告导出。

### 多模型与系统设置模块

- **多 Provider 管理**：内置 DashScope、LM Studio、Kimi、DeepSeek、GLM 等 OpenAI 兼容 Provider 配置。
- **默认模型切换**：支持在设置页切换默认聊天模型和默认向量模型，不需要频繁修改源码配置。
- **语音服务配置**：ASR/TTS 配置可视化管理，支持语音服务连通性测试。
- **配置安全落盘**：运行时配置默认写入用户目录 `~/.interview-guide/`，支持 API Key 加密配置。

### TODO

- [x] 问答助手的 Markdown 展示优化
- [x] 知识库管理页面的知识库下载
- [x] 异步生成模拟面试评估报告
- [x] Docker 快速部署
- [x] 添加 API 限流保护
- [x] 前端性能优化（RAG 聊天 - 虚拟列表）
- [x] 模拟面试增加追问功能
- [x] 语音面试功能（基于 Qwen3 实时语音模型）
- [x] 面试安排管理（智能解析 + 日历视图）
- [x] Skill 驱动出题（10+ 面试方向 + 参考知识库）
- [x] 统一面试评估架构（文字/语音共用评估引擎）
- [x] 面试历史题目去重
- [x] 面试中心页（整合文字/语音入口）
- [x] 语音面试 LLM 流式输出 + 句子级并发 TTS
- [x] 语音面试暂停/恢复 + 手动提交 + 回声防护
- [x] 多 LLM Provider 管理与默认模型切换
- [x] RAG 聊天会话管理 + 虚拟列表优化
- [x] 可重复注解 API 限流（Global/IP/User 维度）
- [x] 打通知识库题库与模拟面试（异步出题、严格容量校验、统一评估与记录）
- [ ] 语音面试接入 WebRTC 降低延迟
- [ ] 语音面试支持更多 TTS 音色


## 效果展示

### 简历与面试

面试中心：

![面试中心](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-interview-hub.png)

Skill 出题 + JD 解析：

![Skill 出题 + JD 解析](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-skill-jd-parse.png)

简历库：

![简历库](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-resume-history.png)

简历上传分析：

![简历上传分析](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-resume-upload-analysis.png)

简历分析详情：

![简历分析详情](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-resume-analysis-detail.png)

面试记录：

![面试记录](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-interview-history.png)

面试详情：

![面试详情](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-interview-detail.png)

模拟面试：

![模拟面试](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-mock-interview.png)

面试安排

![面试安排](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-interview-schedule-list.png)

多模型切换 + 语音服务设置：

![管理聊天模型、向量模型和模块配置](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/llm-settings.png)


### 知识库

知识库管理：

![知识库管理](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-knowledge-base-management.png)

问答助手：

![问答助手](https://oss.javaguide.cn/xingqiu/pratical-project/interview-guide/page-qa-assistant.png)

## 项目结构

```
interview-guide/
├── app/                              # 后端应用
│   ├── src/main/java/interview/guide/
│   │   ├── App.java                  # 主启动类
│   │   ├── common/                   # 通用基础能力
│   │   │   ├── ai/                   # LLM Provider、结构化输出、Prompt 安全
│   │   │   ├── annotation/           # @RateLimit 可重复限流注解
│   │   │   ├── aspect/               # RateLimitAspect + Redis Lua 限流
│   │   │   ├── async/                # Redis Stream 生产者/消费者模板
│   │   │   ├── config/               # CORS、S3、OpenAPI、招聘参数等配置
│   │   │   ├── evaluation/           # 文字/语音共用的统一评估引擎
│   │   │   ├── event/                # 面试评估完成等领域事件
│   │   │   ├── exception/            # 业务异常与全局异常处理
│   │   │   ├── result/               # 统一响应 Result<T> 与分页 PageResult<T>
│   │   │   └── security/             # Spring Security、管理端/候选人双域 JWT 认证
│   │   ├── infrastructure/           # 基础设施
│   │   │   ├── export/               # PDF 导出
│   │   │   ├── file/                 # 文件解析、校验、清洗、S3 存储
│   │   │   ├── mapper/               # MapStruct 映射器
│   │   │   └── redis/                # RedisService、面试会话缓存
│   │   └── modules/                  # 业务模块
│   │       ├── auth/                 # HR 管理后台认证与账号角色管理
│   │       ├── interview/            # 文字面试与统一题目评估模块
│   │       ├── interviewschedule/    # 面试日程管理模块
│   │       ├── job/                  # 招聘岗位配置与公开热招接口
│   │       ├── knowledgebase/        # 知识库与题库模块
│   │       ├── llmprovider/          # 多模型 Provider 与语音配置
│   │       ├── mail/                 # 后台 SMTP 配置、邮件模板、发件箱与 .ics 生成
│   │       ├── recruitment/          # 候选人门户认证、投递状态机、AI 初筛/复审、线下面试邀约
│   │       ├── resume/               # 简历解析与分析模块
│   │       └── voiceinterview/       # 实时语音面试模块
│   └── src/main/resources/
│       ├── application.yml           # 应用配置
│       ├── db/migration/             # Flyway 数据库迁移脚本
│       ├── prompts/                  # AI 提示词模板（StringTemplate）
│       ├── scripts/                  # Redis Lua 脚本
│       ├── skills/                   # 面试 Skill 定义和参考题库
│       └── voice-interview-opening.yml # 语音面试开场白配置
│
├── frontend/                         # 前端应用
│   ├── src/
│   │   ├── api/                      # API 接口（含 candidate、application、mail、job、auth）
│   │   ├── components/               # 公共组件（含 CandidateLayout、CandidateVoicePanel 等）
│   │   ├── constants/                # 路由常量
│   │   ├── hooks/                    # 业务 Hooks
│   │   ├── pages/                    # 页面组件（admin/ 管理后台、careers/ 候选人门户）
│   │   ├── types/                    # 类型定义
│   │   └── utils/                    # 工具函数（管理端/候选人令牌存储、语音 WS 地址构造）
│   ├── package.json
│   └── vite.config.ts
│
├── docker-compose.yml                # 完整部署：前端 + 后端 + PostgreSQL + Redis + MinIO
├── docker-compose.dev.yml            # 本地开发依赖：PostgreSQL + Redis + RustFS + Mailpit
├── DEPLOY.md                         # 生产环境部署、HTTPS/WebSocket 反代、企业微信邮件与升级运维指南
├── docs/                             # 架构设计与改造记录
├── .env.example                      # 环境变量示例
└── README.md
```

## 快速开始

环境要求：

| 依赖          | 版本 | 必需 | 说明                                     |
| ------------- | ---- | ---- | ---------------------------------------- |
| JDK           | 25   | 是   | 开发语言                                 |
| Node.js       | 18+  | 是   | 前端构建                                 |
| pnpm          | 10+  | 推荐 | 前端包管理器（项目 packageManager 指定 10.26）|
| Docker        | -    | 推荐 | 一键启动依赖服务（PostgreSQL/Redis/RustFS）|

> 如果不用 Docker，需要自行安装 PostgreSQL 14+（含 pgvector 扩展）、Redis 6+ 和 S3 兼容存储。

### 1. 克隆项目

```bash
git clone https://github.com/Snailclimb/interview-guide.git
cd interview-guide
```

### 2. 配置环境变量

推荐复制 `.env.example` 为 `.env`，后端 `bootRun` 会自动读取根目录 `.env`。最少需要填写 `AI_BAILIAN_API_KEY`，用于 DashScope 文本模型、ASR 和 TTS：

```bash
cp .env.example .env

# 编辑 .env
# AI_BAILIAN_API_KEY=your_dashscope_api_key
# AI_MODEL=qwen3.5-flash
```

如果你更习惯通过 shell 环境变量注入，也可以这样设置：

```bash
# macOS / Linux（zsh）
echo 'export AI_BAILIAN_API_KEY=your_api_key' >> ~/.zshrc
source ~/.zshrc

# Linux（bash）
echo 'export AI_BAILIAN_API_KEY=your_api_key' >> ~/.bashrc
source ~/.bashrc
```

### 3. 启动依赖服务（可选）

项目提供了 `docker-compose.dev.yml`，可一键启动 PostgreSQL、Redis、RustFS（S3 兼容存储）和 Mailpit（本地邮件测试收件箱）四个依赖：

```bash
# 启动依赖服务
docker compose -f docker-compose.dev.yml up -d

# 停止依赖服务
docker compose -f docker-compose.dev.yml down

# 停止并清除数据
docker compose -f docker-compose.dev.yml down -v
```

如果你之前已经启动过旧版本容器，拉取新代码后建议确认端口映射是否真的生效：

```bash
docker ps --format '{{.Names}} {{.Ports}}'
```

正常情况下应看到：

```text
interview-postgres 0.0.0.0:5432->5432/tcp
interview-redis    0.0.0.0:6379->6379/tcp
```

如果只看到 `interview-postgres 5432/tcp` 或 `interview-redis 6379/tcp`，说明容器内部服务是启动的，但端口没有发布到宿主机。此时通过 `./gradlew :app:bootRun` 从宿主机启动后端，会出现类似 `Connection to localhost:5432 refused` 的报错。可以重建容器配置（不会删除 Docker volume 中的数据）：

```bash
docker compose -f docker-compose.dev.yml up -d --force-recreate postgres redis
```

启动后默认账号：

| 服务         | 地址             | 账号            | 密码            |
| ------------ | ---------------- | --------------- | --------------- |
| PostgreSQL   | `localhost:5432` | `postgres`      | `123456`        |
| Redis        | `localhost:6379` | -               | -               |
| RustFS 控制台 | `localhost:9001` | `rustfsadmin`   | `rustfsadmin`   |
| Mailpit 收件箱 | `localhost:8025`（SMTP `1025`） | - | - |

> **注意**：应用启动时会自动检查并创建 `interview-guide` Bucket。使用 `docker-compose.dev.yml` + `:app:bootRun` 时，请确保 `.env` 中的 `APP_STORAGE_ACCESS_KEY` / `APP_STORAGE_SECRET_KEY` 与 RustFS 账号一致，例如都设为 `rustfsadmin`。本地调试邮件可在后台「邮件设置」中将 SMTP 配为 `localhost:1025`（安全协议选 `NONE`），即可在 `http://localhost:8025` 查看候选人验证码、面试通知与 `.ics` 日历附件。

> **IDEA Docker Debug 提示**：如果在 macOS 上使用 IntelliJ IDEA 的 Docker 调试方式启动后端，遇到 `mounts denied: The path /Applications/IntelliJ IDEA.app/Contents/lib is not shared from the host`，请在 Docker Desktop 的 `Settings -> Resources -> File Sharing` 中加入 `/Applications/IntelliJ IDEA.app/Contents/lib`（或整个 `/Applications/IntelliJ IDEA.app`）以及当前项目目录，然后重启 Docker/IDEA 后再运行。普通 `./gradlew :app:bootRun` 和 `docker compose` 启动不需要这个额外共享路径。

### 4. 启动应用

**后端：**

```bash
./gradlew :app:bootRun
```

后端服务启动于 `http://localhost:8080`

**前端：**

```bash
cd frontend
corepack enable
pnpm install
pnpm dev
```

前端服务启动于 `http://localhost:5173`：
- **候选人招聘门户（默认入口）**：`http://localhost:5173/`（自动跳转 `/careers`）
- **HR 管理后台**：`http://localhost:5173/admin`（或 `/admin/login`；首次启动若未设置 `APP_SECURITY_INIT_ADMIN_PASSWORD`，系统会自动创建 `admin` 账号并在后端启动日志中打印初始密码）


## Docker 快速部署

> **生产上线与升级运维**：如需部署到云服务器生产环境（含 HTTPS + WebSocket 反向代理、企业微信邮件 API / SMTP 配置、AI 在线笔试与防作弊初始化、备份与无缝升级），请直接参阅 **[《生产环境部署与升级运维指南 (DEPLOY.md)》](./DEPLOY.md)**。

本项目提供了完整的 Docker 支持，可以一键启动所有服务（前后端、数据库、中间件）。

Docker Compose 编排了 6 个服务：PostgreSQL（pgvector）、Redis、MinIO（S3 兼容存储）、MinIO Bucket 初始化、Spring Boot 后端、React 前端（Nginx）。数据通过 Docker 命名卷持久化，`docker-compose down` 不会丢失数据。

### 1. 前置准备

- 安装 [Docker](https://www.docker.com/products/docker-desktop/) 和 Docker Compose
- 申请阿里云百炼 API Key（用于 AI 对话功能，申请地址：<https://bailian.console.aliyun.com/>）

### 2. 快速启动

在项目根目录下执行：

`.env.example` 中的 PostgreSQL、Redis、MinIO 已与 `docker-compose.yml` 对齐（数据库用户 `postgres` / 密码 `password`，MinIO `minioadmin` / `minioadmin`）。复制为 `.env` 后主要填写 `AI_BAILIAN_API_KEY`；若你曾在旧版本中使用过不同的库密码或对象存储密钥，请同步修改 `.env`，必要时重建 Postgres 卷以免旧数据与密码不一致。

```bash
# 1. 复制环境变量配置文件
cp .env.example .env

# 2. 编辑 .env 文件，填入 AI 配置
# vim .env
# 必填：AI_BAILIAN_API_KEY=your_key_here
# 必填：APP_AI_CONFIG_ENCRYPTION_KEY=your_random_long_secret
# 可选：AI_MODEL=qwen3.5-flash   # 默认值为 qwen3.5-flash
# 也可以在设置页维护 DashScope、Kimi、DeepSeek、GLM、LM Studio 等 Provider
#
# 面试参数配置（可选）：
# APP_INTERVIEW_FOLLOW_UP_COUNT=1         # 每个主问题生成追问数量（默认 1）
# APP_INTERVIEW_EVALUATION_BATCH_SIZE=8   # 回答评估分批大小（默认 8）

# 3. 构建并启动所有服务
docker-compose up -d --build
```

> **仅启动依赖服务**：如果只想本地开发调试（用 `./gradlew :app:bootRun` 启动后端），可以只启动基础设施：`docker compose up -d postgres redis minio createbuckets`。将 `.env.example` 复制为 `.env` 并填写 `AI_BAILIAN_API_KEY` 即可，默认账号与 `docker-compose.yml` 一致；Bucket 会由初始化任务或应用启动检查自动创建。

### 3. 服务访问

启动完成后，您可以通过以下地址访问各个服务：

| 服务             | 地址                                           | 默认账号     | 默认密码     | 说明                   |
| ---------------- | ---------------------------------------------- | ------------ | ------------ | ---------------------- |
| **候选人门户**   | [http://localhost/](http://localhost/)（默认入口，跳转 `/careers`） | 邮箱验证码登录 | -      | 浏览岗位、上传简历、在线面试、确认线下面试（已适配手机） |
| **HR 管理后台**  | [http://localhost/admin](http://localhost/admin) | `admin` | 见启动日志或 `.env` | 岗位发布、投递复审、安排线下面试、邮件配置 |
| **后端 API**     | [http://localhost:8080](http://localhost:8080) | -            | -            | RESTful API            |
| **接口文档**     | [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html) | - | - | SpringDoc/Swagger UI（默认生产关闭，可通过 `APP_SECURITY_PUBLIC_API_DOCS` 开启） |
| **MinIO 控制台** | [http://localhost:9001](http://localhost:9001) | `minioadmin` | `minioadmin` | 对象存储管理           |
| **MinIO API**    | `localhost:9000`                               | -            | -            | S3 兼容接口            |
| **PostgreSQL**   | `localhost:5432`                               | `postgres`   | `password`   | 数据库 (包含 pgvector) |
| **Redis**        | `localhost:6379`                               | -            | -            | 缓存与消息队列         |

### 4. 常用运维命令

```bash
# 查看服务状态
docker-compose ps

# 查看后端日志
docker-compose logs -f app

# 拉取新代码后重新构建部署
docker-compose up -d --build

# 停止并移除所有服务（数据保留在 Docker 卷中）
docker-compose down

# 停止服务并清除数据卷（慎用，会删除数据库和文件）
docker-compose down -v

# 清理无用镜像（构建产生的中间层）
docker image prune -f
```

## 使用场景

| 用户角色        | 使用场景                               |
| --------------- | -------------------------------------- |
| **求职者**      | 上传简历获取分析建议，进行模拟面试练习 |
| **HR/招聘人员** | 批量分析简历，评估候选人能力           |
| **培训机构**    | 提供面试培训服务，管理知识库资源       |

## 常见问题

### Q: 数据库表创建失败/数据丢失

本地开发首先检查 JPA 的 `ddl-auto` 配置。`ddl-auto` 模式对比：

| 模式     | 行为                            | 适用场景      | 数据保留 |
| -------- | ------------------------------- | ------------- | -------- |
| update   | 表不存在自动创建，存在则尝试增量更新 | 早期开发或临时实验，当前项目不推荐 | ✅ 保留 |
| create   | 无条件删除并重建所有表          | 仅首次建表时使用 | ❌ 删除 |
| **validate** | 只验证，不修改                  | **当前项目默认推荐，建表和变更交给 Flyway** | ✅ 保留 |
| none     | 什么都不做                      | 生产环境      | ✅ 保留 |

**推荐配置（已默认）**：

```yaml
jpa:
  hibernate:
    ddl-auto: validate  # 只校验 schema，建表和变更交给 Flyway
```

⚠️ **注意**：避免使用 `create` 模式，否则每次重启都会删除所有数据！

### Q: 知识库向量化失败

`vector_store` 表已由 Flyway 创建，Spring AI 不再自动建表。

```java
spring:
  ai:
    vectorstore:
      pgvector:
        initialize-schema: false

```

建议保持为 false，避免应用启动时绕过 Flyway 修改数据库 schema。

### Q: 数据库迁移需要手动执行脚本吗？

不需要。数据库 schema 已接入 Flyway，后端应用启动时会自动执行 `app/src/main/resources/db/migration/` 下的迁移，并记录到 `flyway_schema_history`。

当前项目通过 `V1__init_schema.sql` 支持空库初始化，后续版本通过增量迁移演进；Hibernate `ddl-auto` 只做 `validate` 校验。测试环境使用 H2，默认关闭 Flyway。

### Q: 启动时报 `Connection to localhost:5432 refused` 怎么办？

这通常不是 Flyway 脚本错误，而是后端从宿主机访问不到 PostgreSQL。先确认依赖容器已启动：

```bash
docker compose -f docker-compose.dev.yml up -d
docker ps --format '{{.Names}} {{.Ports}}'
```

`interview-postgres` 必须显示 `0.0.0.0:5432->5432/tcp`，`interview-redis` 必须显示 `0.0.0.0:6379->6379/tcp`。如果只显示 `5432/tcp` 或 `6379/tcp`，说明旧容器没有应用端口映射配置，重建容器即可：

```bash
docker compose -f docker-compose.dev.yml up -d --force-recreate postgres redis
```

如果你的本机 `5432` 或 `6379` 已被其他项目占用，可以修改 `.env` 中的 `POSTGRES_PORT` / `REDIS_PORT`，并同步调整 `docker-compose.dev.yml` 里的端口映射，确保应用配置和容器发布端口一致。

### Q: 简历分析失败

检查一下阿里云 DashScope API KEY 是否配置正确（申请地址：<https://bailian.console.aliyun.com/>）。

### Q: 设置页新增/切换模型后不生效？

运行时 Provider 配置默认写到 `~/.interview-guide/llm-providers.yml` 和 `~/.interview-guide/llm-providers.env`。可以在设置页点击测试连接，或调用 `/api/llm-provider/reload` 重新加载配置。Docker 部署时如果希望配置持久化，建议为该目录挂载卷。

### Q: 语音面试提示“连接已断开，请刷新页面重试”？

先在浏览器开发者工具的 Network → WS 中检查 `/ws/voice-interview/{sessionId}` 的连接，正常握手状态为 `101`。语音连接与 REST API 使用同一服务入口，HTTPS 页面使用 `wss://`；不要把远程部署的连接地址写成 `ws://localhost:8080`，这里的 localhost 指的是访问者的电脑。

- 本地开发：Vite 已配置 `/ws` 代理，与 `/api` 共用 `VITE_API_PROXY_TARGET`，默认后端为 `http://localhost:8080`。修改代理配置后重启前端。
- Docker / Nginx：使用更新后的 `frontend/nginx.conf`，重新构建前端镜像。自行配置反向代理时，需要转发 `/ws/`，并保留 `Upgrade`、`Connection` 和包含外部端口的 `Host` 请求头；长连接需配置足够的读取超时。
- 握手返回 `403`：检查 `CORS_ALLOWED_ORIGINS` 是否包含实际前端来源（协议、域名、端口均须匹配），尤其是 HTTPS 反向代理或显式配置 `VITE_API_BASE_URL` 的跨域部署。不要通过允许所有来源来绕过检查。
- 握手成功但语音识别未就绪：检查后端与 DashScope 的握手、API Key 和模型配置。当前设置页的 ASR 连接测试仅检查 TCP 端口连通性，通过不代表语音鉴权和识别已成功。

### Q: 语音面试无法识别或没有声音？

语音面试的 ASR/TTS 默认也使用 `AI_BAILIAN_API_KEY`。请检查浏览器麦克风权限、后端日志中的 DashScope WebSocket 连接状态，以及设置页里的 ASR/TTS 测试结果。无耳机时可能触发回声录入，建议先使用手动提交模式或佩戴耳机测试。

### Q: 简历分析一直显示"分析中"？

检查 Redis 连接和 Stream Consumer 是否正常运行。查看后端日志确认是否有错误。

### Q: PDF 导出失败或中文显示异常？

项目已内置中文字体（珠圆玉润仿宋），支持跨平台导出。如遇到问题，请检查：
- 字体文件是否存在：`app/src/main/resources/fonts/ZhuqueFangsong-Regular.ttf`
- 检查日志中的字体加载信息
- 确认 iText 依赖是否正确

### Q: Windows PowerShell 下后端日志中文乱码？

**原因简述**：后端与 Logback 按 **UTF-8** 输出日志；中文 Windows 下控制台默认多为 **GBK（代码页 936）**，且 PowerShell 的 `$OutputEncoding`、控制台编码若未统一为 UTF-8，显示时就会把同一串字节解释错，出现乱码。

**本项目已做的配置**（一般无需再改）：根目录 `gradle.properties`（Gradle 进程 UTF-8）、`app/src/main/resources/logback-spring.xml`（控制台日志 UTF-8）、`app/build.gradle` 中 `bootRun` 的 JVM 参数（含 `file.encoding` / `stdout.encoding` / `stderr.encoding`）。

**仍乱码时（PowerShell 侧）**：在启动 `.\gradlew.bat :app:bootRun` 的同一终端先执行下面一段；或写入 **PowerShell 配置文件**（`$PROFILE`）以便每次自动生效：

```powershell
chcp 65001 | Out-Null
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
[Console]::InputEncoding  = [System.Text.UTF8Encoding]::new($false)
$OutputEncoding = [System.Text.UTF8Encoding]::new($false)
```

新建或编辑配置文件：`if (!(Test-Path $PROFILE)) { New-Item -Path $PROFILE -ItemType File -Force }`，再 `notepad $PROFILE` 将上述内容粘贴保存；新开终端后生效，或执行 `. $PROFILE` 立即加载。若提示脚本无法执行，可执行一次：`Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned`。

在 PowerShell 中建议使用 `.\gradlew.bat :app:bootRun`（或仓库根目录的 `.\gradlew.bat`），避免与执行策略、路径解析相关的问题。

## 贡献

欢迎提交 Issue 和 Pull Request！

## 许可证

AGPL-3.0 License（只要通过网络提供服务，就必须向用户公开修改后的源码）
