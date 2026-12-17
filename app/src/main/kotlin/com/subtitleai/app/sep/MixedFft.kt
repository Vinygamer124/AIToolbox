package com.subtitleai.app.sep

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * FFT phức kích thước bất kỳ (phân tích thừa số 4,2,3,5,…), tính ngoài-chỗ, không cấp phát khi chạy.
 * MDX-Net dùng n_fft 5120 / 6144 / 7680 (không phải luỹ thừa của 2) nên cần FFT hỗn hợp radix.
 * Mỗi luồng phải dùng một thể hiện riêng (có mảng tạm bên trong).
 */
class MixedFft(val n: Int) {
    private val fac: IntArray
    private val wr = DoubleArray(n)
    private val wi = DoubleArray(n)
    private val rootR: Array<DoubleArray>
    private val rootI: Array<DoubleArray>
    private val ar: DoubleArray
    private val ai: DoubleArray

    init {
        val f = ArrayList<Int>()
        var m = n
        while (m % 4 == 0) { f += 4; m /= 4 }
        while (m % 2 == 0) { f += 2; m /= 2 }
        var p = 3
        while (m > 1) { if (m % p == 0) { f += p; m /= p } else p += 2 }
        fac = f.toIntArray()
        for (j in 0 until n) { val a = 2.0 * PI * j / n; wr[j] = cos(a); wi[j] = -sin(a) }
        // Bảng căn bậc p của đơn vị cho từng tầng: W_p^(r*q mod p), chỉ số r*p+q.
        rootR = Array(fac.size) { fi ->
            val p2 = fac[fi]; val pst = n / p2
            DoubleArray(p2 * p2) { x -> wr[(((x / p2) * (x % p2)) % p2) * pst] }
        }
        rootI = Array(fac.size) { fi ->
            val p2 = fac[fi]; val pst = n / p2
            DoubleArray(p2 * p2) { x -> wi[(((x / p2) * (x % p2)) % p2) * pst] }
        }
        val maxP = fac.maxOrNull() ?: 1
        ar = DoubleArray(maxP); ai = DoubleArray(maxP)
    }

    /** (yr + i·yi) = FFT(xr + i·xi). Hai cặp mảng phải khác nhau. */
    fun forward(xr: DoubleArray, xi: DoubleArray, yr: DoubleArray, yi: DoubleArray) =
        rec(xr, xi, 0, 1, yr, yi, 0, n, 0)

    /** (outRe + i·outIm) = n · IFFT(zr + i·zi)  (CHƯA chia n). Dùng mẹo hoán đổi phần thực/ảo. */
    fun inverseUnscaled(zr: DoubleArray, zi: DoubleArray, outRe: DoubleArray, outIm: DoubleArray) =
        rec(zi, zr, 0, 1, outIm, outRe, 0, n, 0)

    private fun rec(
        xr: DoubleArray, xi: DoubleArray, xo: Int, xs: Int,
        yr: DoubleArray, yi: DoubleArray, yo: Int, len: Int, fi: Int,
    ) {
        if (len == 1) { yr[yo] = xr[xo]; yi[yo] = xi[xo]; return }
        val p = fac[fi]
        val m = len / p
        val xs2 = xs * p
        for (r in 0 until p) rec(xr, xi, xo + r * xs, xs2, yr, yi, yo + r * m, m, fi + 1)
        val tstep = n / len
        val qr = rootR[fi]
        val qi = rootI[fi]
        for (k in 0 until m) {
            var pos = yo + k
            for (r in 0 until p) {
                val idx = r * k * tstep          // < n nên không cần chia dư
                val c = wr[idx]; val s = wi[idx]
                val a = yr[pos]; val b = yi[pos]
                ar[r] = a * c - b * s
                ai[r] = a * s + b * c
                pos += m
            }
            for (q in 0 until p) {
                var sr = 0.0; var si = 0.0
                for (r in 0 until p) {
                    val c = qr[r * p + q]; val s = qi[r * p + q]
                    sr += ar[r] * c - ai[r] * s
                    si += ar[r] * s + ai[r] * c
                }
                yr[yo + k + q * m] = sr
                yi[yo + k + q * m] = si
            }
        }
    }
}
