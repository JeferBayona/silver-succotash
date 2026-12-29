package dev.elevate

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.elevate.data.*
import dev.elevate.export.*
import dev.elevate.recording.*
import dev.elevate.ui.Elevate
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

class ElevateApp : Application() {
    val recorder by lazy { Recorder(this,Store.open(this).records()) }
}

class FieldModel(application: Application) : AndroidViewModel(application) {
    val recorder = (application as ElevateApp).recorder
    val live = recorder.live
    private val db = recorder.db
    val sessions = db.sessions().stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
    val references = db.references().stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
    val sharing = Channel<Intent>(1)
    val busy = MutableStateFlow(false)
    fun edit(id: String,title: String,note: String) = viewModelScope.launch { db.edit(id,title,note) }
    fun remove(id: String) = viewModelScope.launch { db.delete(id) }
    fun removeCalibration(utc: Long) = viewModelScope.launch { db.deleteReference(utc) }
    suspend fun graph(id: String) = withContext(Dispatchers.IO) { db.trace(id) }
    fun export(session: Session, format: Format) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val intent = withContext(Dispatchers.IO) {
                    Exporter.share(getApplication(),db,session,format)
                }
                sharing.send(intent)
            } catch (e: Exception) {
                recorder.message(e.localizedMessage ?: "Export failed")
            } finally { busy.value = false }
        }
    }
    fun start() {
        if (live.value.paused) recorder.resume() else if (!recorder.startTrack()) return
        val ctx = getApplication<Application>()
        try { ctx.startForegroundService(Intent(ctx,TrackingService::class.java)) }
        catch (e: RuntimeException) {
            recorder.pause()
            recorder.message("Background service unavailable. Return to the dashboard and resume.")
        }
    }
}

class MainActivity : ComponentActivity() {
    private val recorder get() = (application as ElevateApp).recorder
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        recorder.permissionsChanged()
        if (it.values.any { allowed -> !allowed }) recorder.message("Some permissions declined. Unavailable sources will be skipped.")
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Elevate(viewModel(), gpsPermission = {
                permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { includeGps ->
                val list = buildList {
                    if (includeGps) {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                    if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACTIVITY_RECOGNITION)
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (list.isNotEmpty()) permissions.launch(list.toTypedArray()) else recorder.permissionsChanged()
            }
        }
    }
    override fun onStart() { super.onStart(); recorder.visible(true) }
    override fun onStop() { recorder.visible(false); super.onStop() }
}
