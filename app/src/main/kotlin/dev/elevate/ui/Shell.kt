package dev.elevate.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.elevate.*
import kotlinx.coroutines.flow.receiveAsFlow
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

private val day = lightColorScheme(primary=Color(0xFF006957), onPrimary=Color.White,
    secondaryContainer=Color(0xFFCCEDDF),onSecondaryContainer=Color(0xFF103E35),
    background=Color(0xFFF3F6F4),surface=Color.White,surfaceVariant=Color(0xFFE6EEEA),
    onSurface=Color(0xFF142F30),onSurfaceVariant=Color(0xFF4B6362),outline=Color(0xFF758883),
    outlineVariant=Color(0xFFD9E3DF))
private val night = darkColorScheme(primary=Color(0xFF8DE3C1),onPrimary=Color(0xFF00382C),
    secondaryContainer=Color(0xFF214D43),onSecondaryContainer=Color(0xFFC3F4E2),
    background=Color(0xFF0D1718),surface=Color(0xFF192728),surfaceVariant=Color(0xFF223536),
    onSurface=Color(0xFFE3F1EF),onSurfaceVariant=Color(0xFFB4C9C3),outlineVariant=Color(0xFF304A47))
internal val colors @Composable get() = MaterialTheme.colorScheme
internal val mono = FontFamily.Monospace
internal val UnitDisplay = staticCompositionLocalOf { Units.METRES }
internal fun Double?.fmt(n: Int = 2, signed: Boolean = false) = this?.let {
    String.format(Locale.US,"%"+(if (signed) "+" else "")+".${n}f",it)
} ?: "—"
internal fun Units.value(x: Double?, signed: Boolean = false) = x?.let { (it*scale).fmt(if (this == Units.CENTIMETRES) 1 else 2,signed) } ?: "—"
internal fun Units.length(x: Double?) = if (x == null) "—" else "${value(x)} $symbol"
internal fun Units.reading(x: Double?, sigma: Double?) =
    if (x == null || sigma == null) "—" else "${value(x)} ± ${length(sigma)}"
internal fun Units.altitude(a: Altitude?) = if (a == null) "Uncalibrated" else "${reading(a.m,a.sigma)} · ${a.datum}"
internal fun date(time: Long): String = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("dd MMM yyyy  HH:mm:ss"))
internal fun duration(t: Double): String {
    val v = t.toLong()
    return "%02d:%02d:%02d".format(Locale.US,v/3600,v/60%60,v%60)
}

@Composable
internal fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),
        verticalArrangement=Arrangement.spacedBy(14.dp)) {
        content()
        Spacer(Modifier.height(16.dp))
    }
}
@Composable
internal fun Panel(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape=RoundedCornerShape(20.dp),color=colors.surface,modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if (title != null) Heading(title)
            content()
        }
    }
}
@Composable internal fun Heading(text: String) {
    Text(text,fontWeight=FontWeight.SemiBold,fontSize=18.sp,color=colors.onSurface)
}
@Composable internal fun Hint(text: String) {
    Text(text,style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
}
@Composable internal fun Readout(label: String,value: String) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(label,Modifier.weight(0.42f),fontSize=14.sp,color=colors.onSurfaceVariant)
        Text(value,Modifier.weight(0.58f),fontSize=14.sp,fontWeight=FontWeight.Medium,
            color=colors.onSurface,textAlign=androidx.compose.ui.text.style.TextAlign.End)
    }
}
@Composable internal fun Choices(options: List<String>, selected: Int, choose: (Int)->Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i,label -> FilterChip(selected == i,{ choose(i) },{ Text(label) }) }
    }
}
@Composable internal fun Confirm(title: String,info: String,onClose: ()->Unit,action: ()->Unit) {
    AlertDialog(onDismissRequest=onClose,title={ Text(title) },text={ Text(info) },
        confirmButton={ TextButton(onClick={ action(); onClose() }) { Text("Confirm") } },
        dismissButton={ TextButton(onClick=onClose) { Text("Cancel") } })
}

@Composable
private fun Glyph(index: Int) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.width/24
        fun p(x: Int,y: Int) = Offset(x*u,y*u)
        fun line(a: Int,b: Int,c: Int,d: Int) = drawLine(ink,p(a,b),p(c,d),1.8f*u,StrokeCap.Round)
        when(index) {
            0 -> { line(3,19,10,5);line(10,5,17,19);line(3,19,21,19);line(14,12,17,8);line(17,8,22,18) }
            1 -> { line(2,17,8,11);line(8,11,12,14);line(12,14,21,5);line(3,21,21,21) }
            2 -> { drawCircle(ink,2*u);for (r in listOf(6,10)) for (a in listOf(-48,132))
                drawArc(ink,a.toFloat(),96f,false,p(12-r,12-r),Size(2*r*u,2*r*u),style=Stroke(1.8f*u)) }
            3 -> { drawCircle(ink,9*u,style=Stroke(1.8f*u)); line(12,7,12,12);line(12,12,16,15) }
            else -> for (y in listOf(5,12,19)) {
                val x=if (y==12) 8 else 16
                line(3,y,x-2,y);line(x+2,y,21,y);drawCircle(ink,2*u,p(x,y),style=Stroke(1.8f*u))
            }
        }
    }
}

@Composable
fun Elevate(vm: FieldModel, gpsPermission: ()->Unit, permissions: (Boolean)->Unit) {
    val state by vm.live.collectAsStateWithLifecycle()
    val records by vm.sessions.collectAsStateWithLifecycle()
    val refs by vm.references.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val labels = listOf("Measure","Traces","Sensors","History")
    var page by rememberSaveable { mutableIntStateOf(0) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var exporting by rememberSaveable { mutableStateOf(false) }
    val context: Context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val recorder = vm.recorder
    val selected = records.find { it.id == detail }
    LaunchedEffect(vm) {
        vm.sharing.receiveAsFlow().collect { intent -> context.startActivity(intent) }
    }
    LaunchedEffect(state.message) {
        if (state.message.isNotEmpty()) {
            snackbar.showSnackbar(state.message)
            recorder.message("")
        }
    }
    BackHandler(page != 0 || detail != null) {
        if (detail != null) detail = null else page = 0
    }
    MaterialTheme(colorScheme=if (isSystemInDarkTheme()) night else day) {
        CompositionLocalProvider(UnitDisplay provides state.settings.units) {
            Scaffold(containerColor=colors.background,snackbarHost={ SnackbarHost(snackbar) },topBar={
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal=18.dp,vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Image(painterResource(dev.elevate.R.drawable.mark),null,Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(10.dp))
                    Text("Elevate",fontWeight=FontWeight.Bold,fontSize=21.sp,color=colors.onSurface)
                    Text(" Precision",fontWeight=FontWeight.Normal,fontSize=21.sp,color=colors.primary)
                    Spacer(Modifier.weight(1f))
                    if (page >= 4 || detail != null) TextButton(onClick={
                        if (detail != null) detail = null else page=0
                    }) { Text("Back") }
                    else IconButton(onClick={ page=4 },modifier=Modifier.semantics { contentDescription="Settings" }) { Glyph(4) }
                }
            },bottomBar={
                NavigationBar(containerColor=colors.surface) {
                    labels.forEachIndexed { i,label ->
                        NavigationBarItem(selected=page==i, onClick={ detail=null;page=i },
                            icon={ Glyph(i) },label={ Text(label) })
                    }
                }
            }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding),contentAlignment=Alignment.TopCenter) {
                    Box(Modifier.widthIn(max=720.dp).fillMaxSize()) {
                        key(page,detail) {
                            when (page) {
                                0 -> Dashboard(state,vm,gpsPermission,{page=5},{page=4},{
                                    val id = if (state.session != null) recorder.save() else records.firstOrNull()?.id
                                    if (id != null) { page=3;detail=id;exporting=true }
                                    else recorder.message("Save a measurement before exporting.")
                                })
                                1 -> Page { Heading("Live traces"); Traces(state.graph) }
                                2 -> Diagnostics(state,recorder.canLocate())
                                3 -> if (selected != null) RecordDetail(selected,records,vm,exporting,
                                    { exporting=false },{ detail=null })
                                else History(records,state.session) { detail=it;exporting=false }
                                4 -> Options(state,recorder,permissions) { page=0 }
                                5 -> CalibrationWizard(state,refs,vm) { page=0 }
                            }
                        }
                    }
                    if (busy || !state.initialized) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
    }
}
