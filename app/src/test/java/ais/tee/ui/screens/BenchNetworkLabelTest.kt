package ais.tee.ui.screens

import ais.tee.data.model.BuiltInBenchTool
import ais.tee.data.model.capabilities
import org.junit.Assert.assertEquals
import org.junit.Test

class BenchNetworkLabelTest {
    private fun label(tool: BuiltInBenchTool) = benchNetworkLabel(tool, tool.capabilities().networkBehavior)

    @Test
    fun deepCodeLibraryIsNotLabelledLocalOnly() {
        assertEquals("Results are sent to DeepSeek", label(BuiltInBenchTool.DEEPCODE_LIBRARY))
        assertEquals("Local only", label(BuiltInBenchTool.DOCBENCH_TEXT_INSPECTOR))
    }
}
