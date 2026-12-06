package org.scrib.transcriber

enum class KeyboardHeight(
    val storageValue: String,
    val topPaddingDp: Int,
    val bottomPaddingDp: Int,
    val meterDp: Int,
    val rowGapDp: Int,
) {
    COMPACT("compact", 8, 12, 14, 7),
    STANDARD("standard", 16, 24, 20, 12),
    TALL("tall", 26, 36, 28, 18);

    fun forScreen(screenHeightDp: Int): KeyboardHeight =
        if (screenHeightDp in 1..440 && this == TALL) STANDARD else this

    companion object {
        fun fromStorage(value: String?): KeyboardHeight = entries.firstOrNull { it.storageValue == value } ?: STANDARD
    }
}
