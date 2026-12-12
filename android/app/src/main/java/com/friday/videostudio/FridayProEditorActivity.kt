package com.friday.videostudio

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class FridayProEditorActivity : AppCompatActivity() {
    private val clips = mutableListOf<Uri>()
    private var audioUri: Uri? = null
    private val worker = Executors.newSingleThreadExecutor()
    private var transformer: Transformer? = null
    private lateinit var rows: LinearLayout
    private lateinit var status: TextView
    private lateinit var trimStart: EditText
    private lateinit var trimEnd: EditText
    private lateinit var purpose: EditText
    private lateinit var titleText: EditText
    private lateinit var watermark: EditText
    private lateinit var aspect: Spinner
    private lateinit var resolution: Spinner
    private lateinit var rotation: Spinner
    private lateinit var colour: Spinner
    private lateinit var mute: Switch
    private lateinit var useAudio: Switch
    private lateinit var progress: ProgressBar

    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        picked.forEach { uri ->
            runCatching { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            if (!clips.contains(uri)) clips.add(uri)
        }
        refreshRows()
    }
    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            audioUri = uri
            useAudio.isChecked = true
            status.text = "Music / voiceover selected."
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun field(h: String, value: String = "") = EditText(this).apply {
        hint = h; setText(value); textSize = 14f; setTextColor(Color.DKGRAY)
    }
    private fun button(textValue: String, action: () -> Unit) = Button(this).apply {
        text = textValue; isAllCaps = false; setOnClickListener { action() }
    }
    private fun section(parent: LinearLayout, name: String) {
        parent.addView(TextView(this).apply {
            text = name; textSize = 13f; setTextColor(Color.rgb(0, 105, 140)); setPadding(0, dp(8), 0, dp(4))
        })
    }
    private fun panel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(12))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadius = dp(16).toFloat(); setStroke(dp(1), Color.rgb(195, 218, 229))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FridayAiSession.initialize(applicationContext)
        title = "FRIDAY Pro Editor"
        window.statusBarColor = Color.rgb(4, 22, 39)
        window.navigationBarColor = Color.rgb(4, 22, 39)
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(28))
            setBackgroundColor(Color.rgb(239, 246, 250))
        }
        root.addView(TextView(this).apply {
            text = "FRIDAY  /  PRO VIDEO EDITOR"; textSize = 21f
            typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(4, 44, 69))
        })
        root.addView(TextView(this).apply {
            text = "Multi-clip • reorder • trim • crop • rotate • colour • title • watermark • audio • export"
            textSize = 12f; setTextColor(Color.DKGRAY)
        })

        val project = panel()
        section(project, "CONTENT TYPE / PURPOSE")
        purpose = field("Gaming, vlog, tutorial, ad, travel, podcast, story…")
        project.addView(purpose)
        section(project, "TITLE OVERLAY")
        titleText = field("Optional video title")
        project.addView(titleText)
        section(project, "CREATOR WATERMARK")
        watermark = field("Optional channel / brand")
        project.addView(watermark)
        root.addView(project)

        val timeline = panel()
        section(timeline, "TIMELINE / CLIP ORDER")
        status = TextView(this).apply { text = "No clips selected."; setTextColor(Color.DKGRAY) }
        timeline.addView(status)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        timeline.addView(rows)
        timeline.addView(button("＋ Add multiple video clips") { videoPicker.launch(arrayOf("video/*")) })
        timeline.addView(button("＋ Add music / voiceover track") { audioPicker.launch(arrayOf("audio/*")) })
        root.addView(timeline)

        val edits = panel()
        section(edits, "TRIM WINDOW (APPLIED TO EACH CLIP)")
        trimStart = field("Start seconds", "0").apply { inputType = 2 }
        trimEnd = field("End seconds (blank = full clip)").apply { inputType = 2 }
        edits.addView(trimStart); edits.addView(trimEnd)
        section(edits, "ASPECT / CROP")
        aspect = Spinner(this).apply { adapter = ArrayAdapter(this@FridayProEditorActivity,
            android.R.layout.simple_spinner_dropdown_item, listOf("Original", "Shorts / Reels 9:16", "YouTube 16:9", "Square 1:1", "Feed 4:5")) }
        edits.addView(aspect)
        section(edits, "EXPORT RESOLUTION")
        resolution = Spinner(this).apply { adapter = ArrayAdapter(this@FridayProEditorActivity,
            android.R.layout.simple_spinner_dropdown_item, listOf("Source", "1080p", "720p", "480p")); setSelection(1) }
        edits.addView(resolution)
        section(edits, "ROTATION")
        rotation = Spinner(this).apply { adapter = ArrayAdapter(this@FridayProEditorActivity,
            android.R.layout.simple_spinner_dropdown_item, listOf("0°", "90°", "180°", "270°")) }
        edits.addView(rotation)
        section(edits, "COLOUR LOOK")
        colour = Spinner(this).apply { adapter = ArrayAdapter(this@FridayProEditorActivity,
            android.R.layout.simple_spinner_dropdown_item, listOf("Original", "Warm", "Cool")) }
        edits.addView(colour)
        mute = Switch(this).apply { text = "Mute original clip audio" }
        useAudio = Switch(this).apply { text = "Mix selected music / voiceover" }
        edits.addView(mute); edits.addView(useAudio)
        root.addView(edits)

        val ai = panel()
        section(ai, "AI EDIT DIRECTOR")
        ai.addView(TextView(this).apply {
            text = "FRIDAY prepares a genre-aware edit plan. It does not pretend to analyse footage it cannot inspect."
            textSize = 12f; setTextColor(Color.DKGRAY)
        })
        ai.addView(button("✦ Ask FRIDAY for an advanced edit plan") { requestEditPlan() })
        root.addView(ai)
        progress = ProgressBar(this).apply { visibility = android.view.View.GONE; isIndeterminate = true }
        root.addView(progress)
        root.addView(button("▶ Export MP4 to Movies / FRIDAY") { exportProject() })
        root.addView(TextView(this).apply {
            text = "This first Pro release supports clip assembly, global trim, crop, rotation, colour tint, static title/watermark and optional separate audio. Animated captions, keyframes, speed ramps, noise reduction and multi-track overlays need later upgrades. Export speed depends on the phone, codec and storage."
            textSize = 11f; setTextColor(Color.DKGRAY); setPadding(0, dp(12), 0, 0)
        })
        scroll.addView(root)
        setContentView(scroll)
        refreshRows()
    }

    private fun refreshRows() {
        rows.removeAllViews()
        clips.forEachIndexed { index, uri ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply {
                text = (index + 1).toString() + ". " + (uri.lastPathSegment ?: "Video").takeLast(24)
                setTextColor(Color.DKGRAY); textSize = 11f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(button("↑") { if (index > 0) { val item = clips.removeAt(index); clips.add(index - 1, item); refreshRows() } })
            row.addView(button("↓") { if (index < clips.lastIndex) { val item = clips.removeAt(index); clips.add(index + 1, item); refreshRows() } })
            row.addView(button("×") { clips.removeAt(index); refreshRows() })
            rows.addView(row)
        }
        status.text = clips.size.toString() + " clip(s) • listed order is export order."
    }

    private fun durationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally { runCatching { retriever.release() } }
    }

    private fun requestEditPlan() {
        if (clips.isEmpty()) { status.text = "Pehle clips select karo."; return }
        if (!FridayAiSession.isReady()) {
            android.app.AlertDialog.Builder(this).setTitle("FRIDAY login required")
                .setMessage("AI Brain mein ek baar owner login karo.").setPositiveButton("OK", null).show()
            return
        }
        val prompt = "Act as a senior multi-genre video editor. Prepare a detailed edit decision plan. " +
            "Content type: " + purpose.text + ". Clips: " + clips.size +
            ". Aspect: " + aspect.selectedItem + ". Resolution: " + resolution.selectedItem +
            ". Title: " + titleText.text + ". Watermark: " + watermark.text +
            ". Include hook, ordered timeline and cut rationale, pacing, B-roll/inserts, transitions, reframing and safe areas, " +
            "subtitle style, title cards, voiceover, dialogue/music/SFX balance, colour intent, thumbnail, export checklist and QA. " +
            "Adapt to gaming, vlog, tutorial, ads, travel, podcast, documentary, education or any niche. " +
            "Do not claim to have viewed the video or applied any edits. Flag separate assets/effects needed."
        progress.visibility = android.view.View.VISIBLE
        worker.execute {
            try {
                val response = FridayAiSession.postBlocking("/chat",
                    org.json.JSONObject().put("agent", "video_editor").put("message", prompt))
                val textResult = response.optString("reply", "No edit plan returned.")
                runOnUiThread {
                    progress.visibility = android.view.View.GONE
                    android.app.AlertDialog.Builder(this).setTitle("FRIDAY AI Edit Plan")
                        .setMessage(textResult.take(12000)).setPositiveButton("OK", null).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    progress.visibility = android.view.View.GONE
                    android.app.AlertDialog.Builder(this).setTitle("AI plan failed")
                        .setMessage(error.message ?: "Session/network error").setPositiveButton("OK", null).show()
                }
            }
        }
    }

    private fun titleOverlay(title: String, brand: String): BitmapOverlay? {
        if (title.isBlank() && brand.isBlank()) return null
        val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8000000.toInt() }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 54f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            setShadowLayer(4f, 2f, 2f, Color.BLACK)
        }
        if (title.isNotBlank()) {
            canvas.drawRoundRect(RectF(42f, 72f, 1038f, 238f), 24f, 24f, box)
            canvas.drawText(title.take(34), 74f, 176f, text)
        }
        if (brand.isNotBlank()) {
            text.textSize = 38f
            val safe = brand.take(26)
            val width = text.measureText(safe)
            canvas.drawRoundRect(RectF(1038f - width - 44f, 1790f, 1038f, 1880f), 18f, 18f, box)
            canvas.drawText(safe, 1015f - width, 1850f, text)
        }
        return BitmapOverlay.createStaticBitmapOverlay(bitmap)
    }

    private fun exportProject() {
        if (clips.isEmpty()) { status.text = "Pehle clips select karo."; return }
        if (useAudio.isChecked && audioUri == null) { status.text = "Music / voiceover select karo."; return }
        val selectedClips = clips.toList()
        val music = if (useAudio.isChecked) audioUri else null
        val startSeconds = trimStart.text.toString().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val endSeconds = trimEnd.text.toString().toLongOrNull()?.takeIf { it > 0L }
        val degrees = listOf(0f, 90f, 180f, 270f)[rotation.selectedItemPosition]
        val aspectIndex = aspect.selectedItemPosition
        val outputHeight = when (resolution.selectedItemPosition) { 1 -> 1080; 2 -> 720; 3 -> 480; else -> 0 }
        val lookIndex = colour.selectedItemPosition
        val removeAudio = mute.isChecked
        val title = titleText.text.toString().trim()
        val brand = watermark.text.toString().trim()
        val output = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir,
            "friday_pro_" + System.currentTimeMillis() + ".mp4")
        progress.visibility = android.view.View.VISIBLE
        status.text = "Preparing export… keep FRIDAY open."
        worker.execute {
            try {
                var fullDuration = 0L
                val editedItems = selectedClips.map { uri ->
                    val duration = durationMs(uri)
                    require(duration > 0L) { "A clip has no readable duration." }
                    val start = (startSeconds * 1000L).coerceAtMost(duration - 1L)
                    val end = minOf(endSeconds?.times(1000L) ?: duration, duration)
                    require(end > start) { "Trim end must be greater than trim start for every selected clip." }
                    fullDuration += end - start
                    val media = MediaItem.Builder().setUri(uri).setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
                    ).build()
                    val effects = mutableListOf<androidx.media3.common.Effect>()
                    if (degrees != 0f) effects.add(ScaleAndRotateTransformation.Builder().setRotationDegrees(degrees).build())
                    val ratio = when (aspectIndex) { 1 -> 9f/16f; 2 -> 16f/9f; 3 -> 1f; 4 -> 4f/5f; else -> null }
                    if (ratio != null) effects.add(Presentation.createForAspectRatio(ratio, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
                    if (outputHeight > 0) effects.add(Presentation.createForHeight(outputHeight))
                    if (lookIndex == 1) effects.add(RgbAdjustment.Builder().setRedScale(1.08f).setBlueScale(0.92f).build())
                    if (lookIndex == 2) effects.add(RgbAdjustment.Builder().setRedScale(0.92f).setBlueScale(1.08f).build())
                    titleOverlay(title, brand)?.let { effects.add(OverlayEffect(listOf(it))) }
                    val builder = EditedMediaItem.Builder(media).setRemoveAudio(removeAudio)
                    if (effects.isNotEmpty()) builder.setEffects(Effects(emptyList(), effects))
                    builder.build()
                }
                val sequences = mutableListOf(EditedMediaItemSequence.withAudioAndVideoFrom(editedItems))
                if (music != null) {
                    val duration = durationMs(music)
                    require(duration > 0L) { "Music / voiceover duration could not be read." }
                    val audioItem = EditedMediaItem.Builder(MediaItem.Builder().setUri(music)
                        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(0L).setEndPositionMs(minOf(duration, fullDuration)).build()).build()).build()
                    sequences.add(EditedMediaItemSequence.withAudioFrom(listOf(audioItem)))
                }
                val composition = Composition.Builder(sequences).build()
                runOnUiThread {
                    transformer = Transformer.Builder(this).addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { saveExport(output) }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            output.delete(); progress.visibility = android.view.View.GONE
                            status.text = "Export failed: " + (exportException.message ?: "Media3 error")
                        }
                    }).build()
                    transformer?.start(composition, output.absolutePath)
                    status.text = "Rendering " + selectedClips.size + " clips…"
                }
            } catch (error: Exception) {
                output.delete()
                runOnUiThread {
                    progress.visibility = android.view.View.GONE
                    status.text = "Export setup failed: " + (error.message ?: "Unknown error")
                }
            }
        }
    }

    private fun saveExport(file: File) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "FRIDAY_PRO_" + System.currentTimeMillis() + ".mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/FRIDAY")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Gallery destination unavailable.")
            try {
                contentResolver.openOutputStream(uri)?.use { out -> FileInputStream(file).use { input -> input.copyTo(out, 1024 * 1024) } }
                    ?: throw IllegalStateException("Gallery output unavailable.")
                if (Build.VERSION.SDK_INT >= 29) contentResolver.update(uri,
                    ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                file.delete(); progress.visibility = android.view.View.GONE
                status.text = "Export complete • saved to Movies / FRIDAY."
            } catch (error: Exception) { contentResolver.delete(uri, null, null); throw error }
        } catch (error: Exception) {
            file.delete(); progress.visibility = android.view.View.GONE
            status.text = "Gallery save failed: " + (error.message ?: "Unknown error")
        }
    }
}
