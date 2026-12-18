package com.activetour.wbbotcontroller.utils

import android.util.Log as AndroidLog

object AppLog {
    fun v(tag: String, message: String, cause: Throwable? = null) = write(AndroidLog.VERBOSE, tag, message, cause)
    fun d(tag: String, message: String, cause: Throwable? = null) = write(AndroidLog.DEBUG, tag, message, cause)
    fun i(tag: String, message: String, cause: Throwable? = null) = write(AndroidLog.INFO, tag, message, cause)
    fun w(tag: String, message: String, cause: Throwable? = null) = write(AndroidLog.WARN, tag, message, cause)
    fun e(tag: String, message: String, cause: Throwable? = null) = write(AndroidLog.ERROR, tag, message, cause)

    private fun write(priority: Int, tag: String, message: String, cause: Throwable?): Int {
        val details = if (cause == null) message else "$message\n${AndroidLog.getStackTraceString(cause)}"
        val safeDetails = SystemJournal.redact(details)
        SystemJournal.record(priority, tag, safeDetails)
        return AndroidLog.println(priority, tag, safeDetails)
    }
}
