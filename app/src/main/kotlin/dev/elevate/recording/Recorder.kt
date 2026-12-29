package dev.elevate.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.*
import dev.elevate.*
import dev.elevate.calibration.Calibration
import dev.elevate.data.*
import dev.elevate.fusion.FusionEngine
import dev.elevate.gnss.*
import dev.elevate.measurement.*
import dev.elevate.measurement.Result
import dev.elevate.sensors.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class Capture { A, B, RETURN }
data class Live(
    val settings: Settings = Settings(), val frame: Frame? = null, val graph: List<Frame> = emptyList(),
    val session: String? = null, val tracking: Boolean = false, val paused: Boolean = false,
    val capture: Capture? = null, val progress: Double = 0.0, val a: Endpoint? = null,
    val results: List<Result> = emptyList(), val totals: Totals = Totals(),
    val hardware: List<SensorInfo> = emptyList(), val sky: List<Satellite> = emptyList(),
    val battery: Int? = null, val usedPercent: Int? = null, val message: String = "",
    val calibration: Calibration? = null, val initialized: Boolean = false,
    val gpsCount: Int = 0, val captureHint: String = ""
)

/** Accessed on main. Ordered, compressed Room writes run off the sensor callback thread. */
class Recorder(private val context: Context, val db: Records) {
    private val prefs = Preferences(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes = Channel<suspend () -> Unit>(32)
    private val state = MutableStateFlow(Live())
    val live = state.asStateFlow()
    private var s: Live
        get() = state.value
        set(value) { state.value = value }
    private var engine = FusionEngine()
    private val raw = ArrayList<Raw>()
    private val fixes = ArrayList<Fix>()
    private val frames = ArrayList<Frame>()
    private val graph = ArrayDeque<Frame>()
    private var baseline = 0.0
    private var zeroBaro = 0.0
    private var sequence = 0
    private var flushTime = 0L
    private var window: Window? = null
    private var track = Track()
    private var charge: Int? = null
    private var visible = false
    private var tickJob: Job? = null
    private var slow = false
    private var readySince = 0L
    private var diagnosticTime = -1L
    private var batteryTime = -1L
    private var locationRate: Long? = null
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val sensors = DeviceSensors(context) {
        engine.accept(it)
        if (recording()) {
            raw += it
            if (raw.size >= 1400) flush()
        }
    }
    private val position = PositionSource(context) {
        engine.accept(it)
        if (recording()) fixes += it
    }
    fun canLocate() = position.permitted()
    val gpsOnly get() = !sensors.hasPressure

    private fun updateRate() {
        val ms = if (!s.settings.gps || !canLocate()) null
            else if (s.capture != null && s.frame?.hpa == null) 1000L else s.settings.profile.locationMs
        if (ms == locationRate) return
        if (ms != null) position.start(ms) else position.stop()
        locationRate = ms
    }
    private fun recording() = s.session != null && !s.paused
    private fun steps() = Build.VERSION.SDK_INT < 29 ||
        context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    init {
        engine = FusionEngine(sensors.proximityLimit)
        scope.launch(Dispatchers.IO) {
            for (write in writes) {
                try { write() } catch (e: Exception) {
                    withContext(Dispatchers.Main) { fail("Storage error. Check available space. ${e.localizedMessage}") }
                }
            }
        }
        scope.launch {
            val initial = prefs.flow.first()
            db.references().collect { history ->
                s = s.copy(calibration = history.firstOrNull { it.active }?.value(),
                    settings = if (s.initialized) s.settings else initial, initialized = true)
                if (visible && tickJob == null) listen()
            }
        }
    }
    private fun enqueue(block: suspend () -> Unit) {
        if (writes.trySend(block).isFailure) fail("Recording stopped. Storage cannot keep up.")
    }
    private fun fail(text: String) {
        s = s.copy(session = null, tracking = false, paused = false, capture = null, message = text)
        raw.clear()
        frames.clear()
        fixes.clear()
        if (!visible) listen()
    }
    fun message(text: String) { s = s.copy(message = text) }
    fun configure(settings: Settings) {
        if (s.session != null && settings.copy(units = s.settings.units) != s.settings) {
            message("Save or reset the session before changing measurement settings.")
            return
        }
        val restart = settings.copy(units = s.settings.units) != s.settings
        s = s.copy(settings = settings)
        scope.launch { prefs.set(settings) }
        if (restart) {
            resetView()
            listen()
        }
    }
    fun visible(value: Boolean) {
        visible = value
        if (!s.tracking || s.paused) listen()
    }
    fun permissionsChanged() { listen() }
    private fun listen() {
        tickJob?.cancel()
        tickJob = null
        sensors.stop()
        position.stop()
        locationRate = null
        if (!s.initialized || s.paused || (!visible && !s.tracking)) {
            if (recording()) flush()
            return
        }
        slow = false
        readySince = 0
        sensors.start(s.settings,false,steps())
        updateRate()
        tickJob = scope.launch {
            while (isActive) {
                tick()
                delay(when {
                    slow -> 400L
                    gpsOnly && !s.tracking -> 200L
                    else -> 100L
                })
            }
        }
    }
    private fun tick() {
        val t = SystemClock.elapsedRealtimeNanos()
        val f = engine.tick(t,System.currentTimeMillis(),s.settings,s.calibration)
        var row = f.copy(z = f.z?.minus(baseline),baro = f.baro?.minus(zeroBaro))
        if (s.paused) return
        if (f.motion.still != true || s.capture != null || s.settings.profile == Profile.HIGH || !f.stable)
            readySince = 0
        else if (readySince == 0L) readySince = t
        val reduce = readySince != 0L && t.since(readySince) >= 15
        if (reduce != slow) {
            slow = reduce
            sensors.start(s.settings,slow,steps())
        }
        if (recording()) {
            frames += row
            if (s.tracking) track.add(row)
        }
        if (s.capture != null) {
            val ep = window?.push(f)
            if (ep != null) {
                val reference = s.capture == Capture.A && ep.pressure == null
                finishPoint(ep,f)
                row = if (reference) f.copy(z=0.0,sigma=ep.sigma,absolute=ep.absolute)
                    else f.copy(z=f.z?.minus(baseline),baro=f.baro?.minus(zeroBaro))
            }
        }
        val diagnostic = visible && (diagnosticTime < 0 || t.since(diagnosticTime) >= 1)
        if (diagnostic) diagnosticTime = t
        val pollBattery = batteryTime < 0 || t.since(batteryTime) >= 15
        if (pollBattery) batteryTime = t
        val sample = graph.isEmpty() || t.since(graph.last().ns) >= 0.38
        if (sample) {
            graph += row
            if (graph.size > 900) graph.removeFirst()
        }
        val level = if (pollBattery) battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 } else s.battery
        s = s.copy(frame = row,graph = if (sample) graph.toList() else s.graph,
            hardware = if (diagnostic) sensors.report() else s.hardware, sky = position.sky, battery = level,
            usedPercent = charge?.let { start -> level?.let { start-it } },
            totals = track.totals, progress = window?.progress ?: 0.0,
            gpsCount = window?.fixes ?: 0, captureHint = window?.guidance.orEmpty())
        if (recording() && t.since(flushTime) >= 5) flush()
    }
    private fun summary(saved: Boolean) = Summary(s.settings,sensors.available,s.calibration,
        s.a,s.results,s.totals,s.frame,s.tracking,saved)
    private fun flush(saved: Boolean = false) {
        val id = s.session ?: return
        val payload = Payload(frames.toList(),raw.toList(),fixes.toList())
        val snap = summary(saved)
        frames.clear()
        raw.clear()
        fixes.clear()
        flushTime = SystemClock.elapsedRealtimeNanos()
        val index = sequence++
        enqueue { db.append(Batch(id,index,payload.compress()),codec.encodeToString(snap)) }
    }
    private fun begin(tracking: Boolean) {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val name = s.settings.mode.label+" · "+LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMM d HH:mm"))
        graph.clear()
        sequence = 0
        charge = s.battery
        track = Track()
        baseline = if (tracking) s.frame?.z?.plus(baseline) ?: 0.0 else 0.0
        zeroBaro = if (tracking) s.frame?.baro?.plus(zeroBaro) ?: 0.0 else 0.0
        s = s.copy(session = id,tracking = tracking,paused = false,a = null,results = emptyList(),
            graph = emptyList(),totals = Totals(),message = "")
        val initial = summary(false)
        enqueue { db.insert(Session(id,now,name,"",codec.encodeToString(initial))) }
    }
    fun capture(point: Capture) {
        if (s.tracking || s.capture != null) return
        if (point == Capture.A && s.session == null) begin(false)
        if (s.session == null || (point != Capture.A && s.a == null)) return
        window = Window(s.settings.seconds)
        s = s.copy(capture = point,progress = 0.0,message = "",gpsCount=0,captureHint="")
        updateRate()
    }
    fun cancelCapture() {
        window = null
        s = s.copy(capture = null,progress = 0.0)
        if (s.a == null) reset() else updateRate()
    }
    private fun finishPoint(ep: Endpoint, f: Frame) {
        when (s.capture) {
            Capture.A -> {
                val reference = ep.fix?.ellipsoid
                if (ep.pressure == null && reference != null) {
                    engine.setGpsReference(reference,ep.sigma)
                    baseline = 0.0
                } else baseline = ep.fused ?: 0.0
                zeroBaro = f.baro ?: 0.0
                graph.clear()
                s = s.copy(a = ep,message = "A locked. Move to B and settle.")
            }
            Capture.B, Capture.RETURN -> {
                val closing = s.capture == Capture.RETURN
                val b = if (closing) s.results.last().b else ep
                val result = Survey.measure(s.a!!,b,s.settings,if (closing) ep else null)
                if (result == null) message("No common height source. Restore the original sensor and retry.")
                else s = s.copy(results = (if (closing) s.results.dropLast(1) else s.results) + result,
                    message = if (closing) "Return to A checked. Review closure below." else "Point B captured.")
            }
            null -> return
        }
        window = null
        s = s.copy(capture = null)
        updateRate()
        flush()
    }
    fun startTrack(): Boolean {
        if (s.session != null || s.frame?.z == null) return false
        begin(true)
        return true
    }
    fun pause() {
        if (!s.tracking || s.paused) return
        flush()
        track.pause()
        s = s.copy(paused = true)
        listen()
    }
    fun resume() {
        if (s.tracking && s.paused) {
            s = s.copy(paused = false)
            listen()
        }
    }
    fun save(): String? {
        val id = s.session ?: return null
        if (s.capture != null) return null
        flush(true)
        s = s.copy(tracking = false,paused = false,session = null,message = "Saved in History.")
        if (!visible || tickJob == null) listen()
        return id
    }
    fun reset() {
        s.session?.let { enqueue { db.delete(it) } }
        resetView()
        listen()
    }
    private fun resetView() {
        window = null
        graph.clear()
        raw.clear()
        frames.clear()
        fixes.clear()
        baseline = 0.0
        zeroBaro = 0.0
        charge = null
        diagnosticTime = -1L
        batteryTime = -1L
        track = Track()
        engine = FusionEngine(sensors.proximityLimit)
        s = Live(s.settings,calibration = s.calibration,initialized = s.initialized)
    }
    fun calibrate(c: Calibration?) {
        if (s.session != null) return
        enqueue {
            if (c == null) db.clearCalibration()
            else db.calibrate(Reference(c.utc,codec.encodeToString(c),true))
        }
        message(if (c == null) "Absolute reference cleared." else "Absolute reference saved.")
    }
}
