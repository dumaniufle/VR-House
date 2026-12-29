package com.vrhome

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.*
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.*
import kotlin.random.Random

private const val HOME = "https://www.google.com"
private const val N = 20      // lens mesh resolution
private const val K = .2f     // lens distortion strength: tune for your headset

class MainActivity : ComponentActivity() {
    private lateinit var vr: VrView
    private lateinit var web: WebView
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val hands by lazy {
        HandLandmarker.createFromOptions(this, HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
            .setRunningMode(RunningMode.VIDEO).setNumHands(1).build())
    }

    private fun round(color: Long) = GradientDrawable().apply { setColor(color.toInt()); cornerRadius = 40f }

    private fun btn(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), round(0xFF0A7CFF))
            addState(intArrayOf(), round(0xFF2F3237))
        }
        setOnClickListener { onClick() }
    }

    private fun row(h: Int, vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, h, 1f).apply { setMargins(4, 4, 4, 4) }) }
    }

    private fun go(q: String) = web.loadUrl(
        if ('.' in q && ' ' !in q) "https://$q"
        else "https://www.google.com/search?q=" + URLEncoder.encode(q, "UTF-8"))

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val dm = resources.displayMetrics
        val pw = (dm.widthPixels / 2 * .92f).toInt()
        val ph = (dm.heightPixels * .88f).toInt()
        val kh = ph / 13

        web = object : WebView(this) {
            override fun onCheckIsTextEditor() = false   // no system keyboard over the VR view
        }.apply {
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl(HOME)
        }

        val typed = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            hint = "Ara veya adres yaz"
            setPadding(16, 4, 16, 4)
        }
        val keys = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(typed)
            listOf("1234567890", "qwertyuıopğü", "asdfghjklşi", "zxcvbnmöç.").forEach { line ->
                addView(row(kh, *line.map { c -> btn("$c") { typed.append("$c") } }.toTypedArray()))
            }
            addView(row(kh,
                btn("Boşluk") { typed.append(" ") },
                btn("Sil") { typed.text = typed.text.dropLast(1) },
                btn("Ara") { go(typed.text.toString()); typed.text = ""; visibility = View.GONE }))
        }
        val clock = TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "HH:mm"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        val dock = row(ph / 10,
            btn("◀") { web.goBack() },
            btn("⌂") { web.loadUrl(HOME) },
            btn("Wiki") { web.loadUrl("https://tr.m.wikipedia.org") },
            btn("⌨") { keys.visibility = if (keys.visibility == View.GONE) View.VISIBLE else View.GONE },
            btn("👁") { vr.pass = !vr.pass },
            btn("◎") { vr.recenter() },
            clock).apply { background = round(0xF0181A1D) }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xF0202225)
            setPadding(12, 12, 12, 12)
            addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(keys)
            addView(dock)
        }
        vr = VrView(this, panel)
        vr.addView(panel, FrameLayout.LayoutParams(pw, ph))
        setContentView(vr)

        registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startCamera() }
            .launch(Manifest.permission.CAMERA)
    }

    @Suppress("DEPRECATION")
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(1280, 720))
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(Executors.newSingleThreadExecutor()) { onFrame(it) }
            future.get().bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun onFrame(proxy: ImageProxy) {
        var bmp = proxy.toBitmap()
        val deg = proxy.imageInfo.rotationDegrees
        if (deg != 0) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height,
            Matrix().apply { postRotate(deg.toFloat()) }, true)
        val found = hands.detectForVideo(BitmapImageBuilder(bmp).build(), SystemClock.uptimeMillis())
            .landmarks().firstOrNull()
        proxy.close()
        runOnUiThread { vr.update(bmp, found) }
    }

    override fun onResume() {
        super.onResume()
        sensors.registerListener(vr, sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR),
            SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onPause() {
        sensors.unregisterListener(vr)
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        window.decorView.systemUiVisibility = 5894   // immersive fullscreen
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) { vr.recenter(); return true }
        return super.onKeyDown(keyCode, event)
    }
}

/** Draws passthrough + floating panel + hand once, then shows it through both lenses. */
class VrView(context: Context, private val panel: View) : FrameLayout(context), SensorEventListener {
    var pass = true
    private var cam: Bitmap? = null
    private var hand: List<NormalizedLandmark>? = null
    private var eye: Bitmap? = null
    private var sheet: Bitmap? = null
    private var meshL = FloatArray(0)
    private var meshR = FloatArray(0)
    private val paint = Paint(3)
    private val stars = FloatArray(800) { Random.nextFloat() * 6000 - 3000 }
    private var yaw = 0f
    private var pitch = 0f
    private var roll = 0f
    private var yaw0 = 0f
    private var pitch0 = 0f
    private var first = true
    private val cur = PointF()
    private val start = PointF()
    private var down = false
    private var drag = false
    private var downTime = 0L

    fun recenter() { yaw0 = yaw; pitch0 = pitch }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        eye = Bitmap.createBitmap(w / 2, h, Bitmap.Config.ARGB_8888)
        meshL = mesh(w / 4f, w / 2, h)
        meshR = mesh(w * 3 / 4f, w / 2, h)
    }

    private fun mesh(cx: Float, w: Int, h: Int): FloatArray {
        val v = FloatArray((N + 1) * (N + 1) * 2)
        var i = 0
        for (row in 0..N) for (col in 0..N) {
            val u = col * 2f / N - 1
            val t = row * 2f / N - 1
            val s = 1.1f / (1 + K * (u * u + t * t))
            v[i++] = cx + u * s * w / 2
            v[i++] = h / 2f + t * s * h / 2
        }
        return v
    }

    override fun onSensorChanged(event: SensorEvent) {
        val r = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(r, event.values)
        yaw = atan2(-r[2], -r[5])
        pitch = asin((-r[8]).coerceIn(-1f, 1f))
        roll = atan2(-r[7], r[6])
        if (first) { first = false; recenter() }
        invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Panel pixels -> eye pixels. The panel stays fixed in the room (3DOF). */
    private fun place(): Matrix {
        val w = width / 2f
        val turn = (yaw - yaw0).IEEErem(2 * PI.toFloat())
        return Matrix().apply {
            postTranslate(-panel.width / 2f - turn * w * .8f, -panel.height / 2f + (pitch - pitch0) * w * .8f)
            postRotate(roll * 180 / PI.toFloat())
            postTranslate(w / 2, this@VrView.height / 2f)
        }
    }

    /** Camera pixels -> eye pixels (center crop). */
    private fun crop(b: Bitmap): Matrix {
        val w = width / 2f
        val h = height.toFloat()
        val s = max(w / b.width, h / b.height)
        return Matrix().apply {
            postScale(s, s)
            postTranslate((w - b.width * s) / 2, (h - b.height * s) / 2)
        }
    }

    private fun points(lm: List<NormalizedLandmark>, b: Bitmap) = FloatArray(42) {
        val l = lm[it / 2]
        if (it % 2 == 0) l.x() * b.width else l.y() * b.height
    }.also { crop(b).mapPoints(it) }

    fun update(b: Bitmap, lm: List<NormalizedLandmark>?) {
        cam = b
        hand = lm
        if (lm != null && width > 0) {
            val p = points(lm, b)
            cur.x += ((p[8] + p[16]) / 2 - cur.x) * .5f
            cur.y += ((p[9] + p[17]) / 2 - cur.y) * .5f
            val pinch = hypot(p[8] - p[16], p[9] - p[17]) / hypot(p[0] - p[18], p[1] - p[19])
            if (!down && pinch < .3f) {
                down = true
                drag = false
                start.set(cur.x, cur.y)
                downTime = SystemClock.uptimeMillis()
                send(MotionEvent.ACTION_DOWN, start)
            } else if (down && pinch > .45f) {
                down = false
                send(MotionEvent.ACTION_UP, if (drag) cur else start)
            } else if (down) {
                if (hypot(cur.x - start.x, cur.y - start.y) > 40) drag = true
                if (drag) send(MotionEvent.ACTION_MOVE, cur)   // pinch + drag = scroll
            }
        } else if (down) {
            down = false
            send(MotionEvent.ACTION_CANCEL, cur)
        }
        invalidate()
    }

    private fun send(action: Int, at: PointF) {
        val p = floatArrayOf(at.x, at.y)
        val inverse = Matrix()
        place().invert(inverse)
        inverse.mapPoints(p)
        val e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, p[0], p[1], 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        panel.dispatchTouchEvent(e)
        e.recycle()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val target = eye ?: return
        val c = Canvas(target)
        val m = place()
        val b = cam
        c.drawColor(0xFF0B1026.toInt())
        paint.color = Color.WHITE
        if (pass && b != null) c.drawBitmap(b, crop(b), paint)
        else {
            paint.strokeWidth = 4f
            c.save(); c.concat(m); c.drawPoints(stars, paint); c.restore()
        }
        if (panel.width > 0) {
            val s = sheet ?: Bitmap.createBitmap(panel.width, panel.height, Bitmap.Config.ARGB_8888)
                .also { sheet = it }
            s.eraseColor(0)
            panel.draw(Canvas(s))
            c.drawBitmap(s, m, paint)
        }
        val h = hand
        if (h != null && b != null) {
            paint.color = 0xFF8FD3FF.toInt()
            paint.strokeWidth = 10f
            c.drawPoints(points(h, b), paint)
            paint.color = if (down) 0xFF0A7CFF.toInt() else Color.WHITE
            c.drawCircle(cur.x, cur.y, if (down) 14f else 20f, paint)
        }
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmapMesh(target, N, N, meshL, 0, null, 0, paint)
        canvas.drawBitmapMesh(target, N, N, meshR, 0, null, 0, paint)
    }
}
