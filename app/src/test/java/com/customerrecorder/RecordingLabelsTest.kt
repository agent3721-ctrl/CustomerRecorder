package com.customerrecorder

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class RecordingLabelsTest {
    @Test fun hidesLegacyRestorePrefixesWithoutChangingCustomName() {
        val id = "11111111-2222-3333-4444-555555555555"
        assertEquals("客户拜访", RecordingLabels.displayName(
            File("restored_${id}_restored_${id}_客户拜访.m4a")))
    }
}
