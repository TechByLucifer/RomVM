package com.example.romvm

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val night = Color.parseColor("#101A33")
    private val glass = Color.parseColor("#1D2A4D")
    private val rim = Color.parseColor("#3A4A78")
    private val paper = Color.parseColor("#EEF2FF")
    private val mist = Color.parseColor("#9AA7C7")
    private val amber = Color.parseColor("#FFB84D")
    private val coral = Color.parseColor("#FF8A80")

    private lateinit var info: TextView
    private lateinit var status: TextView
    private lateinit var grid: LinearLayout
    private var busy = false

    private val importer by lazy {
        RomImporter(applicationContext) { msg -> runOnUiThread { status.text = msg } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = night
        window.navigationBarColor = night
        window.decorView.systemUiVisibility = 0

        val heading = label("RomVM", 36f, paper, false)
        heading.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        info = label("", 14f, mist, false)
        status = label("", 14f, amber, false)
        grid = column()

        val page = column()
        page.setPadding(dp(12), dp(24), dp(12), dp(24))
        for (text in listOf(heading, info, status)) {
            text.setPadding(dp(8), 0, dp(8), 0)
            page.addView(text)
        }
        page.addView(grid)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(night)
        scroll.addView(page)
        setContentView(scroll)
        refresh()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refresh()
    }

    private fun refresh() {
        val roms = importer.romDir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        info.text = "Android ${Build.VERSION.RELEASE}, ${filesDir.usableSpace shr 30} GB free"
        val columns = maxOf(2, resources.configuration.screenWidthDp / 200)
        val tiles = roms.map { romTile(it) } + addTile()
        grid.removeAllViews()
        for (group in tiles.chunked(columns)) {
            val row = LinearLayout(this)
            for (i in 0 until columns) {
                val cell: View = group.getOrNull(i) ?: Space(this)
                val params = LinearLayout.LayoutParams(0, -2, 1f)
                params.setMargins(dp(8), dp(16), dp(8), 0)
                row.addView(cell, params)
            }
            grid.addView(row)
        }
    }

    /** Each imported ROM is drawn as a small phone. */
    private fun romTile(rom: File): LinearLayout {
        val romName = rom.nameWithoutExtension.substringBeforeLast('-')
        val format = rom.nameWithoutExtension.substringAfterLast('-')
        val screen = phone(
            box(glass, rim, false),
            label(romName.take(1).uppercase(), 56f, amber),
            label("▶ Start", 14f, paper)
        )
        screen.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Can't start yet")
                .setMessage("The boot engine isn't built. This version only imports ROMs.")
                .setPositiveButton("OK", null)
                .show()
        }

        val caption = label(romName, 15f, paper)
        caption.maxLines = 1
        caption.ellipsize = TextUtils.TruncateAt.END
        val delete = label("Delete", 13f, coral)
        delete.setPadding(0, dp(8), 0, dp(8))
        delete.setOnClickListener { confirmDelete(rom) }

        val tile = column()
        tile.addView(screen, LinearLayout.LayoutParams(-1, dp(240)))
        tile.addView(caption)
        tile.addView(label("${rom.length() shr 20} MB, $format", 12f, mist))
        tile.addView(delete)
        return tile
    }

    /** The empty, dashed phone is the import button. */
    private fun addTile(): LinearLayout {
        val icon: View = if (busy) {
            ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(amber) }
        } else {
            label("+", 56f, amber)
        }
        val caption = label(if (busy) "Importing…" else "Import ROM", 14f, paper)
        val screen = phone(box(night, amber, true), icon, caption)
        screen.setOnClickListener { if (!busy) pickRom() }
        val tile = column()
        tile.addView(screen, LinearLayout.LayoutParams(-1, dp(240)))
        return tile
    }

    private fun phone(shape: GradientDrawable, vararg items: View): LinearLayout {
        val frame = column()
        frame.background = shape
        frame.setPadding(dp(8), dp(12), dp(8), dp(12))

        val speaker = View(this)
        speaker.background = box(rim, rim, false)
        val top = LinearLayout.LayoutParams(dp(40), dp(5))
        top.gravity = Gravity.CENTER_HORIZONTAL
        frame.addView(speaker, top)

        val body = column()
        body.gravity = Gravity.CENTER
        items.forEach { body.addView(it) }
        frame.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        return frame
    }

    private fun confirmDelete(rom: File) {
        AlertDialog.Builder(this)
            .setMessage("Delete ${rom.name}?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                rom.delete()
                refresh()
            }
            .show()
    }

    private fun pickRom() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT)
        pick.addCategory(Intent.CATEGORY_OPENABLE)
        pick.type = "*/*"
        startActivityForResult(pick, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        setBusy(true)
        thread {
            val message = try {
                "Imported " + importer.importRom(uri, displayName(uri)).name
            } catch (e: Exception) {
                "Import failed: ${e.message}"
            }
            runOnUiThread {
                setBusy(false)
                status.text = message
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (value) window.addFlags(flag) else window.clearFlags(flag)
        refresh()
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "rom"

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun column(): LinearLayout {
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        return layout
    }

    private fun label(value: String, size: Float, color: Int, centered: Boolean = true): TextView {
        val view = TextView(this)
        view.text = value
        view.textSize = size
        view.setTextColor(color)
        if (centered) view.gravity = Gravity.CENTER
        return view
    }

    private fun box(fill: Int, edge: Int, dashed: Boolean): GradientDrawable {
        val shape = GradientDrawable()
        shape.setColor(fill)
        shape.cornerRadius = dp(28).toFloat()
        if (dashed) {
            shape.setStroke(dp(2), edge, dp(8).toFloat(), dp(6).toFloat())
        } else {
            shape.setStroke(dp(2), edge)
        }
        return shape
    }
}
