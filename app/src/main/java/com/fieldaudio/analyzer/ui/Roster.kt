package com.fieldaudio.analyzer.ui

/** 同时打开的文件数上限。 */
const val MAX_FILES = 10

/** 打开的文件编号 1..[MAX_FILES]，同时决定文件颜色。 */
@JvmInline
value class FileId(val n: Int) {
    val label: String get() = n.toString()
}

data class RosterEntry(val id: FileId, val name: String, val shown: Boolean)

/**
 * 打开文件的清单（不可变，纯逻辑）：编号分配、是否显示、基准文件、当前文件。
 * 新文件取最小空闲编号；只有前两个自动显示；第一个文件成为基准；显示的新文件成为当前文件。
 */
data class Roster(
    val entries: List<RosterEntry> = emptyList(),
    val baseline: FileId? = null,
    val current: FileId? = null,
) {
    val shownIds: List<FileId> get() = entries.filter { it.shown }.map { it.id }

    fun freeSlots(): Int = MAX_FILES - entries.size

    fun entry(id: FileId): RosterEntry? = entries.firstOrNull { it.id == id }

    fun add(name: String): Pair<Roster, FileId>? {
        if (freeSlots() <= 0) return null
        val used = entries.map { it.id.n }.toSet()
        val id = FileId((1..MAX_FILES).first { it !in used })
        val e = RosterEntry(id, name, shown = shownIds.size < 2)
        val list = (entries + e).sortedBy { it.id.n }
        // 新文件显示时成为当前文件；不显示的不抢（没有当前文件时除外）
        val cur = if (e.shown || current == null) id else current
        return Roster(list, baseline ?: id, cur) to id
    }

    fun remove(id: FileId): Roster {
        val list = entries.filter { it.id != id }
        val base = if (baseline == id) list.firstOrNull()?.id else baseline
        val cur = if (current == id) (list.firstOrNull { it.shown } ?: list.firstOrNull())?.id else current
        return Roster(list, base, cur)
    }

    fun setShown(id: FileId, shown: Boolean): Roster =
        copy(entries = entries.map { if (it.id == id) it.copy(shown = shown) else it })

    fun setBaseline(id: FileId): Roster = if (entry(id) == null) this else copy(baseline = id)

    fun setCurrent(id: FileId): Roster = if (entry(id) == null) this else copy(current = id)
}

/**
 * 已收下、但还没进 [Roster] 的文件数（排队中、解码中、等 PCM 参数），一起计入 [MAX_FILES] 上限。
 * 只在主线程使用。
 */
class OpenQueue {
    var inFlight = 0
        private set

    /** 本次能收下几个（其余忽略）。 */
    fun admit(requested: Int, openCount: Int): Int {
        val n = minOf(requested, maxOf(0, MAX_FILES - openCount - inFlight))
        inFlight += n
        return n
    }

    /** 一个收下的文件处理完了（打开成功、失败、取消或跳过）。 */
    fun done() { if (inFlight > 0) inFlight-- }
}
