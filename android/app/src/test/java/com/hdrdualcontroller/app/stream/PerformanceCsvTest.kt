package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class PerformanceCsvTest {
    @Test fun numericRowsOnlyAndMissingValuesStayBlank() {
        val rates = StreamRates(28000.0, 60.0, 59.0, 0.0, 1.0, 0.0, null)
        val raw = LongArray(33).also { it[29] = 51000; it[30] = 20000 }
        val row = PerformanceCsv.row(1000, rates, 58.0, raw, 0, 4, 3, true, 2000)
        val fields = row.split(',')
        assertEquals(23, fields.size)
        assertEquals(listOf("4", "3", "1", "2000"), fields.takeLast(4))
        val old = fields.take(19).joinToString(",")
        assertEquals(listOf(old + ",,,,"), PerformanceCsv.extract(sequenceOf("[I] PerfCSV: " + old)).toList())
        assertEquals("", fields[3])
        assertEquals("58.000", fields[5])
        assertEquals("51.000", fields[9])
        assertEquals(listOf(row), PerformanceCsv.extract(sequenceOf("[I] PerfCSV: " + row, "[I] PerfCSV: token=secret", "normal log", "[I] PerfCSV: " + row.replaceFirst("1000", "=1+1"))).toList())
    }
}
