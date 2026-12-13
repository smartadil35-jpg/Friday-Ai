package com.friday.videostudio

import android.app.AlertDialog
import android.content.Context
import android.widget.*
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * AI edit director: turns a creator brief into a structured, reusable edit decision list.
 * Rendering remains in the native Media3 editor; this assistant never claims to have rendered.
 */
object FridayEditorAgent {
    private val worker = Executors.newSingleThreadExecutor()

    fun show(context: Context, initialBrief: String? = null) {
        FridayAiSession.initialize(context)
        val prefs = context.getSharedPreferences("friday_editor", Context.MODE_PRIVATE)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 12, 32, 8)
        }
        val brief = EditText(context).apply {
            hint = "Video ka goal, topic, raw footage aur desired changes likho…"
            minLines = 3
            maxLines = 6
            textSize = 14f
            setText(initialBrief?.takeIf { it.isNotBlank() } ?: prefs.getString("last_brief", ""))
        }
        val genre = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("Auto detect", "Gaming", "Vlog / travel", "Kids animation", "Talking head / podcast",
                    "Product / ad", "Tutorial / education", "Finance / business", "Music / montage", "Cinematic / story"))
            setSelection(prefs.getInt("genre", 0).coerceIn(0, 9))
        }
        val platform = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("YouTube Shorts 9:16", "YouTube long 16:9", "Instagram Reels 9:16",
                    "Facebook 4:5", "Square 1:1", "Landscape 21:9"))
        }
        val pace = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("Balanced", "Fast / high energy", "Cinematic / slow", "Educational / clear", "Kids / playful"))
        }
        layout.addView(TextView(context).apply { text = "EDIT BRIEF" }); layout.addView(brief)
        layout.addView(TextView(context).apply { text = "CONTENT TYPE" }); layout.addView(genre)
        layout.addView(TextView(context).apply { text = "PLATFORM / FRAME" }); layout.addView(platform)
        layout.addView(TextView(context).apply { text = "EDITING RHYTHM" }); layout.addView(pace)

        val dialog = AlertDialog.Builder(context)
            .setTitle("FRIDAY • AI Editor Director")
            .setMessage("Creates an edit decision list, not a rendered video. Select a source video in Video Studio to apply supported native edits.")
            .setView(ScrollView(context).apply { addView(layout) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Build edit plan", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val task = brief.text.toString().trim()
                if (task.length < 12) {
                    Toast.makeText(context, "Thoda detail mein edit brief likho.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (!FridayAiSession.isReady()) {
                    AlertDialog.Builder(context).setTitle("FRIDAY login required")
                        .setMessage("AI Brain mein owner login karo; Editor wahi shared session use karta hai.")
                        .setPositiveButton("Open AI Brain") { _, _ -> FridayBrain.show(context) }
                        .setNegativeButton("Cancel", null).show()
                    return@setOnClickListener
                }
                val selectedGenre = genre.selectedItem.toString()
                val selectedPlatform = platform.selectedItem.toString()
                val selectedPace = pace.selectedItem.toString()
                prefs.edit().putString("last_brief", task).putInt("genre", genre.selectedItemPosition).apply()
                dialog.dismiss()
                val progress = AlertDialog.Builder(context).setTitle("FRIDAY is directing the edit")
                    .setMessage("Shot order, pacing, captions, sound and quality plan ban raha hai…")
                    .setCancelable(false).create()
                progress.show()
                worker.execute {
                    try {
                        val prompt = """
                            You are FRIDAY's senior multi-genre video editor and post-production director.
                            Create a practical edit decision list for this creator brief:
                            $task

                            Genre: $selectedGenre
                            Target: $selectedPlatform
                            Rhythm: $selectedPace

                            Make the plan reusable for future content, not locked to one niche.
                            Return concise, valid JSON only with:
                            project_title, creative_direction, target_aspect_ratio, target_resolution,
                            estimated_duration_seconds, hook, timeline (array of objects with
                            start_seconds, end_seconds, source_instruction, shot_type, framing,
                            action, transition_to_next, caption_text, audio_instruction),
                            voiceover_script, caption_style, music_mood, sound_effects (array),
                            color_grade, b_roll_and_graphics (array), thumbnail_concept,
                            export_settings, quality_checks (array), editor_actions (array).
                            Never invent footage or claim an edit has been rendered. If source clip
                            timestamps are unknown, mark them as suggestions and ask the human to
                            match them against the footage. Keep dialogue original and rights-safe.
                            For spoken dialogue, include timing and require accurate natural lip-sync
                            only where a supported lip-sync provider is actually used.
                            Respect platform safe areas, readable captions, clean audio, continuity,
                            pacing, and accessibility. Avoid copyrighted music/footage.
                        """.trimIndent()
                        val response = FridayAiSession.postBlocking(
                            "/chat",
                            JSONObject().put("agent", "video_generator").put("message", prompt)
                        )
                        val raw = response.optString("reply").trim()
                        val start = raw.indexOf('{')
                        val end = raw.lastIndexOf('}')
                        val plan = if (start >= 0 && end > start) raw.substring(start, end + 1) else raw
                        prefs.edit().putString("last_edit_plan", plan).apply()
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            val text = TextView(context).apply {
                                this.text = plan
                                textSize = 13f
                                setPadding(28, 20, 28, 20)
                                setTextIsSelectable(true)
                            }
                            AlertDialog.Builder(context).setTitle("FRIDAY • Edit decision list")
                                .setView(ScrollView(context).apply { addView(text) })
                                .setPositiveButton("Close", null)
                                .setNeutralButton("Copy plan") { _, _ ->
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FRIDAY edit plan", plan))
                                    Toast.makeText(context, "Edit plan copied.", Toast.LENGTH_SHORT).show()
                                }.show()
                        }
                    } catch (error: Exception) {
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(context).setTitle("Edit planning failed")
                                .setMessage(error.message ?: "AI request failed")
                                .setPositiveButton("OK", null).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }
}
