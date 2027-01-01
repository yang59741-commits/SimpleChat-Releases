// 新版本加在最前面。页面会从同站签名清单补充最新版，清单不可用时再查 GitHub。
window.FU_REPO = "yang59741-commits/SimpleChat-Releases";
window.FU_RELEASES = [
  {
    v: "1.8.5", date: "2027-01-01", bytes: 73990667,
    sha: "0502a393bd7d1e0fd57beb544deec0edabba22a873cd649329bdcb0f21054898",
    title: ["本机和局域网聊天网关", "Chat gateways on your device or local network"],
    notes: [
      ["在「快速接入」选择「自定义」，就能填写 http://127.0.0.1:8765/v1 或使用 localhost。两个地址都指运行 Fu chat 的这台设备。", "Choose Custom in Quick setup and enter a URL such as http://127.0.0.1:8765/v1. Both 127.0.0.1 and localhost refer to the device running Fu chat."],
      ["本地网关无需验证时，API Key 可以留空。可测试获取模型列表，也可以手动填写模型 ID。", "Leave the API key blank if your local gateway needs no authentication. Fetch the model list or enter a model ID manually."],
      ["网关在同一局域网的电脑上？在「快速接入」或「API 配置」开启「允许聊天网关使用局域网 HTTP」，再填电脑的私有 IPv4 地址。此开关默认关闭。HTTP 会明文传输消息和密钥，请仅在可信网络开启。", "For a gateway on another device, enable LAN HTTP in Quick setup or API settings and enter its private IPv4 address. This is off by default. Use it only on trusted networks because HTTP sends messages and keys unencrypted."],
    ],
  },
  {
    v: "1.8.4", date: "2026-12-31", bytes: 73980131,
    sha: "ebea26fa05cdc6431e3d6c2801a5555604b045b62fc24d4723b51b95d16e55b4",
    title: ["教学中心、19 张新表情和分用途绘图", "Tour center, 19 new stickers and separate image models"],
    notes: [
      ["首次引导精简到 7 步。打开「更多 → 教学中心」，搜索 54 章教学，按手势查找操作，或在示例里练习划掉便签、切换画作版本等动作。", "The introduction takes seven steps. Search 54 chapters in More → Tour center, browse gestures or practice crossing off notes and comparing artwork versions."],
      ["阿烈新增 19 张日常表情，内置表情共 44 张。输入「遵命」「吃瓜」或 🧋 试试。短语和 Emoji 也能联想到自制表情。", "Alie has 19 new reactions, for a total of 44 built-in stickers. Try typing “salute”, “popcorn” or 🧋. Phrases and emoji also suggest custom stickers."],
      ["画表情时按模型容量搭配画风、动作和角色参考图，点「画一张」前能核对数量和费用。遇到纯黑或纯白背景，应用会尝试在本机去背。", "Sticker drawing fits style, pose and character references to the chosen model. Review the count and cost before confirming. The app can remove plain black or white backgrounds on-device."],
      ["在「更多 → 多模态与扩展服务 → 图像生成」可为自制表情和每日奖励图分别选渠道、填密钥和选模型。同机覆盖升级会保留已保存的密钥、绘图模型和首选账号。表情和奖励图默认跟随通用绘图，杂志封面配置保持不变。", "Under Image generation in More, you can set a separate provider, key and model for custom stickers and daily rewards. Updating in place keeps saved keys, image models and the preferred account. Both features use the general service by default. Magazine cover settings stay as they are."],
      ["开启「最近会话目录」后，普通和沉浸聊天里，模型都可以从目录中选一段旧聊，读过再决定是否提起。关掉目录后仍可按需查找历史。", "With the recent chat directory on, the model can choose a past chat to read before deciding whether to bring it up in either mode. You can still request history searches with the directory off."],
    ],
  },
  {
    v: "1.8.3", date: "2026-12-30", bytes: 66072500,
    sha: "857ae26fe3d31755bf4c63f26a0c49ae002107e84ad4d5b6a9de57afa0dba770",
    title: ["双排输入框、五档思考与「关于我」", "Two-row input, five thinking levels and About me"],
    notes: [
      ["爪爪书签会跟着输入框一起移动，键盘弹出或收起时不再错位。空间不足时，点左上角的迷你爪爪也能回到上次读到的地方。", "The paw bookmark stays with the input box as the keyboard opens and closes. When space is tight, tap the mini paw at the top left to pick up where you left off."],
      ["聊天和画室的输入框都改成了双排，上排写字，下排放工具。聊天时点圆环查看上下文用量，画画时可以直接选画幅、看预估费用。", "Chat and Studio now put text on top and tools underneath. Tap the ring in chat to check context usage, or choose an aspect ratio and see the estimated cost in Studio."],
      ["思考面板新增五档配图。选 Off 以外的档位就会向模型请求思考。点模型右侧的锁，可以只为当前会话固定模型。", "Each of the five thinking levels has its own illustration. Any level except Off asks the model to reason. Tap the lock beside a model to pin it to this chat only."],
      ["智能搜索默认按需联网，已保存的开关设置不变。搜索可能单独计费，可在「更多 → API 配置」关闭。", "Smart search is on by default and respects your saved choice. Searches may cost extra. You can turn it off under More → API."],
      ["在「更多 → 个性化 → 关于我」填写称呼或喜好。聊天、通话和提取记忆建议的模型会收到这段描述，已写明的内容不再重复建议存入记忆。留空时一切照旧。", "Add your preferred name or interests under More → Personal → About me. Your chat, call and memory suggestion models receive this description. You won’t be asked to save the same details again. Leave it blank to keep the previous behavior."],
    ],
  },
  {
    v: "1.8.2", date: "2026-12-29", bytes: 65823460,
    sha: "d34b196c982b75700c6b8ec81fbc88e8ac00fa54c73cd0e5c3579c9931c51330",
    title: ["奇遇书架、跨会话记忆与分段摘要", "Adventure Shelf, memories across chats and section summaries"],
    notes: [
      ["在沉浸模式下点助手头像，打开「奇遇」。和角色一起探索《回忆》的不同结局，也可以自己写剧本或导入剧本。「奇遇」的故事还在打磨中，部分剧情和角色互动的体验可能不及预期。", "In immersive roleplay, tap the assistant avatar and open Adventure. Explore the endings of Memories together, write your own story or import a script. We’re still refining the stories in Adventure. Some scenes and character interactions may fall short of expectations."],
      ["开启长期记忆、「闲聊后自动提炼建议」和「最近会话目录」后，同一个角色更容易接上之前聊过的偏好和约定。改期或取消时，会优先参考后来的说法。", "With long-term memory, “Suggest memories after a chat” and “Recent chat directory” on, the same character can pick up on preferences and plans from previous chats. Later changes and cancellations take priority."],
      ["沉浸模式下，闲聊时角色偶尔会提起一起经历的开心事。普通模式不会随机提起往事。", "During casual chats in immersive roleplay, your companion may bring up a happy moment you shared. Regular chats skip these spontaneous recollections."],
      ["长对话按完整问答分段压缩，聊天原文仍保留在本机。生成多段摘要后，点输入框旁的百分比，在「上下文压缩」里逐段查看。", "Long chats are summarized in sections that keep each exchange together. The original messages stay on your device. Once you have multiple summaries, tap the percentage beside the input box to browse them."],
      ["修复带新预设的备份可能导入失败、更新预设后会话关联丢失的问题。导出剧本失败时会显示提示。", "Restoring a backup with a new preset now imports its chats. Updating a preset keeps existing chats linked. Failed script exports now show an error."],
      ["调完表情后，原先打开的键盘会重新弹出。日间模式下的浅色文字更清晰，部分按钮更容易点按。", "The keyboard reopens after a sticker adjustment if it was already open. Light text is easier to read in day mode, and several buttons are easier to tap."],
    ],
  },
  {
    v: "1.8.1", date: "2026-12-26", bytes: 65155284,
    sha: "4cf83510028be15de644b06d0377ecc9850424beb85da2896b93443fde591e58",
    title: ["沉浸式角色扮演、便签提醒与表情分组", "Immersive roleplay, note reminders and sticker groups"],
    notes: [
      ["在助手名片中开启沉浸模式，从下一条回复开始生效。当前对话开启后无法关闭，想用普通模式请新建对话。", "Turn on immersive roleplay in the assistant profile. It starts with the next reply and stays on for this chat. Start a new chat for regular mode."],
      ["便签到期时可以标记完成，或选择 30 分钟后再提醒。提醒开关会随备份恢复。", "Mark a note done or snooze it for 30 minutes. Backups now include your reminder setting."],
      ["聊天或语音通话后，可以编辑助手整理的便签建议和截止时间，再确认保存。", "After a chat or voice call, review suggested notes and edit their deadlines before saving."],
      ["新增 9 张角色贴纸，重绘「得意」。输入短句时会在本机推荐相关表情。", "Find nine new stickers and a friendlier Smug face. Short messages bring up sticker suggestions on your device."],
      ["滑到表情栏末尾，点圆圈加号新建分组。长按分组可改名或删除，删除后贴纸会回到「自制」。", "Tap the circled plus at the end of the sticker tabs to add a group. Press and hold a group to rename or delete it. Its stickers go back to Custom."],
      ["已安装公开版的用户可直接覆盖更新，无需卸载。", "If you already have the public edition, install the update over it without uninstalling first."],
    ],
  },
  {
    v: "1.8.0", date: "2026-12-26", bytes: 64591153,
    sha: "202d0d96ac4792cac369e0aaafeeedc4f3999d186a483533f6a7fef4dab05ae4",
    title: ["应用内自动更新与安装包瘦身", "In-app updates and a smaller APK"],
    notes: [
      ["更新检查优先连接 Fu chat 官网，下载自动切换国内高速源与 GitHub。", "Update checks connect to the official site first; downloads switch across domestic mirrors and GitHub."],
      ["版本号、更新说明和安装包信息使用公开版签名证书校验。", "Version metadata, release notes and APK digests are verified with the public signing certificate."],
      ["下载支持断点续传、存储空间预检和前台进度通知，断网后可继续。", "Supports resumable downloads, storage checks and foreground progress notifications."],
      ["安装包压缩了原生库（体积减少约 23%），仍支持 64 位和 32 位 ARM 设备。", "Compresses native libraries (~23% smaller) while keeping 64-bit and 32-bit ARM support."],
    ],
  },
  {
    v: "1.7.0", date: "2026-12-25", bytes: 83694049,
    sha: "e6eb9cbd381e79c96cc292813f271f1948f2fee7d0204aeb9549a2a34d3be185",
    title: ["随时打卡、表情方案与角色试画", "Check in any time, sticker styles, character previews"],
    notes: [
      ["每日目标可以选「全天随时」，做完就能打卡。定时打卡可延迟 1 到 12 小时。", "Daily goals can be open all day. Timed check-ins can run 1 to 12 hours late."],
      ["能保存多套表情方案，聊天里还能单独调整这一张的姿势与画风。", "Save several sticker styles, and adjust pose and style for a single sticker in chat."],
      ["换角色前先试画一张头像，再决定要不要画其余 13 张。", "Preview one avatar before deciding on the other 13 drawings."],
      ["生图、识图、向量检索和云端朗读可以分别选渠道、拉取模型。", "Pick a provider and fetch models separately for drawing, vision, embeddings and cloud speech."],
    ],
  },
  {
    v: "1.6.1", date: "2026-12-24", bytes: 83554781,
    sha: "a2c1b570229d1dfbc2582d5cdb6da9c162667c575388ae0dfda2e1838d55afc8",
    title: ["修复 DeepSeek 聊天的智能搜索", "Smart search fixed in DeepSeek chats"],
    notes: [
      ["直接问「最近有什么新闻？」，模型会自己判断要不要查网页。", "Ask “what’s in the news?” and the model decides whether to look it up."],
      ["聊天里会显示搜索过程和来源。", "The search steps and sources show up in the chat."],
    ],
  },
  {
    v: "1.6.0", date: "2026-12-24", bytes: 83554705,
    sha: "ed1bf7f26f8ce6430c29269bef071219e1cab81376a5645510c60f7af3047c3b",
    title: ["画室、智能搜索与连接测试", "Studio, smart search and connection tests"],
    notes: [
      ["画室更简洁。滑动切换版本，长按对比。", "A simpler studio. Swipe between versions, hold to compare."],
      ["明确要求联网的短指令，会先查网页再回答。", "Short requests to search the web are looked up before the reply."],
      ["拉取模型和测试连接时，按钮旁边会显示进度和失败原因。", "Fetching models and testing connections now show progress and reasons for failure."],
    ],
  },
  {
    v: "1.5.0", date: "2026-12-23", bytes: 83516341,
    sha: "41e77b42184fb28debbb1084add3a05e6be1eba921b974f22ed53d9597b750cb",
    title: ["爪爪书签与记忆树", "Paw bookmark and memory tree"],
    notes: [
      ["回到长对话时，点爪爪书签就能接着上次的位置读。", "Tap the paw bookmark to pick up a long chat where you left off."],
      ["在记忆树上点叶片搜索，沿着树干翻历史和档案柜。", "Tap a leaf to search memories, and follow the trunk to history and the archive drawer."],
      ["每日奖励图可以确认后重画，画好才替换原图。", "Redraw a daily reward after confirming. The old one stays until the new one is ready."],
    ],
  },
  {
    v: "1.4.0", date: "2026-12-22", bytes: 83419454,
    sha: "fdce86581f6c6b2bd3255a12f9faa293c0bee57b65da98e96113d5d20dd01377",
    title: ["角色工坊、辅助模型与记忆脑图", "Character studio, helper model and memory map"],
    notes: [
      ["角色工坊支持逐项绘制或上传，发送参考图前会提示费用。", "Draw or upload each character piece, with a cost notice before reference images are sent."],
      ["标题、摘要、记忆整理这些小事可以交给单独的辅助模型。", "Titles, summaries and memory tidying can go to a separate helper model."],
      ["记忆页新增脑图分区、历史和档案抽屉，周刊可以翻页预览。", "Memory gains map areas, history and an archive drawer. Zines can be paged through."],
      ["升级前请先备份。新版压缩记忆后只保留摘要和关键词，无法撤销。", "Back up before updating. Compressed memories keep only a summary and keywords, and this cannot be undone."],
    ],
  },
  {
    v: "1.3.1", date: "2026-12-17", bytes: 82676245,
    sha: "3f5e83ce53d489bd4e97c9732bae214ad2441a4319855a9a992ad5f0fdba83e3",
    title: ["输入框上方的表情确认条", "Sticker confirmation above the input box"],
    notes: [
      ["想画新表情时，会先在输入框上方问一句，不打断打字。", "New stickers are confirmed above the input box, without interrupting your typing."],
      ["新表情会有自己的短名，例如「挥手」。", "New stickers get a short name of their own, such as “wave”."],
    ],
  },
  {
    v: "1.3.0", date: "2026-12-17", bytes: 82676633,
    sha: "5faa9103a8b13486985b52bce78db8e812db8b42cca3e85764098f211447b4e6",
    title: ["聊天表情、角色切换和每日目标", "Chat stickers, character switching and daily goals"],
    notes: [
      ["聊天时随口说想要的表情，确认后才画。", "Mention a sticker you want in chat. It is drawn only after you confirm."],
      ["选一张图，头像、开屏、侧边栏和内置表情一起换。", "One picture updates the avatar, splash, sidebar and built-in stickers."],
      ["打卡可以从喝水、运动、阅读里选，也能自己写。", "Check in for water, exercise or reading, or write your own goal."],
    ],
  },
  {
    v: "1.1.0", date: "2026-12-06", bytes: 50107936,
    sha: "e5092cb02cb9423e9e48b8ae3f78b7f4a2dea661320389c59b11fae68ac0c821",
    title: ["改名 Fu chat", "Renamed to Fu chat"],
    notes: [
      ["换上新名字和蜡笔图标。", "A new name and a crayon icon."],
      ["加入角色工坊、每日打卡和周刊徽章。", "Adds the character studio, daily check-ins and zine badges."],
      ["为 120Hz 屏幕做了整体流畅度优化。", "Smoother throughout on 120Hz screens."],
    ],
  },
  {
    v: "1.0.0", date: "2026-12-01", bytes: 19519656, file: "DSH-po-1.0.0-public.apk",
    sha: "a3c426fc02649fc348c862deafabf446b2a46eef3d9597a77cc1b76297eacf05",
    title: ["第一个公开版", "The first public release"],
    notes: [
      ["当时还叫「DSH po 公开版」，从这一版开始独立编号。", "Still called “DSH po” back then. Public version numbers start here."],
      ["可以给每日打卡设置名称和提醒时间。", "Name your daily check-ins and set reminder times."],
    ],
  },
];
