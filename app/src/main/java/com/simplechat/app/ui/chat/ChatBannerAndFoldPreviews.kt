package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.settings.ChatTroubleshootBanner
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

@Preview(name = "Chat banner & folded tail · day", locale = "zh", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewChatBannerAndFoldedTailDay() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        PreviewChatBannerAndFoldedTailHost()
    }
}

@Composable
private fun PreviewChatBannerAndFoldedTailHost() {
    val colors = LocalChatColors.current
    val sampleMutations = listOf(
        MemoryMutation("saved", "m1", "日记", "高中时写过很长一段时间的日记", operationId = "op1"),
        MemoryMutation("saved", "m2", "模板", "偏好使用预制模板辅助描述", operationId = "op2"),
        MemoryMutation("updated", "m3", "蜡笔", "偏爱手绘蜡笔与暖纸手账风格", operationId = "op3"),
        MemoryMutation("saved", "m4", "打卡", "保持按时完成每日目标", operationId = "op4"),
        MemoryMutation("saved", "m5", "晚安", "睡前互道晚安并确认次日计划", operationId = "op5"),
    )
    val sampleRefs = listOf(
        LocalReference("memory", "m1", "日记", "高中时写过很长一段时间的日记，高考后搁置了很久。", alias = "M1"),
        LocalReference("memory", "m2", "模板", "偏好使用预制模板辅助描述，降低表达门槛。", alias = "M2"),
        LocalReference("memory", "m3", "蜡笔", "希望手账与卡片保持真实手绘蜡笔质感。", alias = "M3"),
        LocalReference("conversation", "msg-1", "视觉改造讨论", "上一次讨论了模型管理页与周刊封面的手绘细节。", "conv-1", alias = "C1"),
        LocalReference("memory", "m5", "晚安", "每晚十一点半互道晚安并安排次日事项。", alias = "M4"),
    )
    val liveOps = sampleMutations.associate { it.memoryId to it.operationId }
    val liveIds = sampleMutations.mapTo(hashSetOf()) { it.memoryId }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .paper()
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "好了，已经把这些偏好记下来，同时也顺带参考了你之前提过的手账习惯和讨论记录。",
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )

        // 5 条记忆变动 -> 默认展示前 2 条 + 折叠开关
        MemoryMutationPills(
            mutations = sampleMutations,
            onOpen = {},
            liveMemoryUndoOperations = liveOps,
            liveMemoryIds = liveIds,
        )

        // 5 条引用卡片 -> 默认展示首条记忆和首条会话引用，折叠其余 3 条
        LocalReferenceCards(
            sources = sampleRefs,
            onOpen = {},
        )

        Spacer(Modifier.weight(1f))

        // 存入记忆成功气泡（5 秒自动消失，无 ✕，无多余排查按钮）
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.onSurface, RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "已存入 2 条记忆",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp),
                    color = colors.card,
                )
            }
        }

        // 报错排查条（按钮在消息右侧，无手动 ✕，5 秒后自动收起）
        ChatTroubleshootBanner(
            message = "请求失败（400）：当前协议通道不支持所选推理参数",
            onTroubleshoot = {},
        )

        Spacer(Modifier.height(4.dp))
    }
}
