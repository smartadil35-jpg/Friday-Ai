package com.friday.videostudio

/**
 * Handles a follow-up utterance after FRIDAY has asked the user to choose
 * between similarly named contacts. The initial explicit call command still
 * calls the first matching saved contact directly.
 */
internal fun WakeWordService.handlePendingCallConfirmation(command: String) {
    val field = WakeWordService::class.java.getDeclaredField("pendingCallContact").apply { isAccessible = true }
    val contact = field.get(this) ?: return
    val nameField = contact.javaClass.getDeclaredField("name").apply { isAccessible = true }
    val numberField = contact.javaClass.getDeclaredField("number").apply { isAccessible = true }
    val name = nameField.get(contact) as String
    val number = numberField.get(contact) as String
    val phrase = command.lowercase(java.util.Locale.ROOT)
    val confirm = listOf("confirm call", "yes", "haan", "ha", "call karo", "करो", "ہاں").any { phrase.contains(it) }
    val cancel = listOf("cancel call", "no", "nahi", "mat karo", "रद्द", "نہیں").any { phrase.contains(it) }
    field.set(this, null)
    if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.CALL_PHONE) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
    if (confirm) {
        val intent = android.content.Intent(android.content.Intent.ACTION_CALL, android.net.Uri.parse("tel:$number"))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    } else if (!cancel) {
        // Do not leave a stale confirmation pending after an unrelated utterance.
        val run = WakeWordService::class.java.getDeclaredMethod("runCommand", String::class.java).apply { isAccessible = true }
        run.invoke(this, command)
    }
}
