package com.lw5.opc

enum class Status(val label: String) {
    UNKNOWN("待确认"), RUNNING("运行中"), STOPPED("已关闭"), STARTING("启动中"),
    STOPPING("关闭中"), OFFLINE("连接失败"), ERROR("状态异常"), UNSET("未配置")
}

data class CommandResult(val exit: Int, val output: String)
data class Snapshot(val status: Status, val message: String = "", val time: Long = 0)

fun serviceState(result: CommandResult): Status {
    val s = result.output.lowercase().trim()
    if (result.exit !in 0..3 || s.isBlank() || "not found" in s || "permission denied" in s)
        return Status.UNKNOWN
    if (Regex("""\b(failed|error|crashed)\b""").containsMatchIn(s)) return Status.ERROR
    if (Regex("""\b(stopped|inactive|not running|not active)\b""").containsMatchIn(s)) return Status.STOPPED
    if ("no instances" in s) return Status.UNKNOWN
    if (result.exit == 0 && Regex("""\b(running|active)\b""").containsMatchIn(s)) return Status.RUNNING
    return Status.UNKNOWN
}

fun opposite(state: Status): Status? = when (state) {
    Status.RUNNING -> Status.STOPPED
    Status.STOPPED -> Status.RUNNING
    else -> null
}

fun commandFor(target: Status) = when (target) {
    Status.RUNNING -> "uci set openclash.config.enable=1 && uci commit openclash && /etc/init.d/openclash start"
    Status.STOPPED -> "uci set openclash.config.enable=0 && uci commit openclash && /etc/init.d/openclash stop"
    else -> error("没有明确的目标状态")
}
