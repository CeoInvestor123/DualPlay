package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class PerformanceCsvTest {
    @Test fun numericRowsOnlyAndMissingValuesStayBlank() {
        val rates = StreamRates(28000.0, 60.0, 59.0, 0.0, 1.0, 0.0, null)
        val raw = LongArray(33).also { it[29] = 51000; it[30] = 20000 }
        val row = PerformanceCsv.row(1000, rates, 58.0, raw, 0, 3, 1, true, 4200)
        val fields = row.split(',')
        assertEquals(30, fields.size)
        assertEquals(listOf("3", "1", "1", "4200"), fields.subList(19, 23))
        val old = fields.take(19).joinToString(",")
        assertEquals(listOf(old + ",".repeat(11)), PerformanceCsv.extract(sequenceOf("PerfCSV: " + old)).toList())
        assertEquals(List(6) { "" }, fields.subList(23, 29))
        assertEquals("0", fields.last())
        val prior = fields.take(23).joinToString(",")
        assertEquals(listOf(prior + ",".repeat(7)), PerformanceCsv.extract(sequenceOf("PerfCSV: " + prior)).toList())
        val measured = PerformanceCsv.row(1000, rates, 58.0, raw, 0, controllerFields = listOf(250.0, 8.0, 0.5, 100.0, 120.0, 0.2))
        assertEquals(listOf("250.000", "8.000", "0.500", "100.000", "120.000", "0.200"), measured.split(',').subList(23, 29))
        assertEquals("", fields[3])
        assertEquals("58.000", fields[5])
        assertEquals("51.000", fields[9])
        assertEquals(listOf(row), PerformanceCsv.extract(sequenceOf("[I] PerfCSV: " + row, "[I] PerfCSV: token=secret", "normal log", "[I] PerfCSV: " + row.replaceFirst("1000", "=1+1"))).toList())
    }
}
