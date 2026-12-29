package dev.elevate

import dev.elevate.fusion.FusionEngine
import dev.elevate.measurement.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

class GnssTest {
    private val settings = Settings(useLocation=true,window=20)
    private fun fix(t: Int, z: Double, accuracy: Double=3.0) =
        Fix(1_000_000_000L*t,1700000000000L+1000L*t,"gps",35.0,120.0,z,
            3.0,accuracy,speed=0.0,used=12,cn0=32.0,msl=z-19.0,mslAcc=hypot(accuracy,1.0))

    private fun row(f: Fix, ns: Long = f.ns) = Frame(ns,f.utc,null,null,null,288.15,
        f,Motion(still=true),null,0.0,0.0,f.noise,null,true,null,"Moderate",0.0,0.5,0.0,0.0,"gps")

    private fun endpoint(t: Int, height: Double, noise: Double=3.0, seconds: Int=20): Endpoint {
        val window = Window(seconds)
        return (t..t+seconds).firstNotNullOf { window.push(row(fix(it,height,noise))) }
    }

    @Test fun meaningfulRiseVersusUnresolvedChange() {
        val a = endpoint(1,100.0)
        val b = endpoint(50,120.0)
        val r = Survey.measure(a,b,settings)!!
        assertEquals("Good",r.confidence)
        assertEquals(20.0,r.rise,1e-8)
        assertTrue(r.sigma >= 2.0)
        assertEquals(101.0,b.absolute!!.m,1e-6)
        assertEquals("MSL",b.absolute.datum)
        val tiny = Survey.measure(a,endpoint(50,100.8),settings)!!
        assertEquals("Poor",tiny.confidence)
        assertTrue(tiny.explanation!!.contains("zero"))
        assertEquals("Moderate",Survey.measure(a,endpoint(50,120.0,seconds=5),settings)!!.confidence)
        assertEquals("Poor",Survey.measure(a,endpoint(50,200.0,noise=17.0),settings)!!.confidence)
        assertEquals("Moderate",Survey.measure(a,b.copy(motionChecked=false),settings)!!.confidence)
    }

    @Test fun heldFixDuplicatesAndBriefGaps() {
        val w = Window(5)
        val held=fix(1,100.0)
        for (i in 0..50) assertNull(w.push(row(held,held.ns+i*100_000_000L)))
        assertEquals(1,w.fixes)
        val capture = Window(5)
        for (t in 1..5) {
            val f=fix(t,100.0)
            if (t!=3) {
                assertNull(capture.push(row(f)))
                assertNull(capture.push(row(f.copy(ns=f.ns+150_000_000,source="fused"))))
            } else assertNull(capture.push(row(f.copy(vAcc=null)).copy(stable=false,z=null)))
        }
        val ep=capture.push(row(fix(6,100.0)))!!
        assertEquals(5,ep.samples)
        assertEquals(5.0,ep.duration,0.01)
    }

    @Test fun staleAndMovingWindowsCannotAccumulate() {
        val w=Window(10)
        for (t in 1..7) assertNull(w.push(row(fix(t,60.0))))
        assertNull(w.push(row(fix(8,60.0)).copy(motion=Motion(still=false))))
        assertEquals(0,w.fixes)
        assertNull(w.push(row(fix(9,60.0)).copy(motion=Motion(covered=true))))
        assertNull(w.push(row(fix(10,60.0).copy(speed=1.0))))
        for (t in 11..14) assertNull(w.push(row(fix(t,60.0))))
        for (t in 15..23) assertNull(w.push(row(fix(14,60.0),t*1_000_000_000L)))
        assertEquals(0,w.fixes)
        assertNull(w.push(row(fix(24,60.0).copy(ellipsoid=Double.NaN))))
        assertEquals(0,w.fixes)
    }

    @Test fun noisyAndDriftingWindowsFailSafely() {
        val w=Window(10)
        val result = (1..25).firstNotNullOf { t -> w.push(row(fix(t,80.0+1.8*t,2.0))) }
        assertTrue(result.duration >= 18)
        assertTrue(result.warning)
        assertTrue(result.sigma > 5)
        val r=Survey.measure(endpoint(1,100.0),endpoint(40,140.0),settings,endpoint(80,125.0))!!
        assertEquals("Poor",r.confidence)
        assertEquals(0.0,r.correction,0.0)
        assertEquals(40.0,r.rise,1e-6)
    }

    @Test fun correlatedErrorFloorAndSpikeRejection() {
        val short = endpoint(1,100.0,4.0,5)
        val long = endpoint(1,100.0,4.0,30)
        assertTrue(long.sigma < short.sigma)
        assertTrue(long.sigma >= 2.4)
        val w=Window(10)
        val result=(1..11).firstNotNullOf { t -> w.push(row(fix(t,if (t==5) 180.0 else 100.0))) }
        assertEquals(1,result.rejected)
        assertEquals(100.0,result.fix!!.ellipsoid!!,0.001)
    }

    @Test fun liveGpsRecoversFromPoorStartupAndGatedJump() {
        val e=FusionEngine()
        fun tick(f:Fix):Frame {
            e.accept(f)
            return e.tick(f.ns,f.utc,settings)
        }
        assertEquals("Poor",tick(fix(1,100.0,18.0)).confidence)
        e.setGpsReference(100.0,2.1)
        val f=tick(fix(2,100.0))
        assertNull(f.warning)
        assertEquals("Moderate",f.confidence)
        assertTrue(f.sigma!! < 4.0)
        val bad=tick(fix(3,180.0))
        assertEquals("Poor",bad.confidence)
        assertEquals(0.0,bad.gnssGain,0.0)
        assertEquals("Moderate",tick(fix(4,100.0)).confidence)
    }

    @Test fun benchmarkAgainstUnweightedMean() {
        val errors = mutableListOf<Double>()
        val old = mutableListOf<Double>()
        var covered = 0
        var completed = 0
        for (seed in 1..300) {
            val random=Random(seed.toLong())
            fun observe(t0:Int,height:Double): Pair<Endpoint,Double> {
                val w=Window(20)
                val elevations=mutableListOf<Double>()
                val bias=1.0*random.nextGaussian()
                var correlated=0.0
                for (t in 0..30) {
                    val acc=if (t%4==0) 10.0 else 2.8
                    correlated=0.6*correlated+0.8*random.nextGaussian()
                    val spike=if (t==7 && seed%2==0) (if (random.nextBoolean()) 38.0 else -38.0) else 0.0
                    val z=height+bias+acc*correlated+spike
                    elevations += z
                    val e=w.push(row(fix(t+t0,z,acc)))
                    if (e!=null) return e to elevations.average()
                }
                error("Window did not complete for seed $seed")
            }
            val (a,oldA)=observe(1,140.0)
            val (b,oldB)=observe(45,158.0)
            val measurement=Survey.measure(a,b,settings)!!
            val error=measurement.rise-18.0
            if (abs(error)<=1.96*measurement.sigma) covered++
            if (a.duration <= 20.0 && b.duration <= 20.0) completed++
            errors+=error
            old+=oldB-oldA-18.0
        }
        fun rms(v:List<Double>)=sqrt(v.map { it*it }.average())
        println("300 paired GPS trials. RMSE old=${rms(old)} new=${rms(errors)} MAE old=${old.map { abs(it) }.average()} new=${errors.map { abs(it) }.average()} 95% covered=$covered regular duration=$completed")
        assertTrue(rms(errors)<rms(old)*0.9)
        assertTrue(covered>=270)
    }
}
