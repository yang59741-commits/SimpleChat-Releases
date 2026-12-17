package com.simplechat.app.net

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One user turn's memory tools, shared by both wire protocols. */
interface MemoryTools {
    val policy: String
    val cacheablePolicy: String get() = policy
    val dynamicPolicy: String get() = ""
    val definitions: List<ToolDto>
    /** 标记某工具为只读无副作用，供双协议流式循环安全并发执行。 */
    fun isReadOnly(name: String): Boolean = false
    suspend fun execute(name: String, arguments: String): String
    fun onToolBatchStart() {}
    fun onToolBatchEnd() {}
}

/** Dispatch each turn-local tool to its owner without changing either wire protocol. */
fun combineClientTools(vararg tools: MemoryTools?): MemoryTools? {
    val available = tools.filterNotNull().filter { it.definitions.isNotEmpty() }
    if (available.isEmpty()) return null
    if (available.size == 1) return available.single()
    val owners = linkedMapOf<String, MemoryTools>()
    available.forEach { owner -> owner.definitions.forEach { definition ->
        val name = (definition.function["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        require(name.isNotEmpty() && owners.put(name, owner) == null) { "Duplicate or missing client tool name" }
    } }
    return object : MemoryTools {
        override val cacheablePolicy: String =
            available.map { it.cacheablePolicy }.filter { it.isNotBlank() }.joinToString("\n\n")
        override val dynamicPolicy: String =
            available.map { it.dynamicPolicy }.filter { it.isNotBlank() }.joinToString("\n\n")
        override val policy: String =
            listOf(cacheablePolicy, dynamicPolicy).filter { it.isNotBlank() }.joinToString("\n\n")
        override val definitions: List<ToolDto> = available.flatMap { it.definitions }
        override fun isReadOnly(name: String): Boolean = owners[name]?.isReadOnly(name) == true
        override suspend fun execute(name: String, arguments: String): String =
            owners[name]?.execute(name, arguments) ?: "{\"status\":\"rejected\",\"reason\":\"本轮未提供此工具\"}"
        override fun onToolBatchStart() {
            available.forEach { it.onToolBatchStart() }
        }
        override fun onToolBatchEnd() {
            available.forEach { it.onToolBatchEnd() }
        }
    }
}
