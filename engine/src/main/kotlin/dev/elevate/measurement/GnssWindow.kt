package dev.elevate.measurement

import dev.elevate.*
import kotlin.math.*

/** Consecutive stationary location epochs. Held fixes and both providers' copies count once. */
internal class GnssWindow(private val seconds: Int) {
    private data class Epoch(val fix: Fix, val frame: Frame)
    private val epochs = ArrayDeque<Epoch>()
    private var start = -1L
    private var lastTick = -1L
    private var verified = true
    var progress = 0.0
        private set
    var message = "Waiting for a fresh vertical fix."
        private set
    val count get() = epochs.size

    fun reset() {
        epochs.clear()
        start = -1L
        lastTick = -1L
        progress = 0.0
        verified = true
        message = "Waiting for a fresh vertical fix."
    }

    fun push(f: Frame): Endpoint? {
        val fix = f.fix
        if (lastTick >= 0 && f.ns.since(lastTick) > 1.3) reset()
        lastTick = f.ns
        if (f.motion.still == false || f.motion.shock || f.motion.covered == true ||
            (fix != null && fix.good && (fix.speed ?: 0.0) >= 0.7)) {
            reset()
            message = if (f.motion.covered == true) "Uncover the phone." else "Hold still to start a new window."
            return null
        }
        if (epochs.isNotEmpty() && f.ns.since(epochs.last().fix.ns) > 7) reset()
        if (start < 0) start = f.ns
        verified = verified && f.motion.still == true
        if (fix == null || !fix.good || fix.ns < start || f.ns.since(fix.ns) !in 0.0..2.5) {
            message = "Waiting for a fresh vertical fix. Keep a clear view of the sky."
            return null
        }
        val prev = epochs.lastOrNull()
        if (prev != null && fix.ns.since(prev.fix.ns) < 0.8) {
            // Prefer the more precise duplicate, keeping one fixed epoch boundary.
            if (fix.ns >= prev.fix.ns && fix.noise < prev.fix.noise) {
                epochs[epochs.lastIndex] = Epoch(fix.copy(ns=prev.fix.ns),f)
            }
            return null
        }
        epochs.addLast(Epoch(fix,f))
        while (epochs.size > 64 || fix.ns.since(epochs.first().fix.ns) > seconds+15.0) epochs.removeFirst()
        val span = fix.ns.since(epochs.first().fix.ns)
        progress = minOf(0.98,span/seconds,epochs.size/5.0)
        message = "Hold still under open sky. Collecting fresh GPS fixes."
        if (span < seconds - 0.15 || epochs.size < 5) return null

        val heights = epochs.map { it.fix.ellipsoid!! }
        val center = heights.median()
        val mad = 1.4826 * heights.map { abs(it-center) }.median()
        val typical = epochs.map { it.fix.noise }.median()
        val gate = max(4.0,3.5*max(mad,typical))
        val kept = epochs.filter { abs(it.fix.ellipsoid!!-center) <= gate }
        val n = kept.size
        if (n < 5 || kept.last().fix.ns.since(kept.first().fix.ns) < 0.75*seconds) {
            message = "Waiting for five consistent fixes across the capture window."
            return null
        }
        // Cap leverage from a single optimistically precise fix. Apply Huber weights.
        val weights = kept.map {
            val radius = max(typical,mad)*1.5
            val residual = abs(it.fix.ellipsoid!!-center)
            min(1.0,radius/max(0.001,residual))/max(typical/2,it.fix.noise).pow(2)
        }
        val total = weights.sum()
        fun mean(fn: (Epoch) -> Double) = kept.indices.sumOf { weights[it]*fn(kept[it]) } / total
        val z = mean { it.fix.ellipsoid!! }
        val sd = kept.map { it.fix.ellipsoid!! }.sd()
        val nominal = sqrt(mean { it.fix.noise.pow(2) })
        val effective = min(total*total/weights.sumOf { it*it }, max(1.0,span/5.0))
        val half = n/2
        val shift = abs(kept.take(half).map { it.fix.ellipsoid!! }.median() -
            kept.takeLast(half).map { it.fix.ellipsoid!! }.median())
        // A common bias survives averaging. Include sensitivity to a changing solution.
        val sigma = maxOf(1.5, max(sd,nominal)*sqrt(0.36+0.64/effective),shift/2)
        val unstable = shift > 2*nominal || sd > 1.8*nominal || n < epochs.size*0.75
        if (unstable && span < seconds+8) {
            message = "GPS heights disagree. Checking up to 8 more seconds."
            return null
        }
        val reference = kept[n/2].fix
        val lat = mean { it.fix.lat }
        val lon = Math.toDegrees(atan2(mean { sin(Math.toRadians(it.fix.lon)) },
            mean { cos(Math.toRadians(it.fix.lon)) }))
        val horizontal = reference.copy(lat=lat,lon=lon)
        val hAcc = max(sqrt(mean { it.fix.hAcc!!.pow(2) }),sqrt(mean { distance(horizontal,it.fix).pow(2) }))
        // Relative differences always use WGS84. Only apply an observed geoid offset to the display.
        val offsets = kept.mapNotNull { e -> e.fix.msl?.let { e.fix.ellipsoid!!-it } }
        val msl = if (offsets.isEmpty()) null else z-offsets.median()
        val mslSigma = msl?.let {
            val extras = kept.filter { e -> e.fix.msl != null }.map { e ->
                val acc = e.fix.mslAcc ?: return@map 1.0
                sqrt(max(0.0,acc.pow(2)-e.fix.vAcc!!.pow(2)))
            }
            hypot(sigma,hypot(extras.median(),offsets.sd()))
        }
        val averaged = horizontal.copy(ellipsoid=z,hAcc=hAcc,vAcc=sigma,msl=msl,mslAcc=mslSigma)
        val absolute = if (msl != null) Altitude(msl,mslSigma!!,"MSL") else Altitude(z,sigma,"WGS84 ellipsoid")
        val combined = kept.mapNotNull { it.frame.z }
        progress = 1.0
        return Endpoint(reference.ns,reference.utc,null,f.tempK,averaged,absolute,
            combined.takeIf { it.isNotEmpty() }?.average(),sd,sigma,span,n,verified,
            unstable || hAcc > 20 || !averaged.horizontalGood,0.0,
            rejected=epochs.size-n,shift=shift)
    }
}
