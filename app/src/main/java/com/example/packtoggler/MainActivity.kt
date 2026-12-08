package com.example.packtoggler

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku

data class Pack(val uuid: String, val name: String, val version: List<Int>, var on: Boolean)

/** Chạy lệnh shell với quyền Shizuku (uid shell). */
object Sh {
    fun run(cmd: String): String {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        return out
    }

    fun write(path: String, text: String) {
        val b64 = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)
        run("echo '$b64' | base64 -d > '$path'")
    }
}

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private var mcPkg = ""
    private var base = ""
    private var worldDir = ""
    private var packs = mutableListOf<Pack>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val frame = FrameLayout(this)
        val bg = ImageView(this).apply {
            setImageResource(R.drawable.bg)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val scrim = android.view.View(this).apply { setBackgroundColor(Color.parseColor("#99000000")) }
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 80, 40, 40)
        }
        scroll.addView(root)
        val lp = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        frame.addView(bg, lp)
        frame.addView(scrim, lp)
        frame.addView(scroll, lp)
        setContentView(frame)

        Shizuku.addRequestPermissionResultListener { _, result ->
            if (result == PackageManager.PERMISSION_GRANTED) showWorlds()
        }
        start()
    }

    private fun start() {
        root.removeAllViews()
        if (!Shizuku.pingBinder()) {
            text("Shizuku chưa chạy. Mở app Shizuku và khởi động nó trước.", bold = true)
            button("Thử lại") { start() }
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(0)
            text("Hãy cấp quyền Shizuku cho app.")
            return
        }
        showWorlds()
    }

    /** Tự dò bản Minecraft đang cài và thư mục com.mojang của nó. */
    private fun detectMinecraft(): Boolean {
        val pkgs = Sh.run("pm list packages").lines()
            .map { it.removePrefix("package:").trim() }
            .filter { it.contains("minecraft", true) || it.contains("mojang", true) }
        for (p in pkgs) {
            val candidates = listOf(
                "/storage/emulated/0/Android/data/$p/files/games/com.mojang",
                "/storage/emulated/0/games/com.mojang"
            )
            for (c in candidates) {
                val ok = Sh.run("ls '$c/minecraftWorlds' 2>/dev/null").isNotBlank()
                if (ok) { mcPkg = p; base = c; return true }
            }
        }
        if (pkgs.isNotEmpty()) mcPkg = pkgs[0]
        return false
    }

    private fun showWorlds(): Unit = runOnUiThread {
        root.removeAllViews()
        text("Chọn map", bold = true, size = 22f)
        Thread {
            val found = detectMinecraft()
            val dirs = if (found) Sh.run("ls '$base/minecraftWorlds'").lines().filter { it.isNotBlank() } else emptyList()
            val names = dirs.map { d ->
                d to Sh.run("cat '$base/minecraftWorlds/$d/levelname.txt'").trim().ifEmpty { d }
            }
            runOnUiThread {
                if (!found) {
                    text("Không thấy map nào. Gói Minecraft tìm được: ${mcPkg.ifEmpty { "không có" }}. Hãy tạo một map trong game rồi thử lại.")
                    button("Thử lại") { showWorlds() }
                } else {
                    text("Bản game: $mcPkg", size = 12f)
                    names.forEach { (d, n) -> button(n) { openWorld(d) } }
                }
            }
        }.start()
    }

    private fun openWorld(dir: String) {
        worldDir = "$base/minecraftWorlds/$dir"
        root.removeAllViews()
        text("Đang đọc pack…")
        Thread {
            val enabled = readEnabled("$worldDir/world_behavior_packs.json")
            val list = mutableListOf<Pack>()
            val names = Sh.run("ls '$base/behavior_packs'").lines().filter { it.isNotBlank() }
            for (n in names) {
                val raw = Sh.run("cat '$base/behavior_packs/$n/manifest.json'")
                try {
                    val h = JSONObject(raw).getJSONObject("header")
                    val v = h.getJSONArray("version")
                    val uuid = h.getString("uuid")
                    list.add(Pack(uuid, h.optString("name", n), listOf(v.getInt(0), v.getInt(1), v.getInt(2)), uuid in enabled))
                } catch (_: Exception) { /* bỏ qua manifest lỗi */ }
            }
            packs = list
            runOnUiThread { showPacks() }
        }.start()
    }

    private fun readEnabled(path: String): Set<String> = try {
        val arr = JSONArray(Sh.run("cat '$path'"))
        (0 until arr.length()).map { arr.getJSONObject(it).getString("pack_id") }.toSet()
    } catch (_: Exception) { emptySet() }

    private fun showPacks() {
        root.removeAllViews()
        text("Behavior pack", bold = true, size = 22f)
        if (packs.isEmpty()) text("Chưa có behavior pack nào trong game. Hãy nhập addon vào Minecraft trước.")
        packs.forEach { p ->
            root.addView(Switch(this).apply {
                text = p.name
                setTextColor(Color.WHITE)
                textSize = 16f
                isChecked = p.on
                setOnCheckedChangeListener { _, c -> p.on = c }
                setPadding(0, 24, 0, 24)
            })
        }
        button("Áp dụng và mở lại Minecraft") { apply() }
        button("Quay lại") { showWorlds() }
        status = text("")
    }

    private fun apply() {
        val arr = JSONArray()
        packs.filter { it.on }.forEach {
            arr.put(JSONObject().put("pack_id", it.uuid).put("version", JSONArray(it.version)))
        }
        Thread {
            Sh.write("$worldDir/world_behavior_packs.json", arr.toString())
            Sh.run("am force-stop $mcPkg; sleep 1; monkey -p $mcPkg -c android.intent.category.LAUNCHER 1")
            runOnUiThread { status.text = "Đã ghi ${arr.length()} pack. Vào lại map để dùng." }
        }.start()
    }

    private fun text(s: String, bold: Boolean = false, size: Float = 15f) = TextView(this).apply {
        text = s; textSize = size
        setTextColor(Color.WHITE)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, 16, 0, 16)
        root.addView(this)
    }

    private fun button(s: String, onClick: () -> Unit) {
        root.addView(Button(this).apply {
            text = s; gravity = Gravity.CENTER
            setOnClickListener { onClick() }
        })
    }
}
