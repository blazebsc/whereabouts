package app.paralino.android.safety

import android.content.Context
import org.json.JSONObject
import kotlin.math.max

/**
 * On-device crash confirmation: a 1D-CNN (~44K params, 171KB) that scores an
 * 8-second accelerometer window (3 × 400 @ 50 Hz) for crash likelihood.
 * Trained on 22.6K real verified crashes from the VZCrash dataset plus
 * WISDM phone motion, real S23 recordings and synthetic phone-mount pulses.
 * Runs in <1 ms on any phone.
 *
 * Returns a probability [0, 1]. The caller gates the SOS escalation:
 * score ≥ 0.5 → normal 45 s countdown; score < 0.5 → extended 90 s countdown
 * (never skipped — the model is a filter, not a hard gate).
 */
class CrashModelClassifier(context: Context, modelPath: String? = null) {

    private val weights: FloatArray
    private val layerInfo: Map<String, LayerSpec>
    private val tensors: Map<String, FloatArray>

    data class LayerSpec(val offset: Int, val count: Int, val shape: List<Int>)

    companion object {
        fun fromFile(context: Context, path: String): CrashModelClassifier {
            // loads a downloaded model update from the files dir
            return CrashModelClassifier(context, path)
        }
    }

    init {
        val bytes = if (modelPath != null) {
            java.io.File(modelPath).readBytes()
        } else {
            context.assets.open("crash_model_weights.bin").readBytes()
        }
        weights = FloatArray(bytes.size / 4) { i ->
            val b = bytes
            val bits = (b[i * 4].toInt() and 0xFF) or
                (b[i * 4 + 1].toInt() and 0xFF) shl 8 or
                (b[i * 4 + 2].toInt() and 0xFF) shl 16 or
                (b[i * 4 + 3].toInt() and 0xFF) shl 24
            Float.fromBits(bits)
        }
        val spec = context.assets.open("crash_model_spec.json").bufferedReader().use { it.readText() }
        val json = JSONObject(spec).getJSONObject("layers")
        layerInfo = json.let { obj ->
            buildMap {
                for (key in obj.keys()) {
                    val entry = obj.getJSONObject(key)
                    put(key, LayerSpec(entry.getInt("offset"), entry.getInt("count"),
                        entry.getJSONArray("shape").let { arr -> List(arr.length()) { arr.getInt(it) } }))
                }
            }
        }
        // reject truncated/mismatched or non-finite model files up front instead
        // of throwing mid-incident or producing NaN scores
        val expectedCount = layerInfo.values.sumOf { it.count }
        if (weights.size != expectedCount) {
            throw IllegalStateException("Model has ${weights.size} weights, spec expects $expectedCount")
        }
        if (weights.any { it.isNaN() || it.isInfinite() }) {
            throw IllegalStateException("Model contains non-finite weights")
        }
        // slice each tensor once; score() runs during a crash countdown
        tensors = layerInfo.mapValues { (_, s) -> weights.copyOfRange(s.offset, s.offset + s.count) }
        for (key in listOf(
            "conv.0.weight", "conv.0.bias", "conv.3.weight", "conv.3.bias",
            "head.1.weight", "head.1.bias", "head.4.weight", "head.4.bias"
        )) {
            if (key !in tensors) throw IllegalStateException("Model spec missing $key")
        }
    }

    /** Returns crash probability [0, 1] for a (400, 3) window of accel samples. */
    fun score(window: Array<FloatArray>): Float {
        require(window.size == 400 && window.all { it.size >= 3 }) { "Expected a (400, 3) accelerometer window" }
        // window is (400, 3) row-oriented → transpose to (3, 400) channels-first
        val input = FloatArray(3 * 400)
        for (i in 0 until 400) {
            input[i] = window[i][0]
            input[400 + i] = window[i][1]
            input[800 + i] = window[i][2]
        }

        // conv1: (3, 400) → (32, 200), k=5 s=2 p=2
        val c1 = conv1d(input, 400, "conv.0.weight", "conv.0.bias", 3, 32, 5, 2, 2)
        // maxpool(4): (32, 200) → (32, 50)
        val mp = maxPool1d(c1, 200, 32, 4)
        // conv2: (32, 50) → (64, 25), k=5 s=2 p=2
        val c2 = conv1d(mp, 50, "conv.3.weight", "conv.3.bias", 32, 64, 5, 2, 2)
        // adaptive avg pool: (64, 25) → (64, 8)
        val pooled = adaptiveAvgPool(c2, 25, 64, 8)
        // flatten → (512)
        val flat = FloatArray(512)
        for (ch in 0 until 64) for (i in 0 until 8) flat[ch * 8 + i] = pooled[ch * 8 + i]
        // linear1: (512) → (64)
        val l1 = linear(flat, "head.1.weight", "head.1.bias", 64, 512)
        for (i in l1.indices) l1[i] = max(l1[i], 0f) // ReLU
        // linear2: (64) → (2)
        val logits = linear(l1, "head.4.weight", "head.4.bias", 2, 64)

        // softmax over [not-crash, crash]
        val expCrash = kotlin.math.exp(logits[1] - max(logits[0], logits[1]))
        val expAll = kotlin.math.exp(logits[0] - max(logits[0], logits[1])) + expCrash
        return expCrash / expAll
    }

    private fun getWeights(prefix: String): Pair<FloatArray, FloatArray> {
        val w = tensors["$prefix.weight"] ?: return Pair(FloatArray(0), FloatArray(0))
        val b = tensors["$prefix.bias"] ?: return Pair(w, FloatArray(0))
        return Pair(w, b)
    }

    private fun conv1d(input: FloatArray, inLen: Int, wKey: String, bKey: String,
                       inCh: Int, outCh: Int, kernel: Int, stride: Int, padding: Int): FloatArray {
        val (w, b) = getWeights(wKey)
        val inLenPadded = inLen + 2 * padding
        val outLen = (inLenPadded - kernel) / stride + 1
        val out = FloatArray(outCh * outLen)
        for (oc in 0 until outCh) {
            for (oi in 0 until outLen) {
                var sum = b[oc]
                for (ic in 0 until inCh) {
                    for (ki in 0 until kernel) {
                        val ii = oi * stride + ki - padding
                        if (ii in 0 until inLen) {
                            sum += input[ic * inLen + ii] * w[oc * inCh * kernel + ic * kernel + ki]
                        }
                    }
                }
                out[oc * outLen + oi] = max(sum, 0f) // ReLU
            }
        }
        return out
    }

    private fun maxPool1d(input: FloatArray, inLen: Int, channels: Int, poolSize: Int): FloatArray {
        val outLen = inLen / poolSize
        val out = FloatArray(channels * outLen)
        for (ch in 0 until channels) {
            for (oi in 0 until outLen) {
                var m = Float.NEGATIVE_INFINITY
                for (ki in 0 until poolSize) {
                    val v = input[ch * inLen + oi * poolSize + ki]
                    if (v > m) m = v
                }
                out[ch * outLen + oi] = m
            }
        }
        return out
    }

    private fun adaptiveAvgPool(input: FloatArray, inLen: Int, channels: Int, outLen: Int): FloatArray {
        val out = FloatArray(channels * outLen)
        for (ch in 0 until channels) {
            for (oi in 0 until outLen) {
                // PyTorch adaptive_avg_pool1d: start=floor(i*in/out),
                // end=ceil((i+1)*in/out). Using floor for end shifted 7 of 8
                // bins (25→8) and fed the model misaligned features.
                val start = oi * inLen / outLen
                val end = max(start + 1, ((oi + 1) * inLen + outLen - 1) / outLen)
                var sum = 0f
                for (i in start until end) sum += input[ch * inLen + i]
                out[ch * outLen + oi] = sum / (end - start)
            }
        }
        return out
    }

    private fun linear(input: FloatArray, wKey: String, bKey: String, outSize: Int, inSize: Int): FloatArray {
        val (w, b) = getWeights(wKey)
        val out = FloatArray(outSize)
        for (oc in 0 until outSize) {
            var sum = b[oc]
            for (ic in 0 until inSize) sum += input[ic] * w[oc * inSize + ic]
            out[oc] = sum
        }
        return out
    }
}
