package com.fieldaudio.analyzer.edit

import kotlin.math.pow

/** 对 [startFrame, endFrame) 施加 [db] 增益。 */
data class GainEdit(val startFrame: Long, val endFrame: Long, val db: Float) {
    init { require(endFrame >= startFrame) { "增益范围无效" } }
    val factor: Float get() = 10.0.pow(db / 20.0).toFloat()
}

/**
 * 一个文件的增益修改记录，支持多步撤销/重做。只应在主线程修改；
 * [edits] 每次变化都换成新的不可变列表，后台线程读取到的总是一致的快照。
 */
class EditHistory {
    @Volatile var edits: List<GainEdit> = emptyList()
        private set
    @Volatile var version: Int = 0
        private set
    private var redoStack: List<GainEdit> = emptyList()

    val canUndo: Boolean get() = edits.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** 新增一条修改，清空重做栈。 */
    fun push(e: GainEdit) {
        edits = edits + e
        redoStack = emptyList()
        version++
    }

    /** 撤销最后一条，返回被撤销的修改（供缓存按范围失效）；没有可撤销的返回 null。 */
    fun undo(): GainEdit? {
        val e = edits.lastOrNull() ?: return null
        edits = edits.dropLast(1)
        redoStack = redoStack + e
        version++
        return e
    }

    /** 重做最近撤销的一条，返回该修改；没有可重做的返回 null。 */
    fun redo(): GainEdit? {
        val e = redoStack.lastOrNull() ?: return null
        redoStack = redoStack.dropLast(1)
        edits = edits + e
        version++
        return e
    }

    fun clear() {
        edits = emptyList()
        redoStack = emptyList()
        version++
    }
}
