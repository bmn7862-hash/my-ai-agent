package com.myagent.phoneai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvLogs: TextView
    private lateinit var etApiKey: EditText
    private lateinit var etModel: EditText
    private lateinit var etCommand: EditText

    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val spokenText = matches?.firstOrNull()
                if (!spokenText.isNullOrBlank()) {
                    etCommand.setText(spokenText)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvServiceStatus)
        tvLogs = findViewById(R.id.tvLogs)
        etApiKey = findViewById(R.id.etApiKey)
        etModel = findViewById(R.id.etModel)
        etCommand = findViewById(R.id.etCommand)

        val prefs = getSharedPreferences("agent_prefs", Context.MODE_PRIVATE)
        etApiKey.setText(prefs.getString("api_key", ""))
        etModel.setText(prefs.getString("model", "gemini-3.8-flash"))

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnVoice).setOnClickListener {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "আপনার কমান্ড বলুন...")
            }
            try {
                speechLauncher.launch(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "ভয়েস সার্ভিস পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnRun).setOnClickListener {
            val key = etApiKey.text.toString().trim()
            val model = etModel.text.toString().trim().ifEmpty { "gemini-3.8-flash" }
            val cmd = etCommand.text.toString().trim()

            if (key.isEmpty()) {
                Toast.makeText(this, "আগে Gemini API Key দিন!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (cmd.isEmpty()) {
                Toast.makeText(this, "একটি কমান্ড লিখুন বা বলুন!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            prefs.edit()
                .putString("api_key", key)
                .putString("model", model)
                .apply()

            val service = AgentAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this, "দয়া করে আগে Accessibility Permission চালু করুন!", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }

            tvLogs.text = "কাজ শুরু হচ্ছে...\n"
            service.onLog = { msg ->
                tvLogs.append("• $msg\n")
            }
            service.startTask(key, model, cmd)
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            AgentAccessibilityService.instance?.stopTask()
        }
    }

    override fun onResume() {
        super.onResume()
        val connected = AgentAccessibilityService.instance != null
        tvStatus.text = if (connected) {
            "Accessibility স্ট্যাটাস: চালু আছে (প্রস্তুত ✅)"
        } else {
            "Accessibility স্ট্যাটাস: বন্ধ আছে ❌"
        }
        AgentAccessibilityService.instance?.onLog = { msg ->
            tvLogs.append("• $msg\n")
        }
    }
}