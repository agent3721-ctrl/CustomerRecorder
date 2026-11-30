package com.customerrecorder

import java.io.File

object RecordingLabels {
    private val legacyPrefix = Regex("^restored_[0-9a-fA-F-]{36}_")

    fun displayName(file: File): String {
        var label = file.nameWithoutExtension
        while (legacyPrefix.containsMatchIn(label)) label = label.replaceFirst(legacyPrefix, "")
        return label
    }
}
