package com.simplechat.app.ui.settings

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.balance.ImageLedgerSummary
import com.simplechat.app.balance.TokenLedger
import com.simplechat.app.balance.TokenLedgerReport
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.balance.TokenLedgerWindow
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val ENTRY_REFRESH_DELAY_MS = 220L
private const val TAB_SWITCH_FRESH_MS = 10_000L

private data class CachedLedgerSnapshot(
    val report: TokenLedgerReport,
    val imageSummary: ImageLedgerSummary,
    val loadedAtMs: Long,
)

private object TokenLedgerUiCache {
    @Volatile
    private var ownerIdentity: Int = 0
    private val byWindow = ConcurrentHashMap<TokenLedgerWindow, CachedLedgerSnapshot>()

    fun get(database: AppDatabase, window: TokenLedgerWindow): CachedLedgerSnapshot? {
        val id = System.identityHashCode(database)
        if (ownerIdentity != id) return null
        return byWindow[window]
    }

    fun put(
        database: AppDatabase,
        window: TokenLedgerWindow,
        report: TokenLedgerReport,
        imageSummary: ImageLedgerSummary,
        loadedAtMs: Long,
    ) {
        val id = System.identityHashCode(database)
        if (ownerIdentity != id) {
            synchronized(this) {
                if (ownerIdentity != id) {
                    byWindow.clear()
                    ownerIdentity = id
                }
            }
        }
        byWindow[window] = CachedLedgerSnapshot(report, imageSummary, loadedAtMs)
    }
}

/**
 * 余额与额度监控页内的「本地 Token 消费账本」卡片（7 天 / 30 天 / 全部）。
 */
@Composable
internal fun TokenLedgerSection(
    database: AppDatabase,
    ledgerStore: TokenLedgerStore,
    refresh: Int = 0,
) {
    val colors = LocalChatColors.current
    var estimatePrice by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var editingPrice by remember { mutableStateOf(false) }
    if (editingPrice) com.simplechat.app.ui.common.AppTextInputDialog(
        title = stringResource(R.string.ledger_unit_price), initial = estimatePrice, onDismiss = { editingPrice = false },
        onConfirm = { raw ->
            val price = raw.toDoubleOrNull()
            if (price == null || price.isFinite() && price >= 0) estimatePrice = if (price == null) "" else raw
            editingPrice = false
        },
    )
    var window by remember { mutableStateOf(TokenLedgerWindow.DAYS_7) }
    val initialSnapshot = remember(database) { TokenLedgerUiCache.get(database, TokenLedgerWindow.DAYS_7) }
    var report by remember(database) { mutableStateOf(initialSnapshot?.report) }
    var imageSummary by remember(database) { mutableStateOf(initialSnapshot?.imageSummary) }
    val enteredAtUptimeMs = remember(database) { SystemClock.uptimeMillis() }
    var refreshedAfterEntry by remember(database) { mutableStateOf(false) }

    LaunchedEffect(database, ledgerStore, window, refresh) {
        val cached = TokenLedgerUiCache.get(database, window)
        if (cached != null) {
            report = cached.report
            imageSummary = cached.imageSummary
        }
        // 切进余额页时先展示缓存，等滑入转场 (~220ms) 结束后再后台静默刷新最新统计，避免动画中段撑高重排
        val remainingSettleMs = ENTRY_REFRESH_DELAY_MS - (SystemClock.uptimeMillis() - enteredAtUptimeMs)
        if (remainingSettleMs > 0L) {
            delay(remainingSettleMs)
        }
        val now = System.currentTimeMillis()
        if (refresh == 0 && refreshedAfterEntry && cached != null && now - cached.loadedAtMs < TAB_SWITCH_FRESH_MS) {
            return@LaunchedEffect
        }
        val since = window.sinceEpochMs(now)
        val (computed, computedImages) = withContext(Dispatchers.IO) {
            val entries = ledgerStore.readSince(since)
            val imgEntries = ledgerStore.readImagesSince(since)
            val dbRows = runCatching { database.messageDao().tokenUsageRowsSince(since) }.getOrDefault(emptyList())
            val titles = runCatching { database.conversationDao().allLinkedHeaders() }
                .getOrDefault(emptyList())
                .associate { it.id to it.title }
            TokenLedger.aggregate(
                entries = entries,
                dbRows = dbRows,
                conversationTitles = titles,
                sinceEpochMs = since,
            ) to TokenLedger.aggregateImages(imgEntries, since)
        }
        TokenLedgerUiCache.put(database, window, computed, computedImages, System.currentTimeMillis())
        refreshedAfterEntry = true
        report = computed
        imageSummary = computedImages
    }

    SettingsSectionLabel(
        modifier = Modifier.guideAnchor(GuideTarget.BalanceLedger),
        text = stringResource(R.string.ledger_section_title),
        help = stringResource(R.string.ledger_footnote),
    )

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ── 时间范围切换：7 天 / 30 天 / 全部 ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(PillShape)
                    .background(colors.fieldBackground)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                listOf(
                    TokenLedgerWindow.DAYS_7 to R.string.ledger_window_7d,
                    TokenLedgerWindow.DAYS_30 to R.string.ledger_window_30d,
                    TokenLedgerWindow.ALL to R.string.ledger_window_all,
                ).forEach { (option, labelRes) ->
                    val selected = window == option
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(PillShape)
                            .background(if (selected) colors.card else colors.fieldBackground)
                            .clickable { window = option }
                            .padding(vertical = 6.dp),
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) {
                                colors.sayText
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }

            val current = report
            val imgs = imageSummary
            if (current == null) {
                Text(
                    text = stringResource(R.string.ledger_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (current.isEmpty && (imgs == null || imgs.isEmpty)) {
                Text(
                    text = stringResource(R.string.ledger_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                if (!current.isEmpty) {
                // ── 总量指标三栏 ──
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LedgerMetricTile(
                        label = stringResource(R.string.ledger_metric_input),
                        value = TokenLedger.formatCount(current.totalInputTokens),
                        modifier = Modifier.weight(1f),
                    )
                    LedgerMetricTile(
                        label = stringResource(R.string.ledger_metric_output),
                        value = TokenLedger.formatCount(current.totalOutputTokens),
                        modifier = Modifier.weight(1f),
                    )
                    LedgerMetricTile(
                        label = stringResource(R.string.ledger_metric_cache),
                        value = current.cacheHitRate?.let { "${(it * 100f).roundToInt()}%" } ?: "—",
                        modifier = Modifier.weight(1f),
                    )
                }

                if (current.estimatedSavedTokens > 0L) {
                    val price = estimatePrice.toDoubleOrNull()
                    androidx.compose.material3.TextButton(onClick = { editingPrice = true }) {
                        Text(if (price == null) stringResource(R.string.ledger_estimate_price) else
                            stringResource(R.string.ledger_cost_estimate, current.estimatedSavedTokens * price / 1_000_000))
                    }
                    Text(
                        text = stringResource(
                            R.string.ledger_cache_saved_hint,
                            TokenLedger.formatCount(current.totalCacheReadTokens),
                            TokenLedger.formatCount(current.estimatedSavedTokens),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                // ── 按模型拆分 ──
                if (current.byModel.isNotEmpty()) {
                    RowDivider(0.dp)
                    Text(
                        text = stringResource(R.string.ledger_by_model),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        current.byModel.take(8).forEach { row ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = row.model,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.ledger_model_row_stat,
                                            TokenLedger.formatCount(row.totalTokens),
                                            (row.share * 100f).roundToInt(),
                                        ),
                                        style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(colors.fieldBackground),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(row.share.coerceIn(0.03f, 1f))
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(MaterialTheme.colorScheme.primary),
                                    )
                                }
                            }
                        }
                    }
                }

                // ── Top 会话排行 ──
                if (current.topConversations.isNotEmpty()) {
                    RowDivider(0.dp)
                    Text(
                        text = stringResource(R.string.ledger_top_conversations),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        current.topConversations.forEach { conv ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = when {
                                        conv.conversationId == "__settings_assistant__" -> stringResource(R.string.ledger_settings_assistant)
                                        conv.title.isBlank() -> stringResource(R.string.ledger_deleted_chat)
                                        else -> conv.title
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.ledger_conv_row_stat,
                                        TokenLedger.formatCount(conv.totalTokens),
                                        conv.turns,
                                    ),
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                }
                if (imgs != null && !imgs.isEmpty) {
                    if (!current.isEmpty) RowDivider(0.dp)
                    Text(
                        text = stringResource(R.string.ledger_image_section),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LedgerMetricTile(
                            label = stringResource(R.string.ledger_image_number),
                            value = stringResource(R.string.ledger_image_count, imgs.imageCount),
                            modifier = Modifier.weight(1f),
                        )
                        LedgerMetricTile(
                            label = stringResource(R.string.ledger_image_refs, imgs.referenceCount),
                            value = if (imgs.unknownPriceCount == imgs.imageCount) "—" else stringResource(R.string.ledger_image_cost, imgs.estimatedYuan),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (imgs.unknownPriceCount > 0) {
                        Text(stringResource(R.string.ledger_image_unknown_cost_count, imgs.unknownPriceCount), style = MaterialTheme.typography.bodySmall, color = colors.actionText)
                    }
                }
            }
        }
    }
}

@Composable
private fun LedgerMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.fieldBackground)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.merge(TabularNumbers),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
