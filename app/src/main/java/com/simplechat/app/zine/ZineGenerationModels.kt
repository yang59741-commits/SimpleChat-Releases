package com.simplechat.app.zine

enum class ZineGenStage { IDLE, COLLECT, SUMMARIZE, COVER, BIND, DONE, ERROR }

internal data class ZineEditorialInput(val raw: ZineCompiler.WeekRawData, val modelJson: String? = null) {
    fun withMemoryPermission(enabled: Boolean): ZineEditorialInput =
        if (enabled || raw.newMemoryCount == 0) this else ZineEditorialInput(raw.copy(memories = emptyList(), newMemoryCount = 0))
}

data class ZineGenProgress(
    val stage: ZineGenStage = ZineGenStage.IDLE,
    val detail: String = "",
    val resultIssueId: String? = null,
    val errorMessage: String? = null,
    val usedModelLabel: String = "",
    val coverRedrawingIssueId: String? = null,
) {
    val isRunning: Boolean
        get() = stage in setOf(ZineGenStage.COLLECT, ZineGenStage.SUMMARIZE, ZineGenStage.COVER, ZineGenStage.BIND)
}
