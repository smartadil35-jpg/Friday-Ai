package com.friday.videostudio

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.util.concurrent.Executors

/** One place to launch each specialist through the shared authenticated FRIDAY session. */
class FridayAgentHubActivity : AppCompatActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var task: EditText
    private lateinit var agent: Spinner
    private lateinit var status: TextView

    private val agents = listOf(
        AgentChoice("Video Generator", "video_generator", "Create an original video with scene-by-scene prompts, exact timing, dialogue, lip-sync cues, thumbnail brief and SEO."),
        AgentChoice("Video Editor", "video_editor", "Plan a practical edit with clip order, trims, captions, transitions, sound, colour and export settings."),
        AgentChoice("Website Developer", "website_developer", "Create responsive website files, SEO, accessibility, tests and deployment instructions. Do not deploy without approval."),
        AgentChoice("Instagram Manager", "instagram_manager", "Prepare Instagram Reels/posts, captions, hashtags, alt text and a posting calendar. Draft only; no publishing."),
        AgentChoice("Facebook Manager", "facebook_manager", "Prepare Facebook Page posts/Reels, captions, hashtags and a calendar. Draft only; no publishing."),
        AgentChoice("X / Twitter Manager", "x_twitter_manager", "Create X posts and threads, content calendars and reply drafts. Publishing requires official X API OAuth and owner approval."),
        AgentChoice("Upwork Freelancer", "upwork_freelancer", "Prepare an honest profile, assess job fit and draft a tailored proposal. Do not submit or message clients."),
        AgentChoice("YouTube Studio", "youtube", "Prepare YouTube ideas, scripts, titles, descriptions, tags, thumbnails and channel strategy."),
        AgentChoice("Trading Education", "trading", "Create safe Hindi/Hinglish trading education. No buy/sell signals or guaranteed returns."),
        AgentChoice("Research Analyst", "research", "Research and compare the requested subject, separating verified facts from assumptions.")
    )

    private data class AgentChoice(val label: String, val id: String, val hint: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FridayAiSession.initialize(applicationContext)
        title = "FRIDAY Agent Hub"
        window.statusBarColor = Color.rgb(9, 3, 15)
        window.navigationBarColor = Color.rgb(9, 3, 15)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 28)
            setBackgroundColor(Color.rgb(9, 3, 15))
        }
        root.addView(TextView(this).apply {
            text = "FRIDAY  /  SPECIALIST AGENT HUB"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "One owner login • ten specialist routes • external actions remain approval-gated"
            textSize = 12f
            setTextColor(Color.rgb(220, 190, 220))
            setPadding(0, 6, 0, 12)
        })

        agent = Spinner(this).apply {
            adapter = ArrayAdapter(this@FridayAgentHubActivity,
                android.R.layout.simple_spinner_dropdown_item, agents.map { it.label })
        }
        root.addView(TextView(this).apply { text = "CHOOSE SPECIALIST"; setTextColor(Color.rgb(255, 95, 220)) })
        root.addView(agent)

        task = EditText(this).apply {
            hint = "FRIDAY ko apna task batao…"
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP
            textSize = 14f
            setTextColor(Color.rgb(220, 190, 220))
            setPadding(12, 12, 12, 12)
        }
        root.addView(task, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })
        root.addView(TextView(this).apply {
            text = "External account actions, posting, proposals, messages, purchases and deployment are never reported as complete without an authorized integration and confirmation."
            textSize = 11f
            setTextColor(Color.rgb(220, 190, 220))
            setPadding(0, 10, 0, 10)
        })
        val run = Button(this).apply {
            text = "Run selected FRIDAY agent"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                colors = intArrayOf(Color.rgb(145, 16, 125), Color.rgb(45, 7, 55))
                cornerRadius = 18f
                setStroke(1, Color.rgb(255, 55, 210))
            }
            setOnClickListener { runAgent() }
        }
        root.addView(run)
        status = TextView(this).apply {
            text = if (FridayAiSession.isReady()) "OWNER SESSION: CONNECTED" else "OWNER SESSION: SIGN IN THROUGH AI BRAIN"
            textSize = 12f
            setTextColor(Color.rgb(0, 105, 140))
            setPadding(0, 14, 0, 8)
        }
        root.addView(status)
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        agent.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                task.hint = agents[position].hint
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        val requestedAgentId = intent.getStringExtra("agent_id")
        val requestedIndex = agents.indexOfFirst { it.id == requestedAgentId }
        if (requestedIndex >= 0) agent.setSelection(requestedIndex)
        task.setText(intent.getStringExtra("task").orEmpty())
    }

    private fun runAgent() {
        val selected = agents.getOrNull(agent.selectedItemPosition) ?: return
        val brief = task.text.toString().trim()
        if (brief.length < 8) {
            Toast.makeText(this, "Task thoda detail mein likho.", Toast.LENGTH_LONG).show()
            return
        }
        if (!FridayAiSession.isReady()) {
            AlertDialog.Builder(this).setTitle("FRIDAY owner login required")
                .setMessage("AI Brain mein ek baar sign in karo. Sab agents wahi single login use karte hain.")
                .setPositiveButton("Open AI Brain") { _, _ -> FridayBrain.show(this) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        status.text = selected.label + " is working…"
        worker.execute {
            try {
                val response = FridayAiSession.postBlocking("/chat",
                    JSONObject().put("agent", selected.id).put("message", brief))
                val answer = response.optString("reply", "FRIDAY returned an empty response.")
                runOnUiThread {
                    status.text = selected.label + " • response ready"
                    val view = TextView(this).apply {
                        text = answer
                        textSize = 14f
                        setTextColor(Color.DKGRAY)
                        setPadding(28, 20, 28, 20)
                        setTextIsSelectable(true)
                    }
                    AlertDialog.Builder(this).setTitle("FRIDAY • " + selected.label)
                        .setView(ScrollView(this).apply { addView(view) })
                        .setNegativeButton("Close", null)
                        .setPositiveButton("Copy") { _, _ ->
                            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("FRIDAY agent output", answer))
                            Toast.makeText(this, "Copied.", Toast.LENGTH_SHORT).show()
                        }.show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = "Agent failed"
                    AlertDialog.Builder(this).setTitle("FRIDAY agent error")
                        .setMessage(error.message ?: "Connection or server error")
                        .setPositiveButton("OK", null).show()
                }
            }
        }
    }
}
