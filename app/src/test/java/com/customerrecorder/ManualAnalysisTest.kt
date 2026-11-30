package com.customerrecorder

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManualAnalysisTest {
    @Test fun parsesStructuredAnalysisForSeparateReportSections() {
        val analysis = BailianClient.parseManualAnalysis(
            """{"conclusion":"需核对负载","evidence":"[1] 电机手册第 3 页",
                "questions":"负载转矩和转速"}""")
        assertEquals("需核对负载", analysis.conclusion)
        assertEquals("[1] 电机手册第 3 页", analysis.evidence)
        assertEquals("负载转矩和转速", analysis.questions)
    }
}
