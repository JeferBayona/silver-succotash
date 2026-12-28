package dev.elevate.export

import android.content.*
import androidx.core.content.FileProvider
import dev.elevate.*
import dev.elevate.data.*
import java.io.*
import java.time.Instant
import java.util.UUID

enum class Format(val mime: String) {
    CSV("text/csv"), JSON("application/json"), GPX("application/gpx+xml"), KML("application/vnd.google-earth.kml+xml")
}
object Exporter {
    private fun xml(s: String) = s.filter { it >= ' ' || it in "\n\t\r" }
        .replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
    private fun csv(s: Any?) = "\"" + (s?.toString() ?: "").replace("\"","\"\"") + "\""
    private const val header = "kind,utc_ms,elapsed_ns,lat_deg,lon_deg,wgs84_m,msl_m,pressure_hpa,filtered_hpa,baro_m,fused_m,speed_up_mps,hacc_m,vacc_m,sigma_m,sources,absolute_m,datum,absolute_sigma_m,acceleration_up_mps2,detail_json"
    private fun row(kind: String, utc: Long, ns: Long, fix: Fix?, f: Frame?, detail: String) =
        listOf(kind,utc,ns,fix?.lat,fix?.lon,fix?.ellipsoid,fix?.msl,f?.rawHpa,f?.hpa,f?.baro,f?.z,
            f?.velocity,fix?.hAcc,fix?.vAcc,f?.sigma,f?.sources,f?.absolute?.m,f?.absolute?.datum,
            f?.absolute?.sigma,f?.motion?.up,detail).joinToString(",") { csv(it) }

    suspend fun write(db: Records, session: Session, format: Format, w: Writer) {
        val summary = session.summary()
        val title = xml(session.title)
        val metadata = codec.encodeToString(session.copy(content = ""))
        var count = 0
        var previous = -1L
        when (format) {
            Format.JSON -> w.write("""{"session":$metadata,"summary":${session.content},"batches":[""")
            Format.CSV -> {
                w.appendLine(header)
                w.appendLine(row("session",session.utc,0,null,null,codec.encodeToString(session)))
            }
            Format.GPX -> w.appendLine("""<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="Elevate Precision" xmlns="http://www.topografix.com/GPX/1/1" xmlns:ep="urn:dev.elevate:survey:1"><metadata><name>$title</name><desc>${xml(session.notes)}</desc><extensions><ep:summary>${xml(session.content)}</ep:summary></extensions></metadata><trk><name>$title</name><trkseg>""")
            Format.KML -> w.appendLine("""<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>$title</name><description>${xml(session.notes)}</description><ExtendedData><Data name="summary"><value>${xml(session.content)}</value></Data></ExtendedData>""")
        }
        for (i in 0 until db.count(session.id)) {
            val payload = requireNotNull(db.batch(session.id,i)).read()
            when (format) {
                Format.JSON -> {
                    if (i != 0) w.write(",")
                    w.write(codec.encodeToString(payload))
                }
                Format.CSV -> {
                    val near = payload.frames.firstOrNull() ?: summary.end
                    payload.frames.forEach { w.appendLine(row("frame",it.utc,it.ns,it.fix,it,codec.encodeToString(it))) }
                    payload.raw.forEach {
                        val utc = near?.let { n -> n.utc+(it.ns-n.ns)/1_000_000 } ?: session.utc
                        w.appendLine(row("raw",utc,it.ns,null,null,codec.encodeToString(it)))
                    }
                    payload.fixes.forEach { w.appendLine(row("location",it.utc,it.ns,it,null,codec.encodeToString(it))) }
                }
                else -> for (f in payload.frames) {
                    val fix = f.fix?.takeIf { it.horizontalGood && it.ns > previous } ?: continue
                    previous = fix.ns
                    count++
                    val height = f.absolute?.takeIf { it.datum == "MSL" }?.m ?: fix.msl
                    val time = Instant.ofEpochMilli(fix.utc)
                    val detail = xml(codec.encodeToString(f))
                    if (format == Format.GPX) {
                        val ele = height?.let { "<ele>$it</ele>" }.orEmpty()
                        w.appendLine("""<trkpt lat="${fix.lat}" lon="${fix.lon}">$ele<time>$time</time><extensions><ep:frame>$detail</ep:frame></extensions></trkpt>""")
                    } else {
                        val mode = if (height != null) "absolute" else "clampToGround"
                        val coords = "${fix.lon},${fix.lat}" + height?.let { ",$it" }.orEmpty()
                        w.appendLine("""<Placemark><TimeStamp><when>$time</when></TimeStamp><ExtendedData><Data name="frame"><value>$detail</value></Data></ExtendedData><Point><altitudeMode>$mode</altitudeMode><coordinates>$coords</coordinates></Point></Placemark>""")
                    }
                }
            }
        }
        when (format) {
            Format.JSON -> w.write("]}")
            Format.CSV -> Unit
            Format.GPX -> w.write("</trkseg></trk></gpx>")
            Format.KML -> w.write("</Document></kml>")
        }
        if (format == Format.GPX || format == Format.KML)
            require(count > 0) { "No reliable positions in this session. Use CSV or JSON." }
    }

    suspend fun share(context: Context,db: Records,session: Session,format: Format): Intent {
        val dir = File(context.cacheDir,"exports").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis()-it.lastModified() > 86_400_000 }?.forEach { it.delete() }
        val file = File(dir,"Elevate-${UUID.randomUUID().toString().take(8)}.${format.name.lowercase()}")
        try { file.bufferedWriter().use { write(db,session,format,it) } }
        catch (e: Exception) { file.delete(); throw e }
        val uri = FileProvider.getUriForFile(context,"${context.packageName}.exports",file)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = format.mime
            putExtra(Intent.EXTRA_STREAM,uri)
            clipData = ClipData.newRawUri(file.name,uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        },"Export field data")
    }
}
