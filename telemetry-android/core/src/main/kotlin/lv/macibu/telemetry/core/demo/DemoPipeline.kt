package lv.macibu.telemetry.core.demo

import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.signal.MountCalibration
import lv.macibu.telemetry.core.signal.TelemetryFusion

/** Runs a demo trip through the real fusion pipeline in one go (no real-time waiting). */
object DemoPipeline {
    data class Result(val samples: List<TelemetrySample>, val calibration: MountCalibration?)

    fun run(trip: DemoTrip, hasGyro: Boolean = true, initial: MountCalibration? = null, tickMs: Long = 200): Result {
        val fusion = TelemetryFusion(initial, hasAccelerometer = true, hasGyroscope = hasGyro)
        val samples = ArrayList<TelemetrySample>()
        DemoReplayer.replay(
            trip, tickMs,
            onImu = fusion::onImu, onGps = fusion::onGps, onObd = fusion::onObd,
            onLimit = fusion::setSpeedLimit, onTick = { samples += fusion.tick(it) },
        )
        return Result(samples, fusion.calibration)
    }
}
