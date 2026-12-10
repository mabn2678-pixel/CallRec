// app/src/main/java/com/mohammed/callrec/telephony/CallInfoResolver.kt
package com.mohammed.callrec.telephony

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.permissions.AppPermission

/**
 * Resolves a contact's display name from [ContactsContract.PhoneLookup] when `READ_CONTACTS` is granted.
 */
object CallInfoResolver {

    private const val TAG = "CallInfoResolver"

    fun resolveContactName(context: Context, phoneNumber: String?): String? {
        val cleaned = phoneNumber?.trim().orEmpty()
        if (cleaned.isEmpty()) return null

        if (!AppPermission.READ_CONTACTS.isGranted(context)) {
            return null
        }

        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(cleaned)
        )
        val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)

        return runCatching {
            context.contentResolver.query(lookupUri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIndex = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                if (nameIndex >= 0) {
                    cursor.getString(nameIndex)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        }.onFailure { error ->
            AppLogger.w(TAG, "تعذر البحث عن اسم جهة الاتصال: ${error.javaClass.simpleName}")
        }.getOrNull()
    }
}
