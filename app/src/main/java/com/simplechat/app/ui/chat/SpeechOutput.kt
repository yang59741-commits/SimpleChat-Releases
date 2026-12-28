package com.simplechat.app.ui.chat

import com.simplechat.app.chat.withoutLocalCitationMarkers
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.R
import com.simplechat.app.media.speechParts
import com.simplechat.app.ui.markdown.nextFence
import com.simplechat.app.data.Res
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * 朗读（TTS）。
 *
 * 用**系统** TTS 引擎：不需要权限、不需要额外网络请求，也不额外计费。
 * 官方 demo 走服务端 `/v1/tools/tts`（音色更好），但那个端点只在官方域上提供，
 * 而"把整段回复念出来"这件事系统引擎已经够用 —— 代价是音色取决于用户装的引擎，
 * 所以设置里提供了音色选择（[loadSpeechVoices]）。
 *
 * ### 只念正文，不念代码块与表格
 * 与官方一致：代码块逐字符念出来毫无意义。这里在 [prepareForSpeech] 里剥掉
 * 围栏代码块、行内代码、表格行与链接语法 —— **纯文本替换，不改动消息本身**。
 */
class SpeechOutputController(private val context: Context) {

    /** 正在朗读哪条消息；null 表示没在念。 */
    var speakingId by mutableStateOf<String?>(null)
        private set

    /** 引擎就绪与否。没就绪时按钮点了只会弹一句提示。 */
    var ready by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    /** 正在念试听样例（设置页据此把「试听」换成「停止」）。 */
    val previewing: Boolean get() = speakingId == PreviewUtteranceId

    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var activeUtteranceId: String? = null
    private var parts: List<String> = emptyList()
    private var partIndex = 0
    var paused by mutableStateOf(false)
        private set
    private var engine: TextToSpeech? = null
    private var pending: Pair<String, String>? = null

    /**
     * 引擎**起不来**（设备没装 TTS / 引擎被禁用）。
     *
     * 单独一个标记而不是直接写 `error`：初始化在页面一进来就发生了，若那时就报错，
     * 用户一打开对话就会看到一条跟自己操作无关的提示。等到他真去点朗读时再报。
     */
    private var initFailed = false

    /** 用户选中的音色名（空 = 跟随系统默认，按界面语言挑）。 */
    private var preferredVoice: String = ""

    fun initialize() {
        if (engine != null) return
        val session = ++generation
        engine = TextToSpeech(context) { status ->
            main.post {
                if (session != generation) return@post
                ready = status == TextToSpeech.SUCCESS
                initFailed = !ready
                if (!ready) {
                    if (pending != null) {
                        stop()
                        error = Res.get(R.string.tts_unavailable)
                    }
                    return@post
                }
                applyVoice(preferredVoice)
                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) = completePart(utteranceId, false)
                    @Deprecated("Legacy TTS callback")
                    override fun onError(utteranceId: String?) = completePart(utteranceId, true)
                    override fun onError(utteranceId: String?, errorCode: Int) = completePart(utteranceId, true)
                })
                pending?.let { (id, text) ->
                    pending = null
                    speak(id, text)
                }
            }
        }
    }

    private fun completePart(id: String?, failed: Boolean) {
        main.post {
            if (id == null || activeUtteranceId != id) return@post
            if (failed) {
                stop()
                error = Res.get(R.string.tts_failed)
            } else {
                partIndex++
                if (partIndex < parts.size) playPart() else stop()
            }
        }
    }

    private fun playPart() {
        val id = UUID.randomUUID().toString()
        activeUtteranceId = id
        if (engine?.speak(parts[partIndex], TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) {
            stop()
            error = Res.get(R.string.tts_failed)
        }
    }

    fun togglePause() {
        if (speakingId == null || parts.isEmpty()) return
        paused = !paused
        if (paused) {
            activeUtteranceId = null
            engine?.stop()
        } else {
            playPart()
        }
    }

    /**
     * 应用音色偏好。空串 = 系统默认；找不到同名音色（引擎换了 / 音色被删了）也退回默认。
     *
     * 在引擎就绪前调用是安全的：偏好先记下来，初始化回调里会再调一次。
     */
    fun applyVoice(name: String) {
        preferredVoice = name
        val tts = engine ?: return
        if (!ready) return
        val voice = preferredVoice
            .takeIf { it.isNotBlank() }
            ?.let { wanted -> tts.voices?.firstOrNull { it.name == wanted } }
        if (voice != null) {
            tts.voice = voice
        } else {
            tts.language = preferredLocale()
        }
    }

    /** 念 / 停止念同一条消息。 */
    fun toggle(id: String, raw: String) {
        if (speakingId == id) {
            stop()
            return
        }
        speak(id, raw)
    }

    /**
     * 试听（设置页用）：临时切换到 [voiceName] 念一段样例。
     *
     * 刻意**不落库** —— 试听只是"听听看"，最后选哪个由用户点「确定」那一下决定。
     */
    fun preview(text: String, voiceName: String) {
        applyVoice(voiceName)
        speak(PreviewUtteranceId, text)
    }

    private fun speak(id: String, raw: String) {
        val text = prepareForSpeech(raw, filterStageDirections = true, normalizeProsody = true, words = SpeechWords.localized())
        if (text.isBlank()) {
            error = Res.get(R.string.tts_empty)
            return
        }
        val tts = engine
        if (tts == null || !ready) {
            if (initFailed) {
                // 引擎压根起不来：直接说清楚，别让按钮变成"点了没反应"
                pending = null
                error = Res.get(R.string.tts_unavailable)
                return
            }
            // 引擎还在初始化：先记下来，就绪后自动开口，不让用户再点一次
            pending = id to raw
            initialize()
            return
        }
        stop()
        error = null
        parts = speechParts(text, maxChars = minOf(240, TextToSpeech.getMaxSpeechInputLength()))
        if (parts.isEmpty()) {
            error = Res.get(R.string.tts_empty)
            return
        }
        speakingId = id
        playPart()
    }

    fun stop() {
        pending = null
        activeUtteranceId = null
        parts = emptyList()
        partIndex = 0
        paused = false
        runCatching { engine?.stop() }
        speakingId = null
    }

    fun consumeError() {
        error = null
    }

    fun release() {
        generation++
        stop()
        runCatching { engine?.shutdown() }
        engine = null
        ready = false
        initFailed = false
        speakingId = null
    }

    private fun preferredLocale(): Locale =
        if (Res.bool(R.bool.ui_is_cjk)) Locale.SIMPLIFIED_CHINESE else Locale.getDefault()

    private companion object {
        const val PreviewUtteranceId = "__preview__"
    }
}

/**
 * 一个可选的朗读音色（系统 TTS 引擎提供的）。
 *
 * 只收**与界面语言同语言**的音色：用户让模型念的正文多半就是界面语言，
 * 把几十种语言全列出来只会让选择变难。引擎里一个匹配的都没有时退回全量列表。
 */
internal data class SpeechVoice(
    /** 引擎里的机器标识，落库用它。 */
    val name: String,
    /** 给人看的名字（地区 + 是否需联网）。 */
    val label: String,
    /** 是否依赖网络合成（离线音色更稳、更快）。 */
    val needsNetwork: Boolean,
)

/**
 * 读系统里可用的音色。
 *
 * 必须**临时起一个 TTS 引擎**：`Voice` 列表只能从引擎实例上拿，没有静态查询接口。
 * 拿完立刻 `shutdown()` —— 设置页只是来列个清单，不该常驻第二个引擎。
 * 引擎起不来（设备没有 TTS 服务）返回空列表，界面据此给出"装一个 TTS 引擎"的提示。
 */
internal suspend fun loadSpeechVoices(context: Context): List<SpeechVoice> = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { continuation ->
        var engineRef: TextToSpeech? = null
        var resumed = false
        val engine = TextToSpeech(context) { status ->
            val voices = if (status == TextToSpeech.SUCCESS) engineRef?.voices.orEmpty() else emptySet()
            if (!resumed) {
                resumed = true
                continuation.resume(describeVoices(voices))
            }
            runCatching { engineRef?.shutdown() }
        }
        engineRef = engine
        continuation.invokeOnCancellation { runCatching { engine.shutdown() } }
    }
}

/**
 * 音色 → 展示用的清单。纯函数，可单测。
 *
 * 排序：离线优先（更稳、更快）、其次按地区名 —— 用户不该为了选个音色去猜
 * `zh-cn-x-ccc-network` 和 `zh-cn-x-ccc-local` 有什么区别。
 */
internal fun describeVoices(voices: Collection<Voice>): List<SpeechVoice> {
    if (voices.isEmpty()) return emptyList()
    val cjk = Res.bool(R.bool.ui_is_cjk)
    val displayLocale = if (cjk) Locale.SIMPLIFIED_CHINESE else Locale.getDefault()
    val wantedLanguage = if (cjk) "zh" else Locale.getDefault().language
    val online = Res.get(R.string.tts_voice_online)

    fun labelOf(voice: Voice): String {
        val place = voice.locale.getDisplayName(displayLocale).ifBlank { voice.locale.toLanguageTag() }
        return if (voice.isNetworkConnectionRequired) "$place · $online" else place
    }

    // 先按界面语言筛一层；引擎里没有对应语言的音色时才退回全量（总比"一个都没有"强）
    val candidates = voices.filter { it.locale.language == wantedLanguage }.ifEmpty { voices.toList() }
    val mapped = candidates
        .map { SpeechVoice(name = it.name, label = labelOf(it), needsNetwork = it.isNetworkConnectionRequired) }
        .sortedWith(compareBy({ it.needsNetwork }, { it.label }, { it.name }))

    // 同一个地区可能有多个音色（本地/联网/不同音质）：撞名时补上机器标识，否则没法区分
    val duplicated = mapped.groupingBy { it.label }.eachCount().filterValues { it > 1 }.keys
    return mapped.map { voice ->
        if (voice.label in duplicated) voice.copy(label = "${voice.label}（${voice.name}）") else voice
    }
}

/**
 * 把一段 markdown 正文变成**适合念出来**的纯文本。
 *
 * 剥掉：围栏代码块（整块）、行内代码的反引号、表格行、图片、链接语法
 * （保留链接文字）、引用与列表的记号、强调星号、标题井号。
 *
 * @param filterStageDirections 是否省略中英文圆括号内的简短单行动作描写。
 * @param normalizeProsody 是否规整易诱发气声/轻声的省略号、波浪号与长破折号。
 */
internal fun prepareForSpeech(
    markdown: String,
    filterStageDirections: Boolean = true,
    normalizeProsody: Boolean = false,
    words: SpeechWords? = null,
): String {
    if (markdown.isBlank()) return ""

    // 先排除不朗读的块，代码块中的未闭合括号不应影响后续正文。
    var fence: String? = null
    val visibleLines = AlieStickers.speechText(markdown).lineSequence().mapNotNull { line ->
        val before = fence
        fence = nextFence(fence, line)
        when {
            before == null && fence != null -> words?.codeNotice
            before != null || line.trimStart().startsWith("|") -> null
            line.trim().matches(Regex("""^([-*_])(\s*\1){2,}$""")) -> null
            else -> line
        }
    }
    val visibleMarkdown = emptySpeechLinkTargets(stripSpeechMetadata(visibleLines.joinToString("\n")))
    val lines = (if (filterStageDirections) emptySpeechParentheses(visibleMarkdown) else visibleMarkdown).lineSequence()

    val out = StringBuilder()
    lines.forEach { line ->
        val cleaned = flattenInline(line, filterStageDirections, normalizeProsody, words)
        if (line.isBlank()) {
            out.append('\n')
        } else if (cleaned.isNotEmpty()) {
            out.append(cleaned).append('\n')
        }
    }
    return out.toString()
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

/** 行内的 markdown 记号 → 纯文字。 */
private fun flattenInline(
    line: String,
    filterStageDirections: Boolean,
    normalizeProsody: Boolean,
    words: SpeechWords?,
): String {
    var text = line
    // 标题井号、引用尖角、列表符号
    text = text.replace(Regex("^\\s{0,3}#{1,6}\\s*"), "")
    text = text.replace(Regex("^\\s{0,3}>\\s?"), "")
    text = text.replace(Regex("^\\s{0,3}([-*+]|\\d+[.)])\\s+"), "")
    if (filterStageDirections) {
        text = stripSpeechCitations(text)
        text = SpeechLinkOrCode.replace(text) { match ->
            when {
                match.value.startsWith('`') -> match.value
                match.value.startsWith('!') -> ""
                else -> match.groupValues[1]
            }
        }
    } else {
        // 图片 → 丢弃；链接 → 只留文字
        text = text.replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), "")
        // Citation controls are visual metadata, not spoken words. Keep inline code literal.
        text = stripSpeechCitations(text)
        text = text.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")
    }
    // 保留行内代码中的强调与删除线符号。
    text = transformOutsideInlineCode(text) { segment ->
        verbalizeBasicMath(segment, CjkChar.containsMatchIn(line), words)
            .replace(Regex("\\*{1,3}([^*]+)\\*{1,3}"), "$1")
            .replace(Regex("_{1,3}([^_]+)_{1,3}"), "$1")
            .replace(Regex("~~([^~]+)~~"), "$1")
    }
    if (filterStageDirections) {
        text = removeEmptySpeechParentheses(text)
    }
    if (normalizeProsody) {
        text = normalizeSpeechProsody(text)
    }
    // 最后再去掉反引号，保留行内代码其余部分的符号。
    text = text.replace(Regex("`+([^`]*)`+"), "$1")
    // 结尾两个空格 = 硬换行，念的时候当作停顿
    return text.trimEnd()
}

private val SpeechLinkOrCode = Regex("""`+[^`]*`+|!?\[([^\]]*)\]\(\)""")
private val InlineCodeSpan = Regex("`+[^`]*`+")

private fun transformOutsideInlineCode(text: String, transform: (String) -> String): String {
    if ('`' !in text) return transform(text)
    val out = StringBuilder(text.length)
    var last = 0
    for (match in InlineCodeSpan.findAll(text)) {
        if (match.range.first > last) {
            out.append(transform(text.substring(last, match.range.first)))
        }
        out.append(match.value)
        last = match.range.last + 1
    }
    if (last < text.length) {
        out.append(transform(text.substring(last)))
    }
    return out.toString()
}

/** 先清空 Markdown 链接目标，再按普通括注规则处理可见的标签和正文。 */
private fun emptySpeechLinkTargets(text: String): String {
    if ("](" !in text) return text
    return buildString(text.length) {
        var i = 0
        var openBrackets = 0
        while (i < text.length) {
            val ch = text[i++]
            append(ch)
            if (ch == '[') openBrackets++
            if (ch == ']' && openBrackets > 0) {
                openBrackets--
                if (text.getOrNull(i) == '(') {
                    val end = afterSpeechLinkTarget(text, i + 1)
                    if (end == null) {
                        append(text, i, text.length)
                        break
                    }
                    append("()")
                    i = end
                }
            }
        }
    }
}

/** 地址中的转义字符、尖括号地址和引号标题中的括号都不改变链接目标的深度。 */
private fun afterSpeechLinkTarget(text: String, start: Int): Int? {
    var i = start
    while (i < text.length && text[i].isWhitespace()) i++
    var delimiter: Char? = null
    if (text.getOrNull(i) == '<') {
        delimiter = '>'
        i++
    }
    var depth = 1
    while (i < text.length) {
        val ch = text[i++]
        when {
            ch == '\\' -> if (i < text.length) i++
            delimiter != null -> if (ch == delimiter) delimiter = null
            ch == '(' -> depth++
            ch == ')' -> if (--depth == 0) return i
            depth == 1 && (ch == '"' || ch == '\'') && text[i - 2].isWhitespace() -> delimiter = ch
        }
    }
    return null
}

private val ShortSpeechAside = Regex("""（([^（）()\r\n]{1,30})）|\(([^（）()\r\n]{1,30})\)""")
private val StageDirection = Regex(
    """(?:(?:轻轻|轻|深深|不禁|悄悄|慢慢|有些|微微|温柔地)?(?:叹(?:了)?(?:口)?气|微笑|笑了笑|笑|点(?:了点)?头|摇(?:了摇)?头|低头|眨(?:了眨)?眼|耸(?:了耸)?肩|摸摸你的头|拍拍你的肩|拍了拍你的肩|想了想|认真脸|小声|轻声|把毛绒绒的尾巴卷过来)(?:[，、]认真补一句)?|(?:耳朵|尾巴)(?:「[^「」]{1,3}」地)?(?:立起来|竖起来|垂下来|摇了摇)|(?:smiles?|sighs?|nods?|waves?|shrugs?|laughs?|whispers?)(?: (?:softly|warmly|gently|quietly))?)""",
    RegexOption.IGNORE_CASE,
)

private fun emptySpeechParentheses(text: String): String =
    transformOutsideInlineCode(text) { segment ->
        ShortSpeechAside.replace(segment) { match ->
            val body = match.groupValues[1].ifEmpty { match.groupValues[2] }.trim()
            if (StageDirection.matches(body)) "（）" else match.value
        }
    }

private fun Char.isAsciiWordChar(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

private fun removeEmptySpeechParentheses(line: String): String {
    if ("()" !in line && "（）" !in line) return line
    val spoken = buildString(line.length) {
        var i = 0
        while (i < line.length) {
            if (line.startsWith("()", i) || line.startsWith("（）", i)) {
                i += 2
                if (lastOrNull()?.isAsciiWordChar() == true && line.getOrNull(i)?.isAsciiWordChar() == true) {
                    append(' ')
                }
            } else {
                append(line[i++])
            }
        }
    }
    return tidyAfterStageRemoval(spoken)
}

internal fun stripSpeechParentheses(text: String): String {
    val visible = emptySpeechLinkTargets(stripSpeechMetadata(text))
    return emptySpeechParentheses(visible).lineSequence().joinToString("\n", transform = ::removeEmptySpeechParentheses)
}

private fun tidyAfterStageRemoval(text: String): String {
    var result = text
        .replace(Regex(" {2,}"), " ")
        .replace(Regex("\\s+([，。！？；：、,.!?;:])"), "$1")
        .replace(Regex("^([\"“「『'‘]*)[，,、；;]+\\s*"), "$1")
        .replace(Regex("([。！？!?])[，,、]+"), "$1")
        .trim()
    if (result.all { it in "，。！？；：、,.!?;:…~～—\"“”'‘’「」『』 " }) {
        result = ""
    }
    return result
}

private val CjkChar = Regex("\\p{IsHan}")
private val EllipsisRun = Regex("(?:…+|\\.{3,})")
private val DecorativeTilde = Regex("(?<![0-9])[~～]+(?![0-9])")
private val LongDash = Regex("——+")

/**
 * 规整容易诱发豆包复刻模型气声、耳语或尾音塌陷的标点（省略号、尾缀波浪线、长破折号）。
 * 保留数字区间（如 `10~20`）与行内代码中的符号。
 */
internal fun normalizeSpeechProsody(line: String): String {
    val hasCjk = CjkChar.containsMatchIn(line)
    val comma = if (hasCjk) "，" else ", "
    val period = if (hasCjk) "。" else "."
    return transformOutsideInlineCode(line) { segment ->
        var s = EllipsisRun.replace(segment) { match ->
            val tail = segment.substring(match.range.last + 1).trim()
            if (tail.isEmpty() || tail.all { it in "\"”」』'’" }) period else comma
        }
        val afterEllipsis = s
        s = LongDash.replace(afterEllipsis) { match ->
            val before = afterEllipsis.substring(0, match.range.first).trim()
            val tail = afterEllipsis.substring(match.range.last + 1).trim()
            if (before.isEmpty() || tail.isEmpty()) "" else comma
        }
        val afterDash = s
        s = DecorativeTilde.replace(afterDash) { match ->
            val prev = afterDash.substring(0, match.range.first).trimEnd().lastOrNull()
            val next = afterDash.substring(match.range.last + 1).trimStart().firstOrNull()
            val punct = "，。！？；：、,.!?;:\"“”'‘’「」『』"
            if (prev != null && next != null && prev !in punct && next !in punct) comma else ""
        }
        s.replace(Regex("([，。！？,.!?]){2,}")) { it.groupValues[1] }
            .replace(Regex(" {2,}"), " ")
    }
}

// 引用标题是不可见的元数据。先整体移除，避免标题内未配对的括号影响后面的可读文字。
internal fun stripSpeechMetadata(text: String): String = withoutLocalCitationMarkers(text)

private val SpeechCitation = Regex(
    "`+[^`]*`+|" +
        "!?\\[(?:[\\s\\p{Zs}]*[0-9⁰¹²³⁴⁵⁶⁷⁸⁹₀₁₂₃₄₅₆₇₈₉]+[\\s\\p{Zs}]*|\\u202F[MC][0-9]+\\u202F)\\]\\([^)]*\\)|" +
        "(?:" + NumericWebCitation.pattern + ")(?!\\()",
    RegexOption.IGNORE_CASE,
)

internal fun stripSpeechCitations(text: String): String = SpeechCitation.replace(text) { match ->
    if (match.value.startsWith('`')) match.value else ""
}

/**
 * @param voiceName 用户选的音色（空 = 系统默认）。设置里换音色后立即生效，
 *   正在念的那一句不会被打断 —— 换音色不该像"点了停止"一样。
 */
@Composable
fun rememberSpeechOutput(voiceName: String = ""): SpeechOutputController {
    val context = LocalContext.current
    // 与语音输入同一个道理：TTS 引擎会持有 Context，别把 Activity 留在地基里
    val appContext = remember(context) { context.applicationContext }
    val controller = remember(appContext) { SpeechOutputController(appContext) }
    DisposableEffect(controller) {
        controller.initialize()
        onDispose { controller.release() }
    }
    LaunchedEffect(controller, voiceName) { controller.applyVoice(voiceName) }
    return controller
}
