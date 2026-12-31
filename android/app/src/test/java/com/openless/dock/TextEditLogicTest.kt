package com.openless.dock

import com.openless.dock.model.TextEditLogic
import com.openless.dock.model.TextUndoStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextEditLogicTest {

    @Test
    fun backspaceDeletesLastCharWhenSelectionAbsent() {
        val r = TextEditLogic.applyBackspace("ABC", -1, -1)
        assertTrue(r.changed)
        assertEquals("AB", r.text)
        assertEquals(2, r.cursorIndex)
    }

    @Test
    fun backspaceDeletesSelectedRange() {
        val r = TextEditLogic.applyBackspace("Hello World", 5, 11)
        assertTrue(r.changed)
        assertEquals("Hello", r.text)
        assertEquals(5, r.cursorIndex)
    }

    @Test
    fun backspaceHandlesChineseAndEmojiSurrogatePairsCleanly() {
        val rEmoji = TextEditLogic.applyBackspace("你好😀", 4, 4)
        assertTrue(rEmoji.changed)
        assertEquals("你好", rEmoji.text)
        assertEquals(2, rEmoji.cursorIndex)

        val rZh = TextEditLogic.applyBackspace("你好", 2, 2)
        assertTrue(rZh.changed)
        assertEquals("你", rZh.text)
        assertEquals(1, rZh.cursorIndex)
    }

    @Test
    fun backspaceAtStartOrEmptyIsNoOp() {
        assertFalse(TextEditLogic.applyBackspace("", 0, 0).changed)
        assertFalse(TextEditLogic.applyBackspace("ABC", 0, 0).changed)
    }

    @Test
    fun insertNewlineInsertsAtCursorAndReplacesSelection() {
        val mid = TextEditLogic.insertNewline("HelloWorld", 5, 5)
        assertEquals("Hello\nWorld", mid.text)
        assertEquals(6, mid.cursorIndex)

        val sel = TextEditLogic.insertNewline("Hello World", 5, 6)
        assertEquals("Hello\nWorld", sel.text)
        assertEquals(6, sel.cursorIndex)
    }

    @Test
    fun replaceRangeOrAllReplacesSelectionOrWholeBuffer() {
        val whole = TextEditLogic.replaceRangeOrAll("呃 明天开会", -1, -1, "明天开会。")
        assertTrue(whole.changed)
        assertEquals("明天开会。", whole.text)
        assertEquals(5, whole.cursorIndex)

        val part = TextEditLogic.replaceRangeOrAll("前缀 呃开会 后缀", 3, 6, "开会")
        assertTrue(part.changed)
        assertEquals("前缀 开会 后缀", part.text)
    }

    @Test
    fun undoStackSkipsIdenticalSnapshotsAndRestoresLifo() {
        val stack = TextUndoStack(maxEntries = 4)
        stack.pushSnapshot("ABC", 3)
        stack.pushSnapshot("ABC", 3)
        stack.pushSnapshot("AB", 2)

        assertEquals("ABC" to 3, stack.popDifferentFrom("AB"))
        assertNull(stack.popDifferentFrom("ABC"))
    }
}
