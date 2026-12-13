package com.domino.helper

import java.util.HashMap
import java.util.Locale
import java.util.Random

// One move. endIdx: which table end it goes on (0 or 1), -1 = opening move.
// score: the ranking value. pts: average points won (+) or lost (-). reason: short text for the screen.
class Move(val tile: HandTile, val endIdx: Int, val score: Double, val pts: Double, val reason: String = "")

class Knowledge {
    // hard[v]: the opponent holds NO tile with the value v, so such tiles never go into its sampled hand
    // soft[v]: the opponent probably holds none of them (a small penalty only)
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
    // every move the last analysis looked at, best first (shown on the screen)
    var lastAll: List<Move> = emptyList()
    // a warning about the last analysis; "" when everything agreed
    var lastNote: String = ""
    // how many random guesses the last analysis used (-1 = solved exactly, 0 = no search)
    var lastSamples: Int = 0
    // match model: this many points apart = about a 73% chance (logistic scale)
    private const val MATCH_SCALE = 30.0

    fun id(a: Int, b: Int): Int {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return hi * (hi + 1) / 2 + lo
    }

    // chance to win the whole match (first to 100) from these scores. A rough model: only its shape matters.
    // A round that reaches 100 is worth 1.0, a round that hands the match to the opponent is worth 0.0.
    fun matchValue(my: Int, opp: Int): Double {
        if (my >= 100) return 1.0
        if (opp >= 100) return 0.0
        return 1.0 / (1.0 + Math.exp(-(my - opp) / MATCH_SCALE))
    }

    // what a finished round is worth to me: v = points I win (+) or lose (-)
    fun roundValue(v: Int, myScore: Int, oppScore: Int): Double =
        matchValue(myScore + Math.max(v, 0), oppScore + Math.max(-v, 0))

    private fun reasonTxt(n: Int, pt: Double, winPct: Double, matchPct: Double): String =
        String.format(Locale.US, "n%d  %+.1f pt  win %.0f%%  match %.0f%%", n, pt, winPct, matchPct)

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

    // level 0/1/2 = how long the analysis may think per move (100 / 200 / 280 ms)
    fun best(hand: List<HandTile>, board: List<BoardTile>, ends: IntArray?, opp: Int, kn: Knowledge, level: Int, myScore: Int, oppScore: Int): Move? {
        lastAll = emptyList()
        lastNote = ""
        lastSamples = 0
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
            return Move(bt!!, -1, bs.toDouble(), bs.toDouble(), "first move: heaviest")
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
            return if (bt == null) null else Move(bt, -1, bs.toDouble(), bs.toDouble(), "ends unknown")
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
        // one legal move: nothing to compare, so no search
        if (tiles.size == 1) return Move(tiles[0], idxs[0], 0.0, 0.0, "only legal move")
        val n = minOf(opp, unk.size)

        // endgame: the stock is empty, so the bot's hand is exactly the unseen tiles -> solve it exactly
        if (unk.size == n && hand.size <= 7 && n <= 7) {
            val r = solveEnd(hand, unk, lo, hi, ends, tiles, idxs, myScore, oppScore)
            if (r != null) {
                lastSamples = -1
                return r
            }
        }

        // Monte Carlo: guess the bot's hidden hand many times, play every candidate move to the end of the round
        // (both sides play random legal moves) and keep the move with the best match chance.
        var cand = 0
        for (u in unk) if (!(kn.hard[lo[u]] || kn.hard[hi[u]])) cand++
        // hard facts that cannot all hold with this many bot tiles (they clash with each other or with the screen)
        val forced = Math.max(0, n - cand)
        val budgetNs = if (level == 0) 100_000_000L else if (level == 1) 200_000_000L else 280_000_000L
        val startNs = System.nanoTime()
        val keys = DoubleArray(28)
        val rnd = Random(System.nanoTime())
        val total = DoubleArray(tiles.size)
        val pts = DoubleArray(tiles.size)
        val wins = IntArray(tiles.size)
        val order = ArrayList<Int>()
        val oppH = IntArray(28)
        val stockA = IntArray(28)
        val myH = IntArray(28)
        var done = 0
        while (done < 10000 && (done < 60 || System.nanoTime() - startNs < budgetNs)) {
            // one random guess of the bot's hand. A tile a hard fact rules out goes last (taken only when forced),
            // a tile a soft fact makes unlikely goes a little later. Every candidate sees the same guess (CRN).
            order.clear()
            order.addAll(unk)
            for (u in unk) {
                val ruledOut = kn.hard[lo[u]] || kn.hard[hi[u]]
                val unlikely = kn.soft[lo[u]] || kn.soft[hi[u]]
                keys[u] = rnd.nextDouble() + (if (unlikely) 0.35 else 0.0) + (if (ruledOut) 10.0 else 0.0)
            }
            java.util.Collections.sort(order, java.util.Comparator<Int> { x, y -> keys[x].compareTo(keys[y]) })
            val m = minOf(n, order.size)
            val inOpp = BooleanArray(28)
            for (i in 0 until m) {
                oppH[i] = order[i]
                inOpp[order[i]] = true
            }
            var sn = 0
            for (u in unk) if (!inOpp[u]) stockA[sn++] = u
            for (i in sn - 1 downTo 1) {
                val j = rnd.nextInt(i + 1)
                val tmp = stockA[i]
                stockA[i] = stockA[j]
                stockA[j] = tmp
            }
            for (mi in tiles.indices) {
                val t = tiles[mi]
                var hn = 0
                var skipped = false
                for (o in hand) {
                    if (o === t && !skipped) {
                        skipped = true
                        continue
                    }
                    myH[hn++] = id(o.a, o.b)
                }
                val ne = newEnds[mi]
                // 2-ply: the bot is assumed to make the reply that is worst for me, then random play.
                // If I have no tile left after this move, the round is over and there is no reply.
                var worst = Int.MAX_VALUE
                var anyReply = false
                if (hn > 0) {
                    for (r in 0 until m) {
                        val oc = oppH[r]
                        val ol = lo[oc]
                        val oh = hi[oc]
                        for (side in 0..1) {
                            if (side == 1 && ne[0] == ne[1]) continue
                            val e = if (side == 0) ne[0] else ne[1]
                            if (ol != e && oh != e) continue
                            anyReply = true
                            val nv = if (ol == e) oh else ol
                            val rn0 = if (side == 0) nv else ne[0]
                            val rn1 = if (side == 0) ne[1] else nv
                            val op2 = IntArray(28)
                            var c = 0
                            for (q in 0 until m) {
                                if (q == r) continue
                                op2[c] = oppH[q]
                                c++
                            }
                            val rv = rollout(myH.copyOf(), hn, op2, m - 1, stockA.copyOf(), sn, rn0, rn1, lo, hi, rnd, false)
                            if (rv < worst) worst = rv
                        }
                    }
                }
                val v = if (anyReply) worst else rollout(myH.copyOf(), hn, oppH.copyOf(), m, stockA.copyOf(), sn, ne[0], ne[1], lo, hi, rnd)
                total[mi] += roundValue(v, myScore, oppScore)
                pts[mi] += v.toDouble()
                if (v > 0) wins[mi]++
            }
            done++
        }
        lastSamples = done
        val all = ArrayList<Move>()
        for (mi in tiles.indices) {
            val util = total[mi] / done
            val pt = pts[mi] / done
            val winPct = 100.0 * wins[mi] / done
            all.add(Move(tiles[mi], idxs[mi], util, pt, reasonTxt(done, pt, winPct, 100.0 * util)))
        }
        all.sortByDescending { it.score }
        lastAll = all
        if (forced > 0) lastNote = "CHECK: earlier facts clash with the opponent's tile count, " + forced + " tile(s) guessed freely"
        return all[0]
    }

    // plays one random game to the end; result = points I win (+) or lose (-)
    private fun rollout(my: IntArray, myN0: Int, op: IntArray, opN0: Int, stock: IntArray, stN0: Int,
                        e0i: Int, e1i: Int, lo: IntArray, hi: IntArray, rnd: Random, startOpp: Boolean = true): Int {
        var myN = myN0
        var opN = opN0
        var stN = stN0
        var e0 = e0i
        var e1 = e1i
        var oppTurn = startOpp
        var passes = 0
        var guard = 0
        while (guard++ < 200) {
            if (myN == 0) {
                var s = 0
                for (i in 0 until opN) s += lo[op[i]] + hi[op[i]]
                return s
            }
            if (opN == 0) {
                var s = 0
                for (i in 0 until myN) s += lo[my[i]] + hi[my[i]]
                return -s
            }
            val h = if (oppTurn) op else my
            val hn = if (oppTurn) opN else myN
            var cnt = 0
            for (i in 0 until hn) {
                val l = lo[h[i]]
                val hh = hi[h[i]]
                if (l == e0 || hh == e0) cnt++
                if (e1 != e0 && (l == e1 || hh == e1)) cnt++
            }
            if (cnt == 0) {
                if (stN > 0) {
                    val tile = stock[--stN]
                    if (oppTurn) op[opN++] = tile else my[myN++] = tile
                    continue
                }
                passes++
                if (passes >= 2) {
                    var sm = 0
                    for (i in 0 until myN) sm += lo[my[i]] + hi[my[i]]
                    var so = 0
                    for (i in 0 until opN) so += lo[op[i]] + hi[op[i]]
                    return if (sm < so) so else if (so < sm) -sm else 0
                }
                oppTurn = !oppTurn
                continue
            }
            var pick = rnd.nextInt(cnt)
            var done = false
            var i = 0
            while (i < hn && !done) {
                val l = lo[h[i]]
                val hh = hi[h[i]]
                for (side in 0..1) {
                    val e = if (side == 0) e0 else e1
                    if (side == 1 && e1 == e0) continue
                    if (l != e && hh != e) continue
                    if (pick == 0) {
                        val nv = if (l == e) hh else l
                        if (side == 0) e0 = nv else e1 = nv
                        h[i] = h[hn - 1]
                        if (oppTurn) opN-- else myN--
                        done = true
                        break
                    }
                    pick--
                }
                i++
            }
            passes = 0
            oppTurn = !oppTurn
        }
        return 0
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
        }
        if (bm < 0) return null
        val shown = if (bestV > 500) bestV - 1000 else if (bestV < -500) bestV + 1000 else bestV
        val txt = "endgame solved: " + (if (bestV > 500) "WIN GAME +" + shown else if (bestV < -500) "lose game " + shown else if (shown > 0) "win +" + shown else if (shown < 0) "lose " + shown else "draw") + " pts"
        return Move(tiles[bm], idxs[bm], bestV.toDouble(), shown.toDouble(), txt)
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
