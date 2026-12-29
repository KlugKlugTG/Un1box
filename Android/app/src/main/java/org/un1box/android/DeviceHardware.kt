package org.un1box.android

/**
 * Dimensions in mm. Board names follow LightTouch's catalogue, not the
 * fallback artwork used by the flat preview. Rear coordinates are as seen
 * from behind, with the top edge up.
 * https://support.apple.com/en-us/108044
 * https://support.apple.com/en-us/103823
 */
internal enum class DeviceHardware(
    val board: String, val model: String, val depth: Float,
    val lip: Float, val shoulder: Float, val powerX: Float,
    val volumeY: Float?, val capacity: String? = null,
) {
    PHONE("m68ap", "A1203", 11.6f, 1.23f, 4.9f, 15.5f, -32f, "8GB"),
    PHONE_3G("n82ap", "A1241", 12.3f, 1.08f, 6.7f, 15f, -31f, "8GB"),
    PHONE_3GS("n88ap", "A1303", 12.3f, 1.08f, 6.7f, 15f, -31f, "16GB"),
    PHONE_4("n90ap", "A1332", 9.3f, .78f, .72f, 13f, -31.4f),
    PHONE_5("n42ap", "A1429", 7.6f, .64f, .62f, 14f, -35f),
    TOUCH("n45ap", "A1213", 8f, 1.1f, 2.8f, -15.5f, null, "8GB"),
    TOUCH_2("n72ap", "A1288", 8.5f, .81f, 4.7f, -15.5f, -34f, "8GB"),
    TOUCH_3("n18ap", "A1318", 8.5f, .81f, 4.7f, -15.5f, -34f, "32GB"),
    TOUCH_4("n81ap", "A1367", 7.2f, .72f, 4.35f, 15f, -34f, "8GB"),
    PAD("k48ap", "A1219", 13.4f, 1.25f, 11f, 69.15f, -70.4f, "16GB");

    val isPod get() = this == TOUCH || this == TOUCH_2 || this == TOUCH_3 || this == TOUCH_4
    val plastic get() = this == PHONE_3G || this == PHONE_3GS
    val flat get() = this == PHONE_4 || this == PHONE_5
    val keyDepth get() = when {
        this == PAD -> 2f
        flat -> 0f
        isPod -> .75f
        else -> 1f
    }
    val portDepth get() = if (this == PAD) 1.9f else keyDepth
    val skin: DeviceSkin get() = when (this) {
        PHONE -> DeviceSkin.iphone2g.copy(earpiece = GlassDetail(30.5f, 11.6f, 11f, 1.65f))
        PHONE_3G, PHONE_3GS -> DeviceSkin.iphone3g
        PHONE_4 -> DeviceSkin.iphone4
        PHONE_5 -> DeviceSkin.iphone5
        TOUCH -> DeviceSkin.ipodTouch2.copy(width = 61.8f, screenLeft = 5.95f, corner = 7.5f)
        TOUCH_2, TOUCH_3 -> DeviceSkin.ipodTouch2.copy(width = 61.8f, screenLeft = 5.95f)
        TOUCH_4 -> DeviceSkin.ipodTouch4
        PAD -> DeviceSkin.ipad
    }

    companion object {
        fun forBoard(board: String?) = entries.firstOrNull { it.board == board }
    }
}
