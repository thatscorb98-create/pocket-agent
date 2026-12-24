package com.corbin.pocketagent

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val radioGemini = findViewById<RadioButton>(R.id.radioGemini)
        val radioNvidia = findViewById<RadioButton>(R.id.radioNvidia)
        val geminiKey = findViewById<EditText>(R.id.geminiKey)
        val geminiModel = findViewById<EditText>(R.id.geminiModel)
        val nvidiaKey = findViewById<EditText>(R.id.nvidiaKey)
        val nvidiaModel = findViewById<EditText>(R.id.nvidiaModel)
        val maxSteps = findViewById<EditText>(R.id.maxSteps)

        val s = AppSettings.load(this)
        if (s.provider == "nvidia") radioNvidia.isChecked = true else radioGemini.isChecked = true
        geminiKey.setText(s.geminiKey)
        geminiModel.setText(s.geminiModel)
        nvidiaKey.setText(s.nvidiaKey)
        nvidiaModel.setText(s.nvidiaModel)
        maxSteps.setText(s.maxSteps.toString())

        findViewById<Button>(R.id.saveButton).setOnClickListener {
            val updated = AppSettings(
                provider = if (radioNvidia.isChecked) "nvidia" else "gemini",
                geminiKey = geminiKey.text.toString().trim(),
                geminiModel = geminiModel.text.toString().trim().ifBlank { AppSettings.DEFAULT_GEMINI_MODEL },
                nvidiaKey = nvidiaKey.text.toString().trim(),
                nvidiaModel = nvidiaModel.text.toString().trim().ifBlank { AppSettings.DEFAULT_NVIDIA_MODEL },
                maxSteps = maxSteps.text.toString().toIntOrNull()?.coerceIn(1, 20) ?: 8
            )
            AppSettings.save(this, updated)
            Toast.makeText(this, "Saved on this phone", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
