package com.domino.helper

import java.util.Random
import java.util.HashMap

class Move(val tile: HandTile, val endIdx: Int, val score: Double, val avgOpp: Double, val reason: String = "")
class Knowledge {
    val hard = BooleanArray(7)
    val soft = BooleanArray(7)
    fun clear() {
        for (i in 0..6) {
            hard[i] = false
            soft[i] = false
        }
    }
    fun describe(): String {
        val sb = StringBuilder()
        for (i in 0..6) if (hard[i] || soft[i]) sb.append(i).append(if (hard[i]) "! " else "? ")
        return sb.toString().trim()
    }
}
class Target(val ex: Float, val ey: Float, val ox: Float, val oy: Float, val t: Float)

object Engine {
    fun id(a: Int, b: Int): Int {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return hi * (hi + 1) / 2 + lo
    }

    private fun consistent(hand: List<HandTile>, e1: Int, e2: Int): Boolean {
        for (t in hand) {
            val has = t.a == e1 || t.b == e1 || t.a == e2 || t.b == e2
            if (has != t.playable) return false
        }
        return true
    }

    fun computeEnds(board: List<BoardTile>, hand: List<HandTile>, prev: IntArray?): IntArray? {
        if (board.isEmpty()) return null
        val cnt = IntArray(7)
        for (t in board) {
            cnt[t.a]++
            cnt[t.b]++
        }
        val odd = ArrayList<Int>()
        for (n in 0..6) if (cnt[n] % 2 == 1) odd.add(n)
        var par: IntArray? = null
        if (odd.size == 2) par = intArrayOf(odd[0], odd[1])
        else if (odd.isEmpty()) {
            if (board.size == 1) par = intArrayOf(board[0].a, board[0].a)
            else if (prev != null && cnt[prev[0]] > 0) par = intArrayOf(prev[0], prev[0])
        }
        var anyPlay = false
        for (t in hand) if (t.playable) anyPlay = true
        if (!anyPlay) return par
        if (par != null && consistent(hand, par[0], par[1])) return par
        var bestPair: IntArray? = null
        var bestScore = -1
        for (e1 in 0..6) {
            for (e2 in e1..6) {
                if (!consistent(hand, e1, e2)) continue
                var sc = 0
                if (odd.contains(e1)) sc++
                if (e2 != e1 && odd.contains(e2)) sc++
                if (sc > bestScore) {
                    bestScore = sc
                    bestPair = intArrayOf(e1, e2)
                }
            }
        }
        return bestPair ?: par
    }

    // mode: 0 normal, 1 safe, 2 aggressive
    fun best(hand: List<HandTile>, board: List<BoardTile>, ends: IntArray?, opp: Int, kn: Knowledge, mode: Int, myScore: Int, oppScore: Int): Move? {
        if (hand.isEmpty()) return null
        if (board.isEmpty()) {
            var bt: HandTile? = null
            var bs = -1
            for (t in hand) {
                val s = (if (t.a == t.b) 100 else 0) + t.a + t.b
                if (s > bs) {
                    bs = s
                    bt = t
                }
            }
            return Move(bt!!, -1, bs.toDouble(), 0.0, "first move: heaviest")
        }
        if (ends == null) {
            var bt: HandTile? = null
            var bs = -1
            for (t in hand) {
                if (!t.playable) continue
                if (t.a + t.b > bs) {
                    bs = t.a + t.b
                    bt = t
                }
            }
            return if (bt == null) null else Move(bt, -1, bs.toDouble(), 0.0, "ends unknown")
        }
        val known = BooleanArray(28)
        for (t in hand) known[id(t.a, t.b)] = true
        for (t in board) known[id(t.a, t.b)] = true
        val unk = ArrayList<Int>()
        for (i in 0 until 28) if (!known[i]) unk.add(i)
        val lo = IntArray(28)
        val hi = IntArray(28)
        var k = 0
        for (h in 0..6) for (l in 0..h) {
            lo[k] = l
            hi[k] = h
            k++
        }
        val tiles = ArrayList<HandTile>()
        val idxs = ArrayList<Int>()
        val newEnds = ArrayList<IntArray>()
        var anyPlay = false
        for (t in hand) if (t.playable) anyPlay = true
        for (t in hand) {
            if (anyPlay && !t.playable) continue
            for (i in 0..1) {
                if (i == 1 && ends[0] == ends[1]) continue
                if (t.a != ends[i] && t.b != ends[i]) continue
                val v = if (t.a == ends[i]) t.b else t.a
                val ne = if (i == 0) intArrayOf(v, ends[1]) else intArrayOf(ends[0], v)
                tiles.add(t)
                idxs.add(i)
                newEnds.add(ne)
            }
        }
        if (tiles.isEmpty()) return null
        val n = minOf(opp, unk.size)

        // endgame: stock empty -> opponent hand is known exactly
        if (unk.size == n && hand.size <= 7 && n <= 7) {
            val r = solveEnd(hand, unk, lo, hi, ends, tiles, idxs, myScore, oppScore)
            if (r != null) return r
        }

        // candidates for the opponent hand (respect what we learned from his passes)
        val cand = ArrayList<Int>()
        for (u in unk) {
            if (kn.hard[lo[u]] || kn.hard[hi[u]]) continue
            cand.add(u)
        }
        val pool0 = if (cand.size >= n) cand else unk
        val keys = DoubleArray(28)
        val sums = DoubleArray(tiles.size)
        val rnd = Random(7)
        val samples = 150
        val order = ArrayList<Int>()
        for (s in 0 until samples) {
            order.clear()
            order.addAll(pool0)
            for (u in order) {
                keys[u] = rnd.nextDouble() + (if (kn.soft[lo[u]] || kn.soft[hi[u]]) 0.35 else 0.0)
            }
            java.util.Collections.sort(order, java.util.Comparator<Int> { x, y -> keys[x].compareTo(keys[y]) })
            val m = minOf(n, order.size)
            for (mi in tiles.indices) {
                val ne = newEnds[mi]
                var c = 0
                for (i in 0 until m) {
                    val tl = lo[order[i]]
                    val th = hi[order[i]]
                    if (tl == ne[0] || tl == ne[1] || th == ne[0] || th == ne[1]) c++
                }
                sums[mi] += c.toDouble()
            }
        }
        var wBlock = 3.0
        var wPips = 0.4
        var wFlex = 0.7
        if (mode == 1) {
            wBlock = 2.5
            wPips = 0.8
            wFlex = 1.0
        } else if (mode == 2) {
            wBlock = 5.0
            wPips = 0.2
            wFlex = 0.5
        }
        if (oppScore >= 70) {
            wPips += 0.4
            wFlex += 0.2
        }
        if (myScore >= 70) {
            wFlex += 0.4
            wPips += 0.2
        }
        var bm = 0
        var bsc = -1e9
        var bavg = 0.0
        var bflex = 0
        for (mi in tiles.indices) {
            val avg = sums[mi] / samples
            val t = tiles[mi]
            val ne = newEnds[mi]
            // my follow-ups: tiles left in my hand that fit the new ends
            var flex = 0
            for (o in hand) {
                if (o === t) continue
                if (o.a == ne[0] || o.a == ne[1] || o.b == ne[0] || o.b == ne[1]) flex++
            }
            var sc = -wBlock * avg + wPips * (t.a + t.b) + wFlex * flex + (if (t.a == t.b) 1.0 else 0.0)
            if (hand.size == 1) sc += 1000.0
            if (sc > bsc) {
                bsc = sc
                bm = mi
                bavg = avg
                bflex = flex
            }
        }
        val why = "opp can reply ~" + String.format("%.1f", bavg) + " of " + n + ", my follow-ups " + bflex
        return Move(tiles[bm], idxs[bm], bsc, bavg, why)
    }

    private var sA = IntArray(0)
    private var sB = IntArray(0)
    private var tA = IntArray(0)
    private var tB = IntArray(0)
    private val memo = HashMap<Int, Int>()

    private fun solveEnd(hand: List<HandTile>, unk: List<Int>, lo: IntArray, hi: IntArray, ends: IntArray,
                         tiles: List<HandTile>, idxs: List<Int>, myScore: Int, oppScore: Int): Move? {
        sA = IntArray(hand.size) { hand[it].a }
        sB = IntArray(hand.size) { hand[it].b }
        tA = IntArray(unk.size) { lo[unk[it]] }
        tB = IntArray(unk.size) { hi[unk[it]] }
        memo.clear()
        val myAll = (1 shl hand.size) - 1
        val opAll = (1 shl unk.size) - 1
        var bestV = Int.MIN_VALUE
        var bm = -1
        var tie = 0
        for (mi in tiles.indices) {
            val t = tiles[mi]
            val hi2 = hand.indexOf(t)
            val e = ends[idxs[mi]]
            val v = if (t.a == e) t.b else t.a
            val ne0 = if (idxs[mi] == 0) v else ends[0]
            val ne1 = if (idxs[mi] == 0) ends[1] else v
            val value = solve(myAll and (1 shl hi2).inv(), opAll, ne0, ne1, false, false)
            var adj = value
            if (value > 0 && myScore + value >= 100) adj += 1000
            if (value < 0 && oppScore - value >= 100) adj -= 1000
            if (adj > bestV) {
                bestV = adj
                bm = mi
            }
            tie++
        }
        if (bm < 0) return null
        val shown = if (bestV > 500) bestV - 1000 else if (bestV < -500) bestV + 1000 else bestV
        val txt = "endgame solved: " + (if (bestV > 500) "WIN GAME +" + shown else if (bestV < -500) "lose game " + shown else if (shown > 0) "win +" + shown else if (shown < 0) "lose " + shown else "draw") + " pts"
        return Move(tiles[bm], idxs[bm], bestV.toDouble(), 0.0, txt)
    }

    private fun pipSum(mask: Int, a: IntArray, b: IntArray): Int {
        var s = 0
        for (i in a.indices) if (mask and (1 shl i) != 0) s += a[i] + b[i]
        return s
    }

    // value from MY point of view: points I win minus points he wins. oppTurn=false -> my move.
    private fun solve(my: Int, op: Int, e0: Int, e1: Int, oppTurn: Boolean, prevPass: Boolean): Int {
        if (my == 0) return pipSum(op, tA, tB)
        if (op == 0) return -pipSum(my, sA, sB)
        val x0 = minOf(e0, e1)
        val x1 = maxOf(e0, e1)
        val key = my or (op shl 8) or ((x0 * 7 + x1) shl 16) or ((if (oppTurn) 1 else 0) shl 23) or ((if (prevPass) 1 else 0) shl 24)
        val c = memo[key]
        if (c != null) return c
        var best = if (oppTurn) Int.MAX_VALUE else Int.MIN_VALUE
        var moved = false
        val a = if (oppTurn) tA else sA
        val b = if (oppTurn) tB else sB
        val mask = if (oppTurn) op else my
        for (i in a.indices) {
            if (mask and (1 shl i) == 0) continue
            for (side in 0..1) {
                val e = if (side == 0) x0 else x1
                if (side == 1 && x0 == x1) continue
                if (a[i] != e && b[i] != e) continue
                val v = if (a[i] == e) b[i] else a[i]
                val n0 = if (side == 0) v else x0
                val n1 = if (side == 0) x1 else v
                moved = true
                val r = if (oppTurn) solve(my, op and (1 shl i).inv(), n0, n1, false, false)
                else solve(my and (1 shl i).inv(), op, n0, n1, true, false)
                if (oppTurn) { if (r < best) best = r } else { if (r > best) best = r }
            }
        }
        if (!moved) {
            if (prevPass) {
                val sm = pipSum(my, sA, sB)
                val so = pipSum(op, tA, tB)
                best = if (sm < so) so else if (so < sm) -sm else 0
            } else {
                best = solve(my, op, x0, x1, !oppTurn, true)
            }
        }
        memo[key] = best
        return best
    }

    fun target(px: IntArray, st: Int, w: Int, h: Int, board: List<BoardTile>, v: Int): Target? {
        var fallback: Target? = null
        for (bt in board) {
            for (side in 0..1) {
                val value = if (side == 0) bt.a else bt.b
                if (value != v) continue
                val sg = if (side == 0) -1 else 1
                val ox = if (bt.vertTile) 0 else sg
                val oy = if (bt.vertTile) sg else 0
                val ex = bt.cx + ox * bt.t
                val ey = bt.cy + oy * bt.t
                val tg = Target(ex.toFloat(), ey.toFloat(), ox.toFloat(), oy.toFloat(), bt.t.toFloat())
                if (fallback == null) fallback = tg
                // half center; connected if another tile's half is adjacent (also around corners)
                val hx = bt.cx + ox * bt.t / 2.0
                val hy = bt.cy + oy * bt.t / 2.0
                var linked = false
                for (o in board) {
                    if (o === bt) continue
                    for (s2 in 0..1) {
                        val g = if (s2 == 0) -1 else 1
                        val qx = o.cx + (if (o.vertTile) 0 else g) * o.t / 2.0
                        val qy = o.cy + (if (o.vertTile) g else 0) * o.t / 2.0
                        val d = Math.hypot(qx - hx, qy - hy)
                        if (d < 1.3 * bt.t) linked = true
                    }
                }
                if (!linked && isFree(px, st, w, h, ex, ey, ox, oy, bt.t)) return tg
            }
        }
        return fallback
    }

    private fun isFree(px: IntArray, st: Int, w: Int, h: Int, ex: Int, ey: Int, ox: Int, oy: Int, t: Int): Boolean {
        val lats = doubleArrayOf(-0.2, 0.0, 0.2)
        val axs = doubleArrayOf(0.15, 0.3)
        for (lat in lats) {
            for (ax in axs) {
                val x = (ex + ox * ax * t + (-oy) * lat * t).toInt()
                val y = (ey + oy * ax * t + ox * lat * t).toInt()
                if (x < 0 || x >= w || y < 0 || y >= h) continue
                val c = px[y * st + x]
                if (Analyzer.lum(c) > 170 && Analyzer.sat(c) < 45) return false
            }
        }
        return true
    }
}
