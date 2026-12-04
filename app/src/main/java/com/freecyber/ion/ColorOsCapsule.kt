package com.freecyber.ion

import android.content.Context
import android.provider.Settings
import org.json.JSONException
import org.json.JSONObject

/** Read-only compatibility with the capsule state published by the ColorOS SystemUI plugin. */
internal object ColorOsCapsule {
    fun isHidden(context: Context): Boolean {
        val raw = try {
            Settings.Global.getString(context.contentResolver, "statusbar_input_transfer")
        } catch (_: SecurityException) {
            null
        } ?: return false
        val uid = context.applicationInfo.uid
        // Android notification keys include the user id, package, notification id, tag and uid.
        val key = "${uid / 100_000}|${context.packageName}|${IonNotifications.LIVE_ID}|null|$uid"
        return try {
            val state = JSONObject(raw)
            // On the observed plugin: 1 = input passes through a hidden capsule; curState 1 = capsule.
            if (state.optInt("enable", -1) != 1 || state.optInt("curState", -1) != 1) return false
            val keys = state.optJSONArray("curList") ?: return false
            (0 until keys.length()).any { keys.optString(it) == key }
        } catch (_: JSONException) {
            false // Missing, unreadable or changed OEM formats must never freeze normal notifications.
        }
    }
}
