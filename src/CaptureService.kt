package com.domino.helper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.HashMap
import java.util.Locale

class OverlayView(c: Context) : View(c) {
    var l1 = "starting"
    var l2 = ""
    var l3 = ""
    var l4 = ""
    var handRect: RectF? = null
    var handArrow: FloatArray? = null
    var boardArrow: FloatArray? = null
    var dots: FloatArray? = null
    var unseen: IntArray? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        cv.save()
        cv.translate(-loc[0].toFloat(), -loc[1].toFloat())
        p.style = Paint.Style.FILL
        p.color = Color.argb(190, 0, 0, 0)
        val l4Lines = l4.split("\n")
        cv.drawRect(0f, 100f, width.toFloat(), 322f + 30f * (l4Lines.size - 1), p)
        p.color = Color.WHITE
        p.textSize = 34f
        cv.drawText(l1, 16f, 148f, p)
        p.color = Color.YELLOW
        cv.drawText(l2, 16f, 196f, p)
        p.color = Color.LTGRAY
        p.textSize = 26f
        cv.drawText(l3, 16f, 244f, p)
        p.color = Color.CYAN
        var ly = 296f
        for (ln in l4Lines) {
            cv.drawText(ln, 16f, ly, p)
            ly += 30f
        }
        val r = handRect
        if (r != null) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 8f
            p.color = Color.rgb(255, 214, 0)
            cv.drawRoundRect(r, 14f, 14f, p)
        }
        val ha = handArrow
        if (ha != null) arrow(cv, ha[0], ha[1], 0f, 1f, ha[2])
        val ba = boardArrow
        if (ba != null) arrow(cv, ba[0], ba[1], ba[2], ba[3], ba[4])
        val dt = dots
        if (dt != null) {
            p.style = Paint.Style.FILL
            p.color = Color.GREEN
            var i = 0
            while (i + 1 < dt.size) {
                cv.drawCircle(dt[i], dt[i + 1], 6f, p)
                i += 2
            }
        }
        val us = unseen
        if (us != null) {
            val sh = resources.displayMetrics.heightPixels.toFloat()
            val sw = resources.displayMetrics.widthPixels.toFloat()
            val tw = 80f
            val th = 36f
            val rowH = th + 8f
            val x = sw - tw - 12f
            val y0 = sh / 2f - us.size * rowH / 2f
            var k = 0
            for (id in us) {
                var hi = 0
                while ((hi + 1) * (hi + 2) / 2 <= id) hi++
                val lo = id - hi * (hi + 1) / 2
                val y = y0 + k * rowH
                p.style = Paint.Style.FILL
                p.color = Color.rgb(245, 240, 220)
                cv.drawRoundRect(RectF(x, y, x + tw, y + th), 6f, 6f, p)
                p.color = Color.rgb(60, 60, 60)
                cv.drawRect(x + tw / 2 - 1f, y + 4f, x + tw / 2 + 1f, y + th - 4f, p)
                p.color = Color.BLACK
                pips(cv, x, y, tw / 2, th, hi)
                pips(cv, x + tw / 2, y, tw / 2, th, lo)
                k++
            }
        }
        cv.restore()
    }

    private fun pips(cv: Canvas, x: Float, y: Float, w: Float, h: Float, n: Int) {
        val l = floatArrayOf(0.25f, 0.5f, 0.75f)
        val spots = arrayOf(
            intArrayOf(), intArrayOf(4), intArrayOf(0, 8), intArrayOf(0, 4, 8),
            intArrayOf(0, 2, 6, 8), intArrayOf(0, 2, 4, 6, 8), intArrayOf(0, 2, 3, 5, 6, 8)
        )
        for (s in spots[n]) {
            val cx = x + w * l[s % 3]
            val cy = y + h * l[s / 3]
            cv.drawCircle(cx, cy, 3.6f, p)
        }
    }

    private fun arrow(cv: Canvas, tx: Float, ty: Float, dx: Float, dy: Float, len: Float) {
        val hl = len * 0.38f
        p.color = Color.rgb(255, 40, 40)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 16f
        cv.drawLine(tx - dx * len, ty - dy * len, tx - dx * hl, ty - dy * hl, p)
        p.style = Paint.Style.FILL
        val bx = tx - dx * hl
        val by = ty - dy * hl
        val px = -dy
        val py = dx
        val path = Path()
        path.moveTo(tx, ty)
        path.lineTo(bx + px * len * 0.28f, by + py * len * 0.28f)
        path.lineTo(bx - px * len * 0.28f, by - py * len * 0.28f)
        path.close()
        cv.drawPath(path, p)
    }
}

class CaptureService : Service() {
    private var proj: MediaProjection? = null
    private var reader: ImageReader? = null
    private var view: OverlayView? = null
    private var wm: WindowManager? = null
    private val ui = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    private var bg: Handler? = null
    private var w = 0
    private var hh = 0
    private var buf: IntArray? = null
    private var bufSt = 0
    private var lastSig = ""
    private var stable = 0
    private var lastF: FrameInfo? = null
    private var prevEnds: IntArray? = null
    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var mode = 1
    private val kn = Knowledge()
    private var btnBox: LinearLayout? = null
    private var editView: View? = null
    private var btnMe: TextView? = null
    private var btnOp: TextView? = null
    @Volatile private var editMode = false
    @Volatile private var fixVer = 0
    private val fix = HashMap<String, IntArray>()
    @Volatile private var myScore = 0
    @Volatile private var oppScore = 0
    @Volatile private var unseenIds: IntArray? = null

    // worker-thread state: only touched by work() and the helpers it calls
    private var roundNo = 0
    private var emptySeen = false
    private var lastBoardSize = 0
    private var lastOppGood = -1
    private var dupFound = false
    private var myHandSize = -1
    private var myBoardSize = 0
    private var myBoardIds = BooleanArray(28)
    private var lastSugg = ""
    private var cacheKey = ""
    private var cacheMv: Move? = null
    private var cacheAll: List<Move> = emptyList()
    private var cacheNote = ""
    // the last warning written to the log, so each one is written once (when it starts or changes)
    private var lastWarnLog = ""
    private var lastBlockLog = ""
    // snapshot taken when the opponent's turn starts, used to learn from what it does
    private var haveSnap = false
    private var sBoard = 0
    private var sOpp = 0
    private var sStock = 0
    private var sUnCount = 0
    private var sE0 = 0
    private var sE1 = 0
    private var sSeen = BooleanArray(28)
    private var sUnseen = BooleanArray(28)
    private var botSum = 0.0
    private var botN = 0
    private val logBuf = StringBuilder()

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        if (i == null) return START_NOT_STICKY
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cap", "Capture", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "cap")
            .setContentTitle("Domino Helper")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("data") ?: return START_NOT_STICKY
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data)
        proj = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, ui)
        val dm = DisplayMetrics()
        val wmg = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = wmg
        @Suppress("DEPRECATION")
        wmg.defaultDisplay.getRealMetrics(dm)
        w = dm.widthPixels
        hh = dm.heightPixels
        val r = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2)
        reader = r
        mp.createVirtualDisplay("cap", w, hh, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
        val v = OverlayView(this)
        view = v
        val lp = WindowManager.LayoutParams(
            -1, -1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        wmg.addView(v, lp)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.HORIZONTAL
        val bPause = TextView(this)
        val bMode = TextView(this)
        val bEdit = TextView(this)
        val bMe = TextView(this)
        val bOp = TextView(this)
        val bLog = TextView(this)
        for (tv in arrayOf(bPause, bMode, bEdit, bMe, bOp, bLog)) {
            tv.setTextColor(Color.YELLOW)
            tv.textSize = 15f
            tv.setBackgroundColor(Color.rgb(20, 20, 20))
            tv.setPadding(16, 16, 16, 16)
            tv.gravity = Gravity.CENTER
        }
        bPause.text = "ON"
        bMode.text = "AI2"
        bEdit.text = "FIX"
        bMe.text = "ME 0"
        bOp.text = "OP 0"
        bLog.text = "LOG"
        bPause.setOnClickListener {
            paused = !paused
            bPause.text = if (paused) "OFF" else "ON"
            view?.visibility = if (paused) View.INVISIBLE else View.VISIBLE
            lastSig = ""
            stable = 0
        }
        bMode.setOnClickListener {
            mode = (mode + 1) % 3
            bMode.text = "AI" + (mode + 1)
            lastSig = ""
            stable = 0
        }
        bEdit.setOnClickListener {
            setEdit(!editMode)
            bEdit.text = if (editMode) "FIX*" else "FIX"
        }
        bMe.setOnClickListener {
            myScore = (myScore + 1) % 100
            bMe.text = "ME " + myScore
            lastSig = ""
            stable = 0
        }
        bMe.setOnLongClickListener {
            myScore = (myScore + 10) % 100
            bMe.text = "ME " + myScore
            lastSig = ""
            stable = 0
            true
        }
        bOp.setOnClickListener {
            oppScore = (oppScore + 1) % 100
            bOp.text = "OP " + oppScore
            lastSig = ""
            stable = 0
        }
        bOp.setOnLongClickListener {
            oppScore = (oppScore + 10) % 100
            bOp.text = "OP " + oppScore
            lastSig = ""
            stable = 0
            true
        }
        bLog.setOnClickListener { shareLog() }
        box.addView(bPause)
        box.addView(bMode)
        box.addView(bEdit)
        box.addView(bMe)
        box.addView(bOp)
        box.addView(bLog)
        btnMe = bMe
        btnOp = bOp
        val lp2 = WindowManager.LayoutParams(
            -2, -2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        lp2.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp2.y = 30
        wmg.addView(box, lp2)
        btnBox = box
        val t = HandlerThread("analyzer")
        t.start()
        worker = t
        val b = Handler(t.looper)
        bg = b
        running = true
        b.post { addLog("=== service start " + w + "x" + hh + " ===") }
        b.post(tick)
        return START_NOT_STICKY
    }

    private fun setEdit(on: Boolean) {
        val wmg = wm ?: return
        if (on && editView == null) {
            val ev = View(this)
            ev.setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_UP) tapHand(e.rawX, e.rawY)
                true
            }
            val lp = WindowManager.LayoutParams(
                w, (hh * 0.16).toInt(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP or Gravity.START
            lp.y = (hh * 0.72).toInt()
            wmg.addView(ev, lp)
            editView = ev
            editMode = true
        } else if (!on) {
            editView?.let {
                try {
                    wmg.removeView(it)
                } catch (e: Exception) {
                }
            }
            editView = null
            editMode = false
        }
        lastSig = ""
        stable = 0
    }

    private fun tapHand(rx: Float, ry: Float) {
        val raw = lastF?.hand ?: return
        for (t in raw) {
            if (rx < t.x0 || rx > t.x1) continue
            val key = t.a.toString() + "-" + t.b
            val cur = fix[key] ?: intArrayOf(t.a, t.b)
            val nv = intArrayOf(cur[0], cur[1])
            if (ry < (t.y0 + t.y1) / 2f) nv[0] = (nv[0] + 1) % 7 else nv[1] = (nv[1] + 1) % 7
            fix[key] = nv
            fixVer++
            lastSig = ""
            stable = 0
            return
        }
    }

    private fun applyFix(f: FrameInfo): FrameInfo {
        if (fix.isEmpty()) return f
        val hand = ArrayList<HandTile>()
        for (t in f.hand) {
            val v = fix[t.a.toString() + "-" + t.b]
            if (v == null) hand.add(t) else hand.add(HandTile(t.x0, t.x1, t.y0, t.y1, v[0], v[1], t.playable))
        }
        return FrameInfo(hand, f.board, f.opp, f.popup, f.myTurn)
    }

    private fun show(l1: String, l2: String, l3: String, hr: RectF?, ha: FloatArray?, ba: FloatArray?, dots: FloatArray? = null, l4: String = "") {
        ui.post {
            val v = view
            if (v != null) {
                v.l1 = l1
                v.l2 = l2
                v.l3 = l3
                v.l4 = l4
                v.handRect = hr
                v.handArrow = ha
                v.boardArrow = ba
                v.dots = dots
                v.unseen = unseenIds
                v.invalidate()
            }
        }
    }

    private fun fmtHand(f: FrameInfo): String {
        val sb = StringBuilder("H:")
        for (t in f.hand) {
            sb.append(t.a).append("-").append(t.b)
            if (!t.playable) sb.append("x")
            sb.append(" ")
        }
        return sb.toString()
    }

    // ---- log: kept in memory and in a file in the app's folder; the LOG button shares it ----

    private fun addLog(s: String) {
        synchronized(logBuf) {
            logBuf.append(s).append('\n')
            if (logBuf.length > 150000) logBuf.delete(0, logBuf.length - 100000)
        }
        try {
            val dir = getExternalFilesDir(null)
            if (dir != null) File(dir, "domino_log.txt").appendText(s + "\n")
        } catch (e: Exception) {
        }
    }

    private fun shareLog() {
        val text: String = synchronized(logBuf) {
            if (logBuf.length > 60000) logBuf.substring(logBuf.length - 60000) else logBuf.toString()
        }
        val send = Intent(Intent.ACTION_SEND)
        send.setType("text/plain")
        send.putExtra(Intent.EXTRA_TEXT, if (text.isEmpty()) "(log is empty: play a few rounds first)" else text)
        val chooser = Intent.createChooser(send, "Domino log")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(chooser)
        } catch (e: Exception) {
        }
    }

    // ---- helpers for the analysis ----

    private fun f2(x: Double): String = String.format(Locale.US, "%.2f", x)

    // tile id (0..27) back to its two values, smaller first
    private fun tileOfId(id: Int): IntArray {
        var hi = 0
        while ((hi + 1) * (hi + 2) / 2 <= id) hi++
        return intArrayOf(id - hi * (hi + 1) / 2, hi)
    }

    // a tile is in one place only, so a second reading of the same tile is a misread: it is dropped
    private fun dedupe(f: FrameInfo): FrameInfo {
        val seen = BooleanArray(28)
        var dup = false
        val hand = ArrayList<HandTile>()
        for (t in f.hand) {
            val id = Engine.id(t.a, t.b)
            if (seen[id]) {
                dup = true
                continue
            }
            seen[id] = true
            hand.add(t)
        }
        val board = ArrayList<BoardTile>()
        for (t in f.board) {
            val id = Engine.id(t.a, t.b)
            if (seen[id]) {
                dup = true
                continue
            }
            seen[id] = true
            board.add(t)
        }
        dupFound = dup
        return if (dup) FrameInfo(hand, board, f.opp, f.popup, f.myTurn) else f
    }

    // readings that cannot be right: returns the warning, or "" when the frame is fine for a move
    private fun blockReason(fr: FrameInfo, ends: IntArray?, unCount: Int, oppUse: Int): String {
        if (ends == null && fr.board.isNotEmpty()) return "CHECK: table ends not found"
        if (fr.hand.size > 7) return "CHECK: more than 7 tiles in hand"
        if (dupFound) return "CHECK: the same tile was read twice"
        if (oppUse < 0) return "CHECK: opp tile count not read"
        if (unCount < oppUse) return "CHECK: more opp tiles than unseen tiles"
        return ""
    }

    private fun resetRound() {
        roundNo++
        kn.clear()
        fix.clear()
        haveSnap = false
        myHandSize = -1
        lastOppGood = -1
        addLog("ROUND " + roundNo + "   score " + myScore + "-" + oppScore)
    }

    // when the opponent's turn starts: remember the table, its tile count and the ends
    private fun takeSnapshot(fr: FrameInfo, ends: IntArray, un: List<Int>, unCount: Int, oppUse: Int) {
        haveSnap = true
        sBoard = fr.board.size
        sOpp = oppUse
        sStock = unCount - oppUse
        sUnCount = unCount
        sE0 = ends[0]
        sE1 = ends[1]
        sSeen = BooleanArray(28)
        for (t in fr.board) sSeen[Engine.id(t.a, t.b)] = true
        sUnseen = BooleanArray(28)
        for (q in un) sUnseen[q] = true
        // my own tile: a table tile that was not there on my last turn
        var mine = "none"
        for (t in fr.board) {
            if (!myBoardIds[Engine.id(t.a, t.b)]) {
                mine = t.a.toString() + "-" + t.b
                break
            }
        }
        addLog("ME " + mine + " (I suggested " + lastSugg + ")  opp " + oppUse + " stock " + sStock + "  " + myScore + "-" + oppScore)
    }

    // where a tile ranks by pips among the unseen tiles that fit the ends at the opponent's turn:
    // 0 = lightest, 1 = heaviest, about 0.5 = no preference. Returns [rank, candidate count], rank -1 = none.
    private fun botRank(pips: Int): DoubleArray {
        var less = 0
        var same = 0
        var cands = 0
        for (q in 0 until 28) {
            if (!sUnseen[q]) continue
            val tl = tileOfId(q)
            if (tl[0] != sE0 && tl[1] != sE0 && tl[0] != sE1 && tl[1] != sE1) continue
            val s = tl[0] + tl[1]
            cands++
            if (s < pips) less++ else if (s == pips) same++
        }
        if (cands == 0) return doubleArrayOf(-1.0, 0.0)
        return doubleArrayOf((less + 0.5 * same) / cands, cands.toDouble())
    }

    // the opponent's turn is over: learn from it. Table growth = the tile it played, count change = tiles it drew.
    private fun settleBotTurn(fr: FrameInfo, unCount: Int, oppUse: Int) {
        haveSnap = false
        if (oppUse < 0) return
        val played = fr.board.size - sBoard
        val drew = oppUse - sOpp + played
        if (played < 0 || played > 1 || drew < 0) {
            addLog("CHECK opp turn skipped: table " + sBoard + " -> " + fr.board.size + ", opp " + sOpp + " -> " + oppUse)
            return
        }
        if (unCount != sUnCount - played) {
            // the unseen tiles changed by more than the opponent's move explains: do not trust it
            addLog("CHECK opp turn: unseen tiles changed unexpectedly, facts not used")
            if (drew >= 1) {
                kn.soft[sE0] = true
                kn.soft[sE1] = true
            }
            return
        }
        var theirs = ""
        var pct = -1.0
        var cands = 0
        if (played == 1) {
            for (t in fr.board) {
                if (sSeen[Engine.id(t.a, t.b)]) continue
                theirs = t.a.toString() + "-" + t.b
                val rk = botRank(t.a + t.b)
                pct = rk[0]
                cands = rk[1].toInt()
                break
            }
        }
        if (pct >= 0.0) {
            botSum += pct
            botN++
        }
        // it had no tile on either end at first, so it drew until one fit: the tiles it holds now fit neither end
        val drewAll = drew >= 1 && drew <= sStock && (played == 1 || drew == sStock)
        // no tile played, no tile drawn, and the stock was empty: it passed, so it holds nothing for either end
        val passed = played == 0 && drew == 0 && sStock == 0
        if (drewAll) {
            kn.clear()
            kn.hard[sE0] = true
            kn.hard[sE1] = true
        } else if (passed) {
            kn.hard[sE0] = true
            kn.hard[sE1] = true
        }
        val what = if (theirs.isNotEmpty()) "played " + theirs + " (rank " + f2(pct) + " of " + cands + ")" else "passed"
        addLog("OPP " + what + "  drew " + drew + "  opp now " + oppUse + "  stock " + sStock + "  lacks: " + kn.describe())
    }

    private fun work() {
        val img = reader?.acquireLatestImage()
        var f: FrameInfo? = null
        if (img != null) {
            val pl = img.planes[0]
            val st = pl.rowStride / pl.pixelStride
            val bmp = Bitmap.createBitmap(st, img.height, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(pl.buffer)
            img.close()
            var b = buf
            if (b == null || b.size != st * hh) {
                b = IntArray(st * hh)
                buf = b
            }
            bufSt = st
            bmp.getPixels(b, 0, st, 0, 0, st, hh)
            bmp.recycle()
            f = Analyzer.analyze(b, st, w, hh)
            val sig = StringBuilder()
            for (t in f.hand) sig.append(t.a).append(t.b).append(if (t.playable) "p" else "n").append(",")
            sig.append("|")
            for (t in f.board) sig.append(t.a).append(t.b).append("@").append(t.cx / 20).append("/").append(t.cy / 20).append(",")
            sig.append("|").append(f.opp).append(f.popup).append(f.myTurn).append("|").append(fixVer).append(myScore).append(oppScore).append(mode)
            val s = sig.toString()
            if (s == lastSig) stable++ else {
                lastSig = s
                stable = 1
            }
            lastF = f
        } else {
            f = lastF
            if (f != null) stable++
        }
        val fr0 = f ?: return
        val px = buf ?: return
        val fr = dedupe(applyFix(fr0))
        if (fr.popup) {
            show("popup / draw screen", "", "", null, null, null)
            return
        }
        if (stable < 2) return
        if (fr.board.isEmpty()) prevEnds = null
        val ends = Engine.computeEnds(fr.board, fr.hand, prevEnds)
        if (ends != null) prevEnds = ends
        val seen = BooleanArray(28)
        for (t in fr.hand) seen[Engine.id(t.a, t.b)] = true
        for (t in fr.board) seen[Engine.id(t.a, t.b)] = true
        val un = ArrayList<Int>()
        for (q in 0 until 28) if (!seen[q]) un.add(q)
        unseenIds = un.toIntArray()
        val unCount = un.size

        // the opponent always holds a tile while a round runs, so a count of 0 with tiles on the table is a misread
        var oppUse = fr.opp
        var oppNote = ""
        if (fr.opp > 0) {
            lastOppGood = fr.opp
        } else if (fr.board.isNotEmpty()) {
            if (lastOppGood > 0) {
                oppUse = lastOppGood
                oppNote = "CHECK: opp count read as 0, using " + lastOppGood
            } else {
                oppUse = -1
            }
        }

        // a repaired or missing opp count goes to the log once, when it starts or changes
        if (oppNote != lastWarnLog) {
            lastWarnLog = oppNote
            if (oppNote.isNotEmpty()) addLog(oppNote)
        }

        // a round starts with an empty table (or the table suddenly shrinks, when the empty table was missed)
        if (fr.board.isEmpty()) {
            if (!emptySeen) {
                emptySeen = true
                resetRound()
            }
        } else {
            emptySeen = false
            if (fr.board.size < lastBoardSize - 1) resetRound()
        }
        lastBoardSize = fr.board.size

        if (fr.myTurn) {
            if (haveSnap) settleBotTurn(fr, unCount, oppUse)
            myHandSize = fr.hand.size
            myBoardSize = fr.board.size
            myBoardIds = BooleanArray(28)
            for (t in fr.board) myBoardIds[Engine.id(t.a, t.b)] = true
        } else if (!haveSnap && myHandSize >= 0 && ends != null && oppUse >= 0 && unCount >= oppUse &&
            (fr.board.size > myBoardSize || (fr.board.size == myBoardSize && fr.hand.size != myHandSize))) {
            takeSnapshot(fr, ends, un, unCount, oppUse)
        }

        val stockRaw = if (oppUse < 0) 0 else unCount - oppUse
        val oppTxt = if (oppUse < 0) "?" else oppUse.toString()
        val l1 = fmtHand(fr) + " O:" + oppTxt
        val scoreTxt = if (myScore > 0 || oppScore > 0) " " + myScore + "-" + oppScore else ""
        val modeName = (if (editMode) "FIX: tap top/bottom half of a hand tile to change its pips | " else "") +
            (if (mode == 0) "AI fast" else if (mode == 1) "AI normal" else "AI deep") + scoreTxt
        val knTxt = kn.describe()
        val l4base = modeName +
            (if (knTxt.isEmpty()) "" else " | opp lacks: " + knTxt) +
            (if (dupFound) " | CHECK: a tile was read twice" else "") +
            (if (oppNote.isEmpty()) "" else " | " + oppNote)
        val oppStat = if (botN > 0) "  opp rank " + f2(botSum / botN) + " n" + botN else ""
        val endTxt = if (ends == null) "?" else ends[0].toString() + "|" + ends[1].toString()
        val l3 = "B:" + fr.board.size + " E:" + endTxt + " opp:" + oppTxt + " stock:" + Math.max(0, stockRaw) + oppStat
        val dots = FloatArray(fr.board.size * 2)
        for (k in fr.board.indices) {
            dots[k * 2] = fr.board[k].cx.toFloat()
            dots[k * 2 + 1] = fr.board[k].cy.toFloat()
        }
        if (!fr.myTurn) {
            show(l1, "wait: opponent's turn", l3, null, null, null, dots, l4base)
            return
        }

        // readings that cannot be right: say so, and give no move for this frame
        val blocked = blockReason(fr, ends, unCount, oppUse)
        // a block goes to the log once, when it starts or changes
        if (blocked != lastBlockLog) {
            lastBlockLog = blocked
            if (blocked.isNotEmpty()) addLog(blocked + " | hand " + fmtHand(fr))
        }
        if (blocked.isNotEmpty()) {
            show(l1, blocked, l3, null, null, null, dots, l4base)
            return
        }

        // the same position gives the same answer: the search only runs again when something changed
        val endKey = if (ends == null) "x" else ends[0].toString() + "/" + ends[1].toString()
        val dk = StringBuilder()
        for (t in fr.hand) dk.append(t.a).append(t.b).append(if (t.playable) "p" else "n").append(',')
        dk.append('|')
        for (t in fr.board) dk.append(t.a).append(t.b).append(',')
        dk.append('|').append(endKey).append('|').append(oppUse).append('|').append(myScore).append('-').append(oppScore)
        dk.append('|').append(mode).append('|').append(knTxt)
        val key = dk.toString()
        if (key != cacheKey) {
            val tBest = System.nanoTime()
            val got = Engine.best(fr.hand, fr.board, ends, oppUse, kn, mode, myScore, oppScore)
            val msBest = (System.nanoTime() - tBest) / 1000000L
            cacheKey = key
            cacheMv = got
            cacheAll = Engine.lastAll
            cacheNote = Engine.lastNote
            val boardTxt = StringBuilder()
            for (t in fr.board) boardTxt.append(t.a).append('-').append(t.b).append(' ')
            var what = "no move"
            lastSugg = "none"
            if (got != null) {
                lastSugg = got.tile.a.toString() + "-" + got.tile.b +
                    (if (got.endIdx >= 0 && ends != null) " on " + ends[got.endIdx] else "")
                what = "PLAY " + lastSugg + "  " + got.reason
            }
            val how = if (Engine.lastSamples < 0) "exact" else "samples " + Engine.lastSamples
            val botTxt = if (botN > 0) " | bot rank " + f2(botSum / botN) + " (n " + botN + ")" else ""
            addLog("MY " + fmtHand(fr) + " | table " + boardTxt.toString() + "| ends " + endKey +
                " | opp " + oppUse + " stock " + stockRaw + " | " + what +
                (if (cacheNote.isEmpty()) "" else " | " + cacheNote) +
                " | " + msBest + " ms, " + how + botTxt)
        }
        val mv = cacheMv
        if (mv == null) {
            show(l1, if (fr.hand.isEmpty()) "no hand found" else "no move: draw / pass", l3, null, null, null, dots, l4base)
            return
        }
        val tl = mv.tile
        val rect = RectF((tl.x0 - 8).toFloat(), (tl.y0 - 8).toFloat(), (tl.x1 + 8).toFloat(), (tl.y1 + 8).toFloat())
        val tw = (tl.x1 - tl.x0).toFloat()
        val ha = floatArrayOf((tl.x0 + tl.x1) / 2f, tl.y0 - 18f, tw * 0.8f)
        var ba: FloatArray? = null
        var txt = "PLAY " + tl.a + "-" + tl.b
        if (mv.endIdx >= 0 && ends != null) {
            val tg = Engine.target(px, bufSt, w, hh, fr.board, ends[mv.endIdx])
            txt += " on end " + ends[mv.endIdx]
            if (tg != null) {
                val len = tg.t * 0.9f
                ba = floatArrayOf(tg.ex + tg.ox * tg.t * 0.1f, tg.ey + tg.oy * tg.t * 0.1f, -tg.ox, -tg.oy, len)
            }
        } else if (fr.board.isEmpty()) {
            txt += " (first move)"
        }
        // the next best moves too, so the choice can be checked on the screen
        val sb = StringBuilder(l4base).append("\n").append(mv.reason)
        if (cacheNote.isNotEmpty()) sb.append("\n").append(cacheNote)
        var shown = 0
        for (other in cacheAll) {
            if (shown >= 4) break
            if (other.tile === mv.tile && other.endIdx == mv.endIdx) continue
            sb.append("\n").append(other.tile.a).append("-").append(other.tile.b)
            if (other.endIdx >= 0 && ends != null) sb.append(" on ").append(ends[other.endIdx])
            sb.append("   ").append(other.reason)
            shown++
        }
        show(l1, txt, l3, rect, ha, ba, dots, sb.toString())
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                if (!paused) work()
            } catch (e: Throwable) {
                show("error", e.toString(), "", null, null, null)
            }
            bg?.postDelayed(this, 700)
        }
    }

    override fun onDestroy() {
        running = false
        bg?.removeCallbacksAndMessages(null)
        worker?.quitSafely()
        try {
            view?.let { wm?.removeView(it) }
            btnBox?.let { wm?.removeView(it) }
            editView?.let { wm?.removeView(it) }
        } catch (e: Exception) {
        }
        reader?.close()
        proj?.stop()
        super.onDestroy()
    }
}
