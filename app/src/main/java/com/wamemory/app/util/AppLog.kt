package com.wamemory.app.util

import android.util.Log

/**
 * Safe logging utility that gracefully handles JVM unit test environments
 * where android.util.Log methods may not be mocked.
 */
object AppLog {
    fun d(tag: String, msg: String) {
        try {
            Log.d(tag, msg)
        } catch (_: Throwable) {
            println("DEBUG [$tag] $msg")
        }
    }

    fun i(tag: String, msg: String) {
        try {
            Log.i(tag, msg)
        } catch (_: Throwable) {
            println("INFO [$tag] $msg")
        }
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.w(tag, msg, tr) else Log.w(tag, msg)
        } catch (_: Throwable) {
            println("WARN [$tag] $msg ${tr?.message ?: ""}")
        }
    }

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.e(tag, msg, tr) else Log.e(tag, msg)
        } catch (_: Throwable) {
            println("ERROR [$tag] $msg ${tr?.message ?: ""}")
        }
    }
}
