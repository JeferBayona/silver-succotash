package dev.elevate.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.elevate.*
import dev.elevate.data.*
import dev.elevate.export.Format
import kotlin.math.hypot

private fun Summary.pair(): Pair<Double,Double>? {
    results.lastOrNull()?.let { return it.rise to it.sigma }
    val row = end ?: return null
    return (row.z ?: return null) to (row.sigma ?: return null)
}
private fun Units.result(summary: Summary) = summary.pair()?.let { reading(it.first,it.second) } ?: "No result"

@Composable
internal fun History(records: List<Session>,active: String?,select: (String)->Unit) {
    val u = UnitDisplay.current
    Page {
        Heading("Measurement history")
        if (records.isEmpty()) Panel { Hint("Saved sessions and interrupted recordings will appear here.") }
        records.forEach { item ->
            val data = remember(item.content) { item.summary() }
            Panel(item.title) {
                Hint(date(item.utc)+"  ·  "+when { item.id==active -> "In progress";data.saved -> "Saved";else -> "Interrupted" })
                Readout(data.settings.mode.label,u.result(data))
                if (item.notes.isNotBlank()) Hint(item.notes.take(120))
                if (item.id != active) OutlinedButton(onClick={ select(item.id) }) { Text("Review and export") }
            }
        }
    }
}

@Composable
internal fun RecordDetail(item: Session,all: List<Session>,vm: FieldModel,exportNow: Boolean,
                          closeExport: ()->Unit,back: ()->Unit) {
    val data = remember(item.content) { item.summary() }
    val u = UnitDisplay.current
    var edit by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf(item.title) }
    var note by rememberSaveable { mutableStateOf(item.notes) }
    var export by rememberSaveable { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var other by rememberSaveable { mutableStateOf<String?>(null) }
    var compare by rememberSaveable { mutableStateOf(false) }
    val trace by produceState<List<Frame>?>(null,item.id,item.content) { value=vm.graph(item.id) }
    val choices = all.filter { it.id!=item.id && it.id!=vm.live.value.session }
    val second = choices.find { it.id==other }
    Page {
        Heading(item.title)
        Hint(date(item.utc)+" · "+data.settings.mode.label)
        if (edit) Panel {
            OutlinedTextField(title,{ title=it.take(100) },label={ Text("Name") })
            OutlinedTextField(note,{ note=it.take(4000) },label={ Text("Notes") })
            Button(onClick={ vm.edit(item.id,title.trim(),note);edit=false },enabled=title.isNotBlank()) { Text("Apply changes") }
        } else if (item.notes.isNotBlank()) Hint(item.notes)
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Button(onClick={ export=true }) { Text("Export") }
            OutlinedButton(onClick={ edit=!edit }) { Text(if (edit) "Close" else "Edit") }
            TextButton(onClick={ delete=true }) { Text("Delete",color=colors.error) }
        }
        if (export || exportNow) Panel("Share session") {
            Hint("CSV and JSON include raw events. GPX and KML require positions. Check location and notes before sharing.")
            Choices(Format.entries.map { it.name },-1) {
                vm.export(item,Format.entries[it]);export=false;closeExport()
            }
            TextButton(onClick={ export=false;closeExport() }) { Text("Close") }
        }
        if (choices.isNotEmpty()) Panel("Compare results") {
            Readout("This session",u.result(data))
            OutlinedButton(onClick={ compare=!compare }) { Text(second?.title ?: "Select another session") }
            if (compare) choices.forEach { c ->
                TextButton(onClick={ other=c.id; compare=false }) { Text(c.title) }
            }
            if (second != null) {
                val ref=second.summary()
                Readout("Selected",u.result(ref))
                val a=data.pair()
                val b=ref.pair()
                if (a!=null && b!=null) Readout("Difference",u.reading(a.first-b.first,hypot(a.second,b.second)))
                Hint("Use matching endpoints. Combined uncertainty assumes independent errors.")
            }
        }
        if (data.tracking) {
            Panel { Readout("Final elevation",u.result(data)) }
            TrackCard(data.totals)
        }
        if (data.results.isNotEmpty()) ResultCards(data.results)
        if (trace == null) LinearProgressIndicator() else Traces(trace.orEmpty())
        Panel("Calibration and inputs") {
            Readout("A pressure",data.a?.pressure.fmt(3)+" hPa")
            Readout("A absolute",u.altitude(data.a?.absolute))
            Readout("Phone A / B",u.length(data.settings.heightA)+" / "+u.length(data.settings.heightB))
            Readout("Profile",data.settings.profile.label)
            Readout("Reference",data.calibration?.kind ?: "Automatic / uncalibrated")
            data.calibration?.let { c ->
                Hint("${date(c.utc)} · ${u.altitude(c.elevation)} · ${c.pressure.fmt(3)} hPa")
            }
            Hint(data.sensors.ifEmpty { "No device sensors detected" })
        }
    }
    if (delete) Confirm("Delete session?","All stored events and notes in this session will be removed.",
        { delete=false },{ vm.remove(item.id);back() })
}
