package com.domino.helper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import java.util.HashMap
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
import android.widget.LinearLayout
import android.widget.TextView
import android.view.WindowManager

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
        cv.drawRect(0f, 100f, width.toFloat(), 322f, p)
        p.color = Color.WHITE
        p.textSize = 34f
        cv.drawText(l1, 16f, 148f, p)
        p.color = Color.YELLOW
        cv.drawText(l2, 16f, 196f, p)
        p.color = Color.LTGRAY
        p.textSize = 26f
        cv.drawText(l3, 16f, 244f, p)
        p.color = Color.CYAN
        cv.drawText(l4, 16f, 296f, p)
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
    private var myHandSize = -1
    private var myBoardSize = 0
    private var lastBoardSize = 0
    private var haveSnap = false
    private var sBoard = 0
    private var sOpp = 0
    private var sPeak = 0
    private var sE0 = 0
    private var sE1 = 0
    private var sStock0 = false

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
        for (tv in arrayOf(bPause, bMode, bEdit, bMe, bOp)) {
            tv.setTextColor(Color.YELLOW)
            tv.textSize = 15f
            tv.setBackgroundColor(Color.rgb(20, 20, 20))
            tv.setPadding(22, 16, 22, 16)
            tv.gravity = Gravity.CENTER
        }
        bPause.text = "ON"
        bMode.text = "AI2"
        bEdit.text = "FIX"
        bMe.text = "ME 0"
        bOp.text = "OP 0"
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
        box.addView(bPause)
        box.addView(bMode)
        box.addView(bEdit)
        box.addView(bMe)
        box.addView(bOp)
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
        b.post(tick)
        return START_NOT_STICKY
    }

    @Volatile private var unseenIds: IntArray? = null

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
        val fr = applyFix(fr0)
        val px = buf ?: return
        // automatic score reading is off for now: set the scores with the ME / OP buttons
        val meRead: Int? = null
        val opRead: Int? = null
        var scoreChanged = false
        if (meRead != null && meRead != myScore) {
            myScore = meRead
            scoreChanged = true
        }
        if (opRead != null && opRead != oppScore) {
            oppScore = opRead
            scoreChanged = true
        }
        if (scoreChanged) ui.post {
            btnMe?.text = "ME " + myScore
            btnOp?.text = "OP " + oppScore
        }
        if (fr.popup) {
            show("popup / draw screen", "", "", null, null, null)
            return
        }
        if (stable < 2) return
        if (fr.board.isEmpty()) prevEnds = null
        val ends = Engine.computeEnds(fr.board, fr.hand, prevEnds)
        if (ends != null) prevEnds = ends
        val l1 = fmtHand(fr) + " O:" + fr.opp
        val seen = BooleanArray(28)
        for (t in fr.hand) seen[Engine.id(t.a, t.b)] = true
        for (t in fr.board) seen[Engine.id(t.a, t.b)] = true
        val un = ArrayList<Int>()
        for (q in 0 until 28) if (!seen[q]) un.add(q)
        unseenIds = un.toIntArray()
        if (fr.board.isEmpty() || fr.board.size < lastBoardSize - 1) {
            kn.clear()
            fix.clear()
            haveSnap = false
            myHandSize = -1
        }
        lastBoardSize = fr.board.size
        val stockNow = Math.max(0, un.size - fr.opp)
        if (fr.myTurn) {
            if (haveSnap) {
                haveSnap = false
                val grew = fr.board.size - sBoard
                if (fr.opp > sOpp || sPeak > sOpp) {
                    kn.soft[sE0] = true
                    kn.soft[sE1] = true
                } else if (grew <= 0 && fr.opp == sOpp) {
                    if (sStock0) {
                        kn.hard[sE0] = true
                        kn.hard[sE1] = true
                    } else {
                        kn.soft[sE0] = true
                        kn.soft[sE1] = true
                    }
                }
            }
            myHandSize = fr.hand.size
            myBoardSize = fr.board.size
        } else {
            if (!haveSnap && myHandSize >= 0 && ends != null && (fr.hand.size < myHandSize || fr.board.size > myBoardSize)) {
                haveSnap = true
                sBoard = fr.board.size
                sOpp = fr.opp
                sPeak = fr.opp
                sE0 = ends[0]
                sE1 = ends[1]
                sStock0 = stockNow == 0
            } else if (haveSnap && fr.opp > sPeak) {
                sPeak = fr.opp
            }
        }
        val scoreTxt = if (myScore > 0 || oppScore > 0) " " + myScore + "-" + oppScore else ""
        val modeName = (if (editMode) "FIX: tap top/bottom half of a hand tile to change its pips | " else "") + (if (mode == 0) "AI fast" else if (mode == 1) "AI normal" else "AI deep") + scoreTxt
        val knTxt = kn.describe()
        val l4base = modeName + (if (knTxt.isEmpty()) "" else " | opp lacks: " + knTxt)
        val l3 = "B:" + fr.board.size + " E:" + (if (ends == null) "?" else ends[0].toString() + "|" + ends[1].toString()) + " opp:" + fr.opp + " stock:" + Math.max(0, un.size - fr.opp)
        val dots = FloatArray(fr.board.size * 2)
        for (k in fr.board.indices) {
            dots[k * 2] = fr.board[k].cx.toFloat()
            dots[k * 2 + 1] = fr.board[k].cy.toFloat()
        }
        if (!fr.myTurn) {
            show(l1, "wait: opponent's turn", l3, null, null, null, dots, l4base)
            return
        }
        val mv = Engine.best(fr.hand, fr.board, ends, fr.opp, kn, mode, myScore, oppScore)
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
        show(l1, txt, l3, rect, ha, ba, dots, l4base + " | " + mv.reason)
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
