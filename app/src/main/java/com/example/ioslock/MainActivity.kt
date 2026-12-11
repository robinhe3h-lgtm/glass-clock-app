package com.example.ioslock

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.nativead.NativeAd
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

private const val REQ_BACKGROUND = 41

class MainActivity : Activity() {

    private val prefs by lazy { getSharedPreferences(Presets.PREFS, MODE_PRIVATE) }

    // ads
    private var banner: AdView? = null
    private var nativeAd: NativeAd? = null
    private var firstStart = true
    private var leftAt = 0L
    private var leftOnPurpose = false   // true while we send the user to gallery / settings

    // ---------- look and feel (same colors as the web preview) ----------

    private val night by lazy {
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }
    private val bg by lazy { if (night) 0xFF0C0F12.toInt() else 0xFFEEF0F2.toInt() }
    private val ink by lazy { if (night) 0xFFE8ECEF.toInt() else 0xFF14181C.toInt() }
    private val mut by lazy { if (night) 0xFF98A2AB.toInt() else 0xFF59636B.toInt() }
    private val pan by lazy { if (night) 0xFF161B20.toInt() else 0xFFFFFFFF.toInt() }
    private val line by lazy { if (night) 0xFF2A3138.toInt() else 0xFFD3D9DE.toInt() }
    private val acc by lazy { if (night) 0xFF9FDDE2.toInt() else 0xFF1D4F6E.toInt() }
    private val onAcc by lazy { if (night) 0xFF06222A.toInt() else 0xFFFFFFFF.toInt() }

    private lateinit var preview: PreviewView
    private val tiles = mutableListOf<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Brand-new launch (not a recreate): show the app open ad.
        if (savedInstanceState == null) Ads.showAppOpenOnLaunch(this)

        window.statusBarColor = bg
        window.navigationBarColor = bg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (night) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val pad = dp(20)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(12), pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "Glass Clock"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        })
        root.addView(TextView(this).apply {
            text = "A tall glass clock for your lock screen."
            textSize = 14f
            setTextColor(mut)
            setPadding(0, dp(2), 0, dp(16))
        })

        // Live preview inside a phone frame
        val pw = minOf(dp(210), (resources.displayMetrics.widthPixels * 0.58f).toInt())
        val ph = pw * 20 / 9
        preview = PreviewView(this)
        preview.refresh(prefs, File(filesDir, Presets.PHOTO_FILE))
        preview.setOnClickListener { preview.replay() }
        val frame = FrameLayout(this).apply {
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = rounded(0xFF0A0A0B.toInt(), 0xFF3A3F45.toInt(), 34, 1)
            addView(preview, FrameLayout.LayoutParams(pw, ph))
        }
        root.addView(frame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER_HORIZONTAL })
        root.addView(TextView(this).apply {
            text = "Tap the preview to replay the animation."
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(mut)
            setPadding(0, dp(8), 0, 0)
        })

        // Look
        val looks = panel(root)
        looks.addView(title("Look"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Presets.all.forEachIndexed { index, preset ->
            val tile = tile(preset)
            tile.setOnClickListener {
                // If choosing the preset rebuilds the screen, skip the ad this time.
                val rebuilt = choosePreset(index, preset.name)
                if (!rebuilt) {
                    preview.setLook(index)
                    markSelected(index)
                    Ads.onPresetTapped(this)
                }
            }
            tiles.add(tile)
            row.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (index > 0) leftMargin = dp(8) })
        }
        looks.addView(row)
        markSelected(if (preview.usingPhoto) -1 else prefs.getInt(Presets.KEY, 0))

        // Native ad. Stays invisible (zero height) until an ad has loaded.
        val nativeSlot = FrameLayout(this)
        root.addView(nativeSlot, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        Ads.loadNative(this, nativeSlot) { nativeAd = it }

        // Photo and options
        val options = panel(root)
        options.addView(title("Background"))
        options.addView(pill("Use my own photo", false) {
            Ads.offerRewardedInterstitial(this) { pickImage(REQ_BACKGROUND) }
        })
        if (preview.usingPhoto) options.addView(pill("Remove my photo", false) { removePhoto() })
        options.addView(note("Your photo gets a soft dark tint so the clock stays easy to read."))
        options.addView(check("Animate the clock when the screen turns on", Presets.KEY_ANIM, true) {
            preview.animEnabled = it
        })

        // Set
        val set = panel(root)
        set.addView(title("Set it"))
        set.addView(note(
            "On the next screen, tap Set wallpaper and choose \"Home screen and lock screen\". " +
                "The clock shows on the lock screen only. Your home screen shows the same " +
                "background without the clock."
        ))
        set.addView(pill("Set as wallpaper", true) {
            Ads.showInterstitial(this) { openWallpaperPicker() }
        })

        // System clock
        val sys = panel(root)
        sys.addView(title("Hide your phone\u2019s own clock"))
        sys.addView(note(
            "Your phone draws its own clock on top. In Settings, look for Lock screen, " +
                "then Clock style, and turn it off or choose none."
        ))
        sys.addView(pill("Open phone settings", false) {
            leftOnPurpose = true
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                toast("Open Settings yourself")
            }
        })

        // Screen = scrolling content on top, banner ad fixed at the bottom.
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        screen.addView(
            ScrollView(this).apply { addView(root) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        banner = Ads.createBanner(this).also {
            screen.addView(it, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        setContentView(screen)
        preview.replay()
    }

    // ---------- ads lifecycle ----------

    override fun onStart() {
        super.onStart()
        // Coming back from the home screen (not from our own gallery / settings screens).
        val away = SystemClock.elapsedRealtime() - leftAt
        if (!firstStart && !leftOnPurpose && leftAt != 0L && away > 15_000L) {
            Ads.showAppOpenIfReady(this)
        }
        leftOnPurpose = false
        firstStart = false
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) leftAt = SystemClock.elapsedRealtime()
    }

    override fun onPause() {
        banner?.pause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        banner?.resume()
    }

    override fun onDestroy() {
        banner?.destroy()
        nativeAd?.destroy()
        super.onDestroy()
    }

    // ---------- small UI helpers ----------

    private fun rounded(fill: Int, stroke: Int, radius: Int, strokeW: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (strokeW > 0) setStroke(dp(strokeW), stroke)
        }

    private fun panel(root: LinearLayout): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = rounded(pan, line, 14, 1)
        root.addView(this, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
    }

    private fun title(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ink)
        setPadding(0, 0, 0, dp(8))
    }

    private fun note(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(mut)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun pill(text: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(16), 0, dp(16), 0)
        typeface = if (primary) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setTextColor(if (primary) onAcc else ink)
        val base = if (primary) rounded(acc, acc, 10, 1) else rounded(Color.TRANSPARENT, line, 10, 1)
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), base, null)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun tile(p: Preset): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
        isClickable = true
        addView(View(this@MainActivity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, p.sky)
                .apply { cornerRadius = dp(6).toFloat() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(30)))
        addView(TextView(this@MainActivity).apply {
            text = p.name
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(ink)
            setPadding(0, dp(4), 0, 0)
        })
    }

    private fun markSelected(index: Int) {
        tiles.forEachIndexed { i, t ->
            t.background = if (i == index) {
                rounded(Color.TRANSPARENT, acc, 10, 2)
            } else {
                rounded(Color.TRANSPARENT, Color.TRANSPARENT, 10, 0)
            }
        }
    }

    private fun check(text: String, key: String, default: Boolean, onChange: (Boolean) -> Unit): CheckBox =
        CheckBox(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(ink)
            buttonTintList = ColorStateList.valueOf(acc)
            minHeight = dp(44)
            isChecked = prefs.getBoolean(key, default)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean(key, on).apply()
                onChange(on)
            }
        }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ---------- look ----------

    /** Returns true if the screen was rebuilt (recreate) because a photo was in use. */
    private fun choosePreset(index: Int, name: String): Boolean {
        val wasPhoto = prefs.getInt(Presets.KEY_BG_MODE, 0) == 1
        val edit = prefs.edit().putInt(Presets.KEY, index).putInt(Presets.KEY_BG_MODE, 0)
        if (wasPhoto) edit.putBoolean(Presets.KEY_MOUNTAINS, true)
        edit.apply()
        toast("$name selected")
        if (wasPhoto) recreate()
        return wasPhoto
    }

    private fun saveBackground(bmp: Bitmap) {
        try {
            FileOutputStream(File(filesDir, Presets.PHOTO_FILE)).use {
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)
            }
            prefs.edit()
                .putInt(Presets.KEY_BG_MODE, 1)
                .putInt(Presets.KEY_BG_VERSION, prefs.getInt(Presets.KEY_BG_VERSION, 0) + 1)
                .putBoolean(Presets.KEY_MOUNTAINS, false)
                .apply()
            toast("Photo set")
            Ads.showInterstitial(this) { recreate() }
        } catch (e: Exception) {
            toast("Couldn't save the photo")
        }
    }

    private fun removePhoto() {
        File(filesDir, Presets.PHOTO_FILE).delete()
        prefs.edit()
            .putInt(Presets.KEY_BG_MODE, 0)
            .putInt(Presets.KEY_BG_VERSION, prefs.getInt(Presets.KEY_BG_VERSION, 0) + 1)
            .putBoolean(Presets.KEY_MOUNTAINS, true)
            .apply()
        toast("Photo removed")
        recreate()
    }

    // ---------- picking and preparing the photo ----------

    private fun pickImage(code: Int) {
        leftOnPurpose = true
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(Intent.createChooser(intent, "Choose a picture"), code)
        } catch (e: Exception) {
            toast("No gallery app found")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode != REQ_BACKGROUND) return

        val size = screenSize()
        toast("Loading picture...")
        Thread {
            val bmp = loadCropped(uri, size.first, size.second)
            runOnUiThread {
                if (bmp == null) {
                    toast("Couldn't open that picture")
                } else {
                    saveBackground(bmp)
                }
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> {
        val dm = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(dm)
        return Pair(minOf(dm.widthPixels, dm.heightPixels), maxOf(dm.widthPixels, dm.heightPixels))
    }

    /** Loads a picture, turns it upright, and crops it to fill a screen-sized bitmap. */
    private fun loadCropped(uri: Uri, tw: Int, th: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= minOf(tw, th) &&
                maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxOf(tw, th)
            ) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val rotation = contentResolver.openInputStream(uri)?.use { exifRotation(it) } ?: 0

            val swap = rotation == 90 || rotation == 270
            val rw = (if (swap) raw.height else raw.width).toFloat()
            val rh = (if (swap) raw.width else raw.height).toFloat()
            val scale = maxOf(tw / rw, th / rh)

            val m = Matrix()
            m.postTranslate(-raw.width / 2f, -raw.height / 2f)
            m.postRotate(rotation.toFloat())
            m.postScale(scale, scale)
            m.postTranslate(tw / 2f, th / 2f)

            val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(raw, m, Paint(Paint.FILTER_BITMAP_FLAG))
            raw.recycle()
            out
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun exifRotation(stream: InputStream): Int = try {
        when (ExifInterface(stream).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    // ---------- setting the wallpaper ----------

    private fun openWallpaperPicker() {
        leftOnPurpose = true
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, ClockWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (e: Exception) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (e2: Exception) {
                toast("Open Settings, then Wallpaper, and choose Glass Clock Wallpaper")
            }
        }
    }
}
