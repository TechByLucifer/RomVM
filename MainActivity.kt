package com.example.romvm

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private lateinit var button: Button
    private val importer by lazy {
        RomImporter(applicationContext) { msg -> runOnUiThread { status.text = msg } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { setPadding(0, pad / 2, 0, pad) }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        button = Button(this).apply {
            text = "Import ROM"
            setOnClickListener {
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT)
                pick.addCategory(Intent.CATEGORY_OPENABLE)
                pick.type = "*/*"
                startActivityForResult(pick, 1)
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(button)
            addView(status)
            addView(list)
        }
        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        button.isEnabled = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            val message = try {
                "Imported " + importer.importRom(uri, displayName(uri)).name
            } catch (e: Exception) {
                "Import failed: ${e.message}"
            }
            runOnUiThread {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                button.isEnabled = true
                refresh()
                status.text = message
            }
        }
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "rom"

    private fun refresh() {
        list.removeAllViews()
        val roms = importer.romDir.listFiles().orEmpty()
        status.text = if (roms.isEmpty()) "No ROMs yet. Import a GSI image or ROM zip." else "Your ROMs"
        for (rom in roms) {
            list.addView(TextView(this).apply {
                text = "${rom.name} (${rom.length() shr 20} MB)"
                textSize = 18f
            })
        }
    }
}
