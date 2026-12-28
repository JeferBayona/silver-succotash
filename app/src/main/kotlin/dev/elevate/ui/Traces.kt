package dev.elevate.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.*
import dev.elevate.*
import dev.elevate.recording.Live
import kotlin.math.*

private val channels = listOf("Elevation","Pressure","GNSS","Fused altitude","Acceleration","Uncertainty")

@Composable
internal fun Traces(frames: List<Frame>) {
    val u = UnitDisplay.current
    var channel by rememberSaveable { mutableIntStateOf(0) }
    val cursor = rememberSliderState(1f)
    var zoom by rememberSaveable { mutableIntStateOf(0) }
    var compare by rememberSaveable { mutableStateOf(true) }
    val ink = colors.primary
    val grid = colors.outlineVariant
    val second = Color(0xFFD88A36)
    val unit = when (channel) { 1 -> "hPa"; 4 -> "m/s²"; else -> u.symbol }
    val series = frames.takeLast(when(zoom) { 1 -> max(2,frames.size/2);2 -> max(2,frames.size/4);else -> frames.size })
    val absoluteDatum = series.lastOrNull { it.absolute != null }?.absolute?.datum
    fun value(f: Frame): Double? = when(channel) {
        0 -> f.z?.times(u.scale)
        1 -> f.hpa
        2 -> f.fix?.ellipsoid?.times(u.scale)
        3 -> f.absolute?.takeIf { it.datum == absoluteDatum }?.m?.times(u.scale)
        4 -> f.motion.up
        else -> f.sigma?.times(u.scale)
    }
    fun comparison(f: Frame): Double? = when(channel) {
        0 -> f.baro?.times(u.scale)
        1 -> f.rawHpa
        else -> null
    }
    val main = series.map { value(it) }
    val other = if (compare) series.map { comparison(it) } else emptyList()
    val valid = (main+other).filterNotNull()
    Panel {
        Choices(channels,channel) { channel=it }
        if (channel < 2) Row(verticalAlignment=Alignment.CenterVertically) {
            Checkbox(compare,{ compare=it })
            Text(if (channel == 0) "Overlay barometric rise" else "Overlay raw pressure",color=second)
        }
        if (channel == 2) Hint("Reported WGS84 ellipsoidal height")
        if (channel == 3) Hint("Absolute estimate · ${absoluteDatum ?: "waiting for a reference"}")
        if (valid.isEmpty() || series.size < 2) Hint("Waiting for measurements from this source.")
        else {
            val min = valid.min()
            val max = valid.max()
            val span = max(0.001,max-min)
            val index = ((series.size-1)*cursor.value).roundToInt()
            val at = series[index]
            val t0 = series.first().ns
            val seconds = series.last().ns.since(t0).coerceAtLeast(0.001)
            Readout("Upper",max.fmt(3)+" $unit")
            Canvas(Modifier.fillMaxWidth().height(210.dp)) {
                for (j in 0..4) drawLine(grid,Offset(0f,size.height*j/4),Offset(size.width,size.height*j/4),1.dp.toPx())
                fun x(i: Int) = size.width*(series[i].ns.since(t0)/seconds).toFloat()
                fun plot(data: List<Double?>,color: Color,width: Float) {
                    var prev: Offset? = null
                    data.forEachIndexed { i,z ->
                        val pt = z?.let { Offset(x(i),size.height*(0.96-0.92*(it-min)/span).toFloat()) }
                        if (pt != null) prev?.let { old ->
                            if (series[i].ns.since(series[i-1].ns) <= max(3.0,seconds/series.size*5))
                                drawLine(color,old,pt,width)
                        }
                        if (pt != null && i==index) {
                            drawCircle(color,5.dp.toPx(),pt)
                            drawCircle(grid,6.dp.toPx(),pt,style=Stroke(1.dp.toPx()))
                        }
                        prev=pt
                    }
                }
                plot(other,second,1.4.dp.toPx())
                plot(main,ink,2.dp.toPx())
                drawLine(ink.copy(alpha=0.5f),Offset(x(index),0f),Offset(x(index),size.height),1.dp.toPx())
            }
            Readout("Lower",min.fmt(3)+" $unit")
            Readout("+${at.ns.since(t0).fmt(1)} / ${seconds.fmt(1)} s",main[index].fmt(3)+" $unit")
            if (compare && channel < 2) Readout("Overlay",other[index].fmt(3)+" $unit")
            when (channel) {
                0 -> Readout("Estimated ±",u.length(at.sigma))
                2 -> Readout("Reported ±",u.length(at.fix?.vAcc))
                3 -> Readout("Estimated ±",u.length(at.absolute?.sigma))
            }
            Slider(state=cursor,onValueChange={ cursor.value=it })
            Choices(listOf("All","Last ½","Last ¼"),zoom) { zoom=it }
            Hint("Drag to inspect · ${date(at.utc)}. Export CSV or JSON for every recorded event.")
        }
    }
}

@Composable
internal fun Diagnostics(s: Live,granted: Boolean) {
    val f=s.frame
    val fix=f?.fix
    val u=UnitDisplay.current
    Page {
        Heading("Sensor diagnostics")
        Panel("Vertical filter") {
            Readout("Active inputs",f?.sources?.ifEmpty { "None" } ?: "Waiting")
            Readout("Pressure gain",f?.pressureGain.fmt(4))
            Readout("GNSS gain",f?.gnssGain.fmt(5))
            Readout("Barometric bias",u.length(f?.drift))
            Readout("IMU bias",f?.accelBias.fmt(3)+" m/s²")
            Readout("Effective air T",f?.tempK.fmt(1)+" K")
            Readout("Pressure SD",f?.pressureSd.fmt(3)+" hPa")
            Readout("Tilt",f?.motion?.tilt.fmt(1)+"°")
            Readout("Motion",when {
                f?.motion?.walking==true -> "Steps or brisk motion"
                f?.motion?.still==true -> "Still"
                f?.motion?.still==false -> "Moving or settling"
                else -> "Unknown"
            })
            Readout("Battery",s.battery?.let { "$it%" } ?: "—")
            Readout("Charge drop",s.usedPercent?.let { "$it percentage points" } ?: "—")
            Hint("Gains show the last position update for each source. They need not sum to one.")
        }
        Panel("Location and sky") {
            Hint(when { !s.settings.gps -> "Location is off for this mode."
                !granted -> "Grant precise location in Settings."
                fix==null -> "Waiting for a recent position."
                fix.good -> "Accepted vertical fix · ${fix.source}"
                else -> "Vertical fix rejected · ${fix.source}" })
            Readout("Latitude",fix?.lat.fmt(6))
            Readout("Longitude",fix?.lon.fmt(6))
            Readout("Horizontal ±",u.length(fix?.hAcc))
            Readout("Ellipsoid",u.reading(fix?.ellipsoid,fix?.vAcc))
            Readout("MSL",u.reading(fix?.msl,fix?.mslAcc))
            Readout("Speed",fix?.speed.fmt()+" m/s")
            Readout("Bearing",fix?.bearing.fmt(1)+"°")
            Readout("Fix time",fix?.let { date(it.utc) } ?: "—")
            Readout("Used / visible","${s.sky.count { it.used }} / ${s.sky.size}")
            Readout("C/N₀ used",fix?.cn0.fmt(1)+" dB-Hz")
            if (s.sky.isNotEmpty()) Hint(s.sky.joinToString("  ") {
                "${it.constellation}.${it.id}${if (it.used) "*" else ""} ${it.cn0.toDouble().fmt(0)}"
            })
        }
        s.hardware.forEach { sensor ->
            Panel(sensor.name) {
                Hint(sensor.vendor ?: "Unavailable")
                if (sensor.vendor != null) {
                    Readout("Resolution",sensor.resolution.toString())
                    Readout("Accuracy",when(sensor.status) {
                        -1 -> "Registration failed";0 -> "Unreliable";1 -> "Low";2 -> "Medium";3 -> "High";else -> "Idle"
                    })
                    Readout("Sample rate",sensor.hz.fmt(1)+" Hz")
                    Readout("SD · channel 1",sensor.sd.fmt(5))
                    Hint(sensor.values.joinToString { it.toDouble().fmt(5) }.ifEmpty { "No samples" })
                }
            }
        }
    }
}
