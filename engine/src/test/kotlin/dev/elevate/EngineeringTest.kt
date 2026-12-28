package dev.elevate

import dev.elevate.fusion.*
import dev.elevate.measurement.*
import dev.elevate.calibration.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class EngineeringTest {
    private fun point(rows: List<Truth>, start: Int): Endpoint {
        val window = Window(5)
        return rows.asSequence().filter { it.t >= start }.mapNotNull { window.push(it.frame) }.first()
    }
    @Test fun stationaryAndLongSession() {
        val track = Track()
        val end = Scenario(duration=7200.0,hz=2).simulate().onEach { track.add(it.frame) }.last()
        assertTrue(end.frame.stable)
        assertEquals(0.0,end.frame.velocity!!,0.15)
        assertEquals(0.0,track.totals.gain,0.01)
        assertEquals(0.0,track.totals.loss,0.01)
        assertEquals(7200.0,track.totals.seconds,0.01)
    }
    @Test fun stairsFloorsAndElevator() {
        for (rise in listOf(3.1,-3.25,15.0)) {
            val rows = Scenario(path={ ramp(it,rise) }).simulate().toList()
            val result = Survey.measure(point(rows,2),point(rows,26),Settings(mode=Mode.FLOOR))!!
            println("Height $rise   ${Metrics.evaluate(rows)}   endpoint ${result.rise} ± ${result.sigma}")
            assertEquals(rise,result.rise,0.16)
            assertEquals(rise,rows.last().frame.z!!,0.38)
            assertFalse(rows.first { it.t == 16.0 }.frame.stable)
        }
    }
    @Test fun hillClimbSatelliteOutageAndOutlier() {
        val rows = Scenario(duration=130.0,path={ ramp(it,24.0,10.0,95.0) },
            gps={ it !in 40.0..90.0 }, errors={ if (it == 30.0) 150.0 else 0.0 }).simulate().toList()
        val m = Metrics.evaluate(rows)
        println("Hill $m")
        assertTrue(m.rmse < 0.65 && m.peak < 1.6)
        assertTrue(rows.first { it.t == 70.0 }.frame.fix == null)
        assertTrue(rows.last().frame.absolute?.datum == "WGS84 ellipsoid")
    }
    @Test fun terrainGeometryAndCarryingHeight() {
        val rows = Scenario(path={ ramp(it,2.2) }).simulate().toList()
        val r = Survey.measure(point(rows,2),point(rows,26),Settings(heightA=1.0,heightB=1.2,run=4.0))!!
        assertEquals(2.0,r.rise,0.15)
        assertEquals(50.0,r.slope!!.grade!!,4.0)
        assertEquals(26.565,r.slope.angle!!,2.0)
        assertEquals(sqrt(20.0),r.slope.length!!,0.15)
        assertNull(slope(2.0,0.1,4.0,3.0).grade)
        assertEquals(-45.0,slope(-1.0,0.1,1.0,0.0).angle!!,0.01)
    }
    @Test fun closureAndRepeatability() {
        val estimates = (1..10).map { seed ->
            val rows = Scenario(duration=65.0,path={ ramp(it,4.0)-ramp(it,4.0,36.0) },
                driftMPerMinute=0.8,seed=seed.toLong()).simulate().toList()
            val r = Survey.measure(point(rows,2),point(rows,27),Settings(),point(rows,54))!!
            assertEquals(0.69,r.closure!!,0.13)
            assertEquals(4.0,r.rise,0.13)
            r.rise
        }
        println("Repeatability SD ${estimates.sd()} m, mean ${estimates.average()} m")
        assertTrue(estimates.sd() < 0.08)
    }
    @Test fun shockAndMissingSensors() {
        val rows = Scenario(shockHpa={ if (it in 8.0..8.4) 2.0 else 0.0 },
            pressure={ it !in 20.0..29.0 },motion={ it < 20.0 }).simulate().toList()
        val bad = rows.first { it.t == 9.0 }.frame
        assertTrue(!bad.stable && bad.warning != null)
        assertNull(rows.first { it.t == 27.0 }.frame.z)
        assertNull(rows.last().frame.motion.still)
        assertEquals(0.0,rows.last().frame.z!!,0.4)
        assertNull(Scenario(pressure={false},motion={false}).simulate().last().frame.z)
    }
    @Test fun noBarometerAndPoorFix() {
        val rows = Scenario(pressure={false},path={ramp(it,12.0)},gps={true},gnssSigma=2.5).simulate().toList()
        val r = Survey.measure(point(rows,2),point(rows,26),Settings())!!
        assertFalse(r.pressureBased)
        assertEquals(12.0,r.rise,5.0)
        assertTrue(r.sigma > 3.0)
        assertNull(Scenario(gps={true},pressure={false},gnssSigma=45.0).simulate().last().frame.z)
    }
    @Test fun rotationAndPocket() {
        val sensor = MotionProcessor(5.0)
        fun send(key:String,vararg data:Float) = sensor.accept(Raw(1L,key,data.toList(),3))
        send("Rotation",0.70710677f,0f,0f,0.70710677f)
        send("Accelerometer",0f,10.80665f,0f)
        send("Proximity",0f)
        val m = sensor.read(1L)
        assertEquals(1.0,m.up!!,0.001)
        assertEquals(90.0,m.tilt!!,0.01)
        assertTrue(m.covered!!)
    }
    @Test fun referenceAndTemperature() {
        val c = Calibration(1000,"benchmark",Altitude(30.0,0.2,"MSL"),990.0,290.0)
        assertEquals(30.0,c.at(990.0,290.0,1000).m,0.0)
        assertTrue(c.at(988.0,290.0,120000).m > 45)
        assertTrue(Atmosphere.virtualK(20.0,80.0,990.0) > 293.15)
        assertTrue(c.at(990.0,290.0,3601000).sigma > 5.0)
    }
    @Test fun trackingGainAndLoss() {
        val track = Track()
        Scenario(duration=70.0,path={ ramp(it,10.0)-ramp(it,7.0,40.0) }).simulate().forEach { track.add(it.frame) }
        assertEquals(10.0,track.totals.gain,1.4)
        assertEquals(7.0,track.totals.loss,1.4)
    }
}
