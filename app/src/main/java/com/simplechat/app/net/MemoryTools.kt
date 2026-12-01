package com.simplechat.app.net

/** One user turn's memory tools, shared by both wire protocols. */
interface MemoryTools {
    val policy: String
    val definitions: List<ToolDto>
    suspend fun execute(name: String, arguments: String): String
}

/** Dispatch each turn-local tool to its owner without changing either wire protocol. */
fun combineClientTools(vararg tools: MemoryTools?): MemoryTools? {
    val available = tools.filterNotNull().filter { it.definitions.isNotEmpty() }
    if (available.isEmpty()) return null
    if (available.size == 1) return available.single()
    val owners = linkedMapOf<String, MemoryTools>()
    available.forEach { owner -> owner.definitions.forEach { definition ->
        val name = (definition.function["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        require(name.isNotEmpty() && owners.put(name, owner) == null) { "Duplicate or missing client tool name" }
    } }
    return object : MemoryTools {
        override val policy = available.joinToString("\n\n") { it.policy }
        override val definitions = available.flatMap { it.definitions }
        override suspend fun execute(name: String, arguments: String): String =
            owners[name]?.execute(name, arguments) ?: "{\"status\":\"rejected\",\"reason\":\"本轮未提供此工具\"}"
    }
}
