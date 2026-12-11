package io.github.ray.greatpowers.bot

/**
 * Identity of one bot-timing run.
 *
 * [buildType] is the Android variant this test was compiled against.
 * [deviceSerial] and [deviceMirroring] come only from the instrumentation arguments.
 * A missing serial is an error. A missing mirroring value stays `unmeasured`.
 * This function never substitutes `benchmark` or a device serial.
 */
data class TimingRunLabel(
    val buildType: String,
    val deviceSerial: String,
    val deviceMirroring: String,
)

fun timingRunLabel(
    configuredBuildType: String,
    deviceSerialArg: String?,
    deviceMirroringArg: String?,
): TimingRunLabel {
    require(configuredBuildType.isNotBlank()) {
        "build type must come from the variant that compiled this test"
    }
    val serial = deviceSerialArg?.trim().orEmpty()
    require(serial.isNotEmpty()) {
        "deviceSerial instrumentation argument is required"
    }
    val mirroring = deviceMirroringArg?.trim()?.takeIf { it.isNotEmpty() } ?: "unmeasured"
    return TimingRunLabel(
        buildType = configuredBuildType,
        deviceSerial = serial,
        deviceMirroring = mirroring,
    )
}
