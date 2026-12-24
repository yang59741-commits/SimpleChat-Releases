# Fu chat

> 蜡笔手账风格、原生 120Hz 流畅体验的 Android AI 对话客户端，使用 Jetpack Compose 构建。

**中文 | [English](README.en.md)**

[下载公开版 APK](https://github.com/yang59741-commits/SimpleChat-Releases/releases/download/v1.6.1-public/Fu-chat-1.6.1-public.apk) · [v1.6.1-public](https://github.com/yang59741-commits/SimpleChat-Releases/releases/tag/v1.6.1-public)
[![License](https://img.shields.io/badge/license-MIT-green)](LICENSE)

## 简介

**Fu chat** 是一款面向长文本连续创作、日常陪伴与深度思考的原生 Android AI 客户端。它采用温暖的蜡笔手账视觉语言，接入任意 OpenAI / Anthropic 兼容端点（BYOK），零内置密钥、无账号体系与云同步，所有数据与凭据均保存在本机。

适用场景：

- 长文本续写、世界观推演、角色扮演与日常对话
- 需要精细上下文管理、压缩、跨会话检索与长期记忆的多轮长会话
- 希望完全定制专属助手形象、贴纸、手账周刊与每日打卡体验的用户
- 自建或第三方 OpenAI / Anthropic 兼容模型服务（BYOK）

## 目录

- [简介](#简介)
- [特性](#特性)
- [不包含](#不包含)
- [快速开始](#快速开始)
- [使用示例](#使用示例)
- [配置](#配置)
- [开发](#开发)
- [技术选型](#技术选型)
- [项目结构](#项目结构)
- [隐私与安全](#隐私与安全)
- [贡献](#贡献)
- [许可证](#许可证)

## 特性

- **蜡笔手账视觉 + 120Hz 深度性能优化**：原生 Jetpack Compose 打造手绘蜡笔描边、纸纹质感与日夜主题，针对高刷屏做了全链路调优——IME 键盘升降零滞后、主 Tab 瞬切保活、字体资源 `mmap` 零压缩直读、Startup DEX 启动优化与多级位图/AST 缓存。
- **一键换角色**　在「更多 → 角色工坊」预览并应用一张本地图片，头像、开屏、侧边栏和内置表情会一起更新。可随时恢复分项显示，原有素材和自制表情都保留。
- **聊天生成表情**　使用支持工具调用的模型时，试着说「要是有一张捂脸偷笑的就好了」。模型会为表情取个短名，例如「偷笑」。输入框上方的确认条会显示名字、参考图数量和费用提示，你可以继续打字。只有点「画一张」才会将动作和参考图发送给生图服务。点「先不画」或直接发送下一条消息都会放弃这次提议。成图会显示在原回复里，并以同一个短名加入「自制」。画风参考原生表情，角色图只用于核对形象。
- **每周手账周刊 & 徽章定制**：每周自动或手动将聊天主题、新增记忆、每日打卡印章与语音碎片装订成时间胶囊周刊，支持导出高清长图（带一键分享脱敏模式）。内置手账徽章，周报设置中内置印章画风提示词，支持上传图片或用自己的生图模型定制四季徽章与满勤主徽章。
- **每日目标**　首次看完或跳过打卡教学后，可以点「喝水」「运动」「阅读」或填写自己的目标，再选打卡时间。若选择稍后设置，每天从 09:00 开放打卡，默认不发提醒。之后可在「每日目标」修改时间、提醒和聊天联动，保留已有记录。
- **多服务商 BYOK（零内置密钥）**：支持保存并随时切换多套 OpenAI 兼容端点与 DeepSeek / OpenCode Go 预设；DeepSeek 官方端点支持 **Anthropic 兼容扩展通道**（联网搜索 / 链接阅读 / 正文 `[ⁿ]` 引用角标）。余额与本地 Token 账本均由用户自配只读凭据或在纯本机统计，仓库零硬编码密钥。
- **MCP 工具接入**：支持配置自定义 Streamable HTTP MCP 服务端，在对话中直接调用外部工具。
- **主动记忆与跨会话检索**：长期记忆支持混合确认、自动存入或只读模式，支持记忆轻触达提醒与过时目标自检；结合 FTS4 全文索引与可选语义向量检索，模型可主动回查历史对话。
- **生图素材库 & 红蜡笔圈改涂鸦**：支持对话内与独立生图、多参考图引用、角色卡/画风卡素材库、红蜡笔在画面上直接画圈局部修改，以及一键将成品做成透明白边聊天贴纸。
- **离线语音转写 & 实时语音**：支持按需下载离线 SenseVoice 模型（ONNX Runtime）实现本地隐私语音输入与情绪提示，同时支持系统 TTS 朗读与用户自配的实时语音通话（含拍照视觉桥接）。
- **流式排版、数学公式 & Mermaid 图表**：SSE 逐字流式渲染、思考链折叠计时、中断续写；Compose 原生渲染 LaTeX 数学公式（`$…$` / `$$…$$` / `\[…\]`）与离线 Mermaid 图表（支持全屏缩放）。
- **消息树与精细上下文管理**：以 `parentId` 组织消息树，重新生成保留历史分支、长按任意节点分叉新会话；内置 CJK 加权 Token 估算、占用圆环、可配置专用压缩模型与增量滚动压缩。
- **完整数据导入导出**：支持 JSON 备份、ZIP 归档（含附件、Markdown 文稿、长期记忆、打卡、周刊、素材库与贴纸），以及 Chatbox 备份与 DeepSeek 官方导出（`deepseek_data-*.zip`）逐项对账导入。
- **中英双语 & 应用内更新**：界面、提示词与导出模板完整支持简体中文与 English；内置面向公开版 `-public` 标签的安全更新检查（校验仓库来源与 SHA-256 摘要）。

## 不包含

- 任何内置 API Key、默认中转代理或云端账号体系。
- 客户端内容改写。请求由设备直连你所配置的服务端。
- 自动云同步与遥测埋点。
- Navigation、Hilt、Koin、Retrofit、Markwon、material-icons-extended 等重型框架依赖。

## 快速开始

### 环境要求

- JDK 17（Android Studio 自带 JBR 21 可用）
- Android SDK platform 37、build-tools 37.0.0
- Gradle 由 wrapper 自动下载

### 构建

```bash
git clone --branch codex/source --single-branch https://github.com/yang59741-commits/SimpleChat-Releases.git
cd SimpleChat-Releases
sh gradlew :app:assembleDebug
```

产物位于 `app/build/outputs/apk/debug/`。

Windows 下需显式指定 JDK：

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug
```

## 使用示例

1. 安装并启动 **Fu chat**。
2. 进入「设置 → API 配置」，选择或新增服务商、填入你自己的 API Key，点击「测试连接」。
3. 返回聊天页开始对话。在「更多 → 角色工坊」可免费应用本机照片。如需用 AI 绘制，请先在「多模态与扩展服务 → 图像生成」配置生图服务。

## 配置

### API（BYOK）

| 项 | 说明 | 默认值 | 必填 |
|---|---|---|---|
| 服务商 | DeepSeek / OpenCode Go / 任意 OpenAI 或 Anthropic 兼容端点 | DeepSeek | 是 |
| Base URL | 服务端端点地址 | 随服务商 | 是 |
| 模型 | 对话模型（支持拉取列表与手动覆盖能力） | `deepseek-flash` | 是 |
| API Key | 服务端密钥，使用 Android Keystore 本地加密保存 | 空 | 是 |

### 辅助模型

聊天和辅助任务默认使用官方 DeepSeek Flash，直接连接 `https://api.deepseek.com`。在「设置 → 模型与服务 → 辅助模型」可从已保存的连接中选另一个模型。此选项用于自动标题、检索摘要、上下文压缩、记忆整理、朗读精简、设置助手和周刊文稿。更换聊天模型不会把这些任务切到第三方。压缩和周刊可单独指定模型。

未配置可用的辅助连接时，相关功能使用本地处理或暂停。生图、视觉、语音和向量检索仍需各自配置。杂志封面的付费备用渠道须单独开启。

### 1.6.1-public 升级说明

- 开启「智能搜索」后，可直接问「最近有什么新闻？」。模型可根据问题和上下文调用网页搜索，不需要固定口令。聊天里出现搜索过程和来源时，可点开查看。
- DeepSeek 聊天与「测试自动搜索」采用相同的服务顺序。优先使用选定的 Tavily 或博查，再试另一家。两家都没有可用密钥时才使用官方 DeepSeek 独立搜索，可能单独计费。关闭「智能搜索」后不会自动搜索网页。
- 可从 1.6.0-public 直接覆盖升级，保留原配置和数据。

### 1.6.0-public 升级说明

- 可从 1.5.0-public 直接覆盖安装，保留原应用和数据。建议升级前先在设置里导出备份。
- 画室精简了作品下方的操作。点旧图的提示词可展开操作栏，滑动切换版本，长按对比。退出纯绘图会话会回到聊天，已有的聊天草稿会保留。「加入聊天」会把图片放进输入栏，方便继续提问。
- 打开「智能搜索」后，发送「请联网搜索北京天气」这类明确的短指令，应用会先查网页，再把结果交给聊天模型。关闭后不会自动搜索。思考开关独立生效。
- 优先使用选定的 Tavily 或博查，再试另一家。两家都没有可用密钥时，才会尝试已保存的 DeepSeek 官方连接。搜索可能单独计费。可点「测试自动搜索」查看实际使用的服务和结果数。
- 拉取模型、测试连接和批量测试密钥时，按钮附近会显示进度、结果或失败原因。读取到模型列表只表示目录可访问，实际调用权限仍由服务商决定。

### 1.5.0-public 升级说明

- 从 1.4.0-public 升级时可直接覆盖安装。建议先在设置里导出备份，保留原应用和数据。
- 离开长对话后再回来，点输入栏上方的爪爪书签可以回到上次读到的消息。空间不足时，阅读入口会收进输入栏。聊天和画室的顶栏仍可新建对话。
- 在记忆脑图上点叶片搜索，切换到列表后可以继续使用同一个关键词。历史记录和档案柜沿着树干排列，切换条和输入框的描边也做了调整。
- 每日奖励图开关移至设置页标题栏。重画请在打卡页点「更多操作 → 重新生成奖励图」，核对日期和费用提示再确认。新图生成成功后会替换原图，已保存到相册的图片不受影响。生成奖励仍需至少一张角色或画风参考图。
- 开发者可在 `ui/chat` 查看会话切换、回复生成和阅读位置各自的实现。设置目录、会话仓库和记忆存储也已按职责拆分。

### 1.4.0-public 升级说明

- 角色工坊和周刊徽章支持本地上传。用 AI 绘制时，先选参考图并配置生图服务。确认后才发送参考图和提示词，批量绘制按张调用。
- 每日目标可设置时间、提醒和聊天联动。生成打卡奖励图至少需要一张角色或画风参考图。周刊封面可使用打卡奖励或角色工坊的绘图参考图。
- 记忆页新增脑图分区、历史和档案抽屉。旧压缩记录的原文会转为独立条目。新压缩完成后仅保留摘要与关键词，无法撤销。需要保留原文时，先导出备份。
- 周刊可翻页预览，首次装订满 24 小时后定稿。无语音记录的周刊可查看费用或活动统计和已完成便签。
- 朗读暂停后可点音符续播。聊天附件共用书架，支持原件的服务只接收 PDF 原件，已有音视频仍可在本机查看和备份。JSON 导出按会话分段写入。

### 构建签名

发布签名读取根目录 `keystore.properties`（不入库）：

```properties
storeFile=keystore/xxx.jks
storePassword=...
keyAlias=...
keyPassword=...
```

缺少该文件时使用本机调试签名。发布覆盖更新前，运行 `gradlew :app:signingReport` 并核对 release 证书。GitHub 上 `v1.4.0-public` 的证书 SHA-256 为 `3be8a7df0b949cb258de2c2fe4021ee093e5bf5ebfef13f5a54aff2ac3e2df11`。保留包名 `com.simplechat.app.publicedition`，递增版本码，打包后用 `apksigner verify --print-certs` 复核。

## 开发

```bash
sh gradlew :app:testDebugUnitTest    # 单元测试
sh gradlew :app:assembleDebug        # debug 包，包名后缀 .debug
sh gradlew :app:assembleRelease      # release 包（com.simplechat.app.publicedition）
```

单元测试覆盖纯函数、协议解析、更新校验、数据备份与各业务状态机，无需模拟器即可运行。

## 技术选型

| 项 | 版本 |
|---|---|
| Gradle | 9.7.1 |
| AGP | 9.4.1（内置 Kotlin） |
| Kotlin | 2.4.10 |
| KSP | 2.3.12 |
| Compose BOM | 2026.09.00 |
| compileSdk / targetSdk | 37 |
| minSdk | 26（Android 8.0） |
| JVM | 17 |
| Room | 2.8.5 |
| OkHttp | 5.5.0 |
| kotlinx.serialization | 1.11.0 |
| DataStore | 1.2.1 |
| ONNX Runtime Android | 1.22.0 |

完整依赖清单见 [`gradle/libs.versions.toml`](gradle/libs.versions.toml)。

## 项目结构

```text
app/src/main/java/com/simplechat/app/
├─ balance/       余额监控、额度趋势分析与本地 Token 消费账本
├─ data/          仓库层：会话管理、备份导入导出、附件存储、Keystore 加密、Token 估算
│  ├─ archive/    ZIP 归档与 Markdown 打包
│  └─ import/     Chatbox / DeepSeek 导出解析、docx / PDF 文本提取
├─ db/            Room：实体、DAO、显式迁移、FTS4 索引与消息树纯函数
├─ embedding/     可选语义向量索引与混合检索
├─ mcp/           Streamable HTTP MCP 客户端与服务管理
├─ media/         生图会话、素材库、红蜡笔圈改涂鸦、实时语音与离线 SenseVoice 转写
├─ medication/    通用每日事宜打卡、日程提醒、相册归档与每日奖励卡
├─ memory/        长期记忆存储、自动提取与主动记忆轻触达
├─ net/           OpenAI / Anthropic 双通道协议、SSE 解析、联网搜索与模型能力目录
├─ system/        后台保活、实时活动通知与系统分享 / 划词接入
├─ update/        面向公开版 -public 标签的 GitHub Release 校验与下载安装
├─ zine/          每周手账周刊、四季徽章、徽章定制工坊与高清长图导出
└─ ui/
   ├─ chat/       聊天主界面、消息列表、输入栏、角色贴纸与流式时间线
   ├─ history/    侧边历史抽屉与全屏混合搜索
   ├─ settings/   设置页（API、模型与密钥、余额、数据管理、关于等）
   ├─ markdown/   Markdown、原生 LaTeX 数学公式、代码增量高亮与 Mermaid 图表
   ├─ common/     蜡笔手账组件库、角色形象与画风工坊（Character Studio）与开屏动画
   └─ theme/      色彩、排版与形状系统
```

## 隐私与安全

- **零内置密钥**：公开版仓库与安装包不含任何 API Key、Token、Cookie 或私人默认配置。
- **本机硬件级加密**：所有 API Key、搜索密钥与余额查询令牌均通过 Android Keystore 的 AES-256-GCM 加密存储，密钥按 UID 隔离，绝不写入聊天备份文件。
- **直连服务端**：网络请求由设备直接发往你配置的端点，无第三方中转与遥测收集。
- **安全更新校验**：应用内更新仅检索 `-public` 正式标签，并强制校验资产名称（`Fu-chat-<version>.apk`）、下载源、文件大小、SHA-256 摘要与 APK 签名一致性。
- **安全存储迁移**：数据库迁移全部采用显式 `Migration`，不使用 `fallbackToDestructiveMigration`。

## 贡献

欢迎提 Issue 与 PR。请保持改动聚焦，并确保提交前运行 `sh gradlew :app:testDebugUnitTest` 且不包含任何个人密钥或隐私数据。

## 许可证

本项目基于 [Pokanshuu/Simple-Chat](https://github.com/Pokanshuu/Simple-Chat) 演进，沿用 [MIT 许可证](LICENSE)。
