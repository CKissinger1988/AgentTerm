package dev.clydevibe.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputFilter
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

/** An explicit independent-key check; never sends to an agent, changes a receipt or applies a patch. */
internal object SignedReviewDialog {
    fun show(activity: Activity, statementFor: (SignedReviewAssertion.Verdict) -> String) {
        val verdicts = SignedReviewAssertion.Verdict.entries
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val picker = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, verdicts.map { it.name })
        }
        body.addView(picker)
        fun statement() = statementFor(verdicts[picker.selectedItemPosition])
        body.addView(Button(activity).apply {
            text = "Copy exact statement for signer"
            setOnClickListener {
                val value = runCatching { statement() }.getOrNull() ?: return@setOnClickListener
                (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("ClydeVibe review assertion", value))
            }
        })
        fun field(title: String, length: Int, multiline: Boolean = false) = EditText(activity).apply {
            hint = title
            isSingleLine = !multiline
            if (multiline) maxLines = 5
            filters = arrayOf(InputFilter.LengthFilter(length))
            isSaveEnabled = false
            body.addView(this)
        }
        val fingerprint = field("Independently trusted key SHA-256", 64)
        val key = field("RSA public key (base64 DER SPKI)", 4096, true)
        val signature = field("Detached signature (base64)", 1024, true)
        val dialog = AlertDialog.Builder(activity).setTitle("Verify signed reviewer assertion")
            .setMessage("Choose the signer's stated verdict, copy the exact statement if needed, and supply the independent trusted key fingerprint. A matching signature authenticates the key holder's assertion only; it does not prove agent independence, review quality, or authorize an operation.")
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton("Close", null).setPositiveButton("Verify", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val exact = runCatching { statement() }.getOrNull() ?: return@setOnClickListener
                val trusted = fingerprint.text.toString().trim()
                val publicKey = key.text.toString()
                val signed = signature.text.toString()
                dialog.dismiss()
                Thread {
                    val verified = runCatching { SignedReviewAssertion.verify(exact, publicKey, trusted, signed) }.getOrDefault(false)
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        val report = TextView(activity).apply {
                            text = "Key fingerprint: $trusted\n\n$exact\n" +
                                if (verified) "Signature matches the supplied independently trusted key. This is advisory signer evidence only."
                                else "Signature, key, fingerprint or statement could not be verified. No approval recorded."
                            setTextIsSelectable(true)
                        }
                        AlertDialog.Builder(activity).setTitle(if (verified) "Reviewer signature verified" else "Verification failed")
                            .setView(ScrollView(activity).apply { addView(report) })
                            .setPositiveButton("Close", null).show()
                    }
                }.start()
            }
        }
        dialog.show()
    }
}
