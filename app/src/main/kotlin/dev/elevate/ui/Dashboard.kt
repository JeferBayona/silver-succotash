package dev.elevate.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import dev.elevate.*
import dev.elevate.measurement.Result
import dev.elevate.measurement.Totals
import dev.elevate.recording.*

@Composable
private fun Instrument(s: Live) {
    val u = UnitDisplay.current
    val f = s.frame
    val r = s.results.lastOrNull().takeIf { s.capture == null }
    val accent = Color(0xFFA2F4CF)
    val muted = Color(0xFFB3CEC9)
    val tag = when {
        r != null -> "A  →  B    /    GROUND RISE"
        s.paused -> "PAUSED    /    RELATIVE"
        s.tracking -> "RECORDING    /    RELATIVE"
        s.a != null -> "LIVE    /    FROM A"
        else -> "LIVE    /    FROM START"
    }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(
        Brush.linearGradient(listOf(Color(0xFF092C32),Color(0xFF114742))))) {
        Canvas(Modifier.matchParentSize()) {
            repeat(33) { i ->
                val y = size.height*(i+1)/34f
                drawLine(muted.copy(alpha=0.6f),Offset(size.width-(if (i%4 == 0) 19.dp else 9.dp).toPx(),y),
                    Offset(size.width,y),1.dp.toPx())
            }
        }
        Column(Modifier.padding(20.dp).padding(end=10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(tag,color=muted,letterSpacing=1.4.sp,fontSize=11.sp,fontWeight=FontWeight.SemiBold)
            val number = u.value(r?.rise ?: f?.z,true)
            Row(verticalAlignment=Alignment.Bottom) {
                Text(number,fontSize=when { number.length > 8 -> 35.sp; number.length > 6 -> 42.sp; else -> 56.sp },
                    fontWeight=FontWeight.Medium,color=Color.White,letterSpacing=(-1.5).sp,maxLines=1,
                    modifier=Modifier.weight(1f,fill=false))
                Text(" ${u.symbol}",fontSize=24.sp,color=accent,modifier=Modifier.padding(bottom=6.dp))
            }
            if (r == null && f?.hpa == null && s.settings.gps)
                Text("Live GPS quality",color=muted,fontSize=12.sp)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("± ${u.length(r?.sigma ?: f?.sigma)}",color=Color.White,fontFamily=mono,fontSize=14.sp)
                Text(r?.confidence ?: f?.confidence ?: "Insufficient Data",color=accent,
                    modifier=Modifier.background(accent.copy(alpha=0.12f),CircleShape).padding(horizontal=10.dp,vertical=4.dp),
                    fontSize=13.sp,fontWeight=FontWeight.Medium)
            }
            HorizontalDivider(color=muted.copy(alpha=0.25f),modifier=Modifier.padding(vertical=4.dp))
            Text("Altitude   ${u.altitude(f?.absolute)}",color=muted,fontSize=13.sp)
            val data = if (f?.hpa != null) "${f.hpa.fmt()} hPa" else
                f?.fix?.used?.let { "$it satellites used" } ?: "GPS only"
            Text("$data     ${u.value(f?.velocity,true)} ${u.symbol}/s",color=Color.White,fontSize=14.sp)
        }
    }
}

@Composable
internal fun Dashboard(s: Live,vm: FieldModel,gpsPermission: ()->Unit,calibrate: ()->Unit,settings: ()->Unit,export: ()->Unit) {
    val rec = vm.recorder
    val f = s.frame
    var reset by remember { mutableStateOf(false) }
    var modes by remember { mutableStateOf(false) }
    val isTrack = s.settings.mode == Mode.TRACK
    Page {
        Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth(),
            horizontalArrangement=Arrangement.SpaceBetween) {
            Box {
                OutlinedButton(onClick={ modes=true },enabled=s.session==null) { Text(s.settings.mode.label+"  ▾") }
                DropdownMenu(expanded=modes,onDismissRequest={ modes=false }) {
                    Mode.entries.forEach { mode ->
                        DropdownMenuItem(text={ Text(mode.label) },onClick={
                            modes=false
                            if (s.settings.mode != mode) rec.configure(s.settings.copy(mode=mode))
                        })
                    }
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(9.dp).background(if (f?.stable == true) colors.primary else Color(0xFFD49935),CircleShape))
                Text(if (f?.stable == true) "Stable" else "Settling",fontSize=14.sp,color=colors.onSurfaceVariant)
            }
        }
        Instrument(s)
        val gps = when {
            !s.settings.gps -> "GNSS off"
            f?.fix?.good == true -> "GNSS ±${f.fix?.vAcc.fmt(1)} m"
            else -> "No vertical fix"
        }
        Text(listOf(gps,if (f?.hpa != null) "Pressure on" else "No pressure",
            if (f?.motion?.up != null) "IMU on" else "IMU off").joinToString("   ·   "),
            color=colors.onSurfaceVariant,fontSize=13.sp)
        val gpsInput = rec.gpsOnly || (f?.hpa == null && s.settings.gps)
        when {
            rec.gpsOnly && s.settings.mode == Mode.FLOOR ->
                Hint("Building mode requires a barometer. Choose Precision for outdoor GPS measurements.")
            rec.gpsOnly && (!s.settings.gps || !rec.canLocate()) && s.session == null -> {
                Hint("This phone has no barometer. Outdoors, enable precise location to measure with GPS. Saved sessions include coordinates.")
                FilledTonalButton(onClick={
                    if (!s.settings.gps) rec.configure(s.settings.copy(useLocation=true))
                    if (!rec.canLocate()) gpsPermission()
                },enabled=s.initialized,modifier=Modifier.fillMaxWidth()) { Text("Enable precise GPS") }
            }
            gpsInput && f?.fix?.good != true ->
                Hint("Waiting for a vertical fix. Check precise location and stand outside away from walls and trees.")
            f?.warning != null -> Text(f.warning.orEmpty(),color=colors.error,style=MaterialTheme.typography.bodyMedium)
            gpsInput && s.capture == null && s.results.isEmpty() && !isTrack ->
                Hint("Live quality describes GPS reception. The final confidence checks whether the rise is larger than the uncertainty.")
        }
        if (!rec.gpsOnly && s.settings.mode == Mode.FLOOR)
            Hint("Keep away from vents and doors. After a lift stops, wait for the cabin pressure to equalize.")
        if (s.capture == null) s.results.lastOrNull()?.explanation?.let { Hint(it) }
        if (s.capture != null) {
            Panel("Capturing ${if (s.capture == Capture.RETURN) "return to A" else s.capture.name}") {
                LinearProgressIndicator(progress={ s.progress.toFloat() },modifier=Modifier.fillMaxWidth())
                if (gpsInput) {
                    Readout("GPS fixes","${s.gpsCount} collected · ${s.settings.seconds} s target")
                    Hint(s.captureHint.ifEmpty { "Hold still and keep the phone uncovered." })
                } else Hint("Hold still for ${s.settings.seconds} s. Motion or unstable pressure restarts the window. Keep the port clear.")
                TextButton(onClick=rec::cancelCapture) { Text("Cancel capture") }
            }
        } else {
            if (isTrack || s.tracking) {
                Button(onClick={ if (!s.tracking || s.paused) vm.start() else rec.pause() },
                    enabled=s.tracking || f?.z != null,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) {
                    Text(if (!s.tracking) "Start Tracking" else if (s.paused) "Resume" else "Pause")
                }
                Hint("Active recording continues with the screen off. Save to stop.")
                if (s.tracking || s.totals.seconds > 0) TrackCard(s.totals)
            } else {
                val first = s.session == null || s.a == null
                Button(onClick={ rec.capture(if (first) Capture.A else Capture.B) },
                    enabled=s.initialized && f?.z != null,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) {
                    Text(if (first) "Set Reference Point" else if (s.results.isEmpty()) "Measure Elevation" else "Repeat at B")
                }
                if (s.results.isNotEmpty() && s.session != null && s.results.last().back == null) {
                    OutlinedButton(onClick={ rec.capture(Capture.RETURN) },modifier=Modifier.fillMaxWidth()) {
                        Text("Return to A · check closure")
                    }
                }
                Hint("Hold the phone at the same height at both points. Each endpoint needs ${s.settings.seconds} stable seconds.")
                if (gpsInput && s.session == null && s.settings.gps && s.settings.seconds < 20 && rec.canLocate())
                    TextButton(onClick={ rec.configure(s.settings.copy(window=20)) }) { Text("Use 20-second GPS averaging") }
                if (s.settings.mode == Mode.TERRAIN || s.settings.heightA != s.settings.heightB) {
                    val u = UnitDisplay.current
                    Hint("Run ${s.settings.run?.let { u.length(it) } ?: "from GNSS"}   ·   Phone A/B ${u.length(s.settings.heightA)} / ${u.length(s.settings.heightB)}")
                    if (s.session == null) TextButton(onClick=settings) { Text("Edit run and phone heights") }
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick={ rec.save() },enabled=s.session!=null && (s.tracking || s.a!=null),
                    modifier=Modifier.weight(1f)) { Text("Save Measurement") }
                OutlinedButton(onClick=export) { Text("Export") }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                TextButton(onClick=calibrate,enabled=s.session==null) { Text("Calibrate") }
                TextButton(onClick={ if (s.session!=null) reset=true else rec.reset() }) { Text("Reset zero") }
                TextButton(onClick=settings) { Text("Settings") }
            }
        }
        if (!s.tracking && s.results.isEmpty() && s.a != null)
            Panel("Reference A") { EndpointInfo(s.a) }
        if (s.results.isNotEmpty()) ResultCards(s.results)
        if (!isTrack && s.results.isEmpty()) Hint("Choose Continuous in the mode menu for gain, loss and vertical speed.")
        if (gpsInput) Hint("± is a one-standard-deviation estimate. Reflected GPS signals can bias repeated readings. Small rises may remain unresolved.")
        else Hint("± indicates estimated one-standard-deviation uncertainty. Pressure drift and true height changes can be indistinguishable. No field accuracy is guaranteed.")
    }
    if (reset) Confirm("Discard this session?","The unsaved readings will be removed. Absolute calibration will be kept.",
        { reset=false },rec::reset)
}

@Composable
internal fun TrackCard(t: Totals) {
    val u = UnitDisplay.current
    Panel("Track totals") {
        Readout("Time",duration(t.seconds))
        Readout("Gain",u.reading(t.gain,maxOf(t.sumSigma,t.extremeSigma)))
        Readout("Loss",u.reading(t.loss,maxOf(t.sumSigma,t.extremeSigma)))
        Readout("Maximum",u.reading(t.max,t.extremeSigma))
        Readout("Minimum",u.reading(t.min,t.extremeSigma))
        Readout("Horizontal",u.length(t.distance))
    }
}
@Composable
private fun EndpointInfo(p: dev.elevate.measurement.Endpoint) {
    val u = UnitDisplay.current
    Readout("Altitude",u.altitude(p.absolute))
    if (p.pressure != null) {
        Readout("Mean pressure",p.pressure.fmt(3)+" hPa")
        Readout("Window","${p.samples} samples · ${p.duration.fmt(1)} s")
    } else {
        Readout("GPS window","${p.samples} fixes · ${p.duration.fmt(1)} s")
        if (p.shift != null) {
            Readout("Rejected spikes",p.rejected.toString())
            Readout("Half-window shift",u.length(p.shift))
        }
    }
    Readout("Height SD",u.length(p.sd))
    Readout("Motion",if (p.motionChecked) "Stationary verified" else "Unverified")
}

@Composable
internal fun ResultCards(results: List<Result>) {
    val u = UnitDisplay.current
    val r = results.last()
    Panel("Point measurement") {
        Readout("Rise",u.reading(r.rise,r.sigma))
        Readout("Approx. 95%","± "+u.length(1.96*r.sigma))
        Readout("Confidence",r.confidence)
        r.explanation?.let { Hint(it) }
        Readout("Duration",duration(r.seconds))
        Readout("Source",if (r.pressureBased) "Pressure" else "GNSS")
        r.slope?.let { line ->
            Readout("Run",u.reading(line.run,line.runSigma))
            if (line.grade != null) {
                Readout("Grade","${line.grade.fmt()} ± ${line.gradeSigma.fmt()} %")
                Readout("Angle","${line.angle.fmt()} ± ${line.angleSigma.fmt()}°")
                Readout("Slope length",u.reading(line.length,line.lengthSigma))
            } else Hint("Run is too short for its uncertainty. Enter a measured distance before starting.")
        } ?: Hint("Enter a run or enable precise location for slope.")
        if (r.closure != null) {
            Readout("Closure at A",u.reading(r.closure,r.closureSigma))
            Readout("Drift removed",u.length(r.correction))
            if (r.pressureBased) Hint("Closure assumes a linear drift and the original phone height at A. Check for local pressure differences.")
            else Hint("The return check assumes the same location and phone height at A. Reflected signals can change during a survey.")
        }
    }
    Panel("Point A") { EndpointInfo(r.a) }
    Panel("Point B") { EndpointInfo(r.b) }
    if (results.size > 1) Panel("Repeat measurements") {
        results.forEachIndexed { i,m -> Readout("B · ${i+1}",u.reading(m.rise,m.sigma)) }
        Readout("Repeat SD",u.length(results.map { it.rise }.sd()))
        Hint("Compare repeats only when B and the phone height stayed the same.")
    }
}
