package dev.elevate

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.elevate.data.*
import dev.elevate.export.*
import dev.elevate.fusion.FusionEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LocalIntegrationTest {
    @Test fun launchDashboard() {
        val controller = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val root = controller.get().findViewById<android.view.ViewGroup>(android.R.id.content)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Assert.assertTrue(root.childCount > 0)
            Assert.assertTrue(controller.get().application is ElevateApp)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun roomAndExports() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = Room.inMemoryDatabaseBuilder(context,Store::class.java).allowMainThreadQueries().build()
        try {
            val db = store.records()
            val engine = FusionEngine()
            val settings = Settings(useLocation=true)
            val raw = Raw(2_000_000_000L,"Pressure",listOf(989.73f),3)
            val fix = Fix(raw.ns,1720000000000,"gps",39.0,-72.0,40.0,2.0,4.0,msl=64.2,mslAcc=5.0)
            engine.accept(raw)
            engine.accept(fix)
            val frame = engine.tick(raw.ns,fix.utc,settings)
            val payload = Payload(listOf(frame),listOf(raw),listOf(fix))
            val summary = Summary(settings,"Pressure",null,end=frame,saved=true)
            val row = Session("test",fix.utc,"Stairs & landing","Quote < > \" π",codec.encodeToString(summary))
            db.insert(row)
            db.append(Batch(row.id,0,payload.compress()),row.content)
            Assert.assertEquals(payload,db.batch(row.id,0)!!.read())
            Assert.assertEquals(summary,db.sessions().first().single().summary())
            Assert.assertEquals(listOf(frame),db.trace(row.id))
            for (fmt in Format.entries) {
                val w = StringWriter()
                Exporter.write(db,row,fmt,w)
                val text=w.toString()
                when (fmt) {
                    Format.CSV -> Assert.assertTrue(text.contains("989.73") && text.contains("location"))
                    Format.JSON -> {
                        val json = Json.parseToJsonElement(text).jsonObject
                        Assert.assertEquals(payload,codec.decodeFromJsonElement<Payload>(json.getValue("batches").jsonArray[0]))
                    }
                    else -> {
                        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream())
                        Assert.assertEquals(fmt.name.lowercase(),xml.documentElement.nodeName)
                        Assert.assertTrue(text.contains("64.2"))
                    }
                }
            }
            db.edit(row.id,"Name","memo")
            Assert.assertEquals("memo",db.sessions().first().single().notes)
            db.delete(row.id)
            Assert.assertEquals(0,db.count(row.id))
        } finally { store.close() }
    }
}
