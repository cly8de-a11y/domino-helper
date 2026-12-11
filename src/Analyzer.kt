package com.domino.helper

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class HandTile(val x0: Int, val x1: Int, val y0: Int, val y1: Int, val a: Int, val b: Int, val playable: Boolean)
class BoardTile(val cx: Int, val cy: Int, val t: Int, val vertTile: Boolean, val a: Int, val b: Int)
class FrameInfo(val hand: List<HandTile>, val board: List<BoardTile>, val opp: Int, val popup: Boolean, val myTurn: Boolean)

object Analyzer {
    private val DX = intArrayOf(1, -1, 0, 0)
    private val DY = intArrayOf(0, 0, 1, -1)

    fun lum(c: Int): Int = (((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255)) / 3

    fun sat(c: Int): Int {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        return max(r, max(g, b)) - min(r, min(g, b))
    }

    private fun isBody(c: Int): Boolean {
        val l = lum(c)
        val s = sat(c)
        return (l > 150 && s < 40) || (l in 46..119 && s < 14)
    }

    private fun isDark(c: Int): Boolean = lum(c) < 70 && sat(c) < 22

    fun analyze(px: IntArray, st: Int, w: Int, h: Int): FrameInfo {
        val hand = detectHand(px, st, w, h)
        val opp = countOpp(px, st, w, h)
        val turn = detectTurn(px, st, w, h)
        val y0 = (h * 0.27).toInt()
        val y1 = (h * 0.72).toInt()
        var dark = 0
        var total = 0
        var y = y0
        while (y < y1) {
            var x = 0
            while (x < w) {
                if (lum(px[y * st + x]) < 35) dark++
                total++
                x += 4
            }
            y += 4
        }
        if (dark > total * 0.04) return FrameInfo(hand, emptyList(), opp, true, turn)
        return FrameInfo(hand, detectBoard(px, st, w, h), opp, false, turn)
    }

    private fun isNotPip(c: Int, thr: Int): Boolean = lum(c) >= thr || sat(c) > 60

    private fun countPips(px: IntArray, st: Int, x0: Int, y0: Int, x1: Int, y1: Int, thr: Int, minA: Int, maxA: Int): Int {
        val w = x1 - x0
        val h = y1 - y0
        if (w <= 2 || h <= 2) return 0
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var count = 0
        for (yy in 0 until h) {
            for (xx in 0 until w) {
                val i0 = yy * w + xx
                if (seen[i0]) continue
                seen[i0] = true
                if (isNotPip(px[(y0 + yy) * st + x0 + xx], thr)) continue
                var sp = 0
                stack[sp++] = i0
                var area = 0
                while (sp > 0) {
                    val cur = stack[--sp]
                    area++
                    val cx = cur % w
                    val cy = cur / w
                    for (k in 0..3) {
                        val nx = cx + DX[k]
                        val ny = cy + DY[k]
                        if (nx < 0 || nx >= w || ny < 0 || ny >= h) continue
                        val ni = ny * w + nx
                        if (seen[ni]) continue
                        seen[ni] = true
                        if (isNotPip(px[(y0 + ny) * st + x0 + nx], thr)) continue
                        stack[sp++] = ni
                    }
                }
                if (area in minA..maxA) count++
            }
        }
        return min(count, 6)
    }

    private fun detectHand(px: IntArray, st: Int, w: Int, h: Int): List<HandTile> {
        val y0 = (h * 0.72).toInt()
        val y1 = (h * 0.88).toInt()
        val cols = IntArray(w)
        for (y in y0 until y1) {
            val row = y * st
            for (x in 0 until w) if (isBody(px[row + x])) cols[x]++
        }
        val need = ((y1 - y0) * 0.12).toInt()
        val runs = ArrayList<IntArray>()
        var s = -1
        for (x in 0..w) {
            val on = x < w && cols[x] > need
            if (on && s < 0) s = x
            if (!on && s >= 0) {
                runs.add(intArrayOf(s, x))
                s = -1
            }
        }
        val merged = ArrayList<IntArray>()
        for (r in runs) {
            if (merged.isNotEmpty() && r[0] - merged[merged.size - 1][1] < 2) {
                merged[merged.size - 1][1] = r[1]
            } else {
                merged.add(r)
            }
        }
        val out = ArrayList<HandTile>()
        for (r in merged) {
            val rx0 = r[0]
            val rx1 = r[1]
            val rw = rx1 - rx0
            if (rw < w * 0.07) continue
            var ty0 = -1
            var ty1 = -1
            for (y in y0 until y1) {
                var c = 0
                for (x in rx0 until rx1) if (isBody(px[y * st + x])) c++
                if (c > rw * 0.6) {
                    if (ty0 < 0) ty0 = y
                    ty1 = y
                }
            }
            if (ty0 < 0) continue
            val th = ty1 - ty0
            val etw = th / 2.05
            if (etw < w * 0.06) continue
            val cnt = max(1, Math.round(rw / etw).toInt())
            for (k in 0 until cnt) {
                val x0 = rx0 + rw * k / cnt
                val x1 = rx0 + rw * (k + 1) / cnt
                val tw = x1 - x0
                var sum = 0L
                var n = 0
                var yy = ty0
                while (yy <= ty1) {
                    var xx = x0
                    while (xx < x1) {
                        val c = px[yy * st + xx]
                        if (isBody(c)) {
                            sum += lum(c)
                            n++
                        }
                        xx += 2
                    }
                    yy += 2
                }
                if (n == 0) continue
                val base = (sum / n).toInt()
                val thr = base * 45 / 100
                val mid = (ty0 + ty1) / 2
                val ins = max(4, tw / 18)
                val mg = max(6, tw / 20)
                val minA = max(4, tw * tw / 130)
                val maxA = tw * tw / 18
                val ca = countPips(px, st, x0 + ins, ty0 + ins, x1 - ins, mid - mg, thr, minA, maxA)
                val cb = countPips(px, st, x0 + ins, mid + mg, x1 - ins, ty1 - ins, thr, minA, maxA)
                out.add(HandTile(x0, x1, ty0, ty1, ca, cb, base > 150))
            }
        }
        return out
    }

    private fun detectTurn(px: IntArray, st: Int, w: Int, h: Int): Boolean {
        val x0 = (w * 0.05).toInt()
        val x1 = (w * 0.29).toInt()
        val y0 = (h * 0.855).toInt()
        val y1 = (h * 0.965).toInt()
        var n = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val c = px[y * st + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                if (r > 190 && g in 131..214 && b < 90 && r - b > 120) n++
                x += 2
            }
            y += 2
        }
        return n > 150
    }

    private fun countOpp(px: IntArray, st: Int, w: Int, h: Int): Int {
        val y = (h * 0.2434).toInt()
        val counts = IntArray(15)
        for (dy in intArrayOf(-6, 0, 6)) {
            var n = 0
            var s = -1
            for (x in (w * 0.30).toInt()..(w * 0.80).toInt()) {
                val c = px[(y + dy) * st + x]
                val on = lum(c) > 190 && sat(c) < 45
                if (on && s < 0) s = x
                if (!on && s >= 0) {
                    if (x - s > w * 0.012) n++
                    s = -1
                }
            }
            if (n < counts.size) counts[n]++
        }
        var best = 0
        for (i in counts.indices) if (counts[i] > counts[best]) best = i
        return best
    }

    private fun ivoryAt(px: IntArray, st: Int, w: Int, h: Int, x: Int, y: Int, minL: Int): Boolean {
        if (x < 0 || x >= w || y < 0 || y >= h) return false
        val c = px[y * st + x]
        return lum(c) > minL && sat(c) < 50
    }

    private fun bodyOk(px: IntArray, st: Int, w: Int, h: Int, cx: Double, cy: Double, len: Double, hz: Boolean): Boolean {
        val t = len / 0.77
        val far = IntArray(2)
        val near = IntArray(2)
        val sgs = intArrayOf(-1, 1)
        for (si in 0..1) {
            val sg = sgs[si]
            for (f in doubleArrayOf(-0.4, -0.2, 0.0, 0.2, 0.4)) {
                val x = if (hz) cx + f * len else cx + sg * 0.42 * t
                val y = if (hz) cy + sg * 0.42 * t else cy + f * len
                if (ivoryAt(px, st, w, h, x.toInt(), y.toInt(), 165)) far[si]++
            }
            for (f in doubleArrayOf(-0.3, 0.0, 0.3)) {
                val x = if (hz) cx + f * len else cx + sg * 5
                val y = if (hz) cy + sg * 5 else cy + f * len
                if (ivoryAt(px, st, w, h, x.toInt(), y.toInt(), 195)) near[si]++
            }
        }
        return far[0] >= 3 && far[1] >= 3 && near[0] >= 2 && near[1] >= 2
    }

    private fun detectBoard(px: IntArray, st: Int, w: Int, h: Int): List<BoardTile> {
        val by0 = (h * 0.27).toInt()
        val by1 = (h * 0.72).toInt()
        val bh = by1 - by0
        val lab = IntArray(w * bh)
        val stack = IntArray(w * bh)
        val segs = ArrayList<IntArray>()
        val blobs = ArrayList<DoubleArray>()
        val thick = max(4, w / 200)
        val minBlob = max(8, (30.0 * w * w / (1171.0 * 1171.0)).toInt())
        var next = 0
        for (yy in 0 until bh) {
            for (xx in 0 until w - 100) {
                val i0 = yy * w + xx
                if (lab[i0] != 0) continue
                if (!isDark(px[(by0 + yy) * st + xx])) continue
                next++
                var sp = 0
                stack[sp++] = i0
                lab[i0] = next
                var mnx = xx
                var mxx = xx
                var mny = yy
                var mxy = yy
                var sx = 0L
                var sy = 0L
                var area = 0
                while (sp > 0) {
                    val cur = stack[--sp]
                    val cx = cur % w
                    val cy = cur / w
                    area++
                    sx += cx
                    sy += cy
                    if (cx < mnx) mnx = cx
                    if (cx > mxx) mxx = cx
                    if (cy < mny) mny = cy
                    if (cy > mxy) mxy = cy
                    for (k in 0..3) {
                        val nx = cx + DX[k]
                        val ny = cy + DY[k]
                        if (nx < 0 || nx >= w - 100 || ny < 0 || ny >= bh) continue
                        val ni = ny * w + nx
                        if (lab[ni] != 0) continue
                        if (!isDark(px[(by0 + ny) * st + nx])) continue
                        lab[ni] = next
                        stack[sp++] = ni
                    }
                }
                val cw = mxx - mnx + 1
                val ch = mxy - mny + 1
                val lo = min(cw, ch)
                val hi = max(cw, ch)
                if (lo <= thick && hi >= max(4, (w * 0.004).toInt()) && area >= 0.5 * cw * ch) {
                    segs.add(intArrayOf(mnx, by0 + mny, mxx, by0 + mxy, if (cw > ch) 1 else 0))
                } else if (area >= minBlob && cw.toDouble() / ch in 0.6..1.6) {
                    blobs.add(doubleArrayOf(sx.toDouble() / area, by0 + sy.toDouble() / area, area.toDouble()))
                }
            }
        }
        val gapMax = max(4, (w * 0.006).toInt())
        var changed = true
        while (changed) {
            changed = false
            var i = 0
            loop@ while (i < segs.size) {
                var j = i + 1
                while (j < segs.size) {
                    val p = segs[i]
                    val q = segs[j]
                    if (p[4] == q[4]) {
                        val hz = p[4] == 1
                        val perp = if (hz) abs((p[1] + p[3]) - (q[1] + q[3])) / 2 else abs((p[0] + p[2]) - (q[0] + q[2])) / 2
                        if (perp <= 2) {
                            val gap = if (hz) max(p[0], q[0]) - min(p[2], q[2]) else max(p[1], q[1]) - min(p[3], q[3])
                            if (gap <= gapMax) {
                                segs[i] = intArrayOf(min(p[0], q[0]), min(p[1], q[1]), max(p[2], q[2]), max(p[3], q[3]), p[4])
                                segs.removeAt(j)
                                changed = true
                                break@loop
                            }
                        }
                    }
                    j++
                }
                i++
            }
        }
        val pairs = ArrayList<DoubleArray>()
        for (i in segs.indices) {
            for (j in i + 1 until segs.size) {
                val p = segs[i]
                val q = segs[j]
                if (p[4] != q[4]) continue
                val hz = p[4] == 1
                val perp = if (hz) abs((p[1] + p[3]) - (q[1] + q[3])) / 2 else abs((p[0] + p[2]) - (q[0] + q[2])) / 2
                if (perp > 4) continue
                val gap = if (hz) max(p[0], q[0]) - min(p[2], q[2]) else max(p[1], q[1]) - min(p[3], q[3])
                val lp = if (hz) p[2] - p[0] + 1 else p[3] - p[1] + 1
                val lq = if (hz) q[2] - q[0] + 1 else q[3] - q[1] + 1
                if (gap < -2 || gap > 0.8 * max(lp, lq)) continue
                if (lp > 1.7 * lq || lq > 1.7 * lp) continue
                pairs.add(doubleArrayOf(gap.toDouble(), i.toDouble(), j.toDouble()))
            }
        }
        pairs.sortBy { it[0] }
        val used = HashSet<Int>()
        val divs = ArrayList<DoubleArray>()
        for (pr in pairs) {
            val i = pr[1].toInt()
            val j = pr[2].toInt()
            if (used.contains(i) || used.contains(j)) continue
            used.add(i)
            used.add(j)
            val p = segs[i]
            val q = segs[j]
            val x0 = min(p[0], q[0])
            val y0 = min(p[1], q[1])
            val x1 = max(p[2], q[2])
            val y1 = max(p[3], q[3])
            val hz = p[4] == 1
            divs.add(doubleArrayOf(((x0 + x1) / 2).toDouble(), ((y0 + y1) / 2).toDouble(), (if (hz) x1 - x0 + 1 else y1 - y0 + 1).toDouble(), if (hz) 1.0 else 0.0))
        }
        for (i in segs.indices) {
            if (used.contains(i)) continue
            val p = segs[i]
            val hz = p[4] == 1
            val len = if (hz) p[2] - p[0] + 1 else p[3] - p[1] + 1
            if (len >= w * 0.04) divs.add(doubleArrayOf(((p[0] + p[2]) / 2).toDouble(), ((p[1] + p[3]) / 2).toDouble(), len.toDouble(), if (hz) 1.0 else 0.0))
        }
        // keep only dividers that really sit inside an ivory tile (drops shadows / joints between tiles)
        val valid = ArrayList<DoubleArray>()
        for (d in divs) if (bodyOk(px, st, w, h, d[0], d[1], d[2], d[3] > 0.5)) valid.add(d)
        // learn the real divider length of this screen and drop outliers
        var cal = 0.0
        if (valid.size >= 2) {
            val lens = DoubleArray(valid.size) { valid[it][2] }
            lens.sort()
            cal = lens[lens.size / 2]
        }
        val out = ArrayList<BoardTile>()
        for (d in valid) {
            if (cal > 0 && (d[2] < 0.8 * cal || d[2] > 1.2 * cal)) continue
            val t = (if (cal > 0) cal else d[2]) / 0.77
            val hz = d[3] > 0.5
            var ca = 0
            var cb = 0
            for (b in blobs) {
                val r = b[2] / (t * t)
                if (r < 0.012 || r > 0.06) continue
                val dx = b[0] - d[0]
                val dy = b[1] - d[1]
                if (hz) {
                    if (abs(dx) > 0.5 * t || abs(dy) > t) continue
                    if (dy < -0.04 * t) ca++ else if (dy > 0.04 * t) cb++
                } else {
                    if (abs(dy) > 0.5 * t || abs(dx) > t) continue
                    if (dx < -0.04 * t) ca++ else if (dx > 0.04 * t) cb++
                }
            }
            out.add(BoardTile(d[0].toInt(), d[1].toInt(), t.toInt(), hz, min(ca, 6), min(cb, 6)))
        }
        return out
    }
}
