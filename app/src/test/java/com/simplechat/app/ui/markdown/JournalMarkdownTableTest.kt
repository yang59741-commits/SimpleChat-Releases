package com.simplechat.app.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

class JournalMarkdownTableTest {
    private val markdown = "| Item | Note | Qty |\n|:---|:---:|---:|\n" +
        "| A\\|B | Say \"hi\"${TableCellBreak}next | |\n| C | x\ty | 2 |"
    private val rows = listOf(
        listOf("Item", "Note", "Qty"),
        listOf("A|B", "Say \"hi\"${TableCellBreak}next", ""),
        listOf("C", "x\ty", "2"),
    )

    @Test fun tapCopiesSpreadsheetCellsWithoutSplittingQuotedContent() {
        assertEquals(
            "Item\tNote\tQty\nA|B\t\"Say \"\"hi\"\"\nnext\"\t\nC\t\"x\ty\"\t2",
            tableClipboardText(markdown, rows, asMarkdown = false),
        )
    }

    @Test fun longPressPreservesMarkdownAlignmentAndEscapesAndRestoresBreaks() {
        assertEquals(
            "| Item | Note | Qty |\n|:---|:---:|---:|\n| A\\|B | Say \"hi\"<br>next | |\n| C | x\ty | 2 |",
            tableClipboardText(markdown, rows, asMarkdown = true),
        )
    }
}
