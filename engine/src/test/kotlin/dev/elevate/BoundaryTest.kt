package dev.elevate

import dev.elevate.fusion.*
import dev.elevate.calibration.*
import dev.elevate.measurement.*
import dev.elevate.accuracy.Quality
import org.junit.Assert.*
import org.junit.Test

class BoundaryTest {
    @Test fun staleFixAndMissingData() {
        val engine = FusionEngine()
        val fix = Fix(2_000_000_000L,1,"gps",0.0,0.0,65.0,2.0,3.0)
        val options = Settings(useLocation=true)
        engine.accept(fix)
        engine.accept(fix.copy(ns=fix.ns-1,ellipsoid=1200.0))
        assertEquals(65.0,engine.tick(fix.ns,1,options).absolute!!.m,0.0)
        val stale = engine.tick(fix.ns+8_000_000_000L,8001,options)
        assertNull(stale.fix)
        assertNull(stale.z)
        assertEquals("Insufficient Data",stale.confidence)
        assertFalse(fix.copy(vAcc=null).good)
        assertFalse(fix.copy(used=2).good)
        assertFalse(fix.copy(cn0=12.0).good)
        assertNull(fix.copy(hAcc=90.0).absolute())
        assertEquals("MSL",fix.copy(msl=48.0,mslAcc=4.5).absolute()!!.datum)
    }
    @Test fun pressureWindowResetsAndDeduplicates() {
        val rows=Scenario(duration=16.0,pressureNoise=0.0).simulate().toList()
        val window=Window(5)
        val first=rows.first { it.frame.stable }
        for (i in 0..30) assertNull(window.push(first.frame.copy(ns=first.frame.ns+i*100_000_000L)))
        assertNull(window.push(first.frame.copy(ns=first.frame.ns+3_100_000_000L,stable=false)))
        assertEquals(0.0,window.progress,0.0)
        val repeated=Window(5)
        val captured=rows.asSequence().filter { it.t>5 }.mapNotNull {
            repeated.push(it.frame.copy(pressureNs=it.t.toLong()*1_000_000_000))
        }.first()
        assertTrue(captured.samples in 5..6)
        val covered=Window(5)
        for (r in rows) assertNull(covered.push(r.frame.copy(motion=r.frame.motion.copy(covered=true))))
    }
    @Test fun noFictitiousMotionDuringGaps() {
        val rows=Scenario(duration=100.0,path={ramp(it,10.0)},pressure={it<16 || it>=90},
            accelBias=0.08).simulate().toList()
        assertTrue(rows.filter { it.t in 20.0..89.9 }.all { it.frame.z==null })
        assertEquals(10.0,rows.last().frame.z!!,0.45)
    }
    @Test fun zeroVelocityRejectsSlowClimb() {
        val sample=Scenario(path={ramp(it,4.0,5.0,25.0)},pressureNoise=0.0).simulate().last()
        assertEquals(4.0,sample.frame.z!!,0.2)
    }
    @Test fun uncertaintyAndModes() {
        assertEquals("Excellent",Quality.classify(0.2,true,false,true,true,20.0,null))
        assertEquals("Good",Quality.classify(0.2,true,false,true,true,5.0,null))
        assertEquals("Moderate",Quality.classify(0.2,true,false,true,false,30.0,null))
        assertEquals("Poor",Quality.classify(0.2,true,true,true,true,30.0,null))
        assertFalse(Settings(mode=Mode.FLOOR,useLocation=true).gps)
        assertEquals(20,Settings(mode=Mode.PRECISION,window=5).seconds)
        assertEquals(30,Settings(mode=Mode.PRECISION,window=30).seconds)
        assertTrue(Quality.pressureSigma(0.08,1000.0,288.0,5.0)>Quality.pressureSigma(0.08,1000.0,288.0,30.0))
    }
    @Test fun datelineAndPause() {
        val a=Fix(1,1,"gps",0.0,179.999,3.0,4.0,7.0)
        assertEquals(222.39,distance(a,a.copy(lon=-179.999)),0.1)
        val track=Track()
        val rows=Scenario(duration=36.0).simulate().toList()
        rows.filter { it.t<=10 }.forEach { track.add(it.frame) }
        track.pause()
        rows.filter { it.t>=31 }.forEach { track.add(it.frame.copy(z=20.0)) }
        assertEquals(15.0,track.totals.seconds,0.01)
        assertEquals(0.0,track.totals.gain,0.01)
    }
}
