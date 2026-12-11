package com.playerzin.skineditor

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {

    companion object {
        const val REQ_IMPORT = 1
        const val REQ_PNG = 2
        const val REQ_PACK = 3
    }

    private val doc = SkinDoc()
    private lateinit var skinView: SkinView
    private val toolChips = HashMap<Tool, TextView>()
    private lateinit var swatch: View
    private lateinit var undoChip: TextView
    private lateinit var redoChip: TextView
    private lateinit var layer1: TextView
    private lateinit var layer2: TextView
    private lateinit var eyeChip: TextView
    private lateinit var slimChip: TextView
    private lateinit var editor2d: SkinEditor2D
    private lateinit var modeChip: TextView
    private lateinit var partScroll: HorizontalScrollView
    private lateinit var layerToggle: TextView
    private val partChips = HashMap<String, TextView>()
    private var is2D = false

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------- estilo ----------

    private fun styleChip(t: TextView, on: Boolean) {
        val g = GradientDrawable()
        g.cornerRadius = dp(10).toFloat()
        g.setColor(if (on) Color.rgb(46, 125, 50) else Color.rgb(58, 58, 66))
        t.background = g
    }

    private fun chip(text: String, size: Float = 13f, hpad: Int = 12, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextColor(Color.WHITE)
        t.textSize = size
        t.gravity = Gravity.CENTER
        t.setPadding(dp(hpad), dp(10), dp(hpad), dp(10))
        t.setOnClickListener { onClick() }
        styleChip(t, false)
        return t
    }

    private fun addWeighted(row: LinearLayout, v: View) {
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.setMargins(dp(3), 0, dp(3), 0)
        row.addView(v, lp)
    }

    private fun swatchDrawable(color: Int): GradientDrawable {
        val g = GradientDrawable()
        g.cornerRadius = dp(8).toFloat()
        g.setColor(color)
        g.setStroke(dp(1), Color.rgb(120, 120, 130))
        return g
    }

    // ---------- UI ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(27, 27, 32)
        window.navigationBarColor = Color.rgb(37, 37, 43)

        skinView = SkinView(this, doc)
        skinView.onColorPicked = { c -> setColor(c) }
        skinView.onStrokeEnd = { runOnUiThread { updateUndoUi() } }

        editor2d = SkinEditor2D(this, doc)
        editor2d.visibility = View.GONE
        editor2d.onColorPicked = { c -> setColor(c) }
        editor2d.onStrokeEnd = { runOnUiThread { updateUndoUi() } }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.rgb(27, 27, 32))
        root.fitsSystemWindows = true

        // barra de cima
        val topScroll = HorizontalScrollView(this)
        topScroll.isHorizontalScrollBarEnabled = false
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.setPadding(dp(6), dp(6), dp(6), dp(6))
        fun topChip(label: String, action: () -> Unit): TextView {
            val c = chip(label, onClick = action)
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(dp(3), 0, dp(3), 0)
            top.addView(c, lp)
            return c
        }
        modeChip = topChip("Editor 2D") { toggleMode() }
        topChip("Novo") { confirmNew() }
        topChip("Importar") { pickImage() }
        topChip("Salvar PNG") { createDocument("image/png", "skin.png", REQ_PNG) }
        topChip("Exportar .mcpack") {
            createDocument("application/octet-stream", "MinhaSkin.mcpack", REQ_PACK)
        }
        undoChip = topChip("Desfazer") {
            doc.undo()
            updateUndoUi()
            refreshViews()
        }
        redoChip = topChip("Refazer") {
            doc.redo()
            updateUndoUi()
            refreshViews()
        }
        topScroll.addView(top)
        root.addView(topScroll)

        val stage = FrameLayout(this)
        stage.addView(
            skinView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        stage.addView(
            editor2d,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        root.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // painel de baixo
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(Color.rgb(37, 37, 43))
        panel.setPadding(dp(8), dp(8), dp(8), dp(8))

        // linha do editor 2D: toggle da camada 2 + partes do corpo
        partScroll = HorizontalScrollView(this)
        partScroll.isHorizontalScrollBarEnabled = false
        partScroll.visibility = View.GONE
        val partBar = LinearLayout(this)
        partBar.orientation = LinearLayout.HORIZONTAL
        fun addPartChip(v: TextView) {
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(dp(3), 0, dp(3), 0)
            partBar.addView(v, lp)
        }
        layerToggle = chip("Camada 2: OFF", 12f, 12) { selectLayer(!skinView.activeOverlay) }
        addPartChip(layerToggle)
        val allChip = chip("Tudo", 12f, 12) { selectPart(null) }
        partChips[""] = allChip
        addPartChip(allChip)
        for (name in Geometry.PART_NAMES) {
            val c = chip(name, 12f, 12) { selectPart(name) }
            partChips[name] = c
            addPartChip(c)
        }
        partScroll.addView(partBar)
        val partLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        partLp.bottomMargin = dp(6)
        panel.addView(partScroll, partLp)

        val layerRow = LinearLayout(this)
        layerRow.orientation = LinearLayout.HORIZONTAL
        layer1 = chip("Camada 1", 12f, 4) { selectLayer(false) }
        layer2 = chip("Camada 2", 12f, 4) { selectLayer(true) }
        eyeChip = chip("Ver camada 2", 12f, 4) { toggleEye() }
        slimChip = chip("Braço fino", 12f, 4) { toggleSlim() }
        addWeighted(layerRow, layer1)
        addWeighted(layerRow, layer2)
        addWeighted(layerRow, eyeChip)
        addWeighted(layerRow, slimChip)
        panel.addView(layerRow)

        val toolRow = LinearLayout(this)
        toolRow.orientation = LinearLayout.HORIZONTAL
        val toolLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        toolLp.topMargin = dp(6)
        val tools = listOf(
            Tool.PENCIL to "Lápis",
            Tool.ERASER to "Borracha",
            Tool.FILL to "Balde",
            Tool.PICKER to "Pegar cor",
            Tool.ROTATE to "Girar"
        )
        for ((tool, label) in tools) {
            val c = chip(label, 12f, 2) { setTool(tool) }
            toolChips[tool] = c
            addWeighted(toolRow, c)
        }
        panel.addView(toolRow, toolLp)

        val colorRow = LinearLayout(this)
        colorRow.orientation = LinearLayout.HORIZONTAL
        colorRow.gravity = Gravity.CENTER_VERTICAL
        swatch = View(this)
        swatch.setOnClickListener { showColorDialog() }
        colorRow.addView(swatch, LinearLayout.LayoutParams(dp(44), dp(44)))

        val palScroll = HorizontalScrollView(this)
        palScroll.isHorizontalScrollBarEnabled = false
        val pal = LinearLayout(this)
        pal.orientation = LinearLayout.HORIZONTAL
        val palette = intArrayOf(
            0xFFFFFF, 0x000000, 0x7F7F7F, 0xC8C8C8,
            0xE53935, 0xFB8C00, 0xFDD835, 0x43A047,
            0x00ACC1, 0x1E88E5, 0x5E35B1, 0xD81B60,
            0x4E342E, 0x8D5524, 0xC68642, 0xF1C27D, 0xFFDBAC
        )
        for (c in palette) {
            val color = (0xFF shl 24) or c
            val v = View(this)
            v.background = swatchDrawable(color)
            v.setOnClickListener { setColor(color) }
            val lp = LinearLayout.LayoutParams(dp(36), dp(36))
            lp.setMargins(dp(4), 0, dp(4), 0)
            pal.addView(v, lp)
        }
        palScroll.addView(pal)
        val palLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        palLp.leftMargin = dp(8)
        colorRow.addView(palScroll, palLp)
        val colorLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        colorLp.topMargin = dp(8)
        panel.addView(colorRow, colorLp)

        root.addView(
            panel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        setContentView(root)

        selectLayer(false)
        selectPart(null)
        styleChip(modeChip, false)
        setTool(Tool.PENCIL)
        setColor(skinView.color)
        styleChip(eyeChip, true)
        styleChip(slimChip, doc.slim)
        updateUndoUi()
    }

    override fun onPause() {
        super.onPause()
        skinView.onPause()
    }

    override fun onResume() {
        super.onResume()
        skinView.onResume()
    }

    // ---------- estado ----------

    private fun setTool(t: Tool) {
        skinView.tool = t
        editor2d.tool = t
        for ((k, v) in toolChips) styleChip(v, k == t)
    }

    private fun setColor(c: Int) {
        skinView.color = c
        editor2d.color = c
        swatch.background = swatchDrawable(c)
    }

    private fun refreshViews(refit: Boolean = false) {
        skinView.requestRender()
        if (refit) editor2d.refit() else editor2d.invalidate()
    }

    private fun selectLayer(overlay: Boolean) {
        skinView.activeOverlay = overlay
        editor2d.activeOverlay = overlay
        if (overlay) {
            skinView.showOverlay = true
            styleChip(eyeChip, true)
        }
        styleChip(layer1, !overlay)
        styleChip(layer2, overlay)
        layerToggle.text = if (overlay) "Camada 2: ON" else "Camada 2: OFF"
        styleChip(layerToggle, overlay)
        refreshViews()
    }

    private fun selectPart(name: String?) {
        editor2d.partFilter = name
        for ((k, v) in partChips) styleChip(v, k == (name ?: ""))
    }

    private fun toggleMode() {
        is2D = !is2D
        skinView.visibility = if (is2D) View.GONE else View.VISIBLE
        editor2d.visibility = if (is2D) View.VISIBLE else View.GONE
        partScroll.visibility = if (is2D) View.VISIBLE else View.GONE
        modeChip.text = if (is2D) "Ver 3D" else "Editor 2D"
        styleChip(modeChip, is2D)
        toolChips[Tool.ROTATE]?.text = if (is2D) "Mover" else "Girar"
        if (is2D) editor2d.refit() else skinView.requestRender()
    }

    private fun toggleEye() {
        val show = !skinView.showOverlay
        skinView.showOverlay = show
        styleChip(eyeChip, show)
        if (!show && skinView.activeOverlay) selectLayer(false)
        refreshViews()
    }

    private fun toggleSlim() {
        doc.setSlim(!doc.slim)
        styleChip(slimChip, doc.slim)
        refreshViews(true)
    }

    private fun updateUndoUi() {
        undoChip.alpha = if (doc.canUndo) 1f else 0.4f
        redoChip.alpha = if (doc.canRedo) 1f else 0.4f
    }

    private fun confirmNew() {
        AlertDialog.Builder(this)
            .setTitle("Nova skin")
            .setMessage("Isso troca a skin atual por uma nova. Dá para desfazer.")
            .setPositiveButton("Criar") { _, _ ->
                doc.newSkin()
                updateUndoUi()
                refreshViews()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- cor ----------

    private fun showColorDialog() {
        val cur = skinView.color
        val rgb = intArrayOf(Color.red(cur), Color.green(cur), Color.blue(cur))
        var updating = false

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(4))

        val preview = View(this)
        preview.background = swatchDrawable(cur)
        box.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

        val hex = EditText(this)
        hex.setSingleLine(true)
        hex.setText(String.format("#%06X", cur and 0xFFFFFF))
        box.addView(hex)

        val bars = ArrayList<SeekBar>()
        val names = listOf("R", "G", "B")

        fun refresh() {
            val c = Color.rgb(rgb[0], rgb[1], rgb[2])
            preview.background = swatchDrawable(c)
        }

        for (i in 0 until 3) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val label = TextView(this)
            label.text = names[i]
            row.addView(label, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT))
            val bar = SeekBar(this)
            bar.max = 255
            bar.progress = rgb[i]
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    rgb[i] = p
                    updating = true
                    hex.setText(String.format("#%02X%02X%02X", rgb[0], rgb[1], rgb[2]))
                    updating = false
                    refresh()
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            bars.add(bar)
            row.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(row)
        }

        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (updating) return
                val txt = s?.toString() ?: return
                if (txt.length != 7) return
                try {
                    val c = Color.parseColor(txt)
                    rgb[0] = Color.red(c)
                    rgb[1] = Color.green(c)
                    rgb[2] = Color.blue(c)
                    for (i in 0 until 3) bars[i].progress = rgb[i]
                    refresh()
                } catch (e: IllegalArgumentException) {
                    // ainda digitando
                }
            }
        })

        AlertDialog.Builder(this)
            .setTitle("Cor")
            .setView(box)
            .setPositiveButton("OK") { _, _ -> setColor(Color.rgb(rgb[0], rgb[1], rgb[2])) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- arquivos ----------

    private fun pickImage() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "image/*"
        startActivityForResult(i, REQ_IMPORT)
    }

    private fun createDocument(mime: String, name: String, req: Int) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = mime
        i.putExtra(Intent.EXTRA_TITLE, name)
        startActivityForResult(i, req)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            when (requestCode) {
                REQ_IMPORT -> importUri(uri)
                REQ_PNG -> {
                    contentResolver.openOutputStream(uri)?.use { doc.writePng(it) }
                    toast("PNG salvo")
                }
                REQ_PACK -> {
                    contentResolver.openOutputStream(uri)?.use { writeMcpack(it) }
                    toast(".mcpack salvo")
                }
            }
        } catch (e: Exception) {
            toast("Erro: " + e.message)
        }
    }

    private fun importUri(uri: android.net.Uri) {
        val opts = BitmapFactory.Options()
        opts.inScaled = false
        opts.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        val bmp = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
        if (bmp == null) {
            toast("Não consegui abrir a imagem")
            return
        }
        if (!doc.importBitmap(bmp)) {
            toast("A skin precisa ser 64x64 ou 64x32")
            return
        }
        styleChip(slimChip, doc.slim)
        updateUndoUi()
        refreshViews(true)
        toast("Skin importada")
    }

    private fun writeMcpack(out: OutputStream) {
        val png = ByteArrayOutputStream()
        doc.writePng(png)
        val geometry = if (doc.slim) "geometry.humanoid.customSlim" else "geometry.humanoid.custom"
        val uuid1 = UUID.randomUUID().toString()
        val uuid2 = UUID.randomUUID().toString()
        val manifest = """{
  "format_version": 1,
  "header": {
    "name": "Minha Skin",
    "uuid": "$uuid1",
    "version": [1, 0, 0]
  },
  "modules": [
    {
      "type": "skin_pack",
      "uuid": "$uuid2",
      "version": [1, 0, 0]
    }
  ]
}"""
        val skins = """{
  "skins": [
    {
      "localization_name": "skin",
      "geometry": "$geometry",
      "texture": "skin.png",
      "type": "free"
    }
  ],
  "serialize_name": "SkinForge",
  "localization_name": "SkinForge"
}"""
        val lang = "skinpack.SkinForge=Minha Skin\nskin.SkinForge.skin=Minha Skin\n"
        val zip = ZipOutputStream(out)
        fun entry(path: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(bytes)
            zip.closeEntry()
        }
        entry("manifest.json", manifest.toByteArray())
        entry("skins.json", skins.toByteArray())
        entry("skin.png", png.toByteArray())
        entry("texts/languages.json", "[\"en_US\"]".toByteArray())
        entry("texts/en_US.lang", lang.toByteArray())
        zip.finish()
        zip.flush()
    }
}
