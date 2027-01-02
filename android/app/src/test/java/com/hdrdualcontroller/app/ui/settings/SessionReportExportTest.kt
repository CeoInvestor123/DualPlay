package com.hdrdualcontroller.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionReportExportTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun combinedExportPreservesCompleteFilesAndOrder() {
        val log = temp.newFile("redacted_session.log").apply { writeText("redacted session é\n" + "x".repeat(24000)) }
        val csv = temp.newFile("performance.csv").apply { writeText("elapsed_ms,received_kbps\n1000,20000\n") }
        val diagnostics = temp.newFile("controller.txt").apply { writeText("hardware polling unavailable\n") }
        assertEquals(listOf(log, csv, diagnostics).joinToString("\n\n") { "== ${it.name} ==\n" + it.readText().let { body -> if(body.endsWith("\n")) body else body + "\n" } },
            SessionReport.combinedText(listOf(log, csv, diagnostics)).substringAfter("END TABLE OF CONTENTS\n\n"))
    }
}
