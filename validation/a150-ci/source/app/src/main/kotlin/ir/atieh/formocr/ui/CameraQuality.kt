package ir.atieh.formocr.ui

/** Still capture preference. Does not change preview FPS/resolution or stabilization. */
enum class CameraQuality(val label: String, val width: Int, val height: Int) {
    LOW("کم — حدود 720p", 1280, 720),
    NORMAL("معمولی — 1080p", 1920, 1080),
    HIGH("بالا — حدود 4K", 3840, 2160);
    companion object {
        const val KEY = "camera_quality"
        fun from(value: String?) = entries.firstOrNull { it.name == value } ?: HIGH
    }
}
