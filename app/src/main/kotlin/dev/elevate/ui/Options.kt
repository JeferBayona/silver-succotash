package dev.elevate.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import dev.elevate.*
import dev.elevate.calibration.*
import dev.elevate.data.Reference
import dev.elevate.recording.*

@Composable
private fun NumberBox(label: String,text: String,update: (String)->Unit) {
    OutlinedTextField(text,{ update(it.take(18)) },label={ Text(label) },singleLine=true,
        modifier=Modifier.fillMaxWidth())
}
private fun String.number() = trim().replace(',','.').toDoubleOrNull()?.takeIf { it.isFinite() }

@Composable
internal fun Options(s: Live,rec: Recorder,permissions: (Boolean)->Unit,done: ()->Unit) {
    val old = s.settings
    val u = old.units
    var unit by rememberSaveable { mutableIntStateOf(u.ordinal) }
    var profile by rememberSaveable { mutableIntStateOf(old.profile.ordinal) }
    var seconds by rememberSaveable { mutableIntStateOf(old.window) }
    var period by rememberSaveable { mutableIntStateOf(old.pressureMs) }
    var location by rememberSaveable { mutableStateOf(old.useLocation) }
    var a by rememberSaveable { mutableStateOf((u.scale*old.heightA).fmt(3)) }
    var b by rememberSaveable { mutableStateOf((u.scale*old.heightB).fmt(3)) }
    var run by rememberSaveable { mutableStateOf(old.run?.let { (it*u.scale).fmt(3) } ?: "") }
    var temp by rememberSaveable { mutableStateOf(old.temperatureC?.toString() ?: "") }
    val active = s.session != null
    val h1 = a.number()?.div(u.scale)
    val h2 = b.number()?.div(u.scale)
    val d = run.number()?.div(u.scale)
    val valid = h1 != null && h1 in 0.0..20.0 && h2 != null && h2 in 0.0..20.0 &&
        (run.isBlank() || (d != null && d in 0.01..1000000.0)) &&
        (temp.isBlank() || temp.number()?.let { it in -40.0..55.0 } == true)
    Page {
        Heading("Survey settings")
        Panel("Display units") {
            Choices(Units.entries.map { it.symbol },unit) { unit=it }
            Hint("The new unit takes effect when you apply settings.")
        }
        if (active) Hint("Save or reset to change acquisition settings.")
        else {
            Panel("Sampling") {
                Choices(Profile.entries.map { it.label },profile) { profile=it }
                val p = Profile.entries[profile]
                val hz = if (rec.gpsOnly && old.mode != Mode.TRACK) minOf(20,p.hz) else p.hz
                Hint("Motion up to $hz Hz · GNSS every ${p.locationMs/1000} s. Rates depend on hardware.")
                Text("Averaging period")
                val periods = listOf(5,10,15,20,25,30)
                Choices(periods.map { "$it s" },periods.indexOf(seconds)) { seconds=periods[it] }
                Hint("Precision mode uses at least 20 seconds.")
                if (rec.gpsOnly) Hint("GPS capture requests a fresh fix each second. Outside capture the selected profile applies.")
                else {
                    Text("Pressure interval")
                    val ms = listOf(50,100,200,500,1000)
                    Choices(ms.map { "$it ms" },ms.indexOf(period)) { period=ms[it] }
                }
            }
            Panel("Measurement inputs") {
                Hint("Use the same phone height at both points or enter both values. Leave both at zero for equal heights.")
                NumberBox("Height at A (${u.symbol})",a) { a=it }
                NumberBox("Height at B (${u.symbol})",b) { b=it }
                NumberBox("Known horizontal run (${u.symbol})",run) { run=it }
                Hint("Blank uses GNSS if available. A measured run assumes 0.5% uncertainty, at least 1 cm.")
                NumberBox("Mean air temperature (°C)",temp) { temp=it }
                Hint("Blank uses an ambient sensor when reliable, otherwise 15 °C. Use a shaded air reading.")
            }
            Panel("Permissions and privacy") {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Use precise location",Modifier.weight(1f))
                    Switch(location,{ location=it })
                }
                Hint("Location adds coordinates to saved sessions. Building mode skips location. Activity recognition supplies optional step events. Notifications show the active recording.")
                OutlinedButton(onClick={ permissions(location) }) { Text("Request selected permissions") }
                Hint("Local storage only. Exports can contain your location and notes. Share with care.")
            }
        }
        if (!valid && !active) Text("Check heights (0–20 m), run (0.01–1,000,000 m) and air temperature (−40 to 55 °C).",color=colors.error)
        Button(onClick={
            val next = if (active) old.copy(units=Units.entries[unit]) else old.copy(
                units=Units.entries[unit],profile=Profile.entries[profile],window=seconds,
                pressureMs=period,heightA=h1!!,heightB=h2!!,run=d,temperatureC=temp.number(),useLocation=location)
            rec.configure(next)
            if (!active && location && !rec.canLocate()) permissions(true)
            done()
        },enabled=valid || active,modifier=Modifier.fillMaxWidth()) { Text("Apply settings") }
    }
}

@Composable
internal fun CalibrationWizard(s: Live,refs: List<Reference>,vm: FieldModel,done: ()->Unit) {
    var method by rememberSaveable { mutableIntStateOf(0) }
    var value by rememberSaveable { mutableStateOf("") }
    var pressure by rememberSaveable { mutableStateOf("") }
    var uncertainty by rememberSaveable { mutableStateOf("") }
    val u = UnitDisplay.current
    val f = s.frame
    val methods = listOf("Benchmark","Manual","GNSS","External pressure")
    val x = value.number()?.div(u.scale)
    val error = uncertainty.number()?.div(u.scale)
    val alt = if (method == 2) f?.fix?.absolute()
        else if (x != null && x in -1000.0..12000.0 && error != null && error in 0.001..1000.0)
            Altitude(x,error,"MSL") else null
    val p = if (method==3) pressure.number()?.takeIf { it in 250.0..1150.0 } else f?.hpa
    val valid = f?.stable == true && f.hpa != null && p != null && alt != null && s.session == null
    Page {
        Heading("Calibration")
        Panel("1   Choose the reference") {
            Hint("For a relative zero use Set Reference Point. This wizard ties current pressure to an absolute sensor altitude.")
            Choices(methods,method) { method=it }
            Hint(when(method) {
                0 -> "Add phone height to the benchmark’s MSL elevation. Include positioning and benchmark uncertainty."
                1 -> "Enter a known MSL height at the phone and its estimated uncertainty."
                2 -> "Enable precise location in Settings and wait outside for an accepted fix. Check the datum below."
                else -> "Use simultaneous station pressure at a known altitude, in hPa. For a sea-level pressure reference enter zero altitude. Include weather and instrument error."
            })
            if (method != 2) {
                NumberBox("Reference altitude (${u.symbol})",value) { value=it }
                NumberBox("Reference uncertainty ± (${u.symbol})",uncertainty) { uncertainty=it }
            }
            if (method == 3) NumberBox("Reference pressure (hPa)",pressure) { pressure=it }
        }
        Panel("2   Check stability") {
            Hint("Stay still with the pressure port exposed, away from drafts. Verify the reference and units.")
            Readout("At sensor",f?.hpa.fmt(3)+" hPa")
            Readout("Height",u.altitude(alt))
            Readout("Status",if (f?.stable == true) "Stable" else "Waiting for stability")
            if (f?.hpa == null) Hint("Absolute pressure calibration requires a barometer. GNSS can still report its own altitude.")
        }
        Panel("3   Apply absolute reference") {
            Button(onClick={
                vm.recorder.calibrate(Calibration(System.currentTimeMillis(),methods[method],alt!!,p!!,f!!.tempK))
                done()
            },enabled=valid,modifier=Modifier.fillMaxWidth()) { Text("Apply calibration") }
            if (s.calibration != null) OutlinedButton(onClick={ vm.recorder.calibrate(null) }) { Text("Clear active reference") }
        }
        if (refs.isNotEmpty()) Panel("Calibration history") {
            refs.forEach { ref ->
                val c=ref.value()
                Text("${c.kind} · ${date(c.utc)}")
                Hint("${u.altitude(c.elevation)} at ${c.pressure.fmt()} hPa")
                if (ref.active) Text("Active",color=colors.primary)
                else TextButton(onClick={ vm.removeCalibration(ref.utc) }) { Text("Remove from history") }
            }
        }
    }
}
