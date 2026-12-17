package com.simplechat.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import com.simplechat.app.data.ApiImage
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class VaultCardKind { CHARACTER, STYLE }

/**
 * 全 App 通用的「视觉记忆库」卡片（角色卡 / 画风卡）。
 *
 * - [fromReward] 为 true 表示直接活挂自「每日打卡奖励」设置（零迁移、实时同步，只读引用原目录文件）；
 * - 否则由用户自建或从满意画作一键保存/提炼，文件存在 `filesDir/visual-vault/` 并自动进 ZIP 备份。
 */
@Serializable
data class VaultCard(
    val id: String = UUID.randomUUID().toString(),
    val kind: VaultCardKind,
    val name: String,
    val note: String = "",
    val imageFiles: List<String> = emptyList(),
    val paletteHex: List<String> = emptyList(),
    val fromReward: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
) {
    /** 给工具协议用的稳定标识（不含文件路径）。 */
    val toolId: String
        get() = when (kind) {
            VaultCardKind.CHARACTER -> "vault:char:$id"
            VaultCardKind.STYLE -> "vault:style:$id"
        }
}

data class VisualVaultState(
    val characters: List<VaultCard> = emptyList(),
    val styles: List<VaultCard> = emptyList(),
) {
    val all: List<VaultCard> get() = characters + styles
    val isEmpty: Boolean get() = characters.isEmpty() && styles.isEmpty()
}

@Serializable
data class BackupVisualVault(
    val cards: List<VaultCard> = emptyList(),
)

/** 纯 JVM 可测的 5 色手账色板提取器。 */
object VisualVaultPalette {

    /** 从 ARGB 像素数组中提取最多 5 个视觉区分度高的主色 `#RRGGBB`。 */
    fun extractFromPixels(argb: IntArray, maxColors: Int = 5): List<String> {
        if (argb.isEmpty() || maxColors <= 0) return emptyList()
        val buckets = HashMap<Int, LongArray>() // bucketKey -> [count, sumR, sumG, sumB]
        for (px in argb) {
            val a = (px ushr 24) and 0xFF
            if (a < 180) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            // 跳过接近纯白与纯黑的背景噪点，保留更有情绪的色相
            if (maxC < 28 || (minC > 235 && maxC - minC < 16)) continue
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            val acc = buckets.getOrPut(key) { LongArray(4) }
            acc[0]++
            acc[1] += r
            acc[2] += g
            acc[3] += b
        }
        val ranked = buckets.values
            .sortedByDescending { it[0] }
            .map { acc ->
                val count = acc[0].coerceAtLeast(1L)
                Triple((acc[1] / count).toInt(), (acc[2] / count).toInt(), (acc[3] / count).toInt())
            }
        val picked = mutableListOf<Triple<Int, Int, Int>>()
        for (rgb in ranked) {
            if (picked.size >= maxColors) break
            val distinct = picked.none { existing ->
                abs(existing.first - rgb.first) + abs(existing.second - rgb.second) + abs(existing.third - rgb.third) < 72
            }
            if (distinct) picked += rgb
        }
        if (picked.isEmpty() && ranked.isNotEmpty()) picked += ranked.first()
        return picked.map { (r, g, b) -> String.format(Locale.US, "#%02X%02X%02X", r, g, b) }
    }

    internal fun extractFromBitmap(bitmap: Bitmap, maxColors: Int = 5): List<String> {
        val longest = max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val scale = (64f / longest).coerceAtMost(1f)
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val sample = if (w == bitmap.width && h == bitmap.height) bitmap
        else Bitmap.createScaledBitmap(bitmap, w, h, true)
        return try {
            val pixels = IntArray(w * h)
            sample.getPixels(pixels, 0, w, 0, 0, w, h)
            extractFromPixels(pixels, maxColors)
        } finally {
            if (sample !== bitmap) sample.recycle()
        }
    }
}

/** 将已选素材卡（角色卡/画风卡）与可选今日天气自然拼进生图提示词。 */
object VisualVaultPrompt {

    /**
     * @param basePrompt 用户原始提示词
     * @param cards 本次挂载的素材卡（按参考图插入顺序）
     * @param refRanges 每张素材卡对应的参考图 1-based 编号范围（如 `1..3`）
     * @param weatherNote 可选实时天气描述（如 `"小雨 16°C"`）
     */
    fun compose(
        basePrompt: String,
        cards: List<VaultCard>,
        refRanges: Map<String, IntRange>,
        weatherNote: String? = null,
    ): String {
        val cleanPrompt = basePrompt.trim()
        if (cards.isEmpty() && weatherNote.isNullOrBlank()) return cleanPrompt
        val prefix = buildList {
            cards.forEach { card ->
                val range = refRanges[card.id]
                val refSpan = when {
                    range == null || range.isEmpty() -> null
                    range.first == range.last -> "图${range.first}"
                    else -> "图${range.first}-图${range.last}"
                }
                when (card.kind) {
                    VaultCardKind.CHARACTER -> {
                        val header = if (refSpan != null) "保持${refSpan}中角色「${card.name}」的五官、发型与穿搭设定" else "角色「${card.name}」"
                        add(if (card.note.isNotBlank()) "$header（${card.note.trim()}）" else header)
                    }
                    VaultCardKind.STYLE -> {
                        val header = if (refSpan != null) "严格参考${refSpan}的「${card.name}」画风、笔触与质感" else "采用「${card.name}」画风"
                        val palette = card.paletteHex.takeIf { it.isNotEmpty() }?.joinToString("、")?.let { "，主色调参考 $it" }.orEmpty()
                        val note = card.note.trim().takeIf { it.isNotEmpty() }?.let { "（$it）" }.orEmpty()
                        add("$header$note$palette")
                    }
                }
            }
            weatherNote?.trim()?.takeIf { it.isNotEmpty() }?.let { add("环境天气氛围：$it") }
        }
        return if (prefix.isEmpty()) cleanPrompt else prefix.joinToString("；") + "。\n" + cleanPrompt
    }
}

@Serializable
private data class VaultDiskBundle(
    val version: Int = 1,
    val cards: List<VaultCard> = emptyList(),
)

/**
 * 全 App 视觉记忆库存储门面：
 * - 自动融合 [RewardStore] 的角色定妆照（最多 3 角度）与画风卡（最多 6 套）；
 * - 支持在 `filesDir/visual-vault/` 下新建、保存与提炼自定义角色卡与画风卡。
 */
class VisualVaultStore(
    filesDir: File,
    private val rewardDir: File,
    private val readRewardSettings: () -> RewardSettings,
    private val rewardFlow: Flow<RewardState>? = null,
    private val defaultCharacterName: () -> String = { "阿烈" },
    private val characterNameFlow: Flow<String>? = null,
) {
    constructor(
        context: Context,
        rewardStore: RewardStore,
        defaultCharacterName: () -> String = {
            com.simplechat.app.data.LocaleHelper.localizedContext(context.applicationContext)
                .getString(com.simplechat.app.R.string.assistant_default_name)
        },
        characterNameFlow: Flow<String>? = null,
    ) : this(
        filesDir = context.applicationContext.filesDir,
        rewardDir = rewardStore.dir,
        readRewardSettings = { rewardStore.read().settings },
        rewardFlow = rewardStore.flow,
        defaultCharacterName = defaultCharacterName,
        characterNameFlow = characterNameFlow,
    )

    val dir: File = File(filesDir, "visual-vault")
    private val stateFile: File = File(dir, "vault.json")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile
    private var loaded = false
    @Volatile
    private var pendingWriteJob: Job? = null
    private val customCards = MutableStateFlow<List<VaultCard>>(emptyList())

    init {
        persistScope.launch(Dispatchers.IO) { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            customCards.value = loadCustomFromDisk()
            loaded = true
        }
    }

    fun flow(): Flow<VisualVaultState> = flow {
        ensureLoaded()
        val upstream = when {
            characterNameFlow != null && rewardFlow != null ->
                combine(rewardFlow, customCards, characterNameFlow) { reward, custom, charName ->
                    merge(reward.settings, custom, charName)
                }
            characterNameFlow != null ->
                combine(customCards, characterNameFlow) { custom, charName ->
                    merge(readRewardSettings(), custom, charName)
                }
            rewardFlow != null ->
                rewardFlow.combine(customCards) { reward, custom ->
                    merge(reward.settings, custom)
                }
            else ->
                customCards.map { merge(readRewardSettings(), it) }
        }
        emitAll(upstream)
    }.flowOn(Dispatchers.IO)

    fun read(): VisualVaultState {
        ensureLoaded()
        return merge(readRewardSettings(), customCards.value)
    }

    fun resolveFile(card: VaultCard, fileName: String): File? {
        if (!PersonalArchive.isSafeName(fileName) || (!card.fromReward && !isCustomImageName(fileName))) return null
        val base = if (card.fromReward) rewardDir else dir
        return File(base, fileName).takeIf { it.isFile }
    }

    /** 读取一张素材卡包含的全部参考图（内联 Base64，可直接送生图或挂参考图条）。 */
    suspend fun loadAttachments(card: VaultCard): List<Attachment> = withContext(Dispatchers.IO) {
        card.imageFiles.mapNotNull { fileName ->
            val file = resolveFile(card, fileName) ?: return@mapNotNull null
            val bytes = runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val mime = ApiImage.detect(bytes).mime ?: return@mapNotNull null
            val size = com.simplechat.app.data.import.imageSizeOf(bytes)
            Attachment(
                kind = Attachment.Kind.IMAGE,
                name = "${card.name}-$fileName",
                mime = mime,
                data = Base64.getEncoder().encodeToString(bytes),
                width = size?.first ?: 0,
                height = size?.second ?: 0,
            )
        }
    }

    /** 从任意生成图/附件一键存为「角色卡」或「提炼画风卡」（画风卡自动提 5 色蜡笔色板）。 */
    suspend fun saveCardFromAttachment(
        context: Context,
        kind: VaultCardKind,
        name: String,
        note: String,
        image: Attachment,
    ): VaultCard = withContext(Dispatchers.IO) {
        val inline = AttachmentFiles.materialize(context, image)
        require(inline.isImage && inline.data.isNotBlank()) { "无法读取图片" }
        saveCard(kind = kind, name = name, note = note, images = listOf(inline))
    }

    suspend fun saveCard(
        kind: VaultCardKind,
        name: String,
        note: String,
        images: List<Attachment>,
        paletteOverride: List<String>? = null,
    ): VaultCard = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifBlank { if (kind == VaultCardKind.CHARACTER) "角色卡" else "画风卡" }
        val limit = if (kind == VaultCardKind.CHARACTER) MAX_CHARACTER_IMAGES else 1
        val id = UUID.randomUUID().toString()
        val savedFiles = mutableListOf<String>()
        var extractedPalette = paletteOverride.orEmpty()
        dir.mkdirs()
        try {
            images.filter { it.isImage && it.data.isNotBlank() }.take(limit).forEachIndexed { idx, att ->
                val raw = Base64.getDecoder().decode(att.data)
                if (kind == VaultCardKind.STYLE && extractedPalette.isEmpty()) {
                    extractedPalette = runCatching {
                        BitmapFactory.decodeByteArray(raw, 0, raw.size)?.let { bmp ->
                            try { VisualVaultPalette.extractFromBitmap(bmp) } finally { bmp.recycle() }
                        }.orEmpty()
                    }.getOrDefault(emptyList())
                }
                val compressed = compressForVault(raw)
                val ext = when (ApiImage.detect(compressed)) {
                    ApiImage.Format.PNG -> "png"
                    ApiImage.Format.WEBP -> "webp"
                    ApiImage.Format.GIF -> "gif"
                    ApiImage.Format.JPEG -> "jpg"
                    else -> error("无法读取图片")
                }
                val fileName = "vault-${kind.name.lowercase()}-$id-$idx.$ext"
                savedFiles += fileName
                File(dir, fileName).writeBytes(compressed)
            }
            val card = VaultCard(
                id = id,
                kind = kind,
                name = cleanName,
                note = note.trim(),
                imageFiles = savedFiles,
                paletteHex = extractedPalette,
                fromReward = false,
            )
            synchronized(this@VisualVaultStore) {
                ensureLoaded()
                val next = customCards.value + card
                persistCustom(next)
            }
            card
        } catch (error: Exception) {
            savedFiles.forEach { File(dir, it).delete() }
            throw error
        }
    }

    fun editCustomCard(id: String, name: String, note: String) = synchronized(this) {
        ensureLoaded()
        require(name.isNotBlank())
        persistCustom(customCards.value.map { card ->
            if (card.id == id && !card.fromReward) card.copy(name = name.trim(), note = note.trim()) else card
        })
    }

    fun deleteCustomCard(id: String) = synchronized(this) {
        ensureLoaded()
        val current = customCards.value
        val target = current.firstOrNull { it.id == id && !it.fromReward } ?: return@synchronized
        val next = current.filterNot { it.id == id }
        val retained = next.flatMap { it.imageFiles }.toSet()
        val toDelete = target.imageFiles.filter { isCustomImageName(it) && it !in retained }.map { File(dir, it) }
        persistCustom(next, toDelete)
    }

    fun snapshotForBackup(): BackupVisualVault? {
        ensureLoaded()
        val cards = customCards.value.filterNot { it.fromReward }
        return if (cards.isEmpty()) null else BackupVisualVault(cards)
    }

    fun restore(incoming: BackupVisualVault): Int = synchronized(this) {
        ensureLoaded()
        val current = customCards.value
        val existingIds = current.mapTo(HashSet()) { it.id }
        val additions = incoming.cards.filter { card ->
            !card.fromReward &&
                card.id.isNotBlank() && card.id != REWARD_CHARACTER_ID && !card.id.startsWith("reward-style-") &&
                card.name.isNotBlank() &&
                card.imageFiles.all { isCustomImageName(it) && File(dir, it).isFile } && existingIds.add(card.id)
        }
        if (additions.isNotEmpty()) {
            persistCustom(current + additions)
        }
        additions.size
    }

    private fun merge(
        reward: RewardSettings,
        custom: List<VaultCard>,
        characterNameOverride: String? = null,
    ): VisualVaultState {
        val chars = mutableListOf<VaultCard>()
        val styles = mutableListOf<VaultCard>()

        val rewardChars = reward.characterRefs.filter { PersonalArchive.isSafeName(it) && File(rewardDir, it).isFile }
        if (rewardChars.isNotEmpty() || reward.characterNote.isNotBlank()) {
            val resolvedCharacterName = characterNameOverride?.trim()?.ifBlank { null }
                ?: defaultCharacterName().trim().ifBlank { "阿烈" }
            chars += VaultCard(
                id = REWARD_CHARACTER_ID,
                kind = VaultCardKind.CHARACTER,
                name = resolvedCharacterName,
                note = reward.characterNote,
                imageFiles = rewardChars,
                fromReward = true,
                createdAt = 0L,
            )
        }
        reward.styles.filterNot { it.isEmpty }.forEachIndexed { idx, style ->
            val refFile = style.ref?.takeIf { PersonalArchive.isSafeName(it) && File(rewardDir, it).isFile }
            if (refFile != null || style.note.isNotBlank()) {
                styles += VaultCard(
                    id = "reward-style-${style.id}",
                    kind = VaultCardKind.STYLE,
                    name = style.note.trim().take(12).ifBlank { "画风 ${idx + 1}" },
                    note = style.note.trim(),
                    imageFiles = listOfNotNull(refFile),
                    fromReward = true,
                    createdAt = idx.toLong(),
                )
            }
        }
        custom.forEach { card ->
            val validFiles = card.imageFiles.filter { isCustomImageName(it) && File(dir, it).isFile }
            if (validFiles.isEmpty() && card.note.isBlank()) return@forEach
            val cleaned = card.copy(imageFiles = validFiles, fromReward = false)
            if (cleaned.kind == VaultCardKind.CHARACTER) chars += cleaned else styles += cleaned
        }
        return VisualVaultState(characters = chars, styles = styles)
    }

    private fun compressForVault(raw: ByteArray): ByteArray {
        return runCatching {
            val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return raw
            try {
                val longest = max(decoded.width, decoded.height)
                val scaled = if (longest > MAX_VAULT_EDGE) {
                    val ratio = MAX_VAULT_EDGE.toFloat() / longest
                    Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * ratio).roundToInt().coerceAtLeast(1),
                        (decoded.height * ratio).roundToInt().coerceAtLeast(1),
                        true,
                    )
                } else decoded
                try {
                    val out = ByteArrayOutputStream()
                    if (MediaApi.hasTransparentPixels(scaled)) {
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } else {
                        scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
                    }
                    out.toByteArray().takeIf { it.isNotEmpty() } ?: raw
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
            } finally {
                decoded.recycle()
            }
        }.getOrDefault(raw)
    }

    @Synchronized
    private fun loadCustomFromDisk(): List<VaultCard> {
        if (!stateFile.isFile) return emptyList()
        return runCatching {
            json.decodeFromString(VaultDiskBundle.serializer(), stateFile.readText(Charsets.UTF_8)).cards
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun persistCustom(cards: List<VaultCard>, filesToDelete: List<File> = emptyList()) {
        loaded = true
        customCards.value = cards
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                writeCustomToDisk(cards, filesToDelete)
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            writeCustomToDisk(cards, filesToDelete)
        }
    }

    private fun writeCustomToDisk(cards: List<VaultCard>, filesToDelete: List<File>) {
        dir.mkdirs()
        val tmp = File(dir, "vault.json.tmp")
        val payload = json.encodeToString(VaultDiskBundle(cards = cards))
        tmp.writeText(payload, Charsets.UTF_8)
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(payload, Charsets.UTF_8)
            tmp.delete()
        }
        filesToDelete.forEach { runCatching { it.delete() } }
    }

    private fun isMainThread(): Boolean = try {
        Looper.getMainLooper()?.thread === Thread.currentThread()
    } catch (_: Throwable) {
        false
    }

    companion object {
        fun isCustomImageName(name: String): Boolean = PersonalArchive.isSafeName(name) &&
            name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif")

        const val REWARD_CHARACTER_ID = "reward-character"
        const val MAX_CHARACTER_IMAGES = 3
        private const val MAX_VAULT_EDGE = 1280
    }
}
