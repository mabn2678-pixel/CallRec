// app/src/main/java/com/mohammed/callrec/shell/ShellBinderProvider.kt
package com.mohammed.callrec.shell

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import com.mohammed.callrec.log.AppLogger

/**
 * Zero-socket Binder handoff endpoint between the UID-2000 shell daemon and CallRec.
 *
 * Strictly enforces `Binder.getCallingUid() == Process.SHELL_UID || callingUid == 0` as the
 * very first check in [call], throwing [SecurityException] for any unauthorized caller.
 */
class ShellBinderProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val callingUid = Binder.getCallingUid()
        if (callingUid != Process.SHELL_UID && callingUid != 0) {
            AppLogger.w(TAG, "تم رفض استدعاء غير مصرح لـ ShellBinderProvider من UID=$callingUid")
            throw SecurityException("Unauthorized caller UID=$callingUid; only shell (2000) or root (0) is allowed.")
        }

        if (method == METHOD_SEND_BINDER) {
            val binder = extras?.getBinder(KEY_BINDER)
                ?: throw IllegalArgumentException("Missing required binder extra: $KEY_BINDER")

            AppLogger.i(TAG, "استلام call($METHOD_SEND_BINDER) مصرح به من UID=$callingUid")
            ShellBinderBridge.onBinderReceived(binder)

            return Bundle().apply {
                putBoolean(KEY_OK, true)
                putBinder(KEY_APP_TOKEN, ShellBinderBridge.appToken)
                putInt(KEY_APP_UID, Process.myUid())
            }
        }

        AppLogger.w(TAG, "تم استلام method غير معروف في ShellBinderProvider: $method")
        return Bundle().apply {
            putBoolean(KEY_OK, false)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        private const val TAG = "ShellBinderProvider"

        const val AUTHORITY_SUFFIX: String = ".shellprovider"
        const val METHOD_SEND_BINDER: String = "sendBinder"
        const val KEY_BINDER: String = "callrec.binder"
        const val KEY_OK: String = "callrec.ok"
        const val KEY_APP_TOKEN: String = "callrec.app_token"
        const val KEY_APP_UID: String = "callrec.app_uid"
    }
}
